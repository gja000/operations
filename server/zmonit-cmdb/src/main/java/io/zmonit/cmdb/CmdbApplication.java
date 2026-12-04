package io.zmonit.cmdb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

/**
 * ZMONIT 资产 CMDB 服务（P1）。
 *
 * <p>职责边界（AGENTS.md §0.9 DEC-001）：CMDB 与权限底座属 Java / Spring Cloud 域，
 * 不得由 Go 侧承载；跨栈只允许 gRPC 与 RocketMQ。</p>
 */
@SpringBootApplication
@EnableDiscoveryClient
public class CmdbApplication {

    public static void main(String[] args) {
        SpringApplication.run(CmdbApplication.class, args);
    }
}
