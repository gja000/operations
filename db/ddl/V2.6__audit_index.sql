-- =============================================================================
-- V2.6 审计检索副本重建（Elasticsearch）权限
--
-- 依据：§8.6 审计留存、§0.10「Elasticsearch 索引可删并按 MySQL 全量回灌重建」、
--       CHK-STK-04（删索引后可按 MySQL 回灌重建且检索结果一致）。
--
-- 边界：
--   1. 审计主存仍是 MySQL 的 sys_audit_log，本迁移不新增主存表、不提供删除审计数据入口（IR-05）；
--   2. Elasticsearch 只承载可重建的检索副本，重建脚本读 MySQL 写 ES，方向单一；
--   3. 重建属执行类运维操作，故新增独立权限码，不并入 audit:view（查看 ≠ 可重建）。
-- =============================================================================

INSERT IGNORE INTO sys_permission (code, name, module, type) VALUES
    ('audit:index', '审计检索副本重建', 'audit', 'ACTION');

-- 仅系统管理员可触发全量重建；审计员（AUDITOR）保持只读，避免既查又改影响证据独立性
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT 1, id FROM sys_permission WHERE code = 'audit:index';
