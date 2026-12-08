package io.zmonit.cmdb.mq;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审计事件体（§0.10 消息体五项要求）。
 *
 * <p>重点：幂等键必须稳定——eventId 与 bizKey 都由审计主键推导，
 * 同一事件重投多少次都是同一个 ID，消费端才能靠它做幂等。</p>
 */
class AuditEventTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 7, 1, 30, 0);

    @Test
    @DisplayName("消息体包含事件ID/类型/时间/业务键/版本五项")
    void containsRequiredFields() {
        AuditEvent e = AuditEvent.recorded(42L, AT, null);

        assertEquals(42L, e.eventId());
        assertEquals("AUDIT_RECORDED", e.type());
        assertEquals("2026-12-07T01:30:00Z", e.occurredAt());
        assertEquals("audit:42", e.bizKey());
        assertEquals(1, e.schemaVersion());
        assertEquals(42L, e.auditId());
    }

    @Test
    @DisplayName("同一审计主键反复构造得到相同幂等键")
    void idempotencyKeysAreStable() {
        AuditEvent first = AuditEvent.recorded(7L, AT, null);
        AuditEvent second = AuditEvent.recorded(7L, AT.plusMinutes(3), "trace-xyz");

        assertEquals(first.eventId(), second.eventId());
        assertEquals(first.bizKey(), second.bizKey());
    }

    @Test
    @DisplayName("时间为空时取当前 UTC，不产生 null 时间")
    void nullTimeFallsBackToNow() {
        AuditEvent e = AuditEvent.recorded(1L, null, null);
        assertTrue(e.occurredAt().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"), e.occurredAt());
        assertEquals("", e.traceId(), "无 traceId 时给空串，避免消费端空指针");
    }
}
