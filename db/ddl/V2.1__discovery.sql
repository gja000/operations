-- =============================================================================
-- V2.1 拓扑发现回写（FR-CE-03）
--
-- 需求 §0.8 采集执行端·数据采集：
--   「拓扑发现与台账比对后落库（新增/变更/疑似下线分别处理）；解析失败保留原始片段」
--
-- 属主：Java（CMDB 属主）。发现原文来自探针上报，原文留在 Go 侧 ce_collect_report，
--       本脚本只存比对结论，可回溯但可重建（§0.9 单属主）。
--
-- 关键约束：
--   1) 人工维护字段不得被自动回写覆盖（FR-CE-03 / cmdb_ci.locked_fields）；
--   2) 疑似下线不直接改资产状态，只记录疑点，由人工确认——误判下线会连锁影响告警与派单；
--   3) 每次回写留批次与逐条差异，便于审计「这台资产是谁改的、依据什么」。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 发现批次
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS cmdb_discovery (
    id             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    batch_no       VARCHAR(40) NOT NULL                COMMENT '批次编号，业务唯一',
    source_task_id VARCHAR(96) NOT NULL DEFAULT ''     COMMENT '来源采集任务标识（可空）',
    status         VARCHAR(16) NOT NULL DEFAULT 'APPLIED' COMMENT 'APPLIED / PARTIAL / FAILED',
    total_items    INT         NOT NULL DEFAULT 0      COMMENT '发现条目数',
    created_count  INT         NOT NULL DEFAULT 0      COMMENT '新增资产数',
    updated_count  INT         NOT NULL DEFAULT 0      COMMENT '字段变更数',
    unchanged_count INT        NOT NULL DEFAULT 0      COMMENT '无变化数',
    suspect_count  INT         NOT NULL DEFAULT 0      COMMENT '疑似下线数',
    error_message  VARCHAR(500) NOT NULL DEFAULT ''    COMMENT '整体失败原因（解析失败时）',
    discovered_at  DATETIME    NOT NULL                COMMENT '探针发现时刻（UTC）',
    applied_at     DATETIME    NOT NULL                COMMENT '回写时刻（UTC）',
    created_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_batch_no (batch_no),
    KEY idx_discovery_time (applied_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='拓扑发现回写批次';

-- -----------------------------------------------------------------------------
-- 逐条比对结果
--
-- action 取值：
--   CREATED        台账新增
--   UPDATED        字段被自动回写更新
--   UNCHANGED      与台账一致
--   SUSPECT_OFFLINE 台账有、本次未发现（只记录，不改状态）
--   SKIPPED_LOCKED  发现内容与台账不一致但字段被人工锁定，保持原值
--   PARSE_ERROR     单条解析失败（保留原始片段在 payload_excerpt）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS cmdb_discovery_item (
    id              BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    batch_id        BIGINT      NOT NULL                COMMENT '所属批次',
    ci_no           VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '资产编号（发现的或台账的）',
    ip              VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '发现 IP',
    hostname        VARCHAR(128) NOT NULL DEFAULT ''    COMMENT '发现主机名',
    ci_type         VARCHAR(32) NOT NULL DEFAULT ''     COMMENT '发现类型',
    action          VARCHAR(20) NOT NULL                COMMENT '见上方取值说明',
    diff_json       JSON        NULL                    COMMENT '字段差异 {field:{before,after}}',
    payload_excerpt VARCHAR(500) NOT NULL DEFAULT ''    COMMENT '解析失败时保留的原始片段',
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_item_batch (batch_id),
    KEY idx_item_ci (ci_no),
    KEY idx_item_action (action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='拓扑发现逐条比对结果';

-- -----------------------------------------------------------------------------
-- 发现回写配置：来源标记写入 cmdb_ci.source，便于区分人工维护与自动发现
--
-- 不在本脚本预置数据：source 取值由服务层常量决定，避免配置与代码双写。
-- -----------------------------------------------------------------------------
