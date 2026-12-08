package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.auth.PasswordHasher;
import io.zmonit.cmdb.auth.SessionService;
import io.zmonit.cmdb.service.AuditService;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 分端登录接口。
 *
 * <p>三端各自独立的登录入口共用本接口，以 {@code portal} 区分：
 * OM 运维管理端需具备任一运维模块权限；CE 采集执行端需具备资产可见权限；
 * ES 员工自助端面向全员，不额外限制。端与角色的对应关系需求文档未逐条明确，
 * 已登记假设 ASM-013，确认后此处改为配置驱动。</p>
 *
 * <p>安全要点：口令错误、用户不存在、用户停用统一返回同一提示，避免账号枚举；
 * 失败次数超阈值在窗口期内锁定；口令与令牌均不落日志。</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    /**
     * 各端准入所需权限码（具备任一即可）；ES 未列出表示不限制。
     *
     * <p>OM 端刻意排除 {@code ticket:view}：该权限普通员工也有（用于查看本人报障单），
     * 若纳入准入集合会导致员工可登录运维管理端，属越权。此处按「OM 模块专属权限」判定。</p>
     */
    private static final Map<String, Set<String>> PORTAL_REQUIRED_PERMISSIONS = Map.of(
            "OM", Set.of("monitor:view", "alert:view", "alert:handle", "ticket:dispatch", "ticket:close",
                    "inspect:manage", "cmdb:view", "cmdb:write", "automation:execute",
                    "automation:approve", "report:view", "audit:view"),
            "CE", Set.of("cmdb:view")
    );

    private static final String MSG_BAD_CREDENTIAL = "用户名或口令错误";

    private final SessionService sessions;
    private final AuthService authService;
    private final JdbcTemplate jdbc;
    private final AuditService auditService;

    public AuthController(SessionService sessions, AuthService authService, JdbcTemplate jdbc,
                          AuditService auditService) {
        this.sessions = sessions;
        this.authService = authService;
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    /** 登录结果 */
    public record LoginResult(String token, LocalDateTime expiresAt, String portal,
                              Map<String, Object> user) {
    }

    @PostMapping("/login")
    public ApiResponse<LoginResult> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        String portal = request.portal().trim().toUpperCase();
        if (!SessionService.PORTALS.contains(portal)) {
            throw ApiException.badRequest("不支持的端标识：" + request.portal());
        }
        String username = request.username().trim();
        String clientIp = clientIp(http);

        if (sessions.isLocked(username, clientIp)) {
            sessions.recordAttempt(username, clientIp, portal, false, "失败次数超限");
            throw ApiException.forbidden("登录失败次数过多，请稍后再试");
        }

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, password_hash, status FROM sys_user WHERE username = ?""", username);
        if (rows.isEmpty()) {
            sessions.recordAttempt(username, clientIp, portal, false, "用户不存在");
            // 审计只记用户名与原因，不记口令（IR-05 禁止凭据入审计）
            auditService.recordAnonymous(username, AuditService.Action.LOGIN,
                    "登录失败（" + portal + "）：用户不存在，来源 " + clientIp, false);
            throw ApiException.unauthorized(MSG_BAD_CREDENTIAL);
        }
        Map<String, Object> row = rows.get(0);
        long userId = ((Number) row.get("id")).longValue();
        String stored = row.get("password_hash") == null ? "" : String.valueOf(row.get("password_hash"));
        int status = ((Number) row.get("status")).intValue();

        if (status != 1) {
            sessions.recordAttempt(username, clientIp, portal, false, "账号停用");
            auditService.recordAnonymous(username, AuditService.Action.LOGIN,
                    "登录失败（" + portal + "）：账号停用，来源 " + clientIp, false);
            throw ApiException.unauthorized(MSG_BAD_CREDENTIAL);
        }
        if (stored.isBlank() || !PasswordHasher.verify(request.password(), stored)) {
            sessions.recordAttempt(username, clientIp, portal, false, "口令校验失败");
            auditService.recordAnonymous(username, AuditService.Action.LOGIN,
                    "登录失败（" + portal + "）：口令校验失败，来源 " + clientIp, false);
            throw ApiException.unauthorized(MSG_BAD_CREDENTIAL);
        }

        CurrentUser user = authService.load(userId);
        assertPortalAllowed(user, portal);
        sessions.recordAttempt(username, clientIp, portal, true, "");

        // 同端重复登录顶掉旧会话，避免多令牌并存
        sessions.revokePortalSessions(userId, portal);
        SessionService.Issued issued = sessions.issue(userId, portal, clientIp, http.getHeader("User-Agent"));

        jdbc.update("UPDATE sys_user SET last_login_at = ? WHERE id = ?",
                LocalDateTime.now(ZoneOffset.UTC), userId);

        log.info("登录成功 username={} portal={} ip={}", username, portal, clientIp);
        auditService.ok(user, AuditService.Action.LOGIN, "USER", String.valueOf(userId),
                "登录成功（" + portal + "），来源 " + clientIp);
        return ApiResponse.ok(new LoginResult(issued.token(), issued.expiresAt(), portal, authService.describe(user)));
    }

    /** 当前登录用户信息（含权限码与数据范围，前端据此控制菜单与按钮）。 */
    @GetMapping("/me")
    public ApiResponse<Map<String, Object>> me() {
        CurrentUser user = AuthContext.current();
        if (user == null) {
            throw ApiException.unauthorized("未登录");
        }
        return ApiResponse.ok(authService.describe(user));
    }

    /** 登出：撤销当前令牌，重复调用幂等。 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization != null && authorization.startsWith("Bearer ")) {
            sessions.revoke(authorization.substring("Bearer ".length()).trim());
        }
        return ApiResponse.ok(null);
    }

    private void assertPortalAllowed(CurrentUser user, String portal) {
        Set<String> required = PORTAL_REQUIRED_PERMISSIONS.get(portal);
        if (required == null) {
            return; // ES 面向全员，不额外限制
        }
        boolean allowed = user.superAdmin() || required.stream().anyMatch(user.permissions()::contains);
        if (!allowed) {
            sessions.recordAttempt(user.username(), "", portal, false, "端访问权限不足");
            throw ApiException.forbidden("当前账号无权登录该端");
        }
    }

    /** 取来源 IP；网关接入后以 X-Forwarded-For 首段为准，否则取直连地址。 */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
