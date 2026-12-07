package io.zmonit.cmdb.repo;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ticket.TicketState;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 工单主表与流转留痕的数据访问（ticket 属主为 Java）。
 *
 * <p>IR-03：状态变更必须携带操作人、时间、备注，因此这里把「改主表」与「写留痕」
 * 拆成两个方法，由服务层在同一事务内调用，避免任一步被漏掉。</p>
 *
 * <p>IR-10：列表与单条查询都必须叠加数据范围条件，无范围时置 {@code 1=0}，禁止默认放行。</p>
 */
@Repository
public class TicketWorkflowRepository {

    private final JdbcTemplate jdbc;

    public TicketWorkflowRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 工单行（含 P5 新增的派单与 SLA 字段） */
    public record TicketRow(
            long id, String ticketNo, String title, String content, String type,
            String sourceType, String sourceNo, int priority, TicketState status,
            String assetCiNo, String sourceIp, Long deptId, Long bizId, Long idcId,
            Long assigneeId, String assigneeName, Long handlerGroupId,
            String dispatchMode, String dispatchReason,
            LocalDateTime createdAt, LocalDateTime firstResponseAt, LocalDateTime resolvedAt,
            LocalDateTime closedAt, LocalDateTime hungAt, LocalDateTime slaResponseDueAt,
            LocalDateTime slaResolveDueAt, int reopenCount, int version) {
    }

    /** 流转留痕行 */
    public record OperationRow(long id, String ticketNo, String fromStatus, String toStatus,
                               String action, long operatorId, String operatorName,
                               String remark, LocalDateTime createdAt) {
    }

    /** 列表查询条件；status/priority 为 null 表示不过滤 */
    public record Query(TicketState status, Integer priority, Long assigneeId, String keyword,
                        long pageNo, long pageSize) {
    }

    public record Page(List<TicketRow> items, long total, long pageNo, long pageSize) {
    }

    public record Stats(long total, long pendingDispatch, long dispatched, long processing,
                        long pendingAccept, long hung, long closed, long canceled,
                        long overdueResponse) {
    }

    private static final String COLUMNS = """
            id, ticket_no, title, content, type, source_type, source_no, priority, status,
            asset_ci_no, source_ip, dept_id, biz_id, idc_id,
            assignee_id, assignee_name, handler_group_id, dispatch_mode, dispatch_reason,
            created_at, first_response_at, resolved_at, closed_at, hung_at,
            sla_response_due_at, sla_resolve_due_at, reopen_count, version""";

    private static final RowMapper<TicketRow> ROW_MAPPER = (rs, i) -> new TicketRow(
            rs.getLong("id"),
            rs.getString("ticket_no"),
            rs.getString("title"),
            rs.getString("content"),
            rs.getString("type"),
            rs.getString("source_type"),
            rs.getString("source_no"),
            rs.getInt("priority"),
            TicketState.of(rs.getString("status")),
            rs.getString("asset_ci_no"),
            rs.getString("source_ip"),
            nullableLong(rs.getObject("dept_id")),
            nullableLong(rs.getObject("biz_id")),
            nullableLong(rs.getObject("idc_id")),
            nullableLong(rs.getObject("assignee_id")),
            rs.getString("assignee_name"),
            nullableLong(rs.getObject("handler_group_id")),
            rs.getString("dispatch_mode"),
            rs.getString("dispatch_reason"),
            rs.getObject("created_at", LocalDateTime.class),
            rs.getObject("first_response_at", LocalDateTime.class),
            rs.getObject("resolved_at", LocalDateTime.class),
            rs.getObject("closed_at", LocalDateTime.class),
            rs.getObject("hung_at", LocalDateTime.class),
            rs.getObject("sla_response_due_at", LocalDateTime.class),
            rs.getObject("sla_resolve_due_at", LocalDateTime.class),
            rs.getInt("reopen_count"),
            rs.getInt("version"));

    /** 按工单号读取（不做范围过滤，供内部编排使用；对外查询走 {@link #findVisible}） */
    public Optional<TicketRow> findByNo(String ticketNo) {
        List<TicketRow> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM ticket WHERE ticket_no = ?", ROW_MAPPER, ticketNo);
        return rows.stream().findFirst();
    }

    /**
     * 回填提单人（自助报障 / 服务申请）。报障走的是「先建单、再补提单人」，
     * 因为建单入口与告警转单共用一个幂等插入，避免为自助单复制一套建单 SQL。
     */
    public void setReporter(String ticketNo, long reporterId, String reporterName) {
        jdbc.update("UPDATE ticket SET reporter_id = ?, reporter_name = ? WHERE ticket_no = ?",
                reporterId, reporterName == null ? "" : reporterName, ticketNo);
    }

    /**
     * 我的单据（员工自助端）：只按提单人过滤，不叠加组织范围，避免越权看到他人工单。
     *
     * <p>注意：这里刻意用普通字符串拼接而不是文本块——文本块首行会吃掉换行，
     * 与前面的字面量相连会粘成 {@code versionFROM}，曾导致 SQL 语法错误。</p>
     */
    public List<TicketRow> byReporter(long reporterId, int limit) {
        return jdbc.query("SELECT " + COLUMNS
                + " FROM ticket WHERE reporter_id = ? ORDER BY id DESC LIMIT ?",
                ROW_MAPPER, reporterId, limit);
    }

    /** 按工单号 + 提单人读取（自助端查看进度 / 催办 / 评价的唯一入口） */
    public Optional<TicketRow> findByReporter(String ticketNo, long reporterId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM ticket WHERE ticket_no = ? AND reporter_id = ?",
                ROW_MAPPER, ticketNo, reporterId).stream().findFirst();
    }

    /**
     * 是否员工自助单据（存在提单人）。
     *
     * <p>用于关闭前校验：员工单据必须由提单人完成确认与评价后才能关闭（FR-ES-09）；
     * 告警/手工单据没有提单人，不存在员工评价，关闭不设此前置。</p>
     */
    public boolean isEmployeeTicket(String ticketNo) {
        Boolean flag = jdbc.queryForObject(
                "SELECT reporter_id IS NOT NULL FROM ticket WHERE ticket_no = ?",
                Boolean.class, ticketNo);
        return Boolean.TRUE.equals(flag);
    }

    /** 是否存在完成确认与评价记录（一单一评，见 uk_accept_ticket） */
    public boolean hasAcceptance(String ticketNo) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ticket_acceptance WHERE ticket_no = ?",
                Integer.class, ticketNo);
        return n != null && n > 0;
    }

    /** 按工单号读取并叠加数据范围（IR-10） */
    public Optional<TicketRow> findVisible(String ticketNo, CurrentUser user) {
        StringBuilder where = new StringBuilder("ticket_no = ?");
        List<Object> args = new ArrayList<>();
        args.add(ticketNo);
        if (!user.superAdmin()) {
            appendScope(where, args, user);
        }
        List<TicketRow> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM ticket WHERE " + where, ROW_MAPPER, args.toArray());
        return rows.stream().findFirst();
    }

    public Page page(Query q, CurrentUser user) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();

        if (q.status() != null) {
            where.append(" AND status = ?");
            args.add(q.status().name());
        }
        if (q.priority() != null) {
            where.append(" AND priority = ?");
            args.add(q.priority());
        }
        if (q.assigneeId() != null) {
            where.append(" AND assignee_id = ?");
            args.add(q.assigneeId());
        }
        if (q.keyword() != null && !q.keyword().isBlank()) {
            where.append(" AND (ticket_no LIKE ? OR title LIKE ?)");
            String like = "%" + q.keyword().trim() + "%";
            args.add(like);
            args.add(like);
        }
        if (!user.superAdmin()) {
            appendScope(where, args, user);
        }

        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ticket WHERE " + where, Long.class, args.toArray());

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(q.pageSize());
        pageArgs.add((q.pageNo() - 1) * q.pageSize());
        List<TicketRow> items = jdbc.query(
                "SELECT " + COLUMNS + " FROM ticket WHERE " + where
                        + " ORDER BY priority ASC, created_at DESC LIMIT ? OFFSET ?",
                ROW_MAPPER, pageArgs.toArray());

        return new Page(items, total == null ? 0 : total, q.pageNo(), q.pageSize());
    }

    public Stats stats(CurrentUser user) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (!user.superAdmin()) {
            appendScope(where, args, user);
        }
        LocalDateTime now = now();
        // 参数顺序按 SQL 文本位置：SELECT 里的到期时刻判定在前，WHERE 的范围条件在后。
        // 时间参数直接传 LocalDateTime（connector 视为无时区的 DATETIME 字面量，
        // 不再经 JVM 默认时区换算），与库内 UTC 存储口径一致。
        List<Object> statArgs = new ArrayList<>();
        statArgs.add(now);
        statArgs.addAll(args);

        return jdbc.queryForObject("""
                SELECT COUNT(*) AS total,
                       SUM(status = 'PENDING_DISPATCH') AS pending_dispatch,
                       SUM(status = 'DISPATCHED')       AS dispatched,
                       SUM(status = 'PROCESSING')       AS processing,
                       SUM(status = 'PENDING_ACCEPT')   AS pending_accept,
                       SUM(status = 'HUNG')             AS hung,
                       SUM(status = 'CLOSED')           AS closed,
                       SUM(status = 'CANCELED')         AS canceled,
                       SUM(first_response_at IS NULL AND sla_response_due_at IS NOT NULL
                           AND sla_response_due_at < ?) AS overdue_response
                  FROM ticket WHERE
                """ + where,
                (rs, i) -> new Stats(
                        rs.getLong("total"),
                        rs.getLong("pending_dispatch"),
                        rs.getLong("dispatched"),
                        rs.getLong("processing"),
                        rs.getLong("pending_accept"),
                        rs.getLong("hung"),
                        rs.getLong("closed"),
                        rs.getLong("canceled"),
                        rs.getLong("overdue_response")),
                statArgs.toArray());
    }

    /**
     * 报表下钻：按建单时间区间取明细（FR-OM-26 可下钻到工单）。
     * 结果同样叠加数据范围，避免「汇总受范围限制、明细却全量」的口径漏洞。
     */
    public List<TicketRow> drill(CurrentUser user, LocalDateTime from, LocalDateTime to,
                                 TicketState status, int limit) {
        StringBuilder where = new StringBuilder("created_at >= ? AND created_at < ?");
        List<Object> args = new ArrayList<>();
        args.add(from);
        args.add(to);
        if (status != null) {
            where.append(" AND status = ?");
            args.add(status.name());
        }
        if (!user.superAdmin()) {
            appendScope(where, args, user);
        }
        args.add(limit);
        return jdbc.query("SELECT " + COLUMNS + " FROM ticket WHERE " + where
                + " ORDER BY created_at DESC LIMIT ?", ROW_MAPPER, args.toArray());
    }

    /** 流转留痕列表（按时间正序，便于前端按时间线展示） */
    public List<OperationRow> operations(String ticketNo, int limit) {
        return jdbc.query("""
                SELECT id, ticket_no, from_status, to_status, action, operator_id, operator_name,
                       remark, created_at
                  FROM ticket_operation
                 WHERE ticket_no = ?
                 ORDER BY id ASC
                 LIMIT ?""",
                (rs, i) -> new OperationRow(
                        rs.getLong("id"),
                        rs.getString("ticket_no"),
                        rs.getString("from_status"),
                        rs.getString("to_status"),
                        rs.getString("action"),
                        rs.getLong("operator_id"),
                        rs.getString("operator_name"),
                        rs.getString("remark"),
                        rs.getObject("created_at", LocalDateTime.class)),
                ticketNo, limit);
    }

    /** 写留痕（只 INSERT，不提供 UPDATE/DELETE 入口） */
    public void insertOperation(long ticketId, String ticketNo, TicketState from, TicketState to,
                                String action, long operatorId, String operatorName,
                                String remark, LocalDateTime at) {
        jdbc.update("""
                INSERT INTO ticket_operation
                    (ticket_id, ticket_no, from_status, to_status, action, operator_id,
                     operator_name, remark, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                ticketId, ticketNo, from == null ? "" : from.name(), to.name(), action,
                operatorId, operatorName == null ? "" : operatorName, remark, at);
    }

    /**
     * 按乐观锁更新主表。返回 false 表示版本已被他人推进，调用方须回滚并返回 409。
     *
     * <p>各状态节点时刻用 {@code COALESCE(?, 原值)}：未涉及的动作传 null 即保持原值，
     * 避免「接单后第一次响应时刻被后续动作清空」这类时间线丢失。挂起时间保留最后一次，
     * 重新打开不清空处理完成时刻，便于回溯上一轮处理结果。</p>
     */
    public boolean updateAfterTransition(TicketRow cur, TicketState to, TransitionPatch patch) {
        int rows = jdbc.update("""
                UPDATE ticket
                   SET status = ?,
                       assignee_id = ?,
                       assignee_name = ?,
                       handler_group_id = ?,
                       dispatch_mode = ?,
                       dispatch_reason = ?,
                       first_response_at = COALESCE(?, first_response_at),
                       resolved_at = COALESCE(?, resolved_at),
                       closed_at = COALESCE(?, closed_at),
                       hung_at = COALESCE(?, hung_at),
                       sla_response_due_at = COALESCE(?, sla_response_due_at),
                       sla_resolve_due_at = COALESCE(?, sla_resolve_due_at),
                       reopen_count = ?,
                       version = version + 1,
                       updated_at = ?
                 WHERE id = ? AND version = ?""",
                to.name(),
                patch.assigneeId() == null ? cur.assigneeId() : patch.assigneeId(),
                patch.assigneeName() == null ? cur.assigneeName() : patch.assigneeName(),
                patch.handlerGroupId() == null ? cur.handlerGroupId() : patch.handlerGroupId(),
                patch.dispatchMode() == null ? cur.dispatchMode() : patch.dispatchMode(),
                patch.dispatchReason() == null ? cur.dispatchReason() : patch.dispatchReason(),
                patch.firstResponseAt(),
                patch.resolvedAt(),
                patch.closedAt(),
                patch.hungAt(),
                patch.slaResponseDueAt(),
                patch.slaResolveDueAt(),
                patch.reopenCount() == null ? cur.reopenCount() : patch.reopenCount(),
                now(),
                cur.id(), cur.version());
        return rows > 0;
    }

    /** 主表更新补丁；字段为 null 表示保持原值（SLA 到期时刻额外支持显式顺延） */
    public record TransitionPatch(Long assigneeId, String assigneeName, Long handlerGroupId,
                                  String dispatchMode, String dispatchReason,
                                  LocalDateTime firstResponseAt, LocalDateTime resolvedAt,
                                  LocalDateTime closedAt, LocalDateTime hungAt,
                                  LocalDateTime slaResponseDueAt, LocalDateTime slaResolveDueAt,
                                  Integer reopenCount) {

        private static final TransitionPatch EMPTY = new TransitionPatch(
                null, null, null, null, null, null, null, null, null, null, null, null);

        /** 派单 / 转派：同时写入处理人、处理组与派单方式 */
        public static TransitionPatch assign(Long assigneeId, String assigneeName, Long groupId,
                                            String mode, String reason) {
            return new TransitionPatch(assigneeId, assigneeName, groupId, mode, reason,
                    null, null, null, null, null, null, null);
        }

        public static TransitionPatch firstResponse(LocalDateTime at) {
            return new TransitionPatch(null, null, null, null, null, at, null, null, null, null, null, null);
        }

        public static TransitionPatch resolved(LocalDateTime at) {
            return new TransitionPatch(null, null, null, null, null, null, at, null, null, null, null, null);
        }

        public static TransitionPatch closed(LocalDateTime at) {
            return new TransitionPatch(null, null, null, null, null, null, null, at, null, null, null, null);
        }

        public static TransitionPatch hung(LocalDateTime at) {
            return new TransitionPatch(null, null, null, null, null, null, null, null, at, null, null, null);
        }

        /** 解决时限到期时刻顺延（挂起期间暂停计时） */
        public static TransitionPatch slaResolveDue(LocalDateTime due) {
            return new TransitionPatch(null, null, null, null, null, null, null, null, null, null, due, null);
        }

        public static TransitionPatch reopen(int count) {
            return new TransitionPatch(null, null, null, null, null, null, null, null, null, null, null, count);
        }

        public static TransitionPatch none() {
            return EMPTY;
        }
    }

    /**
     * 回填 SLA 到期时刻（建单时调用）。
     *
     * <p>响应时限必达；解决时限由策略表决定，NULL 表示该级别未启用解决 SLA，
     * 此时不写（需求未定义解决时限，禁止以经验补完，IR-11）。</p>
     */
    public void setSlaDue(String ticketNo, LocalDateTime responseDue, LocalDateTime resolveDue) {
        if (responseDue != null) {
            jdbc.update(
                    "UPDATE ticket SET sla_response_due_at = ? WHERE ticket_no = ? AND sla_response_due_at IS NULL",
                    responseDue, ticketNo);
        }
        if (resolveDue != null) {
            jdbc.update(
                    "UPDATE ticket SET sla_resolve_due_at = ? WHERE ticket_no = ? AND sla_resolve_due_at IS NULL",
                    resolveDue, ticketNo);
        }
    }

    /** SLA 响应时限（分钟）：优先取策略表，未配置返回 empty 由服务层兜底 */
    public Optional<Integer> responseMinutes(int priority) {
        List<Integer> rows = jdbc.queryForList(
                "SELECT response_minutes FROM ticket_sla_policy WHERE priority = ? AND enabled = 1",
                Integer.class, priority);
        return rows.stream().findFirst();
    }

    /** SLA 解决时限（分钟）：策略表未启用时返回 empty（需求未定义，不兜底） */
    public Optional<Integer> resolveMinutes(int priority) {
        List<Integer> rows = jdbc.queryForList(
                "SELECT resolve_minutes FROM ticket_sla_policy WHERE priority = ? AND enabled = 1",
                Integer.class, priority);
        return rows.stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** 处理人在办工单数（派单四要素之「负载」） */
    public long activeCountOf(long userId) {
        Long n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM ticket
                 WHERE assignee_id = ? AND status IN ('DISPATCHED', 'PROCESSING', 'HUNG')""",
                Long.class, userId);
        return n == null ? 0 : n;
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /**
     * 数据范围条件（IR-10）：授权范围内任一维度命中即可见，以 OR 并入；无范围时 {@code 1=0}。
     * 与资产列表口径保持一致，避免工单与资产出现「同一资产两种可见性」。
     */
    private static void appendScope(StringBuilder where, List<Object> args, CurrentUser user) {
        List<String> parts = new ArrayList<>();
        if (!user.scopeDeptIds().isEmpty()) {
            parts.add("dept_id IN (" + placeholders(user.scopeDeptIds().size()) + ")");
            args.addAll(user.scopeDeptIds());
        }
        if (!user.scopeBizIds().isEmpty()) {
            parts.add("biz_id IN (" + placeholders(user.scopeBizIds().size()) + ")");
            args.addAll(user.scopeBizIds());
        }
        if (!user.scopeIdcIds().isEmpty()) {
            parts.add("idc_id IN (" + placeholders(user.scopeIdcIds().size()) + ")");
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

    private static Long nullableLong(Object value) {
        if (value == null) {
            return null;
        }
        return ((Number) value).longValue();
    }

}
