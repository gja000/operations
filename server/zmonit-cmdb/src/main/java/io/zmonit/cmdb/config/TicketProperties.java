package io.zmonit.cmdb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工单中心策略参数（FR-OM-12/13）。
 *
 * <p>§0.11 ①：时限、负载上限等策略一律配置化。SLA 响应时限的权威值在表
 * {@code ticket_sla_policy}（管理端可调、变更可留痕），本类只作「表未配置时的兜底」，
 * 兜底值取需求 §7.1 建议值并在启动日志提示，禁止静默无 SLA。</p>
 */
@Component
@ConfigurationProperties(prefix = "zmonit.ticket")
public class TicketProperties {

    /** 兜底响应时限（分钟），key 为 p0..p4；权威值见 ticket_sla_policy 表 */
    private Map<String, Integer> slaResponseMinutes = new LinkedHashMap<>();

    /** 自动派单开关：关闭后所有工单进入人工池，便于分段验收 */
    private boolean autoDispatch = true;

    /** 单个处理人在办工单上限（派单四要素之「处理人负载」） */
    private int maxActiveTicketsPerHandler = 10;

    /** 列表单页硬上限，防止深翻页与超大查询 */
    private int pageMaxSize = 100;

    /** 兜底响应时限；未配置时取 §7.1 建议值 */
    public int responseMinutesOf(int priority) {
        Integer configured = slaResponseMinutes.get("p" + priority);
        if (configured != null && configured > 0) {
            return configured;
        }
        return switch (priority) {
            case 0 -> 5;
            case 1 -> 15;
            case 2 -> 30;
            case 3 -> 120;
            default -> 1440;
        };
    }

    public Map<String, Integer> getSlaResponseMinutes() {
        return slaResponseMinutes;
    }

    public void setSlaResponseMinutes(Map<String, Integer> slaResponseMinutes) {
        this.slaResponseMinutes = slaResponseMinutes;
    }

    public boolean isAutoDispatch() {
        return autoDispatch;
    }

    public void setAutoDispatch(boolean autoDispatch) {
        this.autoDispatch = autoDispatch;
    }

    public int getMaxActiveTicketsPerHandler() {
        return maxActiveTicketsPerHandler;
    }

    public void setMaxActiveTicketsPerHandler(int maxActiveTicketsPerHandler) {
        this.maxActiveTicketsPerHandler = maxActiveTicketsPerHandler;
    }

    public int getPageMaxSize() {
        return pageMaxSize;
    }

    public void setPageMaxSize(int pageMaxSize) {
        this.pageMaxSize = pageMaxSize;
    }
}
