package io.zmonit.cmdb.service;

import io.zmonit.cmdb.config.TicketProperties;
import io.zmonit.cmdb.repo.TicketDispatchRepository;
import io.zmonit.cmdb.repo.TicketRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.ticket.TicketState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 派单四要素测试（FR-OM-12，§0.5）。
 *
 * <p>四要素：资产归属、技能组、值班表、处理人负载。<b>缺一即降级人工池</b>，
 * 不允许「随机分一个」兜底；负载达上限时也不得突破上限硬派。</p>
 */
class TicketDispatchServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.now(ZoneOffset.UTC);

    private final TicketDispatchRepository dispatchRepository = mock(TicketDispatchRepository.class);
    private final TicketWorkflowRepository ticketRepository = mock(TicketWorkflowRepository.class);
    private final TicketProperties props = new TicketProperties();

    private TicketDispatchService service() {
        return new TicketDispatchService(dispatchRepository, ticketRepository, props);
    }

    private static TicketWorkflowRepository.TicketRow ticket(Long deptId, Long bizId, Long idcId) {
        return new TicketWorkflowRepository.TicketRow(
                1L, "TK-UT-1", "CPU 高", "内容", "ALERT",
                "ALERT", "AL-1", 2, TicketState.PENDING_DISPATCH,
                "CI-1", "192.168.100.199", deptId, bizId, idcId,
                null, null, null, null, null,
                NOW, null, null, null, null, null, null, 0, 0);
    }

    private void groupAndDuty() {
        when(dispatchRepository.matchGroup(any(), any()))
                .thenReturn(Optional.of(new TicketDispatchRepository.GroupRow(7L, "OPS-L1", "一线运维", 2L, 3L)));
        when(dispatchRepository.dutyOn(anyLong(), any()))
                .thenReturn(List.of(new TicketDispatchRepository.DutyRow(11L, "张三")));
        when(ticketRepository.activeCountOf(11L)).thenReturn(1L);
    }

    @Test
    @DisplayName("四要素齐备：自动派给值班人")
    void autoDispatchWhenAllElementsPresent() {
        groupAndDuty();

        TicketDispatchService.Decision d = service().decide(ticket(1L, 2L, 3L), NOW);

        assertTrue(d.auto());
        assertEquals(11L, d.assigneeId());
        assertEquals(7L, d.groupId());
    }

    @Test
    @DisplayName("要素① 缺资产归属：降级人工池")
    void fallsBackWhenNoOwnership() {
        TicketDispatchService.Decision d = service().decide(ticket(null, null, null), NOW);

        assertFalse(d.auto());
        assertNull(d.assigneeId());
        assertTrue(d.reason().contains("缺少资产归属"), d.reason());
        verify(dispatchRepository, never()).matchGroup(any(), any());
    }

    @Test
    @DisplayName("要素② 无匹配技能组：降级人工池，且不再查值班表")
    void fallsBackWhenNoGroup() {
        when(dispatchRepository.matchGroup(any(), any())).thenReturn(Optional.empty());

        TicketDispatchService.Decision d = service().decide(ticket(1L, 2L, 3L), NOW);

        assertFalse(d.auto());
        assertTrue(d.reason().contains("未配置匹配的技能组"), d.reason());
        verify(dispatchRepository, never()).dutyOn(anyLong(), any());
    }

    @Test
    @DisplayName("要素③ 技能组当前无在班人员：降级人工池")
    void fallsBackWhenNoDuty() {
        when(dispatchRepository.matchGroup(any(), any()))
                .thenReturn(Optional.of(new TicketDispatchRepository.GroupRow(7L, "OPS-L1", "一线运维", null, null)));
        when(dispatchRepository.dutyOn(anyLong(), any())).thenReturn(List.of());

        TicketDispatchService.Decision d = service().decide(ticket(1L, 2L, 3L), NOW);

        assertFalse(d.auto());
        assertTrue(d.reason().contains("无在班人员"), d.reason());
    }

    @Test
    @DisplayName("要素④ 值班人均达在办上限：降级人工池，不突破上限硬派")
    void fallsBackWhenLoadExceedsLimit() {
        props.setMaxActiveTicketsPerHandler(5);
        when(dispatchRepository.matchGroup(any(), any()))
                .thenReturn(Optional.of(new TicketDispatchRepository.GroupRow(7L, "OPS-L1", "一线运维", null, null)));
        when(dispatchRepository.dutyOn(anyLong(), any()))
                .thenReturn(List.of(new TicketDispatchRepository.DutyRow(11L, "张三")));
        when(ticketRepository.activeCountOf(11L)).thenReturn(5L);

        TicketDispatchService.Decision d = service().decide(ticket(1L, 2L, 3L), NOW);

        assertFalse(d.auto());
        assertTrue(d.reason().contains("在办上限"), d.reason());
    }

    @Test
    @DisplayName("多个值班人：选在办最少者，而不是列表第一个")
    void choosesLeastLoadedDuty() {
        when(dispatchRepository.matchGroup(any(), any()))
                .thenReturn(Optional.of(new TicketDispatchRepository.GroupRow(7L, "OPS-L1", "一线运维", null, null)));
        when(dispatchRepository.dutyOn(anyLong(), any())).thenReturn(List.of(
                new TicketDispatchRepository.DutyRow(11L, "张三"),
                new TicketDispatchRepository.DutyRow(12L, "李四")));
        when(ticketRepository.activeCountOf(11L)).thenReturn(4L);
        when(ticketRepository.activeCountOf(12L)).thenReturn(0L);

        TicketDispatchService.Decision d = service().decide(ticket(1L, 2L, 3L), NOW);

        assertTrue(d.auto());
        assertEquals(12L, d.assigneeId());
        assertEquals("李四", d.assigneeName());
    }

    @Test
    @DisplayName("自动派单开关关闭：直接转人工池，不查任何要素")
    void fallsBackWhenAutoDispatchDisabled() {
        props.setAutoDispatch(false);

        TicketDispatchService.Decision d = service().decide(ticket(1L, 2L, 3L), NOW);

        assertFalse(d.auto());
        verify(dispatchRepository, never()).matchGroup(any(), any());
    }
}
