package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.ce.ProbeScopeService;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.ReportRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.ticket.TicketState;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * 报表分析（FR-OM-24~26）。
 *
 * <p>口径可溯源：所有状态类指标都来自 {@code ticket_operation} 的动作时间戳，
 * 明细可下钻到具体工单号；汇总与明细使用同一套数据范围条件（IR-10）。</p>
 *
 * <p>空数据显式提示：区间内没有工单时返回 {@code note}，前端不得把 0 展示成「100% 达标」。</p>
 */
@Service
public class ReportService {

    private final ReportRepository reportRepository;
    private final TicketWorkflowRepository ticketRepository;
    private final AlertQueryClient alertClient;
    private final ProbeScopeService scopeService;

    public ReportService(ReportRepository reportRepository,
                         TicketWorkflowRepository ticketRepository,
                         AlertQueryClient alertClient,
                         ProbeScopeService scopeService) {
        this.reportRepository = reportRepository;
        this.ticketRepository = ticketRepository;
        this.alertClient = alertClient;
        this.scopeService = scopeService;
    }

    /** 工单报表（区间按建单时间归属，默认最近 30 天） */
    public record TicketReport(LocalDateTime from, LocalDateTime to,
                               ReportRepository.ActionCounts actions,
                               ReportRepository.SlaStats sla,
                               List<ReportRepository.Bucket> byPriority,
                               List<ReportRepository.Bucket> bySource,
                               List<ReportRepository.Bucket> workload,
                               ReportRepository.Acceptance acceptance,
                               String note) {
    }

    public TicketReport ticketReport(CurrentUser user, LocalDateTime from, LocalDateTime to) {
        requireReportView(user);
        LocalDateTime end = to == null ? LocalDateTime.now(ZoneOffset.UTC) : to;
        LocalDateTime begin = from == null ? end.minusDays(30) : from;
        if (!begin.isBefore(end)) {
            throw ApiException.badRequest("统计区间非法：起始时间必须早于结束时间");
        }

        var actions = reportRepository.actionCounts(user, begin, end);
        var sla = reportRepository.slaStats(user, begin, end);
        var acceptance = reportRepository.acceptance(user, begin, end);

        String note = actions.created() == 0
                ? "区间内没有工单数据，指标为 0 不代表达标"
                : "";

        return new TicketReport(begin, end, actions, sla,
                reportRepository.byPriority(user, begin, end),
                reportRepository.bySource(user, begin, end),
                reportRepository.workload(user),
                acceptance, note);
    }

    /** 下钻明细（上限 200 条，超出请缩小时间范围） */
    public List<TicketWorkflowRepository.TicketRow> drill(CurrentUser user, LocalDateTime from,
                                                          LocalDateTime to, String status) {
        requireReportView(user);
        LocalDateTime end = to == null ? LocalDateTime.now(ZoneOffset.UTC) : to;
        LocalDateTime begin = from == null ? end.minusDays(30) : from;
        if (!begin.isBefore(end)) {
            throw ApiException.badRequest("统计区间非法：起始时间必须早于结束时间");
        }
        TicketState state = (status == null || status.isBlank()) ? null : TicketState.of(status);
        return ticketRepository.drill(user, begin, end, state, 200);
    }

    /**
     * 告警收敛前后对比（FR-OM-25）。
     *
     * <p>口径：原始事件数取 ∑occur_count（合并前），收敛后条数取 COUNT(*)，
     * 两者均来自网关同一套数据范围条件，可与 {@link #alertSamples} 下钻核对。
     * 抑制率单独给出，避免把「合并」与「抑制」混成一个降噪数字。</p>
     */
    public record AlertConvergence(long rawEvents, long alerts, long suppressed,
                                   double reductionRate, List<AlertQueryClient.AlertDto> suppressedSamples,
                                   String note) {
    }

    public AlertConvergence alertConvergence(CurrentUser user) {
        requireReportView(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        AlertQueryClient.AlertStats stats = alertClient.stats(scope.restricted(), scope.ips());
        long raw = stats.rawEvents();
        long alerts = stats.total();
        // 全区间无事件时降噪率无意义，返回 0 并由 note 显式提示，禁止展示成 100%
        double rate = raw <= 0 ? 0d : (1d - (double) alerts / (double) raw);
        String note;
        if (raw <= 0) {
            note = "区间内没有告警数据，降噪率为 0 不代表收敛效果";
        } else if (stats.suppressed() == 0) {
            note = "区间内没有被抑制/静默的告警，降噪全部来自同源合并";
        } else {
            note = "";
        }
        return new AlertConvergence(raw, alerts, stats.suppressed(), rate,
                alertSamples(scope), note);
    }

    /** 被抑制/静默的告警样本（各取最近 10 条），供报表下钻核对抑制原因 */
    private List<AlertQueryClient.AlertDto> alertSamples(ProbeScopeService.Scope scope) {
        List<AlertQueryClient.AlertDto> out = new ArrayList<>();
        out.addAll(alertClient.list(1, 10, -1, 3, "", scope.restricted(), scope.ips()).list());
        out.addAll(alertClient.list(1, 10, -1, 4, "", scope.restricted(), scope.ips()).list());
        return out;
    }

    private void requireReportView(CurrentUser user) {
        if (user == null || !user.hasPermission("report:view")) {
            throw ApiException.forbidden("缺少权限：report:view");
        }
    }
}
