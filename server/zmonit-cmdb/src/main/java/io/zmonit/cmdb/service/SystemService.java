package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.SystemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 权限与授权管理（FR-OM-27 用户角色 / FR-OM-28 组织数据范围）。
 *
 * <p>只提供「维护能力」，不参与运行期判定：判定仍在 {@code AuthService}，
 * 保证全系统只有一套 RBAC 口径（IR-10）。</p>
 *
 * <p>三条自锁防护（误操作会把运维自己或全团队锁在门外）：</p>
 * <ol>
 *   <li>内置角色 {@code SYS_ADMIN} 的权限集合不允许清空；</li>
 *   <li>不允许把自己所属角色上的 {@code system:manage} 移除——否则改完就再也进不来；</li>
 *   <li>角色权限与数据范围变更必须写审计（IR-05、GRANT_CHANGE）。</li>
 * </ol>
 */
@Service
public class SystemService {

    private static final String PERM_MANAGE = "system:manage";
    /** 内置系统管理员角色 ID（V1.0 种子里固定为 1），其权限不可清空 */
    private static final long BUILTIN_ADMIN_ROLE = 1L;

    private final SystemRepository repo;
    private final AuditService auditService;

    public SystemService(SystemRepository repo, AuditService auditService) {
        this.repo = repo;
        this.auditService = auditService;
    }

    // ------------------------------------------------------------------ 查询

    public Map<String, Object> users(CurrentUser user, String keyword, int limit) {
        requireManage(user);
        List<SystemRepository.UserRow> rows = repo.listUsers(keyword, limit <= 0 || limit > 200 ? 100 : limit);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (SystemRepository.UserRow r : rows) {
            List<Long> roleIds = repo.roleIdsOfUser(r.id());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("username", r.username());
            m.put("displayName", r.displayName());
            m.put("deptId", r.deptId());
            m.put("deptName", r.deptName());
            m.put("mobile", r.mobile());
            m.put("email", r.email());
            m.put("status", r.status());
            m.put("roleIds", roleIds);
            out.add(m);
        }
        return Map.of("list", out, "total", out.size());
    }

    public Map<String, Object> roles(CurrentUser user) {
        requireManage(user);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SystemRepository.RoleRow r : repo.listRoles()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("code", r.code());
            m.put("name", r.name());
            m.put("builtin", r.builtin());
            m.put("remark", r.remark());
            m.put("userCount", repo.countUsersOfRole(r.id()));
            m.put("permissionCodes", repo.permissionCodesOfRole(r.id()));
            out.add(m);
        }
        return Map.of("list", out);
    }

    public Map<String, Object> permissions(CurrentUser user) {
        requireManage(user);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SystemRepository.PermissionRow p : repo.listPermissions()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("code", p.code());
            m.put("name", p.name());
            m.put("module", p.module());
            m.put("type", p.type());
            out.add(m);
        }
        return Map.of("list", out);
    }

    /** 角色详情：权限 ID 集合 + 数据范围 + 下拉可选项 */
    public Map<String, Object> roleDetail(CurrentUser user, long roleId) {
        requireManage(user);
        SystemRepository.RoleRow role = repo.findRole(roleId)
                .orElseThrow(() -> ApiException.notFound("角色不存在"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", role.id());
        out.put("code", role.code());
        out.put("name", role.name());
        out.put("builtin", role.builtin());
        out.put("permissionIds", repo.permissionIdsOfRole(roleId));
        List<Map<String, Object>> scopes = new ArrayList<>();
        for (SystemRepository.ScopeRow s : repo.scopesOfRole(roleId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scopeType", s.scopeType());
            m.put("scopeId", s.scopeId());
            m.put("scopeName", s.scopeName());
            scopes.add(m);
        }
        out.put("scopes", scopes);
        out.put("userCount", repo.countUsersOfRole(roleId));
        List<Map<String, Object>> options = new ArrayList<>();
        for (SystemRepository.ScopeOption o : repo.scopeOptions()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scopeType", o.scopeType());
            m.put("id", o.id());
            m.put("name", o.name());
            options.add(m);
        }
        out.put("scopeOptions", options);
        return out;
    }

    // ------------------------------------------------------------------ 变更

    /** 设置用户角色（全量重建） */
    @Transactional
    public void updateUserRoles(CurrentUser user, long userId, List<Long> roleIds) {
        requireManage(user);
        SystemRepository.UserRow target = repo.findUser(userId)
                .orElseThrow(() -> ApiException.notFound("用户不存在"));

        // 不许把自己降成没有授权管理能力：改完立刻就会失去入口，属于不可恢复误操作
        if (userId == user.id()) {
            boolean keepManage = false;
            if (roleIds != null) {
                for (Long roleId : roleIds) {
                    if (repo.permissionCodesOfRole(roleId).contains(PERM_MANAGE)) {
                        keepManage = true;
                        break;
                    }
                }
            }
            if (!keepManage) {
                throw ApiException.forbidden("不能移除自己所属角色上的授权管理权限");
            }
        }

        List<Long> before = repo.roleIdsOfUser(userId);
        repo.replaceUserRoles(userId, roleIds);
        auditService.ok(user, AuditService.Action.GRANT_CHANGE, "USER", String.valueOf(userId),
                "设置用户角色 username=" + target.username() + " before=" + before + " after=" + roleIds);
    }

    /** 设置角色权限（全量重建） */
    @Transactional
    public void updateRolePermissions(CurrentUser user, long roleId, List<Long> permissionIds) {
        requireManage(user);
        SystemRepository.RoleRow role = repo.findRole(roleId)
                .orElseThrow(() -> ApiException.notFound("角色不存在"));

        // 内置系统管理员清空权限等于把所有人锁在门外，直接拒绝
        if (roleId == BUILTIN_ADMIN_ROLE && (permissionIds == null || permissionIds.isEmpty())) {
            throw ApiException.forbidden("系统管理员角色的权限不可清空");
        }

        // 自锁防护：操作者若拥有该角色，移除 system:manage 会让其保存后立即失去入口，
        // 且无法再改回来（只能靠 DBA 改库），必须在保存前拒绝
        boolean actorOwnsRole = repo.roleIdsOfUser(user.id()).contains(roleId);
        if (actorOwnsRole && repo.permissionCodesOfRole(roleId).contains(PERM_MANAGE)
                && !repo.permissionCodesByIds(permissionIds).contains(PERM_MANAGE)) {
            throw ApiException.forbidden("不能移除自己所属角色上的授权管理权限（会造成自锁）");
        }

        List<Long> before = repo.permissionIdsOfRole(roleId);
        repo.replaceRolePermissions(roleId, permissionIds);
        auditService.ok(user, AuditService.Action.GRANT_CHANGE, "ROLE", String.valueOf(roleId),
                "设置角色权限 role=" + role.code() + " before=" + before + " after=" + permissionIds);
    }

    /** 设置角色数据范围（全量重建）：scopeType ∈ ORG / BIZ / IDC */
    @Transactional
    public void updateRoleScopes(CurrentUser user, long roleId, List<Map<String, Object>> scopes) {
        requireManage(user);
        SystemRepository.RoleRow role = repo.findRole(roleId)
                .orElseThrow(() -> ApiException.notFound("角色不存在"));

        List<String[]> rows = new ArrayList<>();
        if (scopes != null) {
            for (Map<String, Object> s : scopes) {
                Object type = s.get("scopeType");
                Object id = s.get("scopeId");
                if (type == null || id == null) {
                    throw ApiException.badRequest("数据范围项缺少 scopeType 或 scopeId");
                }
                String t = String.valueOf(type).toUpperCase();
                if (!List.of("ORG", "BIZ", "IDC").contains(t)) {
                    throw ApiException.badRequest("数据范围类型只能是 ORG / BIZ / IDC");
                }
                String idText = String.valueOf(id);
                if (!idText.matches("\\d+")) {
                    throw ApiException.badRequest("数据范围标识必须为数字");
                }
                rows.add(new String[]{t, idText});
            }
        }

        repo.replaceRoleScopes(roleId, rows);
        auditService.ok(user, AuditService.Action.GRANT_CHANGE, "ROLE", String.valueOf(roleId),
                "设置角色数据范围 role=" + role.code() + " scopes=" + rows.size() + " 项");
    }

    private void requireManage(CurrentUser user) {
        if (!user.hasPermission(PERM_MANAGE)) {
            throw ApiException.forbidden("缺少权限：" + PERM_MANAGE);
        }
    }
}
