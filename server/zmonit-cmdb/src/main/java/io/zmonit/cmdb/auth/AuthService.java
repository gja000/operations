package io.zmonit.cmdb.auth;

import io.zmonit.cmdb.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * P1 授权上下文装载。
 *
 * <p>数据库结构见 db/ddl/V1.0__cmdb_core.sql：sys_user / sys_user_role / sys_role_permission /
 * sys_permission / sys_role_data_scope / org_department。</p>
 *
 * <p>真实鉴权（JWT / SSO、网关令牌校验）在 P8 落地；本阶段以网关注入的 X-User-Id 模拟登录，
 * 但权限与数据范围判定逻辑本身即为最终形态，避免后续返工。</p>
 */
@Service
public class AuthService {

    private static final String SUPER_ADMIN_ROLE = "SYS_ADMIN";

    private final JdbcTemplate jdbc;

    public AuthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public CurrentUser load(long userId) {
        List<Map<String, Object>> users = jdbc.queryForList(
                "SELECT id, username, display_name, dept_id, status FROM sys_user WHERE id = ?", userId);
        if (users.isEmpty()) {
            throw ApiException.unauthorized("用户不存在或未登录");
        }
        Map<String, Object> user = users.get(0);
        int status = ((Number) user.get("status")).intValue();
        if (status != 1) {
            throw ApiException.forbidden("用户已被停用或锁定");
        }

        Set<String> roles = new HashSet<>(jdbc.queryForList(
                "SELECT r.code FROM sys_user_role ur JOIN sys_role r ON r.id = ur.role_id WHERE ur.user_id = ?",
                String.class, userId));

        Set<String> permissions = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT p.code
                  FROM sys_user_role ur
                  JOIN sys_role_permission rp ON rp.role_id = ur.role_id
                  JOIN sys_permission p ON p.id = rp.permission_id
                 WHERE ur.user_id = ?""", String.class, userId));

        Set<Long> scopeDepts = new HashSet<>();
        Set<Long> scopeBizs = new HashSet<>();
        Set<Long> scopeIdcs = new HashSet<>();

        List<Map<String, Object>> scopes = jdbc.queryForList("""
                SELECT s.scope_type, s.scope_id
                  FROM sys_role_data_scope s
                  JOIN sys_user_role ur ON ur.role_id = s.role_id
                 WHERE ur.user_id = ?""", userId);

        for (Map<String, Object> scope : scopes) {
            String type = String.valueOf(scope.get("scope_type"));
            long scopeId = ((Number) scope.get("scope_id")).longValue();
            switch (type) {
                case "ORG" -> scopeDepts.addAll(expandDeptSubtree(scopeId));
                case "BIZ" -> scopeBizs.add(scopeId);
                case "IDC" -> scopeIdcs.add(scopeId);
                default -> {
                    // 未知范围类型忽略，不放大权限
                }
            }
        }

        boolean superAdmin = roles.contains(SUPER_ADMIN_ROLE);
        return new CurrentUser(
                userId,
                String.valueOf(user.get("username")),
                String.valueOf(user.get("display_name")),
                user.get("dept_id") == null ? 0L : ((Number) user.get("dept_id")).longValue(),
                roles, permissions, superAdmin, scopeDepts, scopeBizs, scopeIdcs);
    }

    /** 组织范围按子树展开：授权某部门即覆盖其下级部门。 */
    private Set<Long> expandDeptSubtree(long deptId) {
        Set<Long> ids = new HashSet<>();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id FROM org_department
                 WHERE id = ?
                    OR path LIKE CONCAT((SELECT path FROM (SELECT path FROM org_department WHERE id = ?) t), '%')""",
                deptId, deptId);
        for (Map<String, Object> row : rows) {
            ids.add(((Number) row.get("id")).longValue());
        }
        return ids;
    }

    public Map<String, Object> describe(CurrentUser user) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", user.id());
        map.put("username", user.username());
        map.put("displayName", user.displayName());
        map.put("deptId", user.deptId());
        map.put("roles", user.roles());
        map.put("permissions", user.permissions());
        map.put("superAdmin", user.superAdmin());
        map.put("scopeDeptIds", user.scopeDeptIds());
        map.put("scopeBizIds", user.scopeBizIds());
        map.put("scopeIdcIds", user.scopeIdcIds());
        return map;
    }
}
