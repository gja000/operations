package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.TaskDispatchClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.dto.Dtos.AssetView;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.repo.AutomationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 自动化审批前置测试（FR-OM-23，IR-04）。
 *
 * <p>高危脚本必须先审批再执行：申请阶段只生成审批单，不得下发任何任务；
 * 低危免审批也必须带可追溯的免审批单号，且适用对象/参数要真实生效。</p>
 */
class AutomationApprovalGateTest {

    private final AutomationRepository repo = mock(AutomationRepository.class);
    private final AssetRepository assetRepository = mock(AssetRepository.class);
    private final TaskDispatchClient taskClient = mock(TaskDispatchClient.class);
    private final ProbeDirectory probeDirectory = mock(ProbeDirectory.class);

    private AutomationService service() {
        return new AutomationService(repo, assetRepository, taskClient, probeDirectory,
                new ObjectMapper(), "HIGH", 50);
    }

    private static CurrentUser operator(String... perms) {
        return new CurrentUser(9L, "ops1", "运维一号", 1L, Set.of("OPS"), Set.of(perms), false,
                Set.of(1L), Set.of(2L), Set.of(3L));
    }

    private static AutomationRepository.ScriptRow script(String risk, String targetTypes) {
        return new AutomationRepository.ScriptRow(5L, "WIN-DISK-TOP", "磁盘占用 TOP", "POWERSHELL",
                "Get-PSDrive", "[]", risk, targetTypes, 30, true, "单测脚本");
    }

    private void givenAssetWithProbe() {
        AssetView asset = mock(AssetView.class);
        when(asset.ip()).thenReturn("192.168.100.199");
        when(asset.ciType()).thenReturn("HOST");
        when(assetRepository.findByCiNo("CI-1")).thenReturn(Optional.of(asset));
        when(probeDirectory.ipToProbe()).thenReturn(Map.of("192.168.100.199", "probe-e2e-01"));
        when(taskClient.createTask(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyInt(), anyInt(), any())).thenReturn(null);
    }

    @Test
    @DisplayName("高危脚本：只生成审批单，不向探针下发任何任务（IR-04）")
    void highRiskCreatesApprovalOnly() {
        givenAssetWithProbe();
        when(repo.findScript(5L)).thenReturn(Optional.of(script("HIGH", "HOST")));

        AutomationService.ApplyResult r = service().apply(operator("automation:execute"),
                new AutomationService.ApplyRequest(5L, List.of("CI-1"), Map.of()));

        assertTrue(r.needApproval());
        assertTrue(r.approvalNo().startsWith("AP"), r.approvalNo());
        assertTrue(r.execIds().isEmpty(), "未审批不得产生执行记录");
        verify(taskClient, never()).createTask(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyInt(), anyInt(), any());
    }

    @Test
    @DisplayName("低危脚本：免审批但仍带 AUTO 单号，并真实下发任务")
    void lowRiskDispatchesWithAutoNumber() {
        givenAssetWithProbe();
        when(repo.findScript(5L)).thenReturn(Optional.of(script("LOW", "HOST")));

        AutomationService.ApplyResult r = service().apply(operator("automation:execute"),
                new AutomationService.ApplyRequest(5L, List.of("CI-1"), Map.of()));

        assertFalse(r.needApproval());
        assertTrue(r.approvalNo().startsWith("AUTO"), r.approvalNo());
        assertEquals(1, r.execIds().size());
        verify(repo, never()).insertApproval(anyString(), anyLong(), anyString(), anyString(),
                anyLong(), any());
    }

    @Test
    @DisplayName("停用脚本：拒绝执行")
    void disabledScriptRejected() {
        AutomationRepository.ScriptRow disabled = new AutomationRepository.ScriptRow(5L, "X", "停用脚本",
                "POWERSHELL", "echo", "[]", "LOW", "HOST", 30, false, "");
        when(repo.findScript(5L)).thenReturn(Optional.of(disabled));

        ApiException e = assertThrows(ApiException.class, () -> service().apply(
                operator("automation:execute"),
                new AutomationService.ApplyRequest(5L, List.of("CI-1"), Map.of())));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
    }

    @Test
    @DisplayName("适用对象不匹配：400 拒绝，且不产生审批单")
    void targetTypeMismatchRejected() {
        givenAssetWithProbe();
        when(repo.findScript(5L)).thenReturn(Optional.of(script("HIGH", "DB")));

        ApiException e = assertThrows(ApiException.class, () -> service().apply(
                operator("automation:execute"),
                new AutomationService.ApplyRequest(5L, List.of("CI-1"), Map.of())));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        verify(repo, never()).insertApproval(anyString(), anyLong(), anyString(), anyString(),
                anyLong(), any());
    }

    @Test
    @DisplayName("无执行权限：403，连审批单都不生成")
    void missingExecutePermission() {
        when(repo.findScript(5L)).thenReturn(Optional.of(script("HIGH", "HOST")));

        ApiException e = assertThrows(ApiException.class, () -> service().apply(
                operator("automation:view"),
                new AutomationService.ApplyRequest(5L, List.of("CI-1"), Map.of())));

        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
        verify(repo, never()).findScript(anyLong());
    }
}
