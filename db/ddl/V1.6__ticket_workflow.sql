-- =============================================================================
-- V1.6 工单中心（P5，FR-OM-11~14）
--
-- 内容：
--   一、工单主表扩展：处理人、派单方式与降级原因、SLA 到期、各状态节点时刻、乐观锁版本
--   二、ticket_operation：流转留痕（IR-03 每次变更写操作人/时间/备注）
--   三、ticket_sla_policy：SLA 策略入库可配（§0.11 ① 禁止硬编码时限）
--   四、ticket_handler_group / ticket_handler_duty：派单四要素中的技能组与值班表
--
-- 约定：
--   - 状态码沿用 V1.3 的 VARCHAR 语义，取值见 io.zmonit.cmdb.ticket.TicketState；
--   - 时间一律 UTC（SET time_zone = '+00:00'）；
--   - 本脚本可重复执行：主表扩列以 version 列是否存在作整体哨兵。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- -----------------------------------------------------------------------------
-- 一、工单主表扩展（FR-OM-12 SLA、FR-OM-13 派单、FR-OM-14 关闭与验收）
-- -----------------------------------------------------------------------------
SET @need_alter = (SELECT COUNT(*) = 0 FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME = 'ticket'
                      AND COLUMN_NAME = 'version');

SET @alter_sql = IF(@need_alter,
    'ALTER TABLE ticket
        ADD COLUMN assignee_id          BIGINT UNSIGNED NULL          COMMENT ''当前处理人，空表示未派单'',
        ADD COLUMN assignee_name        VARCHAR(64)  NOT NULL DEFAULT '''' COMMENT ''处理人显示名快照，避免跨服务查询'',
        ADD COLUMN handler_group_id     BIGINT UNSIGNED NULL          COMMENT ''派到的技能组'',
        ADD COLUMN dispatch_mode        VARCHAR(16)  NOT NULL DEFAULT '''' COMMENT ''AUTO 自动派单 / MANUAL 降级人工池'',
        ADD COLUMN dispatch_reason      VARCHAR(255) NOT NULL DEFAULT '''' COMMENT ''未自动派单的具体原因（缺哪一要素）'',
        ADD COLUMN first_response_at    DATETIME     NULL             COMMENT ''首次响应时刻，SLA 响应达成判定依据'',
        ADD COLUMN resolved_at          DATETIME     NULL             COMMENT ''处理完成时刻（提交待验收）'',
        ADD COLUMN closed_at            DATETIME     NULL             COMMENT ''关闭时刻，闭环唯一终点'',
        ADD COLUMN hung_at              DATETIME     NULL             COMMENT ''最近一次挂起时刻，恢复时据此顺延 SLA'',
        ADD COLUMN sla_response_due_at  DATETIME     NULL             COMMENT ''响应时限到期时刻（UTC）'',
        ADD COLUMN sla_resolve_due_at   DATETIME     NULL             COMMENT ''解决时限到期时刻；需求未定义，NULL 表示未启用'',
        ADD COLUMN reopen_count         INT          NOT NULL DEFAULT 0 COMMENT ''重新打开次数，异常单排查依据'',
        ADD COLUMN version              INT          NOT NULL DEFAULT 0 COMMENT ''乐观锁版本，防并发覆盖'',
        ADD KEY idx_ticket_assignee (assignee_id, status)',
    'SELECT ''ticket 工单字段已存在，跳过扩列'' AS msg');

PREPARE stmt FROM @alter_sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -----------------------------------------------------------------------------
-- 二、流转留痕（IR-03：每次状态变更必须可追溯到人、时间、备注）
-- 只 INSERT：工单流转记录属审计证据，不提供 UPDATE/DELETE 入口
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ticket_operation (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_id     BIGINT UNSIGNED NOT NULL                COMMENT '工单主键',
    ticket_no     VARCHAR(32)     NOT NULL                COMMENT '工单号，便于按号检索',
    from_status   VARCHAR(24)     NOT NULL DEFAULT ''     COMMENT '变更前状态，建单时为空',
    to_status     VARCHAR(24)     NOT NULL                COMMENT '变更后状态',
    action        VARCHAR(24)     NOT NULL                COMMENT '动作码，见 TicketAction',
    operator_id   BIGINT UNSIGNED NOT NULL                COMMENT '操作人',
    operator_name VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '操作人显示名快照',
    remark        VARCHAR(500)    NOT NULL DEFAULT ''     COMMENT '变更备注（IR-03 强制非空，服务层校验）',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '变更时刻（UTC）',
    PRIMARY KEY (id),
    KEY idx_op_ticket (ticket_no, id),
    KEY idx_op_operator (operator_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '工单流转留痕（Java 属主，只增不改不删）';

-- -----------------------------------------------------------------------------
-- 三、SLA 策略（策略参数入库，管理端可调；禁止在代码中写死时限）
--
-- 响应时限取自需求 §7.1 建议值，项目化调整（ASM-005）后只改数据不改代码。
-- 解决时限需求未定义（§7.1 只给响应时限），故默认 NULL = 不启用，
-- 待需求或项目口径确认后再填值，避免以经验补完（IR-11）。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ticket_sla_policy (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    priority         TINYINT         NOT NULL                COMMENT '0=P0 4=P4，与工单优先级一致',
    response_minutes INT             NOT NULL                COMMENT '响应时限（分钟）',
    resolve_minutes  INT             NULL                    COMMENT '解决时限（分钟）；NULL 表示未启用',
    enabled          TINYINT         NOT NULL DEFAULT 1      COMMENT '1 启用 0 停用',
    updated_at       DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sla_priority (priority)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '工单 SLA 策略（Java 属主）';

INSERT IGNORE INTO ticket_sla_policy (priority, response_minutes, resolve_minutes, enabled) VALUES
    (0,   5, NULL, 1),
    (1,  15, NULL, 1),
    (2,  30, NULL, 1),
    (3, 120, NULL, 1),
    (4, 1440, NULL, 1);

-- -----------------------------------------------------------------------------
-- 四、派单四要素中的技能组与值班表（FR-OM-13）
--
-- 要素齐全（资产归属 + 技能组 + 值班人 + 负载未超限）才自动派单，
-- 缺一由服务层降级到人工池并写明原因，禁止随机分配兜底。
-- 初始不预置业务数据：组与值班由管理端维护，避免造出与真实组织不符的样例。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ticket_handler_group (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code        VARCHAR(32)     NOT NULL                COMMENT '技能组编码，如 NET_OPS / DBA',
    name        VARCHAR(64)     NOT NULL                COMMENT '技能组名称',
    biz_id      BIGINT UNSIGNED NULL                    COMMENT '归属业务线，NULL 表示通用组',
    idc_id      BIGINT UNSIGNED NULL                    COMMENT '归属机房，NULL 表示不限机房',
    enabled     TINYINT         NOT NULL DEFAULT 1      COMMENT '1 启用 0 停用',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_group_code (code),
    KEY idx_group_scope (biz_id, idc_id, enabled)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '工单技能组（Java 属主）';

CREATE TABLE IF NOT EXISTS ticket_handler_duty (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    group_id    BIGINT UNSIGNED NOT NULL                COMMENT '技能组',
    user_id     BIGINT UNSIGNED NOT NULL                COMMENT '值班人',
    user_name   VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '值班人显示名快照',
    slot_start  DATETIME        NOT NULL                COMMENT '值班开始（UTC）',
    slot_end    DATETIME        NOT NULL                COMMENT '值班结束（UTC）',
    enabled     TINYINT         NOT NULL DEFAULT 1      COMMENT '1 启用 0 停用',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_duty_group_slot (group_id, slot_start, slot_end, enabled),
    KEY idx_duty_user (user_id, slot_start)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '技能组值班表（Java 属主）';

-- -----------------------------------------------------------------------------
-- 五、P5 门禁自测（可复现）
-- -----------------------------------------------------------------------------
-- 1) 非法流转被拒：对 PENDING_DISPATCH 的工单直接执行 CLOSE，应返回 409 且
--    ticket.status 与 ticket_operation 均无变化
--    SELECT status FROM ticket WHERE ticket_no = ?;
--    SELECT COUNT(*) FROM ticket_operation WHERE ticket_no = ? AND action = 'CLOSE';  -- 期望 0
-- 2) 每次合法流转留痕：推进一次后
--    SELECT from_status, to_status, action, operator_id, remark FROM ticket_operation
--     WHERE ticket_no = ? ORDER BY id;   -- 期望逐条可追溯且 remark 非空
-- 3) 并发防护：同一工单两次并发流转，只有一次 version 命中
--    SELECT version FROM ticket WHERE ticket_no = ?;   -- 期望只 +1
-- 4) SLA 到期时刻按策略生成：
--    SELECT t.priority, t.created_at, t.sla_response_due_at, p.response_minutes
--      FROM ticket t JOIN ticket_sla_policy p ON p.priority = t.priority
--     WHERE t.ticket_no = ?;   -- 期望 due = created + response_minutes
-- 5) 缺要素降级：无技能组/无值班人时应
--    SELECT dispatch_mode, dispatch_reason, status FROM ticket WHERE ticket_no = ?;
--    -- 期望 dispatch_mode = 'MANUAL'，status 仍为 'PENDING_DISPATCH'
