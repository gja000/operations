package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.AuditRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计检索副本（Elasticsearch）全量回灌重建（§0.10 Elasticsearch、CHK-STK-04）。
 *
 * <p>定位先说清楚：<b>审计主存是 MySQL 的 {@code sys_audit_log}</b>（IR-05），
 * 本类只负责把主存全量灌进 Elasticsearch 索引，方向单一（MySQL → ES），
 * 不提供任何删除审计数据的入口，也不让 ES 成为唯一数据源。</p>
 *
 * <p>重建流程（对应 CHK-STK-04 判定口径「删索引后可按 MySQL 回灌重建且检索结果一致」）：</p>
 * <ol>
 *   <li>建新索引（显式 mapping，禁止依赖动态映射）；</li>
 *   <li>按主键键集分页读 MySQL，批量 {@code _bulk} 写入，文档 ID 用审计主键（写入幂等）；</li>
 *   <li>刷新后原子切换别名（滚动索引 + 别名，读写方永远只认别名）；</li>
 *   <li>回读索引条数与写入条数对账，对不上如实报告，不谎报成功；</li>
 *   <li>按留存期清理过旧索引（副本可随时重建，故可删；审计主存不受影响）。</li>
 * </ol>
 *
 * <p>增量同步（§0.10「ES 由 RocketMQ 消费写入」）：{@code zmonit.mq.enabled=true} 时，审计落库后投递事件，
 * 由 {@code AuditEventConsumer} 调用 {@link #indexOne(long)} 按主键回查主存后写入别名，文档 ID = 审计主键，重复消费幂等。
 * 未启用 MQ 时重建后新产生的审计只在 MySQL，滞后条数由 {@link #status()} 显式报出，措辞区分「已启用」与「未启用」，
 * 不允许在已接入 MQ 时仍报「增量同步未实现」误导运维。</p>
 */
@Service
public class AuditIndexService {

    private static final Logger log = LoggerFactory.getLogger(AuditIndexService.class);

    /** 索引名带毫秒：同一秒内重复重建不会撞名（撞名会让 PUT 索引直接 400） */
    private static final DateTimeFormatter INDEX_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final DateTimeFormatter ES_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    /** §8.6：审计留存不得少于 6 个月，索引保留期同样不得低于该下限 */
    private static final int RETENTION_MIN_DAYS = 180;

    private final AuditRepository auditRepo;
    private final AuditService auditService;
    private final ObjectMapper mapper;
    private final HttpClient http;

    private final boolean enabled;
    private final String baseUrl;
    private final String indexPrefix;
    private final String alias;
    private final int batchSize;
    private final int timeoutMs;
    private final int replicas;
    private final int retentionDays;
    /** 增量同步是否启用：只影响 status 的措辞，避免「已接入 MQ 却报未实现」误导运维 */
    private final boolean mqEnabled;

    public AuditIndexService(AuditRepository auditRepo,
                             AuditService auditService,
                             ObjectMapper mapper,
                             @Value("${zmonit.elasticsearch.enabled:false}") boolean enabled,
                             @Value("${zmonit.elasticsearch.url:http://127.0.0.1:9200}") String url,
                             @Value("${zmonit.elasticsearch.index-prefix:zmonit-audit}") String indexPrefix,
                             @Value("${zmonit.elasticsearch.alias:zmonit-audit}") String alias,
                             @Value("${zmonit.elasticsearch.batch-size:500}") int batchSize,
                             @Value("${zmonit.elasticsearch.timeout-ms:5000}") int timeoutMs,
                             @Value("${zmonit.elasticsearch.replicas:0}") int replicas,
                             @Value("${zmonit.elasticsearch.retention-days:183}") int retentionDays,
                             @Value("${zmonit.mq.enabled:false}") boolean mqEnabled) {
        this.auditRepo = auditRepo;
        this.auditService = auditService;
        this.mapper = mapper;
        this.enabled = enabled;
        this.baseUrl = url == null ? "" : url.replaceAll("/+$", "");
        this.indexPrefix = indexPrefix;
        this.alias = alias;
        this.batchSize = Math.max(batchSize, 1);
        this.timeoutMs = Math.max(timeoutMs, 500);
        this.replicas = Math.max(replicas, 0);
        // 低留存期等于自己造一条「审计留存不足」的违规项，启动即失败而不是默默生效
        if (retentionDays < RETENTION_MIN_DAYS) {
            throw new IllegalStateException("zmonit.elasticsearch.retention-days 不得小于 " + RETENTION_MIN_DAYS
                    + " 天（§8.6 审计留存不少于 6 个月），当前=" + retentionDays);
        }
        this.retentionDays = retentionDays;
        this.mqEnabled = mqEnabled;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(this.timeoutMs)).build();
    }

    /** 重建结果：consistent 表示「写入条数 == 索引内条数」，false 时页面必须显式提示 */
    public record RebuildResult(boolean enabled, boolean consistent, String index, String alias,
                                long mysqlRows, long indexed, long failed, long esCount,
                                long tookMs, String message) {
    }

    /** 索引现状：esCount = -1 表示 ES 不可达（检索侧走 MySQL，不影响可用性） */
    public record IndexStatus(boolean enabled, String alias, long mysqlRows, long esCount,
                              boolean consistent, String message) {
    }

    // ------------------------------------------------------------------ 重建

    public RebuildResult rebuild(CurrentUser actor) {
        if (!enabled) {
            // 未启用时显式拒绝：不能让调用方以为「跑了一次重建」
            throw ApiException.conflict("检索副本未启用（zmonit.elasticsearch.enabled=false），本次未执行重建");
        }
        long start = System.currentTimeMillis();
        String index = indexPrefix + "-" + LocalDateTime.now(ZoneOffset.UTC).format(INDEX_FMT);
        try {
            JsonNode root = call("GET", "/", null, "application/json");
            String version = root.path("version").path("number").asText("unknown");

            createIndex(index);

            long rows = 0;
            long indexed = 0;
            long failed = 0;
            long after = 0;
            while (true) {
                List<AuditRepository.AuditRow> page = auditRepo.scanAfter(after, batchSize);
                if (page.isEmpty()) {
                    break;
                }
                rows += page.size();
                after = page.get(page.size() - 1).id();
                BulkOutcome outcome = bulk(index, page);
                indexed += outcome.ok();
                failed += outcome.failed();
            }

            call("POST", "/" + index + "/_refresh", null, "application/json");
            swapAlias(index);

            long esCount = countOn(alias);
            // 切换成功后再清理旧索引：先删后切一旦切换失败就没有可用副本
            int pruned = pruneExpired(index);
            long took = System.currentTimeMillis() - start;

            boolean consistent = esCount == indexed && failed == 0;
            String message = consistent
                    ? "重建完成：写入 " + indexed + " 条，别名 " + alias + " 已指向 " + index
                    : "重建完成但结果异常：写入 " + indexed + " 条、失败 " + failed
                    + " 条、索引内 " + esCount + " 条，请查应用日志";

            auditService.ok(actor, AuditService.Action.INDEX_REBUILD, "AUDIT_INDEX", index,
                    "全量回灌审计检索副本 mysqlRows=" + rows + " indexed=" + indexed
                            + " failed=" + failed + " esCount=" + esCount + " pruned=" + pruned
                            + " esVersion=" + version + " tookMs=" + took);
            log.info("审计索引重建完成 index={} rows={} indexed={} failed={} esCount={} consistent={}",
                    index, rows, indexed, failed, esCount, consistent);
            return new RebuildResult(true, consistent, index, alias, rows, indexed, failed,
                    esCount, took, message);
        } catch (RuntimeException e) {
            // 失败也要留痕：重建属于执行类操作，不能只记成功
            auditService.fail(actor, AuditService.Action.INDEX_REBUILD, "AUDIT_INDEX", index,
                    "重建失败：" + e.getMessage());
            throw e;
        }
    }

    // ------------------------------------------------------------------ 增量

    /**
     * 单条增量写入（消费 RocketMQ 事件时调用）。
     *
     * <p>按审计主键回查主存再写：ES 只是可重建副本，任何写入都必须以主存为准，
     * 不直接信任消息体里的字段——消息可能比主存旧，拿旧数据覆盖会把修订掉的详情写回检索侧。</p>
     *
     * <p>文档 ID = 审计主键，重复消息覆盖同一文档，天然幂等；写 alias 而非具体索引，
     * 重建切换别名后增量仍落在当前索引上。</p>
     *
     * @return true 已写入；false 表示未启用或主存无此条（已归档），两种情况都不应重试
     */
    public boolean indexOne(long auditId) {
        if (!enabled) {
            return false;
        }
        var row = auditRepo.findById(auditId);
        if (row.isEmpty()) {
            return false;
        }
        call("PUT", "/" + alias + "/_doc/" + auditId, writeJson(doc(row.get())), "application/json");
        return true;
    }

    public IndexStatus status() {
        if (!enabled) {
            return new IndexStatus(false, alias, 0, -1, false,
                    "检索副本未启用（zmonit.elasticsearch.enabled=false），审计检索仍走 MySQL 主存");
        }
        long mysqlRows = auditRepo.countAll();
        long esCount;
        try {
            esCount = countOn(alias);
        } catch (RuntimeException e) {
            // ES 不可用不影响审计检索（主存查询），只回报不可达
            return new IndexStatus(true, alias, mysqlRows, -1, false,
                    "Elasticsearch 不可达：" + e.getMessage() + "；审计检索仍走 MySQL 主存");
        }
        boolean consistent = mysqlRows == esCount;
        String message;
        if (consistent) {
            message = "条数一致（" + mysqlRows + " 条）";
        } else if (mqEnabled) {
            // 已接入 MQ 时落后属消费/刷新延迟，不能报「未实现」——那会把运维引到错误的处置方向
            message = "索引落后 " + (mysqlRows - esCount) + " 条：主存 " + mysqlRows + "、索引 " + esCount
                    + "（增量同步已启用：可能是消费积压或索引刷新延迟，可稍后重查或执行重建立即对齐）";
        } else {
            message = "索引落后 " + (mysqlRows - esCount) + " 条：主存 " + mysqlRows + "、索引 " + esCount
                    + "（增量同步未启用（zmonit.mq.enabled=false），检索副本靠全量回灌维护；执行重建可对齐）";
        }
        return new IndexStatus(true, alias, mysqlRows, esCount, consistent, message);
    }

    // ------------------------------------------------------------------ ES 交互

    private void createIndex(String index) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("number_of_shards", 1);
        settings.put("number_of_replicas", replicas);
        settings.put("refresh_interval", "5s");

        // 显式 mapping：字段类型写死，禁止依赖动态映射（§0.10）
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", Map.of("type", "long"));
        props.put("actorId", Map.of("type", "long"));
        props.put("actorName", Map.of("type", "keyword"));
        props.put("action", Map.of("type", "keyword"));
        props.put("targetType", Map.of("type", "keyword"));
        props.put("targetId", Map.of("type", "keyword"));
        props.put("detail", Map.of("type", "text"));
        props.put("result", Map.of("type", "keyword"));
        props.put("terminal", Map.of("type", "keyword"));
        props.put("createdAt", Map.of("type", "date",
                "format", "strict_date_optional_time||epoch_millis"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settings", settings);
        body.put("mappings", Map.of("properties", props));
        call("PUT", "/" + index, writeJson(body), "application/json");
    }

    private record BulkOutcome(long ok, long failed) {
    }

    private BulkOutcome bulk(String index, List<AuditRepository.AuditRow> rows) {
        StringBuilder ndjson = new StringBuilder(rows.size() * 256);
        for (AuditRepository.AuditRow row : rows) {
            ndjson.append("{\"index\":{\"_index\":\"").append(index)
                    .append("\",\"_id\":\"").append(row.id()).append("\"}}\n");
            ndjson.append(writeJson(doc(row))).append('\n');
        }
        JsonNode resp = call("POST", "/_bulk", ndjson.toString(), "application/x-ndjson");

        long ok = 0;
        long failed = 0;
        for (JsonNode item : resp.path("items")) {
            JsonNode meta = item.path("index");
            if (meta.path("error").isMissingNode() || meta.path("error").isNull()) {
                ok++;
            } else {
                failed++;
                if (failed == 1) {
                    log.warn("审计索引写入失败 id={} err={}", meta.path("_id").asText(""),
                            meta.path("error").toString());
                }
            }
        }
        return new BulkOutcome(ok, failed);
    }

    private Map<String, Object> doc(AuditRepository.AuditRow row) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("id", row.id());
        doc.put("actorId", row.actorId());
        doc.put("actorName", nullSafe(row.actorName()));
        doc.put("action", nullSafe(row.action()));
        doc.put("targetType", nullSafe(row.targetType()));
        doc.put("targetId", nullSafe(row.targetId()));
        doc.put("detail", nullSafe(row.detail()));
        doc.put("result", nullSafe(row.result()));
        doc.put("terminal", nullSafe(row.terminal()));
        // 统一用 UTC 的 ISO 时间，避免同一份数据因时区不同被检索成两个时间点
        doc.put("createdAt", row.createdAt() == null ? null : row.createdAt().format(ES_DATE));
        return doc;
    }

    private void swapAlias(String index) {
        Map<String, Object> remove = new LinkedHashMap<>();
        remove.put("index", "*");
        remove.put("alias", alias);
        // 首次重建时别名还不存在，must_exist=false 让同一条语句既能首次创建也能切换
        remove.put("must_exist", false);

        Map<String, Object> body = Map.of("actions", List.of(
                Map.of("remove", remove),
                Map.of("add", Map.of("index", index, "alias", alias))));
        call("POST", "/_aliases", writeJson(body), "application/json");
    }

    private long countOn(String name) {
        JsonNode resp = call("GET", "/" + name + "/_count", null, "application/json");
        return resp.path("count").asLong(0);
    }

    /**
     * 清理超过留存期的旧索引。
     *
     * <p>失败只记日志不算重建失败：旧索引删不掉会影响磁盘，但删了不该删的才是事故，
     * 所以这里按索引名里的时间戳判断，解析不出时间的索引一律不动。</p>
     */
    private int pruneExpired(String currentIndex) {
        int pruned = 0;
        try {
            JsonNode arr = call("GET", "/_cat/indices/" + indexPrefix + "-*?format=json&h=index",
                    null, "application/json");
            LocalDateTime deadline = LocalDateTime.now(ZoneOffset.UTC).minusDays(retentionDays);
            List<String> toDelete = new ArrayList<>();
            for (JsonNode n : arr) {
                String name = n.path("index").asText("");
                if (name.isEmpty() || name.equals(currentIndex)) {
                    continue;
                }
                String suffix = name.substring((indexPrefix + "-").length());
                try {
                    LocalDateTime created = LocalDateTime.parse(suffix, INDEX_FMT);
                    if (created.isBefore(deadline)) {
                        toDelete.add(name);
                    }
                } catch (RuntimeException ignored) {
                    // 名字不是本服务生成的时间戳格式，不动它
                }
            }
            for (String name : toDelete) {
                call("DELETE", "/" + name, null, "application/json");
                pruned++;
            }
        } catch (RuntimeException e) {
            log.warn("清理过期审计索引失败（不影响重建结果）：{}", e.getMessage());
        }
        return pruned;
    }

    private JsonNode call(String method, String path, String body, String contentType) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", contentType);
        HttpRequest request = "GET".equals(method)
                ? builder.GET().build()
                : "DELETE".equals(method)
                ? builder.DELETE().build()
                : builder.method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body)).build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw ApiException.dependencyFailure("Elasticsearch 不可达（" + baseUrl + "）：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiException.dependencyFailure("调用 Elasticsearch 被中断");
        }

        if (response.statusCode() >= 400) {
            throw ApiException.dependencyFailure("Elasticsearch " + method + " " + path
                    + " 返回 " + response.statusCode() + "：" + abbreviate(response.body()));
        }
        try {
            return mapper.readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (IOException e) {
            throw ApiException.dependencyFailure("Elasticsearch 响应无法解析：" + e.getMessage());
        }
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 300 ? text : text.substring(0, 300) + "…";
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (IOException e) {
            throw ApiException.badRequest("序列化失败：" + e.getMessage());
        }
    }
}
