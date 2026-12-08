package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 审计日志数据访问（IR-05）。
 *
 * <p>只提供 INSERT 与 SELECT：任何物理删除入口都属于违反 IR-05，
 * 归档通过分区迁移在库侧完成，应用层不得出现 DELETE/UPDATE 语句。</p>
 */
@Repository
public class AuditRepository {

    private final JdbcTemplate jdbc;

    public AuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record AuditRow(long id, long actorId, String actorName, String action,
                           String targetType, String targetId, String detail, String result,
                           String terminal, LocalDateTime createdAt) {
    }

    /**
     * 写入一条审计并返回主键。
     *
     * <p>返回 id 是为了让检索副本增量同步有稳定业务键：ES 文档 ID 直接用该 id，
     * 消息重投时按同一 ID 覆盖写，天然幂等（§0.10「文档 ID 用业务唯一键」）。</p>
     */
    public long insert(long actorId, String actorName, String action, String targetType,
                       String targetId, String detail, String result, String terminal,
                       LocalDateTime at) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO sys_audit_log
                        (actor_id, actor_name, action, target_type, target_id, detail, result, terminal, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, actorId);
            ps.setString(2, actorName == null ? "" : actorName);
            ps.setString(3, action);
            ps.setString(4, targetType == null ? "" : targetType);
            ps.setString(5, targetId == null ? "" : targetId);
            ps.setString(6, detail == null ? "" : detail);
            ps.setString(7, result);
            ps.setString(8, terminal == null ? "" : terminal);
            ps.setObject(9, at);
            return ps;
        }, keys);
        Number key = keys.getKey();
        return key == null ? 0L : key.longValue();
    }

    /** 按主键取单条，供增量同步按事件里的 id 回查主存（主存是唯一真源，IR-05） */
    public Optional<AuditRow> findById(long id) {
        List<AuditRow> rows = jdbc.query(
                "SELECT id, actor_id, actor_name, action, target_type, target_id, detail, result,"
                        + " terminal, created_at FROM sys_audit_log WHERE id = ?",
                (rs, i) -> new AuditRow(
                        rs.getLong("id"), rs.getLong("actor_id"), rs.getString("actor_name"),
                        rs.getString("action"), rs.getString("target_type"),
                        rs.getString("target_id"), rs.getString("detail"),
                        rs.getString("result"), rs.getString("terminal"),
                        rs.getObject("created_at", LocalDateTime.class)),
                id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** 查询条件：action 前缀 / 操作人 / 时间范围；null 表示不过滤 */
    public record Query(String action, Long actorId, LocalDateTime from, LocalDateTime to,
                        long pageNo, long pageSize) {
    }

    public record Page(List<AuditRow> items, long total) {
    }

    /** 主存总条数（只读 COUNT，用于检索副本重建后的条数对账） */
    public long countAll() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM sys_audit_log", Long.class);
        return n == null ? 0 : n;
    }

    /**
     * 按主键键集分页扫描（供 Elasticsearch 全量回灌使用）。
     *
     * <p>用 id &gt; afterId 而不是 OFFSET：审计表只增不减，条数会到百万级，
     * 大 offset 翻页会越翻越慢（§0.10「深翻页用键集分页」）。</p>
     */
    public List<AuditRow> scanAfter(long afterId, int limit) {
        return jdbc.query(
                "SELECT id, actor_id, actor_name, action, target_type, target_id, detail, result,"
                        + " terminal, created_at FROM sys_audit_log WHERE id > ?"
                        + " ORDER BY id ASC LIMIT ?",
                (rs, i) -> new AuditRow(
                        rs.getLong("id"), rs.getLong("actor_id"), rs.getString("actor_name"),
                        rs.getString("action"), rs.getString("target_type"),
                        rs.getString("target_id"), rs.getString("detail"),
                        rs.getString("result"), rs.getString("terminal"),
                        rs.getObject("created_at", LocalDateTime.class)),
                afterId, limit);
    }

    public Page page(Query q) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (q.action() != null && !q.action().isBlank()) {
            where.append(" AND action = ?");
            args.add(q.action().trim());
        }
        if (q.actorId() != null) {
            where.append(" AND actor_id = ?");
            args.add(q.actorId());
        }
        if (q.from() != null) {
            where.append(" AND created_at >= ?");
            args.add(q.from());
        }
        if (q.to() != null) {
            where.append(" AND created_at < ?");
            args.add(q.to());
        }

        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_audit_log WHERE " + where, Long.class, args.toArray());

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(q.pageSize());
        pageArgs.add((q.pageNo() - 1) * q.pageSize());
        // 动态条件拼接统一用普通字符串：文本块会在拼接处吞掉/错位空白，曾导致 ORDER BY 被破坏
        List<AuditRow> items = jdbc.query(
                "SELECT id, actor_id, actor_name, action, target_type, target_id, detail, result,"
                        + " terminal, created_at FROM sys_audit_log WHERE " + where
                        + " ORDER BY id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new AuditRow(
                        rs.getLong("id"), rs.getLong("actor_id"), rs.getString("actor_name"),
                        rs.getString("action"), rs.getString("target_type"),
                        rs.getString("target_id"), rs.getString("detail"),
                        rs.getString("result"), rs.getString("terminal"),
                        rs.getObject("created_at", LocalDateTime.class)),
                pageArgs.toArray());

        return new Page(items, total == null ? 0 : total);
    }
}
