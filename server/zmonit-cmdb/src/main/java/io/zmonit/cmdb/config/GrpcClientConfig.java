package io.zmonit.cmdb.config;

import io.grpc.ChannelCredentials;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.TlsChannelCredentials;
import io.zmonit.cmdb.grpc.TraceClientInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;
import java.io.IOException;

/**
 * 跨栈 gRPC 客户端装配。
 *
 * <p>用途：调用采集网关（Go / go-zero）读取探针台账。ce_probe 表属主为 Go 侧，
 * Java 不得直连数据库（AGENTS.md §0.9 跨栈红线），只能走 gRPC。</p>
 *
 * <p>传输安全（FR-CE-10，§8.3）：{@code zmonit.ce.plaintext=false} 时启用双向 TLS，
 * 客户端出示自有证书并校验网关证书链；证书缺项直接启动失败，不允许静默退回明文。</p>
 */
@Configuration
public class GrpcClientConfig {

    private static final Logger log = LoggerFactory.getLogger(GrpcClientConfig.class);

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel ceGatewayChannel(
            @Value("${zmonit.ce.gateway-addr:127.0.0.1:9090}") String gatewayAddr,
            @Value("${zmonit.ce.plaintext:true}") boolean plaintext,
            @Value("${zmonit.ce.tls.ca-file:}") String caFile,
            @Value("${zmonit.ce.tls.cert-file:}") String certFile,
            @Value("${zmonit.ce.tls.key-file:}") String keyFile,
            @Value("${zmonit.ce.tls.server-name:}") String serverName) {

        if (plaintext) {
            log.warn("采集网关 gRPC 通道使用明文，仅限本地开发；生产必须启用双向 TLS（zmonit.ce.plaintext=false）");
            return Grpc.newChannelBuilder(gatewayAddr, InsecureChannelCredentials.create())
                    // 链路标识随调用透传到 Go 侧（CHK-STK-05）
                    .intercept(new TraceClientInterceptor())
                    .build();
        }

        TlsSupport.require("zmonit.ce.tls", caFile, certFile, keyFile);
        ChannelCredentials credentials;
        try {
            credentials = TlsChannelCredentials.newBuilder()
                    .trustManager(new File(caFile))
                    .keyManager(new File(certFile), new File(keyFile))
                    .build();
        } catch (IOException e) {
            // 证书读不了就启动失败：宁可起不来，也不能悄悄退回明文
            throw new IllegalStateException("zmonit.ce.tls 证书加载失败，拒绝以明文启动: " + e.getMessage(), e);
        }

        ManagedChannelBuilder<?> builder = Grpc.newChannelBuilder(gatewayAddr, credentials);
        if (serverName != null && !serverName.isBlank()) {
            // 证书 SAN 与网关地址不一致时显式指定服务名，而不是关掉校验
            builder.overrideAuthority(serverName);
        }
        log.info("采集网关 gRPC 通道已启用双向 TLS target={} serverName={}", gatewayAddr,
                serverName == null || serverName.isBlank() ? "(按地址推导)" : serverName);
        return builder.intercept(new TraceClientInterceptor()).build();
    }
}
