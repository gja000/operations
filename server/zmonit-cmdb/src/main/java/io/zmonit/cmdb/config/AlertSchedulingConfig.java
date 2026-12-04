package io.zmonit.cmdb.config;

import io.zmonit.cmdb.service.TicketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 告警通知与成单的定时驱动。
 *
 * <p>为什么用轮询而不是事件推送：跨栈异步本应走 RocketMQ（AGENTS.md §0.9），
 * 但本环境未部署 broker，先以「定时拉取 + 幂等推进」实现同一语义，
 * 延迟由扫描间隔控制（默认 10 秒，满足 §8.1 端到端 ≤1 分钟）。
 * 此为实现方式的降级，已登记为待替换项，不改变 alert 表属主边界。</p>
 */
@Configuration
@EnableScheduling
public class AlertSchedulingConfig {

    private static final Logger log = LoggerFactory.getLogger(AlertSchedulingConfig.class);

    private final TicketService ticketService;

    public AlertSchedulingConfig(TicketService ticketService) {
        this.ticketService = ticketService;
    }

    /**
     * 周期扫描待处理告警。
     *
     * <p>使用 fixedDelay 而非 fixedRate：上一轮未结束时不会叠加执行，
     * 避免同一批告警被并发处理造成重复通知。</p>
     */
    @Scheduled(fixedDelayString = "${zmonit.alert.scan-interval-ms:10000}",
            initialDelayString = "${zmonit.alert.scan-initial-delay-ms:15000}")
    public void scan() {
        try {
            ticketService.scanAndDispatch();
        } catch (RuntimeException e) {
            // 调度线程必须吞掉异常，否则后续轮次不再触发
            log.error("告警扫描任务异常，下一轮继续", e);
        }
    }
}
