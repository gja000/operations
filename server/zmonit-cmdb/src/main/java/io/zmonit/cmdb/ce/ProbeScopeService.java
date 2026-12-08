package io.zmonit.cmdb.ce;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.repo.AssetRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 把 CMDB 数据可见范围换算为探针台账的查询条件。
 *
 * <p>背景：{@code ce_probe} 不携带组织归属，探针是否可见由它所在资产
 * （{@code cmdb_ci.dept_id/biz_id/idc_id}）决定。该表属主是 Go 采集网关，
 * Java 侧不得直连（AGENTS.md §0.9），因此只能换算成 IP 白名单，
 * 经 gRPC 下推给网关在 SQL 层过滤，保证分页与 total 准确（IR-10）。</p>
 *
 * <p>已知限制：探针与资产靠 IP 关联，DHCP 变更或未登记台账的资产上的探针
 * 会对普通用户不可见。后续应在探针注册时回写 ci_no（FR-CE-03），
 * 把关联关系落到 CMDB 侧，届时改为按 ci_no 下推。</p>
 */
@Component
public class ProbeScopeService {

    /**
     * 数据范围条件。
     *
     * @param restricted true 表示必须按 ips 限定；false 表示不限（超管）
     * @param ips        可见资产 IP 白名单；restricted=true 且为空表示无可见数据
     */
    public record Scope(boolean restricted, List<String> ips) {

        public static Scope unrestricted() {
            return new Scope(false, List.of());
        }

        public static Scope none() {
            return new Scope(true, List.of());
        }
    }

    private final AssetRepository assetRepository;
    private final int maxIps;

    public ProbeScopeService(AssetRepository assetRepository,
                             @Value("${zmonit.cmdb.probe-scope-max-ips:2000}") int maxIps) {
        this.assetRepository = assetRepository;
        this.maxIps = maxIps;
    }

    /**
     * 解析当前账号的探针可见范围。
     *
     * <p>超限时显式失败而非静默截断：截断会让用户以为"只有这些探针"，
     * 静默放行则构成越权（IR-10）。</p>
     */
    public Scope resolve(CurrentUser user) {
        if (user.superAdmin()) {
            return Scope.unrestricted();
        }
        if (!user.hasAnyScope()) {
            // 无任何数据范围：不返回任何探针，与资产列表口径一致
            return Scope.none();
        }
        List<String> ips = assetRepository.visibleIps(user, maxIps + 1);
        if (ips.size() > maxIps) {
            throw ApiException.badRequest(
                    "授权范围包含超过 " + maxIps + " 台资产，探针台账暂不支持按该范围加载，请联系管理员收敛数据范围");
        }
        return new Scope(true, ips);
    }
}
