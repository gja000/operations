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

/**
 * 探针台账查询接口（采集执行端 / CE）。
 *
 * <p>数据来源：经 gRPC 读取 Go 采集网关的 ProbeQuery 服务，Java 侧不接触 ce_probe 表
 * （AGENTS.md §0.9 跨栈红线：每张业务表只有一个属主，禁止跨栈直连数据库）。</p>
 *
 * <p>权限与数据范围：统一由 {@link ProbeService} 校验，IR-10 要求的"角色权限 + 数据范围"
 * 双条件在此链路已生效，不再只校验权限码。</p>
 */
@RestController
@RequestMapping("/api/v1/ce")
public class ProbeController {

    private final ProbeService probeService;
    private final AuthService authService;

    public ProbeController(ProbeService probeService, AuthService authService) {
        this.probeService = probeService;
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
        return ApiResponse.ok(
                probeService.list(currentUser(userId), pageNo, pageSize, groupName, status, keyword));
    }

    @GetMapping("/probes/stats")
    public ApiResponse<ProbeQueryClient.ProbeStats> stats(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String groupName) {
        return ApiResponse.ok(probeService.stats(currentUser(userId), groupName));
    }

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
