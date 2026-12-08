-- =============================================================================
-- V1.8 监控中心（P3）核心表：指标聚合样本 + 视图口径 + 大盘配置
--
-- 依据：《ZMONIT 一体化运维平台需求文档》V1.0
--   §5.3 环节二：实时观测（视图、大盘、曲线、拓扑、下钻）
--   §8.1 主要页面响应 ≤ 2 秒
--   §9.1 核心数据实体
--
-- FR：FR-OM-01 多源监控数据统一视图、FR-OM-02 监控大盘、
--     FR-OM-03 指标曲线与时间范围查询、FR-OM-04 拓扑视图（取自 CMDB 依赖关系）、
--     FR-OM-05 大盘→资产→指标明细下钻（受数据可见范围约束）
--
-- 属主（AGENTS.md §0.9）：
--   metric_sample / monitor_view / monitor_dashboard → Go 采集网关
--     （框架 A 责任范围含「采集网关（注册/心跳/上报接收）」，指标由上报入口直接落库，
--      避免大数据量跨栈转发；与 alert 表同属主，口径一致）
--   Java 侧「监控观测」只经 gRPC 只读查询，禁止直连本组表。
--
-- 假设与隔离（AGENTS.md §0.3）：
--   ASM-010「指标存储与保留周期」待确认。本实现采取可回退的隔离形态：
--     1) 原始上报原文仍留在 ce_collect_report.payload（不重复存储）；
--     2) 本表只存分钟粒度聚合结果，不做秒级原始无限期落库；
--     3) 保留天数由配置项 MetricRetentionDays 控制（默认 30），
--        清理任务默认**关闭**，未确认前不自动删除任何数据；
--     4) 聚合粒度由配置项 MetricAggregateSec 控制（默认 60 秒）。
--   确认后只改配置与清理开关，不改表结构。
--
-- 编码与时间约定（§0.10）：utf8mb4；时间一律 UTC。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- -----------------------------------------------------------------------------
-- 一、指标聚合样本（FR-OM-01/03）
--
-- 一行 = 一个探针的一个指标在一个聚合窗口内的结果。
-- (probe_id, metric, sample_at) 唯一：重复上报与断网补传只做合并更新，不产生重复点（IR-09）。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS metric_sample (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    probe_id     VARCHAR(64)     NOT NULL                COMMENT '探针标识',
    source_ip    VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '数据范围过滤依据（与 CMDB 资产 IP 对齐）',
    hostname     VARCHAR(255)    NOT NULL DEFAULT ''     COMMENT '主机名，冗余便于排查',
    ci_no        VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '关联资产编号；探针回写 ci_no 后填充（FR-CE-03）',
    metric       VARCHAR(64)     NOT NULL                COMMENT '指标键：cpu_usage/mem_used_percent/disk_used_percent/net_bytes_sent/net_bytes_recv',
    unit         VARCHAR(16)     NOT NULL DEFAULT ''     COMMENT '单位：% 或 bytes',
    value_avg    DOUBLE          NOT NULL                COMMENT '窗口内均值',
    value_max    DOUBLE          NOT NULL                COMMENT '窗口内峰值，用于曲线与阈值判定',
    value_min    DOUBLE          NOT NULL                COMMENT '窗口内谷值',
    sample_count INT UNSIGNED    NOT NULL DEFAULT 1      COMMENT '窗口内样本数，反映采集密度',
    sample_at    DATETIME        NOT NULL                COMMENT '窗口对齐起点（UTC，按 MetricAggregateSec 对齐）',
    updated_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    created_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    -- IR-09 幂等：同一探针同一指标同一窗口只允许一行
    UNIQUE KEY uk_sample_window (probe_id, metric, sample_at),
    -- 曲线查询主路径：按指标取时间区间
    KEY idx_metric_time (metric, sample_at),
    -- 下钻路径：按来源 IP 取某台机器的全部指标
    KEY idx_ip_time (source_ip, sample_at),
    KEY idx_probe_time (probe_id, sample_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '指标分钟聚合样本（属主：采集网关；保留期与清理开关见 ASM-010 隔离说明）';

-- -----------------------------------------------------------------------------
-- 二、监控视图口径（FR-OM-01）
--
-- 「四类数据源接入但视图口径统一」：无论数据来自探针、SNMP、外部监控还是日志，
-- 展示口径都由本表定义，前端不自行决定聚合方式与阈值颜色。
-- 阈值与聚合方式均为配置，不得写进代码（§0.11 ①）。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS monitor_view (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    view_code       VARCHAR(64)     NOT NULL                COMMENT '视图编码，全局唯一，如 cpu',
    view_name       VARCHAR(64)     NOT NULL                COMMENT '展示名',
    metric          VARCHAR(64)     NOT NULL                COMMENT '对应 metric_sample.metric',
    unit            VARCHAR(16)     NOT NULL DEFAULT ''     COMMENT '单位',
    agg             VARCHAR(8)      NOT NULL DEFAULT 'AVG'  COMMENT '聚合方式 AVG/MAX/MIN，作用于窗口值',
    warn_threshold  DOUBLE          NULL                    COMMENT '警告阈值，NULL 表示不判定',
    crit_threshold  DOUBLE          NULL                    COMMENT '严重阈值，NULL 表示不判定',
    higher_is_worse TINYINT         NOT NULL DEFAULT 1      COMMENT '1=越高越差（使用率）0=越低越差（剩余量）',
    enabled         TINYINT         NOT NULL DEFAULT 1,
    sort_no         INT             NOT NULL DEFAULT 100    COMMENT '大盘展示顺序',
    description     VARCHAR(255)    NOT NULL DEFAULT '',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_view_code (view_code),
    KEY idx_view_enabled (enabled, sort_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '监控视图与阈值口径（属主：采集网关，策略参数配置化）';

-- -----------------------------------------------------------------------------
-- 三、监控大盘（FR-OM-02/05）
--
-- 大盘只描述「由哪些视图组成」，不存业务数据，保证前端渲染来源唯一。
-- view_codes 存逗号分隔的 monitor_view.view_code，顺序即展示顺序。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS monitor_dashboard (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    dash_code   VARCHAR(64)     NOT NULL                COMMENT '大盘编码，全局唯一',
    dash_name   VARCHAR(64)     NOT NULL,
    view_codes  VARCHAR(512)    NOT NULL DEFAULT ''     COMMENT '组成视图编码，逗号分隔',
    is_default  TINYINT         NOT NULL DEFAULT 0      COMMENT '1=进入监控页默认加载',
    enabled     TINYINT         NOT NULL DEFAULT 1,
    remark      VARCHAR(255)    NOT NULL DEFAULT '',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_dash_code (dash_code),
    KEY idx_dash_default (enabled, is_default)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '监控大盘配置（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 四、初始口径（可按项目容量在管理端调整，禁止当作代码常量）
-- 阈值取值仅作可用性演示，验收口径以项目确认值为准（ASM-004/ASM-005）。
-- -----------------------------------------------------------------------------
INSERT IGNORE INTO monitor_view
    (view_code, view_name, metric, unit, agg, warn_threshold, crit_threshold, higher_is_worse, sort_no, description)
VALUES
    ('cpu',  'CPU 使用率',   'cpu_usage',          '%',     'AVG', 85, 95, 1, 10, '主机 CPU 使用率，窗口均值'),
    ('mem',  '内存使用率',   'mem_used_percent',   '%',     'AVG', 85, 95, 1, 20, '主机内存使用率'),
    ('disk', '磁盘使用率',   'disk_used_percent',  '%',     'MAX', 80, 90, 1, 30, '根分区使用率，取窗口峰值'),
    ('net',  '网络吞吐',     'net_bytes_sent',     'bytes', 'AVG', NULL, NULL, 1, 40, '出向字节累计，仅观察趋势不设阈值');

INSERT IGNORE INTO monitor_dashboard (dash_code, dash_name, view_codes, is_default, remark)
VALUES ('default', '全网概览', 'cpu,mem,disk,net', 1, '默认大盘，按探针与资产数据范围过滤');

-- -----------------------------------------------------------------------------
-- 五、P3 门禁自测（可复现）
-- -----------------------------------------------------------------------------
-- 1) 视图与采集一致：
--    SELECT metric, COUNT(*), MAX(sample_at) FROM metric_sample GROUP BY metric;
-- 2) 重复补传不重复计点（同一窗口重复 INSERT 命中 uk_sample_window）：
--    INSERT INTO metric_sample (probe_id, metric, sample_at, value_avg, value_max, value_min)
--    VALUES ('p1','cpu_usage','2026-12-05 10:00:00', 10, 10, 10)
--    ON DUPLICATE KEY UPDATE sample_count = sample_count + 1;
-- 3) 越权返回空：Java 侧按 ProbeScopeService 换算 IP 白名单下推，不在本表做权限判定。
-- 4) 拓扑取自 CMDB：cmdb_ci_relation 正向/反向查询，不复用本组表。
