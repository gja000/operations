package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.config.TicketProperties;
import io.zmonit.cmdb.dto.Dtos;
import io.zmonit.cmdb.dto.Dtos.AssetView;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.repo.TicketDispatchRepository;
import io.zmonit.cmdb.repo.TicketRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.OperationRow;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.TicketRow;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.TransitionPatch;
import io.zmonit.cmdb.ticket.TicketAction;
import io.zmonit.cmdb.ticket.TicketState;
import io.zmonit.cmdb.ticket.TicketTransitions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 工单中心核心服务（FR-OM-11~14，§7.2）。
 *
 * <p>不变式：</p>
 * <ol>
 *   <li>流转只能由 {@link TicketTransitions} 的显式转移表决定，非法流转一律 409（IR-03）；</li>
 *   <li>每次流转在<b>同一事务</b>内写主表（乐观锁）与 {@code ticket_operation} 留痕，
 *       留痕含操作人、时间、备注，备注缺失直接拒绝（IR-03 要求可追溯）；</li>
 *   <li>派单四要素不全时降级人工池：状态停在「待派单」，只记录降级原因，不产生处理人；</li>
 *   <li>数据范围与功能权限双条件校验（IR-10）：无范围返回 403 或空列表，不做默认放行。</li>
 * </ol>
 */
@Service
public class TicketWorkflowService {

    private static final Logger log = LoggerFactory.getLogger(TicketWorkflowService.class);

    /** 手工建单来源：uk_source 的唯一性由生成的 sourceNo 保证 */
    private static final String SOURCE_TYPE_MANUAL = "MANUAL";
    private static final DateTimeFormatter SOURCE_NO_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** 留痕动作码：建单不是状态流转，单独记一条便于时间线从「创建」开始 */
    private static final String ACTION_CREATE = "CREATE";

    private final TicketWorkflowRepository repo;
    private final TicketDispatchRepository dispatchRepository;
    private final TicketDispatchService dispatchService;
    private final TicketSlaService slaService;
    private final TicketRepository ticketRepository;
    private final AssetRepository assetRepository;
    private final TicketProperties props;
    private final AuditService auditService;

    public TicketWorkflowService(TicketWorkflowRepository repo,
                                 TicketDispatchRepository dispatchRepository,
                                 TicketDispatchService dispatchService,
                                 TicketSlaService slaService,
                                 TicketRepository ticketRepository,
                                 AssetRepository assetRepository,
                                 TicketProperties props,
                                 AuditService auditService) {
        this.repo = repo;
        this.dispatchRepository = dispatchRepository;
        this.dispatchService = dispatchService;
        this.slaService = slaService;
        this.ticketRepository = ticketRepository;
        this.assetRepository = assetRepository;
        this.props = props;
        this.auditService = auditService;
    }

    /** 工单视图：附带当前可选动作与响应超期标记，前端不必硬编码状态机 */
    public record TicketView(TicketRow ticket, List<String> actions, boolean responseOverdue) {
    }

    /** 手工建单入参 */
    public record CreateRequest(String title, String content, Integer priority,
                                String assetCiNo, String sourceIp) {
    }

    /** 流转入参：remark 为 IR-03 要求的变更备注，必须非空 */
    public record ActionRequest(TicketAction action, String remark, Long assigneeUserId) {
    }

    // ------------------------------------------------------------------ 查询

    public Dtos.PageResult<TicketView> search(CurrentUser user, TicketState status, Integer priority,
                                              Long assigneeId, String keyword,
                                              long pageNo, long pageSize) {
        requirePermission(user, "ticket:view");
        long no = Math.max(pageNo, 1);
        long size = Math.min(Math.max(pageSize, 1), props.getPageMaxSize());

        var page = repo.page(new TicketWorkflowRepository.Query(status, priority, assigneeId, keyword,
                no, size), user);
        LocalDateTime now = TicketWorkflowRepository.now();
        List<TicketView> views = page.items().stream().map(row -> view(row, now)).toList();
        return new Dtos.PageResult<>(page.total(), (int) page.pageNo(), (int) page.pageSize(), views);
    }

    public TicketView detail(CurrentUser user, String ticketNo) {
        requirePermission(user, "ticket:view");
        LocalDateTime now = TicketWorkflowRepository.now();
        return view(mustFindVisible(user, ticketNo), now);
    }

    public List<OperationRow> operations(CurrentUser user, String ticketNo) {
        requirePermission(user, "ticket:view");
        mustFindVisible(user, ticketNo);
        return repo.operations(ticketNo, 200);
    }

    public TicketWorkflowRepository.Stats stats(CurrentUser user) {
        requirePermission(user, "ticket:view");
        return repo.stats(user);
    }

    /** 人工派单候选人：具备运维/值班角色且账号启用，按在办单数升序（负载低的排前面） */
    public List<TicketDispatchRepository.HandlerRow> assignees(CurrentUser user) {
        requirePermission(user, "ticket:dispatch");
        return dispatchRepository.candidates();
    }

    // ------------------------------------------------------------------ 建单

    /**
     * 手工建单（FR-OM-11）。与告警转单共用 ticket 表与同一个排队池（IR-06），
     * 不另建流转通道。
     */
    @Transactional
    public TicketView create(CurrentUser user, CreateRequest req) {
        requirePermission(user, "ticket:dispatch");
        if (req == null || req.title() == null || req.title().isBlank()) {
            throw ApiException.badRequest("工单标题不可为空");
        }
        int priority = req.priority() == null ? 2 : req.priority();
        if (priority < 0 || priority > 4) {
            throw ApiException.badRequest("优先级须为 0-4（P0-P4）");
        }

        String ciNo = req.assetCiNo() == null ? "" : req.assetCiNo().trim();
        Long deptId = null;
        Long bizId = null;
        Long idcId = null;
        if (!ciNo.isEmpty()) {
            // 归属冗余自资产，缺失即无法参与数据范围过滤与自动派单（IR-10 / FR-OM-13）
            AssetView asset = assetRepository.findByCiNo(ciNo)
                    .orElseThrow(() -> ApiException.badRequest("关联资产不存在：" + ciNo));
            deptId = asset.deptId();
            bizId = asset.bizId();
            idcId = asset.idcId();
        }

        LocalDateTime now = TicketWorkflowRepository.now();
        String sourceNo = "M" + now.format(SOURCE_NO_FORMAT) + "-"
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));

        String ticketNo = ticketRepository.insertOrGet(new TicketRepository.NewTicket(
                req.title().trim(),
                req.content() == null ? "" : req.content(),
                SOURCE_TYPE_MANUAL,
                SOURCE_TYPE_MANUAL,
                sourceNo,
                priority,
                ciNo,
                req.sourceIp() == null ? "" : req.sourceIp().trim(),
                deptId, bizId, idcId));

        TicketRow row = repo.findByNo(ticketNo)
                .orElseThrow(() -> new IllegalStateException("建单后无法读取工单：" + ticketNo));
        TicketSlaService.SlaDue slaDue = slaService.dueOf(priority, now);
        repo.setSlaDue(ticketNo, slaDue.responseDue(), slaDue.resolveDue());
        repo.insertOperation(row.id(), ticketNo, null, TicketState.PENDING_DISPATCH, ACTION_CREATE,
                user.id(), user.displayName(), "手工建单：" + req.title().trim(), now);

        log.info("手工建单 ticket={} priority={} operator={}", ticketNo, priority, user.id());
        return view(mustFindVisible(user, ticketNo), now);
    }

    // ------------------------------------------------------------------ 流转

    /**
     * 执行一次流转动作。动作合法性由转移表判定，权限按动作所需权限码或「处理人本人」判定。
     */
    @Transactional
    public TicketView act(CurrentUser user, String ticketNo, ActionRequest req) {
        requirePermission(user, "ticket:view");
        if (req == null || req.action() == null) {
            throw ApiException.badRequest("action 不可为空");
        }
        if (req.remark() == null || req.remark().isBlank()) {
            throw ApiException.badRequest("每次流转必须填写备注（IR-03 留痕要求）");
        }

        TicketRow cur = mustFindVisible(user, ticketNo);
        TicketAction action = req.action();
        assertCanAct(user, cur, action);

        TicketState target = TicketTransitions.target(cur.status(), action);
        if (target == null) {
            throw ApiException.conflict("工单 " + ticketNo + " 当前为「" + cur.status().label()
                    + "」，不可执行「" + action.label() + "」；可执行动作："
                    + TicketTransitions.actionsOf(cur.status()));
        }

        LocalDateTime now = TicketWorkflowRepository.now();
        String remark = req.remark().trim();

        // 派单可能降级：先判定四要素，降级时状态不前进，但仍留痕说明原因
        if (action == TicketAction.DISPATCH && req.assigneeUserId() == null) {
            TicketDispatchService.Decision decision = dispatchService.decide(cur, now);
            if (!decision.auto()) {
                return degradeToManualPool(user, cur, remark, decision, now);
            }
            return apply(user, cur, action, target,
                    TransitionPatch.assign(decision.assigneeId(), decision.assigneeName(),
                            decision.groupId(), "AUTO", decision.reason()),
                    remark, now);
        }

        TransitionPatch patch = switch (action) {
            case DISPATCH, TRANSFER -> {
                Long assigneeId = req.assigneeUserId();
                if (assigneeId == null) {
                    throw ApiException.badRequest(action.label() + "必须指定处理人");
                }
                String assigneeName = dispatchRepository.displayNameOf(assigneeId)
                        .orElseThrow(() -> ApiException.badRequest("处理人不存在或已停用：" + assigneeId));
                if (cur.assigneeId() != null && cur.assigneeId() == assigneeId) {
                    throw ApiException.badRequest("处理人与当前一致，无需" + action.label());
                }
                yield TransitionPatch.assign(assigneeId, assigneeName, cur.handlerGroupId(),
                        "MANUAL", action.label());
            }
            case ACCEPT -> TransitionPatch.firstResponse(now);
            case RESOLVE -> TransitionPatch.resolved(now);
            case HANG -> TransitionPatch.hung(now);
            case RESUME -> {
                // 响应 SLA 在处理中必然已达成，挂起只影响解决时限
                LocalDateTime extended = slaService.extendAfterResume(
                        cur.slaResolveDueAt(), cur.hungAt(), now);
                yield extended == null ? TransitionPatch.none() : TransitionPatch.slaResolveDue(extended);
            }
            case CLOSE -> {
                // FR-ES-09：员工单据的关闭必须以「完成确认 + 评价」为前提，评价不可跳过；
                // 代填由 ES 端 mustOwn 拦截，这里只兜住「未评价就关单」的路径
                if (repo.isEmployeeTicket(cur.ticketNo()) && !repo.hasAcceptance(cur.ticketNo())) {
                    throw ApiException.conflict("工单尚未完成验收确认，不能关闭；"
                            + "请由提单人确认并评价后再关闭（FR-ES-09）");
                }
                yield TransitionPatch.closed(now);
            }
            case REOPEN -> TransitionPatch.reopen(cur.reopenCount() + 1);
            case CANCEL -> TransitionPatch.none();
        };

        return apply(user, cur, action, target, patch, remark, now);
    }

    /** 落库：主表乐观锁更新 + 留痕，两步同事务 */
    private TicketView apply(CurrentUser user, TicketRow cur, TicketAction action, TicketState target,
                             TransitionPatch patch, String remark, LocalDateTime now) {
        if (!repo.updateAfterTransition(cur, target, patch)) {
            throw ApiException.conflict("工单已被他人变更，请刷新后重试");
        }
        repo.insertOperation(cur.id(), cur.ticketNo(), cur.status(), target, action.name(),
                user.id(), user.displayName(), remark, now);
        log.info("工单流转 ticket={} {}->{} action={} operator={}",
                cur.ticketNo(), cur.status(), target, action.name(), user.id());

        // IR-05 必埋点：关工单；转派/取消同属高风险变更，一并入审计（不影响主流程）
        switch (action) {
            case CLOSE -> auditService.ok(user, AuditService.Action.TICKET_CLOSE, "TICKET",
                    cur.ticketNo(), "关闭工单：" + remark);
            case TRANSFER -> auditService.ok(user, AuditService.Action.TICKET_TRANSFER, "TICKET",
                    cur.ticketNo(), "转派工单：" + remark);
            case CANCEL -> auditService.ok(user, AuditService.Action.TICKET_CANCEL, "TICKET",
                    cur.ticketNo(), "取消工单：" + remark);
            default -> {
                // 其余流转已在 ticket_operation 留痕，不重复写审计
            }
        }
        return view(mustFindVisible(user, cur.ticketNo()), now);
    }

    /** 四要素不全：状态停在待派单，只记录降级原因（禁止随机分配兜底） */
    private TicketView degradeToManualPool(CurrentUser user, TicketRow cur, String remark,
                                           TicketDispatchService.Decision decision, LocalDateTime now) {
        if (!repo.updateAfterTransition(cur, cur.status(),
                TransitionPatch.assign(null, null, decision.groupId(), "MANUAL", decision.reason()))) {
            throw ApiException.conflict("工单已被他人变更，请刷新后重试");
        }
        String detail = remark + "｜降级人工池：" + decision.reason();
        repo.insertOperation(cur.id(), cur.ticketNo(), cur.status(), cur.status(),
                TicketAction.DISPATCH.name(), user.id(), user.displayName(), detail, now);
        log.warn("派单降级人工池 ticket={} reason={}", cur.ticketNo(), decision.reason());
        return view(mustFindVisible(user, cur.ticketNo()), now);
    }

    private TicketView view(TicketRow row, LocalDateTime now) {
        List<String> actions = TicketTransitions.actionsOf(row.status()).stream()
                .map(Enum::name)
                .collect(Collectors.toList());
        boolean overdue = slaService.responseOverdue(row.slaResponseDueAt(), row.firstResponseAt(), now);
        return new TicketView(row, actions, overdue);
    }

    private TicketRow mustFindVisible(CurrentUser user, String ticketNo) {
        return repo.findVisible(ticketNo, user)
                .orElseThrow(() -> ApiException.notFound("工单不存在或无权访问：" + ticketNo));
    }

    private void requirePermission(CurrentUser user, String code) {
        if (!user.hasPermission(code)) {
            throw ApiException.forbidden("缺少权限：" + code);
        }
    }

    /**
     * 动作权限：动作声明了权限码则直接校验；未声明（接单/提交/挂起/恢复/重开）要求是
     * 处理人本人，或具备派单权限（值班长代操作），或超管。
     */
    private void assertCanAct(CurrentUser user, TicketRow ticket, TicketAction action) {
        if (action.permission() != null) {
            requirePermission(user, action.permission());
            return;
        }
        boolean isHandler = ticket.assigneeId() != null && ticket.assigneeId() == user.id();
        if (!isHandler && !user.superAdmin() && !user.hasPermission("ticket:dispatch")) {
            throw ApiException.forbidden("仅处理人或具备 ticket:dispatch 的用户可执行「" + action.label() + "」");
        }
    }
}
