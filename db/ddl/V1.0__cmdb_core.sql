-- =============================================================================
-- ZMONIT 一体化运维平台 - P1 数据底座（CMDB + 组织权限）
-- 版本：V1.0    日期：2026-12-04
-- 目标库：operations（MySQL 8.0+，utf8mb4）
-- 依据：需求文档 §4 角色与权限、§6.2 FR-OM-18/19/20、FR-OM-27/28、§9.1 核心数据实体
--      AGENTS.md §0.7 P1 门禁（台账可增删改查、依赖正反可查、按组织/业务线/机房筛选符合授权）
--      AGENTS.md §0.10 MySQL 规约（utf8mb4、UTC 时间、主键不可复用、高频过滤字段建索引、禁 SELECT *）
-- 说明：本阶段只建"底座"表；指标、告警、工单、巡检、执行日志、审计等表按 P2-P8 各自 DDL 增量创建。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- -----------------------------------------------------------------------------
-- 一、组织 / 用户 / 角色 / 数据权限（FR-OM-27、FR-OM-28，IR-10 双条件校验基础）
-- -----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS org_department (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键，不可变不复用',
    code        VARCHAR(64)     NOT NULL                COMMENT '组织编码，全局唯一',
    name        VARCHAR(128)    NOT NULL                COMMENT '组织名称',
    parent_id   BIGINT UNSIGNED NOT NULL DEFAULT 0      COMMENT '上级组织，0 为根',
    path        VARCHAR(255)    NOT NULL DEFAULT ''     COMMENT '层级路径，形如 /1/3/，用于子树查询',
    level       TINYINT         NOT NULL DEFAULT 1      COMMENT '层级，从 1 开始',
    status      TINYINT         NOT NULL DEFAULT 1      COMMENT '1 启用 / 0 停用',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_org_code (code),
    KEY idx_org_parent (parent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '组织架构';

CREATE TABLE IF NOT EXISTS sys_user (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    username      VARCHAR(64)     NOT NULL COMMENT '登录账号，全局唯一',
    display_name  VARCHAR(128)    NOT NULL COMMENT '显示名',
    password_hash VARCHAR(100)    NOT NULL DEFAULT '' COMMENT 'bcrypt 摘要，禁止明文；空串表示未初始化口令',
    mobile        VARCHAR(32)     NOT NULL DEFAULT '' COMMENT '手机号，展示与导出需脱敏',
    email         VARCHAR(128)    NOT NULL DEFAULT '',
    dept_id       BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '所属组织，数据可见范围依据之一',
    status        TINYINT         NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用 / 2 锁定',
    mfa_enabled   TINYINT         NOT NULL DEFAULT 0 COMMENT '是否开启多因子',
    last_login_at DATETIME        NULL COMMENT '最近登录时间（UTC）',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_username (username),
    KEY idx_user_dept (dept_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '平台用户';

CREATE TABLE IF NOT EXISTS sys_role (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code       VARCHAR(64)     NOT NULL COMMENT '角色编码，全局唯一',
    name       VARCHAR(128)    NOT NULL,
    is_builtin TINYINT         NOT NULL DEFAULT 0 COMMENT '1 系统内置不可删',
    remark     VARCHAR(255)    NOT NULL DEFAULT '',
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '角色';

CREATE TABLE IF NOT EXISTS sys_permission (
    id      BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code    VARCHAR(96)     NOT NULL COMMENT '权限码，形如 cmdb:asset:write',
    name    VARCHAR(128)    NOT NULL,
    module  VARCHAR(64)     NOT NULL COMMENT '所属模块：monitor/alert/ticket/inspect/cmdb/automation/report/audit',
    type    VARCHAR(16)     NOT NULL DEFAULT 'ACTION' COMMENT 'MENU 菜单 / ACTION 操作',
    PRIMARY KEY (id),
    UNIQUE KEY uk_perm_code (code),
    KEY idx_perm_module (module)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '权限点';

CREATE TABLE IF NOT EXISTS sys_role_permission (
    role_id       BIGINT UNSIGNED NOT NULL,
    permission_id BIGINT UNSIGNED NOT NULL,
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (role_id, permission_id),
    KEY idx_rp_perm (permission_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '角色-权限';

CREATE TABLE IF NOT EXISTS sys_user_role (
    user_id    BIGINT UNSIGNED NOT NULL,
    role_id    BIGINT UNSIGNED NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, role_id),
    KEY idx_ur_role (role_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '用户-角色';

CREATE TABLE IF NOT EXISTS sys_role_data_scope (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    role_id    BIGINT UNSIGNED NOT NULL,
    scope_type VARCHAR(16)     NOT NULL COMMENT 'ORG 组织 / BIZ 业务线 / IDC 机房',
    scope_id   BIGINT UNSIGNED NOT NULL COMMENT '对应 scope_type 的实体主键',
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_scope (role_id, scope_type, scope_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '角色数据可见范围（IR-10：角色权限 + 数据范围双条件）';

-- -----------------------------------------------------------------------------
-- 二、CMDB 主数据（FR-OM-18 台账、FR-OM-19 配置项与依赖拓扑、FR-OM-20 变更追溯）
-- -----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS cmdb_idc (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code       VARCHAR(64)     NOT NULL COMMENT '机房编码，全局唯一',
    name       VARCHAR(128)    NOT NULL,
    region     VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '地域',
    status     TINYINT         NOT NULL DEFAULT 1,
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_idc_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '机房分区';

CREATE TABLE IF NOT EXISTS cmdb_biz (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    code          VARCHAR(64)     NOT NULL COMMENT '业务线编码，全局唯一',
    name          VARCHAR(128)    NOT NULL,
    dept_id       BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '归属组织',
    owner_user_id BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '业务负责人',
    status        TINYINT         NOT NULL DEFAULT 1,
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_biz_code (code),
    KEY idx_biz_dept (dept_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '业务线';

CREATE TABLE IF NOT EXISTS cmdb_ci (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ci_no           VARCHAR(64)     NOT NULL COMMENT '资产编号（业务唯一键，探针清单回写以此幂等）',
    ci_type         VARCHAR(24)     NOT NULL COMMENT 'APPLICATION/HOST/DATABASE/MIDDLEWARE/NETWORK/STORAGE/OTHER',
    name            VARCHAR(128)    NOT NULL COMMENT '资产名称',
    model           VARCHAR(128)    NOT NULL DEFAULT '' COMMENT '型号/版本',
    ip              VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '管理 IP',
    sn              VARCHAR(128)    NOT NULL DEFAULT '' COMMENT '序列号',
    os_type         VARCHAR(32)     NOT NULL DEFAULT '' COMMENT 'Linux/Windows/网络设备系统',
    dept_id         BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '归属组织（数据范围过滤）',
    biz_id          BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '归属业务线（数据范围过滤）',
    idc_id          BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '归属机房（数据范围过滤）',
    owner_user_id   BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '责任人',
    level           TINYINT         NOT NULL DEFAULT 3 COMMENT '重要级别 1-4，1 最高',
    status          VARCHAR(16)     NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/ALERT/OFFLINE/MAINTENANCE',
    health_score    TINYINT         NOT NULL DEFAULT 100 COMMENT '健康分 0-100，巡检与告警回写',
    source          VARCHAR(16)     NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL 人工登记 / AUTO 探针发现',
    locked_fields   VARCHAR(512)    NOT NULL DEFAULT '' COMMENT '人工保护字段，逗号分隔；自动回写不得覆盖（FR-CE-03）',
    version         INT             NOT NULL DEFAULT 1 COMMENT '版本号，每次变更 +1',
    last_seen_at    DATETIME        NULL COMMENT '最近一次被探针发现的 UTC 时间',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ci_no (ci_no),
    KEY idx_ci_type_status (ci_type, status),
    KEY idx_ci_dept (dept_id),
    KEY idx_ci_biz (biz_id),
    KEY idx_ci_idc (idc_id),
    KEY idx_ci_ip (ip)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '配置项/资产台账';

CREATE TABLE IF NOT EXISTS cmdb_ci_attr (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ci_id        BIGINT UNSIGNED NOT NULL,
    attr_key     VARCHAR(64)     NOT NULL COMMENT '扩展属性键',
    attr_value   VARCHAR(1024)   NOT NULL DEFAULT '',
    value_source VARCHAR(16)     NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/AUTO，人工值不被自动回写覆盖',
    updated_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ci_attr (ci_id, attr_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '配置项扩展属性';

CREATE TABLE IF NOT EXISTS cmdb_ci_relation (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    from_ci_id    BIGINT UNSIGNED NOT NULL COMMENT '上游/依赖方',
    to_ci_id      BIGINT UNSIGNED NOT NULL COMMENT '下游/被依赖方',
    relation_type VARCHAR(32)     NOT NULL DEFAULT 'DEPENDS_ON' COMMENT 'DEPENDS_ON/RUNS_ON/CONNECTS_TO',
    source        VARCHAR(16)     NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/AUTO（探针拓扑发现）',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_relation (from_ci_id, to_ci_id, relation_type),
    KEY idx_rel_to (to_ci_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '配置项依赖关系（正向：我依赖谁；反向：谁依赖我）';

CREATE TABLE IF NOT EXISTS cmdb_ci_change (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ci_id            BIGINT UNSIGNED NOT NULL,
    change_type      VARCHAR(24)     NOT NULL COMMENT 'CREATE/UPDATE/DELETE/RELATION/IMPORT',
    before_json      JSON            NULL COMMENT '变更前快照',
    after_json       JSON            NULL COMMENT '变更后快照',
    operator_user_id BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '操作人',
    ticket_id        BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '关联工单（FR-OM-20）',
    remark           VARCHAR(255)    NOT NULL DEFAULT '',
    created_at       DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_change_ci (ci_id, created_at),
    KEY idx_change_ticket (ticket_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '配置项变更记录';

CREATE TABLE IF NOT EXISTS cmdb_ci_version (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ci_id            BIGINT UNSIGNED NOT NULL,
    version          INT             NOT NULL COMMENT '版本号，与 cmdb_ci.version 对应',
    snapshot_json    JSON            NOT NULL COMMENT '版本快照',
    operator_user_id BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at       DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ci_version (ci_id, version)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '配置项版本审计';

-- -----------------------------------------------------------------------------
-- 三、P1 种子数据（仅用于打底与自测，生产由初始化脚本与真实发现流程写入）
-- -----------------------------------------------------------------------------

INSERT IGNORE INTO org_department (id, code, name, parent_id, path, level) VALUES
    (1, 'ROOT',      'ZMONIT 集团',   0, '/1/',    1),
    (2, 'INFRA',     '基础架构部',     1, '/1/2/',  2),
    (3, 'APPDEP',    '应用研发部',     1, '/1/3/',  2),
    (4, 'FINANCE',   '财务部',         1, '/1/4/',  2);

INSERT IGNORE INTO cmdb_idc (id, code, name, region) VALUES
    (1, 'SH-CORE',  '上海核心机房', '华东'),
    (2, 'BJ-CLOUD', '北京云资源池', '华北'),
    (3, 'GZ-DR',    '广州灾备中心', '华南');

INSERT IGNORE INTO cmdb_biz (id, code, name, dept_id) VALUES
    (1, 'TRADE', '交易核心', 2),
    (2, 'ORDER', '订单服务', 3),
    (3, 'MAIL',  '邮件服务', 0);

INSERT IGNORE INTO sys_role (id, code, name, is_builtin, remark) VALUES
    (1, 'SYS_ADMIN',     '系统管理员',   1, '全部模块与配置'),
    (2, 'OPS_MANAGER',   '运维经理',     1, '所辖业务线读写'),
    (3, 'OPS_ENGINEER',  '运维工程师',   1, '监控/告警/工单/巡检/自动化/CMDB/报表'),
    (4, 'DUTY',          '值班人员',     1, '监控/告警/工单'),
    (5, 'AUDITOR',       '审计员',       1, '审计日志与报表只读'),
    (6, 'EMPLOYEE',      '普通员工',     1, '仅员工自助端');

INSERT IGNORE INTO sys_permission (code, name, module, type) VALUES
    ('monitor:view',      '查看监控',       'monitor',    'MENU'),
    ('alert:view',        '查看告警',       'alert',      'MENU'),
    ('alert:handle',      '确认与处置告警', 'alert',      'ACTION'),
    ('ticket:view',       '查看工单',       'ticket',     'MENU'),
    ('ticket:dispatch',   '派单与转派',     'ticket',     'ACTION'),
    ('ticket:close',      '关闭工单',       'ticket',     'ACTION'),
    ('inspect:manage',    '巡检计划管理',   'inspect',    'ACTION'),
    ('cmdb:view',         '查看资产',       'cmdb',       'MENU'),
    ('cmdb:write',        '维护资产',       'cmdb',       'ACTION'),
    ('automation:execute','执行脚本',       'automation', 'ACTION'),
    ('automation:approve','审批敏感操作',   'automation', 'ACTION'),
    ('report:view',       '查看报表',       'report',     'MENU'),
    ('audit:view',        '查看审计日志',   'audit',      'MENU');

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 1, id FROM sys_permission;

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 2, id FROM sys_permission WHERE code NOT IN ('automation:approve');

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 3, id FROM sys_permission
WHERE code IN ('monitor:view','alert:view','alert:handle','ticket:view','ticket:dispatch',
               'inspect:manage','cmdb:view','cmdb:write','automation:execute','report:view');

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 4, id FROM sys_permission WHERE code IN ('monitor:view','alert:view','alert:handle','ticket:view','ticket:dispatch');

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 5, id FROM sys_permission WHERE code IN ('audit:view','report:view');

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 6, id FROM sys_permission WHERE code IN ('ticket:view');

INSERT IGNORE INTO sys_user (id, username, display_name, dept_id, mobile, email, status) VALUES
    (1, 'admin',      '陈曦', 2, '13800000001', 'chenxi@zmonit.io',  1),
    (2, 'ops01',      '王磊', 2, '13800000002', 'wanglei@zmonit.io', 1),
    (3, 'duty01',     '李静', 2, '13800000003', 'lijing@zmonit.io',  1),
    (4, 'auditor01',  '赵敏', 4, '13800000004', 'zhaomin@zmonit.io', 1),
    (5, 'employee01', '孙悦', 3, '13800000005', 'sunyue@zmonit.io',  1);

INSERT IGNORE INTO sys_user_role (user_id, role_id) VALUES
    (1, 1), (2, 3), (3, 4), (4, 5), (5, 6);

INSERT IGNORE INTO sys_role_data_scope (role_id, scope_type, scope_id) VALUES
    (3, 'ORG', 2),
    (3, 'IDC', 1),
    (4, 'ORG', 2),
    (5, 'ORG', 4);

-- 台账样例：一条完整依赖链 应用 → 主机 → 数据库 / 网络设备
INSERT IGNORE INTO cmdb_ci
    (id, ci_no, ci_type, name, model, ip, os_type, dept_id, biz_id, idc_id, owner_user_id, level, status, health_score, source, locked_fields)
VALUES
    (1, 'APP-trade',        'APPLICATION', '交易核心服务',      'Go 1.25 / 8 实例',  '',             '',        2, 1, 1, 1, 1, 'RUNNING', 96, 'MANUAL', 'name,owner_user_id'),
    (2, 'HOST-trade-01',    'HOST',        'trade-app-01',      '32C/128G/2T SSD',  '10.20.3.11',   'Linux',    2, 1, 1, 2, 1, 'RUNNING', 98, 'AUTO',   ''),
    (3, 'DB-oracle-02',     'DATABASE',    'db-prod-oracle-02', 'Oracle 19c 主备',  '10.20.5.2',    'Linux',    2, 1, 2, 3, 1, 'ALERT',   82, 'AUTO',   ''),
    (4, 'NET-core-07',      'NETWORK',     'switch-core-07',    '48 口万兆',        '10.20.1.7',    'SwitchOS', 2, 0, 3, 2, 2, 'RUNNING', 99, 'AUTO',   ''),
    (5, 'APP-order',        'APPLICATION', '订单服务',          'Go 1.25 / 8 副本', '',             '',        3, 2, 1, 1, 2, 'RUNNING', 94, 'MANUAL', 'name');

INSERT IGNORE INTO cmdb_ci_relation (from_ci_id, to_ci_id, relation_type, source) VALUES
    (1, 2, 'RUNS_ON',    'MANUAL'),
    (1, 3, 'DEPENDS_ON', 'MANUAL'),
    (2, 4, 'CONNECTS_TO','AUTO'),
    (5, 4, 'CONNECTS_TO','AUTO');

INSERT IGNORE INTO cmdb_ci_attr (ci_id, attr_key, attr_value, value_source) VALUES
    (1, 'env',        'prod',  'MANUAL'),
    (1, 'replicas',   '8',     'AUTO'),
    (3, 'db_version', '19.3',  'AUTO'),
    (3, 'conn_limit', '2000',  'MANUAL');
