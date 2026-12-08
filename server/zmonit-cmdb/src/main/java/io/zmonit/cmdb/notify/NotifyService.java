package io.zmonit.cmdb.notify;

import io.zmonit.cmdb.ce.AlertQueryClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 告警通知编排：按「级别 → 渠道」映射逐个投递（FR-OM-07，§7.1）。
 *
 * <p>级-渠道映射是组合约束，不是渠道集合：P0=电话+IM+短信、P1=电话+IM、P2=IM+短信、
 * P3=IM、P4=站内消息。映射值来自配置（ASM-006 未定），渠道实现由 {@link NotifyChannel} 提供；
 * 当前仅有站内消息渠道落地，PHONE/IM/SMS 待服务商确认后接入。</p>
 *
 * <p>失败不抛异常：通知失败不能阻断成单，否则告警会卡在"待成单"永远无法处置；
 * 但必须留下降级痕迹，禁止静默当作已通知（§0.11 坑 3）。</p>
 */
@Service
public class NotifyService {

    private static final Logger log = LoggerFactory.getLogger(NotifyService.class);

    private final Map<String, NotifyChannel> registry = new LinkedHashMap<>();
    private final AlertNotifyProperties props;

    public NotifyService(List<NotifyChannel> channels, AlertNotifyProperties props) {
        this.props = props;
        for (NotifyChannel c : channels) {
            registry.put(c.code().toUpperCase(), c);
        }
        log.info("告警通知渠道已注册：{}", registry.keySet());
    }

    /** 投递结果：delivered 为真实送达的渠道，skipped 为未实现/未配置/失败的渠道 */
    public record NotifyResult(List<String> delivered, List<String> skipped) {
        public boolean anyDelivered() {
            return !delivered.isEmpty();
        }
    }

    public NotifyResult dispatch(AlertQueryClient.AlertDto alert) {
        List<String> wanted = props.channelsOf(alert.level());
        List<String> delivered = new ArrayList<>();
        List<String> skipped = new ArrayList<>();

        for (String code : wanted) {
            String key = code == null ? "" : code.trim().toUpperCase();
            NotifyChannel channel = registry.get(key);
            if (channel == null) {
                // ASM-006 未定：电话/短信/IM 尚无实现，显式记录而非静默丢弃
                log.warn("告警 {} 的 {} 渠道未接入，已跳过（级别 P{}）", alert.alertNo(), key, alert.level());
                skipped.add(key);
                continue;
            }
            try {
                if (channel.send(alert)) {
                    delivered.add(key);
                } else {
                    skipped.add(key);
                }
            } catch (RuntimeException e) {
                log.error("告警 {} 的 {} 渠道发送失败", alert.alertNo(), key, e);
                skipped.add(key);
            }
        }

        // 兜底：§7.1 中 P0-P3 不含站内消息，而电话/IM/短信在 ASM-006 确认前均无实现，
        // 若不做降级，这些级别的告警会「收敛了、成单了、却没人收到」——比不告警更危险。
        // 因此在全部渠道未送达时强制降级到站内消息，并在通知渠道里记为 INBOX 以便追溯。
        if (delivered.isEmpty() && props.isFallbackInbox()) {
            NotifyChannel inbox = registry.get("INBOX");
            if (inbox != null) {
                try {
                    if (inbox.send(alert)) {
                        delivered.add("INBOX");
                        log.warn("告警 {} 配置渠道均未送达（{}），已降级为站内消息", alert.alertNo(), skipped);
                    }
                } catch (RuntimeException e) {
                    log.error("告警 {} 站内降级发送失败", alert.alertNo(), e);
                }
            } else {
                log.error("告警 {} 无任何可用渠道且站内消息未注册，通知将丢失", alert.alertNo());
            }
        }
        return new NotifyResult(delivered, skipped);
    }

    /**
     * 升级通知（FR-OM-08）：按级别渠道 + 站内消息投递给升级负责人。
     *
     * <p>为什么强制追加 INBOX：P0-P3 的映射里没有站内消息，而电话/IM/短信在 ASM-006
     * 确认前均无实现，若不追加就会「升级了但没人收到」；站内消息同时充当升级留痕载体。</p>
     */
    public NotifyResult dispatchEscalation(AlertQueryClient.AlertDto alert, List<String> roles) {
        List<String> wanted = new ArrayList<>(props.channelsOf(alert.level()));
        if (!wanted.contains("INBOX")) {
            wanted.add("INBOX");
        }
        List<String> delivered = new ArrayList<>();
        List<String> skipped = new ArrayList<>();

        for (String code : wanted) {
            String key = code == null ? "" : code.trim().toUpperCase();
            NotifyChannel channel = registry.get(key);
            if (channel == null) {
                log.warn("告警 {} 升级通知的 {} 渠道未接入，已跳过（级别 P{}）",
                        alert.alertNo(), key, alert.level());
                skipped.add(key);
                continue;
            }
            try {
                if (channel.sendTo(alert, "ESC", roles)) {
                    delivered.add(key);
                } else {
                    skipped.add(key);
                }
            } catch (RuntimeException e) {
                log.error("告警 {} 升级通知的 {} 渠道发送失败", alert.alertNo(), key, e);
                skipped.add(key);
            }
        }
        return new NotifyResult(delivered, skipped);
    }
}
