package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.service.TicketWorkflowService;
import io.zmonit.cmdb.ticket.TicketState;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工单中心接口（OM 运维管理端，FR-OM-11~14）。
 *
 * <p>状态机、SLA 与派单规则全部在服务层，控制器只做参数收口与用户上下文装载；
 * 权限码与数据范围由服务层校验，不依赖前端隐藏按钮（IR-10）。</p>
 */
@RestController
@RequestMapping("/api/v1/tickets")
public class TicketController {

    private final TicketWorkflowService workflowService;
    private final AuthService authService;

    public TicketController(TicketWorkflowService workflowService, AuthService authService) {
        this.workflowService = workflowService;
        this.authService = authService;
    }

    @GetMapping
    public ApiResponse<io.zmonit.cmdb.dto.Dtos.PageResult<TicketWorkflowService.TicketView>> list(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer priority,
            @RequestParam(required = false) Long assigneeId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize) {
        TicketState state = (status == null || status.isBlank()) ? null : TicketState.of(status);
        return ApiResponse.ok(workflowService.search(currentUser(userId), state, priority, assigneeId,
                keyword, pageNo, pageSize));
    }

    @GetMapping("/stats")
    public ApiResponse<TicketWorkflowRepository.Stats> stats(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(workflowService.stats(currentUser(userId)));
    }

    /** 人工派单候选人（按在办单数升序），供前端下拉选择 */
    @GetMapping("/assignees")
    public ApiResponse<List<io.zmonit.cmdb.repo.TicketDispatchRepository.HandlerRow>> assignees(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(workflowService.assignees(currentUser(userId)));
    }

    @GetMapping("/{ticketNo}")
    public ApiResponse<TicketWorkflowService.TicketView> detail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String ticketNo) {
        return ApiResponse.ok(workflowService.detail(currentUser(userId), ticketNo));
    }

    /** 流转时间线（IR-03 可追溯） */
    @GetMapping("/{ticketNo}/operations")
    public ApiResponse<List<TicketWorkflowRepository.OperationRow>> operations(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String ticketNo) {
        return ApiResponse.ok(workflowService.operations(currentUser(userId), ticketNo));
    }

    /** 手工建单：与告警转单同池排队（IR-06），不另建通道 */
    @PostMapping
    public ApiResponse<TicketWorkflowService.TicketView> create(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody TicketWorkflowService.CreateRequest request) {
        return ApiResponse.ok(workflowService.create(currentUser(userId), request));
    }

    /** 流转：action 取 DISPATCH/TRANSFER/ACCEPT/RESOLVE/HANG/RESUME/CLOSE/REOPEN/CANCEL */
    @PostMapping("/{ticketNo}/actions")
    public ApiResponse<TicketWorkflowService.TicketView> act(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String ticketNo,
            @RequestBody TicketWorkflowService.ActionRequest request) {
        return ApiResponse.ok(workflowService.act(currentUser(userId), ticketNo, request));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
