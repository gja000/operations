package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.ProbeQueryClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 探针台账查询接口（采集执行端 / CE）。
 *
 * <p>数据来源：经 gRPC 读取 Go 采集网关的 ProbeQuery 服务，Java 侧不接触 ce_probe 表
 * （AGENTS.md §0.9 跨栈红线：每张业务表只有一个属主，禁止跨栈直连数据库）。</p>
 *
 * <p>权限：暂复用 {@code cmdb:view}（探针与资产同属运维可见域）。权限码细分待 P8
 * 权限体系完善后调整为 {@code probe:view}，已登记在 ASM-013 相关说明中。</p>
 */
@RestController
@RequestMapping("/api/v1/ce")
public class ProbeController {

    private static final int MAX_PAGE_SIZE = 100;
    private static final String PERMISSION = "cmdb:view";

    private final ProbeQueryClient probeQueryClient;
    private final AuthService authService;

    public ProbeController(ProbeQueryClient probeQueryClient, AuthService authService) {
        this.probeQueryClient = probeQueryClient;
        this.authService = authService;
    }

    @GetMapping("/probes")
    public ApiResponse<ProbeQueryClient.ProbePage> list(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String groupName,
            @RequestParam(defaultValue = "-1") int status,
            @RequestParam(required = false) String keyword) {
        requirePermission(currentUser(userId), PERMISSION);

        long safePageNo = Math.max(pageNo, 1);
        long safePageSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        return ApiResponse.ok(
                probeQueryClient.list(safePageNo, safePageSize, groupName, status, keyword));
    }

    @GetMapping("/probes/stats")
    public ApiResponse<ProbeQueryClient.ProbeStats> stats(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String groupName) {
        requirePermission(currentUser(userId), PERMISSION);
        return ApiResponse.ok(probeQueryClient.stats(groupName));
    }

    @GetMapping("/probes/{probeId}")
    public ApiResponse<ProbeQueryClient.ProbeDto> detail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String probeId) {
        requirePermission(currentUser(userId), PERMISSION);
        return ApiResponse.ok(probeQueryClient.get(probeId));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }

    private void requirePermission(CurrentUser user, String code) {
        if (!user.hasPermission(code)) {
            throw ApiException.forbidden("缺少权限：" + code);
        }
    }
}
