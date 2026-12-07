package io.zmonit.cmdb.service;

import io.zmonit.cmdb.config.TicketProperties;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** SLA 计时测试（FR-OM-12）：策略优先级、兜底、挂起顺延与超期判定 */
class TicketSlaServiceTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 5, 8, 0);

    private TicketSlaService service(TicketWorkflowRepository repo) {
        return new TicketSlaService(repo, new TicketProperties());
    }

    @Test
    @DisplayName("响应时限优先取策略表")
    void policyWins() {
        TicketWorkflowRepository repo = mock(TicketWorkflowRepository.class);
        when(repo.responseMinutes(1)).thenReturn(Optional.of(20));

        TicketSlaService sla = service(repo);
        assertEquals(20, sla.responseMinutes(1));
        assertEquals(BASE.plusMinutes(20), sla.responseDue(1, BASE));
    }

    @Test
    @DisplayName("策略表缺配置时按 §7.1 建议值兜底，不静默无 SLA")
    void fallsBackToDefaults() {
        TicketWorkflowRepository repo = mock(TicketWorkflowRepository.class);
        when(repo.responseMinutes(0)).thenReturn(Optional.empty());
        when(repo.responseMinutes(4)).thenReturn(Optional.empty());

        TicketSlaService sla = service(repo);
        assertEquals(5, sla.responseMinutes(0));
        assertEquals(1440, sla.responseMinutes(4));
    }

    @Test
    @DisplayName("解决时限未配置时不出到期时刻（需求未定义，不兜底）")
    void resolveDueOnlyWhenConfigured() {
        TicketWorkflowRepository repo = mock(TicketWorkflowRepository.class);
        when(repo.responseMinutes(2)).thenReturn(Optional.of(30));
        when(repo.resolveMinutes(2)).thenReturn(Optional.empty());

        TicketSlaService sla = service(repo);
        TicketSlaService.SlaDue due = sla.dueOf(2, BASE);
        assertEquals(BASE.plusMinutes(30), due.responseDue());
        assertNull(due.resolveDue(), "解决时限未配置时不得凭空给到期时刻");

        when(repo.resolveMinutes(2)).thenReturn(Optional.of(240));
        assertEquals(BASE.plusMinutes(240), sla.dueOf(2, BASE).resolveDue());
    }

    @Test
    @DisplayName("挂起期间不计时：恢复时按挂起时长顺延解决时限到期时刻")
    void resumeExtendsDue() {
        TicketSlaService sla = service(mock(TicketWorkflowRepository.class));
        LocalDateTime due = BASE.plusMinutes(30);
        LocalDateTime hungAt = BASE.plusMinutes(10);

        // 挂起 25 分钟后恢复 → 顺延 25 分钟
        assertEquals(due.plusMinutes(25), sla.extendAfterResume(due, hungAt, hungAt.plusMinutes(25)));
    }

    @Test
    @DisplayName("无解决时限或无挂起记录时不做顺延")
    void resumeNoop() {
        TicketSlaService sla = service(mock(TicketWorkflowRepository.class));
        LocalDateTime due = BASE.plusMinutes(30);

        assertNull(sla.extendAfterResume(due, null, BASE.plusMinutes(40)), "未挂起不应顺延");
        assertNull(sla.extendAfterResume(null, BASE, BASE.plusMinutes(40)), "无解决时限不应顺延");
        assertNull(sla.extendAfterResume(due, BASE.plusMinutes(50), BASE.plusMinutes(40)),
                "恢复时刻早于挂起时刻（时钟异常）不应顺延");
    }

    @Test
    @DisplayName("超期判定：未响应且已过到期时刻")
    void overdue() {
        TicketSlaService sla = service(mock(TicketWorkflowRepository.class));
        LocalDateTime due = BASE.plusMinutes(30);

        assertTrue(sla.responseOverdue(due, null, due.plusSeconds(1)));
        assertFalse(sla.responseOverdue(due, null, due.minusSeconds(1)));
        assertFalse(sla.responseOverdue(due, BASE.plusMinutes(1), due.plusHours(1)), "已响应不算超期");
        assertFalse(sla.responseOverdue(null, null, due.plusHours(1)), "无到期时刻不算超期");
    }
}
