package io.zmonit.cmdb.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.ce.AlertQueryClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * SMS 渠道实现：通用 HTTP 短信网关（FR-OM-09，§7.1 短信通知）。
 *
 * <p><b>不臆造报文</b>：短信服务商没有统一接口（ASM-006 未定），本类只负责
 * 「按模板拼请求体 + 带配置的鉴权头 + POST」，具体 JSON 结构由部署方在
 * {@code zmonit.alert.sms.body-template} 里给出，模板缺省时不发送。</p>
 *
 * <p>接收号码取 {@code zmonit.alert.sms.receivers}（值班号清单）：
 * 需求未定义用户手机号字段，按角色解析属 ASM-013 未决范围，故不在此猜。</p>
 */
@Component
public class SmsChannel implements NotifyChannel {

    private static final Logger log = LoggerFactory.getLogger(SmsChannel.class);

    private static final String PHONE = "${phone}";
    private static final String CONTENT = "${content}";

    private final SmsProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http;

    public SmsChannel(SmsProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(500, props.getTimeoutMs())))
                .build();
    }

    @Override
    public String code() {
        return "SMS";
    }

    @Override
    public boolean send(AlertQueryClient.AlertDto alert) {
        return sendTo(alert, "ALERT", props.getReceivers());
    }

    @Override
    public boolean sendTo(AlertQueryClient.AlertDto alert, String bizType, List<String> receivers) {
        String url = props.getGatewayUrl();
        String template = props.getBodyTemplate();
        if (url == null || url.isBlank() || template == null || template.isBlank()) {
            log.warn("SMS 网关地址或报文模板未配置，告警 {} 跳过", alert.alertNo());
            return false;
        }
        // sendTo 传入的 receivers 可能是角色码（升级场景），只有手机号清单才可用于短信
        List<String> phones = props.getReceivers();
        if (phones == null || phones.isEmpty()) {
            log.warn("SMS 接收号码未配置，告警 {} 跳过", alert.alertNo());
            return false;
        }

        boolean escalation = "ESC".equals(bizType);
        String content = (escalation ? "【升级】" : "") + buildContent(alert);
        // 内容要嵌进模板的 JSON 字符串里，先做 JSON 转义再替换，避免引号/换行破坏报文
        String escapedContent = jsonEscape(content);
        int ok = 0;
        for (String phone : phones) {
            if (phone == null || phone.isBlank()) {
                continue;
            }
            String body = template.replace(PHONE, phone.trim()).replace(CONTENT, escapedContent);
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(Math.max(500, props.getTimeoutMs())))
                        .header("Content-Type", "application/json; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofString(body));
                Map<String, String> headers = props.getHeaders();
                if (headers != null) {
                    headers.forEach((k, v) -> {
                        if (k != null && !k.isBlank() && v != null) {
                            builder.header(k, v);
                        }
                    });
                }
                HttpResponse<String> resp = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() / 100 == 2) {
                    ok++;
                } else {
                    log.warn("SMS 网关返回非 2xx：alert={} phone={} status={} body={}",
                            alert.alertNo(), mask(phone), resp.statusCode(), truncate(resp.body()));
                }
            } catch (Exception e) {
                log.error("SMS 网关调用异常：alert={} phone={}", alert.alertNo(), mask(phone), e);
            }
        }
        log.info("SMS 渠道投递 alert={} biz_type={} 目标数={} 成功数={}",
                alert.alertNo(), bizType, phones.size(), ok);
        return ok > 0;
    }

    private String buildContent(AlertQueryClient.AlertDto a) {
        StringBuilder sb = new StringBuilder();
        sb.append("[ZMONIT] P").append(a.level()).append(" ")
                .append(a.title() == null ? a.alertNo() : a.title());
        sb.append(" 来源:").append(a.sourceId());
        if (a.metric() != null) {
            sb.append(" 指标:").append(a.metric());
        }
        if (a.ticketNo() != null && !a.ticketNo().isBlank()) {
            sb.append(" 工单:").append(a.ticketNo());
        }
        return sb.toString();
    }

    /** 转成 JSON 字符串字面量内容（不含首尾引号），用于嵌进模板 */
    private String jsonEscape(String raw) {
        try {
            String quoted = mapper.writeValueAsString(raw);
            return quoted.substring(1, quoted.length() - 1);
        } catch (Exception e) {
            // 序列化失败时退回手工替换，宁可少转义也不能让通知静默失败
            return raw.replace("\"", "\\\"").replace("\n", "\\n");
        }
    }

    /** 日志脱敏：手机号只留后四位 */
    private String mask(String phone) {
        String p = phone == null ? "" : phone.trim();
        return p.length() <= 4 ? "****" : "****" + p.substring(p.length() - 4);
    }

    private String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
