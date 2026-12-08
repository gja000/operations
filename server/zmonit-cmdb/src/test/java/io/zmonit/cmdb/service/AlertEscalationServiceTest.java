package io.zmonit.cmdb.service;

import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.notify.AlertNotifyProperties;
import io.zmonit.cmdb.notify.NotifyService;
import io.zmonit.cmdb.repo.AlertEscalationRepository;
import io.zmonit.cmdb.repo.TicketRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 告警未响应升级测试（FR-OM-08）。
 *
 * <p>覆盖口径：时限来源、未到时限不升级、已响应不升级、超时升级一次、并发抢占不重复通知、
 * P4 不强制升级。</p>
 */
class AlertEscalationServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.now(ZoneOffset.UTC);

    private final AlertEscalationRepository repo = mock(AlertEscalationRepository.class);
    private final AlertQueryClient alertClient = mock(AlertQueryClient.class);
    private final TicketRepository ticketRepository = mock(TicketRepository.class);
    private final NotifyService notifyService = mock(NotifyService.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AlertNotifyProperties props = new AlertNotifyProperties();

    private AlertEscalationService service() {
        return new AlertEscalationService(repo, alertClient, ticketRepository, notifyService,
                props, auditService, 100);
    }

    private static AlertQueryClient.AlertDto alert(String no, int level, LocalDateTime notifiedAt) {
        return new AlertQueryClient.AlertDto(no, "k", "PROBE", "probe-1", "10.0.0.1", "host",
                "cpu_usage", level, "CPU 高", "", ">=85",
                notifiedAt.toString(), notifiedAt.toString(), 3, 1, "", "INBOX",
                notifiedAt.toInstant(ZoneOffset.UTC).toString(), null, null,
                notifiedAt.toString());
    }

    private void policy(int level, int minutes, String roles) {
        when(repo.findPolicy(level)).thenReturn(Optional.of(
                new AlertEscalationRepository.PolicyRow(level + 1L, level, minutes, roles, true, "")));
    }

    private void disableOtherLevels() {
        for (int lv = 0; lv <= 4; lv++) {
            when(repo.findPolicy(lv)).thenReturn(Optional.of(
                    new AlertEscalationRepository.PolicyRow(lv + 1L, lv, -1, "", true, "")));
        }
    }

    @Test
    @DisplayName("P1 超过 30 分钟未响应：升级一次并记录渠道")
    void escalatesAfterDeadline() {
        disableOtherLevels();
        policy(1, 30, "OPS_MANAGER");
        when(alertClient.list(anyLong(), anyLong(), eq(1), anyInt(), eq(""), eq(false), any()))
                .thenReturn(new AlertQueryClient.AlertPage(1, 1, 100,
                        List.of(alert("AL1", 1, NOW.minusMinutes(45)))));
        when(ticketRepository.findResponseState("ALERT", "AL1"))
                .thenReturn(Optional.of(new TicketRepository.ResponseState("TK1", "DISPATCHED", null)));
        when(repo.claim(anyString(), anyInt(), any(), any(), any(), any(), anyString(), anyString()))
                .thenReturn(true);
        when(notifyService.dispatchEscalation(any(), any()))
                .thenReturn(new NotifyService.NotifyResult(List.of("INBOX"), List.of("IM")));

        AlertEscalationService.ScanResult r = service().scanOnce();

        assertEquals(1, r.escalated());
        verify(repo).complete("AL1", "INBOX", "NOTIFIED");
        verify(auditService).recordAnonymous(eq("SYSTEM"), eq(AuditService.Action.ALERT_ESCALATE),
                anyString(), eq(true));
    }

    @Test
    @DisplayName("未到升级时限：不升级、不抢占")
    void doesNotEscalateBeforeDeadline() {
        disableOtherLevels();
        policy(1, 30, "OPS_MANAGER");
        when(alertClient.list(anyLong(), anyLong(), eq(1), anyInt(), eq(""), eq(false), any()))
                .thenReturn(new AlertQueryClient.AlertPage(1, 1, 100,
                        List.of(alert("AL2", 1, NOW.minusMinutes(5)))));

        AlertEscalationService.ScanResult r = service().scanOnce();

        assertEquals(0, r.escalated());
        assertEquals(1, r.notDue());
        verify(repo, never()).claim(anyString(), anyInt(), any(), any(), any(), any(), anyString(), anyString());
        verify(notifyService, never()).dispatchEscalation(any(), any());
    }

    @Test
    @DisplayName("已首次响应：不升级")
    void skipsRespondedAlert() {
        disableOtherLevels();
        policy(0, 0, "OPS_MANAGER,SYS_ADMIN");
        when(alertClient.list(anyLong(), anyLong(), eq(0), anyInt(), eq(""), eq(false), any()))
                .thenReturn(new AlertQueryClient.AlertPage(1, 1, 100,
                        List.of(alert("AL3", 0, NOW.minusMinutes(10)))));
        when(ticketRepository.findResponseState("ALERT", "AL3"))
                .thenReturn(Optional.of(new TicketRepository.ResponseState("TK3", "PROCESSING", NOW.minusMinutes(1))));

        AlertEscalationService.ScanResult r = service().scanOnce();

        assertEquals(0, r.escalated());
        assertEquals(1, r.responded());
        verify(notifyService, never()).dispatchEscalation(any(), any());
    }

    @Test
    @DisplayName("并发下已被抢占：不再重复通知（幂等）")
    void skipsWhenAlreadyClaimed() {
        disableOtherLevels();
        policy(2, 60, "OPS_MANAGER");
        when(alertClient.list(anyLong(), anyLong(), eq(2), anyInt(), eq(""), eq(false), any()))
                .thenReturn(new AlertQueryClient.AlertPage(1, 1, 100,
                        List.of(alert("AL4", 2, NOW.minusMinutes(120)))));
        when(ticketRepository.findResponseState("ALERT", "AL4")).thenReturn(Optional.empty());
        when(repo.claim(anyString(), anyInt(), any(), any(), any(), any(), anyString(), anyString()))
                .thenReturn(false);

        AlertEscalationService.ScanResult r = service().scanOnce();

        assertEquals(0, r.escalated());
        verify(notifyService, never()).dispatchEscalation(any(), any());
        verify(repo, never()).complete(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("P4 不强制升级：即使策略表有行也按 -1 处理")
    void p4NeverEscalates() {
        disableOtherLevels();
        policy(4, -1, "");
        AlertEscalationService.ScanResult r = service().scanOnce();

        assertEquals(0, r.scanned());
        verify(alertClient, never()).list(anyLong(), anyLong(), eq(4), anyInt(), anyString(),
                eq(false), any());
    }

    @Test
    @DisplayName("策略表缺该级别时回落配置兜底并标出来源")
    void fallsBackToConfig() {
        when(repo.findPolicy(0)).thenReturn(Optional.empty());

        List<AlertEscalationService.Policy> list = service().policies(superUser());

        AlertEscalationService.Policy p0 = list.stream().filter(p -> p.level() == 0).findFirst().orElseThrow();
        assertEquals("CONFIG", p0.source());
        assertEquals(0, p0.afterMinutes());
        assertTrue(p0.enabled());
        assertFalse(p0.roles().isEmpty());
    }

    @Test
    @DisplayName("通知全部未送达：记录 FAILED，不伪装成已升级")
    void marksFailedWhenNoChannelDelivered() {
        disableOtherLevels();
        policy(1, 30, "OPS_MANAGER");
        when(alertClient.list(anyLong(), anyLong(), eq(1), anyInt(), eq(""), eq(false), any()))
                .thenReturn(new AlertQueryClient.AlertPage(1, 1, 100,
                        List.of(alert("AL6", 1, NOW.minusMinutes(45)))));
        when(ticketRepository.findResponseState("ALERT", "AL6")).thenReturn(Optional.empty());
        when(repo.claim(anyString(), anyInt(), any(), any(), any(), any(), anyString(), anyString()))
                .thenReturn(true);
        when(notifyService.dispatchEscalation(any(), any()))
                .thenReturn(new NotifyService.NotifyResult(List.of(), List.of("IM", "INBOX")));

        service().scanOnce();

        verify(repo).complete("AL6", "NONE", "FAILED");
    }

    @Test
    @DisplayName("升级开关关闭时不扫描")
    void disabledSwitchSkipsScan() {
        props.setEscalationEnabled(false);

        AlertEscalationService.ScanResult r = service().scanOnce();

        assertEquals(0, r.scanned());
        verify(alertClient, never()).list(anyLong(), anyLong(), anyInt(), anyInt(), anyString(),
                any(Boolean.class), any());
    }

    private static io.zmonit.cmdb.auth.CurrentUser superUser() {
        return new io.zmonit.cmdb.auth.CurrentUser(1L, "admin", "管理员", 0L,
                java.util.Set.of("SYS_ADMIN"), java.util.Set.of(), true,
                java.util.Set.of(), java.util.Set.of(), java.util.Set.of());
    }
}
