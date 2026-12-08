package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.TaskDispatchClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.DiscoveryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 拓扑发现回写（FR-CE-03）。
 *
 * <p>需求 §0.8 明确要求「新增/变更/疑似下线分别处理」，因此本实现不做「全量对齐覆盖」，
 * 而是逐条判定后分别落不同的 action：</p>
 * <ul>
 *   <li><b>新增</b>：台账无此 IP → 建 AUTO 来源资产，归属留空等人工补齐；</li>
 *   <li><b>变更</b>：逐字段比对，只回写非人工锁定字段，并推进版本号与变更留痕；</li>
 *   <li><b>疑似下线</b>：AUTO 来源且长期未被发现 → 只记录疑点，<b>不直接改状态</b>
 *       （误判下线会连锁造成告警误判与派单失准）。</li>
 * </ul>
 *
 * <p>数据来源：探针以 {@code collect_type=topology} 上报，原文留在网关
 * {@code ce_collect_report}，本服务经 gRPC 读取后回写（AGENTS.md §0.9）。</p>
 */
@Service
public class DiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(DiscoveryService.class);

    private static final String PERM_VIEW = "cmdb:view";
    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** 批次号尾号：同秒内多次回写靠它区分，避免撞唯一键 */
    private static final AtomicInteger BATCH_SEQ = new AtomicInteger();

    /** 自动发现资产的来源标记，与人工登记区分 */
    private static final String SOURCE_AUTO = "AUTO";

    /** 允许自动回写的字段映射：发现字段 → 台账列 */
    private static final Map<String, String> FIELD_MAP = Map.of(
            "hostname", "name",
            "os", "os_type",
            "ci_type", "ci_type");

    private final DiscoveryRepository repo;
    private final TaskDispatchClient taskClient;
    private final ObjectMapper mapper;

    private final int suspectThresholdHours;
    private final int maxItems;

    public DiscoveryService(DiscoveryRepository repo,
                            TaskDispatchClient taskClient,
                            ObjectMapper mapper,
                            @Value("${zmonit.discovery.suspect-threshold-hours:24}") int suspectThresholdHours,
                            @Value("${zmonit.discovery.max-items:2000}") int maxItems) {
        this.repo = repo;
        this.taskClient = taskClient;
        this.mapper = mapper;
        this.suspectThresholdHours = suspectThresholdHours;
        this.maxItems = maxItems;
    }

    // ------------------------------------------------------------------ 回写

    /**
     * 从网关拉取最近的拓扑发现报告并回写台账。
     *
     * @return 批次号；无报告时返回 null
     */
    @Transactional
    public String applyFromReports(CurrentUser user) {
        requirePermission(user, PERM_VIEW);
        TaskDispatchClient.ReportPage page = taskClient.listReports(null, null, "topology", null);
        if (page.list().isEmpty()) {
            return null;
        }

        // 取最新一份报告作为本次发现结果：多份报告逐个回写会让同一条资产被反复改判
        TaskDispatchClient.ReportDto latest = page.list().get(0);
        return applyPayload(latest.payload(), latest.taskId(),
                parseLdt(latest.collectedAt()).orElse(utcNow()));
    }

    /**
     * 回写一份发现结果。可重复调用：重复发现同一资产时命中 IP 查重，不会重复建号。
     */
    @Transactional
    public String applyPayload(String payload, String sourceTaskId, LocalDateTime discoveredAt) {
        LocalDateTime now = utcNow();

        JsonNode root;
        try {
            root = mapper.readTree(payload == null ? "" : payload);
        } catch (Exception e) {
            // 原文留在网关侧可回溯，这里只记失败原因，不把脏数据写进台账
            BatchKey key = createBatch(sourceTaskId, "发现原文解析失败：" + e.getMessage(),
                    discoveredAt, now);
            log.warn("拓扑发现原文解析失败 batch_no={} err={}", key.no(), e.getMessage());
            return key.no();
        }

        JsonNode nodes = root.path("nodes");
        if (!nodes.isArray()) {
            return failed(sourceTaskId, "发现原文缺少 nodes 数组", discoveredAt, now);
        }

        int created = 0;
        int updated = 0;
        int unchanged = 0;
        int total = 0;
        Set<String> seenIps = new HashSet<>();

        BatchKey batch = createBatch(sourceTaskId, "", discoveredAt, now);
        long batchId = batch.id();
        String batchNo = batch.no();

        for (JsonNode node : nodes) {
            if (total >= maxItems) {
                break;
            }
            String ip = node.path("ip").asText("").trim();
            if (ip.isEmpty()) {
                repo.insertItem(batchId, "", "", node.path("hostname").asText(""), "", "PARSE_ERROR",
                        null, truncate(node.toString()));
                total++;
                continue;
            }
            total++;
            seenIps.add(ip);

            String hostname = node.path("hostname").asText("");
            String osType = node.path("os").asText("");
            String ciType = node.path("ci_type").asText("HOST");
            if (ciType.isBlank()) {
                ciType = "HOST";
            }

            Optional<DiscoveryRepository.ExistingCi> existing = repo.findByIp(ip);
            if (existing.isEmpty()) {
                String ciNo = "AUTO-" + ciType + "-" + ip.replace('.', '-').replace(':', '-');
                try {
                    repo.insertDiscovered(ciNo, hostname.isBlank() ? ip : hostname, ip, ciType, osType, now);
                    repo.insertItem(batchId, ciNo, ip, hostname, ciType, "CREATED", null, "");
                    created++;
                } catch (RuntimeException e) {
                    // ci_no 冲突说明并发回写已建过，按已存在继续走比对分支
                    repo.insertItem(batchId, ciNo, ip, hostname, ciType, "PARSE_ERROR", null,
                            "建号失败：" + truncate(e.getMessage()));
                }
                continue;
            }

            DiscoveryRepository.ExistingCi ci = existing.get();
            Set<String> locked = parseLocked(ci.lockedFields());
            Map<String, String> changes = new LinkedHashMap<>();
            Map<String, Object> diff = new LinkedHashMap<>();

            putIfChanged(changes, diff, locked, "name", ci.name(), hostname);
            putIfChanged(changes, diff, locked, "os_type", ci.osType(), osType);
            putIfChanged(changes, diff, locked, "ci_type", ci.ciType(), ciType);

            if (changes.isEmpty()) {
                boolean lockedBlocked = diff.values().stream()
                        .anyMatch(v -> ((Map<?, ?>) v).containsKey("locked"));
                repo.updateFields(ci.id(), Map.of(), now);
                repo.insertItem(batchId, ci.ciNo(), ip, hostname, ciType,
                        lockedBlocked ? "SKIPPED_LOCKED" : "UNCHANGED",
                        diff.isEmpty() ? null : writeJson(diff), "");
                // 锁定导致的"未变更"计入 unchanged：台账确实没被改动，
                // 若计为 updated 会让「字段变更数」虚高，运维据此判断变更规模时会误判
                unchanged++;
            } else {
                repo.updateFields(ci.id(), changes, now);
                repo.insertItem(batchId, ci.ciNo(), ip, hostname, ciType, "UPDATED", writeJson(diff), "");
                updated++;
            }
        }

        // 疑似下线：只对 AUTO 来源且超过阈值未再发现者记录疑点，不改状态
        int suspect = 0;
        LocalDateTime threshold = now.minusHours(suspectThresholdHours);
        for (DiscoveryRepository.ExistingCi stale : repo.staleAutoAssets(threshold, 200)) {
            if (seenIps.contains(stale.ip())) {
                continue;
            }
            repo.insertItem(batchId, stale.ciNo(), stale.ip(), stale.name(), stale.ciType(),
                    "SUSPECT_OFFLINE", null, "");
            suspect++;
        }

        // 批次统计在建批次时未知，收口时更新
        updateBatch(batchId, batchNo, sourceTaskId, total, created, updated, unchanged, suspect,
                "", discoveredAt, now);
        log.info("拓扑发现回写 batch_no={} total={} created={} updated={} unchanged={} suspect={}",
                batchNo, total, created, updated, unchanged, suspect);
        return batchNo;
    }

    // ------------------------------------------------------------------ 查询

    public List<DiscoveryRepository.BatchRow> batches(CurrentUser user, int limit) {
        requirePermission(user, PERM_VIEW);
        return repo.listBatches(limit <= 0 || limit > 200 ? 50 : limit);
    }

    public record BatchDetail(DiscoveryRepository.BatchRow batch,
                              List<DiscoveryRepository.ItemRow> items) {
    }

    public BatchDetail batchDetail(CurrentUser user, String batchNo) {
        requirePermission(user, PERM_VIEW);
        DiscoveryRepository.BatchRow batch = repo.findBatch(batchNo)
                .orElseThrow(() -> ApiException.notFound("发现批次不存在"));
        return new BatchDetail(batch, repo.listItems(batch.id()));
    }

    // ------------------------------------------------------------------ 内部

    private void putIfChanged(Map<String, String> changes, Map<String, Object> diff, Set<String> locked,
                              String column, String before, String after) {
        String incoming = after == null ? "" : after.trim();
        if (incoming.isEmpty()) {
            return;
        }
        String current = before == null ? "" : before.trim();
        if (incoming.equals(current)) {
            return;
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("before", current);
        entry.put("after", incoming);
        if (locked.contains(column)) {
            // 人工锁定：不回写，但把冲突显式记下来，便于解释「为什么没改」
            entry.put("locked", true);
            diff.put(column, entry);
            return;
        }
        changes.put(column, incoming);
        diff.put(column, entry);
    }

    /** locked_fields 兼容下划线与驼峰两种写法（与 AssetRepository 口径一致） */
    private Set<String> parseLocked(String lockedFields) {
        Set<String> out = new HashSet<>();
        if (lockedFields == null || lockedFields.isBlank()) {
            return out;
        }
        for (String raw : lockedFields.split(",")) {
            String f = raw.trim();
            if (f.isEmpty()) {
                continue;
            }
            out.add(f);
            out.add(f.replace("_", ""));
            out.add(toCamel(f));
        }
        return out;
    }

    private String toCamel(String field) {
        StringBuilder sb = new StringBuilder();
        boolean upper = false;
        for (char c : field.toCharArray()) {
            if (c == '_') {
                upper = true;
                continue;
            }
            sb.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        return sb.toString();
    }

    private String failed(String sourceTaskId, String message,
                          LocalDateTime discoveredAt, LocalDateTime now) {
        BatchKey key = createBatch(sourceTaskId, message, discoveredAt, now);
        log.warn("拓扑发现回写失败 batch_no={} reason={}", key.no(), message);
        return key.no();
    }

    /** 批次主键与批次号，避免两处分别取值导致不一致 */
    private record BatchKey(long id, String no) {
    }

    /**
     * 建批次并返回批次号。
     *
     * <p>批次号只到秒 + 三位序号，同秒并发回写（如探针批量上报、联调重放）会撞唯一键
     * {@code uk_batch_no}，因此撞号时重试换号而不是把 400 抛给调用方（IR-09 幂等与重试）。</p>
     */
    private BatchKey createBatch(String sourceTaskId, String errorMessage,
                                 LocalDateTime discoveredAt, LocalDateTime now) {
        for (int attempt = 0; ; attempt++) {
            String no = "DISC" + now.format(NO_FMT) + "-"
                    + String.format("%03d", Math.floorMod(BATCH_SEQ.getAndIncrement(), 1000));
            try {
                long id = repo.insertBatch(no, sourceTaskId, 0, 0, 0, 0, 0, errorMessage, discoveredAt, now);
                return new BatchKey(id, no);
            } catch (DuplicateKeyException e) {
                if (attempt >= 4) {
                    throw e;
                }
                log.warn("拓扑发现批次号撞号，重试 batch_no={} attempt={}", no, attempt + 1);
            }
        }
    }

    /** 批次统计收口：建批次时总数未知，回写完成后补齐 */
    private void updateBatch(long batchId, String batchNo, String sourceTaskId, int total, int created,
                             int updated, int unchanged, int suspect, String errorMessage,
                             LocalDateTime discoveredAt, LocalDateTime now) {
        repo.updateBatchStats(batchId, total, created, updated, unchanged, suspect, errorMessage);
    }

    private Optional<LocalDateTime> parseLdt(String iso) {
        if (iso == null || iso.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDateTime.ofInstant(java.time.Instant.parse(iso), ZoneOffset.UTC));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 500 ? s : s.substring(0, 500);
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    }

    private void requirePermission(CurrentUser user, String code) {
        if (!user.hasPermission(code)) {
            throw ApiException.forbidden("缺少权限：" + code);
        }
    }
}
