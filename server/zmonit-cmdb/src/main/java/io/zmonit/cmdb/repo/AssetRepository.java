package io.zmonit.cmdb.repo;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.dto.Dtos.AssetView;
import io.zmonit.cmdb.dto.Dtos.ChangeView;
import io.zmonit.cmdb.dto.Dtos.OptionView;
import io.zmonit.cmdb.dto.Dtos.RelationView;
import io.zmonit.cmdb.dto.Dtos.VersionView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * CMDB 数据访问层。
 *
 * <p>约定（AGENTS.md §0.10）：不用 SELECT *；核心查询只用 ANSI SQL 交集语法，
 * 方言差异（分页）集中在本层处理，便于后续按 ASM-009 结论扩展多库。</p>
 */
@Repository
public class AssetRepository {

    private static final String BASE_SELECT = """
            SELECT c.id, c.ci_no, c.ci_type, c.name, c.model, c.ip, c.sn, c.os_type,
                   c.dept_id, d.name AS dept_name,
                   c.biz_id, b.name AS biz_name,
                   c.idc_id, i.name AS idc_name,
                   c.owner_user_id, u.display_name AS owner_name,
                   c.level, c.status, c.health_score, c.source, c.locked_fields, c.version, c.updated_at
              FROM cmdb_ci c
              LEFT JOIN org_department d ON d.id = c.dept_id
              LEFT JOIN cmdb_biz b ON b.id = c.biz_id
              LEFT JOIN cmdb_idc i ON i.id = c.idc_id
              LEFT JOIN sys_user u ON u.id = c.owner_user_id
            """;

    private static final RowMapper<AssetView> ASSET_MAPPER = (rs, rowNum) -> new AssetView(
            rs.getLong("id"),
            rs.getString("ci_no"),
            rs.getString("ci_type"),
            rs.getString("name"),
            rs.getString("model"),
            rs.getString("ip"),
            rs.getString("sn"),
            rs.getString("os_type"),
            (Long) rs.getObject("dept_id", Long.class),
            rs.getString("dept_name"),
            (Long) rs.getObject("biz_id", Long.class),
            rs.getString("biz_name"),
            (Long) rs.getObject("idc_id", Long.class),
            rs.getString("idc_name"),
            (Long) rs.getObject("owner_user_id", Long.class),
            rs.getString("owner_name"),
            rs.getObject("level", Integer.class),
            rs.getString("status"),
            rs.getObject("health_score", Integer.class),
            rs.getString("source"),
            rs.getString("locked_fields"),
            rs.getObject("version", Integer.class),
            // 直接取 LocalDateTime，避免 getTimestamp 按 JVM 默认时区二次换算（§0.10 时间统一 UTC 存取）
            rs.getObject("updated_at", java.time.LocalDateTime.class));

    private final JdbcTemplate jdbc;

    public AssetRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Query(String ciType, String status, Long deptId, Long idcId, Long bizId,
                        String keyword, int pageNo, int pageSize) {
    }

    public long count(Query q, CurrentUser user) {
        Params params = buildParams(q, user);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM cmdb_ci c WHERE " + params.where,
                Long.class, params.args.toArray());
        return total == null ? 0 : total;
    }

    public List<AssetView> page(Query q, CurrentUser user) {
        Params params = buildParams(q, user);
        List<Object> args = new ArrayList<>(params.args);
        args.add(q.pageSize());
        args.add((q.pageNo() - 1) * q.pageSize());
        return jdbc.query(BASE_SELECT + " WHERE " + params.where + " ORDER BY c.id DESC LIMIT ? OFFSET ?",
                ASSET_MAPPER, args.toArray());
    }

    public Optional<AssetView> findByCiNo(String ciNo) {
        List<AssetView> list = jdbc.query(BASE_SELECT + " WHERE c.ci_no = ?", ASSET_MAPPER, ciNo);
        return list.stream().findFirst();
    }

    public long insert(io.zmonit.cmdb.dto.Dtos.AssetUpsertRequest r) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO cmdb_ci (ci_no, ci_type, name, model, ip, sn, os_type, dept_id, biz_id, idc_id,
                                         owner_user_id, level, status, health_score, source, locked_fields, version)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1)""", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, r.ciNo());
            ps.setString(2, r.ciType());
            ps.setString(3, r.name());
            ps.setString(4, nvl(r.model()));
            ps.setString(5, nvl(r.ip()));
            ps.setString(6, nvl(r.sn()));
            ps.setString(7, nvl(r.osType()));
            ps.setObject(8, r.deptId());
            ps.setObject(9, r.bizId());
            ps.setObject(10, r.idcId());
            ps.setObject(11, r.ownerUserId());
            ps.setObject(12, r.level() == null ? 3 : r.level());
            ps.setString(13, r.status() == null ? "RUNNING" : r.status());
            ps.setObject(14, r.healthScore() == null ? 100 : r.healthScore());
            ps.setString(15, r.source() == null ? "MANUAL" : r.source());
            ps.setString(16, nvl(r.lockedFields()));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0 : key.longValue();
    }

    public int update(long id, io.zmonit.cmdb.dto.Dtos.AssetUpsertRequest r, int expectedVersion) {
        return jdbc.update("""
                UPDATE cmdb_ci
                   SET ci_type = ?, name = ?, model = ?, ip = ?, sn = ?, os_type = ?,
                       dept_id = ?, biz_id = ?, idc_id = ?, owner_user_id = ?,
                       level = ?, status = ?, health_score = ?, source = ?, locked_fields = ?,
                       version = version + 1
                 WHERE id = ? AND version = ?""",
                r.ciType(), r.name(), nvl(r.model()), nvl(r.ip()), nvl(r.sn()), nvl(r.osType()),
                r.deptId(), r.bizId(), r.idcId(), r.ownerUserId(),
                r.level() == null ? 3 : r.level(), r.status() == null ? "RUNNING" : r.status(),
                r.healthScore() == null ? 100 : r.healthScore(),
                r.source() == null ? "MANUAL" : r.source(), nvl(r.lockedFields()),
                id, expectedVersion);
    }

    public int deleteById(long id) {
        jdbc.update("DELETE FROM cmdb_ci_attr WHERE ci_id = ?", id);
        jdbc.update("DELETE FROM cmdb_ci_relation WHERE from_ci_id = ? OR to_ci_id = ?", id, id);
        return jdbc.update("DELETE FROM cmdb_ci WHERE id = ?", id);
    }

    public void insertChange(long ciId, String changeType, String beforeJson, String afterJson,
                             long operatorUserId, String remark) {
        jdbc.update("""
                INSERT INTO cmdb_ci_change (ci_id, change_type, before_json, after_json, operator_user_id, remark)
                VALUES (?,?,?,?,?,?)""",
                ciId, changeType, beforeJson, afterJson, operatorUserId, remark);
    }

    public void insertVersion(long ciId, int version, String snapshotJson, long operatorUserId) {
        jdbc.update("INSERT INTO cmdb_ci_version (ci_id, version, snapshot_json, operator_user_id) VALUES (?,?,?,?)",
                ciId, version, snapshotJson, operatorUserId);
    }

    /** 变更记录（去重后按时间倒序）：FR-OM-20「变更可追溯」的读取侧 */
    public List<ChangeView> changes(long ciId, int limit) {
        return jdbc.query("""
                SELECT id, change_type, before_json, after_json, operator_user_id, ticket_id, remark, created_at
                  FROM cmdb_ci_change WHERE ci_id = ? ORDER BY id DESC LIMIT ?""",
                (rs, i) -> new ChangeView(rs.getLong("id"), rs.getString("change_type"),
                        rs.getString("before_json"), rs.getString("after_json"),
                        rs.getLong("operator_user_id"), rs.getLong("ticket_id"),
                        rs.getString("remark"),
                        rs.getObject("created_at", LocalDateTime.class)),
                ciId, limit);
    }

    /** 版本快照（新版本在前）：与 cmdb_ci.version 对应，用于回查任意历史形态 */
    public List<VersionView> versions(long ciId, int limit) {
        return jdbc.query("""
                SELECT version, snapshot_json, operator_user_id, created_at
                  FROM cmdb_ci_version WHERE ci_id = ? ORDER BY version DESC LIMIT ?""",
                (rs, i) -> new VersionView(rs.getInt("version"), rs.getString("snapshot_json"),
                        rs.getLong("operator_user_id"),
                        rs.getObject("created_at", LocalDateTime.class)),
                ciId, limit);
    }

    public List<RelationView> forwardRelations(long ciId) {
        return jdbc.query("""
                SELECT t.ci_no, t.name, t.ci_type, t.status, r.relation_type
                  FROM cmdb_ci_relation r JOIN cmdb_ci t ON t.id = r.to_ci_id
                 WHERE r.from_ci_id = ? ORDER BY t.ci_type, t.ci_no""",
                (rs, i) -> new RelationView(rs.getString("ci_no"), rs.getString("name"),
                        rs.getString("ci_type"), rs.getString("status"), rs.getString("relation_type")),
                ciId);
    }

    public List<RelationView> reverseRelations(long ciId) {
        return jdbc.query("""
                SELECT f.ci_no, f.name, f.ci_type, f.status, r.relation_type
                  FROM cmdb_ci_relation r JOIN cmdb_ci f ON f.id = r.from_ci_id
                 WHERE r.to_ci_id = ? ORDER BY f.ci_type, f.ci_no""",
                (rs, i) -> new RelationView(rs.getString("ci_no"), rs.getString("name"),
                        rs.getString("ci_type"), rs.getString("status"), rs.getString("relation_type")),
                ciId);
    }

    public List<OptionView> departments() {
        return jdbc.query("SELECT id, code, name FROM org_department WHERE status = 1 ORDER BY id",
                (rs, i) -> new OptionView(rs.getLong("id"), rs.getString("code"), rs.getString("name")));
    }

    public List<OptionView> idcs() {
        return jdbc.query("SELECT id, code, name FROM cmdb_idc WHERE status = 1 ORDER BY id",
                (rs, i) -> new OptionView(rs.getLong("id"), rs.getString("code"), rs.getString("name")));
    }

    public List<OptionView> bizs() {
        return jdbc.query("SELECT id, code, name FROM cmdb_biz WHERE status = 1 ORDER BY id",
                (rs, i) -> new OptionView(rs.getLong("id"), rs.getString("code"), rs.getString("name")));
    }

    public Integer currentVersion(long ciId) {
        return jdbc.queryForObject("SELECT version FROM cmdb_ci WHERE id = ?", Integer.class, ciId);
    }

    public Timestamp now() {
        return Timestamp.valueOf(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
    }

    private record Params(String where, List<Object> args) {
    }

    /** 组装过滤条件；数据范围以 OR 并入（授权范围内的任一维度可见）。 */
    private Params buildParams(Query q, CurrentUser user) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();

        if (q.ciType() != null && !q.ciType().isBlank()) {
            where.append(" AND c.ci_type = ?");
            args.add(q.ciType());
        }
        if (q.status() != null && !q.status().isBlank()) {
            where.append(" AND c.status = ?");
            args.add(q.status());
        }
        if (q.deptId() != null) {
            where.append(" AND c.dept_id = ?");
            args.add(q.deptId());
        }
        if (q.idcId() != null) {
            where.append(" AND c.idc_id = ?");
            args.add(q.idcId());
        }
        if (q.bizId() != null) {
            where.append(" AND c.biz_id = ?");
            args.add(q.bizId());
        }
        if (q.keyword() != null && !q.keyword().isBlank()) {
            where.append(" AND (c.name LIKE ? OR c.ci_no LIKE ? OR c.ip LIKE ?)");
            String like = "%" + q.keyword().trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }

        if (!user.superAdmin()) {
            appendScope(where, args, user);
        }
        return new Params(where.toString(), args);
    }

    /**
     * 数据范围条件（IR-10）：授权范围内任一维度命中即可见，以 OR 并入。
     * 无任何范围时置 {@code 1=0}，禁止默认放行。
     *
     * <p>抽成独立方法供列表、单条、探针可见性换算与监控拓扑视图共用，
     * 避免多处口径分叉（包级可见，同包 Repository 复用）。</p>
     */
    static void appendScope(StringBuilder where, List<Object> args, CurrentUser user) {
        List<String> parts = new ArrayList<>();
        if (!user.scopeDeptIds().isEmpty()) {
            parts.add("c.dept_id IN (" + placeholders(user.scopeDeptIds().size()) + ")");
            args.addAll(user.scopeDeptIds());
        }
        if (!user.scopeBizIds().isEmpty()) {
            parts.add("c.biz_id IN (" + placeholders(user.scopeBizIds().size()) + ")");
            args.addAll(user.scopeBizIds());
        }
        if (!user.scopeIdcIds().isEmpty()) {
            parts.add("c.idc_id IN (" + placeholders(user.scopeIdcIds().size()) + ")");
            args.addAll(user.scopeIdcIds());
        }
        if (parts.isEmpty()) {
            where.append(" AND 1=0");
        } else {
            where.append(" AND (").append(String.join(" OR ", parts)).append(")");
        }
    }

    /** 资产归属摘要，供告警成单时冗余数据范围字段（IR-10） */
    public record AssetRef(String ciNo, String name, Long deptId, Long bizId, Long idcId) {
    }

    /**
     * 按 IP 查资产归属。
     *
     * <p>告警来自探针，只带 IP 与 probe_id，成单需要资产的 ci_no 与组织归属；
     * 该映射由本服务（CMDB 属主）提供，采集网关不感知台账结构。</p>
     */
    public Optional<AssetRef> findByIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return Optional.empty();
        }
        List<AssetRef> list = jdbc.query("""
                        SELECT c.ci_no, c.name, c.dept_id, c.biz_id, c.idc_id
                          FROM cmdb_ci c
                         WHERE c.ip = ?
                         ORDER BY c.id ASC
                         LIMIT 1""",
                (rs, i) -> new AssetRef(
                        rs.getString("ci_no"),
                        rs.getString("name"),
                        rs.getObject("dept_id", Long.class),
                        rs.getObject("biz_id", Long.class),
                        rs.getObject("idc_id", Long.class)),
                ip);
        return list.stream().findFirst();
    }

    /**
     * 授权范围内可承载探针的资产 IP（去重、排除空 IP）。
     *
     * <p>用途：ce_probe 表属主是 Go 采集网关（AGENTS.md §0.9），Java 不得直连；
     * 只能把 CMDB 数据范围换算成 IP 白名单，经 gRPC 下推到网关侧做 SQL 过滤（IR-10）。
     * 这里只读本服务属主表 cmdb_ci，不产生跨栈数据访问。</p>
     *
     * @param limit 返回上限；调用方传 {@code max+1} 以判断是否超限
     */
    public List<String> visibleIps(CurrentUser user, int limit) {
        StringBuilder where = new StringBuilder("c.ip <> ''");
        List<Object> args = new ArrayList<>();
        if (!user.superAdmin()) {
            appendScope(where, args, user);
        }
        args.add(limit);
        // LIMIT 属方言差异，统一收敛在本层（§0.11 ⑧），当前按 ASM-009 未定前的 MySQL 实现
        return jdbc.queryForList(
                "SELECT DISTINCT c.ip FROM cmdb_ci c WHERE " + where + " ORDER BY c.ip LIMIT ?",
                String.class, args.toArray());
    }

    private static String placeholders(int size) {
        return String.join(",", java.util.Collections.nCopies(size, "?"));
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }
}
