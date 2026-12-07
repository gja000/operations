package io.zmonit.cmdb.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * IM 渠道配置（企业微信群机器人，FR-OM-09）。
 *
 * <p>ASM-006 未确认服务商，这里只落地「企业微信群机器人」这一个标准协议实现，
 * 地址由 {@code ALERT_IM_WEBHOOK} 环境变量注入，仓库内不出现明文 webhook key
 * （webhook 地址本身即凭据，泄漏即可被任意人往群里发消息）。</p>
 *
 * <p>未配置时渠道存在但不发送（{@code send} 返回 false），交由 {@code NotifyService}
 * 记 skipped 并按 {@code fallback-inbox} 降级——不允许「渠道注册了却假装已送达」。</p>
 */
@Component
@ConfigurationProperties(prefix = "zmonit.alert.im")
public class ImProperties {

    /** 企业微信群机器人 webhook 地址；为空表示未接入 */
    private String webhookUrl = "";

    /** 单次调用超时，避免通知链路被下游拖住 */
    private int timeoutMs = 3000;

    public String getWebhookUrl() {
        return webhookUrl;
    }

    public void setWebhookUrl(String webhookUrl) {
        this.webhookUrl = webhookUrl;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }
}
