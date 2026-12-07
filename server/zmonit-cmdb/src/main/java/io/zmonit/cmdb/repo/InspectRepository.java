package io.zmonit.cmdb.repo;

import io.zmonit.cmdb.auth.CurrentUser;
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
 * 巡检中心数据访问（FR-OM-15~17）。
 *
 * <p>属主：本服务（Java）。{@code ce_task} 不在此访问——任务下发与结果回读
 * 一律经 gRPC 走 Go 采集网关（AGENTS.md §0.9 跨栈红线）。</p>
 *
 * <p>写法约束（§0.10）：禁止 SELECT *；时间统一 UTC；方言（LIMIT）收敛在本层。</p>
 */
@Repository
public class InspectRepository {

    private final JdbcTemplate jdbc;

    public InspectRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ 模板

    public record TemplateRow(long id, String code, String name, String itemsJson,
                              int timeoutSec, boolean enabled, String remark) {
    }

    public List<TemplateRow> listTemplates(boolean enabledOnly) {
        String sql = "SELECT id, code, name, items_json, timeout_sec, enabled, remark"
                + " FROM inspect_template"
                + (enabledOnly ? " WHERE enabled = 1" : "")
                + " ORDER BY id ASC";
        return jdbc.query(sql, (rs, i) -> new TemplateRow(
                rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getString("items_json"), rs.getInt("timeout_sec"),
                rs.getInt("enabled") == 1, rs.getString("remark")));
    }

    public Optional<TemplateRow> findTemplate(long id) {
        return jdbc.query("SELECT id, code, name, items_json, timeout_sec, enabled, remark"
                        + " FROM inspect_template WHERE id = ?",
                (rs, i) -> new TemplateRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getString("items_json"), rs.getInt("timeout_sec"),
                        rs.getInt("enabled") == 1, rs.getString("remark")), id)
                .stream().findFirst();
    }

    public long insertTemplate(String code, String name, String itemsJson, int timeoutSec, String remark) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO inspect_template (code, name, items_json, timeout_sec, remark)"
                            + " VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setString(2, name);
            ps.setString(3, itemsJson);
            ps.setInt(4, timeoutSec);
            ps.setString(5, remark);
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    public int updateTemplate(long id, String name, String itemsJson, int timeoutSec, String remark, boolean enabled) {
        return jdbc.update("UPDATE inspect_template SET name=?, items_json=?, timeout_sec=?, remark=?, enabled=?"
                + " WHERE id=?", name, itemsJson, timeoutSec, remark, enabled ? 1 : 0, id);
    }

    // ------------------------------------------------------------------ 计划

    public record PlanRow(long id, String planNo, String name, long templateId, String templateCode,
                          String scopeType, Long scopeDeptId, Long scopeBizId, Long scopeIdcId,
                          int intervalMinutes, boolean enabled, LocalDateTime nextRunAt,
                          LocalDateTime lastRunAt, Long createdBy) {
    }

    private static final String PLAN_SELECT = """
            SELECT p.id, p.plan_no, p.name, p.template_id, t.code AS template_code,
                   p.scope_type, p.scope_dept_id, p.scope_biz_id, p.scope_idc_id,
                   p.interval_minutes, p.enabled, p.next_run_at, p.last_run_at, p.created_by
              FROM inspect_plan p
              LEFT JOIN inspect_template t ON t.id = p.template_id
            """;

    private static PlanRow mapPlan(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PlanRow(
                rs.getLong("id"), rs.getString("plan_no"), rs.getString("name"),
                rs.getLong("template_id"), rs.getString("template_code"),
                rs.getString("scope_type"),
                rs.getObject("scope_dept_id", Long.class),
                rs.getObject("scope_biz_id", Long.class),
                rs.getObject("scope_idc_id", Long.class),
                rs.getInt("interval_minutes"), rs.getInt("enabled") == 1,
                rs.getObject("next_run_at", LocalDateTime.class),
                rs.getObject("last_run_at", LocalDateTime.class),
                rs.getObject("created_by", Long.class));
    }

    public List<PlanRow> listPlans() {
        return jdbc.query(PLAN_SELECT + " ORDER BY p.enabled DESC, p.id ASC",
                (rs, i) -> mapPlan(rs));
    }

    public Optional<PlanRow> findPlan(long id) {
        return jdbc.query(PLAN_SELECT + " WHERE p.id = ?", (rs, i) -> mapPlan(rs), id)
                .stream().findFirst();
    }

    public long insertPlan(String planNo, String name, long templateId, String scopeType,
                           Long deptId, Long bizId, Long idcId, int intervalMinutes,
                           boolean enabled, LocalDateTime nextRunAt, Long createdBy) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO inspect_plan (plan_no, name, template_id, scope_type, scope_dept_id,"
                            + " scope_biz_id, scope_idc_id, interval_minutes, enabled, next_run_at, created_by)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, planNo);
            ps.setString(2, name);
            ps.setLong(3, templateId);
            ps.setString(4, scopeType);
            ps.setObject(5, deptId);
            ps.setObject(6, bizId);
            ps.setObject(7, idcId);
            ps.setInt(8, intervalMinutes);
            ps.setInt(9, enabled ? 1 : 0);
            ps.setTimestamp(10, nextRunAt == null ? null : Timestamp.valueOf(nextRunAt));
            ps.setObject(11, createdBy);
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    public int updatePlanEnabled(long id, boolean enabled, LocalDateTime nextRunAt) {
        return jdbc.update("UPDATE inspect_plan SET enabled=?, next_run_at=? WHERE id=?",
                enabled ? 1 : 0, nextRunAt == null ? null : Timestamp.valueOf(nextRunAt), id);
    }

    /** 到期计划：只取启用且 next_run_at 已到的，按到期先后排序 */
    public List<PlanRow> duePlans(LocalDateTime now, int limit) {
        return jdbc.query(PLAN_SELECT + " WHERE p.enabled = 1 AND p.next_run_at IS NOT NULL"
                        + " AND p.next_run_at <= ? ORDER BY p.next_run_at ASC LIMIT ?",
                (rs, i) -> mapPlan(rs), Timestamp.valueOf(now), limit);
    }

    public void markPlanRun(long id, LocalDateTime lastRunAt, LocalDateTime nextRunAt) {
        jdbc.update("UPDATE inspect_plan SET last_run_at=?, next_run_at=? WHERE id=?",
                Timestamp.valueOf(lastRunAt), Timestamp.valueOf(nextRunAt), id);
    }

    // ------------------------------------------------------------------ 巡检目标

    /** 巡检目标：资产编号 + IP（用于换算探针） + 归属字段（异常出口建单时冗余） */
    public record TargetRow(String ciNo, String name, String ip,
                            Long deptId, Long bizId, Long idcId) {
    }

    /**
     * 按计划范围解析巡检目标。
     *
     * <p>只选在用的主机类资产：巡检依赖探针执行，无 IP 的资产无法定位探针，
     * 选了也只会产生注定超时的任务。</p>
     */
    public List<TargetRow> targets(String scopeType, Long deptId, Long bizId, Long idcId, int limit) {
        StringBuilder where = new StringBuilder("c.ip <> '' AND c.status <> 'RETIRED'");
        List<Object> args = new ArrayList<>();

        if ("ORG".equals(scopeType) && deptId != null) {
            where.append(" AND c.dept_id = ?");
            args.add(deptId);
        } else if ("BIZ".equals(scopeType) && bizId != null) {
            where.append(" AND c.biz_id = ?");
            args.add(bizId);
        } else if ("IDC".equals(scopeType) && idcId != null) {
            where.append(" AND c.idc_id = ?");
            args.add(idcId);
        }
        args.add(limit);

        return jdbc.query("SELECT c.ci_no, c.name, c.ip, c.dept_id, c.biz_id, c.idc_id"
                        + " FROM cmdb_ci c WHERE " + where
                        + " ORDER BY c.id ASC LIMIT ?",
                (rs, i) -> new TargetRow(rs.getString("ci_no"), rs.getString("name"), rs.getString("ip"),
                        rs.getObject("dept_id", Long.class), rs.getObject("biz_id", Long.class),
                        rs.getObject("idc_id", Long.class)), args.toArray());
    }

    // ------------------------------------------------------------------ 批次

    public record RunRow(long id, String runNo, long planId, String planName, String status,
                         int totalTargets, int dispatched, int reported, int issueCount,
                         LocalDateTime startedAt, LocalDateTime finishedAt) {
    }

    public long insertRun(String runNo, long planId, String status, int totalTargets, LocalDateTime startedAt) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO inspect_run (run_no, plan_id, status, total_targets, started_at)"
                            + " VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, runNo);
            ps.setLong(2, planId);
            ps.setString(3, status);
            ps.setInt(4, totalTargets);
            ps.setTimestamp(5, Timestamp.valueOf(startedAt));
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    public Optional<RunRow> findRun(String runNo) {
        return jdbc.query("""
                        SELECT r.id, r.run_no, r.plan_id, p.name AS plan_name, r.status,
                               r.total_targets, r.dispatched, r.reported, r.issue_count,
                               r.started_at, r.finished_at
                          FROM inspect_run r
                          LEFT JOIN inspect_plan p ON p.id = r.plan_id
                         WHERE r.run_no = ?""",
                (rs, i) -> mapRun(rs), runNo).stream().findFirst();
    }

    public List<RunRow> listRuns(int limit) {
        return jdbc.query("""
                        SELECT r.id, r.run_no, r.plan_id, p.name AS plan_name, r.status,
                               r.total_targets, r.dispatched, r.reported, r.issue_count,
                               r.started_at, r.finished_at
                          FROM inspect_run r
                          LEFT JOIN inspect_plan p ON p.id = r.plan_id
                         ORDER BY r.started_at DESC, r.id DESC
                         LIMIT ?""",
                (rs, i) -> mapRun(rs), limit);
    }

    private static RunRow mapRun(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RunRow(rs.getLong("id"), rs.getString("run_no"), rs.getLong("plan_id"),
                rs.getString("plan_name"), rs.getString("status"), rs.getInt("total_targets"),
                rs.getInt("dispatched"), rs.getInt("reported"), rs.getInt("issue_count"),
                rs.getObject("started_at", LocalDateTime.class),
                rs.getObject("finished_at", LocalDateTime.class));
    }

    public void updateRunProgress(long runId, int dispatched, int reported, int issueCount) {
        jdbc.update("UPDATE inspect_run SET dispatched=?, reported=?, issue_count=? WHERE id=?",
                dispatched, reported, issueCount, runId);
    }

    public void finishRun(long runId, String status, LocalDateTime finishedAt) {
        jdbc.update("UPDATE inspect_run SET status=?, finished_at=? WHERE id=?",
                status, Timestamp.valueOf(finishedAt), runId);
    }

    // ------------------------------------------------------------------ 任务

    public record TaskRow(long id, long runId, String taskId, String ciNo, String probeId,
                          String status, String summary) {
    }

    /** 幂等写入巡检任务；task_id 唯一键冲突视为已存在（重复下发不产生重复行） */
    public boolean insertTaskIfAbsent(long runId, String taskId, String ciNo, String probeId) {
        return jdbc.update("INSERT IGNORE INTO inspect_task (run_id, task_id, ci_no, probe_id)"
                + " VALUES (?,?,?,?)", runId, taskId, ciNo, probeId) > 0;
    }

    /**
     * 已终结任务数（有结论或已判超时）。
     *
     * <p>用于判断批次能否收口：只统计「不需要再等」的任务，
     * 避免离线探针的任务让批次永远停在 RUNNING。</p>
     */
    public long countSettledTasks(long runId) {
        // PARTIAL 也算终结：有检查项取值失败，不必再等（否则批次永远停在 RUNNING）
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM inspect_task"
                + " WHERE run_id = ? AND status IN ('PASS','WARN','FAIL','PARTIAL','TIMEOUT')", Long.class, runId);
        return n == null ? 0 : n;
    }

    /** 本批次仍为 PENDING 的任务，供超时收口使用 */
    public List<TaskRow> listPendingTasks(long runId) {
        return jdbc.query("SELECT id, run_id, task_id, ci_no, probe_id, status, summary"
                        + " FROM inspect_task WHERE run_id = ? AND status = 'PENDING' ORDER BY id ASC",
                (rs, i) -> new TaskRow(rs.getLong("id"), rs.getLong("run_id"), rs.getString("task_id"),
                        rs.getString("ci_no"), rs.getString("probe_id"), rs.getString("status"),
                        rs.getString("summary")), runId);
    }

    /**
     * 未完整跑完的任务数：超时（探针没回报）或部分取值失败，
     * 批次收口时用于区分 DONE 与 PARTIAL。
     */
    public long countDegradedTasks(long runId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM inspect_task"
                + " WHERE run_id = ? AND status IN ('PARTIAL','TIMEOUT')", Long.class, runId);
        return n == null ? 0 : n;
    }

    public List<TaskRow> listTasks(long runId) {
        return jdbc.query("SELECT id, run_id, task_id, ci_no, probe_id, status, summary"
                        + " FROM inspect_task WHERE run_id = ? ORDER BY id ASC",
                (rs, i) -> new TaskRow(rs.getLong("id"), rs.getLong("run_id"),
                        rs.getString("task_id"), rs.getString("ci_no"),
                        rs.getString("probe_id"), rs.getString("status"),
                        rs.getString("summary")), runId);
    }

    public void updateTaskStatus(String taskId, String status, String summary) {
        jdbc.update("UPDATE inspect_task SET status=?, summary=? WHERE task_id=?",
                status, summary, taskId);
    }

    // ------------------------------------------------------------------ 报告

    public record ReportRow(long id, long runId, String taskId, String ciNo, String ciName,
                            String status, String itemsJson, String summary,
                            LocalDateTime collectedAt) {
    }

    /**
     * 幂等写入报告：同一 task_id 重复回收时更新而不是新增（IR-09）。
     * 返回受影响行数，调用方据此判断是否首次回收。
     */
    public int upsertReport(long runId, String taskId, String ciNo, String status,
                            String itemsJson, String summary, LocalDateTime collectedAt) {
        return jdbc.update("""
                        INSERT INTO inspect_report (run_id, task_id, ci_no, status, items_json, summary, collected_at)
                        VALUES (?,?,?,?,?,?,?)
                        ON DUPLICATE KEY UPDATE status=VALUES(status), items_json=VALUES(items_json),
                                                summary=VALUES(summary), collected_at=VALUES(collected_at)""",
                runId, taskId, ciNo, status, itemsJson, summary,
                collectedAt == null ? null : Timestamp.valueOf(collectedAt));
    }

    public Optional<Long> findReportIdByTask(String taskId) {
        return jdbc.queryForList("SELECT id FROM inspect_report WHERE task_id = ?", Long.class, taskId)
                .stream().findFirst();
    }

    /**
     * 按批次列出报告。
     *
     * <p>数据范围（IR-10）：报告归属由资产决定，JOIN cmdb_ci 后套用与资产台账同一套
     * 范围条件；非超管看不到范围外资产产生的报告。</p>
     */
    public List<ReportRow> listReports(long runId, CurrentUser user) {
        StringBuilder where = new StringBuilder("r.run_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(runId);
        if (!user.superAdmin()) {
            AssetRepository.appendScope(where, args, user);
        }
        String sql = "SELECT r.id, r.run_id, r.task_id, r.ci_no, c.name AS ci_name, r.status,"
                + " r.items_json, r.summary, r.collected_at"
                + " FROM inspect_report r"
                + " JOIN cmdb_ci c ON c.ci_no = r.ci_no"
                + " WHERE " + where
                + " ORDER BY r.id ASC";
        return jdbc.query(sql,
                (rs, i) -> new ReportRow(rs.getLong("id"), rs.getLong("run_id"),
                        rs.getString("task_id"), rs.getString("ci_no"), rs.getString("ci_name"),
                        rs.getString("status"), rs.getString("items_json"),
                        rs.getString("summary"),
                        rs.getObject("collected_at", LocalDateTime.class)), args.toArray());
    }

    // ------------------------------------------------------------------ 异常项

    public record IssueRow(long id, long reportId, long runId, String ciNo, String ciName,
                           String itemKey, String itemName, String severity, String valueText,
                           String handleType, String handleNo, Long handleBy,
                           LocalDateTime handleAt, LocalDateTime createdAt) {
    }

    public void insertIssue(long reportId, long runId, String ciNo, String itemKey, String itemName,
                            String severity, String valueText) {
        jdbc.update("INSERT INTO inspect_issue (report_id, run_id, ci_no, item_key, item_name,"
                        + " severity, value_text) VALUES (?,?,?,?,?,?,?)",
                reportId, runId, ciNo, itemKey, itemName, severity, valueText);
    }

    /** 清理某报告下的旧异常项：重算前先删，避免重复回收导致异常项翻倍 */
    public int deleteIssuesByReport(long reportId) {
        return jdbc.update("DELETE FROM inspect_issue WHERE report_id = ? AND handle_type = 'NONE'",
                reportId);
    }

    /** 异常项列表；同样按资产范围过滤 */
    public List<IssueRow> listIssues(Long runId, String handleType, CurrentUser user, int limit) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (runId != null) {
            where.append(" AND i.run_id = ?");
            args.add(runId);
        }
        if (handleType != null && !handleType.isBlank()) {
            where.append(" AND i.handle_type = ?");
            args.add(handleType);
        }
        if (!user.superAdmin()) {
            AssetRepository.appendScope(where, args, user);
        }
        args.add(limit);

        String sql = "SELECT i.id, i.report_id, i.run_id, i.ci_no, c.name AS ci_name,"
                + " i.item_key, i.item_name, i.severity, i.value_text,"
                + " i.handle_type, i.handle_no, i.handle_by, i.handle_at, i.created_at"
                + " FROM inspect_issue i"
                + " JOIN cmdb_ci c ON c.ci_no = i.ci_no"
                + " WHERE " + where
                + " ORDER BY i.id DESC LIMIT ?";
        return jdbc.query(sql,
                (rs, i) -> new IssueRow(rs.getLong("id"), rs.getLong("report_id"), rs.getLong("run_id"),
                        rs.getString("ci_no"), rs.getString("ci_name"), rs.getString("item_key"),
                        rs.getString("item_name"), rs.getString("severity"), rs.getString("value_text"),
                        rs.getString("handle_type"), rs.getString("handle_no"),
                        rs.getObject("handle_by", Long.class),
                        rs.getObject("handle_at", LocalDateTime.class),
                        rs.getObject("created_at", LocalDateTime.class)), args.toArray());
    }

    public Optional<IssueRow> findIssue(long id) {
        return jdbc.query("""
                        SELECT i.id, i.report_id, i.run_id, i.ci_no, COALESCE(c.name, '') AS ci_name,
                               i.item_key, i.item_name, i.severity, i.value_text,
                               i.handle_type, i.handle_no, i.handle_by, i.handle_at, i.created_at
                          FROM inspect_issue i
                          LEFT JOIN cmdb_ci c ON c.ci_no = i.ci_no
                         WHERE i.id = ?""",
                (rs, i) -> new IssueRow(rs.getLong("id"), rs.getLong("report_id"), rs.getLong("run_id"),
                        rs.getString("ci_no"), rs.getString("ci_name"), rs.getString("item_key"),
                        rs.getString("item_name"), rs.getString("severity"), rs.getString("value_text"),
                        rs.getString("handle_type"), rs.getString("handle_no"),
                        rs.getObject("handle_by", Long.class),
                        rs.getObject("handle_at", LocalDateTime.class),
                        rs.getObject("created_at", LocalDateTime.class)), id)
                .stream().findFirst();
    }

    public int markIssueHandled(long id, String handleType, String handleNo, long operatorId) {
        return jdbc.update("UPDATE inspect_issue SET handle_type=?, handle_no=?, handle_by=?, handle_at=?"
                        + " WHERE id=? AND handle_type='NONE'",
                handleType, handleNo, operatorId, Timestamp.valueOf(LocalDateTime.now(java.time.ZoneOffset.UTC)), id);
    }

    public int countIssues(long runId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM inspect_issue WHERE run_id = ?",
                Integer.class, runId);
        return n == null ? 0 : n;
    }
}
