package io.zmonit.cmdb.service;

import io.zmonit.cmdb.config.TicketProperties;
import io.zmonit.cmdb.repo.TicketDispatchRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 自动派单判定（FR-OM-13，§0.5「派单四要素」）。
 *
 * <p>四要素：①资产归属（工单冗余的 dept/biz/idc）②技能组 ③值班表 ④处理人负载。
 * 缺任一项即降级人工池并写明缺哪一项——禁止随机分配兜底，也不允许「先派出去再补归属」。</p>
 *
 * <p>负载挑选口径：在班人员中取在办单数最少者；全部达到上限时同样降级，
 * 不因「总得派一个」而突破上限。</p>
 */
@Service
public class TicketDispatchService {

    private static final Logger log = LoggerFactory.getLogger(TicketDispatchService.class);

    private final TicketDispatchRepository dispatchRepository;
    private final TicketWorkflowRepository ticketRepository;
    private final TicketProperties props;

    public TicketDispatchService(TicketDispatchRepository dispatchRepository,
                                 TicketWorkflowRepository ticketRepository,
                                 TicketProperties props) {
        this.dispatchRepository = dispatchRepository;
        this.ticketRepository = ticketRepository;
        this.props = props;
    }

    /** 派单决策：auto=true 表示要素齐备可直接派给 assignee，否则降级人工池并带原因 */
    public record Decision(boolean auto, Long assigneeId, String assigneeName, Long groupId,
                           String reason) {

        static Decision manual(String reason) {
            return new Decision(false, null, null, null, reason);
        }
    }

    public Decision decide(TicketWorkflowRepository.TicketRow ticket, LocalDateTime now) {
        if (!props.isAutoDispatch()) {
            return Decision.manual("自动派单未启用（zmonit.ticket.auto-dispatch=false），转人工池");
        }

        // 要素① 资产归属
        if (ticket.deptId() == null && ticket.bizId() == null && ticket.idcId() == null) {
            return Decision.manual("缺少资产归属（来源 IP 未匹配到台账），无法确定归属范围，转人工池");
        }

        // 要素② 技能组
        var group = dispatchRepository.matchGroup(ticket.bizId(), ticket.idcId());
        if (group.isEmpty()) {
            return Decision.manual("未配置匹配的技能组（业务线/机房），转人工池");
        }

        // 要素③ 值班表
        List<TicketDispatchRepository.DutyRow> duties = dispatchRepository.dutyOn(group.get().id(), now);
        if (duties.isEmpty()) {
            return Decision.manual("技能组 " + group.get().code() + " 当前无在班人员，转人工池");
        }

        // 要素④ 处理人负载
        int maxLoad = props.getMaxActiveTicketsPerHandler();
        TicketDispatchRepository.DutyRow chosen = null;
        long chosenLoad = Long.MAX_VALUE;
        for (TicketDispatchRepository.DutyRow duty : duties) {
            long load = ticketRepository.activeCountOf(duty.userId());
            if (load < chosenLoad) {
                chosen = duty;
                chosenLoad = load;
            }
        }
        if (chosen == null) {
            return Decision.manual("技能组 " + group.get().code() + " 无可用值班人，转人工池");
        }
        if (chosenLoad >= maxLoad) {
            return Decision.manual("技能组 " + group.get().code() + " 值班人均已达在办上限 "
                    + maxLoad + " 单，转人工池");
        }

        log.debug("自动派单命中 ticket={} group={} assignee={} load={}",
                ticket.ticketNo(), group.get().code(), chosen.userId(), chosenLoad);
        return new Decision(true, chosen.userId(), chosen.userName(), group.get().id(),
                "自动派单：" + group.get().code() + " 值班人 " + chosen.userName());
    }
}
