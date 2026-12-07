package io.zmonit.cmdb.ce;

import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.zmonit.api.ce.v1.Dashboard;
import io.zmonit.api.ce.v1.HostMetric;
import io.zmonit.api.ce.v1.ListDashboardsRequest;
import io.zmonit.api.ce.v1.ListDashboardsResponse;
import io.zmonit.api.ce.v1.ListViewsRequest;
import io.zmonit.api.ce.v1.ListViewsResponse;
import io.zmonit.api.ce.v1.MonitorQueryGrpc;
import io.zmonit.api.ce.v1.MonitorView;
import io.zmonit.api.ce.v1.QueryLatestRequest;
import io.zmonit.api.ce.v1.QueryLatestResponse;
import io.zmonit.api.ce.v1.QueryOverviewRequest;
import io.zmonit.api.ce.v1.QueryOverviewResponse;
import io.zmonit.api.ce.v1.QuerySeriesRequest;
import io.zmonit.api.ce.v1.QuerySeriesResponse;
import io.zmonit.api.ce.v1.SeriesPoint;
import io.zmonit.api.ce.v1.ViewStat;
import io.zmonit.cmdb.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 监控查询客户端（调用 Go 采集网关的 MonitorQuery 服务）。
 *
 * <p>边界（AGENTS.md §0.9）：metric_sample / monitor_view / monitor_dashboard 属主是
 * Go 采集网关，Java 侧「监控观测」只经 gRPC 只读，禁止直连上述表。</p>
 *
 * <p>权限边界：本客户端不做权限判定，只把数据范围条件（IP 白名单）下推到网关侧 SQL，
 * 保证分页与统计口径准确（IR-10）。判定在 {@code MonitorService} 完成。</p>
 */
@Component
public class MonitorQueryClient {

    private final MonitorQueryGrpc.MonitorQueryBlockingStub stub;
    private final long timeoutMs;

    public MonitorQueryClient(ManagedChannel channel,
                              @Value("${zmonit.ce.timeout-ms:3000}") long timeoutMs) {
        this.stub = MonitorQueryGrpc.newBlockingStub(channel);
        this.timeoutMs = timeoutMs;
    }

    /** 视图口径；阈值用 hasWarn/hasCrit 区分「未配置」与「配置为 0」 */
    public record ViewDto(String viewCode, String viewName, String metric, String unit, String agg,
                          Double warnThreshold, Double critThreshold, boolean hasWarn, boolean hasCrit,
                          boolean higherIsWorse, int sortNo, String description) {
    }

    public record DashboardDto(String dashCode, String dashName, List<String> viewCodes,
                               boolean isDefault, String remark) {
    }

    public record PointDto(String ts, double value, int level) {
    }

    public record SeriesDto(String metric, String unit, List<PointDto> points, long truncated) {
    }

    public record LatestDto(String probeId, String sourceIp, String hostname, String ciNo,
                            String metric, String unit, double value, String sampleAt, int level) {
    }

    public record ViewStatDto(String viewCode, String viewName, String metric, String unit,
                              double avgValue, double maxValue, double minValue,
                              long hostCount, long warnCount, long critCount, String updatedAt) {
    }

    public record OverviewDto(List<ViewStatDto> list, long totalHosts, boolean hasData,
                              String dataFrom) {
    }

    public List<ViewDto> listViews(boolean enabledOnly) {
        try {
            ListViewsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .listViews(ListViewsRequest.newBuilder().setEnabledOnly(enabledOnly).build());
            return response.getListList().stream().map(MonitorQueryClient::toViewDto).toList();
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询监控视图");
        }
    }

    public List<DashboardDto> listDashboards(boolean enabledOnly) {
        try {
            ListDashboardsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .listDashboards(ListDashboardsRequest.newBuilder().setEnabledOnly(enabledOnly).build());
            return response.getListList().stream().map(MonitorQueryClient::toDashboardDto).toList();
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询监控大盘");
        }
    }

    public SeriesDto querySeries(String metric, String probeId, String sourceIp,
                                 long fromTs, long toTs, int stepSec, String agg,
                                 boolean scopeRestricted, List<String> scopeIps) {
        QuerySeriesRequest.Builder builder = QuerySeriesRequest.newBuilder()
                .setMetric(metric == null ? "" : metric)
                .setProbeId(probeId == null ? "" : probeId)
                .setSourceIp(sourceIp == null ? "" : sourceIp)
                .setFromTs(fromTs)
                .setToTs(toTs)
                .setStepSec(stepSec)
                .setAgg(agg == null ? "" : agg)
                .setScopeRestricted(scopeRestricted)
                .addAllScopeIps(scopeIps == null ? List.of() : scopeIps);
        try {
            QuerySeriesResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .querySeries(builder.build());
            List<PointDto> points = response.getPointsList().stream()
                    .map(MonitorQueryClient::toPointDto).toList();
            return new SeriesDto(response.getMetric(), response.getUnit(), points, response.getTruncated());
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询指标曲线");
        }
    }

    public List<LatestDto> queryLatest(boolean scopeRestricted, List<String> scopeIps,
                                       List<String> metrics, long withinSec) {
        try {
            QueryLatestResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .queryLatest(QueryLatestRequest.newBuilder()
                            .setScopeRestricted(scopeRestricted)
                            .addAllScopeIps(scopeIps == null ? List.of() : scopeIps)
                            .addAllMetrics(metrics == null ? List.of() : metrics)
                            .setWithinSec(withinSec)
                            .build());
            return response.getListList().stream().map(MonitorQueryClient::toLatestDto).toList();
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询最新指标");
        }
    }

    public OverviewDto queryOverview(boolean scopeRestricted, List<String> scopeIps, long withinSec) {
        try {
            QueryOverviewResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .queryOverview(QueryOverviewRequest.newBuilder()
                            .setScopeRestricted(scopeRestricted)
                            .addAllScopeIps(scopeIps == null ? List.of() : scopeIps)
                            .setWithinSec(withinSec)
                            .build());
            List<ViewStatDto> list = response.getListList().stream()
                    .map(MonitorQueryClient::toViewStatDto).toList();
            return new OverviewDto(list, response.getTotalHosts(), response.getHasData(),
                    toIso(response.getDataFrom()));
        } catch (StatusRuntimeException e) {
            throw translate(e, "统计大盘概览");
        }
    }

    // ------------------------------------------------------------------ 转换

    private static ViewDto toViewDto(MonitorView v) {
        return new ViewDto(
                v.getViewCode(), v.getViewName(), v.getMetric(), v.getUnit(), v.getAgg(),
                v.getHasWarn() ? v.getWarnThreshold() : null,
                v.getHasCrit() ? v.getCritThreshold() : null,
                v.getHasWarn(), v.getHasCrit(), v.getHigherIsWorse(),
                v.getSortNo(), v.getDescription());
    }

    private static DashboardDto toDashboardDto(Dashboard d) {
        return new DashboardDto(d.getDashCode(), d.getDashName(), List.copyOf(d.getViewCodesList()),
                d.getIsDefault(), d.getRemark());
    }

    private static PointDto toPointDto(SeriesPoint p) {
        return new PointDto(toIso(p.getTs()), p.getValue(), p.getLevel());
    }

    private static LatestDto toLatestDto(HostMetric h) {
        return new LatestDto(h.getProbeId(), h.getSourceIp(), h.getHostname(), h.getCiNo(),
                h.getMetric(), h.getUnit(), h.getValue(), toIso(h.getSampleAt()), h.getLevel());
    }

    private static ViewStatDto toViewStatDto(ViewStat s) {
        return new ViewStatDto(s.getViewCode(), s.getViewName(), s.getMetric(), s.getUnit(),
                s.getAvgValue(), s.getMaxValue(), s.getMinValue(), s.getHostCount(),
                s.getWarnCount(), s.getCritCount(), toIso(s.getUpdatedAt()));
    }

    private static String toIso(long epochMilli) {
        return epochMilli <= 0 ? null : Instant.ofEpochMilli(epochMilli).toString();
    }

    /** gRPC 状态码映射为内部分层错误，禁止把下游异常栈透出给前端（§0.11 ⑦） */
    private static ApiException translate(StatusRuntimeException e, String action) {
        return switch (e.getStatus().getCode()) {
            case DEADLINE_EXCEEDED -> ApiException.dependencyFailure(action + "超时，采集网关无响应");
            case UNAVAILABLE -> ApiException.dependencyFailure(action + "失败，采集网关不可用");
            case INVALID_ARGUMENT -> ApiException.badRequest(
                    e.getStatus().getDescription() == null ? "参数非法" : e.getStatus().getDescription());
            default -> ApiException.dependencyFailure(action + "失败（" + e.getStatus().getCode() + "）");
        };
    }
}
