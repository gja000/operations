package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 告警升级策略与升级记录（FR-OM-08）。
 *
 * <p>两张表都属 Java 侧（OM 端决策与处置）：策略是运维侧配置，升级记录是处置留痕；
 * 告警本体仍在 Go 网关，本仓储不与 {@code alert} 表关联查询（AGENTS.md §0.9 跨栈红线）。</p>
 */
@Repository
public class AlertEscalationRepository {

    private final JdbcTemplate jdbc;

    public AlertEscalationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record PolicyRow(long id, int level, int afterMinutes, String escalateRoles,
                            boolean enabled, String remark) {
    }

    public record EscalationRow(long id, String alertNo, int level, String ticketNo,
                                LocalDateTime notifiedAt, LocalDateTime deadlineAt,
                                LocalDateTime escalatedAt, String escalateRoles,
                                String channels, String outcome, String reason) {
    }

    private static final String POLICY_SELECT =
            "SELECT id, level, after_minutes, escalate_roles, enabled, remark FROM alert_escalation_policy";

    public List<PolicyRow> listPolicies() {
        return jdbc.query(POLICY_SELECT + " ORDER BY level ASC", (rs, i) -> mapPolicy(rs));
    }

    public Optional<PolicyRow> findPolicy(int level) {
        return jdbc.query(POLICY_SELECT + " WHERE level = ?", (rs, i) -> mapPolicy(rs), level)
                .stream().findFirst();
    }

    private static PolicyRow mapPolicy(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PolicyRow(rs.getLong("id"), rs.getInt("level"), rs.getInt("after_minutes"),
                rs.getString("escalate_roles"), rs.getInt("enabled") == 1, rs.getString("remark"));
    }

    /** 策略保存：按级别唯一键 upsert，重复保存不产生多行 */
    public void upsertPolicy(int level, int afterMinutes, String escalateRoles, boolean enabled) {
        jdbc.update("""
                INSERT INTO alert_escalation_policy (level, after_minutes, escalate_roles, enabled)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE after_minutes = VALUES(after_minutes),
                                        escalate_roles = VALUES(escalate_roles),
                                        enabled = VALUES(enabled)""",
                level, afterMinutes, escalateRoles == null ? "" : escalateRoles, enabled ? 1 : 0);
    }

    /**
     * 抢占升级权：唯一键 {@code uk_escalation_alert} 保证一条告警只升级一次。
     *
     * @return true 表示本次抢占成功（由本调用方负责后续通知）；false 表示已被处理
     */
    public boolean claim(String alertNo, int level, String ticketNo, LocalDateTime notifiedAt,
                         LocalDateTime deadlineAt, LocalDateTime escalatedAt, String escalateRoles,
                         String reason) {
        return jdbc.update("""
                INSERT IGNORE INTO alert_escalation
                    (alert_no, level, ticket_no, notified_at, deadline_at, escalated_at,
                     escalate_roles, channels, outcome, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, '', 'PENDING', ?)""",
                alertNo, level, ticketNo, ts(notifiedAt), Timestamp.valueOf(deadlineAt),
                Timestamp.valueOf(escalatedAt), escalateRoles == null ? "" : escalateRoles,
                reason == null ? "" : reason) > 0;
    }

    /** 通知完成：回写实际渠道与结果；PENDING 不残留，避免前端误判 */
    public void complete(String alertNo, String channels, String outcome) {
        jdbc.update("UPDATE alert_escalation SET channels = ?, outcome = ? WHERE alert_no = ?",
                channels == null ? "" : channels, outcome, alertNo);
    }

    public List<EscalationRow> listEscalations(int limit) {
        return jdbc.query("""
                SELECT id, alert_no, level, ticket_no, notified_at, deadline_at, escalated_at,
                       escalate_roles, channels, outcome, reason
                  FROM alert_escalation ORDER BY id DESC LIMIT ?""",
                (rs, i) -> new EscalationRow(rs.getLong("id"), rs.getString("alert_no"),
                        rs.getInt("level"), rs.getString("ticket_no"),
                        rs.getObject("notified_at", LocalDateTime.class),
                        rs.getObject("deadline_at", LocalDateTime.class),
                        rs.getObject("escalated_at", LocalDateTime.class),
                        rs.getString("escalate_roles"), rs.getString("channels"),
                        rs.getString("outcome"), rs.getString("reason")),
                Math.min(Math.max(limit, 1), 200));
    }

    private static Timestamp ts(LocalDateTime at) {
        return at == null ? null : Timestamp.valueOf(at);
    }
}
