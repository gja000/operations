package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.ce.TaskDispatchClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.repo.InspectRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 巡检中心（OM 端，FR-OM-15~17）。
 *
 * <p>闭环位置：环节⑤「巡检与自动化」。三条硬约束：</p>
 * <ol>
 *   <li>下发复用采集指令通道（FR-CE-04）：经 Go 网关 TaskDispatch 下发 INSPECT 任务，
 *       不另建下发通道；</li>
 *   <li>异常出口只有两条：<b>整改</b>（走工单中心统一建单入口）与<b>转告警</b>
 *       （走网关告警收敛），禁止直连建单表或自建告警表（IR-06）；</li>
 *   <li>报告原文留在网关 ce_collect_report，本服务只存解析视图，可回溯（§0.8）。</li>
 * </ol>
 *
 * <p>数据范围（IR-10）：报告与异常项 JOIN cmdb_ci 后套用资产台账同一套范围条件，
 * 越权账号看不到范围外资产产生的巡检结果。</p>
 */
@Service
public class InspectService {

    private static final Logger log = LoggerFactory.getLogger(InspectService.class);

    private static final String PERM_VIEW = "inspect:view";
    private static final String PERM_MANAGE = "inspect:manage";
    private static final String PERM_HANDLE = "inspect:handle";

    private static final DateTimeFormatter RUN_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** 计划号尾号：同秒内多次创建靠它区分，避免撞唯一键 */
    private static final java.util.concurrent.atomic.AtomicInteger NO_SEQ =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 报告分片大小：gRPC 单次查 task_ids 上限 200 */
    private static final int TASK_CHUNK = 100;

    private final InspectRepository repo;
    private final TaskDispatchClient taskClient;
    private final ProbeDirectory probeDirectory;
    private final AssetRepository assetRepository;
    private final TicketIntakeService intakeService;
    private final AlertQueryClient alertClient;
    private final ObjectMapper mapper;

    private final int maxTargets;
    private final int defaultTimeoutSec;
    /** 报告回报时限：超过该秒数仍未回报的任务判 TIMEOUT，用于批次收口（避免永久 RUNNING） */
    private final int reportTimeoutSec;

    public InspectService(InspectRepository repo,
                          TaskDispatchClient taskClient,
                          ProbeDirectory probeDirectory,
                          AssetRepository assetRepository,
                          TicketIntakeService intakeService,
                          AlertQueryClient alertClient,
                          ObjectMapper mapper,
                          @Value("${zmonit.inspect.max-targets:500}") int maxTargets,
                          @Value("${zmonit.inspect.timeout-sec:60}") int defaultTimeoutSec,
                          @Value("${zmonit.inspect.report-timeout-sec:180}") int reportTimeoutSec) {
        this.repo = repo;
        this.taskClient = taskClient;
        this.probeDirectory = probeDirectory;
        this.assetRepository = assetRepository;
        this.intakeService = intakeService;
        this.alertClient = alertClient;
        this.mapper = mapper;
        this.maxTargets = maxTargets;
        this.defaultTimeoutSec = defaultTimeoutSec;
        this.reportTimeoutSec = reportTimeoutSec;
    }

    // ------------------------------------------------------------------ 模板

    public List<InspectRepository.TemplateRow> templates(CurrentUser user, boolean enabledOnly) {
        requirePermission(user, PERM_VIEW);
        return repo.listTemplates(enabledOnly);
    }

    public record TemplateRequest(String code, String name, String itemsJson, Integer timeoutSec,
                                  String remark, Boolean enabled) {
    }

    @Transactional
    public long saveTemplate(CurrentUser user, Long id, TemplateRequest req) {
        requirePermission(user, PERM_MANAGE);
        if (req.itemsJson() == null || req.itemsJson().isBlank()) {
            throw ApiException.badRequest("检查项清单 itemsJson 不可为空");
        }
        // 先校验可解析再落库，避免存进一个前端永远解不开的模板
        try {
            JsonNode items = mapper.readTree(req.itemsJson());
            if (!items.isArray() || items.isEmpty()) {
                throw ApiException.badRequest("检查项清单必须是数组且至少一项");
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("检查项清单不是合法 JSON");
        }
        int timeout = req.timeoutSec() == null || req.timeoutSec() <= 0 ? defaultTimeoutSec : req.timeoutSec();

        if (id == null) {
            if (req.code() == null || req.code().isBlank()) {
                throw ApiException.badRequest("模板编码不可为空");
            }
            return repo.insertTemplate(req.code().trim(), req.name(), req.itemsJson(), timeout,
                    req.remark() == null ? "" : req.remark());
        }
        InspectRepository.TemplateRow exist = repo.findTemplate(id)
                .orElseThrow(() -> ApiException.notFound("模板不存在"));
        repo.updateTemplate(id, req.name() == null ? exist.name() : req.name(),
                req.itemsJson(), timeout,
                req.remark() == null ? exist.remark() : req.remark(),
                req.enabled() == null ? exist.enabled() : req.enabled());
        return id;
    }

    // ------------------------------------------------------------------ 计划

    public List<InspectRepository.PlanRow> plans(CurrentUser user) {
        requirePermission(user, PERM_VIEW);
        return repo.listPlans();
    }

    public record PlanRequest(String name, Long templateId, String scopeType, Long deptId,
                              Long bizId, Long idcId, Integer intervalMinutes, Boolean enabled) {
    }

    @Transactional
    public String savePlan(CurrentUser user, PlanRequest req) {
        requirePermission(user, PERM_MANAGE);
        if (req.templateId() == null || repo.findTemplate(req.templateId()).isEmpty()) {
            throw ApiException.badRequest("模板不存在");
        }
        // 周期非法会让调度器每轮都命中同一计划，必须拦住
        if (req.intervalMinutes() == null || req.intervalMinutes() < 1) {
            throw ApiException.badRequest("执行周期必须为正整数分钟");
        }
        String scopeType = req.scopeType() == null ? "ALL" : req.scopeType().toUpperCase();
        if (!List.of("ALL", "ORG", "BIZ", "IDC").contains(scopeType)) {
            throw ApiException.badRequest("范围类型只能是 ALL / ORG / BIZ / IDC");
        }
        if ("ORG".equals(scopeType) && req.deptId() == null
                || "BIZ".equals(scopeType) && req.bizId() == null
                || "IDC".equals(scopeType) && req.idcId() == null) {
            throw ApiException.badRequest("所选范围类型必须提供对应范围值");
        }

        LocalDateTime now = utcNow();
        LocalDateTime next = now.plusMinutes(req.intervalMinutes());
        String planNo = "PLN" + now.format(RUN_NO_FMT) + "-"
                + String.format("%03d", Math.floorMod(NO_SEQ.getAndIncrement(), 1000));
        repo.insertPlan(planNo, req.name() == null ? "未命名巡检计划" : req.name(),
                req.templateId(), scopeType, req.deptId(), req.bizId(), req.idcId(),
                req.intervalMinutes(), req.enabled() == null || req.enabled(),
                next, user.id());
        return planNo;
    }

    public void togglePlan(CurrentUser user, long planId, boolean enabled) {
        requirePermission(user, PERM_MANAGE);
        InspectRepository.PlanRow plan = repo.findPlan(planId)
                .orElseThrow(() -> ApiException.notFound("计划不存在"));
        LocalDateTime next = enabled
                ? utcNow().plusMinutes(plan.intervalMinutes())
                : plan.nextRunAt();
        repo.updatePlanEnabled(planId, enabled, next);
    }

    // ------------------------------------------------------------------ 执行

    /**
     * 执行到期计划（由调度器调用，无用户上下文）。
     *
     * @return 本轮成功执行（创建了批次）的计划数
     */
    public int executeDuePlans() {
        LocalDateTime now = utcNow();
        List<InspectRepository.PlanRow> due = repo.duePlans(now, 20);
        if (due.isEmpty()) {
            return 0;
        }
        int executed = 0;
        for (InspectRepository.PlanRow plan : due) {
            try {
                executePlan(plan, now);
                executed++;
            } catch (RuntimeException e) {
                // 单计划失败不能拖垮整轮调度；推进 next_run_at 防止每轮重复撞同一错误
                log.error("巡检计划执行失败 plan_no={} err={}", plan.planNo(), e.getMessage(), e);
            } finally {
                repo.markPlanRun(plan.id(), now, now.plusMinutes(plan.intervalMinutes()));
            }
        }
        return executed;
    }

    /** 立即执行一次计划（管理端手动触发，FR-OM-15 的「立即巡检」） */
    public String runNow(CurrentUser user, long planId) {
        requirePermission(user, PERM_MANAGE);
        InspectRepository.PlanRow plan = repo.findPlan(planId)
                .orElseThrow(() -> ApiException.notFound("计划不存在"));
        LocalDateTime now = utcNow();
        return executePlan(plan, now);
    }

    /**
     * 单次执行：解析范围 → 换算探针 → 逐目标下发任务 → 落批次与任务记录。
     *
     * <p>范围里没有资产、或资产都没有在线探针时，仍创建批次但目标数为 0，
     * 页面上显式说明「无可巡检目标」，而不是假装执行成功。</p>
     */
    @Transactional
    public String executePlan(InspectRepository.PlanRow plan, LocalDateTime now) {
        InspectRepository.TemplateRow template = repo.findTemplate(plan.templateId())
                .orElseThrow(() -> ApiException.badRequest("计划引用的模板不存在"));

        List<InspectRepository.TargetRow> targets = repo.targets(plan.scopeType(),
                plan.scopeDeptId(), plan.scopeBizId(), plan.scopeIdcId(), maxTargets + 1);
        if (targets.size() > maxTargets) {
            targets = targets.subList(0, maxTargets);
        }

        Map<String, String> ipToProbe = probeByIp();
        String runNo = "RUN" + now.format(RUN_NO_FMT) + "-" + plan.planNo();
        long runId = repo.insertRun(runNo, plan.id(), "RUNNING", targets.size(), now);

        String batchId = "INSPECT-" + runNo;
        int dispatched = 0;
        for (InspectRepository.TargetRow t : targets) {
            String probeId = ipToProbe.get(t.ip());
            if (probeId == null) {
                // 无探针的资产不建任务：建了只会超时，还会污染「已下发」统计
                continue;
            }
            String taskId = "INSPECT-" + runNo + "-" + t.ciNo();
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("template_code", template.code());
            params.put("items", readJson(template.itemsJson()));
            params.put("timeout_sec", template.timeoutSec());
            params.put("ci_no", t.ciNo());

            try {
                taskClient.createTask(taskId, "INSPECT", probeId, t.ciNo(), batchId,
                        writeJson(params), 50, 3, null);
                repo.insertTaskIfAbsent(runId, taskId, t.ciNo(), probeId);
                dispatched++;
            } catch (RuntimeException e) {
                // 单目标下发失败不影响其余目标；失败原因留在任务小结里可供页面查看
                log.warn("巡检任务下发失败 task_id={} err={}", taskId, e.getMessage());
                repo.insertTaskIfAbsent(runId, taskId, t.ciNo(), probeId);
                repo.updateTaskStatus(taskId, "FAIL", "下发失败：" + e.getMessage());
            }
        }

        repo.updateRunProgress(runId, dispatched, 0, 0);
        if (dispatched == 0) {
            repo.finishRun(runId, "DONE", now);
        }
        log.info("巡检批次下发完成 run_no={} targets={} dispatched={}", runNo, targets.size(), dispatched);
        return runNo;
    }

    // ------------------------------------------------------------------ 结果回收

    public List<InspectRepository.RunRow> runs(CurrentUser user, int limit) {
        requirePermission(user, PERM_VIEW);
        return repo.listRuns(limit <= 0 || limit > 200 ? 50 : limit);
    }

    public record RunDetail(InspectRepository.RunRow run,
                            List<InspectRepository.TaskRow> tasks,
                            List<InspectRepository.ReportRow> reports,
                            List<InspectRepository.IssueRow> issues) {
    }

    public RunDetail runDetail(CurrentUser user, String runNo) {
        requirePermission(user, PERM_VIEW);
        InspectRepository.RunRow run = repo.findRun(runNo)
                .orElseThrow(() -> ApiException.notFound("巡检批次不存在"));
        return new RunDetail(run, repo.listTasks(run.id()),
                repo.listReports(run.id(), user),
                repo.listIssues(run.id(), null, user, 500));
    }

    /** 异常项列表（未处置优先展示，由前端排序） */
    public List<InspectRepository.IssueRow> issues(CurrentUser user, Long runId, String handleType) {
        requirePermission(user, PERM_VIEW);
        return repo.listIssues(runId, handleType, user, 500);
    }

    /**
     * 回收某批次的探针报告（拉取 → 解析 → 判档 → 落报告与异常项）。
     *
     * <p>可重复调用：报告按 task_id 幂等 upsert，未处置的异常项先删后建，
     * 已处置的（handle_type != NONE）保留，避免重算把处置痕迹冲掉。</p>
     */
    @Transactional
    public int syncRun(CurrentUser user, String runNo) {
        requirePermission(user, PERM_VIEW);
        InspectRepository.RunRow run = repo.findRun(runNo)
                .orElseThrow(() -> ApiException.notFound("巡检批次不存在"));

        List<InspectRepository.TaskRow> tasks = repo.listTasks(run.id());
        if (tasks.isEmpty()) {
            return 0;
        }

        InspectRepository.PlanRow plan = repo.findPlan(run.planId()).orElse(null);
        Map<String, ItemDef> defs = plan == null ? Map.of() : itemDefs(plan.templateId());

        List<String> taskIds = new ArrayList<>(tasks.size());
        for (InspectRepository.TaskRow t : tasks) {
            taskIds.add(t.taskId());
        }

        Map<String, TaskDispatchClient.ReportDto> byTask = new HashMap<>();
        for (int i = 0; i < taskIds.size(); i += TASK_CHUNK) {
            List<String> chunk = taskIds.subList(i, Math.min(i + TASK_CHUNK, taskIds.size()));
            TaskDispatchClient.ReportPage page = taskClient.listReports(chunk, null, "inspect", null);
            for (TaskDispatchClient.ReportDto r : page.list()) {
                byTask.putIfAbsent(r.taskId(), r);
            }
        }

        int reported = 0;
        int issueCount = 0;
        for (InspectRepository.TaskRow t : tasks) {
            TaskDispatchClient.ReportDto report = byTask.get(t.taskId());
            if (report == null) {
                continue;
            }
            reported++;
            ParsedReport parsed = parse(report.payload(), defs);
            repo.upsertReport(run.id(), t.taskId(), t.ciNo(), parsed.status(),
                    parsed.itemsJson(), parsed.summary(), toLdt(report.collectedAt()));
            repo.updateTaskStatus(t.taskId(), parsed.status(), parsed.summary());

            Optional<Long> reportId = repo.findReportIdByTask(t.taskId());
            if (reportId.isPresent()) {
                repo.deleteIssuesByReport(reportId.get());
                for (ParsedIssue issue : parsed.issues()) {
                    repo.insertIssue(reportId.get(), run.id(), t.ciNo(), issue.key(), issue.name(),
                            issue.severity(), issue.valueText());
                    issueCount++;
                }
            }
        }

        // 超时收口：探针离线时任务永远领不走，若只按「已回报数」判断，
        // 批次会永久停在 RUNNING，报表与页面都无法判断这一轮到底有没有跑完。
        int timedOut = 0;
        LocalDateTime deadline = run.startedAt().plusSeconds(reportTimeoutSec);
        if (utcNow().isAfter(deadline)) {
            for (InspectRepository.TaskRow t : repo.listPendingTasks(run.id())) {
                repo.updateTaskStatus(t.taskId(), "TIMEOUT", "超过回报时限（" + reportTimeoutSec + "s），未收到探针结果");
                timedOut++;
            }
        }

        int dispatched = run.dispatched();
        repo.updateRunProgress(run.id(), dispatched, reported, issueCount);
        // 用库内实际终结数收口，避免多次 sync 重复计数；
        // 只从 RUNNING 收口一次，重复 sync 不覆盖已落定的 DONE/PARTIAL
        long settled = repo.countSettledTasks(run.id());
        if (dispatched > 0 && settled >= dispatched && "RUNNING".equals(run.status())) {
            // 超时或部分检查项取值失败都算没跑全，批次判 PARTIAL 而不是 DONE
            String terminal = repo.countDegradedTasks(run.id()) > 0 ? "PARTIAL" : "DONE";
            repo.finishRun(run.id(), terminal, utcNow());
        }
        if (timedOut > 0) {
            log.warn("巡检批次存在未回报任务已判超时 run_no={} timedOut={}", runNo, timedOut);
        }
        return reported;
    }

    // ------------------------------------------------------------------ 异常出口

    /**
     * 处置异常项：整改(建工单) 或 转告警。
     *
     * <p>两条路径都是「统一入口」：建单走 TicketIntakeService（与告警转单同池排队），
     * 转告警走网关 IngestAlert（仍受收敛约束）。本方法不产生第三条通道（IR-06）。</p>
     */
    @Transactional
    public Map<String, Object> handleIssue(CurrentUser user, long issueId, String handleType, String remark) {
        requirePermission(user, PERM_HANDLE);
        InspectRepository.IssueRow issue = repo.findIssue(issueId)
                .orElseThrow(() -> ApiException.notFound("异常项不存在"));
        if (!"NONE".equals(issue.handleType())) {
            throw ApiException.conflict("该异常项已处置（" + issue.handleType() + " " + issue.handleNo() + "）");
        }

        String type = handleType == null ? "" : handleType.toUpperCase();
        String handleNo;
        if ("TICKET".equals(type)) {
            // 整改：走工单中心统一建单入口，与告警转单同池排队
            // 归属取自 CMDB 台账；资产已被删除时置空，由工单侧按「四要素缺一」降级人工
            var asset = assetRepository.findByCiNo(issue.ciNo()).orElse(null);
            String title = "巡检异常整改：" + issue.ciName() + " " + issue.itemName();
            String content = "巡检批次异常，实测值 " + issue.valueText()
                    + "（" + issue.severity() + "）。来源：巡检中心，异常项 #" + issue.id();
            handleNo = intakeService.intake(user, new TicketIntakeService.Intake(
                    title, content, "INSPECTION", "INSPECTION", "INSP-" + issue.id(),
                    "CRIT".equals(issue.severity()) ? 1 : 2,
                    issue.ciNo(),
                    asset == null ? null : asset.deptId(),
                    asset == null ? null : asset.bizId(),
                    asset == null ? null : asset.idcId(),
                    remark == null ? "巡检异常转整改" : remark));
        } else if ("ALERT".equals(type)) {
            // 转告警：仍走收敛，被抑制时如实反馈，不自行越过 IR-01
            AlertQueryClient.IngestResult r = alertClient.ingest("INSPECTION",
                    "INSP-" + issue.id(), "", issue.ciName(), issue.itemKey(),
                    "CRIT".equals(issue.severity()) ? 1 : 2,
                    "巡检异常：" + issue.itemName(),
                    "实测值 " + issue.valueText() + "，来自巡检批次 " + issue.runId(),
                    issue.valueText(), System.currentTimeMillis());
            handleNo = r.alertNo();
            if (r.suppressed()) {
                // 抑制属正常收敛结果：异常项仍标记为已转告警，但把原因带回去让人知道为何没通知
                repo.markIssueHandled(issueId, "ALERT", handleNo, user.id());
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("handleType", "ALERT");
                out.put("handleNo", handleNo);
                out.put("suppressed", true);
                out.put("suppressReason", r.suppressReason());
                return out;
            }
        } else {
            throw ApiException.badRequest("处置类型只能是 TICKET（整改）或 ALERT（转告警）");
        }

        repo.markIssueHandled(issueId, type, handleNo, user.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("handleType", type);
        out.put("handleNo", handleNo);
        out.put("suppressed", false);
        return out;
    }

    // ------------------------------------------------------------------ 解析

    /** 检查项定义（来自模板 items_json）；包内可见以便单测直接构造 */
    record ItemDef(String key, String name, String unit, String direction,
                   Double warn, Double crit) {
    }

    record ParsedIssue(String key, String name, String severity, String valueText) {
    }

    record ParsedReport(String status, String itemsJson, String summary,
                        List<ParsedIssue> issues) {
    }

    private Map<String, ItemDef> itemDefs(long templateId) {
        Map<String, ItemDef> out = new HashMap<>();
        repo.findTemplate(templateId).ifPresent(t -> {
            try {
                for (JsonNode n : mapper.readTree(t.itemsJson())) {
                    String key = n.path("key").asText("");
                    if (key.isEmpty()) {
                        continue;
                    }
                    out.put(key, new ItemDef(key, n.path("name").asText(key), n.path("unit").asText(""),
                            n.path("direction").asText("HIGH").toUpperCase(),
                            n.hasNonNull("warn") ? n.get("warn").asDouble() : null,
                            n.hasNonNull("crit") ? n.get("crit").asDouble() : null));
                }
            } catch (Exception e) {
                log.warn("模板检查项解析失败 template_id={} err={}", templateId, e.getMessage());
            }
        });
        return out;
    }

    /**
     * 解析探针报告并按模板阈值判档。
     *
     * <p>期望结构 {@code {"items":[{"key":"cpu","value":88.5}]}}；结构不符时判 FAIL，
     * 摘要写明「报告无法解析」，不静默当成功——巡检假阳性比漏检更危险。</p>
     *
     * <p>单项取值失败（探针回 error，或 value 缺失）同样不能算正常：该项记 UNKNOWN
     * 异常项、任务判 PARTIAL。否则模板里写错一个键（如 collect:memory）时，
     * 探针只回 error 不回 value，页面会显示「全部检查项正常」——没测到被当成没异常。</p>
     */
    ParsedReport parse(String payload, Map<String, ItemDef> defs) {
        List<ParsedIssue> issues = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        int critCount = 0;
        int warnCount = 0;
        int unknownCount = 0;

        try {
            JsonNode root = mapper.readTree(payload == null ? "" : payload);
            JsonNode items = root.path("items");
            if (!items.isArray()) {
                return new ParsedReport("FAIL", "[]", "报告结构无法解析（缺少 items 数组）", List.of());
            }
            for (JsonNode it : items) {
                String key = it.path("key").asText("");
                double value = it.path("value").asDouble(Double.NaN);
                String itemError = it.path("error").asText("").trim();
                ItemDef def = defs.get(key);
                String name = def == null ? key : def.name();

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", key);
                row.put("name", name);
                row.put("value", Double.isNaN(value) ? null : value);
                row.put("unit", def == null ? "" : def.unit());

                String severity = null;
                if (!itemError.isEmpty() || Double.isNaN(value)) {
                    // 取值失败与「测了正常」是两件事，不能因为拿到 null 就落成通过
                    severity = "UNKNOWN";
                    row.put("error", itemError.isEmpty() ? "探针未返回有效值" : itemError);
                } else if (def != null) {
                    severity = grade(value, def);
                    row.put("warn", def.warn());
                    row.put("crit", def.crit());
                }
                row.put("severity", severity);
                rows.add(row);

                if ("CRIT".equals(severity)) {
                    critCount++;
                    issues.add(new ParsedIssue(key, name, "CRIT", formatValue(value, def.unit())));
                } else if ("WARN".equals(severity)) {
                    warnCount++;
                    issues.add(new ParsedIssue(key, name, "WARN", formatValue(value, def.unit())));
                } else if ("UNKNOWN".equals(severity)) {
                    unknownCount++;
                    // value_text 列宽 128，超长截断，避免一条长错误让整批落库失败
                    issues.add(new ParsedIssue(key, name, "UNKNOWN",
                            truncate(itemError.isEmpty() ? "未取到值" : "取值失败：" + itemError, 120)));
                }
            }
        } catch (Exception e) {
            return new ParsedReport("FAIL", "[]", "报告解析失败：" + e.getMessage(), List.of());
        }

        if (rows.isEmpty()) {
            // 报告里一项都没有同样不能当「全部正常」
            return new ParsedReport("FAIL", "[]", "报告无检查项结果（items 为空）", List.of());
        }

        String status = critCount > 0 ? "FAIL" : unknownCount > 0 ? "PARTIAL" : warnCount > 0 ? "WARN" : "PASS";
        String summary;
        if (critCount > 0) {
            summary = "存在严重异常 " + critCount + " 项"
                    + (unknownCount > 0 ? "，另有 " + unknownCount + " 项取值失败" : "");
        } else if (unknownCount > 0) {
            summary = unknownCount + " 项取值失败，未取到有效值（共 " + rows.size() + " 项）";
        } else if (warnCount > 0) {
            summary = "存在警告 " + warnCount + " 项";
        } else {
            summary = "全部检查项正常";
        }
        return new ParsedReport(status, writeJson(rows), summary, issues);
    }

    private String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    /** 阈值方向由模板 direction 决定，禁止假定「越大越差」 */
    private String grade(double value, ItemDef def) {
        if ("LOW".equals(def.direction())) {
            if (def.crit() != null && value <= def.crit()) {
                return "CRIT";
            }
            if (def.warn() != null && value <= def.warn()) {
                return "WARN";
            }
            return null;
        }
        if (def.crit() != null && value >= def.crit()) {
            return "CRIT";
        }
        if (def.warn() != null && value >= def.warn()) {
            return "WARN";
        }
        return null;
    }

    private String formatValue(double value, String unit) {
        return String.format(java.util.Locale.ROOT, "%.2f%s", value, unit == null ? "" : unit);
    }

    // ------------------------------------------------------------------ 工具

    /** 探针 IP → probe_id 映射（统一收口在 ProbeDirectory，避免与自动化侧口径分叉） */
    private Map<String, String> probeByIp() {
        return probeDirectory.ipToProbe();
    }

    private JsonNode readJson(String json) {
        try {
            return mapper.readTree(json == null ? "[]" : json);
        } catch (Exception e) {
            return mapper.createArrayNode();
        }
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return "[]";
        }
    }

    private LocalDateTime toLdt(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.ofInstant(java.time.Instant.parse(iso), ZoneOffset.UTC);
        } catch (Exception e) {
            return null;
        }
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    }

    private void requirePermission(CurrentUser user, String code) {
        if (!user.hasPermission(code)) {
            throw ApiException.forbidden("缺少权限：" + code);
        }
    }
}
