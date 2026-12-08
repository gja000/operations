package io.zmonit.cmdb.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 登录会话管理（服务端不透明令牌）。
 *
 * <p>不用 JWT 的原因：SSO 协议与身份源待 ASM-007 确认，JWT 声明结构会把未定稿的协议细节固化；
 * 不透明令牌只依赖服务端会话表，可即时撤销，后续接入 SSO 时只需替换签发环节。</p>
 *
 * <p>令牌明文仅在登录响应中出现一次，库内只存 SHA-256 摘要（AGENTS.md §0.11 ⑥）。</p>
 */
@Service
public class SessionService {

    /** 支持的端：OM 运维管理端 / ES 员工自助端 / CE 采集执行端 */
    public static final List<String> PORTALS = List.of("OM", "ES", "CE");

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final long ttlSeconds;
    private final int maxFailures;
    private final int windowSeconds;

    public SessionService(JdbcTemplate jdbc,
                          @Value("${zmonit.security.session.ttl-seconds:28800}") long ttlSeconds,
                          @Value("${zmonit.security.session.login-max-failures:5}") int maxFailures,
                          @Value("${zmonit.security.session.login-window-seconds:600}") int windowSeconds) {
        this.jdbc = jdbc;
        this.ttlSeconds = ttlSeconds;
        this.maxFailures = maxFailures;
        this.windowSeconds = windowSeconds;
    }

    /** 会话载体 */
    public record Session(long userId, String portal, LocalDateTime expiresAt) {
    }

    /** 签发会话，返回令牌明文（仅此一次）。 */
    public Issued issue(long userId, String portal, String clientIp, String userAgent) {
        byte[] buf = new byte[32];
        RANDOM.nextBytes(buf);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(buf);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime expiresAt = now.plusSeconds(ttlSeconds);
        jdbc.update("""
                INSERT INTO sys_session (user_id, token_hash, portal, client_ip, user_agent,
                                         issued_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""",
                userId, sha256Hex(token), portal, truncate(clientIp, 64), truncate(userAgent, 255), now, expiresAt);
        return new Issued(token, expiresAt);
    }

    /** 签发结果 */
    public record Issued(String token, LocalDateTime expiresAt) {
    }

    /** 校验令牌；无效、过期、已撤销一律返回 empty。 */
    public Optional<Session> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT user_id, portal, expires_at
                  FROM sys_session
                 WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?""",
                sha256Hex(token), LocalDateTime.now(ZoneOffset.UTC));
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> row = rows.get(0);
        return Optional.of(new Session(
                ((Number) row.get("user_id")).longValue(),
                String.valueOf(row.get("portal")),
                toLocalDateTime(row.get("expires_at"))));
    }

    /** 撤销会话（登出）。已撤销的重复调用视为成功，保证幂等。 */
    public void revoke(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        jdbc.update("UPDATE sys_session SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL",
                LocalDateTime.now(ZoneOffset.UTC), sha256Hex(token));
    }

    /** 指定窗口内失败次数是否已达上限。 */
    public boolean isLocked(String username, String clientIp) {
        LocalDateTime since = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(windowSeconds);
        Integer failures = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_login_attempt
                 WHERE username = ? AND client_ip = ? AND success = 0 AND created_at > ?""",
                Integer.class, username, truncate(clientIp, 64), since);
        return failures != null && failures >= maxFailures;
    }

    /** 记录一次登录尝试（成功与失败都记，供审计与限流使用）。 */
    public void recordAttempt(String username, String clientIp, String portal, boolean success, String reason) {
        jdbc.update("""
                INSERT INTO sys_login_attempt (username, client_ip, portal, success, reason, created_at)
                VALUES (?, ?, ?, ?, ?, ?)""",
                truncate(username, 64), truncate(clientIp, 64), truncate(portal, 8),
                success ? 1 : 0, truncate(reason, 128), LocalDateTime.now(ZoneOffset.UTC));
    }

    /** 清理该用户在本端的旧会话（同端重复登录时顶掉旧会话，避免令牌堆积）。 */
    public void revokePortalSessions(long userId, String portal) {
        jdbc.update("UPDATE sys_session SET revoked_at = ? WHERE user_id = ? AND portal = ? AND revoked_at IS NULL",
                LocalDateTime.now(ZoneOffset.UTC), userId, portal);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /**
     * 兼容不同驱动返回的时间类型。
     *
     * <p>坑：mysql-connector-j 在开启 connectionTimeZone 时对 DATETIME 列可能直接返回
     * {@link LocalDateTime}，强转 {@link java.sql.Timestamp} 会抛 ClassCastException；
     * 此处统一按实例类型取，避免二次时区换算（AGENTS.md §0.11 ④ 时间统一 UTC）。</p>
     */
    private static LocalDateTime toLocalDateTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt;
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        throw new IllegalStateException("无法识别的时间类型：" + value.getClass().getName());
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
