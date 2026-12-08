package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.ProbeQueryClient;
import io.zmonit.cmdb.ce.ProbeQueryClient.ProbeDto;
import io.zmonit.cmdb.ce.ProbeQueryClient.ProbePage;
import io.zmonit.cmdb.ce.ProbeQueryClient.ProbeStats;
import io.zmonit.cmdb.ce.ProbeScopeService;
import io.zmonit.cmdb.common.ApiException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 探针台账查询业务层（OM 资产视图与 CE 采集端共用）。
 *
 * <p>三件事在这里统一，避免两个端各自实现导致口径分叉：</p>
 * <ol>
 *   <li>功能权限校验（IR-10 第一条件）：暂复用 {@code cmdb:view}，权限码细分待 P8；</li>
 *   <li>数据范围换算（IR-10 第二条件）：交由 {@link ProbeScopeService}，下推到网关侧 SQL；</li>
 *   <li>分页上限保护：服务端硬截断，防止超大 pageSize 打满数据库（§0.10）。</li>
 * </ol>
 *
 * <p>数据来源始终是 Go 采集网关的 ProbeQuery gRPC 服务，Java 不直连 {@code ce_probe}
 * （AGENTS.md §0.9 跨栈红线）。</p>
 */
@Service
public class ProbeService {

    /** 单页硬上限，与网关侧 ProbeQueryMaxPageSize 保持同量级 */
    private static final int MAX_PAGE_SIZE = 100;
    private static final String PERMISSION = "cmdb:view";

    private final ProbeQueryClient client;
    private final ProbeScopeService scopeService;

    public ProbeService(ProbeQueryClient client, ProbeScopeService scopeService) {
        this.client = client;
        this.scopeService = scopeService;
    }

    public ProbePage list(CurrentUser user, long pageNo, long pageSize, String groupName,
                          int status, String keyword) {
        requirePermission(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        long safePageNo = Math.max(pageNo, 1);
        long safePageSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        ProbePage page = client.list(safePageNo, safePageSize, groupName, status, keyword,
                scope.restricted(), scope.ips());
        if (!scope.restricted()) {
            return page;
        }
        // 纵深防御：范围条件下推依赖网关已升级（proto 新增字段，旧版本会忽略）。
        // 若网关尚未更新，此处仍会剔除越权条目，避免 IR-10 被静默破坏；
        // 代价是本页条数可能少于 pageSize，且 total 以网关统计为准（升级后即一致）。
        List<ProbeDto> visible = page.list().stream().filter(d -> inScope(scope, d.ip())).toList();
        return new ProbePage(page.total(), page.pageNo(), page.pageSize(), visible);
    }

    public ProbeStats stats(CurrentUser user, String groupName) {
        requirePermission(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        return client.stats(groupName, scope.restricted(), scope.ips());
    }

    /**
     * 探针详情。越权时按"不存在"处理，避免向无权用户泄露探针存在性。
     *
     * <p>已知成本：每次详情都会重新换算一次可见 IP 集合（未加缓存）。
     * 当前资产规模可接受；接入 Redis（基线组件）后应加短期缓存并带版本标记。</p>
     */
    public ProbeDto get(CurrentUser user, String probeId) {
        requirePermission(user);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        ProbeDto dto = client.get(probeId);
        if (!inScope(scope, dto.ip())) {
            throw ApiException.notFound("探针不存在");
        }
        return dto;
    }

    /**
     * 按 IP 查询探针（资产详情抽屉用）：返回该资产上运行的探针。
     * 空列表表示该资产未部署探针，不是错误。
     *
     * <p>网关侧只提供关键字模糊匹配，这里取满一页后做精确 IP 等值过滤，
     * 避免 {@code 10.20.3.1} 命中 {@code 10.20.3.11}。资产与探针的关联键
     * 后续应由探针注册回写 ci_no 替代（FR-CE-03），届时改为精确条件查询。</p>
     */
    public List<ProbeDto> findByIp(CurrentUser user, String ip) {
        requirePermission(user);
        if (ip == null || ip.isBlank()) {
            return List.of();
        }
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        if (!inScope(scope, ip)) {
            // 资产不在授权范围内，其探针同样不可见（IR-10）
            return List.of();
        }
        ProbePage page = client.list(1, MAX_PAGE_SIZE, null, -1, ip, scope.restricted(), scope.ips());
        return page.list().stream().filter(d -> ip.equals(d.ip())).toList();
    }

    private boolean inScope(ProbeScopeService.Scope scope, String ip) {
        if (!scope.restricted()) {
            return true;
        }
        return ip != null && !ip.isBlank() && scope.ips().contains(ip);
    }

    private void requirePermission(CurrentUser user) {
        if (!user.hasPermission(PERMISSION)) {
            throw ApiException.forbidden("缺少权限：" + PERMISSION);
        }
    }
}
