package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.config.TicketProperties;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.repo.TicketRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.ticket.TicketState;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 统一建单入口（IR-06）。
 *
 * <p>告警转单、手工建单、自助报障、服务申请审批通过后的工单，全部走同一个
 * {@code ticket} 表与同一排队池（状态初值 {@code PENDING_DISPATCH}），
 * 本类只做「建单 + 提单人 + SLA 到期 + 创建留痕」，禁止在此分叉出不同流转通道。</p>
 */
@Service
public class TicketIntakeService {

    private static final DateTimeFormatter NO_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final TicketRepository ticketRepository;
    private final TicketWorkflowRepository workflowRepository;
    private final TicketSlaService slaService;
    private final AssetRepository assetRepository;
    private final TicketProperties props;

    public TicketIntakeService(TicketRepository ticketRepository,
                               TicketWorkflowRepository workflowRepository,
                               TicketSlaService slaService,
                               AssetRepository assetRepository,
                               TicketProperties props) {
        this.ticketRepository = ticketRepository;
        this.workflowRepository = workflowRepository;
        this.slaService = slaService;
        this.assetRepository = assetRepository;
        this.props = props;
    }

    /**
     * 建单入参。
     *
     * @param type      工单类型（INCIDENT 故障 / SERVICE 服务申请 / CHANGE 变更）
     * @param sourceType 来源（ALERT 告警转单 / MANUAL 手工 / SELF_SERVICE 员工自助）
     * @param sourceNo  来源单号；为空时按来源前缀自动生成
     * @param reason    创建留痕备注
     */
    public record Intake(String title, String content, String type, String sourceType,
                         String sourceNo, Integer priority, String assetCiNo,
                         Long deptId, Long bizId, Long idcId, String remark) {
    }

    /**
     * 建单并完成 SLA / 提单人 / 创建留痕，返回工单号。
     *
     * <p>调用方负责权限校验；本方法不判断谁可以建单。</p>
     */
    @Transactional
    public String intake(CurrentUser reporter, Intake req) {
        return intake(reporter == null ? 0L : reporter.id(),
                reporter == null ? "" : reporter.displayName(), req);
    }

    /**
     * 以「提单人标识」建单：审批通过后建单时申请人可能不在当前请求上下文里，
     * 用标识重载避免伪造 CurrentUser（伪造权限上下文比少传参数更危险）。
     */
    @Transactional
    public String intake(long reporterId, String reporterName, Intake req) {
        LocalDateTime now = TicketWorkflowRepository.now();
        int priority = req.priority() == null ? 2 : req.priority();
        if (priority < 0 || priority > 4) {
            throw io.zmonit.cmdb.common.ApiException.badRequest("优先级须为 0-4（P0-P4）");
        }

        Long deptId = req.deptId();
        Long bizId = req.bizId();
        Long idcId = req.idcId();
        String ciNo = req.assetCiNo() == null ? "" : req.assetCiNo().trim();
        if (!ciNo.isEmpty() && (deptId == null && bizId == null && idcId == null)) {
            // 归属缺失会让自动派单与数据范围同时失效，能补就补（FR-OM-13 / IR-10）
            var asset = assetRepository.findByCiNo(ciNo).orElseThrow(
                    () -> io.zmonit.cmdb.common.ApiException.badRequest("关联资产不存在：" + ciNo));
            deptId = asset.deptId();
            bizId = asset.bizId();
            idcId = asset.idcId();
        }

        String sourceNo = (req.sourceNo() == null || req.sourceNo().isBlank())
                ? req.sourceType().charAt(0) + now.format(NO_FORMAT) + "-"
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000))
                : req.sourceNo();

        String ticketNo = ticketRepository.insertOrGet(new TicketRepository.NewTicket(
                req.title().trim(),
                req.content() == null ? "" : req.content(),
                req.type(),
                req.sourceType(),
                sourceNo,
                priority,
                ciNo,
                "",
                deptId, bizId, idcId));

        if (reporterId > 0) {
            workflowRepository.setReporter(ticketNo, reporterId, reporterName);
        }

        TicketSlaService.SlaDue slaDue = slaService.dueOf(priority, now);
        workflowRepository.setSlaDue(ticketNo, slaDue.responseDue(), slaDue.resolveDue());

        var row = workflowRepository.findByNo(ticketNo).orElseThrow(
                () -> new IllegalStateException("建单后无法读取工单：" + ticketNo));
        workflowRepository.insertOperation(row.id(), ticketNo, null, TicketState.PENDING_DISPATCH,
                "CREATE", reporterId, reporterName == null ? "" : reporterName,
                req.remark() == null || req.remark().isBlank() ? "建单" : req.remark(), now);

        return ticketNo;
    }

    public TicketProperties properties() {
        return props;
    }
}
