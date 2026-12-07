package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.InspectRepository;
import io.zmonit.cmdb.service.InspectService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 巡检中心接口（OM 运维管理端，FR-OM-15~17）。
 *
 * <p>异常出口只有两个动作：{@code TICKET}（整改，走工单中心统一建单入口）
 * 与 {@code ALERT}（转告警，仍受收敛约束）。不提供「直接关闭异常」或自建流转通道（IR-06）。</p>
 */
@RestController
@RequestMapping("/api/v1/inspect")
public class InspectController {

    private final InspectService inspectService;
    private final AuthService authService;

    public InspectController(InspectService inspectService, AuthService authService) {
        this.inspectService = inspectService;
        this.authService = authService;
    }

    // ------------------------------------------------------------------ 模板

    @GetMapping("/templates")
    public ApiResponse<List<InspectRepository.TemplateRow>> templates(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "false") boolean enabledOnly) {
        return ApiResponse.ok(inspectService.templates(currentUser(userId), enabledOnly));
    }

    @PostMapping("/templates")
    public ApiResponse<Map<String, Object>> createTemplate(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody InspectService.TemplateRequest request) {
        long id = inspectService.saveTemplate(currentUser(userId), null, request);
        return ApiResponse.ok(Map.of("id", id));
    }

    @PutMapping("/templates/{id}")
    public ApiResponse<Map<String, Object>> updateTemplate(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestBody InspectService.TemplateRequest request) {
        return ApiResponse.ok(Map.of("id", inspectService.saveTemplate(currentUser(userId), id, request)));
    }

    // ------------------------------------------------------------------ 计划

    @GetMapping("/plans")
    public ApiResponse<List<InspectRepository.PlanRow>> plans(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(inspectService.plans(currentUser(userId)));
    }

    @PostMapping("/plans")
    public ApiResponse<Map<String, Object>> createPlan(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody InspectService.PlanRequest request) {
        return ApiResponse.ok(Map.of("planNo", inspectService.savePlan(currentUser(userId), request)));
    }

    @PostMapping("/plans/{id}/toggle")
    public ApiResponse<Void> togglePlan(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestParam boolean enabled) {
        inspectService.togglePlan(currentUser(userId), id, enabled);
        return ApiResponse.<Void>ok(null);
    }

    /** 立即执行一次计划，返回批次号 */
    @PostMapping("/plans/{id}/run")
    public ApiResponse<Map<String, Object>> runNow(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id) {
        return ApiResponse.ok(Map.of("runNo", inspectService.runNow(currentUser(userId), id)));
    }

    // ------------------------------------------------------------------ 批次与报告

    @GetMapping("/runs")
    public ApiResponse<List<InspectRepository.RunRow>> runs(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(inspectService.runs(currentUser(userId), limit));
    }

    @GetMapping("/runs/{runNo}")
    public ApiResponse<InspectService.RunDetail> runDetail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String runNo) {
        return ApiResponse.ok(inspectService.runDetail(currentUser(userId), runNo));
    }

    /** 回收探针报告（可重复调用，报告按任务标识幂等） */
    @PostMapping("/runs/{runNo}/sync")
    public ApiResponse<Map<String, Object>> sync(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String runNo) {
        int reported = inspectService.syncRun(currentUser(userId), runNo);
        return ApiResponse.ok(Map.of("reported", reported));
    }

    // ------------------------------------------------------------------ 异常处置

    @GetMapping("/issues")
    public ApiResponse<List<InspectRepository.IssueRow>> issues(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) Long runId,
            @RequestParam(required = false) String handleType) {
        return ApiResponse.ok(inspectService.issues(currentUser(userId), runId, handleType));
    }

    /** 异常处置：handleType = TICKET（整改）/ ALERT（转告警） */
    @PostMapping("/issues/{id}/handle")
    public ApiResponse<Map<String, Object>> handle(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestBody Map<String, String> body) {
        String type = body == null ? null : body.get("handleType");
        String remark = body == null ? null : body.get("remark");
        return ApiResponse.ok(inspectService.handleIssue(currentUser(userId), id, type, remark));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
