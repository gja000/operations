package io.zmonit.cmdb.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 告警通知策略（§7.1 级别-渠道映射）。
 *
 * <p>ASM-005（响应时限）、ASM-006（通知渠道实现）均为「待确认」，
 * 因此级别到渠道的映射必须配置化，禁止在代码里写死（§0.11 ①）。
 * 配置缺失时按需求文档 §7.1 的建议值兜底，并在启动日志中提示，避免"静默无通知"。</p>
 */
@Component
@ConfigurationProperties(prefix = "zmonit.alert")
public class AlertNotifyProperties {

    /** 级别 → 渠道，key 为 p0..p4，value 为渠道码 PHONE/IM/SMS/INBOX */
    private Map<String, List<String>> channels = new LinkedHashMap<>();

    /** 站内消息接收角色（角色码），逗号分隔由配置声明 */
    private List<String> receivers = List.of("OPS_ENGINEER", "DUTY");

    /** 单轮扫描处理的告警上限，避免一次拉取过多造成长事务 */
    private int scanLimit = 50;

    /** 成单扫描开关；关闭后仅通知不成单，便于分段验收 */
    private boolean autoTicket = true;

    /**
     * 全部配置渠道均未送达时，是否强制降级为站内消息。
     *
     * <p>ASM-006 确认并接入真实电话/短信/IM 后，可关闭此项以严格按 §7.1 渠道执行；
     * 在此之前必须保持开启，否则 P0-P3 告警将无人收到。</p>
     */
    private boolean fallbackInbox = true;

    public boolean isFallbackInbox() {
        return fallbackInbox;
    }

    public void setFallbackInbox(boolean fallbackInbox) {
        this.fallbackInbox = fallbackInbox;
    }

    public Map<String, List<String>> getChannels() {
        return channels;
    }

    public void setChannels(Map<String, List<String>> channels) {
        this.channels = channels;
    }

    public List<String> getReceivers() {
        return receivers;
    }

    public void setReceivers(List<String> receivers) {
        this.receivers = receivers;
    }

    public int getScanLimit() {
        return scanLimit;
    }

    public void setScanLimit(int scanLimit) {
        this.scanLimit = scanLimit;
    }

    public boolean isAutoTicket() {
        return autoTicket;
    }

    public void setAutoTicket(boolean autoTicket) {
        this.autoTicket = autoTicket;
    }

    /**
     * 取某级别的渠道列表。
     * 配置缺失时回落到 §7.1 建议值，并保持顺序（电话→IM→短信），便于前端稳定展示。
     */
    public List<String> channelsOf(int level) {
        List<String> configured = channels.get("p" + level);
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        return switch (level) {
            case 0 -> List.of("PHONE", "IM", "SMS");
            case 1 -> List.of("PHONE", "IM");
            case 2 -> List.of("IM", "SMS");
            case 3 -> List.of("IM");
            default -> List.of("INBOX");
        };
    }
}
