package io.zmonit.cmdb.notify;

import io.zmonit.cmdb.ce.AlertQueryClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 站内消息渠道：唯一在 ASM-006 未确认前可真实落地的渠道（§7.1 中 P4 的通知方式）。
 *
 * <p>唯一键 {@code uk_biz_receiver(biz_type, biz_no, channel, receiver_id)} 保证
 * 重试或重复扫描不会给同一人推多条（§0.11 坑 3：重试把通知整条重发）。</p>
 */
@Component
public class InboxChannel implements NotifyChannel {

    private static final Logger log = LoggerFactory.getLogger(InboxChannel.class);

    private final JdbcTemplate jdbc;
    private final AlertNotifyProperties props;

    public InboxChannel(JdbcTemplate jdbc, AlertNotifyProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    @Override
    public String code() {
        return "INBOX";
    }

    @Override
    public boolean send(AlertQueryClient.AlertDto alert) {
        List<String> receivers = props.getReceivers();
        if (receivers == null || receivers.isEmpty()) {
            log.warn("站内消息接收方未配置，告警 {} 无法送达", alert.alertNo());
            return false;
        }
        String content = buildContent(alert);
        int written = 0;
        for (String receiver : receivers) {
            // INSERT IGNORE 依赖唯一键实现幂等，重复推送直接忽略
            written += jdbc.update("""
                    INSERT IGNORE INTO notify_message
                        (biz_type, biz_no, channel, receiver_type, receiver_id, title, content, level, state, created_at)
                    VALUES ('ALERT', ?, 'INBOX', 'ROLE', ?, ?, ?, ?, 0, ?)""",
                    alert.alertNo(), receiver, alert.title(), content, alert.level(),
                    LocalDateTime.now(ZoneOffset.UTC));
        }
        log.info("站内消息已投递 alert_no={} 接收角色={} 新增={}", alert.alertNo(), receivers, written);
        return written > 0;
    }

    private String buildContent(AlertQueryClient.AlertDto a) {
        StringBuilder sb = new StringBuilder();
        sb.append("级别 P").append(a.level()).append("；来源 ").append(a.sourceId());
        if (a.sourceIp() != null && !a.sourceIp().isBlank()) {
            sb.append("（").append(a.sourceIp()).append("）");
        }
        sb.append("；指标 ").append(a.metric());
        if (a.thresholdDesc() != null && !a.thresholdDesc().isBlank()) {
            sb.append("；阈值 ").append(a.thresholdDesc());
        }
        sb.append("；合并 ").append(a.occurCount()).append(" 次；最近发生 ").append(a.lastOccurAt());
        return sb.toString();
    }
}
