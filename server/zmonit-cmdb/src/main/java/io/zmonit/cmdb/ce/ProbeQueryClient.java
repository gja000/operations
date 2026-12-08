package io.zmonit.cmdb.ce;

import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.zmonit.api.ce.v1.GetProbeRequest;
import io.zmonit.api.ce.v1.ListProbesRequest;
import io.zmonit.api.ce.v1.ListProbesResponse;
import io.zmonit.api.ce.v1.ProbeQueryGrpc;
import io.zmonit.api.ce.v1.ProbeStatsRequest;
import io.zmonit.api.ce.v1.ProbeStatsResponse;
import io.zmonit.api.ce.v1.ProbeView;
import io.zmonit.cmdb.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 探针查询客户端（调用 Go 采集网关的 ProbeQuery 服务）。
 *
 * <p>约束（AGENTS.md §0.10 gRPC 规范）：每次调用必设 deadline；仅幂等接口可重试，
 * 查询类接口幂等，此处不做自动重试，交由上层按需补偿；不把 protobuf 类型泄漏到 Controller。</p>
 */
@Component
public class ProbeQueryClient {

    private final ProbeQueryGrpc.ProbeQueryBlockingStub stub;
    private final long timeoutMs;

    public ProbeQueryClient(ManagedChannel channel,
                            @Value("${zmonit.ce.timeout-ms:3000}") long timeoutMs) {
        this.stub = ProbeQueryGrpc.newBlockingStub(channel);
        this.timeoutMs = timeoutMs;
    }

    /** 探针视图（与前端契约，不含 protobuf 类型） */
    public record ProbeDto(String probeId, String hostname, String ip, String os, String arch,
                           String agentVersion, String groupName, Map<String, String> tags,
                           int status, String lastHeartbeatAt, String registeredAt,
                           String offlineNotifiedAt) {
    }

    /** 分页结果 */
    public record ProbePage(long total, long pageNo, long pageSize, List<ProbeDto> list) {
    }

    /** 在线/离线统计 */
    public record ProbeStats(long total, long online, long offline) {
    }

    /**
     * 分页查询探针台账。
     *
     * @param scopeRestricted 是否按数据范围限定；true 时网关侧强制按 scopeIps 过滤（IR-10）
     * @param scopeIps        可见资产 IP 白名单；scopeRestricted=true 且为空时返回空集
     */
    public ProbePage list(long pageNo, long pageSize, String groupName, int status, String keyword,
                          boolean scopeRestricted, List<String> scopeIps) {
        ListProbesRequest request = ListProbesRequest.newBuilder()
                .setPageNo(pageNo)
                .setPageSize(pageSize)
                .setGroupName(groupName == null ? "" : groupName)
                .setStatus(status)
                .setKeyword(keyword == null ? "" : keyword)
                .setScopeRestricted(scopeRestricted)
                .addAllScopeIps(scopeIps == null ? List.of() : scopeIps)
                .build();
        try {
            ListProbesResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS).listProbes(request);
            List<ProbeDto> list = response.getListList().stream().map(ProbeQueryClient::toDto).toList();
            return new ProbePage(response.getTotal(), response.getPageNo(), response.getPageSize(), list);
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询探针列表");
        }
    }

    public ProbeDto get(String probeId) {
        try {
            ProbeView view = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .getProbe(GetProbeRequest.newBuilder().setProbeId(probeId).build());
            return toDto(view);
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询探针详情");
        }
    }

    /** 在线/离线统计；范围条件与 {@link #list} 同口径，避免卡片与列表不一致 */
    public ProbeStats stats(String groupName, boolean scopeRestricted, List<String> scopeIps) {
        try {
            ProbeStatsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .stats(ProbeStatsRequest.newBuilder()
                            .setGroupName(groupName == null ? "" : groupName)
                            .setScopeRestricted(scopeRestricted)
                            .addAllScopeIps(scopeIps == null ? List.of() : scopeIps)
                            .build());
            return new ProbeStats(response.getTotal(), response.getOnline(), response.getOffline());
        } catch (StatusRuntimeException e) {
            throw translate(e, "统计探针状态");
        }
    }

    private static ProbeDto toDto(ProbeView v) {
        return new ProbeDto(
                v.getProbeId(),
                v.getHostname(),
                v.getIp(),
                v.getOs(),
                v.getArch(),
                v.getAgentVersion(),
                v.getGroupName(),
                v.getTagsMap(),
                v.getStatus(),
                toIso(v.getLastHeartbeatAt()),
                toIso(v.getRegisteredAt()),
                toIso(v.getOfflineNotifiedAt()));
    }

    /** UTC 毫秒转 ISO-8601；0 表示未发生，返回 null */
    private static String toIso(long epochMilli) {
        return epochMilli <= 0 ? null : Instant.ofEpochMilli(epochMilli).toString();
    }

    /** gRPC 状态码映射为内部错误分层，禁止把下游异常栈透出给前端（§0.11 ⑦） */
    private static ApiException translate(StatusRuntimeException e, String action) {
        return switch (e.getStatus().getCode()) {
            case DEADLINE_EXCEEDED -> ApiException.dependencyFailure(action + "超时，采集网关无响应");
            case UNAVAILABLE -> ApiException.dependencyFailure(action + "失败，采集网关不可用");
            case NOT_FOUND -> ApiException.notFound("探针不存在");
            case INVALID_ARGUMENT -> ApiException.badRequest(
                    e.getStatus().getDescription() == null ? "参数非法" : e.getStatus().getDescription());
            default -> ApiException.dependencyFailure(action + "失败（" + e.getStatus().getCode() + "）");
        };
    }
}
