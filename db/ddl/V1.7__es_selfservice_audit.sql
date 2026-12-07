-- =============================================================================
-- V1.7 员工自助端（P7，FR-ES-01~12）+ 完成确认与满意度（FR-OM-14/FR-ES-09）
--      + 审计基础表（P8 前置，IR-05）
--
-- 设计要点：
--   1. 报障与服务申请产生的工单统一落 ticket 表，与告警转单同池排队（IR-06），
--      本文件不建任何「自助单流转通道」；
--   2. 进度跟踪不建独立状态：ES-07 的进度直接读 ticket.status；
--   3. 完成确认与满意度评价单独成表、单独动作，不并入工单关闭（FR-OM-14）；
--   4. 审计表只 INSERT：不提供 UPDATE/DELETE 入口，留存期可配（IR-05）。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- -----------------------------------------------------------------------------
-- 零、工单主表补提单人（FR-ES-01/03：员工只能看到自己的单据）
-- 归属仍以 dept/biz/idc 为准做数据范围过滤，reporter_id 只用于「我的单据」与确认评价校验。
-- -----------------------------------------------------------------------------
SET @need_reporter = (SELECT COUNT(*) = 0 FROM information_schema.COLUMNS
                       WHERE TABLE_SCHEMA = DATABASE()
                         AND TABLE_NAME = 'ticket'
                         AND COLUMN_NAME = 'reporter_id');

SET @reporter_sql = IF(@need_reporter,
    'ALTER TABLE ticket
        ADD COLUMN reporter_id   BIGINT UNSIGNED NULL          COMMENT ''提单人，自助报障/服务申请必填'',
        ADD COLUMN reporter_name VARCHAR(64)  NOT NULL DEFAULT '''' COMMENT ''提单人显示名快照'',
        ADD KEY idx_ticket_reporter (reporter_id, created_at)',
    'SELECT ''ticket 提单人字段已存在，跳过扩列'' AS msg');

PREPARE stmt_reporter FROM @reporter_sql;
EXECUTE stmt_reporter;
DEALLOCATE PREPARE stmt_reporter;

-- -----------------------------------------------------------------------------
-- 一、故障类型（FR-ES-01：枚举可配，管理端可增删停用）
-- 初始集仅为常见分类，可随时调整；不预置任何业务单据。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS es_fault_type (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code       VARCHAR(32)     NOT NULL                COMMENT '类型编码',
    name       VARCHAR(64)     NOT NULL                COMMENT '展示名称',
    sort_no    INT             NOT NULL DEFAULT 100    COMMENT '排序，小的在前',
    enabled    TINYINT         NOT NULL DEFAULT 1      COMMENT '1 启用 0 停用',
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_fault_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '自助报障故障类型（Java 属主）';

INSERT IGNORE INTO es_fault_type (code, name, sort_no, enabled) VALUES
    ('HARDWARE', '硬件故障', 10, 1),
    ('SOFTWARE', '软件故障', 20, 1),
    ('NETWORK',  '网络故障', 30, 1),
    ('ACCOUNT',  '账号与权限', 40, 1),
    ('OTHER',    '其他', 90, 1);

-- -----------------------------------------------------------------------------
-- 二、完成确认与满意度评价（FR-OM-14 后半 / FR-ES-09）
-- 一单一评；评价人只能是提单人，不可代填、不可跳过（唯一键 + 服务层校验）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ticket_acceptance (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_no      VARCHAR(32)     NOT NULL              COMMENT '工单号',
    confirmer_id   BIGINT UNSIGNED NOT NULL              COMMENT '确认人（提单人或其上级）',
    confirmer_name VARCHAR(64)     NOT NULL DEFAULT ''   COMMENT '确认人显示名快照',
    satisfied      TINYINT         NOT NULL              COMMENT '1 满意 0 不满意',
    rating         TINYINT         NULL                  COMMENT '满意度 1-5，允许不填',
    comment        VARCHAR(500)    NOT NULL DEFAULT ''   COMMENT '评价内容',
    created_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_accept_ticket (ticket_no),
    KEY idx_accept_confirmer (confirmer_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '工单完成确认与评价（Java 属主，只增不改）';

-- -----------------------------------------------------------------------------
-- 三、催办（FR-ES-07：有频次控制，防刷）
-- 频控窗口由配置 zmonit.es.urge-interval-minutes 控制，不在表里写死
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ticket_urge (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_no  VARCHAR(32)     NOT NULL,
    user_id    BIGINT UNSIGNED NOT NULL,
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_urge_lookup (ticket_no, user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '工单催办记录（Java 属主，只增不改）';

-- -----------------------------------------------------------------------------
-- 四、服务目录 / 申请模板（FR-ES-04、FR-ES-12 的 SLA 说明）
-- 不预置业务目录：由管理端维护，未配置时自助端显式提示「暂未开放申请」
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS es_service_catalog (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code          VARCHAR(32)     NOT NULL              COMMENT '目录编码',
    name          VARCHAR(64)     NOT NULL,
    category      VARCHAR(32)     NOT NULL DEFAULT ''   COMMENT '分类（账号/资源/软件…）',
    description   VARCHAR(500)    NOT NULL DEFAULT ''   COMMENT '服务说明',
    sla_note      VARCHAR(500)    NOT NULL DEFAULT ''   COMMENT 'SLA 说明（响应/交付时限的人类可读描述）',
    need_approval TINYINT         NOT NULL DEFAULT 1    COMMENT '1 需审批（IR-04 前置） 0 免审',
    enabled       TINYINT         NOT NULL DEFAULT 1,
    sort_no       INT             NOT NULL DEFAULT 100,
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_catalog_code (code),
    KEY idx_catalog_enabled (enabled, sort_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '员工自助服务目录（Java 属主）';

-- -----------------------------------------------------------------------------
-- 五、服务申请单（FR-ES-04~06）
-- status 是「申请」自身的生命周期，与工单状态解耦但通过 ticket_no 关联展示
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS es_service_request (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    request_no     VARCHAR(32)     NOT NULL              COMMENT '申请单号',
    catalog_code   VARCHAR(32)     NOT NULL              COMMENT '服务目录编码',
    applicant_id   BIGINT UNSIGNED NOT NULL,
    applicant_name VARCHAR(64)     NOT NULL DEFAULT '',
    dept_id        BIGINT UNSIGNED NULL                  COMMENT '申请人组织，用于数据范围',
    form_json      JSON            NULL                  COMMENT '申请表单内容（键值对）',
    status         VARCHAR(16)     NOT NULL              COMMENT 'APPROVING/APPROVED/REJECTED/CANCELED',
    approver_id    BIGINT UNSIGNED NOT NULL              COMMENT '指定审批人（提交时确定）',
    approver_name  VARCHAR(64)     NOT NULL DEFAULT '',
    ticket_no      VARCHAR(32)     NOT NULL DEFAULT ''   COMMENT '审批通过后生成的工单号',
    created_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at    DATETIME        NULL                  COMMENT '审批终结时刻',
    PRIMARY KEY (id),
    UNIQUE KEY uk_request_no (request_no),
    KEY idx_request_applicant (applicant_id, created_at),
    KEY idx_request_approver (approver_id, status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '员工自助服务申请单（Java 属主）';

-- -----------------------------------------------------------------------------
-- 六、审批记录（IR-04：审批与执行留痕，意见必填）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS es_service_approval (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    request_no    VARCHAR(32)     NOT NULL,
    step          INT             NOT NULL DEFAULT 1  COMMENT '审批步序（当前单步，预留多级）',
    approver_id   BIGINT UNSIGNED NOT NULL,
    approver_name VARCHAR(64)     NOT NULL DEFAULT '',
    action        VARCHAR(16)     NOT NULL            COMMENT 'APPROVE/REJECT/CANCEL',
    opinion       VARCHAR(500)    NOT NULL DEFAULT '',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_approval_request (request_no, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '服务申请审批留痕（Java 属主，只增不改）';

-- -----------------------------------------------------------------------------
-- 七、帮助中心知识条目（FR-ES-10~12：只读检索，不产生工单）
-- 不预置内容：避免编造运维知识；由管理端维护
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS es_kb_article (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code       VARCHAR(32)     NOT NULL,
    title      VARCHAR(200)    NOT NULL,
    category   VARCHAR(32)     NOT NULL DEFAULT '',
    content    MEDIUMTEXT      NOT NULL,
    enabled    TINYINT         NOT NULL DEFAULT 1,
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_code (code),
    KEY idx_kb_enabled (enabled, category)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '帮助中心知识条目（Java 属主）';

-- -----------------------------------------------------------------------------
-- 八、个人消息设置（FR-ES-12）
-- 只存偏好，不存联系方式；缺省行表示使用默认策略
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS es_user_setting (
    user_id          BIGINT UNSIGNED NOT NULL,
    notify_ticket    TINYINT         NOT NULL DEFAULT 1 COMMENT '工单进度通知',
    notify_approval  TINYINT         NOT NULL DEFAULT 1 COMMENT '审批结果通知',
    notify_announce  TINYINT         NOT NULL DEFAULT 1 COMMENT '公告通知',
    updated_at       DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '员工消息偏好（Java 属主）';

-- -----------------------------------------------------------------------------
-- 九、审计日志（IR-05：只 INSERT，不提供删除入口；留存期可配且不少于 6 个月）
--
-- 除本表外不建任何删除入口；归档通过分区迁移实现，禁止 DELETE。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS sys_audit_log (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    actor_id    BIGINT UNSIGNED NOT NULL                COMMENT '操作主体',
    actor_name  VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '主体显示名快照',
    action      VARCHAR(32)     NOT NULL                COMMENT 'LOGIN/TICKET_CLOSE/SCRIPT_EXEC/GRANT_CHANGE/CONFIG_CHANGE…',
    target_type VARCHAR(32)     NOT NULL DEFAULT ''     COMMENT '对象类型',
    target_id   VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '对象标识（工单号/脚本号/用户 ID）',
    detail      VARCHAR(1000)   NOT NULL DEFAULT ''     COMMENT '动作摘要，禁止写凭据明文',
    result      VARCHAR(16)     NOT NULL DEFAULT 'OK'   COMMENT 'OK/FAIL',
    terminal    VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '来源终端（IP / 端标识）',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时刻（UTC）',
    PRIMARY KEY (id),
    KEY idx_audit_actor (actor_id, created_at),
    KEY idx_audit_action (action, created_at),
    KEY idx_audit_target (target_type, target_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '审计日志（Java 属主，只增不改不删，IR-05）';

-- -----------------------------------------------------------------------------
-- 十、自测清单（可复现）
-- -----------------------------------------------------------------------------
-- 1) 报障同池：自助提交后工单出现在 OM 工单中心列表
--    SELECT ticket_no, source_type, priority, status FROM ticket WHERE source_type = 'SELF_SERVICE' ORDER BY id DESC LIMIT 1;
-- 2) 进度一致：自助端进度直接取 ticket.status，不存在第二套状态
--    SELECT status FROM ticket WHERE ticket_no = ?;
-- 3) 催办频控：同一用户同一工单在窗口内只能催办一次
--    SELECT COUNT(*) FROM ticket_urge WHERE ticket_no = ? AND user_id = ? AND created_at > ?;
-- 4) 一单一评：重复提交完成确认应触发 uk_accept_ticket 冲突并被服务层拒绝
--    SELECT COUNT(*) FROM ticket_acceptance WHERE ticket_no = ?;  -- 期望 1
-- 5) 审批留痕：审批通过后申请单与审批记录同时落地
--    SELECT r.request_no, r.status, r.ticket_no, a.action, a.opinion FROM es_service_request r
--      LEFT JOIN es_service_approval a ON a.request_no = r.request_no WHERE r.request_no = ?;
-- 6) 审计只增：库账号不应具备 sys_audit_log 的 UPDATE/DELETE 权限（部署校验项）
--    SHOW GRANTS FOR CURRENT_USER();
