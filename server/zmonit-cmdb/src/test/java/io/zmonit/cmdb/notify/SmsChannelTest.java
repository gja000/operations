package io.zmonit.cmdb.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.zmonit.cmdb.ce.AlertQueryClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SMS 渠道（通用 HTTP 网关，FR-OM-09）。
 *
 * <p>重点验证「不臆造报文」这条线：请求体完全由配置模板决定，实现只做占位替换与转义。
 * 另验证未配置时不发送（避免拿猜测的报文打真实网关）、鉴权头来自配置、
 * 非 2xx 不算送达、号码在日志侧脱敏不影响投递。</p>
 */
class SmsChannelTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private String url;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> bodies = new ArrayList<>();
    private final List<String> authHeaders = new ArrayList<>();
    private volatile int httpStatus = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sms", exchange -> {
            calls.incrementAndGet();
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            byte[] out = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(httpStatus, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/sms";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private SmsProperties props(String gateway, String template, List<String> phones) {
        SmsProperties p = new SmsProperties();
        p.setGatewayUrl(gateway);
        p.setBodyTemplate(template);
        p.setReceivers(phones);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer test-token");
        p.setHeaders(headers);
        return p;
    }

    private static AlertQueryClient.AlertDto alert(int level) {
        return new AlertQueryClient.AlertDto(
                "AL-2026-02", "dk-2", "PROBE", "probe-02", "10.0.0.2", "host-02",
                "mem.usage", level, "内存使用率过高", "content", ">95%",
                "2026-12-07T00:00:00Z", "2026-12-07T00:01:00Z", 5,
                1, null, "SMS", null, "T-2026-0002", null, "2026-12-07T00:00:00Z");
    }

    @Test
    @DisplayName("模板未配置时不发送：不拿猜测的报文打真实网关")
    void unconfiguredDoesNotSend() {
        SmsChannel ch = new SmsChannel(props(url, "", List.of("13800000000")), mapper);
        assertFalse(ch.send(alert(2)));
        assertEquals(0, calls.get());

        SmsChannel noPhone = new SmsChannel(props(url, "{\"p\":\"${phone}\"}", List.of()), mapper);
        assertFalse(noPhone.send(alert(2)));
        assertEquals(0, calls.get());
    }

    @Test
    @DisplayName("按模板逐号投递，占位符替换且报文仍是合法 JSON")
    void sendsPerPhoneWithTemplate() throws Exception {
        SmsChannel ch = new SmsChannel(
                props(url, "{\"to\":\"${phone}\",\"msg\":\"${content}\"}", List.of("13800000001", "13800000002")),
                mapper);

        assertTrue(ch.send(alert(2)));
        assertEquals(2, calls.get());
        assertEquals(2, bodies.size());

        JsonNode first = mapper.readTree(bodies.get(0));
        assertEquals("13800000001", first.path("to").asText());
        assertTrue(first.path("msg").asText().contains("P2"), first.toString());
        assertEquals("Bearer test-token", authHeaders.get(0));
    }

    @Test
    @DisplayName("内容里的引号与换行被转义，不破坏报文结构")
    void escapesContent() throws Exception {
        AlertQueryClient.AlertDto raw = alert(1);
        AlertQueryClient.AlertDto withQuotes = new AlertQueryClient.AlertDto(
                raw.alertNo(), raw.dedupKey(), raw.sourceType(), raw.sourceId(), raw.sourceIp(),
                raw.hostname(), raw.metric(), raw.level(), "含\"引号\"与\n换行", raw.content(),
                raw.thresholdDesc(), raw.firstOccurAt(), raw.lastOccurAt(), raw.occurCount(),
                raw.status(), raw.suppressReason(), raw.notifyChannels(), raw.notifiedAt(),
                raw.ticketNo(), raw.ticketedAt(), raw.createdAt());
        SmsChannel ch = new SmsChannel(
                props(url, "{\"to\":\"${phone}\",\"msg\":\"${content}\"}", List.of("13800000003")),
                mapper);

        assertTrue(ch.send(withQuotes));
        JsonNode sent = mapper.readTree(bodies.get(0));
        assertTrue(sent.path("msg").asText().contains("引号"), sent.toString());
    }

    @Test
    @DisplayName("网关返回非 2xx 不算送达")
    void non2xxIsFailure() {
        httpStatus = 502;
        SmsChannel ch = new SmsChannel(
                props(url, "{\"to\":\"${phone}\"}", List.of("13800000004")), mapper);
        assertFalse(ch.send(alert(0)));
    }
}
