-- =============================================================================
-- V2.2 权限管理（FR-OM-27 用户角色 / FR-OM-28 组织权限）
--
-- 背景：sys_* 五张表在 V1.0 已建，RBAC 判定（AuthService）也早已生效，
--       缺的是「维护侧」——把用户、角色、权限、数据范围做成可运维的界面与接口，
--       而不是靠 DBA 直改库表。
--
-- 铁律：
--   - IR-10：授权必须同时具备角色权限与数据范围，本脚本只提供配置能力，
--     判定仍在服务端 AuthService，不做任何「配置即放行」的旁路；
--   - IR-05：授权变更属审计必埋点（GRANT_CHANGE），服务层写审计，不允许静默改权限；
--   - 内置角色不可删除（sys_role.is_builtin），避免运维误删把全员锁在门外。
-- =============================================================================

INSERT IGNORE INTO sys_permission (code, name, module, type) VALUES
    ('system:manage', '权限与授权管理', 'system', 'ACTION');

-- 系统管理员：全量权限（含新授权管理）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 1, id FROM sys_permission;

-- 运维负责人：可维护授权，但不可越权给自己加审批权（审批权只在系统管理员）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 2, id FROM sys_permission WHERE code = 'system:manage';
