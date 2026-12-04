package io.zmonit.cmdb.auth;

import java.util.Set;

/**
 * 当前登录用户及其授权上下文。
 *
 * <p>IR-10：权限判定必须同时校验「角色权限」与「数据可见范围」，只校验角色属越权缺陷。
 * 因此本对象同时携带 permissions（功能权限码）与三个数据范围集合。</p>
 */
public record CurrentUser(
        long id,
        String username,
        String displayName,
        long deptId,
        Set<String> roles,
        Set<String> permissions,
        boolean superAdmin,
        Set<Long> scopeDeptIds,
        Set<Long> scopeBizIds,
        Set<Long> scopeIdcIds
) {

    public boolean hasPermission(String code) {
        return superAdmin || permissions.contains(code);
    }

    /** 是否具备任意数据范围；无范围且非超管时一律拒绝，避免默认放行。 */
    public boolean hasAnyScope() {
        return superAdmin || !scopeDeptIds.isEmpty() || !scopeBizIds.isEmpty() || !scopeIdcIds.isEmpty();
    }
}
