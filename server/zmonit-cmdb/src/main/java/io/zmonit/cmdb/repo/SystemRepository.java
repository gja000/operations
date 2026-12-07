package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 权限维护数据访问（FR-OM-27/28）。
 *
 * <p>只读写 {@code sys_*} 五张表，属本服务（权限审计域）所有。
 * 判定逻辑仍在 {@code AuthService}，本层不参与鉴权，避免出现第二套判定口径。</p>
 */
@Repository
public class SystemRepository {

    private final JdbcTemplate jdbc;

    public SystemRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ 用户

    public record UserRow(long id, String username, String displayName, long deptId,
                          String deptName, String mobile, String email, int status) {
    }

    public List<UserRow> listUsers(String keyword, int limit) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (u.username LIKE ? OR u.display_name LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
        }
        args.add(limit);
        return jdbc.query("SELECT u.id, u.username, u.display_name, u.dept_id,"
                        + " COALESCE(d.name, '') AS dept_name, u.mobile, u.email, u.status"
                        + " FROM sys_user u LEFT JOIN org_department d ON d.id = u.dept_id"
                        + " WHERE " + where + " ORDER BY u.id ASC LIMIT ?",
                (rs, i) -> new UserRow(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name"), rs.getLong("dept_id"), rs.getString("dept_name"),
                        rs.getString("mobile"), rs.getString("email"), rs.getInt("status")),
                args.toArray());
    }

    public Optional<UserRow> findUser(long id) {
        return jdbc.query("SELECT u.id, u.username, u.display_name, u.dept_id,"
                        + " COALESCE(d.name, '') AS dept_name, u.mobile, u.email, u.status"
                        + " FROM sys_user u LEFT JOIN org_department d ON d.id = u.dept_id"
                        + " WHERE u.id = ?",
                (rs, i) -> new UserRow(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name"), rs.getLong("dept_id"), rs.getString("dept_name"),
                        rs.getString("mobile"), rs.getString("email"), rs.getInt("status")), id)
                .stream().findFirst();
    }

    // ------------------------------------------------------------------ 角色

    public record RoleRow(long id, String code, String name, boolean builtin, String remark) {
    }

    public List<RoleRow> listRoles() {
        return jdbc.query("SELECT id, code, name, is_builtin, remark FROM sys_role ORDER BY id ASC",
                (rs, i) -> new RoleRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getInt("is_builtin") == 1, rs.getString("remark")));
    }

    public Optional<RoleRow> findRole(long id) {
        return jdbc.query("SELECT id, code, name, is_builtin, remark FROM sys_role WHERE id = ?",
                (rs, i) -> new RoleRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getInt("is_builtin") == 1, rs.getString("remark")), id)
                .stream().findFirst();
    }

    // ------------------------------------------------------------------ 权限字典

    public record PermissionRow(long id, String code, String name, String module, String type) {
    }

    public List<PermissionRow> listPermissions() {
        return jdbc.query("SELECT id, code, name, module, type FROM sys_permission"
                        + " ORDER BY module ASC, code ASC",
                (rs, i) -> new PermissionRow(rs.getLong("id"), rs.getString("code"),
                        rs.getString("name"), rs.getString("module"), rs.getString("type")));
    }

    // ------------------------------------------------------------------ 关联查询

    public List<Long> roleIdsOfUser(long userId) {
        return jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id = ? ORDER BY role_id",
                Long.class, userId);
    }

    public List<Long> permissionIdsOfRole(long roleId) {
        return jdbc.queryForList("SELECT permission_id FROM sys_role_permission WHERE role_id = ?"
                + " ORDER BY permission_id", Long.class, roleId);
    }

    public List<String> permissionCodesOfRole(long roleId) {
        return jdbc.queryForList("SELECT p.code FROM sys_role_permission rp"
                + " JOIN sys_permission p ON p.id = rp.permission_id"
                + " WHERE rp.role_id = ? ORDER BY p.code", String.class, roleId);
    }

    /** 按权限 ID 反查权限码（用于提交前的自锁校验） */
    public List<String> permissionCodesByIds(List<Long> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>(permissionIds);
        String placeholders = String.join(",", java.util.Collections.nCopies(permissionIds.size(), "?"));
        return jdbc.queryForList("SELECT code FROM sys_permission WHERE id IN (" + placeholders + ")",
                String.class, args.toArray());
    }

    public record ScopeRow(long id, long roleId, String scopeType, long scopeId, String scopeName) {
    }

    public List<ScopeRow> scopesOfRole(long roleId) {
        return jdbc.query("SELECT s.id, s.role_id, s.scope_type, s.scope_id,"
                        + " COALESCE(d.name, b.name, i.name, '') AS scope_name"
                        + " FROM sys_role_data_scope s"
                        + " LEFT JOIN org_department d ON s.scope_type = 'ORG' AND d.id = s.scope_id"
                        + " LEFT JOIN cmdb_biz b ON s.scope_type = 'BIZ' AND b.id = s.scope_id"
                        + " LEFT JOIN cmdb_idc i ON s.scope_type = 'IDC' AND i.id = s.scope_id"
                        + " WHERE s.role_id = ? ORDER BY s.scope_type ASC, s.scope_id ASC",
                (rs, i) -> new ScopeRow(rs.getLong("id"), rs.getLong("role_id"),
                        rs.getString("scope_type"), rs.getLong("scope_id"), rs.getString("scope_name")),
                roleId);
    }

    // ------------------------------------------------------------------ 变更

    /**
     * 重建用户的角色集合。
     *
     * <p>先删后插而不是增量对比：角色集合规模很小（个位数），
     * 全量重建能避免「重复调用导致残留」这类问题，且在同一事务内完成。</p>
     */
    public void replaceUserRoles(long userId, List<Long> roleIds) {
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", userId);
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        List<Object[]> batch = new ArrayList<>();
        for (Long roleId : roleIds) {
            batch.add(new Object[]{userId, roleId});
        }
        jdbc.batchUpdate("INSERT IGNORE INTO sys_user_role (user_id, role_id) VALUES (?, ?)", batch);
    }

    public void replaceRolePermissions(long roleId, List<Long> permissionIds) {
        jdbc.update("DELETE FROM sys_role_permission WHERE role_id = ?", roleId);
        if (permissionIds == null || permissionIds.isEmpty()) {
            return;
        }
        List<Object[]> batch = new ArrayList<>();
        for (Long pid : permissionIds) {
            batch.add(new Object[]{roleId, pid});
        }
        jdbc.batchUpdate("INSERT IGNORE INTO sys_role_permission (role_id, permission_id) VALUES (?, ?)", batch);
    }

    public void replaceRoleScopes(long roleId, List<String[]> scopes) {
        jdbc.update("DELETE FROM sys_role_data_scope WHERE role_id = ?", roleId);
        if (scopes == null || scopes.isEmpty()) {
            return;
        }
        List<Object[]> batch = new ArrayList<>();
        for (String[] s : scopes) {
            batch.add(new Object[]{roleId, s[0], Long.parseLong(s[1])});
        }
        jdbc.batchUpdate("INSERT IGNORE INTO sys_role_data_scope (role_id, scope_type, scope_id) VALUES (?,?,?)",
                batch);
    }

    /** 数据范围可选项：组织 / 业务线 / 机房 */
    public record ScopeOption(String scopeType, long id, String name) {
    }

    public List<ScopeOption> scopeOptions() {
        List<ScopeOption> out = new ArrayList<>();
        out.addAll(jdbc.query("SELECT id, name FROM org_department ORDER BY id",
                (rs, i) -> new ScopeOption("ORG", rs.getLong("id"), rs.getString("name"))));
        out.addAll(jdbc.query("SELECT id, name FROM cmdb_biz ORDER BY id",
                (rs, i) -> new ScopeOption("BIZ", rs.getLong("id"), rs.getString("name"))));
        out.addAll(jdbc.query("SELECT id, name FROM cmdb_idc ORDER BY id",
                (rs, i) -> new ScopeOption("IDC", rs.getLong("id"), rs.getString("name"))));
        return out;
    }

    /** 统计某角色下的用户数，用于「删除/削弱角色前的影响面提示」 */
    public long countUsersOfRole(long roleId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user_role WHERE role_id = ?", Long.class, roleId);
        return n == null ? 0 : n;
    }
}
