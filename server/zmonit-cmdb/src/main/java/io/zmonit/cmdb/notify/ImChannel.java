package io.zmonit.cmdb.notify;

import com.fasterxml.jackson.databind.JsonNode;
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
 * IM 渠道实现：企业微信群机器人（FR-OM-09，§7.1 IM 通知）。
 *
 * <p>为什么选企业微信群机器人作为首个落地实现：它是有公开标准协议（webhook + msgtype/text）
 * 的 IM 入口，不需要申请短信网关或外呼服务商即可跑通「P0-P3 的 IM 渠道」这一段，
 * 同时不违反 ASM-006「禁止直连某服务商并写死密钥地址」——地址由环境变量注入，未配置即跳过。</p>
 *
 * <p>语义边界：群机器人没有「指定接收人」能力，投递到群即视为送达，
 * 因此 {@code sendTo} 的 receivers 参数不参与路由，仅在日志中记录以便追溯。</p>
 */
@Component
public class ImChannel implements NotifyChannel {

    private static final Logger log = LoggerFactory.getLogger(ImChannel.class);

    private final ImProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http;

    public ImChannel(ImProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(500, props.getTimeoutMs())))
                .build();
    }

    @Override
    public String code() {
        return "IM";
    }

    @Override
    public boolean send(AlertQueryClient.AlertDto alert) {
        return sendTo(alert, "ALERT", List.of());
    }

    @Override
    public boolean sendTo(AlertQueryClient.AlertDto alert, String bizType, List<String> receivers) {
        String url = props.getWebhookUrl();
        if (url == null || url.isBlank()) {
            // 未配置不等于成功：交回调用方记 skipped 并走站内降级
            log.warn("IM 渠道未配置 webhook（ALERT_IM_WEBHOOK），告警 {} 跳过", alert.alertNo());
            return false;
        }

        boolean escalation = "ESC".equals(bizType);
        String content = (escalation ? "【升级】" : "") + buildContent(alert);
        String body;
        try {
            body = mapper.writeValueAsString(Map.of(
                    "msgtype", "text",
                    "text", Map.of("content", content)));
        } catch (Exception e) {
            log.error("IM 通知体序列化失败，告警 {}", alert.alertNo(), e);
            return false;
        }

        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(500, props.getTimeoutMs())))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                // 非 2xx 的响应体通常不是 JSON，先判状态码再解析，避免把网关异常当解析错误
                log.warn("IM 渠道投递失败 alert={} http={} body={}",
                        alert.alertNo(), resp.statusCode(), truncate(resp.body()));
                return false;
            }
            // 企业微信成功时返回 {"errcode":0,"errmsg":"ok"}；只看 HTTP 2xx 会把 errcode!=0 误判成送达
            JsonNode node = mapper.readTree(resp.body() == null || resp.body().isBlank()
                    ? "{}" : resp.body());
            int errcode = node.path("errcode").asInt(0);
            if (errcode != 0) {
                log.warn("IM 渠道投递失败 alert={} errcode={} body={}",
                        alert.alertNo(), errcode, truncate(resp.body()));
                return false;
            }
            log.info("IM 渠道已投递 alert={} biz_type={} receivers={}",
                    alert.alertNo(), bizType, receivers);
            return true;
        } catch (Exception e) {
            log.error("IM 渠道调用异常，告警 {}", alert.alertNo(), e);
            return false;
        }
    }

    private String buildContent(AlertQueryClient.AlertDto a) {
        StringBuilder sb = new StringBuilder();
        sb.append("【ZMONIT 告警】P").append(a.level()).append(" ")
                .append(a.title() == null ? a.alertNo() : a.title());
        sb.append("\n来源：").append(a.sourceId());
        if (a.sourceIp() != null && !a.sourceIp().isBlank()) {
            sb.append("（").append(a.sourceIp()).append("）");
        }
        sb.append("\n指标：").append(a.metric());
        if (a.thresholdDesc() != null && !a.thresholdDesc().isBlank()) {
            sb.append("｜阈值：").append(a.thresholdDesc());
        }
        sb.append("\n合并：").append(a.occurCount()).append(" 次｜最近：").append(a.lastOccurAt());
        if (a.ticketNo() != null && !a.ticketNo().isBlank()) {
            sb.append("\n工单：").append(a.ticketNo());
        }
        return sb.toString();
    }

    private String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
