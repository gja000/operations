package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.config.EsProperties;
import io.zmonit.cmdb.repo.EsPortalRepository;
import io.zmonit.cmdb.repo.EsPortalRepository.ApproverRow;
import io.zmonit.cmdb.repo.EsPortalRepository.CatalogRow;
import io.zmonit.cmdb.repo.EsPortalRepository.RequestRow;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 服务申请审批流（FR-ES-06）：审批状态与工单状态解耦，「未审批不得执行」在服务层成立。
 *
 * <p>覆盖点：需审批目录必须先指定审批人；提交后停在 APPROVING 且不建单；
 * 只有指定审批人或超管可处理；审批意见必填；审批通过才建单并回写 ticket_no；
 * 驳回不产生工单；非 APPROVING 状态不可重复处理；撤回仅限申请人本人。</p>
 */
class EsServiceRequestApprovalTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 6, 9, 0);
    private static final String REQ_NO = "SR20261206090000-000001";

    private final EsPortalRepository esRepo = mock(EsPortalRepository.class);
    private final TicketWorkflowRepository ticketRepo = mock(TicketWorkflowRepository.class);
    private final TicketIntakeService intake = mock(TicketIntakeService.class);
    private final AuditService audit = mock(AuditService.class);
    private final EsProperties props = new EsProperties();

    private final EsServiceRequestService service = new EsServiceRequestService(
            esRepo, ticketRepo, intake, audit, props, new ObjectMapper());

    private static CurrentUser employee() {
        return new CurrentUser(7L, "zhangsan", "张三", 10L,
                Set.of("EMPLOYEE"), Set.of("ticket:view"), false,
                Set.of(10L), Set.of(), Set.of());
    }

    private static CurrentUser approver() {
        return new CurrentUser(99L, "limanager", "李经理", 20L,
                Set.of("OPS_ENGINEER"), Set.of("ticket:view", "ticket:dispatch"), false,
                Set.of(20L), Set.of(), Set.of());
    }

    private static CatalogRow catalog(boolean needApproval) {
        return new CatalogRow("VPN", "VPN 账号开通", "ACCOUNT", "开通远程接入账号",
                "1 个工作日", needApproval, null);
    }

    private static RequestRow request(String status, String ticketNo, long applicantId) {
        return new RequestRow(5L, REQ_NO, "VPN", applicantId, "张三", 10L, null, status,
                99L, "李经理", ticketNo, BASE, "APPROVING".equals(status) ? null : BASE);
    }

    @Test
    @DisplayName("需审批目录未指定审批人时直接拒绝提交")
    void submitRejectsMissingApprover() {
        when(esRepo.catalog("VPN")).thenReturn(Optional.of(catalog(true)));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.submit(employee(),
                        new EsServiceRequestService.SubmitRequest("VPN", null, Map.of())));

        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("审批人"));
        verify(esRepo, never()).insertRequest(any());
        verifyNoInteractions(intake);
    }

    @Test
    @DisplayName("审批人不在候选列表时拒绝提交")
    void submitRejectsUnknownApprover() {
        when(esRepo.catalog("VPN")).thenReturn(Optional.of(catalog(true)));
        when(esRepo.approverCandidates()).thenReturn(List.of(new ApproverRow(99L, "李经理")));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.submit(employee(),
                        new EsServiceRequestService.SubmitRequest("VPN", 404L, Map.of())));

        assertEquals(400, ex.getStatus().value());
        verify(esRepo, never()).insertRequest(any());
    }

    @Test
    @DisplayName("提交后停在待审批：不建工单，状态为 APPROVING")
    void submitStopsAtApprovingWithoutTicket() {
        when(esRepo.catalog("VPN")).thenReturn(Optional.of(catalog(true)));
        when(esRepo.approverCandidates()).thenReturn(List.of(new ApproverRow(99L, "李经理")));
        when(esRepo.approvals(anyString())).thenReturn(List.of());

        RequestRow[] saved = new RequestRow[1];
        doAnswer(inv -> {
            saved[0] = inv.getArgument(0);
            return null;
        }).when(esRepo).insertRequest(any());
        when(esRepo.findRequest(anyString())).thenAnswer(inv -> Optional.of(saved[0]));

        EsServiceRequestService.RequestView view = service.submit(employee(),
                new EsServiceRequestService.SubmitRequest("VPN", 99L, Map.of()));

        verify(esRepo).insertRequest(any());
        assertEquals("APPROVING", saved[0].status());
        assertEquals(99L, saved[0].approverId());
        assertEquals("", saved[0].ticketNo(), "待审批阶段不得有工单号");
        assertEquals("待审批", view.statusLabel());
        verify(intake, never()).intake(anyLong(), anyString(), any());
        verify(intake, never()).intake(any(CurrentUser.class), any());
    }

    @Test
    @DisplayName("审批通过才建单：先留审批痕，再回写 ticket_no")
    void approveCreatesTicketAndWritesTrail() {
        when(esRepo.catalog("VPN")).thenReturn(Optional.of(catalog(true)));
        when(esRepo.findRequest(REQ_NO)).thenReturn(
                Optional.of(request("APPROVING", "", 7L)),
                Optional.of(request("APPROVED", "T-2026-0001", 7L)));
        when(esRepo.approvals(REQ_NO)).thenReturn(List.of());
        when(intake.intake(eq(7L), eq("张三"), any())).thenReturn("T-2026-0001");

        EsServiceRequestService.RequestView view = service.approve(approver(), REQ_NO, "同意开通");

        verify(intake).intake(eq(7L), eq("张三"), any());
        verify(esRepo).finishRequest(eq(5L), eq("APPROVED"), eq("T-2026-0001"), any());
        verify(esRepo).insertApproval(eq(REQ_NO), eq(99L), eq("李经理"), eq("APPROVE"),
                eq("同意开通"), any());
        assertEquals("APPROVED", view.request().status());
        assertEquals("T-2026-0001", view.request().ticketNo());
        assertEquals("已通过", view.statusLabel());
    }

    @Test
    @DisplayName("审批意见必填")
    void approveRequiresOpinion() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service.approve(approver(), REQ_NO, "  "));

        assertEquals(400, ex.getStatus().value());
        verifyNoInteractions(intake);
        verify(esRepo, never()).finishRequest(anyLong(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("非指定审批人（且非超管）不可审批")
    void nonApproverForbidden() {
        when(esRepo.findRequest(REQ_NO)).thenReturn(Optional.of(request("APPROVING", "", 7L)));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.approve(employee(), REQ_NO, "同意"));

        assertEquals(403, ex.getStatus().value());
        verifyNoInteractions(intake);
    }

    @Test
    @DisplayName("已处理过的申请不可重复审批")
    void approvalIsSingleShot() {
        when(esRepo.findRequest(REQ_NO)).thenReturn(Optional.of(request("APPROVED", "T-2026-0001", 7L)));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.approve(approver(), REQ_NO, "同意"));

        assertEquals(409, ex.getStatus().value());
        verifyNoInteractions(intake);
    }

    @Test
    @DisplayName("驳回不建工单，只落驳回留痕")
    void rejectCreatesNoTicket() {
        when(esRepo.findRequest(REQ_NO)).thenReturn(
                Optional.of(request("APPROVING", "", 7L)),
                Optional.of(request("REJECTED", "", 7L)));
        when(esRepo.approvals(REQ_NO)).thenReturn(List.of());
        when(esRepo.catalog("VPN")).thenReturn(Optional.of(catalog(true)));

        EsServiceRequestService.RequestView view = service.reject(approver(), REQ_NO, "缺少审批材料");

        verify(esRepo).finishRequest(eq(5L), eq("REJECTED"), eq(null), any());
        verify(esRepo).insertApproval(eq(REQ_NO), eq(99L), eq("李经理"), eq("REJECT"),
                eq("缺少审批材料"), any());
        verifyNoInteractions(intake);
        assertEquals("已驳回", view.statusLabel());
        assertEquals("", view.request().ticketNo(), "驳回后不得产生工单");
    }

    @Test
    @DisplayName("撤回仅限申请人本人")
    void cancelOnlyByApplicant() {
        when(esRepo.findRequest(REQ_NO)).thenReturn(Optional.of(request("APPROVING", "", 7L)));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.cancel(approver(), REQ_NO, "撤回"));

        assertEquals(403, ex.getStatus().value());
        verify(esRepo, never()).finishRequest(anyLong(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("免审目录：提交即建单，不经过审批状态")
    void noApprovalCatalogCreatesTicketDirectly() {
        when(esRepo.catalog("VPN")).thenReturn(Optional.of(catalog(false)));
        when(esRepo.approvals(anyString())).thenReturn(List.of());

        RequestRow[] saved = new RequestRow[1];
        doAnswer(inv -> {
            saved[0] = inv.getArgument(0);
            return null;
        }).when(esRepo).insertRequest(any());
        when(esRepo.findRequest(anyString())).thenAnswer(inv -> Optional.of(saved[0]));
        when(intake.intake(anyLong(), anyString(), any())).thenReturn("T-2026-0002");

        service.submit(employee(), new EsServiceRequestService.SubmitRequest("VPN", null, Map.of()));

        verify(esRepo).insertRequest(any());
        assertEquals("APPROVED", saved[0].status());
        assertEquals("T-2026-0002", saved[0].ticketNo());
    }
}
