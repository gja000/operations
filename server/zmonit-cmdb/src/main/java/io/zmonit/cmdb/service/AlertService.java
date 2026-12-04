package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.ce.ProbeScopeService;
import io.zmonit.cmdb.common.ApiException;
import org.springframework.stereotype.Service;

/**
 * 告警中心查询业务层（OM 端，FR-OM-06~09 的读取侧）。
 *
 * <p>数据来源：Go 采集网关的 AlertQuery gRPC 服务；alert 表属主在网关侧，
 * Java 不直连（AGENTS.md §0.9）。</p>
 *
 * <p>权限与数据范围（IR-10）：权限码取 {@code alert:view}；
 * 数据范围按「告警来源 IP 落在授权资产范围内」判定，与探针台账共用同一换算口径。</p>
 */
@Service
public class AlertService {

    private static final String PERMISSION_VIEW = "alert:view";
    /** 单页硬上限，与网关侧分页保护同量级 */
    private static final int MAX_PAGE_SIZE = 100;

    private final AlertQueryClient client;
    private final ProbeScopeService scopeService;

    public AlertService(AlertQueryClient client, ProbeScopeService scopeService) {
        this.client = client;
        this.scopeService = scopeService;
    }

    public AlertQueryClient.AlertPage list(CurrentUser user, long pageNo, long pageSize,
                                           int level, int status, String keyword) {
        requirePermission(user, PERMISSION_VIEW);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        long safePageNo = Math.max(pageNo, 1);
        long safePageSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        AlertQueryClient.AlertPage page = client.list(safePageNo, safePageSize, level, status,
                keyword, scope.restricted(), scope.ips());
        if (!scope.restricted()) {
            return page;
        }
        // 纵深防御：范围条件下推依赖网关已升级；未升级时此处仍剔除越权条目（IR-10）
        var visible = page.list().stream().filter(a -> inScope(scope, a.sourceIp())).toList();
        return new AlertQueryClient.AlertPage(page.total(), page.pageNo(), page.pageSize(), visible);
    }

    public AlertQueryClient.AlertDto get(CurrentUser user, String alertNo) {
        requirePermission(user, PERMISSION_VIEW);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        AlertQueryClient.AlertDto dto = client.get(alertNo);
        if (!inScope(scope, dto.sourceIp())) {
            // 越权时按不存在处理，不泄露告警存在性
            throw ApiException.notFound("告警不存在");
        }
        return dto;
    }

    public AlertQueryClient.AlertStats stats(CurrentUser user) {
        requirePermission(user, PERMISSION_VIEW);
        ProbeScopeService.Scope scope = scopeService.resolve(user);
        return client.stats(scope.restricted(), scope.ips());
    }

    private boolean inScope(ProbeScopeService.Scope scope, String ip) {
        if (!scope.restricted()) {
            return true;
        }
        return ip != null && !ip.isBlank() && scope.ips().contains(ip);
    }

    private void requirePermission(CurrentUser user, String code) {
        if (!user.hasPermission(code)) {
            throw ApiException.forbidden("缺少权限：" + code);
        }
    }
}
