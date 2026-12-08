package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.config.EsProperties;
import io.zmonit.cmdb.repo.EsPortalRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.OperationRow;
import io.zmonit.cmdb.repo.TicketWorkflowRepository.TicketRow;
import io.zmonit.cmdb.ticket.TicketState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 自助端进度与催办频控（FR-ES-07）。
 *
 * <p>覆盖点：进度直接读工单状态节点（不另建状态）；催办窗口内重复提交被拒且不写库；
 * 窗口外可催办并返回下一次可催办时刻；频控窗口来自配置而非代码常量；
 * 终态工单无需催办；非本人单据按 404 处理（不暴露存在性）。</p>
 */
class EsUrgeFrequencyTest {

    private static final String TICKET_NO = "T-2026-0009527";
    private static final long USER_ID = 7L;
    private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 6, 9, 0);

    private final EsPortalRepository esRepo = mock(EsPortalRepository.class);
    private final TicketWorkflowRepository ticketRepo = mock(TicketWorkflowRepository.class);
    private final TicketIntakeService intake = mock(TicketIntakeService.class);
    private final TicketSlaService slaService = mock(TicketSlaService.class);
    private final AuditService audit = mock(AuditService.class);
    private final EsProperties props = new EsProperties();

    private final EsTicketService service = new EsTicketService(
            esRepo, ticketRepo, intake, slaService, audit, props);

    private static CurrentUser employee() {
        return new CurrentUser(USER_ID, "zhangsan", "张三", 10L,
                Set.of("EMPLOYEE"), Set.of("ticket:view"), false,
                Set.of(10L), Set.of(), Set.of());
    }

    private static TicketRow ticket(TicketState status) {
        return new TicketRow(3L, TICKET_NO, "打印机无法连接", "现象描述", "INCIDENT",
                "SELF_SERVICE", "ES-1", 3, status, "", null, 10L, null, null,
                null, "", null, null, null,
                BASE, null, null, null, null, BASE.plusHours(4), null, 0, 1);
    }

    @Test
    @DisplayName("频控窗口内重复催办被拒，且不再写催办记录")
    void urgeWithinWindowRejected() {
        when(ticketRepo.findByReporter(TICKET_NO, USER_ID))
                .thenReturn(Optional.of(ticket(TicketState.PROCESSING)));
        when(esRepo.urgeCountSince(eq(TICKET_NO), eq(USER_ID), any())).thenReturn(1L);

        ApiException ex = assertThrows(ApiException.class,
                () -> service.urge(employee(), TICKET_NO));

        assertEquals(409, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("过于频繁"));
        verify(esRepo, never()).insertUrge(anyString(), anyLong(), any());
    }

    @Test
    @DisplayName("窗口外可催办，返回下一次可催办时刻，窗口取配置值")
    void urgeAfterWindowAccepted() {
        props.setUrgeIntervalMinutes(5);
        when(ticketRepo.findByReporter(TICKET_NO, USER_ID))
                .thenReturn(Optional.of(ticket(TicketState.PROCESSING)));
        when(esRepo.urgeCountSince(eq(TICKET_NO), eq(USER_ID), any())).thenReturn(0L);

        LocalDateTime expectedSinceLow = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5);
        LocalDateTime next = service.urge(employee(), TICKET_NO);
        LocalDateTime expectedSinceHigh = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5);

        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(esRepo).urgeCountSince(eq(TICKET_NO), eq(USER_ID), since.capture());
        verify(esRepo).insertUrge(eq(TICKET_NO), eq(USER_ID), any());

        assertFalse(since.getValue().isBefore(expectedSinceLow.minusSeconds(1)),
                "频控起点不得早于「现在 - 配置窗口」");
        assertFalse(since.getValue().isAfter(expectedSinceHigh.plusSeconds(1)),
                "频控起点不得晚于「现在 - 配置窗口」");
        assertTrue(next.isAfter(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(4)),
                "返回的下次可催办时刻应为当前时间加配置窗口");
    }

    @Test
    @DisplayName("终态工单无需催办")
    void urgeOnClosedTicketRejected() {
        when(ticketRepo.findByReporter(TICKET_NO, USER_ID))
                .thenReturn(Optional.of(ticket(TicketState.CLOSED)));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.urge(employee(), TICKET_NO));

        assertEquals(409, ex.getStatus().value());
        verify(esRepo, never()).insertUrge(anyString(), anyLong(), any());
    }

    @Test
    @DisplayName("非本人单据按 404 处理，不暴露存在性")
    void urgeForeignTicketIsNotFound() {
        when(ticketRepo.findByReporter(TICKET_NO, USER_ID)).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
                () -> service.urge(employee(), TICKET_NO));

        assertEquals(404, ex.getStatus().value());
        verify(esRepo, never()).urgeCountSince(anyString(), anyLong(), any());
    }

    @Test
    @DisplayName("进度取自工单状态节点，不维护第二套状态")
    void progressReadsTicketState() {
        List<OperationRow> ops = List.of(
                new OperationRow(1L, TICKET_NO, "PENDING_DISPATCH", "DISPATCHED",
                        "DISPATCH", 2L, "王工", "派单", BASE));
        when(ticketRepo.findByReporter(TICKET_NO, USER_ID))
                .thenReturn(Optional.of(ticket(TicketState.DISPATCHED)));
        when(ticketRepo.operations(TICKET_NO, 100)).thenReturn(ops);
        when(esRepo.acceptance(TICKET_NO)).thenReturn(Optional.empty());

        EsTicketService.Progress progress = service.progress(employee(), TICKET_NO);

        assertEquals("已派单", progress.statusLabel());
        assertEquals(TicketState.DISPATCHED, progress.ticket().status());
        assertEquals(1, progress.operations().size());
        assertEquals("DISPATCHED", progress.operations().get(0).toStatus());
    }
}
