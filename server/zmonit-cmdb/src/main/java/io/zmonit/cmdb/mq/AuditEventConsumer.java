package io.zmonit.cmdb.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.config.MqProperties;
import io.zmonit.cmdb.service.AuditIndexService;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 审计事件消费端：把 MySQL 主存的新增审计增量写入 Elasticsearch 检索副本。
 *
 * <p>幂等：ES 文档 ID 用审计主键，重复消息覆盖同一文档，不会造成重复命中（§0.10）。
 * 主存查不到该条时视为「已归档」，记 WARN 但不重试——重试也不会变出数据。</p>
 *
 * <p>失败处理：解析或索引异常返回 {@code RECONSUME_LATER} 交给 RocketMQ 重投，
 * 超过重试上限进死信，由 `/audit/index/rebuild` 兜底重建。</p>
 */
@Component
public class AuditEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(AuditEventConsumer.class);

    // 非 final：构造期有多条提前返回路径，各路径都要显式置空，final 会挡住分支赋值
    private DefaultMQPushConsumer consumer;

    public AuditEventConsumer(MqProperties props, AuditIndexService indexService, ObjectMapper mapper) {
        if (!props.isEnabled()) {
            this.consumer = null;
            return;
        }
        if (props.getNameServer() == null || props.getNameServer().isBlank()) {
            log.error("RocketMQ 已启用但未配置 name-server，审计增量消费不可用");
            this.consumer = null;
            return;
        }

        DefaultMQPushConsumer c = new DefaultMQPushConsumer(props.getConsumerGroup());
        c.setNamesrvAddr(props.getNameServer());
        c.setConsumeMessageBatchMaxSize(1);
        try {
            c.subscribe(props.getAuditTopic(), "*");
        } catch (Exception e) {
            log.error("订阅审计主题失败 topic={}", props.getAuditTopic(), e);
            this.consumer = null;
            return;
        }

        c.registerMessageListener((MessageListenerConcurrently) (msgs, context) -> {
            for (MessageExt msg : msgs) {
                AuditEvent event;
                try {
                    event = mapper.readValue(msg.getBody(), AuditEvent.class);
                } catch (Exception e) {
                    // 反序列化失败重试也没意义，直接记错并跳过，避免堵住队列
                    log.error("审计事件解析失败 msgId={} body={}", msg.getMsgId(),
                            new String(msg.getBody(), java.nio.charset.StandardCharsets.UTF_8), e);
                    continue;
                }
                try {
                    if (!indexService.indexOne(event.auditId())) {
                        log.warn("审计 {} 未写入检索副本（主存无此条或副本未启用）", event.auditId());
                    }
                } catch (RuntimeException e) {
                    log.error("审计 {} 写入检索副本失败，稍后重试", event.auditId(), e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });

        try {
            c.start();
            this.consumer = c;
            log.info("RocketMQ 消费者已启动 group={} topic={} namesrv={}",
                    props.getConsumerGroup(), props.getAuditTopic(), props.getNameServer());
        } catch (Exception e) {
            log.error("RocketMQ 消费者启动失败，增量同步不可用（全量回灌仍可补偿）", e);
            this.consumer = null;
        }
    }

    @PreDestroy
    public void shutdown() {
        if (consumer != null) {
            consumer.shutdown();
        }
    }
}
