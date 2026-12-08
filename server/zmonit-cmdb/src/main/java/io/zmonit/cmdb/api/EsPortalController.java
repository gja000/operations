package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.EsPortalRepository;
import io.zmonit.cmdb.service.EsHelpService;
import io.zmonit.cmdb.service.EsServiceRequestService;
import io.zmonit.cmdb.service.EsTicketService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 员工自助端接口（FR-ES-01~12）。
 *
 * <p>路径前缀 {@code /api/v1/es}：与 OM 端接口分离，便于网关按端做路由与限流；
 * 所有读写都按「提单人 = 当前用户」收口，员工无法通过改参数看到他人工单（IR-10）。</p>
 */
@RestController
@RequestMapping("/api/v1/es")
public class EsPortalController {

    private final EsTicketService ticketService;
    private final EsServiceRequestService requestService;
    private final EsHelpService helpService;
    private final EsPortalRepository portalRepository;
    private final AuthService authService;

    public EsPortalController(EsTicketService ticketService,
                              EsServiceRequestService requestService,
                              EsHelpService helpService,
                              EsPortalRepository portalRepository,
                              AuthService authService) {
        this.ticketService = ticketService;
        this.requestService = requestService;
        this.helpService = helpService;
        this.portalRepository = portalRepository;
        this.authService = authService;
    }

    // ------------------------------------------------------------------ 报障

    /** 故障类型枚举（可配，供下拉选择） */
    @GetMapping("/fault-types")
    public ApiResponse<List<EsPortalRepository.FaultType>> faultTypes(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        currentUser(userId);
        return ApiResponse.ok(portalRepository.faultTypes());
    }

    /** 提交报障：落工单中心排队，返回工单号与响应时限回执 */
    @PostMapping("/tickets")
    public ApiResponse<EsTicketService.ReportResult> report(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody EsTicketService.ReportRequest request) {
        return ApiResponse.ok(ticketService.report(currentUser(userId), request));
    }

    /** 我的单据（我提交的报障与服务申请对应工单） */
    @GetMapping("/tickets")
    public ApiResponse<List<EsTicketService.MyTicket>> myTickets(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(ticketService.myTickets(currentUser(userId)));
    }

    /** 进度跟踪：状态与流转记录均取自工单中心 */
    @GetMapping("/tickets/{ticketNo}")
    public ApiResponse<EsTicketService.Progress> progress(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String ticketNo) {
        return ApiResponse.ok(ticketService.progress(currentUser(userId), ticketNo));
    }

    /** 催办：返回下次可催办时间，窗口内重复催办返回 409 */
    @PostMapping("/tickets/{ticketNo}/urge")
    public ApiResponse<Map<String, Object>> urge(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String ticketNo) {
        LocalDateTime nextAllowed = ticketService.urge(currentUser(userId), ticketNo);
        return ApiResponse.ok(Map.of("nextAllowedAt", nextAllowed.toString()));
    }

    /** 完成确认与满意度评价（一单一评，独立于关闭） */
    @PostMapping("/tickets/{ticketNo}/acceptance")
    public ApiResponse<EsPortalRepository.AcceptanceRow> accept(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String ticketNo,
            @RequestBody EsTicketService.AcceptRequest request) {
        return ApiResponse.ok(ticketService.accept(currentUser(userId), ticketNo, request));
    }

    // ------------------------------------------------------------------ 服务申请

    /**
     * 服务目录（FR-ES-04、FR-ES-05、FR-ES-11）：帮助中心与申请页共用同一份只读目录，
     * 含 form_json 模板与 sla_note；查看目录不产生任何工单。
     */
    @GetMapping("/service-catalog")
    public ApiResponse<List<EsPortalRepository.CatalogRow>> catalogs(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(requestService.catalogs(currentUser(userId)));
    }

    @GetMapping("/approvers")
    public ApiResponse<List<EsPortalRepository.ApproverRow>> approvers(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(requestService.approvers(currentUser(userId)));
    }

    @PostMapping("/service-requests")
    public ApiResponse<EsServiceRequestService.RequestView> submit(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody EsServiceRequestService.SubmitRequest request) {
        return ApiResponse.ok(requestService.submit(currentUser(userId), request));
    }

    @GetMapping("/service-requests")
    public ApiResponse<List<EsServiceRequestService.RequestView>> myRequests(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(requestService.myRequests(currentUser(userId)));
    }

    @GetMapping("/service-requests/pending")
    public ApiResponse<List<EsServiceRequestService.RequestView>> pending(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(requestService.pendingApprovals(currentUser(userId)));
    }

    @PostMapping("/service-requests/{requestNo}/approve")
    public ApiResponse<EsServiceRequestService.RequestView> approve(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String requestNo,
            @RequestBody Map<String, String> body) {
        return ApiResponse.ok(requestService.approve(currentUser(userId), requestNo, body.get("opinion")));
    }

    @PostMapping("/service-requests/{requestNo}/reject")
    public ApiResponse<EsServiceRequestService.RequestView> reject(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String requestNo,
            @RequestBody Map<String, String> body) {
        return ApiResponse.ok(requestService.reject(currentUser(userId), requestNo, body.get("opinion")));
    }

    @PostMapping("/service-requests/{requestNo}/cancel")
    public ApiResponse<EsServiceRequestService.RequestView> cancel(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String requestNo,
            @RequestBody(required = false) Map<String, String> body) {
        return ApiResponse.ok(requestService.cancel(currentUser(userId), requestNo,
                body == null ? null : body.get("opinion")));
    }

    // ------------------------------------------------------------------ 帮助中心

    /** 知识检索（只读，不产生工单） */
    /**
     * 知识库检索（FR-ES-10、FR-ES-11、FR-ES-12）：只读，命中知识不生成工单；
     * 检索范围受数据范围约束，不返回超出权限的内容。
     */
    @GetMapping("/kb")
    public ApiResponse<List<EsPortalRepository.KbRow>> kb(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(helpService.search(currentUser(userId), keyword));
    }

    @GetMapping("/settings")
    public ApiResponse<EsPortalRepository.SettingRow> setting(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(helpService.setting(currentUser(userId)));
    }

    @PutMapping("/settings")
    public ApiResponse<EsPortalRepository.SettingRow> saveSetting(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody EsPortalRepository.SettingRow request) {
        return ApiResponse.ok(helpService.saveSetting(currentUser(userId), request));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
