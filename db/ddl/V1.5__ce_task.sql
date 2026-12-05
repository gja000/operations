-- =============================================================================
-- V1.5 采集执行端（CE）任务通道与探针事件
--
-- 依据：《ZMONIT 一体化运维平台需求文档》V1.0
--   §5.2 采集链路、§5.3 巡检与自动化下发
--   §8.3 传输安全
--   AGENTS.md §0.8 CE 任务执行 / 探针管理 / 安全与缓存
-- FR：FR-CE-04 任务执行（任务标识与目标标识、结果按任务关联）
--     FR-CE-05 批量与灰度（批次标记）
--     FR-CE-06 自愈记录（触发条件与来源，每次自愈必有日志）
--     FR-CE-09 远程升级（可回退）
--     FR-CE-11 缓存淘汰记录（达上限不静默丢数）
-- 决策：docs/adr/ADR-002-ce-task-channel.md（轮询拉取 + 租约仲裁）
-- 属主：采集网关（go-zero）。本组表仅由 Go 侧写入，Java 侧不得直连（§0.9）。
--
-- 幂等约定（IR-09）：
--   - ce_task 以 task_id 唯一键保证重复建任务不产生重复行；
--   - ce_agent_event 以 event_key 唯一键保证探针重复上报幂等；
--   - 任务领取与回收均为带条件的单条 UPDATE，不依赖应用层加锁。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- -----------------------------------------------------------------------------
-- 一、任务表（FR-CE-04/05/09）
-- 一行 = 一台探针的一条任务。组级下发在建任务时展开为 N 行并共用 batch_id，
-- 这样每台的执行状态可独立跟踪（灰度的前提），组级单行无法表达「30 台里 2 台失败」。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ce_task (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键，不可变不复用',
    task_id         VARCHAR(64)     NOT NULL                COMMENT '任务唯一标识，结果按此关联（FR-CE-04）',
    task_type       VARCHAR(16)     NOT NULL                COMMENT 'COLLECT/INSPECT/SELF_HEAL/UPGRADE/SCRIPT（SCRIPT 待审批，P6）',
    probe_id        VARCHAR(64)     NOT NULL                COMMENT '目标探针',
    target_id       VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '目标资产标识，本机任务可为空',
    group_name      VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '下发来源组，组级下发时记录，便于回溯',
    batch_id        VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '批次标识，批量与灰度场景（FR-CE-05）',
    params          JSON            NULL                    COMMENT '任务参数，禁止包含任何密钥',
    priority        INT             NOT NULL DEFAULT 100    COMMENT '数值越小越先执行',
    status          TINYINT         NOT NULL DEFAULT 0      COMMENT '0待执行 1已领取 2执行中 3成功 4失败 5放弃',
    lease_expire_at DATETIME        NULL                    COMMENT '租约到期（UTC），过期未回报由网关回收',
    attempt_count   INT             NOT NULL DEFAULT 0      COMMENT '已下发次数',
    max_attempt     INT             NOT NULL DEFAULT 3      COMMENT '最大下发次数，超过置放弃，防无限重投',
    deadline_at     DATETIME        NULL                    COMMENT '任务级截止时间（UTC），NULL 表示不限',
    result_summary  VARCHAR(1000)   NOT NULL DEFAULT ''     COMMENT '执行结果摘要，超长截断',
    error_code      VARCHAR(32)     NOT NULL DEFAULT ''     COMMENT '失败错误分层码：TIMEOUT/UNSUPPORTED/EXEC_FAILED 等',
    dispatched_at   DATETIME        NULL                    COMMENT '首次下发时间（UTC）',
    finished_at     DATETIME        NULL                    COMMENT '终态时间（UTC）',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_id (task_id),
    KEY idx_task_pending (probe_id, status, priority, id),
    KEY idx_task_lease (status, lease_expire_at),
    KEY idx_task_batch (batch_id, status),
    KEY idx_task_type_time (task_type, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '探针任务（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 二、探针侧事件（FR-CE-06 自愈日志、FR-CE-11 缓存淘汰记录、FR-CE-09 升级留痕）
-- 业务日志，非审计日志；审计（改配置/执行脚本/关工单/授权变更/登录）属 P8，另建表。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ce_agent_event (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    event_key         VARCHAR(128)    NOT NULL                COMMENT '幂等键，探针生成，重复上报命中唯一键',
    probe_id          VARCHAR(64)     NOT NULL                COMMENT '上报探针',
    event_type        VARCHAR(32)     NOT NULL                COMMENT 'SELF_HEAL/CACHE_EVICT/UPGRADE',
    trigger_condition VARCHAR(255)    NOT NULL DEFAULT ''     COMMENT '触发条件原文（FR-CE-06 要求可溯）',
    action            VARCHAR(255)    NOT NULL DEFAULT ''     COMMENT '实际执行动作',
    result            VARCHAR(16)     NOT NULL DEFAULT ''     COMMENT 'SUCCESS/FAILED/SKIPPED',
    source            VARCHAR(16)     NOT NULL DEFAULT ''     COMMENT '触发来源：TASK/TIMER/THRESHOLD',
    task_id           VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '关联任务（如有）',
    detail            VARCHAR(1000)   NOT NULL DEFAULT ''     COMMENT '明细',
    occurred_at       DATETIME        NOT NULL                COMMENT '发生时刻（UTC）',
    created_at        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '接收时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_key (event_key),
    KEY idx_event_probe_time (probe_id, occurred_at),
    KEY idx_event_type_time (event_type, occurred_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '探针事件日志（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 三、P2 门禁自测（可复现）
-- -----------------------------------------------------------------------------
-- 1) 任务不会被重复领取：并发两次领取后
--    SELECT task_id, status, attempt_count FROM ce_task WHERE task_id = ?;
--    应只有一台探针拿到，attempt_count = 1
-- 2) 租约到期可回收：
--    SELECT task_id FROM ce_task WHERE status = 1 AND lease_expire_at < UTC_TIMESTAMP();
-- 3) 超过最大次数置放弃：
--    SELECT task_id, attempt_count, max_attempt, status FROM ce_task
--    WHERE attempt_count >= max_attempt AND status = 5;
-- 4) 自愈与淘汰留痕：
--    SELECT event_type, COUNT(*) FROM ce_agent_event
--    WHERE probe_id = ? GROUP BY event_type;
