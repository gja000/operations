package io.zmonit.cmdb.ce;

import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.zmonit.api.ce.v1.AlertQueryGrpc;
import io.zmonit.api.ce.v1.AlertStatsRequest;
import io.zmonit.api.ce.v1.IngestAlertRequest;
import io.zmonit.api.ce.v1.IngestAlertResponse;
import io.zmonit.api.ce.v1.AlertStatsResponse;
import io.zmonit.api.ce.v1.AlertView;
import io.zmonit.api.ce.v1.GetAlertRequest;
import io.zmonit.api.ce.v1.LevelCount;
import io.zmonit.api.ce.v1.ListAlertsRequest;
import io.zmonit.api.ce.v1.ListAlertsResponse;
import io.zmonit.api.ce.v1.ListPendingAlertsRequest;
import io.zmonit.api.ce.v1.MarkAck;
import io.zmonit.api.ce.v1.MarkNotifiedRequest;
import io.zmonit.api.ce.v1.MarkTicketedRequest;
import io.zmonit.cmdb.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 告警客户端（调用 Go 采集网关的 AlertQuery 服务）。
 *
 * <p>边界（AGENTS.md §0.9）：alert 表属主是 Go 采集网关，Java 侧一律经 gRPC 读取与回写状态，
 * 禁止直连 alert 表。回写只有两个受控动作：通知完成（0→1）与成单完成（1→2），
 * 服务端以状态前置条件保证幂等，重复调用不会重复推进（IR-09）。</p>
 */
@Component
public class AlertQueryClient {

    private final AlertQueryGrpc.AlertQueryBlockingStub stub;
    private final long timeoutMs;

    public AlertQueryClient(ManagedChannel channel,
                            @Value("${zmonit.ce.timeout-ms:3000}") long timeoutMs) {
        this.stub = AlertQueryGrpc.newBlockingStub(channel);
        this.timeoutMs = timeoutMs;
    }

    /** 告警视图（不含 protobuf 类型，避免泄漏到 Controller/前端契约） */
    public record AlertDto(String alertNo, String dedupKey, String sourceType, String sourceId,
                           String sourceIp, String hostname, String metric, int level,
                           String title, String content, String thresholdDesc,
                           String firstOccurAt, String lastOccurAt, int occurCount,
                           int status, String suppressReason, String notifyChannels,
                           String notifiedAt, String ticketNo, String ticketedAt,
                           String createdAt) {
    }

    public record AlertPage(long total, long pageNo, long pageSize, List<AlertDto> list) {
    }

    public record AlertStats(long total, long pendingNotify, long notified, long ticketed,
                             long suppressed, Map<Integer, Long> byLevel, long rawEvents) {
    }

    /** 分页查询告警；范围条件下推到网关侧 SQL，保证 total 与分页准确（IR-10） */
    public AlertPage list(long pageNo, long pageSize, int level, int status, String keyword,
                          boolean scopeRestricted, List<String> scopeIps) {
        ListAlertsRequest request = ListAlertsRequest.newBuilder()
                .setPageNo(pageNo)
                .setPageSize(pageSize)
                .setLevel(level)
                .setStatus(status)
                .setKeyword(keyword == null ? "" : keyword)
                .setScopeRestricted(scopeRestricted)
                .addAllScopeIps(scopeIps == null ? List.of() : scopeIps)
                .build();
        try {
            ListAlertsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .listAlerts(request);
            return new AlertPage(response.getTotal(), response.getPageNo(), response.getPageSize(),
                    response.getListList().stream().map(AlertQueryClient::toDto).toList());
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询告警列表");
        }
    }

    public AlertDto get(String alertNo) {
        try {
            AlertView view = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .getAlert(GetAlertRequest.newBuilder().setAlertNo(alertNo).build());
            return toDto(view);
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询告警详情");
        }
    }

    public AlertStats stats(boolean scopeRestricted, List<String> scopeIps) {
        try {
            AlertStatsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .alertStats(AlertStatsRequest.newBuilder()
                            .setScopeRestricted(scopeRestricted)
                            .addAllScopeIps(scopeIps == null ? List.of() : scopeIps)
                            .build());
            Map<Integer, Long> byLevel = new LinkedHashMap<>();
            for (LevelCount lc : response.getByLevelList()) {
                byLevel.put(lc.getLevel(), lc.getCount());
            }
            return new AlertStats(response.getTotal(), response.getPendingNotify(),
                    response.getNotified(), response.getTicketed(), response.getSuppressed(), byLevel,
                    response.getRawEvents());
        } catch (StatusRuntimeException e) {
            throw translate(e, "统计告警");
        }
    }

    /** 待成单告警（状态=已通知），工单侧扫描用 */
    public List<AlertDto> listPending(int limit) {
        try {
            ListAlertsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .listPendingAlerts(ListPendingAlertsRequest.newBuilder().setLimit(limit).build());
            return response.getListList().stream().map(AlertQueryClient::toDto).toList();
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询待成单告警");
        }
    }

    /** 通知完成回写；服务端幂等，重复调用返回 ok */
    public boolean markNotified(String alertNo, List<String> channels, long atMillis) {
        try {
            MarkAck ack = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .markAlertNotified(MarkNotifiedRequest.newBuilder()
                            .setAlertNo(alertNo)
                            .addAllChannels(channels == null ? List.of() : channels)
                            .setNotifiedAt(atMillis)
                            .build());
            return ack.getOk();
        } catch (StatusRuntimeException e) {
            throw translate(e, "回写告警通知状态");
        }
    }

    /** 成单完成回写；服务端幂等 */
    public boolean markTicketed(String alertNo, String ticketNo, long atMillis) {
        try {
            MarkAck ack = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .markAlertTicketed(MarkTicketedRequest.newBuilder()
                            .setAlertNo(alertNo)
                            .setTicketNo(ticketNo)
                            .setTicketedAt(atMillis)
                            .build());
            return ack.getOk();
        } catch (StatusRuntimeException e) {
            throw translate(e, "回写告警成单状态");
        }
    }

    /**
     * 上报一条告警（巡检异常转告警，FR-OM-17）。
     *
     * <p>不绕过收敛：网关侧仍按「同源去重 → 时间窗合并 → 依赖抑制 → 维护静默」处理，
     * 返回 suppressed=true 表示被抑制，调用方不得再外发通知或成单（IR-01）。</p>
     */
    public record IngestResult(String alertNo, boolean merged, boolean suppressed,
                               String suppressReason, int level) {
    }

    public IngestResult ingest(String sourceType, String sourceId, String sourceIp, String hostname,
                               String metric, int level, String title, String content,
                               String thresholdDesc, long occurAtMillis) {
        try {
            IngestAlertResponse r = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .ingestAlert(IngestAlertRequest.newBuilder()
                            .setSourceType(sourceType == null ? "" : sourceType)
                            .setSourceId(sourceId == null ? "" : sourceId)
                            .setSourceIp(sourceIp == null ? "" : sourceIp)
                            .setHostname(hostname == null ? "" : hostname)
                            .setMetric(metric == null ? "" : metric)
                            .setLevel(level)
                            .setTitle(title == null ? "" : title)
                            .setContent(content == null ? "" : content)
                            .setThresholdDesc(thresholdDesc == null ? "" : thresholdDesc)
                            .setOccurAt(occurAtMillis)
                            .build());
            return new IngestResult(r.getAlertNo(), r.getMerged(), r.getSuppressed(),
                    r.getSuppressReason(), r.getLevel());
        } catch (StatusRuntimeException e) {
            throw translate(e, "上报告警");
        }
    }

    private static AlertDto toDto(AlertView v) {
        return new AlertDto(
                v.getAlertNo(), v.getDedupKey(), v.getSourceType(), v.getSourceId(), v.getSourceIp(),
                v.getHostname(), v.getMetric(), v.getLevel(), v.getTitle(), v.getContent(),
                v.getThresholdDesc(), toIso(v.getFirstOccurAt()), toIso(v.getLastOccurAt()),
                v.getOccurCount(), v.getStatus(), v.getSuppressReason(), v.getNotifyChannels(),
                toIso(v.getNotifiedAt()), v.getTicketNo(), toIso(v.getTicketedAt()),
                toIso(v.getCreatedAt()));
    }

    private static String toIso(long epochMilli) {
        return epochMilli <= 0 ? null : Instant.ofEpochMilli(epochMilli).toString();
    }

    /** gRPC 状态码映射为内部错误分层，禁止把下游异常栈透出给前端（§0.11 ⑦） */
    private static ApiException translate(StatusRuntimeException e, String action) {
        return switch (e.getStatus().getCode()) {
            case DEADLINE_EXCEEDED -> ApiException.dependencyFailure(action + "超时，采集网关无响应");
            case UNAVAILABLE -> ApiException.dependencyFailure(action + "失败，采集网关不可用");
            case NOT_FOUND -> ApiException.notFound("告警不存在");
            case FAILED_PRECONDITION -> ApiException.conflict(
                    e.getStatus().getDescription() == null ? action + "前置条件不满足" : e.getStatus().getDescription());
            case INVALID_ARGUMENT -> ApiException.badRequest(
                    e.getStatus().getDescription() == null ? "参数非法" : e.getStatus().getDescription());
            default -> ApiException.dependencyFailure(action + "失败（" + e.getStatus().getCode() + "）");
        };
    }
}
