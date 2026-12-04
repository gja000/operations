-- =============================================================================
-- V1.3 告警环节（P4）核心表
--
-- 依据：《ZMONIT 一体化运维平台需求文档》V1.0
--   §5.4 环节三：告警触发并进入告警中心（告警要素：来源资产/指标/阈值/级别/时间）
--   §7.1 告警分级与响应升级（P0-P4 时限、渠道、升级策略）
--   §7.6 告警收敛规则（同源去重 → 时间窗合并 → 依赖抑制 → 维护窗口静默）
--   §8.1 告警触发到通知端到端 ≤ 1 分钟
--
-- 属主（AGENTS.md §0.9）：
--   alert_*            → Go 采集网关（框架 A 责任范围含「告警收敛」）
--   ticket*            → Java（框架 B 责任范围含「工单」）
--   跨栈只允许 gRPC，禁止一栈直连另一栈的业务表。
--
-- 编码与时间约定（§0.10）：utf8mb4；时间一律 UTC 存储，毫秒精度用于收敛窗口判断。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 告警主表：收敛后的告警单（一条记录 = 一个去重键在一个时间窗内的合并结果）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS alert (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    alert_no          VARCHAR(32)     NOT NULL COMMENT '告警号，对外唯一标识，如 AL20261204-000001',
    dedup_key         VARCHAR(160)    NOT NULL COMMENT '同源去重键 = source_type:source_id:metric',
    window_start      DATETIME(3)     NOT NULL COMMENT '时间窗对齐起点，与 dedup_key 组成幂等唯一键',
    source_type       VARCHAR(16)     NOT NULL COMMENT '来源类型：PROBE 探针 / ASSET 资产 / EXTERNAL 外部',
    source_id         VARCHAR(64)     NOT NULL COMMENT '来源标识，如 probe_id',
    source_ip         VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '来源 IP，用于与 CMDB 资产关联及数据范围过滤',
    hostname          VARCHAR(128)    NOT NULL DEFAULT '' COMMENT '来源主机名，冗余便于排查',
    metric            VARCHAR(64)     NOT NULL COMMENT '指标/事件类型，如 offline、cpu_usage',
    level             TINYINT         NOT NULL COMMENT '级别 0=P0 1=P1 2=P2 3=P3 4=P4（§7.1）',
    title             VARCHAR(200)    NOT NULL,
    content           VARCHAR(1000)   NOT NULL DEFAULT '' COMMENT '告警详情',
    threshold_desc    VARCHAR(200)    NOT NULL DEFAULT '' COMMENT '阈值说明，§5.4 要求携带',
    first_occur_at    DATETIME(3)     NOT NULL COMMENT '窗口内首次发生',
    last_occur_at     DATETIME(3)     NOT NULL COMMENT '窗口内最近发生',
    occur_count       INT UNSIGNED    NOT NULL DEFAULT 1 COMMENT '合并次数，体现收敛降噪效果',
    status            TINYINT         NOT NULL DEFAULT 0 COMMENT '0=待通知 1=已通知 2=已成单 3=被依赖抑制 4=维护窗口静默',
    suppress_reason   VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '抑制/静默原因，便于回溯为何未通知',
    notify_channels   VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '实际通知渠道，逗号分隔',
    notified_at       DATETIME(3)     NULL COMMENT '通知完成时间',
    ticket_no         VARCHAR(32)     NULL COMMENT '已成单时回写的工单号',
    ticketed_at       DATETIME(3)     NULL,
    created_at        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_alert_no (alert_no),
    -- IR-09 幂等：同一去重键在同一时间窗内只允许一条，重复投递走合并而非新增
    UNIQUE KEY uk_dedup_window (dedup_key, window_start),
    -- 成单扫描与列表查询主路径
    KEY idx_status_level (status, level, last_occur_at),
    KEY idx_source_ip (source_ip),
    KEY idx_last_occur (last_occur_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '告警主表（收敛后的告警单，Go 属主）';

-- -----------------------------------------------------------------------------
-- 告警分级规则：P0-P4 由规则决定，禁止在代码里写死（FR-OM-06/07、ASM-005）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS alert_rule (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    rule_name      VARCHAR(100)    NOT NULL,
    source_type    VARCHAR(16)     NOT NULL DEFAULT '*' COMMENT '匹配来源类型，* 表示不限',
    metric         VARCHAR(64)     NOT NULL COMMENT '匹配指标/事件类型，* 表示不限',
    level          TINYINT         NOT NULL COMMENT '命中后判定的级别 0=P0 4=P4',
    threshold_desc VARCHAR(200)    NOT NULL DEFAULT '' COMMENT '阈值描述，随告警一并展示（§5.4）',
    window_sec     INT UNSIGNED    NOT NULL DEFAULT 300 COMMENT '时间窗合并窗口（秒），§7.6 第二步',
    enabled        TINYINT         NOT NULL DEFAULT 1,
    priority       INT             NOT NULL DEFAULT 100 COMMENT '匹配优先级，数值小的先匹配',
    created_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_match (enabled, priority, source_type, metric)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '告警分级与合并窗口规则（Go 属主，策略参数配置化）';

-- -----------------------------------------------------------------------------
-- 维护窗口：§7.6 第四步「维护窗口静默」
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS alert_maintenance_window (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    name        VARCHAR(100)    NOT NULL,
    source_type VARCHAR(16)     NOT NULL DEFAULT '*' COMMENT '限定来源类型，* 不限',
    source_id   VARCHAR(64)     NOT NULL DEFAULT '*' COMMENT '限定来源标识，* 不限',
    starts_at   DATETIME        NOT NULL COMMENT 'UTC',
    ends_at     DATETIME        NOT NULL COMMENT 'UTC，须晚于 starts_at',
    enabled     TINYINT         NOT NULL DEFAULT 1,
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_window_time (enabled, starts_at, ends_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '维护窗口静默配置（Go 属主）';

-- -----------------------------------------------------------------------------
-- 站内消息（Java 属主）
--
-- 通知渠道适配属 Java 职责（AGENTS.md §0.9 框架 B 含「通知适配」），
-- 因此通知的落地记录必须归 Java，不能写回 Go 的 alert 表。
-- ASM-006 未确认短信/IM/电话服务商，当前只有站内消息是可落地的真实渠道，
-- 其余渠道由 NotifyChannel 接口占位，未配置时显式降级而非静默丢弃。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS notify_message (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    biz_type      VARCHAR(16)     NOT NULL DEFAULT 'ALERT' COMMENT '业务类型 ALERT / TICKET',
    biz_no        VARCHAR(32)     NOT NULL COMMENT '业务编号，如 alert_no / ticket_no',
    channel       VARCHAR(16)     NOT NULL DEFAULT 'INBOX' COMMENT '渠道，站内固定 INBOX',
    receiver_type VARCHAR(16)     NOT NULL DEFAULT 'ROLE' COMMENT 'ROLE 角色组 / USER 指定人',
    receiver_id   VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '接收方标识',
    title         VARCHAR(200)    NOT NULL,
    content       VARCHAR(1000)   NOT NULL DEFAULT '',
    level         TINYINT         NULL COMMENT '告警级别，便于前端按级别着色',
    state         TINYINT         NOT NULL DEFAULT 0 COMMENT '0=未读 1=已读',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    -- 同一业务同一渠道同一接收方只推一次，重试不产生重复消息（§0.11 坑 3）
    UNIQUE KEY uk_biz_receiver (biz_type, biz_no, channel, receiver_id),
    KEY idx_receiver_state (receiver_type, receiver_id, state, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '站内消息与通知落地记录（Java 属主）';

-- -----------------------------------------------------------------------------
-- 工单主表（最小建单能力，Java 属主）
-- P4 只需要「告警自动生成工单并流转至工单中心」（FR-OM-10），
-- 完整状态机与 SLA 属 P5（FR-OM-12~14），此处仅落状态字段与初值。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ticket (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_no     VARCHAR(32)     NOT NULL COMMENT '工单号，如 TK20261204-000001',
    title         VARCHAR(200)    NOT NULL,
    content       VARCHAR(1000)   NOT NULL DEFAULT '',
    type          VARCHAR(16)     NOT NULL DEFAULT 'ALERT' COMMENT 'ALERT 告警转单 / MANUAL 手工 / SELF 自助',
    source_type   VARCHAR(16)     NOT NULL DEFAULT '' COMMENT '来源类型，ALERT 时即告警来源类型',
    source_no     VARCHAR(32)     NOT NULL DEFAULT '' COMMENT '来源编号，ALERT 时为 alert_no',
    priority      TINYINT         NOT NULL COMMENT '继承告警级别 0=P0 4=P4（§7.1）',
    status        VARCHAR(24)     NOT NULL DEFAULT 'PENDING_DISPATCH' COMMENT '§7.2 主状态初值=待派单',
    asset_ci_no   VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '关联资产编号',
    source_ip     VARCHAR(64)     NOT NULL DEFAULT '',
    dept_id       BIGINT UNSIGNED NULL COMMENT '冗余自资产，用于数据范围过滤（IR-10）',
    biz_id        BIGINT UNSIGNED NULL,
    idc_id        BIGINT UNSIGNED NULL,
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_no (ticket_no),
    -- IR-09 幂等：同一来源只能生成一张工单，重复扫描不会重复建单
    UNIQUE KEY uk_source (source_type, source_no),
    KEY idx_status_priority (status, priority, created_at),
    KEY idx_scope (dept_id, biz_id, idc_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '工单主表（P4 最小建单，完整状态机见 P5，Java 属主）';

-- -----------------------------------------------------------------------------
-- 初始规则（可按项目容量在管理端调整，禁止当作代码常量）
-- -----------------------------------------------------------------------------
INSERT IGNORE INTO alert_rule (id, rule_name, source_type, metric, level, threshold_desc, window_sec, priority)
VALUES
    (1, '探针离线',       'PROBE', 'offline',    2, '超过心跳阈值未上报（默认 90 秒）', 300, 10),
    (2, '主机 CPU 过高',  'PROBE', 'cpu_usage',  1, 'CPU 使用率持续 ≥ 95%',            300, 20),
    (3, '数据库连接爆满', 'PROBE', 'db_conn',    0, '连接使用率 ≥ 95% 且持续',         120, 30);

-- 样例维护窗口默认不启用，仅演示配置形态
INSERT IGNORE INTO alert_maintenance_window (id, name, source_type, source_id, starts_at, ends_at, enabled)
VALUES (1, '交易核心例行维护（样例，默认关闭）', 'PROBE', '*', '2026-12-06 02:00:00', '2026-12-06 04:00:00', 0);
