package io.zmonit.cmdb.repo;

import io.zmonit.cmdb.auth.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 报表数据访问（FR-OM-24~26）。
 *
 * <p>口径硬约束（IR/需求 §8.5）：</p>
 * <ol>
 *   <li>状态类指标一律取 {@code ticket_operation} 的动作时间戳，不取 ticket 表当前状态计数
 *       ——否则「当月在办」会被后续关闭动作追平，历史不可复现；</li>
 *   <li>所有查询叠加调用者的数据范围（IR-10）；无范围返回 0 而不是全量；</li>
 *   <li>无数据返回 0 而非 null，由前端显式提示「无数据」，不能显示成 0% 达标。</li>
 * </ol>
 */
@Repository
public class ReportRepository {

    private final JdbcTemplate jdbc;

    public ReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 区间内动作计数（按动作类型分列） */
    public record ActionCounts(long created, long dispatched, long accepted, long resolved,
                               long closed, long canceled, long reopened) {
    }

    public ActionCounts actionCounts(CurrentUser user, LocalDateTime from, LocalDateTime to) {
        StringBuilder where = new StringBuilder("op.created_at >= ? AND op.created_at < ?");
        List<Object> args = new ArrayList<>();
        args.add(from);
        args.add(to);
        if (!user.superAdmin()) {
            appendScope(where, args, user, "t.");
        }
        return jdbc.queryForObject("""
                SELECT
                  COALESCE(SUM(op.action = 'CREATE'), 0)  AS created,
                  COALESCE(SUM(op.action = 'DISPATCH'), 0) AS dispatched,
                  COALESCE(SUM(op.action = 'ACCEPT'), 0)  AS accepted,
                  COALESCE(SUM(op.action = 'RESOLVE'), 0) AS resolved,
                  COALESCE(SUM(op.action = 'CLOSE'), 0)   AS closed,
                  COALESCE(SUM(op.action = 'CANCEL'), 0)  AS canceled,
                  COALESCE(SUM(op.action = 'REOPEN'), 0)  AS reopened
                  FROM ticket_operation op
                  JOIN ticket t ON t.ticket_no = op.ticket_no
                 WHERE
                """ + where,
                (rs, i) -> new ActionCounts(
                        rs.getLong("created"), rs.getLong("dispatched"), rs.getLong("accepted"),
                        rs.getLong("resolved"), rs.getLong("closed"), rs.getLong("canceled"),
                        rs.getLong("reopened")),
                args.toArray());
    }

    /** SLA 达成与时长（区间按建单时间归属，避免跨月重复计数） */
    public record SlaStats(long onTime, long late, long overdueOpen, long avgResponseMinutes,
                           long avgCloseMinutes) {
    }

    public SlaStats slaStats(CurrentUser user, LocalDateTime from, LocalDateTime to) {
        StringBuilder where = new StringBuilder("t.created_at >= ? AND t.created_at < ?");
        List<Object> whereArgs = new ArrayList<>();
        whereArgs.add(from);
        whereArgs.add(to);
        if (!user.superAdmin()) {
            appendScope(where, whereArgs, user, "t.");
        }

        // 参数顺序严格按 SQL 文本：SELECT 里的 now 在最前，其后才是 WHERE 的区间与范围
        List<Object> args = new ArrayList<>();
        args.add(LocalDateTime.now(java.time.ZoneOffset.UTC));
        args.addAll(whereArgs);

        return jdbc.queryForObject("""
                SELECT
                  COALESCE(SUM(t.first_response_at IS NOT NULL AND t.sla_response_due_at IS NOT NULL
                               AND t.first_response_at <= t.sla_response_due_at), 0) AS on_time,
                  COALESCE(SUM(t.first_response_at IS NOT NULL AND t.sla_response_due_at IS NOT NULL
                               AND t.first_response_at > t.sla_response_due_at), 0) AS late,
                  COALESCE(SUM(t.sla_response_due_at IS NOT NULL AND t.first_response_at IS NULL
                               AND t.sla_response_due_at < ?), 0) AS overdue_open,
                  COALESCE(AVG(CASE WHEN t.first_response_at IS NOT NULL
                                    THEN TIMESTAMPDIFF(MINUTE, t.created_at, t.first_response_at) END), 0)
                    AS avg_response_minutes,
                  COALESCE(AVG(CASE WHEN t.closed_at IS NOT NULL
                                    THEN TIMESTAMPDIFF(MINUTE, t.created_at, t.closed_at) END), 0)
                    AS avg_close_minutes
                  FROM ticket t
                 WHERE
                """ + where,
                (rs, i) -> new SlaStats(
                        rs.getLong("on_time"), rs.getLong("late"), rs.getLong("overdue_open"),
                        Math.round(rs.getDouble("avg_response_minutes")),
                        Math.round(rs.getDouble("avg_close_minutes"))),
                args.toArray());
    }

    /** 分组统计（优先级 / 来源 / 状态） */
    public record Bucket(String key, long count) {
    }

    public List<Bucket> byPriority(CurrentUser user, LocalDateTime from, LocalDateTime to) {
        return groupBy(user, from, to, "t.priority");
    }

    public List<Bucket> bySource(CurrentUser user, LocalDateTime from, LocalDateTime to) {
        return groupBy(user, from, to, "t.source_type");
    }

    private List<Bucket> groupBy(CurrentUser user, LocalDateTime from, LocalDateTime to, String column) {
        StringBuilder where = new StringBuilder("t.created_at >= ? AND t.created_at < ?");
        List<Object> args = new ArrayList<>();
        args.add(from);
        args.add(to);
        if (!user.superAdmin()) {
            appendScope(where, args, user, "t.");
        }
        return jdbc.query("SELECT CAST(" + column + " AS CHAR) AS k, COUNT(*) AS c FROM ticket t WHERE "
                        + where + " GROUP BY " + column + " ORDER BY c DESC",
                (rs, i) -> new Bucket(rs.getString("k"), rs.getLong("c")), args.toArray());
    }

    /** 当前在办（未关闭且已派单）按处理人分布，解释「谁在扛」 */
    public List<Bucket> workload(CurrentUser user) {
        StringBuilder where = new StringBuilder(
                "t.assignee_id IS NOT NULL AND t.status IN ('DISPATCHED', 'PROCESSING', 'HUNG')");
        List<Object> args = new ArrayList<>();
        if (!user.superAdmin()) {
            appendScope(where, args, user, "t.");
        }
        return jdbc.query("""
                SELECT COALESCE(NULLIF(t.assignee_name, ''), CAST(t.assignee_id AS CHAR)) AS k,
                       COUNT(*) AS c
                  FROM ticket t WHERE
                """ + where + """
                 GROUP BY k ORDER BY c DESC LIMIT 20""",
                (rs, i) -> new Bucket(rs.getString("k"), rs.getLong("c")), args.toArray());
    }

    /** 满意度：平均分与满意占比（只统计已确认的工单） */
    public record Acceptance(long count, long satisfied, double avgRating) {
    }

    public Acceptance acceptance(CurrentUser user, LocalDateTime from, LocalDateTime to) {
        StringBuilder where = new StringBuilder("a.created_at >= ? AND a.created_at < ?");
        List<Object> args = new ArrayList<>();
        args.add(from);
        args.add(to);
        if (!user.superAdmin()) {
            appendScope(where, args, user, "t.");
        }
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS c,
                       COALESCE(SUM(a.satisfied = 1), 0) AS s,
                       COALESCE(AVG(a.rating), 0) AS r
                  FROM ticket_acceptance a
                  JOIN ticket t ON t.ticket_no = a.ticket_no
                 WHERE
                """ + where,
                (rs, i) -> new Acceptance(rs.getLong("c"), rs.getLong("s"), rs.getDouble("r")),
                args.toArray());
    }

    /** 数据范围：任一维度命中即可见；无范围置 1=0（IR-10） */
    private static void appendScope(StringBuilder where, List<Object> args, CurrentUser user, String alias) {
        List<String> parts = new ArrayList<>();
        if (!user.scopeDeptIds().isEmpty()) {
            parts.add(alias + "dept_id IN (" + placeholders(user.scopeDeptIds().size()) + ")");
            args.addAll(user.scopeDeptIds());
        }
        if (!user.scopeBizIds().isEmpty()) {
            parts.add(alias + "biz_id IN (" + placeholders(user.scopeBizIds().size()) + ")");
            args.addAll(user.scopeBizIds());
        }
        if (!user.scopeIdcIds().isEmpty()) {
            parts.add(alias + "idc_id IN (" + placeholders(user.scopeIdcIds().size()) + ")");
            args.addAll(user.scopeIdcIds());
        }
        if (parts.isEmpty()) {
            where.append(" AND 1=0");
        } else {
            where.append(" AND (").append(String.join(" OR ", parts)).append(")");
        }
    }

    private static String placeholders(int n) {
        return String.join(",", java.util.Collections.nCopies(n, "?"));
    }
}
