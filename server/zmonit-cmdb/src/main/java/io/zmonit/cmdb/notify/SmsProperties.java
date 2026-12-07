package io.zmonit.cmdb.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SMS 渠道配置（通用 HTTP 网关，FR-OM-09）。
 *
 * <p>短信网关没有行业统一报文，ASM-006 未定前<b>不自造接口</b>：
 * 请求体由部署方用 {@code body-template} 提供，支持 {@code ${phone}} 与 {@code ${content}}
 * 两个占位符；认证头由 {@code headers} 配置（值可用 {@code ${ENV_VAR}} 注入，避免明文入库）。
 * 模板或接收号码未配置时不发送，避免拿猜测的报文打真实网关。</p>
 *
 * <p>接收号码取配置而非查用户表：需求未定义用户手机号字段（ASM-006/ASM-013 未决），
 * 当前按「值班手机号清单」投递，确认后再改为按角色解析。</p>
 */
@Component
@ConfigurationProperties(prefix = "zmonit.alert.sms")
public class SmsProperties {

    /** 网关地址；为空表示未接入 */
    private String gatewayUrl = "";

    /**
     * 请求体模板，必须是 HTTP 客户端可直接发送的字符串（通常是 JSON）。
     * 例：{@code {"to":"${phone}","msg":"${content}"}}
     */
    private String bodyTemplate = "";

    /** 接收手机号清单（值班号），缺省为空表示未配置 */
    private List<String> receivers = new ArrayList<>();

    /** 附加请求头，如 {@code Authorization: Bearer ${SMS_TOKEN}} */
    private Map<String, String> headers = new LinkedHashMap<>();

    /** 单次调用超时 */
    private int timeoutMs = 3000;

    public String getGatewayUrl() {
        return gatewayUrl;
    }

    public void setGatewayUrl(String gatewayUrl) {
        this.gatewayUrl = gatewayUrl;
    }

    public String getBodyTemplate() {
        return bodyTemplate;
    }

    public void setBodyTemplate(String bodyTemplate) {
        this.bodyTemplate = bodyTemplate;
    }

    public List<String> getReceivers() {
        return receivers;
    }

    public void setReceivers(List<String> receivers) {
        // 环境变量为空串时 Spring 会绑成 [""]，这里过滤掉空白项，避免把空号当接收人
        this.receivers = receivers == null ? new ArrayList<>()
                : receivers.stream().filter(s -> s != null && !s.isBlank()).toList();
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }
}
