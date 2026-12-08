package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 拓扑发现回写数据访问（FR-CE-03）。
 *
 * <p>属主：本服务（CMDB）。发现原文在 Go 侧 ce_collect_report，本层只读写
 * {@code cmdb_ci} / {@code cmdb_discovery*} 等本服务属主表（AGENTS.md §0.9）。</p>
 *
 * <p>IR-10 之外的额外保护：自动回写不得覆盖人工维护字段（{@code cmdb_ci.locked_fields}），
 * 该判定在 Service 层完成，本层只提供字段级更新能力。</p>
 */
@Repository
public class DiscoveryRepository {

    private final JdbcTemplate jdbc;

    public DiscoveryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 台账中的资产快照，供比对 */
    public record ExistingCi(long id, String ciNo, String name, String ip, String ciType,
                             String osType, String source, String lockedFields, int version) {
    }

    public Optional<ExistingCi> findByIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT id, ci_no, name, ip, ci_type, os_type, source, locked_fields, version"
                        + " FROM cmdb_ci WHERE ip = ? ORDER BY id ASC LIMIT 1",
                (rs, i) -> new ExistingCi(rs.getLong("id"), rs.getString("ci_no"), rs.getString("name"),
                        rs.getString("ip"), rs.getString("ci_type"), rs.getString("os_type"),
                        rs.getString("source"), rs.getString("locked_fields"), rs.getInt("version")),
                ip).stream().findFirst();
    }

    /**
     * 新增自动发现的资产。
     *
     * <p>ci_no 由调用方生成（AUTO- 前缀 + IP），保证同一发现重复回写时命中唯一键而不是重复建号（IR-09）。</p>
     */
    public long insertDiscovered(String ciNo, String name, String ip, String ciType, String osType,
                                 LocalDateTime seenAt) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO cmdb_ci (ci_no, ci_type, name, ip, os_type, status, source,"
                            + " locked_fields, last_seen_at) VALUES (?,?,?,?,?,'RUNNING','AUTO','',?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, ciNo);
            ps.setString(2, ciType);
            ps.setString(3, name);
            ps.setString(4, ip);
            ps.setString(5, osType);
            ps.setTimestamp(6, Timestamp.valueOf(seenAt));
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    /**
     * 按字段更新（只更新传入的非 null 字段），版本号 +1。
     *
     * <p>逐字段拼接而不是整行覆盖：自动发现只掌握 IP / 主机名 / 系统类型，
     * 整行 UPDATE 会把人工维护的归属、责任人等一并清零。</p>
     */
    public int updateFields(long id, java.util.Map<String, String> fields, LocalDateTime seenAt) {
        if (fields == null || fields.isEmpty()) {
            // 无字段变化时也要推进 last_seen_at，否则疑似下线判定会误报
            return jdbc.update("UPDATE cmdb_ci SET last_seen_at = ? WHERE id = ?",
                    Timestamp.valueOf(seenAt), id);
        }
        StringBuilder set = new StringBuilder();
        List<Object> args = new java.util.ArrayList<>();
        for (var e : fields.entrySet()) {
            if (set.length() > 0) {
                set.append(", ");
            }
            set.append(e.getKey()).append(" = ?");
            args.add(e.getValue());
        }
        set.append(", last_seen_at = ?, version = version + 1");
        args.add(Timestamp.valueOf(seenAt));
        args.add(id);
        return jdbc.update("UPDATE cmdb_ci SET " + set + " WHERE id = ?", args.toArray());
    }

    /** 自动来源且长时间未被发现的资产，用于疑似下线提示（不改状态） */
    public List<ExistingCi> staleAutoAssets(LocalDateTime before, int limit) {
        return jdbc.query("SELECT id, ci_no, name, ip, ci_type, os_type, source, locked_fields, version"
                        + " FROM cmdb_ci WHERE source = 'AUTO' AND last_seen_at IS NOT NULL"
                        + " AND last_seen_at < ? ORDER BY last_seen_at ASC LIMIT ?",
                (rs, i) -> new ExistingCi(rs.getLong("id"), rs.getString("ci_no"), rs.getString("name"),
                        rs.getString("ip"), rs.getString("ci_type"), rs.getString("os_type"),
                        rs.getString("source"), rs.getString("locked_fields"), rs.getInt("version")),
                Timestamp.valueOf(before), limit);
    }

    // ------------------------------------------------------------------ 批次

    public long insertBatch(String batchNo, String sourceTaskId, int totalItems, int created,
                            int updated, int unchanged, int suspect, String errorMessage,
                            LocalDateTime discoveredAt, LocalDateTime appliedAt) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO cmdb_discovery (batch_no, source_task_id, status, total_items,"
                            + " created_count, updated_count, unchanged_count, suspect_count,"
                            + " error_message, discovered_at, applied_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, batchNo);
            ps.setString(2, sourceTaskId == null ? "" : sourceTaskId);
            ps.setString(3, errorMessage != null && !errorMessage.isEmpty() ? "FAILED"
                    : suspect > 0 ? "PARTIAL" : "APPLIED");
            ps.setInt(4, totalItems);
            ps.setInt(5, created);
            ps.setInt(6, updated);
            ps.setInt(7, unchanged);
            ps.setInt(8, suspect);
            ps.setString(9, errorMessage == null ? "" : errorMessage);
            ps.setTimestamp(10, Timestamp.valueOf(discoveredAt));
            ps.setTimestamp(11, Timestamp.valueOf(appliedAt));
            return ps;
        }, kh);
        return kh.getKey() == null ? 0L : kh.getKey().longValue();
    }

    /** 回写完成后补齐批次统计（建批次时总条数未知） */
    public int updateBatchStats(long batchId, int totalItems, int created, int updated,
                                int unchanged, int suspect, String errorMessage) {
        return jdbc.update("UPDATE cmdb_discovery SET total_items = ?, created_count = ?,"
                        + " updated_count = ?, unchanged_count = ?, suspect_count = ?,"
                        + " error_message = ?, status = ? WHERE id = ?",
                totalItems, created, updated, unchanged, suspect,
                errorMessage == null ? "" : errorMessage,
                errorMessage != null && !errorMessage.isEmpty() ? "FAILED"
                        : suspect > 0 ? "PARTIAL" : "APPLIED",
                batchId);
    }

    public void insertItem(long batchId, String ciNo, String ip, String hostname, String ciType,
                           String action, String diffJson, String payloadExcerpt) {
        jdbc.update("INSERT INTO cmdb_discovery_item (batch_id, ci_no, ip, hostname, ci_type,"
                        + " action, diff_json, payload_excerpt) VALUES (?,?,?,?,?,?,?,?)",
                batchId, ciNo == null ? "" : ciNo, ip == null ? "" : ip,
                hostname == null ? "" : hostname, ciType == null ? "" : ciType,
                action, diffJson, payloadExcerpt == null ? "" : payloadExcerpt);
    }

    public record BatchRow(long id, String batchNo, String status, int totalItems, int createdCount,
                           int updatedCount, int unchangedCount, int suspectCount,
                           String errorMessage, LocalDateTime discoveredAt, LocalDateTime appliedAt) {
    }

    public List<BatchRow> listBatches(int limit) {
        return jdbc.query("SELECT id, batch_no, status, total_items, created_count, updated_count,"
                        + " unchanged_count, suspect_count, error_message, discovered_at, applied_at"
                        + " FROM cmdb_discovery ORDER BY applied_at DESC, id DESC LIMIT ?",
                (rs, i) -> new BatchRow(rs.getLong("id"), rs.getString("batch_no"), rs.getString("status"),
                        rs.getInt("total_items"), rs.getInt("created_count"), rs.getInt("updated_count"),
                        rs.getInt("unchanged_count"), rs.getInt("suspect_count"),
                        rs.getString("error_message"),
                        rs.getObject("discovered_at", LocalDateTime.class),
                        rs.getObject("applied_at", LocalDateTime.class)), limit);
    }

    public Optional<BatchRow> findBatch(String batchNo) {
        return jdbc.query("SELECT id, batch_no, status, total_items, created_count, updated_count,"
                        + " unchanged_count, suspect_count, error_message, discovered_at, applied_at"
                        + " FROM cmdb_discovery WHERE batch_no = ?",
                (rs, i) -> new BatchRow(rs.getLong("id"), rs.getString("batch_no"),
                        rs.getString("status"), rs.getInt("total_items"), rs.getInt("created_count"),
                        rs.getInt("updated_count"), rs.getInt("unchanged_count"),
                        rs.getInt("suspect_count"), rs.getString("error_message"),
                        rs.getObject("discovered_at", LocalDateTime.class),
                        rs.getObject("applied_at", LocalDateTime.class)), batchNo)
                .stream().findFirst();
    }

    public record ItemRow(long id, String ciNo, String ip, String hostname, String ciType,
                          String action, String diffJson, String payloadExcerpt) {
    }

    public List<ItemRow> listItems(long batchId) {
        return jdbc.query("SELECT id, ci_no, ip, hostname, ci_type, action, diff_json, payload_excerpt"
                        + " FROM cmdb_discovery_item WHERE batch_id = ? ORDER BY id ASC",
                (rs, i) -> new ItemRow(rs.getLong("id"), rs.getString("ci_no"), rs.getString("ip"),
                        rs.getString("hostname"), rs.getString("ci_type"), rs.getString("action"),
                        rs.getString("diff_json"), rs.getString("payload_excerpt")), batchId);
    }
}
