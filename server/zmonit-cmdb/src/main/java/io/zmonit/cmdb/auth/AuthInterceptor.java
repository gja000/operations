package io.zmonit.cmdb.auth;

import io.zmonit.cmdb.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 请求鉴权拦截器。
 *
 * <p>令牌优先：解析 {@code Authorization: Bearer <token>}，查会话表并装载权限与数据范围。</p>
 *
 * <p>兼容回退：{@code zmonit.security.dev-header-auth=true} 时允许以 {@code X-User-Id} 模拟登录，
 * 仅用于 P1 存量接口联调。生产必须置 false，否则等于无鉴权（启动时会打 WARN）。</p>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);
    private static final String BEARER = "Bearer ";

    private final SessionService sessions;
    private final AuthService authService;
    private final boolean devHeaderAuth;

    public AuthInterceptor(SessionService sessions,
                           AuthService authService,
                           @Value("${zmonit.security.dev-header-auth:true}") boolean devHeaderAuth) {
        this.sessions = sessions;
        this.authService = authService;
        this.devHeaderAuth = devHeaderAuth;
        if (devHeaderAuth) {
            log.warn("已开启 X-User-Id 模拟登录（dev-header-auth=true），仅限本地开发！生产环境必须关闭");
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith(BEARER)) {
            String token = authorization.substring(BEARER.length()).trim();
            SessionService.Session session = sessions.resolve(token)
                    .orElseThrow(() -> ApiException.unauthorized("登录已失效，请重新登录"));
            AuthContext.set(authService.load(session.userId()));
            return true;
        }

        if (devHeaderAuth) {
            String header = request.getHeader("X-User-Id");
            if (header != null && !header.isBlank()) {
                try {
                    AuthContext.set(authService.load(Long.parseLong(header.trim())));
                    return true;
                } catch (NumberFormatException e) {
                    throw ApiException.unauthorized("X-User-Id 非法");
                }
            }
        }
        throw ApiException.unauthorized("未登录或缺少访问令牌");
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        AuthContext.clear();
    }
}
