package io.zmonit.cmdb.service;

import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.notify.AlertNotifyProperties;
import io.zmonit.cmdb.notify.NotifyService;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.repo.TicketRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 告警 → 通知 → 成单 的编排（FR-OM-09/10，§5.4 主流程）。
 *
 * <p>顺序严格遵循 §5.4：收敛后的告警先通知值班运维，再自动生成工单流转至工单中心。
 * 状态推进由 Go 侧用前置条件保证（0→1 通知、1→2 成单），
 * 因此本类可以放心重复执行——重跑只会补偿未完成的步骤，不会重复通知或重复建单（IR-09）。</p>
 *
 * <p>不使用分布式事务（§0.9 禁止 Seata）：一致性由「本地唯一约束 + 幂等回写 + 定时补偿」保证。</p>
 */
@Service
public class TicketService {

    private static final Logger log = LoggerFactory.getLogger(TicketService.class);

    /** 告警级别到工单优先级的映射即 P0-P4 本身，无需转换；此处常量仅用于文档化 */
    private static final String SOURCE_TYPE_ALERT = "ALERT";

    private final AlertQueryClient alertClient;
    private final NotifyService notifyService;
    private final AlertNotifyProperties props;
    private final TicketRepository ticketRepository;
    private final TicketWorkflowRepository ticketWorkflowRepository;
    private final TicketSlaService slaService;
    private final AssetRepository assetRepository;

    public TicketService(AlertQueryClient alertClient, NotifyService notifyService,
                         AlertNotifyProperties props, TicketRepository ticketRepository,
                         TicketWorkflowRepository ticketWorkflowRepository,
                         TicketSlaService slaService, AssetRepository assetRepository) {
        this.alertClient = alertClient;
        this.notifyService = notifyService;
        this.props = props;
        this.ticketRepository = ticketRepository;
        this.ticketWorkflowRepository = ticketWorkflowRepository;
        this.slaService = slaService;
        this.assetRepository = assetRepository;
    }

    /** 单轮扫描结果，供日志与手动触发的返回体使用 */
    public record ScanResult(int scanned, int notified, int ticketed, int failed) {
    }

    /**
     * 扫描待处理告警并推进状态。
     *
     * <p>每条告警独立处理，单条失败不影响其余条目（避免一条坏数据卡住整个通道）。</p>
     */
    public ScanResult scanAndDispatch() {
        List<AlertQueryClient.AlertDto> pending;
        try {
            pending = alertClient.listPending(props.getScanLimit());
        } catch (ApiException e) {
            // 采集网关不可用时保留告警在待处理状态，下一轮自然重试，不在这里抛给调度器
            log.warn("拉取待处理告警失败，等待下一轮补偿：{}", e.getMessage());
            return new ScanResult(0, 0, 0, 0);
        }

        int notified = 0;
        int ticketed = 0;
        int failed = 0;

        for (AlertQueryClient.AlertDto alert : pending) {
            try {
                if (alert.status() == 0) {
                    notified += notifyOne(alert) ? 1 : 0;
                }
                if (props.isAutoTicket()) {
                    String ticketNo = createTicket(alert);
                    if (alertClient.markTicketed(alert.alertNo(), ticketNo, System.currentTimeMillis())) {
                        ticketed++;
                        log.info("告警已成单 alert_no={} ticket_no={}", alert.alertNo(), ticketNo);
                    }
                }
            } catch (RuntimeException e) {
                failed++;
                log.error("告警处理失败 alert_no={}，将在下一轮重试", alert.alertNo(), e);
            }
        }
        if (!pending.isEmpty()) {
            log.info("告警扫描完成 扫描={} 通知={} 成单={} 失败={}", pending.size(), notified, ticketed, failed);
        }
        return new ScanResult(pending.size(), notified, ticketed, failed);
    }

    /** 通知并按实际结果回写 0→1；全部渠道未送达时记为 NONE，保留降级痕迹 */
    private boolean notifyOne(AlertQueryClient.AlertDto alert) {
        NotifyService.NotifyResult result = notifyService.dispatch(alert);
        List<String> channels = result.anyDelivered() ? result.delivered() : List.of("NONE");
        boolean advanced = alertClient.markNotified(alert.alertNo(), channels, System.currentTimeMillis());
        if (!result.anyDelivered()) {
            log.warn("告警 {} 所有渠道均未送达（跳过 {}），已按降级记录", alert.alertNo(), result.skipped());
        }
        return advanced;
    }

    /** 建单；来源重复时返回既有工单号（幂等） */
    private String createTicket(AlertQueryClient.AlertDto alert) {
        AssetRepository.AssetRef asset = assetRepository.findByIp(alert.sourceIp()).orElse(null);
        String title = alert.title();
        if (title == null || title.isBlank()) {
            title = "告警转单：" + alert.alertNo();
        }
        String content = buildContent(alert, asset);
        String ticketNo = ticketRepository.insertOrGet(new TicketRepository.NewTicket(
                title,
                content,
                SOURCE_TYPE_ALERT,
                SOURCE_TYPE_ALERT,
                alert.alertNo(),
                alert.level(),
                asset == null ? "" : asset.ciNo(),
                alert.sourceIp() == null ? "" : alert.sourceIp(),
                asset == null ? null : asset.deptId(),
                asset == null ? null : asset.bizId(),
                asset == null ? null : asset.idcId()));

        // 建单后立即按优先级策略计算 SLA 到期时刻（FR-OM-12）：
        // 留到首次查询再算会让「建单到被看见」的空窗不计入 SLA，口径不成立。
        TicketSlaService.SlaDue slaDue = slaService.dueOf(alert.level(), TicketWorkflowRepository.now());
        ticketWorkflowRepository.setSlaDue(ticketNo, slaDue.responseDue(), slaDue.resolveDue());
        return ticketNo;
    }

    private String buildContent(AlertQueryClient.AlertDto alert, AssetRepository.AssetRef asset) {
        StringBuilder sb = new StringBuilder();
        sb.append("告警号：").append(alert.alertNo()).append('\n');
        sb.append("级别：P").append(alert.level()).append('\n');
        sb.append("来源：").append(alert.sourceId());
        if (alert.sourceIp() != null && !alert.sourceIp().isBlank()) {
            sb.append("（").append(alert.sourceIp()).append("）");
        }
        sb.append('\n');
        if (asset != null) {
            sb.append("关联资产：").append(asset.ciNo()).append(' ').append(asset.name()).append('\n');
        } else {
            // 关联不上资产属已知限制（ASM-014：探针与资产按 IP 关联），显式写入便于派单时人工补充
            sb.append("关联资产：未匹配到台账（来源 IP 未登记）\n");
        }
        sb.append("指标：").append(alert.metric()).append('\n');
        if (alert.thresholdDesc() != null && !alert.thresholdDesc().isBlank()) {
            sb.append("阈值：").append(alert.thresholdDesc()).append('\n');
        }
        sb.append("合并次数：").append(alert.occurCount()).append('\n');
        sb.append("首次发生：").append(alert.firstOccurAt()).append('\n');
        sb.append("最近发生：").append(alert.lastOccurAt());
        return sb.toString();
    }
}
