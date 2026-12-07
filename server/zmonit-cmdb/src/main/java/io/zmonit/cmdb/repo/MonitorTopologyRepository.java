package io.zmonit.cmdb.repo;

import io.zmonit.cmdb.auth.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 监控拓扑视图的数据访问（FR-OM-04）。
 *
 * <p>需求 §0.8：拓扑取自 CMDB 依赖关系，不复用指标表自造拓扑。
 * 本仓库只读本服务属主表 {@code cmdb_ci} 与 {@code cmdb_ci_relation}，
 * 不产生跨栈数据访问（AGENTS.md §0.9）。</p>
 *
 * <p>数据范围（IR-10）：节点按 {@link AssetRepository#appendScope} 同一口径过滤；
 * 边只保留两端都在可见节点集内的，避免通过关系泄露不可见资产的存在性。</p>
 */
@Repository
public class MonitorTopologyRepository {

    /** 拓扑图节点上限，防止大范围账号一次性拉全量导致页面超时（§8.1 ≤2 秒） */
    private static final int MAX_NODES = 800;

    private final JdbcTemplate jdbc;

    public MonitorTopologyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 拓扑节点：只含渲染必需字段 */
    public record TopoNode(long ciId, String ciNo, String name, String ciType, String ip,
                           String status, int healthScore, Long deptId, Long bizId, Long idcId) {
    }

    /** 拓扑边：正向表示 from 依赖 to */
    public record TopoEdge(long fromCiId, long toCiId, String relationType) {
    }

    /**
     * 查询当前账号可见范围内的资产节点。
     *
     * @param limit 上限；调用方传 {@code MAX_NODES+1} 以判断是否被截断
     */
    public List<TopoNode> nodes(CurrentUser user, int limit) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> args = new ArrayList<>();
        if (!user.superAdmin()) {
            AssetRepository.appendScope(where, args, user);
        }
        args.add(limit);

        // LIMIT 属方言差异，统一收敛在 Repository 层（§0.11 ⑧，ASM-009 未定前按 MySQL）
        return jdbc.query(
                "SELECT c.id, c.ci_no, c.name, c.ci_type, c.ip, c.status, c.health_score,"
                        + " c.dept_id, c.biz_id, c.idc_id"
                        + " FROM cmdb_ci c WHERE " + where
                        + " ORDER BY c.ci_type ASC, c.id ASC LIMIT ?",
                (rs, i) -> new TopoNode(
                        rs.getLong("id"),
                        rs.getString("ci_no"),
                        rs.getString("name"),
                        rs.getString("ci_type"),
                        rs.getString("ip"),
                        rs.getString("status"),
                        rs.getInt("health_score"),
                        rs.getObject("dept_id", Long.class),
                        rs.getObject("biz_id", Long.class),
                        rs.getObject("idc_id", Long.class)),
                args.toArray());
    }

    /**
     * 查询两端都属于给定节点集的关系边。
     *
     * <p>用节点集反查而不是对关系表两次套数据范围：后者会让 SQL 出现两个同名别名，
     * 也会放大范围条件的组合复杂度；先定节点集再收敛边，口径更清楚。</p>
     */
    public List<TopoEdge> edgesWithin(List<Long> ciIds) {
        if (ciIds == null || ciIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(ciIds.size(), "?"));

        List<Object> args = new ArrayList<>(ciIds.size() * 2);
        args.addAll(ciIds);
        args.addAll(ciIds);

        return jdbc.query(
                "SELECT r.from_ci_id, r.to_ci_id, r.relation_type"
                        + " FROM cmdb_ci_relation r"
                        + " WHERE r.from_ci_id IN (" + placeholders + ")"
                        + "   AND r.to_ci_id IN (" + placeholders + ")",
                (rs, i) -> new TopoEdge(
                        rs.getLong("from_ci_id"),
                        rs.getLong("to_ci_id"),
                        rs.getString("relation_type")),
                args.toArray());
    }

    /** 节点上限，供 Service 判定截断 */
    public int maxNodes() {
        return MAX_NODES;
    }
}
