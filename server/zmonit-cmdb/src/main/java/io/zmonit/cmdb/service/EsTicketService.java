package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.config.EsProperties;
import io.zmonit.cmdb.repo.EsPortalRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.OperationRow;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.TicketRow;
import io.zmonit.cmdb.ticket.TicketState;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 员工自助报障与进度跟踪（FR-ES-01~03、FR-ES-07~09）。
 *
 * <p>关键约束：</p>
 * <ul>
 *   <li>报障直接落工单中心队列（IR-06），优先级取配置默认值，员工不自选级别；</li>
 *   <li>进度直接读工单状态，不维护第二套状态（避免与 OM 口径漂移）；</li>
 *   <li>员工只能看到自己的单据（按 reporter_id 判定，属 IR-10 的数据范围特例）；</li>
 *   <li>完成确认与满意度评价独立于工单关闭，一单一评且不可代填（FR-OM-14 / FR-ES-09）。</li>
 * </ul>
 */
@Service
public class EsTicketService {

    private final EsPortalRepository esRepository;
    private final TicketWorkflowRepository ticketRepository;
    private final TicketIntakeService intakeService;
    private final TicketSlaService slaService;
    private final AuditService auditService;
    private final EsProperties props;

    public EsTicketService(EsPortalRepository esRepository,
                           TicketWorkflowRepository ticketRepository,
                           TicketIntakeService intakeService,
                           TicketSlaService slaService,
                           AuditService auditService,
                           EsProperties props) {
        this.esRepository = esRepository;
        this.ticketRepository = ticketRepository;
        this.intakeService = intakeService;
        this.slaService = slaService;
        this.auditService = auditService;
        this.props = props;
    }

    public record ReportRequest(String faultType, String title, String content, String assetCiNo) {
    }

    public record ReportResult(String ticketNo, int priority, String status, String statusLabel,
                               LocalDateTime slaResponseDueAt) {
    }

    public record MyTicket(String ticketNo, String title, int priority, String status,
                           String statusLabel, String assigneeName, String assetCiNo,
                           LocalDateTime createdAt, LocalDateTime closedAt,
                           boolean responseOverdue, boolean accepted) {
    }

    public record Progress(TicketRow ticket, String statusLabel, boolean responseOverdue,
                           List<OperationRow> operations, EsPortalRepository.AcceptanceRow acceptance) {
    }

    public record AcceptRequest(boolean satisfied, Integer rating, String comment) {
    }

    private static final java.util.Map<TicketState, String> LABELS = java.util.Map.of(
            TicketState.PENDING_DISPATCH, "待派单",
            TicketState.DISPATCHED, "已派单",
            TicketState.PROCESSING, "处理中",
            TicketState.PENDING_ACCEPT, "待验收",
            TicketState.CLOSED, "已关闭",
            TicketState.HUNG, "挂起",
            TicketState.CANCELED, "取消");

    /**
     * 提交报障：落工单中心队列，返回工单号与响应时限（FR-ES-01、FR-ES-02、FR-ES-03）。
     *
     * <p>FR-ES-02 的两项要求都在这里落地：故障类型取自可配置枚举
     * （{@code es_fault_type}，不写死代码常量）；回执必须同时含工单号与预计响应时间，
     * 缺一即视为回执不完整。</p>
     */
    public ReportResult report(CurrentUser user, ReportRequest req) {
        requireEmployee(user);
        if (req == null || req.title() == null || req.title().isBlank()) {
            throw ApiException.badRequest("请填写故障标题");
        }
        if (req.content() == null || req.content().isBlank()) {
            throw ApiException.badRequest("请描述故障现象");
        }
        String faultType = (req.faultType() == null || req.faultType().isBlank())
                ? "OTHER" : req.faultType().trim();
        if (!esRepository.faultTypeEnabled(faultType)) {
            throw ApiException.badRequest("故障类型不可用：" + faultType);
        }

        String ticketNo = intakeService.intake(user, new TicketIntakeService.Intake(
                req.title().trim(),
                "【自助报障·" + faultType + "】\n" + req.content().trim(),
                "INCIDENT",
                "SELF_SERVICE",
                null,
                // 优先级取配置：员工报障默认 P3，避免把个人故障提成 P0 挤占资源
                Math.min(4, Math.max(0, props.getDefaultPriority())),
                req.assetCiNo(),
                user.deptId(), null, null,
                "员工自助报障（" + faultType + "）"));

        TicketRow row = ticketRepository.findByNo(ticketNo).orElseThrow(
                () -> new IllegalStateException("建单后无法读取工单：" + ticketNo));
        auditService.ok(user, AuditService.Action.ES_REPORT, "TICKET", ticketNo,
                "自助报障：" + req.title().trim() + "（类型 " + faultType + "）");

        return new ReportResult(ticketNo, row.priority(), row.status().name(),
                LABELS.getOrDefault(row.status(), row.status().name()), row.slaResponseDueAt());
    }

    /** 我的单据（我提的报障与服务申请生成的工单） */
    public List<MyTicket> myTickets(CurrentUser user) {
        requireEmployee(user);
        LocalDateTime now = TicketWorkflowRepository.now();
        return ticketRepository.byReporter(user.id(), props.getListLimit()).stream()
                .map(row -> new MyTicket(
                        row.ticketNo(), row.title(), row.priority(), row.status().name(),
                        LABELS.getOrDefault(row.status(), row.status().name()),
                        row.assigneeName(), row.assetCiNo(), row.createdAt(), row.closedAt(),
                        slaService.responseOverdue(row.slaResponseDueAt(), row.firstResponseAt(), now),
                        esRepository.acceptance(row.ticketNo()).isPresent()))
                .toList();
    }

    /** 进度跟踪：状态与流转记录都取自工单中心，不另建状态（FR-ES-07） */
    public Progress progress(CurrentUser user, String ticketNo) {
        requireEmployee(user);
        TicketRow row = mustOwn(user, ticketNo);
        LocalDateTime now = TicketWorkflowRepository.now();
        return new Progress(row,
                LABELS.getOrDefault(row.status(), row.status().name()),
                slaService.responseOverdue(row.slaResponseDueAt(), row.firstResponseAt(), now),
                ticketRepository.operations(ticketNo, 100),
                esRepository.acceptance(ticketNo).orElse(null));
    }

    /** 催办：有频次控制，窗口内重复催办直接拒绝（FR-ES-07） */
    public LocalDateTime urge(CurrentUser user, String ticketNo) {
        requireEmployee(user);
        TicketRow row = mustOwn(user, ticketNo);
        if (row.status().terminal()) {
            throw ApiException.conflict("工单已" + LABELS.getOrDefault(row.status(), row.status().name())
                    + "，无需催办");
        }

        LocalDateTime now = TicketWorkflowRepository.now();
        LocalDateTime since = now.minusMinutes(Math.max(1, props.getUrgeIntervalMinutes()));
        if (esRepository.urgeCountSince(ticketNo, user.id(), since) > 0) {
            throw ApiException.conflict("催办过于频繁，请 "
                    + props.getUrgeIntervalMinutes() + " 分钟后再试");
        }
        esRepository.insertUrge(ticketNo, user.id(), now);
        return now.plusMinutes(props.getUrgeIntervalMinutes());
    }

    /**
     * 完成确认与满意度评价（FR-ES-08，联动 FR-OM-14 / FR-ES-09）。
     *
     * <p>约束：一单一评、只有提单人可提交、不可代填；确认与关闭是两个独立动作，
     * 关闭侧另有前置校验（见 {@code TicketWorkflowService}），确保「未确认不得关闭」。</p>
     */
    public EsPortalRepository.AcceptanceRow accept(CurrentUser user, String ticketNo, AcceptRequest req) {
        requireEmployee(user);
        if (req == null) {
            throw ApiException.badRequest("缺少确认内容");
        }
        Integer rating = req.rating();
        if (rating != null && (rating < 1 || rating > 5)) {
            throw ApiException.badRequest("满意度评分须为 1-5");
        }
        if (req.comment() != null && req.comment().length() > 500) {
            throw ApiException.badRequest("评价内容不超过 500 字");
        }

        TicketRow row = mustOwn(user, ticketNo);
        // 允许在待验收或已关闭时确认：确认与关闭是两个独立动作，不互相阻塞
        if (row.status() != TicketState.PENDING_ACCEPT && row.status() != TicketState.CLOSED) {
            throw ApiException.conflict("工单当前为「"
                    + LABELS.getOrDefault(row.status(), row.status().name())
                    + "」，需处理完成或关闭后才能确认验收");
        }
        if (esRepository.acceptance(ticketNo).isPresent()) {
            throw ApiException.conflict("该工单已完成确认，评价不可修改");
        }

        LocalDateTime now = TicketWorkflowRepository.now();
        try {
            esRepository.insertAcceptance(ticketNo, user.id(), user.displayName(),
                    req.satisfied(), rating, req.comment() == null ? "" : req.comment().trim(), now);
        } catch (DuplicateKeyException e) {
            // 并发重复提交：唯一键兜住，返回冲突而不是覆盖历史评价
            throw ApiException.conflict("该工单已完成确认，评价不可修改");
        }

        auditService.ok(user, AuditService.Action.ES_ACCEPT, "TICKET", ticketNo,
                "完成确认：" + (req.satisfied() ? "满意" : "不满意")
                        + (rating == null ? "" : "，评分 " + rating));

        return esRepository.acceptance(ticketNo).orElseThrow(
                () -> new IllegalStateException("写入确认后无法读取：" + ticketNo));
    }

    /** 单据归属校验：员工端任何读操作都必须带 reporter_id，缺一即 404（不暴露存在性） */
    private TicketRow mustOwn(CurrentUser user, String ticketNo) {
        return ticketRepository.findByReporter(ticketNo, user.id())
                .orElseThrow(() -> ApiException.notFound("单据不存在或无权访问：" + ticketNo));
    }

    /** 员工端入口权限：需要能查看工单（EMPLOYEE 角色已具备 ticket:view） */
    private void requireEmployee(CurrentUser user) {
        if (user == null || !user.hasPermission("ticket:view")) {
            throw ApiException.forbidden("缺少权限：ticket:view");
        }
    }
}
