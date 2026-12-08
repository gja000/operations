package io.zmonit.cmdb.config;

import io.zmonit.cmdb.service.InspectService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 巡检计划的定时驱动（FR-OM-15）。
 *
 * <p>扫描周期与告警扫描分属不同线程池语义，但同样使用 fixedDelay：
 * 上一轮未结束时不叠加，避免同一计划被并发执行两次（重复下发任务）。</p>
 *
 * <p>计划自身的执行周期由 {@code inspect_plan.interval_minutes} 决定，
 * 本调度器只负责「谁到期了」，不解释周期语义——周期是业务配置，必须可配。</p>
 */
@Component
public class InspectSchedulingConfig {

    private static final Logger log = LoggerFactory.getLogger(InspectSchedulingConfig.class);

    private final InspectService inspectService;

    public InspectSchedulingConfig(InspectService inspectService) {
        this.inspectService = inspectService;
    }

    @Scheduled(fixedDelayString = "${zmonit.inspect.scan-interval-ms:60000}",
            initialDelayString = "${zmonit.inspect.scan-initial-delay-ms:30000}")
    public void scan() {
        try {
            int dispatched = inspectService.executeDuePlans();
            if (dispatched > 0) {
                log.info("巡检调度本轮下发 {} 个任务", dispatched);
            }
        } catch (RuntimeException e) {
            // 调度线程必须吞异常，否则后续轮次不再触发
            log.error("巡检调度异常，下一轮继续", e);
        }
    }
}
