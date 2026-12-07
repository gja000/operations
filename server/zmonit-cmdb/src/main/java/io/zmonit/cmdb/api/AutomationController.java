package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.AutomationRepository;
import io.zmonit.cmdb.service.AutomationService;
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
 * 自动化运维接口（OM 运维管理端，FR-OM-21~23）。
 *
 * <p>IR-04 的接口形态：{@code POST /apply} 只负责「申请」，
 * 高危脚本返回待审批单号而<b>不执行</b>；执行只发生在审批通过之后。</p>
 */
@RestController
@RequestMapping("/api/v1/automation")
public class AutomationController {

    private final AutomationService automationService;
    private final AuthService authService;

    public AutomationController(AutomationService automationService, AuthService authService) {
        this.automationService = automationService;
        this.authService = authService;
    }

    // ------------------------------------------------------------------ 脚本库

    @GetMapping("/scripts")
    public ApiResponse<List<AutomationRepository.ScriptRow>> scripts(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "false") boolean enabledOnly) {
        return ApiResponse.ok(automationService.scripts(currentUser(userId), enabledOnly));
    }

    @PostMapping("/scripts")
    public ApiResponse<Map<String, Object>> createScript(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody AutomationService.ScriptRequest request) {
        return ApiResponse.ok(Map.of("id", automationService.saveScript(currentUser(userId), null, request)));
    }

    @PutMapping("/scripts/{id}")
    public ApiResponse<Map<String, Object>> updateScript(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable long id,
            @RequestBody AutomationService.ScriptRequest request) {
        return ApiResponse.ok(Map.of("id", automationService.saveScript(currentUser(userId), id, request)));
    }

    // ------------------------------------------------------------------ 申请执行

    @PostMapping("/apply")
    public ApiResponse<AutomationService.ApplyResult> apply(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody AutomationService.ApplyRequest request) {
        return ApiResponse.ok(automationService.apply(currentUser(userId), request));
    }

    // ------------------------------------------------------------------ 审批

    @GetMapping("/approvals")
    public ApiResponse<List<AutomationRepository.ApprovalRow>> approvals(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(automationService.approvals(currentUser(userId), status));
    }

    /** 审批决策：通过后立即执行 */
    @PostMapping("/approvals/{approvalNo}/decide")
    public ApiResponse<Map<String, Object>> decide(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String approvalNo,
            @RequestBody Map<String, Object> body) {
        boolean approved = body != null && Boolean.TRUE.equals(body.get("approved"));
        String opinion = body == null || body.get("opinion") == null ? "" : String.valueOf(body.get("opinion"));
        return ApiResponse.ok(automationService.approve(currentUser(userId), approvalNo, approved, opinion));
    }

    // ------------------------------------------------------------------ 执行记录

    @GetMapping("/executions")
    public ApiResponse<List<AutomationRepository.ExecutionRow>> executions(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String approvalNo,
            @RequestParam(required = false) String ciNo) {
        return ApiResponse.ok(automationService.executions(currentUser(userId), approvalNo, ciNo));
    }

    /** 回读执行结果（从网关拉任务终态） */
    @PostMapping("/executions/sync")
    public ApiResponse<Map<String, Object>> sync(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String approvalNo) {
        return ApiResponse.ok(Map.of("synced", automationService.syncExecutions(currentUser(userId), approvalNo)));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
