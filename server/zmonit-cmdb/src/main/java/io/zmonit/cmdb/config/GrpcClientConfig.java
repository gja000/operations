package io.zmonit.cmdb.config;

import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.zmonit.cmdb.grpc.TraceClientInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 跨栈 gRPC 客户端装配。
 *
 * <p>用途：调用采集网关（Go / go-zero）读取探针台账。ce_probe 表属主为 Go 侧，
 * Java 不得直连数据库（AGENTS.md §0.9 跨栈红线），只能走 gRPC。</p>
 *
 * <p>传输安全：生产必须启用双向 TLS（§0.10 gRPC 双向认证），当前开发期使用明文通道，
 * 由 {@code zmonit.ce.plaintext} 开关控制，默认 true 仅限本地。</p>
 */
@Configuration
public class GrpcClientConfig {

    private static final Logger log = LoggerFactory.getLogger(GrpcClientConfig.class);

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel ceGatewayChannel(
            @Value("${zmonit.ce.gateway-addr:127.0.0.1:9090}") String gatewayAddr,
            @Value("${zmonit.ce.plaintext:true}") boolean plaintext) {

        if (plaintext) {
            log.warn("采集网关 gRPC 通道使用明文，仅限本地开发；生产必须启用双向 TLS（zmonit.ce.plaintext=false）");
            return Grpc.newChannelBuilder(gatewayAddr, InsecureChannelCredentials.create())
                    // 链路标识随调用透传到 Go 侧（CHK-STK-05）
                    .intercept(new TraceClientInterceptor())
                    .build();
        }
        // 双向 TLS 的证书体系待 ASM-011（敏感配置托管）确认后接入，此处不臆造实现
        throw new IllegalStateException("生产模式需先配置 gRPC 双向 TLS 证书，当前未实现，请勿关闭 plaintext");
    }
}
