package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.MonitorQueryClient;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.service.MonitorService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/**
 * 监控中心接口（OM 运维管理端，FR-OM-01~05）。
 *
 * <p>指标与视图口径由 Go 采集网关提供（metric_sample 属主在网关），
 * 本控制器只做聚合、数据范围判定与协议转换（IR-10）。</p>
 */
@RestController
@RequestMapping("/api/v1/monitor")
public class MonitorController {

    private final MonitorService monitorService;
    private final AuthService authService;

    public MonitorController(MonitorService monitorService, AuthService authService) {
        this.monitorService = monitorService;
        this.authService = authService;
    }

    /** 监控首页：大盘配置 + 视图口径 + 概览统计（一次请求，避免首屏多次往返） */
    @GetMapping("/overview")
    public ApiResponse<MonitorService.OverviewBundle> overview(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "0") long withinSec) {
        return ApiResponse.ok(monitorService.overview(currentUser(userId), withinSec));
    }

    /** 视图口径（供前端渲染指标选择器与阈值说明） */
    @GetMapping("/views")
    public ApiResponse<List<MonitorQueryClient.ViewDto>> views(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(monitorService.views(currentUser(userId)));
    }

    /** 大盘列表 */
    @GetMapping("/dashboards")
    public ApiResponse<List<MonitorQueryClient.DashboardDto>> dashboards(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(monitorService.dashboards(currentUser(userId)));
    }

    /** 指标曲线（FR-OM-03）：指定 probeId 或 sourceIp 之一即为资产下钻 */
    @GetMapping("/series")
    public ApiResponse<MonitorQueryClient.SeriesDto> series(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam String metric,
            @RequestParam(required = false) String probeId,
            @RequestParam(required = false) String sourceIp,
            @RequestParam(required = false) Long fromTs,
            @RequestParam(required = false) Long toTs,
            @RequestParam(defaultValue = "0") int stepSec,
            @RequestParam(required = false) String agg) {
        return ApiResponse.ok(monitorService.series(currentUser(userId), metric, probeId,
                sourceIp, fromTs, toTs, stepSec, agg));
    }

    /** 各主机最新指标（资产列表与拓扑着色） */
    @GetMapping("/latest")
    public ApiResponse<List<MonitorQueryClient.LatestDto>> latest(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String metrics,
            @RequestParam(defaultValue = "0") long withinSec) {
        List<String> metricList = metrics == null || metrics.isBlank()
                ? List.of()
                : Arrays.stream(metrics.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        return ApiResponse.ok(monitorService.latest(currentUser(userId), metricList, withinSec));
    }

    /** 拓扑视图（FR-OM-04）：节点与依赖取自 CMDB，着色取采集指标 */
    @GetMapping("/topology")
    public ApiResponse<MonitorService.TopologyView> topology(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(monitorService.topology(currentUser(userId)));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
