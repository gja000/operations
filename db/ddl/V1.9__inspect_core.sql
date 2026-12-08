-- =============================================================================
-- V1.9 巡检中心（P6，FR-OM-15~17）
--
-- 属主：Java（Spring Cloud，OM 运维管理域）。ce_task / ce_collect_report 属主是
--       Go 采集网关，本脚本不得建这两张表，也不得跨栈读写（AGENTS.md §0.9）。
--
-- 执行顺序：P6 依赖 P2 指令通道与 P5 工单中心（异常出口走统一建单入口，IR-06）。
--
-- 数据范围口径（IR-10）：计划与报告只存归属字段（dept_id/biz_id/idc_id），
--       可见性判定由 sys_role_data_scope 与服务层统一完成，不在本表冗余权限。
--
-- 方言：本期按 ASM-009 未决状态只提供 MySQL 实现，方言隔离层保留。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 巡检模板：定义「检查什么」，与「多久检一次、检哪些机器」解耦
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspect_template (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    code          VARCHAR(64)  NOT NULL                COMMENT '模板编码，业务唯一',
    name          VARCHAR(128) NOT NULL                COMMENT '模板名称',
    items_json    JSON         NOT NULL                COMMENT '检查项清单：[{key,name,command,unit,warn,crit,direction}]',
    timeout_sec   INT          NOT NULL DEFAULT 60     COMMENT '单目标执行超时（秒），配置化',
    enabled       TINYINT      NOT NULL DEFAULT 1      COMMENT '1 启用 / 0 停用',
    remark        VARCHAR(255) NOT NULL DEFAULT ''     COMMENT '备注',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_template_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检模板';

-- -----------------------------------------------------------------------------
-- 巡检计划：模板 + 周期 + 范围
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspect_plan (
    id               BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    plan_no          VARCHAR(32) NOT NULL                COMMENT '计划编号，业务唯一',
    name             VARCHAR(128) NOT NULL               COMMENT '计划名称',
    template_id      BIGINT      NOT NULL                COMMENT '模板 ID',
    scope_type       VARCHAR(16) NOT NULL DEFAULT 'ALL'  COMMENT '范围类型：ALL / ORG / BIZ / IDC',
    scope_dept_id    BIGINT      NULL                    COMMENT '范围-组织（scope_type=ORG）',
    scope_biz_id     BIGINT      NULL                    COMMENT '范围-业务线（scope_type=BIZ）',
    scope_idc_id     BIGINT      NULL                    COMMENT '范围-机房（scope_type=IDC）',
    interval_minutes INT         NOT NULL                COMMENT '执行周期（分钟），配置化',
    enabled          TINYINT     NOT NULL DEFAULT 1      COMMENT '1 启用 / 0 停用',
    next_run_at      DATETIME    NULL                    COMMENT '下次执行时间（UTC）',
    last_run_at      DATETIME    NULL                    COMMENT '上次执行时间（UTC）',
    created_by       BIGINT      NULL                    COMMENT '创建人',
    created_at       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_no (plan_no),
    KEY idx_plan_due (enabled, next_run_at),
    KEY idx_plan_template (template_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检计划';

-- -----------------------------------------------------------------------------
-- 巡检批次：一次计划执行的实例，用于把「一次巡检」的多个目标聚合成一份报告
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspect_run (
    id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    run_no        VARCHAR(40) NOT NULL                COMMENT '批次编号，业务唯一',
    plan_id       BIGINT      NOT NULL                COMMENT '所属计划',
    status        VARCHAR(16) NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING / DONE / FAILED',
    total_targets INT         NOT NULL DEFAULT 0      COMMENT '本批目标数',
    dispatched    INT         NOT NULL DEFAULT 0      COMMENT '已下发任务数',
    reported      INT         NOT NULL DEFAULT 0      COMMENT '已回收报告数',
    issue_count   INT         NOT NULL DEFAULT 0      COMMENT '异常项数',
    started_at    DATETIME    NOT NULL                COMMENT '开始时间（UTC）',
    finished_at   DATETIME    NULL                    COMMENT '结束时间（UTC），NULL 表示未收口',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_run_no (run_no),
    KEY idx_run_plan (plan_id, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检批次';

-- -----------------------------------------------------------------------------
-- 巡检任务：一个目标一台设备，一条任务对应网关侧一个 ce_task
--
-- task_id 与 ce_task.task_id 同值，作为跨栈关联键；本表不存网关任务状态副本，
-- 实时状态经 gRPC 查询，避免双写不一致。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspect_task (
    id         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    run_id     BIGINT      NOT NULL                COMMENT '所属批次',
    task_id    VARCHAR(96) NOT NULL                COMMENT '网关任务标识（ce_task.task_id）',
    ci_no      VARCHAR(64) NOT NULL                COMMENT '目标资产编号',
    probe_id   VARCHAR(64) NOT NULL                COMMENT '执行探针',
    status     VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / PASS / WARN / FAIL / TIMEOUT',
    summary    VARCHAR(255) NOT NULL DEFAULT ''    COMMENT '结果摘要',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_id (task_id),
    KEY idx_task_run (run_id),
    KEY idx_task_ci (ci_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检任务';

-- -----------------------------------------------------------------------------
-- 巡检报告：任务结果的解析视图（原文仍在网关 ce_collect_report，可回溯）
--
-- uk_task_id 保证同一任务重复回收报告时幂等（IR-09）。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspect_report (
    id           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    run_id       BIGINT      NOT NULL                COMMENT '所属批次',
    task_id      VARCHAR(96) NOT NULL                COMMENT '网关任务标识',
    ci_no        VARCHAR(64) NOT NULL                COMMENT '目标资产编号',
    status       VARCHAR(16) NOT NULL                COMMENT 'PASS / WARN / FAIL',
    items_json   JSON        NOT NULL                COMMENT '逐项检查结果',
    summary      VARCHAR(512) NOT NULL DEFAULT ''    COMMENT '一句话结论',
    collected_at DATETIME    NULL                    COMMENT '探针采集时刻（UTC）',
    created_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_report_task (task_id),
    KEY idx_report_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检报告';

-- -----------------------------------------------------------------------------
-- 巡检异常项：异常的唯一出口是「整改（建工单）」或「转告警」，禁止直连建单表
--
-- handle_type 记录该异常最终走了哪条统一入口，handle_no 存生成的工单号/告警号，
-- 便于回溯「异常是否被处置」以及是否走了旁路（IR-06）。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspect_issue (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    report_id   BIGINT       NOT NULL                COMMENT '所属报告',
    run_id      BIGINT       NOT NULL                COMMENT '所属批次（冗余，便于按批次统计）',
    ci_no       VARCHAR(64)  NOT NULL                COMMENT '资产编号',
    item_key    VARCHAR(64)  NOT NULL                COMMENT '检查项标识',
    item_name   VARCHAR(128) NOT NULL DEFAULT ''     COMMENT '检查项名称',
    severity    VARCHAR(8)   NOT NULL                COMMENT 'WARN / CRIT',
    value_text  VARCHAR(128) NOT NULL DEFAULT ''     COMMENT '实测值（脱敏后字符串）',
    handle_type VARCHAR(16)  NOT NULL DEFAULT 'NONE' COMMENT 'NONE / TICKET / ALERT',
    handle_no   VARCHAR(40)  NOT NULL DEFAULT ''     COMMENT '工单号或告警号',
    handle_by   BIGINT       NULL                    COMMENT '处置人',
    handle_at   DATETIME     NULL                    COMMENT '处置时间（UTC）',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_issue_run (run_id),
    KEY idx_issue_report (report_id),
    KEY idx_issue_handle (handle_type, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检异常项';

-- -----------------------------------------------------------------------------
-- 种子数据：一个基础模板 + 一个每日全量计划
--
-- 阈值属业务基线，与服务内 monitor_view 口径一致；管理端可改，改后不影响已下发任务。
-- -----------------------------------------------------------------------------
INSERT IGNORE INTO inspect_template (code, name, items_json, timeout_sec, remark) VALUES
('INSPECT-BASE', '主机基础巡检', JSON_ARRAY(
    JSON_OBJECT('key','cpu','name','CPU 使用率','unit','%','direction','HIGH','warn',85,'crit',95,
                'command','collect:cpu'),
    JSON_OBJECT('key','mem','name','内存使用率','unit','%','direction','HIGH','warn',85,'crit',95,
                'command','collect:mem'),
    JSON_OBJECT('key','disk','name','磁盘使用率','unit','%','direction','HIGH','warn',80,'crit',90,
                'command','collect:disk')
), 60, '复用采集通道，不额外执行高危命令');

INSERT IGNORE INTO inspect_plan (plan_no, name, template_id, scope_type, interval_minutes, enabled, next_run_at, created_by)
SELECT 'PLN-DAILY-01', '每日主机基础巡检', t.id, 'ALL', 1440, 1,
       DATE_FORMAT(UTC_TIMESTAMP(), '%Y-%m-%d %H:00:00'), 1
  FROM inspect_template t WHERE t.code = 'INSPECT-BASE';

-- -----------------------------------------------------------------------------
-- 权限种子
--
-- V1.0 已有 inspect:manage，本节补齐 view / handle 与角色绑定（IR-10 的功能权限维度）。
-- 角色：1 系统管理员 / 2 运维负责人 / 3 运维工程师 / 4 值班人员 / 5 审计员 / 6 普通员工
-- -----------------------------------------------------------------------------
INSERT IGNORE INTO sys_permission (code, name, module, type) VALUES
    ('inspect:view',   '查看巡检',     'inspect',    'MENU'),
    ('inspect:handle', '处置巡检异常', 'inspect',    'ACTION'),
    ('automation:view','查看自动化',   'automation', 'MENU');

-- 系统管理员：全量权限（后续新增权限自动继承，避免每次加菜单都要改种子）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 1, id FROM sys_permission;

-- 运维负责人 / 运维工程师：巡检全权限 + 自动化可见
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 2, id FROM sys_permission WHERE code IN ('inspect:view','inspect:manage','inspect:handle','automation:view');

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 3, id FROM sys_permission WHERE code IN ('inspect:view','inspect:manage','inspect:handle','automation:view');

-- 值班人员：可查看与处置，不能改计划（避免值班期误改周期）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 4, id FROM sys_permission WHERE code IN ('inspect:view','inspect:handle');

-- 审计员：只读
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 5, id FROM sys_permission WHERE code IN ('inspect:view');

-- -----------------------------------------------------------------------------
-- 转告警的分级规则（FR-OM-17 出口二）
--
-- 告警规则表属主是 Go 采集网关，但"未配置规则即拒绝上报"是 IR-02 的强制行为，
-- 因此巡检异常要能转告警，必须先有 INSPECTION 来源的规则；本段只补一条兜底规则，
-- 实际级别由巡检侧按异常严重度显式传入（CRIT→P1 / WARN→P2），窗口沿用 300 秒合并。
-- -----------------------------------------------------------------------------
INSERT IGNORE INTO alert_rule (rule_name, source_type, metric, level, threshold_desc, window_sec, enabled, priority)
VALUES ('巡检异常转告警', 'INSPECTION', '*', 2, '巡检项超过模板阈值', 300, 1, 10);
