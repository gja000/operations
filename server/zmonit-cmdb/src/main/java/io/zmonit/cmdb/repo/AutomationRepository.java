package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 自动化运维数据访问（FR-OM-21~23）。
 *
 * <p>属主：本服务。执行下发经 Go 网关 TaskDispatch（ce_task 属主为网关），
 * 本层只读写 automation_* 三表（AGENTS.md §0.9）。</p>
 *
 * <p>IR-04：执行记录必须带 approval_no，表结构上 NOT NULL 且无默认值，
 * 从数据模型上排除「无审批痕迹的执行」。</p>
 */
@Repository
public class AutomationRepository {

    private final JdbcTemplate jdbc;

    public AutomationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ 脚本

    public record ScriptRow(long id, String code, String name, String scriptType, String content,
                            String paramsJson, String riskLevel, String targetTypes,
                            int timeoutSec, boolean enabled, String remark) {
    }

    private static final String SCRIPT_SELECT = "SELECT id, code, name, script_type, content, params_json,"
            + " risk_level, target_types, timeout_sec, enabled, remark FROM automation_script";

    public List<ScriptRow> listScripts(boolean enabledOnly) {
        return jdbc.query(SCRIPT_SELECT + (enabledOnly ? " WHERE enabled = 1" : "") + " ORDER BY id ASC",
                (rs, i) -> mapScript(rs));
    }

    public Optional<ScriptRow> findScript(long id) {
        return jdbc.query(SCRIPT_SELECT + " WHERE id = ?", (rs, i) -> mapScript(rs), id)
                .stream().findFirst();
    }

    public Optional<ScriptRow> findScriptByCode(String code) {
        return jdbc.query(SCRIPT_SELECT + " WHERE code = ?", (rs, i) -> mapScript(rs), code)
                .stream().findFirst();
    }

    private static ScriptRow mapScript(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ScriptRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getString("script_type"), rs.getString("content"), rs.getString("params_json"),
                rs.getString("risk_level"), rs.getString("target_types"), rs.getInt("timeout_sec"),
                rs.getInt("enabled") == 1, rs.getString("remark"));
    }

    public long insertScript(String code, String name, String scriptType, String content,
                             String paramsJson, String riskLevel, String targetTypes,
                             int timeoutSec, String remark, Long createdBy) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO automation_script (code, name, script_type, content, params_json,"
                            + " risk_level, target_types, timeout_sec, remark, created_by)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setString(2, name);
            ps.setString(3, scriptType);
            ps.setString(4, content);
            ps.setString(5, paramsJson);
            ps.setString(6, riskLevel);
            ps.setString(7, targetTypes);
            ps.setInt(8, timeoutSec);
            ps.setString(9, remark);
            ps.setObject(10, createdBy);
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    public int updateScript(long id, String name, String scriptType, String content, String paramsJson,
                            String riskLevel, String targetTypes, int timeoutSec, String remark,
                            boolean enabled) {
        return jdbc.update("UPDATE automation_script SET name=?, script_type=?, content=?, params_json=?,"
                        + " risk_level=?, target_types=?, timeout_sec=?, remark=?, enabled=? WHERE id=?",
                name, scriptType, content, paramsJson, riskLevel, targetTypes, timeoutSec, remark,
                enabled ? 1 : 0, id);
    }

    // ------------------------------------------------------------------ 审批

    public record ApprovalRow(long id, String approvalNo, long scriptId, String scriptName,
                              String scriptCode, String targetCiNos, String paramsJson, String status,
                              long applicantId, String applicantName, Long approverId,
                              String opinion, LocalDateTime appliedAt, LocalDateTime decidedAt) {
    }

    private static final String APPROVAL_SELECT = """
            SELECT a.id, a.approval_no, a.script_id, s.name AS script_name, s.code AS script_code,
                   a.target_ci_nos, a.params_json, a.status, a.applicant_id,
                   COALESCE(u.display_name, '') AS applicant_name, a.approver_id, a.opinion,
                   a.applied_at, a.decided_at
              FROM automation_approval a
              LEFT JOIN automation_script s ON s.id = a.script_id
              LEFT JOIN sys_user u ON u.id = a.applicant_id
            """;

    private static ApprovalRow mapApproval(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ApprovalRow(rs.getLong("id"), rs.getString("approval_no"), rs.getLong("script_id"),
                rs.getString("script_name"), rs.getString("script_code"),
                rs.getString("target_ci_nos"), rs.getString("params_json"), rs.getString("status"),
                rs.getLong("applicant_id"), rs.getString("applicant_name"),
                rs.getObject("approver_id", Long.class), rs.getString("opinion"),
                rs.getObject("applied_at", LocalDateTime.class),
                rs.getObject("decided_at", LocalDateTime.class));
    }

    public List<ApprovalRow> listApprovals(String status, Long applicantId, int limit) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND a.status = ?");
            args.add(status);
        }
        if (applicantId != null) {
            where.append(" AND a.applicant_id = ?");
            args.add(applicantId);
        }
        args.add(limit);
        return jdbc.query(APPROVAL_SELECT + " WHERE " + where + " ORDER BY a.applied_at DESC, a.id DESC LIMIT ?",
                (rs, i) -> mapApproval(rs), args.toArray());
    }

    public Optional<ApprovalRow> findApproval(String approvalNo) {
        return jdbc.query(APPROVAL_SELECT + " WHERE a.approval_no = ?",
                (rs, i) -> mapApproval(rs), approvalNo).stream().findFirst();
    }

    public long insertApproval(String approvalNo, long scriptId, String targetCiNosJson,
                               String paramsJson, long applicantId, LocalDateTime appliedAt) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO automation_approval (approval_no, script_id, target_ci_nos, params_json,"
                            + " status, applicant_id, applied_at) VALUES (?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, approvalNo);
            ps.setLong(2, scriptId);
            ps.setString(3, targetCiNosJson);
            ps.setString(4, paramsJson);
            ps.setString(5, "PENDING");
            ps.setLong(6, applicantId);
            ps.setTimestamp(7, Timestamp.valueOf(appliedAt));
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    /** 只允许从 PENDING 决策一次，重复审批返回 0 行（幂等且防并发重复决策） */
    public int decideApproval(String approvalNo, String status, long approverId,
                              String opinion, LocalDateTime decidedAt) {
        return jdbc.update("UPDATE automation_approval SET status=?, approver_id=?, opinion=?, decided_at=?"
                        + " WHERE approval_no=? AND status='PENDING'",
                status, approverId, opinion, Timestamp.valueOf(decidedAt), approvalNo);
    }

    // ------------------------------------------------------------------ 执行

    public record ExecutionRow(long id, String execId, String approvalNo, long scriptId,
                               String scriptName, String taskId, String ciNo, String probeId,
                               String status, String resultSummary, Long operatorId,
                               LocalDateTime startedAt, LocalDateTime finishedAt) {
    }

    private static final String EXEC_SELECT = """
            SELECT e.id, e.exec_id, e.approval_no, e.script_id, COALESCE(s.name, '') AS script_name,
                   e.task_id, e.ci_no, e.probe_id, e.status, e.result_summary, e.operator_id,
                   e.started_at, e.finished_at
              FROM automation_execution e
              LEFT JOIN automation_script s ON s.id = e.script_id
            """;

    private static ExecutionRow mapExec(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ExecutionRow(rs.getLong("id"), rs.getString("exec_id"), rs.getString("approval_no"),
                rs.getLong("script_id"), rs.getString("script_name"), rs.getString("task_id"),
                rs.getString("ci_no"), rs.getString("probe_id"), rs.getString("status"),
                rs.getString("result_summary"), rs.getObject("operator_id", Long.class),
                rs.getObject("started_at", LocalDateTime.class),
                rs.getObject("finished_at", LocalDateTime.class));
    }

    public boolean insertExecutionIfAbsent(String execId, String approvalNo, long scriptId, String taskId,
                                           String ciNo, String probeId, String status,
                                           Long operatorId, LocalDateTime startedAt) {
        return jdbc.update("INSERT IGNORE INTO automation_execution (exec_id, approval_no, script_id,"
                        + " task_id, ci_no, probe_id, status, operator_id, started_at)"
                        + " VALUES (?,?,?,?,?,?,?,?,?)",
                execId, approvalNo, scriptId, taskId, ciNo, probeId, status, operatorId,
                Timestamp.valueOf(startedAt)) > 0;
    }

    public int updateExecution(String taskId, String status, String summary, LocalDateTime finishedAt) {
        return jdbc.update("UPDATE automation_execution SET status=?, result_summary=?, finished_at=?"
                + " WHERE task_id=?", status, summary,
                finishedAt == null ? null : Timestamp.valueOf(finishedAt), taskId);
    }

    public List<ExecutionRow> listExecutions(String approvalNo, String ciNo, int limit) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (approvalNo != null && !approvalNo.isBlank()) {
            where.append(" AND e.approval_no = ?");
            args.add(approvalNo);
        }
        if (ciNo != null && !ciNo.isBlank()) {
            where.append(" AND e.ci_no = ?");
            args.add(ciNo);
        }
        args.add(limit);
        return jdbc.query(EXEC_SELECT + " WHERE " + where + " ORDER BY e.started_at DESC, e.id DESC LIMIT ?",
                (rs, i) -> mapExec(rs), args.toArray());
    }

    public List<ExecutionRow> listExecutionsByTaskIds(List<String> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(taskIds.size(), "?"));
        return jdbc.query(EXEC_SELECT + " WHERE e.task_id IN (" + placeholders + ")",
                (rs, i) -> mapExec(rs), taskIds.toArray());
    }
}
