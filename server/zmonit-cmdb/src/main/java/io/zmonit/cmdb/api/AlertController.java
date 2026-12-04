package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.service.AlertService;
import io.zmonit.cmdb.service.TicketService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 告警中心接口（OM 运维管理端）。
 *
 * <p>对应 FR-OM-06~10：规则与分级（配置侧）、告警列表、通知与成单结果的可视化。
 * 告警数据属主在 Go 采集网关，本控制器只做聚合与数据范围判定（IR-10）。</p>
 */
@RestController
@RequestMapping("/api/v1/alerts")
public class AlertController {

    private final AlertService alertService;
    private final TicketService ticketService;
    private final AuthService authService;

    public AlertController(AlertService alertService, TicketService ticketService, AuthService authService) {
        this.alertService = alertService;
        this.ticketService = ticketService;
        this.authService = authService;
    }

    @GetMapping
    public ApiResponse<AlertQueryClient.AlertPage> list(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(defaultValue = "-1") int level,
            @RequestParam(defaultValue = "-1") int status,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(alertService.list(currentUser(userId), pageNo, pageSize, level, status, keyword));
    }

    @GetMapping("/stats")
    public ApiResponse<AlertQueryClient.AlertStats> stats(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(alertService.stats(currentUser(userId)));
    }

    @GetMapping("/{alertNo}")
    public ApiResponse<AlertQueryClient.AlertDto> detail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String alertNo) {
        return ApiResponse.ok(alertService.get(currentUser(userId), alertNo));
    }

    /**
     * 手动触发一次「通知 + 成单」扫描。
     *
     * <p>正常由定时任务驱动；提供手动入口是为了联调与验收时不必等待下一轮调度，
     * 不构成绕过收敛的通道（扫描对象只有状态=已通知的告警，IR-01）。</p>
     */
    @PostMapping("/dispatch-scan")
    public ApiResponse<TicketService.ScanResult> dispatchScan(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        CurrentUser user = currentUser(userId);
        if (!user.hasPermission("alert:handle")) {
            throw io.zmonit.cmdb.common.ApiException.forbidden("缺少权限：alert:handle");
        }
        return ApiResponse.ok(ticketService.scanAndDispatch());
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
