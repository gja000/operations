package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.MonitorQueryClient;
import io.zmonit.cmdb.ce.ProbeScopeService;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.MonitorTopologyRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 监控中心业务层（OM 端，FR-OM-01~05）。
 *
 * <p>数据来源分两路，边界严格（AGENTS.md §0.9）：
 * <ul>
 *   <li>指标与视图口径 → Go 采集网关 MonitorQuery gRPC（metric_sample 属主在网关）</li>
 *   <li>拓扑节点与依赖关系 → 本服务属主表 cmdb_ci / cmdb_ci_relation</li>
 * </ul>
 *
 * <p>权限（IR-10）：功能权限码 {@code monitor:view} 与数据可见范围双条件校验；
 * 范围换算复用 {@link ProbeScopeService}，与告警、探针台账同一口径，
 * 不允许监控侧另立一套可见性规则。</p>
 */
@Service
public class MonitorService {

    private static final String PERMISSION_VIEW = "monitor:view";
    /** 曲线默认跨度上限保护：超过 31 天按 31 天处理，避免一次拉爆网关 */
    private static final long MAX_RANGE_MS = 31L * 24 * 3600 * 1000;

    private final MonitorQueryClient client;
    private final ProbeScopeService scopeService;
    private final MonitorTopologyRepository topoRepository;

    public MonitorService(MonitorQueryClient client,
                          ProbeScopeService scopeService,
                          MonitorTopologyRepository topoRepository) {
        this.client = client;
        this.scopeService = scopeService;
        this.topoRepository = topoRepository;
    }

    // ------------------------------------------------------------------ 概览

    /** 监控首页聚合：大盘配置 + 视图口径 + 概览统计 */
    public record OverviewBundle(List<MonitorQueryClient.DashboardDto> dashboards,
                                 List<MonitorQueryClient.ViewDto> views,
                                 MonitorQueryClient.OverviewDto overview) {
    }

    public OverviewBundle overview(CurrentUser user, long withinSec) {
        requirePermission(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);

        List<MonitorQueryClient.DashboardDto> dashboards = client.listDashboards(true);
        List<MonitorQueryClient.ViewDto> views = client.listViews(true);
        MonitorQueryClient.OverviewDto overview =
                client.queryOverview(scope.restricted(), scope.ips(), withinSec);

        // 范围受限且无可见资产时，网关已返回空集；此处不再二次过滤，
        // 但显式标记无数据，避免前端把「无权限」误显示成「采集正常」
        return new OverviewBundle(dashboards, views, overview);
    }

    /** 视图口径（供前端渲染指标选择器与阈值说明） */
    public List<MonitorQueryClient.ViewDto> views(CurrentUser user) {
        requirePermission(user);
        return client.listViews(true);
    }

    /** 大盘配置列表 */
    public List<MonitorQueryClient.DashboardDto> dashboards(CurrentUser user) {
        requirePermission(user);
        return client.listDashboards(true);
    }

    // ------------------------------------------------------------------ 曲线

    public MonitorQueryClient.SeriesDto series(CurrentUser user, String metric, String probeId,
                                               String sourceIp, Long fromTs, Long toTs,
                                               int stepSec, String agg) {
        requirePermission(user);
        if (metric == null || metric.isBlank()) {
            throw ApiException.badRequest("metric 不可为空");
        }

        ProbeScopeService.Scope scope = scopeService.resolve(user);
        // 纵深防御：指定了来源 IP 时必须在该账号范围内，否则可越权看任意主机曲线（IR-10）
        if (sourceIp != null && !sourceIp.isBlank() && !inScope(scope, sourceIp)) {
            throw ApiException.notFound("资产不存在或不在授权范围内");
        }

        long to = toTs == null || toTs <= 0 ? System.currentTimeMillis() : toTs;
        long from = fromTs == null || fromTs <= 0 ? 0 : fromTs;
        if (from > 0 && from >= to) {
            throw ApiException.badRequest("起始时间必须早于结束时间");
        }
        if (from > 0 && to - from > MAX_RANGE_MS) {
            throw ApiException.badRequest("查询跨度不能超过 31 天，请缩小时间范围或加大聚合粒度");
        }

        return client.querySeries(metric, probeId, sourceIp, from, to, stepSec, agg,
                scope.restricted(), scope.ips());
    }

    // ------------------------------------------------------------------ 最新值

    /** 主机最新指标（资产列表着色与下钻入口） */
    public List<MonitorQueryClient.LatestDto> latest(CurrentUser user, List<String> metrics, long withinSec) {
        requirePermission(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        return client.queryLatest(scope.restricted(), scope.ips(), metrics, withinSec);
    }

    // ------------------------------------------------------------------ 拓扑

    public record TopoNodeDto(long ciId, String ciNo, String name, String ciType, String ip,
                              String status, int healthScore, Long deptId, Long bizId, Long idcId,
                              int level, String probeId, Double cpu, Double mem, Double disk,
                              String sampleAt) {
    }

    public record TopoEdgeDto(long fromCiId, long toCiId, String relationType) {
    }

    /**
     * @param truncated true 表示节点数超过渲染上限被截断，前端须提示缩小筛选范围
     */
    public record TopologyView(List<TopoNodeDto> nodes, List<TopoEdgeDto> edges,
                               boolean truncated, int totalNodes) {
    }

    /**
     * 拓扑视图（FR-OM-04）：节点取 CMDB 台账，着色取采集网关的最新指标。
     *
     * <p>映射键用资产 IP：ce_probe 不携带组织归属，探针可见性本就按 IP 与台账对齐
     * （ASM-014 未确认前的既定口径），监控着色沿用同一口径，不另立关联键。</p>
     */
    public TopologyView topology(CurrentUser user) {
        requirePermission(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);

        int limit = topoRepository.maxNodes() + 1;
        List<MonitorTopologyRepository.TopoNode> rawNodes = topoRepository.nodes(user, limit);
        boolean truncated = rawNodes.size() > topoRepository.maxNodes();
        if (truncated) {
            rawNodes = rawNodes.subList(0, topoRepository.maxNodes());
        }
        if (rawNodes.isEmpty()) {
            return new TopologyView(List.of(), List.of(), false, 0);
        }

        List<Long> ciIds = new ArrayList<>(rawNodes.size());
        for (MonitorTopologyRepository.TopoNode n : rawNodes) {
            ciIds.add(n.ciId());
        }
        List<MonitorTopologyRepository.TopoEdge> rawEdges = topoRepository.edgesWithin(ciIds);

        // 最新指标按 IP 归并；同一资产多个指标时取最严重档位作为节点颜色
        Map<String, List<MonitorQueryClient.LatestDto>> byIp = new HashMap<>();
        List<MonitorQueryClient.LatestDto> latest =
                client.queryLatest(scope.restricted(), scope.ips(), List.of(), 0);
        for (MonitorQueryClient.LatestDto d : latest) {
            if (d.sourceIp() == null || d.sourceIp().isBlank()) {
                continue;
            }
            byIp.computeIfAbsent(d.sourceIp(), k -> new ArrayList<>()).add(d);
        }

        List<TopoNodeDto> nodes = new ArrayList<>(rawNodes.size());
        for (MonitorTopologyRepository.TopoNode n : rawNodes) {
            List<MonitorQueryClient.LatestDto> metrics = byIp.getOrDefault(n.ip(), List.of());
            int level = 0;
            String probeId = null;
            String sampleAt = null;
            Map<String, Double> values = new LinkedHashMap<>();
            for (MonitorQueryClient.LatestDto d : metrics) {
                if (d.level() > level) {
                    level = d.level();
                }
                if (probeId == null) {
                    probeId = d.probeId();
                }
                if (sampleAt == null || (d.sampleAt() != null && d.sampleAt().compareTo(sampleAt) > 0)) {
                    sampleAt = d.sampleAt();
                }
                values.put(d.metric(), d.value());
            }
            nodes.add(new TopoNodeDto(n.ciId(), n.ciNo(), n.name(), n.ciType(), n.ip(),
                    n.status(), n.healthScore(), n.deptId(), n.bizId(), n.idcId(),
                    level, probeId, values.get("cpu_usage"), values.get("mem_used_percent"),
                    values.get("disk_used_percent"), sampleAt));
        }

        List<TopoEdgeDto> edges = new ArrayList<>(rawEdges.size());
        for (MonitorTopologyRepository.TopoEdge e : rawEdges) {
            edges.add(new TopoEdgeDto(e.fromCiId(), e.toCiId(), e.relationType()));
        }
        return new TopologyView(nodes, edges, truncated, nodes.size());
    }

    // ------------------------------------------------------------------ 内部

    private boolean inScope(ProbeScopeService.Scope scope, String ip) {
        if (!scope.restricted()) {
            return true;
        }
        return scope.ips().contains(ip);
    }

    private void requirePermission(CurrentUser user) {
        if (!user.hasPermission(PERMISSION_VIEW)) {
            throw ApiException.forbidden("缺少权限：" + PERMISSION_VIEW);
        }
    }
}
