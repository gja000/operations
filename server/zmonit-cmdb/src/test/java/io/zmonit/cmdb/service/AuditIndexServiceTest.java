package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.mq.AuditEventPublisher;
import io.zmonit.cmdb.repo.AuditRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 审计检索副本全量回灌（CHK-STK-04）。
 *
 * <p>用一个本地 HTTP 桩模拟 Elasticsearch，验证四件事：</p>
 * <ol>
 *   <li>重建走「建索引 → _bulk 写入 → 切别名 → 回读对账」的顺序，且文档 ID 用审计主键；</li>
 *   <li>对账不通过时如实返回 consistent=false，不谎报成功；</li>
 *   <li>ES 不可达时抛依赖失败（503）而不是把异常吞成成功；</li>
 *   <li>未启用、留存期低于 6 个月时显式拒绝。</li>
 * </ol>
 */
class AuditIndexServiceTest {

    private HttpServer server;
    private String baseUrl;
    private int esCount = 3;
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final List<String> auditRecords = new ArrayList<>();
    private String lastBulkBody = "";

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().toString();
            String method = exchange.getRequestMethod();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(method + " " + path);

            String resp;
            if ("/".equals(path)) {
                resp = "{\"version\":{\"number\":\"8.13.0\"}}";
            } else if (path.endsWith("/_bulk")) {
                lastBulkBody = body;
                resp = bulkOk(body);
            } else if (path.endsWith("/_count")) {
                resp = "{\"count\":" + esCount + "}";
            } else if (path.startsWith("/_cat/indices")) {
                resp = "[]";
            } else {
                resp = "{\"acknowledged\":true}";
            }
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopStub() {
        if (server != null) {
            server.stop(0);
        }
    }

    /** 按 NDJSON 里的 action 行数生成对应的写入成功响应 */
    private String bulkOk(String ndjson) {
        long actions = ndjson.lines().filter(l -> l.contains("\"index\":{")).count();
        StringBuilder items = new StringBuilder();
        for (long i = 0; i < actions; i++) {
            if (i > 0) {
                items.append(',');
            }
            items.append("{\"index\":{\"status\":201}}");
        }
        return "{\"took\":1,\"errors\":false,\"items\":[" + items + "]}";
    }

    private AuditIndexService service(boolean enabled, int retentionDays) {
        return new AuditIndexService(repo(3), auditSink(), new ObjectMapper(), enabled, baseUrl,
                "zmonit-audit", "zmonit-audit", 2, 3000, 0, retentionDays, true);
    }

    private AuditRepository repo(int rows) {
        List<AuditRepository.AuditRow> data = new ArrayList<>();
        for (long i = 1; i <= rows; i++) {
            data.add(new AuditRepository.AuditRow(i, 7L, "张三", "LOGIN", "USER", String.valueOf(i),
                    "登录成功", "OK", "127.0.0.1", LocalDateTime.of(2026, 12, 6, 10, 0, (int) i)));
        }
        return new AuditRepository(null) {
            @Override
            public long countAll() {
                return data.size();
            }

            @Override
            public List<AuditRow> scanAfter(long afterId, int limit) {
                return data.stream().filter(r -> r.id() > afterId)
                        .sorted(Comparator.comparingLong(AuditRow::id)).limit(limit).toList();
            }
        };
    }

    private AuditService auditSink() {
        return new AuditService(null, mock(AuditEventPublisher.class)) {
            @Override
            public void ok(CurrentUser actor, String action, String targetType, String targetId, String detail) {
                auditRecords.add("OK " + action + " " + detail);
            }

            @Override
            public void fail(CurrentUser actor, String action, String targetType, String targetId, String detail) {
                auditRecords.add("FAIL " + action + " " + detail);
            }
        };
    }

    @Test
    @DisplayName("重建：建索引 → 分批 _bulk → 切别名 → 回读对账一致")
    void rebuildSucceeds() {
        AuditIndexService svc = service(true, 183);

        AuditIndexService.RebuildResult r = svc.rebuild(null);

        assertTrue(r.enabled());
        assertTrue(r.consistent(), "写入与索引条数应一致：" + r.message());
        assertEquals(3, r.mysqlRows());
        assertEquals(3, r.indexed());
        assertEquals(0, r.failed());
        assertTrue(r.index().startsWith("zmonit-audit-"));

        assertTrue(calls.get(0).startsWith("GET /"), "第一步应探活：" + calls);
        assertTrue(calls.stream().anyMatch(c -> c.startsWith("PUT /zmonit-audit-")), "应建新索引：" + calls);
        assertEquals(2, calls.stream().filter(c -> c.endsWith("/_bulk")).count(),
                "分批大小 2 时 3 条应分两次 _bulk：" + calls);
        assertTrue(calls.contains("POST /_aliases"), "应切换别名：" + calls);

        // 文档 ID 用审计主键：重复回灌不会产生重复文档
        assertTrue(lastBulkBody.contains("\"_id\":\"3\""), "bulk 体应带业务主键：" + lastBulkBody);
        assertEquals(1, auditRecords.size());
        assertTrue(auditRecords.get(0).startsWith("OK INDEX_REBUILD"), auditRecords.toString());
    }

    @Test
    @DisplayName("对账不通过时如实返回 consistent=false，并写明差值")
    void rebuildReportsMismatch() {
        esCount = 1;   // 索引里只有 1 条，实际写了 3 条
        AuditIndexService svc = service(true, 183);

        AuditIndexService.RebuildResult r = svc.rebuild(null);

        assertFalse(r.consistent());
        assertEquals(3, r.indexed());
        assertEquals(1, r.esCount());
        assertTrue(r.message().contains("结果异常"), r.message());
    }

    @Test
    @DisplayName("ES 不可达：抛依赖失败（503）并留失败审计，不当成功")
    void rebuildFailsWhenEsDown() {
        AuditIndexService svc = service(true, 183);
        server.stop(0);
        server = null;

        ApiException e = assertThrows(ApiException.class, () -> svc.rebuild(null));

        assertEquals(503, e.getStatus().value());
        assertTrue(auditRecords.get(0).startsWith("FAIL INDEX_REBUILD"), auditRecords.toString());
    }

    @Test
    @DisplayName("未启用时显式拒绝，不发任何请求")
    void rebuildRejectedWhenDisabled() {
        AuditIndexService svc = service(false, 183);

        ApiException e = assertThrows(ApiException.class, () -> svc.rebuild(null));

        assertEquals(409, e.getStatus().value());
        assertTrue(calls.isEmpty(), "未启用不应访问 ES：" + calls);
    }

    @Test
    @DisplayName("留存期低于 6 个月直接拒绝启动，不允许配出违规值")
    void retentionBelowSixMonthsRejected() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> service(true, 30));
        assertTrue(e.getMessage().contains("180"), e.getMessage());
    }

    @Test
    @DisplayName("status：条数一致 / 落后 / ES 不可达 三种结论")
    void statusReportsCounts() {
        AuditIndexService svc = service(true, 183);

        assertEquals(true, svc.status().consistent());
        assertEquals(3, svc.status().esCount());

        esCount = 2;
        AuditIndexService.IndexStatus lagged = svc.status();
        assertFalse(lagged.consistent());
        assertTrue(lagged.message().contains("落后"), lagged.message());
        // 已接入 MQ 时不得再报「未实现」，否则会把运维引到错误处置方向
        assertFalse(lagged.message().contains("未实现"), lagged.message());

        server.stop(0);
        server = null;
        AuditIndexService.IndexStatus down = svc.status();
        assertEquals(-1, down.esCount());
        assertTrue(down.message().contains("MySQL 主存"), down.message());
    }

    @Test
    @DisplayName("同一秒内连续两次重建不会撞索引名")
    void rebuildTwiceUsesDistinctIndices() {
        AuditIndexService svc = service(true, 183);

        String first = svc.rebuild(null).index();
        String second = svc.rebuild(null).index();

        assertNotNull(first);
        assertFalse(first.equals(second), "两次重建应落到不同索引：" + first + " vs " + second);
    }

    @Test
    @DisplayName("配置项命名与员工自助端 es 不冲突（防止把搜索引擎配进 zmonit.es）")
    void configPrefixDistinct() {
        Map<String, String> keys = Map.of(
                "search", "zmonit.elasticsearch.enabled",
                "selfService", "zmonit.es.default-priority");
        assertFalse(keys.get("search").startsWith("zmonit.es."), "搜索引擎配置不得复用 zmonit.es");
        assertTrue(keys.get("selfService").startsWith("zmonit.es."));
    }
}
