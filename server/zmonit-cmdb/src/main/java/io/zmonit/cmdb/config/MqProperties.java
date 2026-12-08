package io.zmonit.cmdb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 消息队列配置（DEC-001 基线组件 RocketMQ）。
 *
 * <p>用途：审计写入 MySQL 后投递一条变更事件，消费端增量写入 Elasticsearch 检索副本，
 * 解决「全量回灌之后新产生的审计在 ES 侧滞后」这个缺口（CHK-STK-04）。</p>
 *
 * <p>默认 enabled=false：没有 broker 时不允许假装已同步，此时审计检索仍走 MySQL 主存，
 * 由 {@code /audit/index/status} 显式报出滞后条数。</p>
 */
@Component
@ConfigurationProperties(prefix = "zmonit.mq")
public class MqProperties {

    /** 未部署 broker 时为 false，链路降级为「仅 MySQL 主存 + 全量回灌补偿」 */
    private boolean enabled = false;

    /** 名称服务器地址，如 127.0.0.1:9876；由部署环境注入 */
    private String nameServer = "";

    /** 审计事件主题，按域命名（§0.10） */
    private String auditTopic = "zmonit-audit-event";

    private String producerGroup = "zmonit-cmdb-audit-producer";

    private String consumerGroup = "zmonit-audit-indexer";

    /** 发送超时：通知链路不能被 MQ 拖死 */
    private int sendTimeoutMs = 3000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getNameServer() {
        return nameServer;
    }

    public void setNameServer(String nameServer) {
        this.nameServer = nameServer;
    }

    public String getAuditTopic() {
        return auditTopic;
    }

    public void setAuditTopic(String auditTopic) {
        this.auditTopic = auditTopic;
    }

    public String getProducerGroup() {
        return producerGroup;
    }

    public void setProducerGroup(String producerGroup) {
        this.producerGroup = producerGroup;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }

    public void setConsumerGroup(String consumerGroup) {
        this.consumerGroup = consumerGroup;
    }

    public int getSendTimeoutMs() {
        return sendTimeoutMs;
    }

    public void setSendTimeoutMs(int sendTimeoutMs) {
        this.sendTimeoutMs = sendTimeoutMs;
    }
}
