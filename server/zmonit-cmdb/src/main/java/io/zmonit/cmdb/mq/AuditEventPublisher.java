package io.zmonit.cmdb.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.config.MqProperties;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

/**
 * 审计事件生产端（RocketMQ，CHK-STK-04 增量同步）。
 *
 * <p>一致性取向（§0.10）：先写 MySQL 主存、再发消息，不做跨栈事务。
 * 消息丢失由两条补偿兜住：①`/audit/index/status` 显式报滞后条数；
 * ②`/audit/index/rebuild` 可按主存全量回灌。宁可检索副本暂时滞后，
 * 也不能因为 MQ 不可用而让审计写入失败（IR-05 主存优先）。</p>
 *
 * <p>发送失败不抛异常给业务：审计已经落库，抛出去会让业务方误判操作失败。</p>
 */
@Component
public class AuditEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AuditEventPublisher.class);

    private final MqProperties props;
    private final ObjectMapper mapper;
    private DefaultMQProducer producer;

    public AuditEventPublisher(MqProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
        if (!props.isEnabled()) {
            log.info("RocketMQ 未启用（zmonit.mq.enabled=false），审计增量同步关闭；检索副本靠全量回灌维护");
            return;
        }
        if (props.getNameServer() == null || props.getNameServer().isBlank()) {
            log.error("RocketMQ 已启用但未配置 name-server，增量同步不可用");
            return;
        }
        DefaultMQProducer p = new DefaultMQProducer(props.getProducerGroup());
        p.setNamesrvAddr(props.getNameServer());
        p.setSendMsgTimeout(Math.max(1000, props.getSendTimeoutMs()));
        // 启动失败不阻断应用：审计写入是主链路，MQ 只是检索副本的加速通道
        try {
            p.start();
            this.producer = p;
            log.info("RocketMQ 生产者已启动 group={} namesrv={} topic={}",
                    props.getProducerGroup(), props.getNameServer(), props.getAuditTopic());
        } catch (Exception e) {
            log.error("RocketMQ 生产者启动失败，审计增量同步不可用（全量回灌仍可补偿）", e);
        }
    }

    /** 投递一条审计变更事件；未启用或未启动时静默返回，由调用方无需感知 */
    public void publish(long auditId, LocalDateTime at) {
        if (producer == null || auditId <= 0) {
            return;
        }
        AuditEvent event = AuditEvent.recorded(auditId, at, null);
        try {
            Message msg = new Message(props.getAuditTopic(), AuditEvent.TYPE_AUDIT_RECORDED,
                    event.bizKey(), mapper.writeValueAsString(event).getBytes(StandardCharsets.UTF_8));
            msg.putUserProperty("schemaVersion", String.valueOf(AuditEvent.SCHEMA_VERSION));
            producer.send(msg, Math.max(1000, props.getSendTimeoutMs()));
        } catch (Exception e) {
            // 只记日志不抛：主存已成功写入，此处失败由 status 对账与 rebuild 补偿
            log.error("审计事件投递失败 auditId={} topic={}", auditId, props.getAuditTopic(), e);
        }
    }

    @PreDestroy
    public void shutdown() {
        if (producer != null) {
            producer.shutdown();
        }
    }
}
