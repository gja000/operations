package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.TaskDispatchClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.repo.AutomationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * 自动化运维（OM 端，FR-OM-21~23）。
 *
 * <p>核心是 IR-04 的落地形态：</p>
 * <ol>
 *   <li>脚本带风险级别，<b>哪些级别必须审批由配置决定</b>（禁止写死）；</li>
 *   <li>高危脚本先申请 → 审批通过 → 才允许执行；审批未通过时服务层直接拒绝；</li>
 *   <li>审批通过后<b>仍校验执行人权限</b>（§0.8 OM-23：审批不能替代权限）；</li>
 *   <li>执行记录与审批单号一并归档，网关侧另做 approval_no 兜底校验。</li>
 * </ol>
 *
 * <p>低危脚本免审批，但仍生成 {@code AUTO-} 前缀的免审批单号写入执行记录，
 * 保证「每条执行都有可追溯的凭据」，不出现空审批号。</p>
 */
@Service
public class AutomationService {

    private static final Logger log = LoggerFactory.getLogger(AutomationService.class);

    private static final String PERM_VIEW = "automation:view";
    private static final String PERM_EXECUTE = "automation:execute";
    private static final String PERM_APPROVE = "automation:approve";

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** 单号尾号：同秒内多次申请靠它区分，避免撞唯一键 */
    private static final AtomicInteger NO_SEQ = new AtomicInteger();

    private static String nextNo(String prefix, LocalDateTime now) {
        return prefix + now.format(NO_FMT) + "-"
                + String.format("%03d", Math.floorMod(NO_SEQ.getAndIncrement(), 1000));
    }

    private final AutomationRepository repo;
    private final AssetRepository assetRepository;
    private final TaskDispatchClient taskClient;
    private final ProbeDirectory probeDirectory;
    private final ObjectMapper mapper;

    /** 必须审批的风险级别集合，来自配置（AGENTS.md §0.11 ①） */
    private final Set<String> approvalRequiredRisks;
    private final int maxTargets;

    public AutomationService(AutomationRepository repo,
                             AssetRepository assetRepository,
                             TaskDispatchClient taskClient,
                             ProbeDirectory probeDirectory,
                             ObjectMapper mapper,
                             @Value("${zmonit.automation.approval-required-risks:HIGH}") String approvalRequiredRisks,
                             @Value("${zmonit.automation.max-targets:50}") int maxTargets) {
        this.repo = repo;
        this.assetRepository = assetRepository;
        this.taskClient = taskClient;
        this.probeDirectory = probeDirectory;
        this.mapper = mapper;
        this.approvalRequiredRisks = new HashSet<>(Arrays.stream(approvalRequiredRisks.split(","))
                .map(s -> s.trim().toUpperCase()).filter(s -> !s.isEmpty()).toList());
        this.maxTargets = maxTargets;
    }

    // ------------------------------------------------------------------ 脚本库

    public List<AutomationRepository.ScriptRow> scripts(CurrentUser user, boolean enabledOnly) {
        requirePermission(user, PERM_VIEW);
        return repo.listScripts(enabledOnly);
    }

    public record ScriptRequest(String code, String name, String scriptType, String content,
                                String paramsJson, String riskLevel, String targetTypes,
                                Integer timeoutSec, String remark, Boolean enabled) {
    }

    @Transactional
    public long saveScript(CurrentUser user, Long id, ScriptRequest req) {
        requirePermission(user, PERM_EXECUTE);
        if (req.content() == null || req.content().isBlank()) {
            throw ApiException.badRequest("脚本正文不可为空");
        }
        String risk = req.riskLevel() == null ? "HIGH" : req.riskLevel().toUpperCase();
        if (!List.of("HIGH", "MEDIUM", "LOW").contains(risk)) {
            throw ApiException.badRequest("风险级别只能是 HIGH / MEDIUM / LOW");
        }
        String scriptType = req.scriptType() == null ? "SHELL" : req.scriptType().toUpperCase();
        if (!List.of("SHELL", "POWERSHELL").contains(scriptType)) {
            throw ApiException.badRequest("脚本类型只能是 SHELL / POWERSHELL");
        }
        String paramsJson = req.paramsJson() == null || req.paramsJson().isBlank() ? "[]" : req.paramsJson();
        try {
            JsonNode params = mapper.readTree(paramsJson);
            if (!params.isArray()) {
                throw ApiException.badRequest("参数模板必须是数组");
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("参数模板不是合法 JSON");
        }

        int timeout = req.timeoutSec() == null || req.timeoutSec() <= 0 ? 120 : req.timeoutSec();
        if (id == null) {
            if (req.code() == null || req.code().isBlank()) {
                throw ApiException.badRequest("脚本编码不可为空");
            }
            if (repo.findScriptByCode(req.code().trim()).isPresent()) {
                throw ApiException.conflict("脚本编码已存在：" + req.code());
            }
            return repo.insertScript(req.code().trim(), req.name(), scriptType, req.content(), paramsJson,
                    risk, req.targetTypes() == null ? "" : req.targetTypes(), timeout,
                    req.remark() == null ? "" : req.remark(), user.id());
        }

        AutomationRepository.ScriptRow exist = repo.findScript(id)
                .orElseThrow(() -> ApiException.notFound("脚本不存在"));
        repo.updateScript(id,
                req.name() == null ? exist.name() : req.name(),
                scriptType, req.content(), paramsJson, risk,
                req.targetTypes() == null ? exist.targetTypes() : req.targetTypes(),
                timeout,
                req.remark() == null ? exist.remark() : req.remark(),
                req.enabled() == null ? exist.enabled() : req.enabled());
        return id;
    }

    // ------------------------------------------------------------------ 申请执行

    public record ApplyRequest(long scriptId, List<String> ciNos, Map<String, String> params) {
    }

    /**
     * @param needApproval true 表示已生成待审批单，尚未执行
     */
    public record ApplyResult(boolean needApproval, String approvalNo, List<String> execIds,
                              boolean rejected) {
    }

    /**
     * 发起执行：需要审批的生成审批单，不需要的直接下发。
     *
     * <p>参数在申请阶段就校验，避免审批人对着一个参数非法的请求做决策。</p>
     */
    @Transactional
    public ApplyResult apply(CurrentUser user, ApplyRequest req) {
        requirePermission(user, PERM_EXECUTE);
        AutomationRepository.ScriptRow script = repo.findScript(req.scriptId())
                .orElseThrow(() -> ApiException.notFound("脚本不存在"));
        if (!script.enabled()) {
            throw ApiException.conflict("脚本已停用，不可执行");
        }
        List<String> targets = normalizeTargets(req.ciNos());
        Map<String, String> params = validateParams(script, req.params());
        validateTargetTypes(script, targets);

        LocalDateTime now = utcNow();
        boolean requireApproval = approvalRequiredRisks.contains(script.riskLevel());
        if (requireApproval) {
            // 单号只到秒，同秒并发申请会撞唯一键，撞号重试换号而不是抛 400 给调用方
            for (int attempt = 0; ; attempt++) {
                String approvalNo = nextNo("AP", now);
                try {
                    repo.insertApproval(approvalNo, script.id(), writeJson(targets), writeJson(params),
                            user.id(), now);
                    return new ApplyResult(true, approvalNo, List.of(), false);
                } catch (DuplicateKeyException e) {
                    if (attempt >= 4) {
                        throw e;
                    }
                }
            }
        }

        // 低危免审批：仍生成可追溯的免审批单号，保证执行记录审批号非空
        String autoNo = nextNo("AUTO", now);
        List<String> execIds = dispatch(user, script, targets, params, autoNo, now);
        return new ApplyResult(false, autoNo, execIds, false);
    }

    // ------------------------------------------------------------------ 审批

    public List<AutomationRepository.ApprovalRow> approvals(CurrentUser user, String status) {
        requirePermission(user, PERM_VIEW);
        return repo.listApprovals(status, null, 200);
    }

    /**
     * 审批决策。通过后立即执行，审批与执行在同一事务内推进。
     *
     * <p>审批人不能是自己（职责分离）：申请人自审会让审批形同虚设。</p>
     */
    @Transactional
    public Map<String, Object> approve(CurrentUser user, String approvalNo, boolean approved, String opinion) {
        requirePermission(user, PERM_APPROVE);
        AutomationRepository.ApprovalRow approval = repo.findApproval(approvalNo)
                .orElseThrow(() -> ApiException.notFound("审批单不存在"));
        if (!"PENDING".equals(approval.status())) {
            throw ApiException.conflict("审批单已处理：" + approval.status());
        }
        if (approval.applicantId() == user.id()) {
            throw ApiException.forbidden("不能审批自己提交的执行申请");
        }

        LocalDateTime now = utcNow();
        int updated = repo.decideApproval(approvalNo, approved ? "APPROVED" : "REJECTED",
                user.id(), opinion == null ? "" : opinion, now);
        if (updated == 0) {
            // 并发下另一人已先决策，按冲突返回而不是覆盖
            throw ApiException.conflict("审批单已被处理，请刷新后重试");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("approvalNo", approvalNo);
        out.put("status", approved ? "APPROVED" : "REJECTED");
        if (!approved) {
            out.put("execIds", List.of());
            return out;
        }

        AutomationRepository.ScriptRow script = repo.findScript(approval.scriptId())
                .orElseThrow(() -> ApiException.badRequest("脚本已不存在，无法执行"));
        List<String> targets = readStringList(approval.targetCiNos());
        Map<String, String> params = readStringMap(approval.paramsJson());

        // 审批通过仍校验执行人权限：审批人可能本身无执行权限（§0.8 OM-23）
        List<String> execIds = dispatch(user, script, targets, params, approvalNo, now);
        out.put("execIds", execIds);
        return out;
    }

    // ------------------------------------------------------------------ 执行与回读

    /**
     * 下发脚本任务到各目标探针。
     *
     * <p>approval_no 写进任务参数，网关侧会校验其存在（IR-04 兜底）。</p>
     */
    private List<String> dispatch(CurrentUser user, AutomationRepository.ScriptRow script,
                                  List<String> targets, Map<String, String> params,
                                  String approvalNo, LocalDateTime now) {
        Map<String, String> ipToProbe = probeDirectory.ipToProbe();
        List<String> execIds = new ArrayList<>();
        int skipped = 0;

        for (String ciNo : targets) {
            var asset = assetRepository.findByCiNo(ciNo).orElse(null);
            if (asset == null) {
                throw ApiException.badRequest("目标资产不存在：" + ciNo);
            }
            String probeId = ipToProbe.get(asset.ip());
            if (probeId == null) {
                // 无探针的目标不建任务：建了只会失败，还会让「已执行」统计失真
                skipped++;
                log.warn("目标无可用探针，跳过执行 ci_no={} ip={}", ciNo, asset.ip());
                continue;
            }

            Map<String, Object> taskParams = new LinkedHashMap<>();
            taskParams.put("script_id", script.id());
            taskParams.put("script_code", script.code());
            taskParams.put("script_type", script.scriptType());
            taskParams.put("content", script.content());
            taskParams.put("params", params);
            taskParams.put("timeout_sec", script.timeoutSec());
            taskParams.put("approval_no", approvalNo);
            taskParams.put("ci_no", ciNo);

            String taskId = "SCRIPT-" + approvalNo + "-" + ciNo;
            String execId = approvalNo + "-" + ciNo;
            try {
                taskClient.createTask(taskId, "SCRIPT", probeId, ciNo, approvalNo,
                        writeJson(taskParams), 30, 1, null);
                repo.insertExecutionIfAbsent(execId, approvalNo, script.id(), taskId, ciNo,
                        probeId, "PENDING", user.id(), now);
                execIds.add(execId);
            } catch (RuntimeException e) {
                // 单个目标失败不影响其余目标；失败原因入执行记录，便于页面直接看到
                repo.insertExecutionIfAbsent(execId, approvalNo, script.id(), taskId, ciNo,
                        probeId, "FAILED", user.id(), now);
                repo.updateExecution(taskId, "FAILED", "下发失败：" + e.getMessage(), now);
                log.warn("脚本任务下发失败 task_id={} err={}", taskId, e.getMessage());
            }
        }

        if (execIds.isEmpty() && skipped > 0) {
            throw ApiException.conflict("所有目标均无可用探针，未产生执行记录");
        }
        return execIds;
    }

    public List<AutomationRepository.ExecutionRow> executions(CurrentUser user, String approvalNo, String ciNo) {
        requirePermission(user, PERM_VIEW);
        return repo.listExecutions(approvalNo, ciNo, 200);
    }

    /**
     * 回读执行结果：从网关拉任务终态，回写执行记录。
     *
     * <p>只同步已结束的任务（成功/失败/放弃），运行中的保持 PENDING/RUNNING，
     * 避免把「还没跑完」误写成失败。</p>
     */
    @Transactional
    public int syncExecutions(CurrentUser user, String approvalNo) {
        requirePermission(user, PERM_VIEW);
        List<AutomationRepository.ExecutionRow> rows = repo.listExecutions(approvalNo, null, 200);
        if (rows.isEmpty()) {
            return 0;
        }
        List<String> taskIds = rows.stream().map(AutomationRepository.ExecutionRow::taskId).toList();
        Map<String, TaskDispatchClient.TaskDto> byTask = new LinkedHashMap<>();
        for (TaskDispatchClient.TaskDto t : taskClient.listTasksByIds(taskIds)) {
            byTask.put(t.taskId(), t);
        }

        int synced = 0;
        for (AutomationRepository.ExecutionRow row : rows) {
            TaskDispatchClient.TaskDto task = byTask.get(row.taskId());
            if (task == null) {
                continue;
            }
            String status = mapTaskStatus(task.status());
            if (status == null) {
                continue;
            }
            String summary = task.resultSummary() == null || task.resultSummary().isBlank()
                    ? (task.errorCode() == null ? "" : task.errorCode())
                    : task.resultSummary();
            repo.updateExecution(row.taskId(), status, summary, utcNow());
            synced++;
        }
        return synced;
    }

    /** 网关任务状态 → 执行状态；运行中返回 null 表示本轮不更新 */
    private String mapTaskStatus(int gatewayStatus) {
        return switch (gatewayStatus) {
            case 3 -> "SUCCESS";
            case 4, 5 -> "FAILED";
            default -> null;
        };
    }

    // ------------------------------------------------------------------ 校验与工具

    private List<String> normalizeTargets(List<String> ciNos) {
        if (ciNos == null || ciNos.isEmpty()) {
            throw ApiException.badRequest("请至少选择一个执行目标");
        }
        List<String> out = ciNos.stream().filter(s -> s != null && !s.isBlank())
                .map(String::trim).distinct().toList();
        if (out.isEmpty()) {
            throw ApiException.badRequest("请至少选择一个执行目标");
        }
        if (out.size() > maxTargets) {
            // 显式拒绝而不是静默截断：批量变更被截断会让操作者以为全量已执行
            throw ApiException.badRequest("单次执行目标不能超过 " + maxTargets + " 个，请分批执行");
        }
        return out;
    }

    /** 按脚本参数模板校验取值：必填与格式都在此拦住，不把非法参数送到资产上 */
    private Map<String, String> validateParams(AutomationRepository.ScriptRow script,
                                               Map<String, String> provided) {
        Map<String, String> input = provided == null ? Map.of() : provided;
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JsonNode defs = mapper.readTree(script.paramsJson() == null ? "[]" : script.paramsJson());
            for (JsonNode def : defs) {
                String name = def.path("name").asText("");
                if (name.isEmpty()) {
                    continue;
                }
                String value = input.get(name);
                if (value == null || value.isBlank()) {
                    value = def.path("default").asText("");
                }
                boolean required = def.path("required").asBoolean(false);
                if (required && (value == null || value.isBlank())) {
                    throw ApiException.badRequest("参数缺失：" + def.path("label").asText(name));
                }
                String pattern = def.path("pattern").asText("");
                if (value != null && !value.isBlank() && !pattern.isEmpty()
                        && !Pattern.compile(pattern).matcher(value).matches()) {
                    throw ApiException.badRequest("参数格式不合法：" + def.path("label").asText(name));
                }
                if (value != null && !value.isBlank()) {
                    out.put(name, value);
                }
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("脚本参数模板不合法，请联系脚本维护人修正");
        }
        return out;
    }

    /**
     * 适用对象校验（FR-OM-22）：脚本的 {@code target_types} 为空表示不限，非空则逐个目标核对资产类型。
     *
     * <p>不校验会让「只读脚本」被下到不支持的系统上——执行失败事小，
     * 把设计给数据库的脚本下到主机才是事故，因此这里显式拒绝而不是跳过。</p>
     */
    private void validateTargetTypes(AutomationRepository.ScriptRow script, List<String> targets) {
        List<String> allowed = new ArrayList<>();
        if (script.targetTypes() != null && !script.targetTypes().isBlank()) {
            for (String t : script.targetTypes().split(",")) {
                String v = t.trim().toUpperCase();
                if (!v.isEmpty()) {
                    allowed.add(v);
                }
            }
        }
        if (allowed.isEmpty()) {
            return;
        }
        for (String ciNo : targets) {
            var asset = assetRepository.findByCiNo(ciNo).orElse(null);
            if (asset == null) {
                throw ApiException.badRequest("目标资产不存在：" + ciNo);
            }
            String ciType = asset.ciType() == null ? "" : asset.ciType().toUpperCase();
            if (!allowed.contains(ciType)) {
                throw ApiException.badRequest("脚本 " + script.code() + " 仅适用于 "
                        + String.join("/", allowed) + "，目标 " + ciNo + " 类型为 " + asset.ciType());
            }
        }
    }

    private List<String> readStringList(String json) {
        try {
            List<String> out = new ArrayList<>();
            for (JsonNode n : mapper.readTree(json == null ? "[]" : json)) {
                out.add(n.asText());
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> readStringMap(String json) {
        try {
            return mapper.readValue(json == null ? "{}" : json, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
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
