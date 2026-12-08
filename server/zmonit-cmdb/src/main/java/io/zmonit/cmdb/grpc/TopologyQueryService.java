package io.zmonit.cmdb.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.zmonit.api.cmdb.v1.ExportTopologyRequest;
import io.zmonit.api.cmdb.v1.ExportTopologyResponse;
import io.zmonit.api.cmdb.v1.TopologyEdge;
import io.zmonit.api.cmdb.v1.TopologyNode;
import io.zmonit.api.cmdb.v1.TopologyQueryGrpc;
import io.zmonit.cmdb.repo.TopologyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 拓扑快照导出服务（ASM-015 通道，决策见 ADR-001）。
 *
 * <p>属主边界：cmdb_ci / cmdb_ci_relation 归本服务（AGENTS.md §0.9 框架 B），
 * 告警收敛在 Go 侧，跨栈只允许 gRPC，因此由本服务提供只读导出，Go 侧拉取并本地计算上游闭包。
 * 本类不提供任何写入方法。</p>
 *
 * <p>分页一致性：首页计算数据水位作为 version，后续页必须回传同一 version，
 * 不一致直接拒绝并要求从首页重拉——不允许把两轮快照拼在一起，
 * 否则闭包计算会看到中间态拓扑，产生错误的抑制结论。</p>
 *
 * <p>容量保护：边数超过上限时截断并置 truncated=true。截断只会导致漏抑制（多报一条告警），
 * 不会导致误抑制（真实故障被吞），符合"宁可漏不可误"的取向，但必须在响应中显式告知。</p>
 */
@Component
public class TopologyQueryService extends TopologyQueryGrpc.TopologyQueryImplBase {

    private static final Logger log = LoggerFactory.getLogger(TopologyQueryService.class);

    private final TopologyRepository repository;
    private final int defaultPageSize;
    private final int maxPageSize;
    private final int maxEdges;

    public TopologyQueryService(TopologyRepository repository,
                                @Value("${zmonit.topology.page-size:500}") int defaultPageSize,
                                @Value("${zmonit.topology.max-page-size:2000}") int maxPageSize,
                                @Value("${zmonit.topology.max-edges:200000}") int maxEdges) {
        this.repository = repository;
        this.defaultPageSize = defaultPageSize;
        this.maxPageSize = maxPageSize;
        this.maxEdges = maxEdges;
    }

    @Override
    public void exportTopology(ExportTopologyRequest request,
                               StreamObserver<ExportTopologyResponse> observer) {
        try {
            handle(request, observer);
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            // 异常细节只进日志，不回传调用方（§0.11 ⑦ 禁止返回异常栈）
            log.error("导出拓扑快照失败", e);
            observer.onError(Status.INTERNAL.withDescription("导出拓扑快照失败").asRuntimeException());
        }
    }

    private void handle(ExportTopologyRequest request,
                        StreamObserver<ExportTopologyResponse> observer) {
        int pageSize = resolvePageSize(request.getPageSize());
        String watermark = repository.watermark();
        String requestedVersion = request.getVersion() == null ? "" : request.getVersion().trim();

        if (!requestedVersion.isEmpty() && !requestedVersion.equals(watermark)) {
            observer.onError(Status.FAILED_PRECONDITION
                    .withDescription("拓扑已变更，请从首页重新拉取")
                    .asRuntimeException());
            return;
        }

        long[] cursor = parseToken(request.getPageToken());
        long nodeOffset = cursor[0];
        long edgeOffset = cursor[1];

        long totalNodes = repository.countNodes();
        long totalEdges = repository.countEdges();
        boolean truncated = totalEdges > maxEdges;
        long exportableEdges = Math.min(totalEdges, maxEdges);

        List<TopologyRepository.NodeRow> nodes = nodeOffset < totalNodes
                ? repository.nodes(nodeOffset, pageSize)
                : List.of();
        long edgeTake = Math.min(pageSize, Math.max(0L, exportableEdges - edgeOffset));
        List<TopologyRepository.EdgeRow> edges = edgeTake > 0
                ? repository.edges(edgeOffset, (int) edgeTake)
                : List.of();

        long nextNodeOffset = nodeOffset + nodes.size();
        long nextEdgeOffset = edgeOffset + edges.size();
        boolean hasMore = nextNodeOffset < totalNodes || nextEdgeOffset < exportableEdges;

        ExportTopologyResponse.Builder builder = ExportTopologyResponse.newBuilder()
                .setVersion(watermark)
                .setGeneratedAt(System.currentTimeMillis())
                .setTruncated(truncated);

        for (TopologyRepository.NodeRow n : nodes) {
            builder.addNodes(TopologyNode.newBuilder()
                    .setCiId(n.ciId())
                    .setCiNo(n.ciNo())
                    .setIp(n.ip())
                    .setHostname(n.hostname())
                    .setCiType(n.ciType())
                    .setStatus(n.status())
                    .build());
        }
        for (TopologyRepository.EdgeRow e : edges) {
            builder.addEdges(TopologyEdge.newBuilder()
                    .setFromCiId(e.fromCiId())
                    .setToCiId(e.toCiId())
                    .setRelationType(e.relationType())
                    .build());
        }
        if (hasMore) {
            builder.setNextPageToken(nextNodeOffset + ":" + nextEdgeOffset);
        }
        if (truncated) {
            log.warn("拓扑边数 {} 超过上限 {}，本次快照已截断，收敛侧将出现漏抑制", totalEdges, maxEdges);
        }
        observer.onNext(builder.build());
        observer.onCompleted();
    }

    private int resolvePageSize(int requested) {
        if (requested <= 0) {
            return defaultPageSize;
        }
        return Math.min(requested, maxPageSize);
    }

    /** page_token = "<已取节点数>:<已取边数>"；为空表示首页 */
    private static long[] parseToken(String token) {
        if (token == null || token.isBlank()) {
            return new long[]{0L, 0L};
        }
        String[] parts = token.trim().split(":");
        if (parts.length != 2) {
            throw new IllegalArgumentException("page_token 非法");
        }
        try {
            long nodes = Long.parseLong(parts[0]);
            long edges = Long.parseLong(parts[1]);
            if (nodes < 0 || edges < 0) {
                throw new IllegalArgumentException("page_token 非法");
            }
            return new long[]{nodes, edges};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("page_token 非法");
        }
    }
}
