package io.zmonit.cmdb.repo;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 员工自助端数据访问（FR-ES-01~12）。
 *
 * <p>约束：</p>
 * <ul>
 *   <li>报障/申请产生的工单只落 {@code ticket} 表，本类不建第二条流转通道（IR-06）；</li>
 *   <li>进度不单独存储，读 {@code ticket.status}（FR-ES-07 与工单中心一致）；</li>
 *   <li>确认评价与审批记录只 INSERT，不提供修改入口（可追溯）。</li>
 * </ul>
 */
@Repository
public class EsPortalRepository {

    private final JdbcTemplate jdbc;

    public EsPortalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- 故障类型

    public record FaultType(String code, String name) {
    }

    public List<FaultType> faultTypes() {
        return jdbc.query("SELECT code, name FROM es_fault_type WHERE enabled = 1 ORDER BY sort_no, id",
                (rs, i) -> new FaultType(rs.getString("code"), rs.getString("name")));
    }

    public boolean faultTypeEnabled(String code) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM es_fault_type WHERE code = ? AND enabled = 1", Integer.class, code);
        return n != null && n > 0;
    }

    // ---------------------------------------------------------------- 服务目录

    /** formJson 为申请表单字段模板（FR-ES-05），空表示该目录不额外收集字段 */
    public record CatalogRow(String code, String name, String category, String description,
                             String slaNote, boolean needApproval, String formJson) {
    }

    public List<CatalogRow> catalogs() {
        return jdbc.query("""
                SELECT code, name, category, description, sla_note, need_approval, form_json
                  FROM es_service_catalog WHERE enabled = 1 ORDER BY sort_no, id""",
                (rs, i) -> new CatalogRow(
                        rs.getString("code"), rs.getString("name"), rs.getString("category"),
                        rs.getString("description"), rs.getString("sla_note"),
                        rs.getInt("need_approval") == 1, rs.getString("form_json")));
    }

    public Optional<CatalogRow> catalog(String code) {
        return jdbc.query("""
                SELECT code, name, category, description, sla_note, need_approval, form_json
                  FROM es_service_catalog WHERE code = ? AND enabled = 1""",
                (rs, i) -> new CatalogRow(
                        rs.getString("code"), rs.getString("name"), rs.getString("category"),
                        rs.getString("description"), rs.getString("sla_note"),
                        rs.getInt("need_approval") == 1, rs.getString("form_json")),
                code).stream().findFirst();
    }

    // ---------------------------------------------------------------- 服务申请

    public record RequestRow(long id, String requestNo, String catalogCode, long applicantId,
                             String applicantName, Long deptId, String formJson, String status,
                             long approverId, String approverName, String ticketNo,
                             LocalDateTime createdAt, LocalDateTime finishedAt) {
    }

    private static final String REQUEST_COLUMNS = """
            id, request_no, catalog_code, applicant_id, applicant_name, dept_id, form_json,
            status, approver_id, approver_name, ticket_no, created_at, finished_at""";

    private static final org.springframework.jdbc.core.RowMapper<RequestRow> REQUEST_MAPPER = (rs, i) ->
            new RequestRow(
                    rs.getLong("id"), rs.getString("request_no"), rs.getString("catalog_code"),
                    rs.getLong("applicant_id"), rs.getString("applicant_name"),
                    rs.getObject("dept_id") == null ? null : rs.getLong("dept_id"),
                    rs.getString("form_json"), rs.getString("status"),
                    rs.getLong("approver_id"), rs.getString("approver_name"),
                    rs.getString("ticket_no"),
                    rs.getObject("created_at", LocalDateTime.class),
                    rs.getObject("finished_at", LocalDateTime.class));

    public void insertRequest(RequestRow row) {
        jdbc.update("""
                INSERT INTO es_service_request
                    (request_no, catalog_code, applicant_id, applicant_name, dept_id, form_json,
                     status, approver_id, approver_name, ticket_no, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                row.requestNo(), row.catalogCode(), row.applicantId(), row.applicantName(),
                row.deptId(), row.formJson(), row.status(), row.approverId(), row.approverName(),
                row.ticketNo(), row.createdAt());
    }

    public Optional<RequestRow> findRequest(String requestNo) {
        return jdbc.query("SELECT " + REQUEST_COLUMNS + " FROM es_service_request WHERE request_no = ?",
                REQUEST_MAPPER, requestNo).stream().findFirst();
    }

    /** 我提交的申请（普通字符串拼接：文本块首行会吃掉换行，粘成 finished_atFROM） */
    public List<RequestRow> requestsByApplicant(long applicantId, int limit) {
        return jdbc.query("SELECT " + REQUEST_COLUMNS
                        + " FROM es_service_request WHERE applicant_id = ? ORDER BY id DESC LIMIT ?",
                REQUEST_MAPPER, applicantId, limit);
    }

    /** 待我审批的申请 */
    public List<RequestRow> requestsForApprover(long approverId, int limit) {
        return jdbc.query("SELECT " + REQUEST_COLUMNS
                        + " FROM es_service_request WHERE approver_id = ? AND status = 'APPROVING'"
                        + " ORDER BY id ASC LIMIT ?",
                REQUEST_MAPPER, approverId, limit);
    }

    /** 有审批权限的候选人（具备派单/审批权限的角色成员），供申请人指定审批人 */
    public record ApproverRow(long userId, String displayName) {
    }

    public List<ApproverRow> approverCandidates() {
        return jdbc.query("""
                SELECT DISTINCT u.id, u.display_name
                  FROM sys_user u
                  JOIN sys_user_role ur ON ur.user_id = u.id
                  JOIN sys_role_permission rp ON rp.role_id = ur.role_id
                  JOIN sys_permission p ON p.id = rp.permission_id
                 WHERE u.status = 1 AND p.code IN ('ticket:dispatch', 'automation:approve')
                 ORDER BY u.id""",
                (rs, i) -> new ApproverRow(rs.getLong("id"), rs.getString("display_name")));
    }

    public void finishRequest(long id, String status, String ticketNo, LocalDateTime at) {
        jdbc.update("""
                UPDATE es_service_request SET status = ?, ticket_no = ?, finished_at = ?
                 WHERE id = ?""", status, ticketNo == null ? "" : ticketNo, at, id);
    }

    public void insertApproval(String requestNo, long approverId, String approverName,
                               String action, String opinion, LocalDateTime at) {
        jdbc.update("""
                INSERT INTO es_service_approval
                    (request_no, step, approver_id, approver_name, action, opinion, created_at)
                VALUES (?, 1, ?, ?, ?, ?, ?)""",
                requestNo, approverId, approverName, action, opinion, at);
    }

    public List<java.util.Map<String, Object>> approvals(String requestNo) {
        return jdbc.queryForList("""
                SELECT approver_name, action, opinion, created_at
                  FROM es_service_approval WHERE request_no = ? ORDER BY id""", requestNo);
    }

    // ---------------------------------------------------------------- 催办

    public long urgeCountSince(String ticketNo, long userId, LocalDateTime since) {
        Long n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM ticket_urge
                 WHERE ticket_no = ? AND user_id = ? AND created_at > ?""",
                Long.class, ticketNo, userId, since);
        return n == null ? 0 : n;
    }

    public void insertUrge(String ticketNo, long userId, LocalDateTime at) {
        jdbc.update("INSERT INTO ticket_urge (ticket_no, user_id, created_at) VALUES (?, ?, ?)",
                ticketNo, userId, at);
    }

    // ---------------------------------------------------------------- 确认与评价

    public record AcceptanceRow(long id, String ticketNo, long confirmerId, String confirmerName,
                                boolean satisfied, Integer rating, String comment,
                                LocalDateTime createdAt) {
    }

    public Optional<AcceptanceRow> acceptance(String ticketNo) {
        return jdbc.query("""
                SELECT id, ticket_no, confirmer_id, confirmer_name, satisfied, rating, comment, created_at
                  FROM ticket_acceptance WHERE ticket_no = ?""",
                (rs, i) -> new AcceptanceRow(
                        rs.getLong("id"), rs.getString("ticket_no"), rs.getLong("confirmer_id"),
                        rs.getString("confirmer_name"), rs.getInt("satisfied") == 1,
                        rs.getObject("rating") == null ? null : rs.getInt("rating"),
                        rs.getString("comment"),
                        rs.getObject("created_at", LocalDateTime.class)),
                ticketNo).stream().findFirst();
    }

    /**
     * 写确认评价。唯一键冲突即「重复评价」，由服务层转成 409 而不是覆盖历史。
     *
     * @throws DuplicateKeyException 同一工单已被评价
     */
    public void insertAcceptance(String ticketNo, long confirmerId, String confirmerName,
                                 boolean satisfied, Integer rating, String comment, LocalDateTime at) {
        jdbc.update("""
                INSERT INTO ticket_acceptance
                    (ticket_no, confirmer_id, confirmer_name, satisfied, rating, comment, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""",
                ticketNo, confirmerId, confirmerName, satisfied ? 1 : 0, rating, comment, at);
    }

    // ---------------------------------------------------------------- 帮助中心

    public record KbRow(String code, String title, String category, String content) {
    }

    /** 关键字检索（只读，不产生工单）；空关键字返回最近更新条目 */
    public List<KbRow> searchKb(String keyword, int limit) {
        if (keyword == null || keyword.isBlank()) {
            return jdbc.query("""
                    SELECT code, title, category, content FROM es_kb_article
                     WHERE enabled = 1 ORDER BY updated_at DESC LIMIT ?""",
                    (rs, i) -> new KbRow(rs.getString("code"), rs.getString("title"),
                            rs.getString("category"), rs.getString("content")),
                    limit);
        }
        String like = "%" + keyword.trim() + "%";
        return jdbc.query("""
                SELECT code, title, category, content FROM es_kb_article
                 WHERE enabled = 1 AND (title LIKE ? OR content LIKE ?)
                 ORDER BY updated_at DESC LIMIT ?""",
                (rs, i) -> new KbRow(rs.getString("code"), rs.getString("title"),
                        rs.getString("category"), rs.getString("content")),
                like, like, limit);
    }

    // ---------------------------------------------------------------- 消息设置

    public record SettingRow(boolean notifyTicket, boolean notifyApproval, boolean notifyAnnounce) {
    }

    public Optional<SettingRow> setting(long userId) {
        return jdbc.query("""
                SELECT notify_ticket, notify_approval, notify_announce
                  FROM es_user_setting WHERE user_id = ?""",
                (rs, i) -> new SettingRow(rs.getInt("notify_ticket") == 1,
                        rs.getInt("notify_approval") == 1, rs.getInt("notify_announce") == 1),
                userId).stream().findFirst();
    }

    public void saveSetting(long userId, SettingRow row) {
        jdbc.update("""
                INSERT INTO es_user_setting (user_id, notify_ticket, notify_approval, notify_announce)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE notify_ticket = VALUES(notify_ticket),
                                        notify_approval = VALUES(notify_approval),
                                        notify_announce = VALUES(notify_announce)""",
                userId, row.notifyTicket() ? 1 : 0, row.notifyApproval() ? 1 : 0,
                row.notifyAnnounce() ? 1 : 0);
    }
}
