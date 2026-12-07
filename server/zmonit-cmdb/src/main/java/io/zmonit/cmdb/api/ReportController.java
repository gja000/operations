package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.service.ReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 报表分析接口（FR-OM-24~26）。
 *
 * <p>口径与明细同源：`/ticket-summary` 的每个指标都能通过 `/tickets` 下钻验证，
 * 避免出现「报表说关闭 20 单，明细只查得到 12 单」的对不上问题。</p>
 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final ReportService reportService;
    private final AuthService authService;

    public ReportController(ReportService reportService, AuthService authService) {
        this.reportService = reportService;
        this.authService = authService;
    }

    /** 工单报表：动作计数、SLA 达成、按级别/来源分布、在办负载、满意度 */
    @GetMapping("/ticket-summary")
    public ApiResponse<ReportService.TicketReport> ticketSummary(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResponse.ok(reportService.ticketReport(currentUser(userId), from, to));
    }

    /** 下钻明细：与报表同区间、同数据范围 */
    @GetMapping("/tickets")
    public ApiResponse<List<TicketWorkflowRepository.TicketRow>> drill(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(reportService.drill(currentUser(userId), from, to, status));
    }

    /** 告警收敛前后对比（FR-OM-25）：原始事件数、收敛后条数、抑制数与降噪率 */
    @GetMapping("/alert-convergence")
    public ApiResponse<ReportService.AlertConvergence> alertConvergence(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(reportService.alertConvergence(currentUser(userId)));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
