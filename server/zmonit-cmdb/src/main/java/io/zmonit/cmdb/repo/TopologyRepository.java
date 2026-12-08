package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 拓扑快照只读仓储（供 gRPC 导出，ASM-015 / ADR-001）。
 *
 * <p>为什么单独一个仓储而不是复用 {@link AssetRepository}：导出面只暴露抑制判定所需字段
 * （ci_id/ci_no/ip/hostname/ci_type/status 与依赖边），不得把扩展属性、变更记录、
 * 归属组织等 CMDB 明细面一并泄漏给收敛侧。</p>
 *
 * <p>约定（AGENTS.md §0.10）：不使用 SELECT *；分页统一 LIMIT/OFFSET，方言差异集中在本层。</p>
 */
@Repository
public class TopologyRepository {

    private final JdbcTemplate jdbc;

    public TopologyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record NodeRow(long ciId, String ciNo, String ip, String hostname, String ciType, String status) {
    }

    public record EdgeRow(long fromCiId, long toCiId, String relationType) {
    }

    /**
     * 数据水位，用于分页期间的一致性校验。
     *
     * <p>由「最大主键 + 行数」组合而成：满足「快照导出期间数据一变就要求重拉」的目的。
     * 极端情况下（同批删除与新增恰好使主键与行数都不变）可能漏判，此时快照仍可用，
     * 最多是少抑或多抑一条告警，不影响可用性；不为此引入服务端快照会话状态（那会破坏无状态部署）。</p>
     */
    public String watermark() {
        Long ciMax = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM cmdb_ci", Long.class);
        Long ciCount = jdbc.queryForObject("SELECT COUNT(*) FROM cmdb_ci", Long.class);
        Long relMax = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM cmdb_ci_relation", Long.class);
        Long relCount = jdbc.queryForObject("SELECT COUNT(*) FROM cmdb_ci_relation", Long.class);
        return zero(ciMax) + "-" + zero(ciCount) + "-" + zero(relMax) + "-" + zero(relCount);
    }

    public long countNodes() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM cmdb_ci", Long.class);
        return zero(n);
    }

    public long countEdges() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM cmdb_ci_relation", Long.class);
        return zero(n);
    }

    public List<NodeRow> nodes(long offset, int limit) {
        return jdbc.query("""
                SELECT id, ci_no, ip, name, ci_type, status
                  FROM cmdb_ci
                 ORDER BY id
                 LIMIT ? OFFSET ?""",
                (rs, i) -> new NodeRow(
                        rs.getLong("id"),
                        nvl(rs.getString("ci_no")),
                        nvl(rs.getString("ip")),
                        nvl(rs.getString("name")),
                        nvl(rs.getString("ci_type")),
                        nvl(rs.getString("status"))),
                limit, offset);
    }

    public List<EdgeRow> edges(long offset, int limit) {
        return jdbc.query("""
                SELECT from_ci_id, to_ci_id, relation_type
                  FROM cmdb_ci_relation
                 ORDER BY id
                 LIMIT ? OFFSET ?""",
                (rs, i) -> new EdgeRow(
                        rs.getLong("from_ci_id"),
                        rs.getLong("to_ci_id"),
                        nvl(rs.getString("relation_type"))),
                limit, offset);
    }

    private static long zero(Long v) {
        return v == null ? 0L : v;
    }

    private static String nvl(String v) {
        return v == null ? "" : v;
    }
}
