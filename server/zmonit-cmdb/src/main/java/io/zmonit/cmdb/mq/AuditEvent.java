package io.zmonit.cmdb.mq;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 审计变更事件（§0.10 RocketMQ 消息体要求：事件 ID、类型、发生时间、业务主键、schema 版本）。
 *
 * <p>幂等设计：{@code eventId} 直接取审计主键，同一事件的重复投递天然同 ID；
 * 消费端按 {@code auditId} 回查主存并以该 ID 作为 ES 文档 ID，重复消费只覆盖不新增。</p>
 *
 * <p>{@code bizKey} 形如 {@code audit:123}，既可用于按业务键分区，
 * 也让跨栈排查时一眼看出消息属于哪条审计。</p>
 */
public record AuditEvent(long eventId, String type, String occurredAt, String bizKey,
                         int schemaVersion, long auditId, String traceId) {

    public static final String TYPE_AUDIT_RECORDED = "AUDIT_RECORDED";
    public static final int SCHEMA_VERSION = 1;

    private static final DateTimeFormatter ISO_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    public static AuditEvent recorded(long auditId, LocalDateTime at, String traceId) {
        LocalDateTime occurred = at == null ? LocalDateTime.now(ZoneOffset.UTC) : at;
        return new AuditEvent(auditId, TYPE_AUDIT_RECORDED, occurred.format(ISO_UTC),
                "audit:" + auditId, SCHEMA_VERSION, auditId,
                traceId == null ? "" : traceId);
    }
}
