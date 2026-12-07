package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.zmonit.cmdb.repo.AuditRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 审计检索副本的增量写入（CHK-STK-04）。
 *
 * <p>验证三件事：①重复消费同一事件只覆盖同一文档（幂等靠「文档 ID = 审计主键」）；
 * ②主存查不到时返回 false 且不打 ES（不拿消息体造数据，主存是唯一真源）；
 * ③未启用时不发任何请求（不能假装同步）。</p>
 */
class AuditIndexIncrementalTest {

    private static final String ALIAS = "zmonit-audit-test";
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 7, 1, 0, 0);

    private final AuditRepository repo = mock(AuditRepository.class);
    private HttpServer server;
    private String baseUrl;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.getRequestBody().readAllBytes();
            byte[] out = "{\"result\":\"created\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private AuditIndexService service(boolean enabled) {
        return new AuditIndexService(repo, mock(AuditService.class), new ObjectMapper(),
                enabled, baseUrl, "zmonit-audit", ALIAS, 500, 3000, 0, 183, true);
    }

    private static AuditRepository.AuditRow row(long id) {
        return new AuditRepository.AuditRow(id, 7L, "张三", "TICKET_CLOSE",
                "TICKET", "T-1", "关闭工单", "OK", "127.0.0.1", AT);
    }

    @Test
    @DisplayName("重复消费同一事件覆盖同一文档，不产生第二份")
    void repeatedEventWritesSameDocument() {
        when(repo.findById(42L)).thenReturn(Optional.of(row(42L)));
        AuditIndexService svc = service(true);

        assertTrue(svc.indexOne(42L));
        assertTrue(svc.indexOne(42L));

        assertEquals(2, requests.size());
        assertEquals("PUT /" + ALIAS + "/_doc/42", requests.get(0));
        assertEquals(requests.get(0), requests.get(1), "两次写入必须是同一文档路径");
    }

    @Test
    @DisplayName("主存无此条时不写副本（消息可能来自已归档数据）")
    void missingInMasterSkipsIndex() {
        when(repo.findById(99L)).thenReturn(Optional.empty());
        AuditIndexService svc = service(true);

        assertFalse(svc.indexOne(99L));
        assertTrue(requests.isEmpty(), "主存没有就不该往副本写");
    }

    @Test
    @DisplayName("副本未启用时不发任何请求")
    void disabledDoesNotCallEs() {
        AuditIndexService svc = service(false);
        assertFalse(svc.indexOne(42L));
        assertTrue(requests.isEmpty());
    }
}
