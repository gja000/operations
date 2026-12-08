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
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IM 渠道（企业微信群机器人，FR-OM-09）。
 *
 * <p>用本地 HTTP 桩验证四件事：未配置时不发送且返回 false（不能假装送达）、
 * 成功只认 {@code errcode=0} 而非 HTTP 2xx、升级消息带【升级】前缀、
 * 请求体是企业微信标准 {@code msgtype/text} 结构。</p>
 */
class ImChannelTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private String url;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> lastBody = new AtomicReference<>("");
    private volatile int httpStatus = 200;
    private volatile String respBody = "{\"errcode\":0,\"errmsg\":\"ok\"}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            calls.incrementAndGet();
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = respBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(httpStatus, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ImChannel channel(String webhook) {
        ImProperties props = new ImProperties();
        props.setWebhookUrl(webhook);
        return new ImChannel(props, mapper);
    }

    private static AlertQueryClient.AlertDto alert(int level) {
        return new AlertQueryClient.AlertDto(
                "AL-2026-01", "dk-1", "PROBE", "probe-01", "10.0.0.1", "host-01",
                "cpu.usage", level, "CPU 使用率过高", "content", ">90%",
                "2026-12-07T00:00:00Z", "2026-12-07T00:01:00Z", 3,
                1, null, "IM", null, "T-2026-0001", null, "2026-12-07T00:00:00Z");
    }

    @Test
    @DisplayName("未配置 webhook 时不发送，返回 false 交由调用方降级")
    void unconfiguredDoesNotSend() {
        ImChannel ch = channel("");
        assertFalse(ch.send(alert(2)));
        assertFalse(ch.sendTo(alert(0), "ESC", List.of("OPS_MANAGER")));
        assertTrue(calls.get() == 0, "未配置时不应发起任何 HTTP 调用");
    }

    @Test
    @DisplayName("errcode=0 才算送达，请求体为 msgtype/text 标准结构")
    void successRequiresErrcodeZero() throws Exception {
        ImChannel ch = channel(url);
        assertTrue(ch.send(alert(2)));

        JsonNode body = mapper.readTree(lastBody.get());
        assertTrue("text".equals(body.path("msgtype").asText()));
        String content = body.path("text").path("content").asText();
        assertTrue(content.contains("P2"), content);
        assertTrue(content.contains("CPU 使用率过高"), content);
        assertTrue(content.contains("T-2026-0001"), content);
    }

    @Test
    @DisplayName("HTTP 200 但 errcode≠0 视为失败")
    void errcodeNonZeroIsFailure() {
        respBody = "{\"errcode\":93000,\"errmsg\":\"invalid webhook url\"}";
        assertFalse(channel(url).send(alert(3)));
    }

    @Test
    @DisplayName("HTTP 非 2xx 视为失败")
    void httpErrorIsFailure() {
        httpStatus = 500;
        respBody = "internal error";
        assertFalse(channel(url).send(alert(1)));
    }

    @Test
    @DisplayName("升级通知带【升级】前缀，便于群里区分首次通知")
    void escalationIsMarked() {
        ImChannel ch = channel(url);
        assertTrue(ch.sendTo(alert(0), "ESC", List.of("OPS_MANAGER")));
        assertTrue(lastBody.get().contains("【升级】"), lastBody.get());
    }
}
