package io.zmonit.cmdb.service;

import io.zmonit.cmdb.config.TicketProperties;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 工单 SLA 计时（FR-OM-12，§7.2）。
 *
 * <p>响应时限的权威来源是表 {@code ticket_sla_policy}；表里没有对应优先级时回落到配置
 * {@code zmonit.ticket.sla-response-minutes}，再回落到需求 §7.1 建议值，并打 WARN
 * 提示「策略表缺配置」——禁止静默无 SLA（§0.11 ①）。</p>
 *
 * <p>解决时限需求未定义（§7.1 只给响应时限），策略表 {@code resolve_minutes} 为 NULL
 * 即表示该级别不启用解决 SLA，本类不做兜底（IR-11：禁止以经验补完）。</p>
 *
 * <p>挂起与恢复暂停口径一致：只有解决 SLA 会被挂起影响——能挂起的状态是「处理中」，
 * 此时响应 SLA 必然已达成，顺延响应时限没有意义；恢复时把解决时限到期时刻顺延挂起时长。</p>
 */
@Service
public class TicketSlaService {

    private static final Logger log = LoggerFactory.getLogger(TicketSlaService.class);

    private final TicketWorkflowRepository ticketRepository;
    private final TicketProperties props;

    public TicketSlaService(TicketWorkflowRepository ticketRepository, TicketProperties props) {
        this.ticketRepository = ticketRepository;
        this.props = props;
    }

    /** 建单时算出的两类到期时刻；resolveDue 为 null 表示该级别未启用解决 SLA */
    public record SlaDue(LocalDateTime responseDue, LocalDateTime resolveDue) {
    }

    /** 响应时限（分钟）：策略表 → 配置 → §7.1 建议值 */
    public int responseMinutes(int priority) {
        return ticketRepository.responseMinutes(priority).orElseGet(() -> {
            int fallback = props.responseMinutesOf(priority);
            log.warn("SLA 策略表缺少 P{}（或已停用），按兜底 {} 分钟计算，请在 ticket_sla_policy 补齐",
                    priority, fallback);
            return fallback;
        });
    }

    /** 响应到期时刻 */
    public LocalDateTime responseDue(int priority, LocalDateTime from) {
        return from.plusMinutes(responseMinutes(priority));
    }

    /** 建单时的 SLA 到期时刻：响应必算，解决时限按策略表是否配置决定 */
    public SlaDue dueOf(int priority, LocalDateTime from) {
        LocalDateTime resolveDue = ticketRepository.resolveMinutes(priority)
                .map(minutes -> from.plusMinutes(minutes))
                .orElse(null);
        return new SlaDue(responseDue(priority, from), resolveDue);
    }

    /**
     * 恢复时顺延解决时限到期时刻：顺延量 = 本次挂起时长。
     *
     * @return 顺延后的到期时刻；无需顺延（无解决 SLA / 未挂起 / 时钟异常）时返回 null
     */
    public LocalDateTime extendAfterResume(LocalDateTime dueAt, LocalDateTime hungAt, LocalDateTime now) {
        if (dueAt == null || hungAt == null || !now.isAfter(hungAt)) {
            return null;
        }
        return dueAt.plusSeconds(Duration.between(hungAt, now).getSeconds());
    }

    /** 是否已超响应时限（未响应且到期时刻已过） */
    public boolean responseOverdue(LocalDateTime dueAt, LocalDateTime firstResponseAt, LocalDateTime now) {
        return dueAt != null && firstResponseAt == null && dueAt.isBefore(now);
    }
}
