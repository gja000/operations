package io.zmonit.cmdb.config;

import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.zmonit.cmdb.grpc.TopologyQueryService;
import io.zmonit.cmdb.grpc.TraceServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 跨栈 gRPC 服务端装配（ASM-015 通道，决策见 ADR-001）。
 *
 * <p>此前本服务只作为 gRPC 客户端（读取采集网关的探针台账与告警）；
 * 拓扑级依赖抑制需要把 CMDB 依赖拓扑交给 Go 收敛侧，而拓扑属主在 Java，
 * 按 AGENTS.md §0.9「跨栈只允许 gRPC 与 RocketMQ」，这里补齐服务端形态。</p>
 *
 * <p>传输安全：生产必须启用双向 TLS（§0.10），当前开发期沿用明文通道，
 * 由 {@code zmonit.grpc.plaintext} 开关控制，默认 true 仅限本地；
 * 关闭明文但证书体系未就绪时直接启动失败，不允许静默降级为明文。</p>
 */
@Configuration
public class GrpcServerConfig {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerConfig.class);

    /**
     * 服务端生命周期交由 Spring 管理：initMethod 启动、destroyMethod 停止。
     * 端口固定为必填项，被占用时启动失败并显式报错——拓扑通道不可用属于关键依赖缺失，
     * 不允许"先起来再说"（否则收敛侧会长期处于降级态而不易察觉）。
     */
    @Bean(initMethod = "start", destroyMethod = "shutdownNow")
    public Server topologyGrpcServer(TopologyQueryService topologyQueryService,
                                     @Value("${zmonit.grpc.port:9091}") int port,
                                     @Value("${zmonit.grpc.plaintext:true}") boolean plaintext) {
        if (!plaintext) {
            // 双向 TLS 的证书体系待 ASM-011（敏感配置托管）确认后接入，此处不臆造实现
            throw new IllegalStateException("生产模式需先配置 gRPC 双向 TLS 证书，当前未实现，请勿关闭 plaintext");
        }
        log.warn("CMDB gRPC 服务端使用明文，仅限本地开发；生产必须启用双向 TLS（zmonit.grpc.plaintext=false）");
        log.info("CMDB gRPC 服务端监听 port={}（拓扑导出 TopologyQuery.ExportTopology）", port);
        return NettyServerBuilder.forPort(port)
                .addService(topologyQueryService)
                // 入站链路标识：Go 侧拉取快照时带的 traceId 在这里接住（CHK-STK-05）
                .intercept(new TraceServerInterceptor())
                .build();
    }
}
