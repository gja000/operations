package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.service.SystemService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 权限与授权管理接口（FR-OM-27/28）。
 *
 * <p>只做配置维护，运行期判定仍在 AuthService；所有变更写审计 GRANT_CHANGE（IR-05）。</p>
 */
@RestController
@RequestMapping("/api/v1/system")
public class SystemController {

    private final SystemService systemService;
    private final AuthService authService;

    public SystemController(SystemService systemService, AuthService authService) {
        this.systemService = systemService;
        this.authService = authService;
    }

    @GetMapping("/users")
    public ApiResponse<Map<String, Object>> users(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(systemService.users(currentUser(userId), keyword, limit));
    }

    @PostMapping("/users/{id}/roles")
    public ApiResponse<Void> updateUserRoles(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestBody Map<String, List<Long>> body) {
        systemService.updateUserRoles(currentUser(userId), id, body == null ? List.of() : body.get("roleIds"));
        return ApiResponse.<Void>ok(null);
    }

    @GetMapping("/roles")
    public ApiResponse<Map<String, Object>> roles(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(systemService.roles(currentUser(userId)));
    }

    @GetMapping("/roles/{id}")
    public ApiResponse<Map<String, Object>> roleDetail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id) {
        return ApiResponse.ok(systemService.roleDetail(currentUser(userId), id));
    }

    @PostMapping("/roles/{id}/permissions")
    public ApiResponse<Void> updateRolePermissions(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestBody Map<String, List<Long>> body) {
        systemService.updateRolePermissions(currentUser(userId), id,
                body == null ? List.of() : body.get("permissionIds"));
        return ApiResponse.<Void>ok(null);
    }

    @PostMapping("/roles/{id}/scopes")
    public ApiResponse<Void> updateRoleScopes(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestBody Map<String, List<Map<String, Object>>> body) {
        systemService.updateRoleScopes(currentUser(userId), id, body == null ? List.of() : body.get("scopes"));
        return ApiResponse.<Void>ok(null);
    }

    @GetMapping("/permissions")
    public ApiResponse<Map<String, Object>> permissions(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(systemService.permissions(currentUser(userId)));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
