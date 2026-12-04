package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.ProbeQueryClient;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.service.ProbeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 运维管理端（OM）探针台账接口。
 *
 * <p>归属决策：探针是资产上的采集 Agent，OM 端把探针作为资产域的一部分查看
 * （AGENTS.md §0.8 资产 CMDB：探针发现回写台账、变更前评估影响）。
 * 因此路径挂在 {@code /api/v1/cmdb} 下，与 {@code /assets} 同域，
 * 而不是让 OM 端去调 CE 端路径。</p>
 *
 * <p>ce_probe 属主是 Go 采集网关，全部数据经 gRPC 获取（§0.9）；
 * 权限码与数据范围由 {@link ProbeService} 统一校验（IR-10）。</p>
 */
@RestController
@RequestMapping("/api/v1/cmdb")
public class OmProbeController {

    private final ProbeService probeService;
    private final AuthService authService;

    public OmProbeController(ProbeService probeService, AuthService authService) {
        this.probeService = probeService;
        this.authService = authService;
    }

    /** 探针台账分页列表 */
    @GetMapping("/probes")
    public ApiResponse<ProbeQueryClient.ProbePage> list(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String groupName,
            @RequestParam(defaultValue = "-1") int status,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(
                probeService.list(currentUser(userId), pageNo, pageSize, groupName, status, keyword));
    }

    /** 在线/离线统计，口径与列表一致 */
    @GetMapping("/probes/stats")
    public ApiResponse<ProbeQueryClient.ProbeStats> stats(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String groupName) {
        return ApiResponse.ok(probeService.stats(currentUser(userId), groupName));
    }

    /**
     * 按资产 IP 查询其上的探针，供资产详情抽屉展示"该资产是否已部署探针、是否在线"。
     * 未部署返回空数组，不视为错误。
     */
    @GetMapping("/probes/by-ip")
    public ApiResponse<List<ProbeQueryClient.ProbeDto>> byIp(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam String ip) {
        return ApiResponse.ok(probeService.findByIp(currentUser(userId), ip));
    }

    /** 探针详情 */
    @GetMapping("/probes/{probeId}")
    public ApiResponse<ProbeQueryClient.ProbeDto> detail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String probeId) {
        return ApiResponse.ok(probeService.get(currentUser(userId), probeId));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
