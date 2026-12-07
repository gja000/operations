package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.dto.Dtos.AssetView;
import io.zmonit.cmdb.repo.AssetRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 权限双条件测试（IR-10，§4）。
 *
 * <p>只校验角色权限属越权缺陷：必须同时满足「持有权限码」与「资产在数据范围内」。
 * 数据范围三个维度（组织/业务线/机房）任一命中即视为可见。</p>
 */
class AssetScopeAccessTest {

    private final AssetRepository repo = mock(AssetRepository.class);
    private final AuthService authService = mock(AuthService.class);
    private final AssetService service = new AssetService(repo, authService, new ObjectMapper());

    private static CurrentUser user(boolean superAdmin, Set<Long> depts, Set<Long> bizs, Set<Long> idcs,
                                    String... permissions) {
        return new CurrentUser(1L, "u1", "测试用户", 1L, Set.of("OPS"),
                Set.of(permissions), superAdmin, depts, bizs, idcs);
    }

    private static AssetView asset(Long deptId, Long bizId, Long idcId) {
        AssetView v = mock(AssetView.class);
        when(v.ciNo()).thenReturn("CI-1");
        when(v.deptId()).thenReturn(deptId);
        when(v.bizId()).thenReturn(bizId);
        when(v.idcId()).thenReturn(idcId);
        when(v.updatedAt()).thenReturn(LocalDateTime.now(ZoneOffset.UTC));
        return v;
    }

    private void givenAsset(AssetView view) {
        when(repo.findByCiNo("CI-1")).thenReturn(Optional.of(view));
    }

    @Test
    @DisplayName("有权限码且资产在组织范围内：可见")
    void visibleWhenDeptInScope() {
        givenAsset(asset(10L, 20L, 30L));

        AssetView view = service.get(user(false, Set.of(10L), Set.of(), Set.of(), "cmdb:view"), "CI-1");

        assertNotNull(view);
    }

    @Test
    @DisplayName("有权限码、三维度仅业务线命中：可见")
    void visibleWhenAnyScopeDimensionMatches() {
        givenAsset(asset(10L, 20L, 30L));

        AssetView view = service.get(user(false, Set.of(99L), Set.of(20L), Set.of(88L), "cmdb:view"), "CI-1");

        assertNotNull(view);
    }

    @Test
    @DisplayName("有权限码但资产不在任何范围：403（越权）")
    void forbiddenWhenOutOfScope() {
        givenAsset(asset(10L, 20L, 30L));

        ApiException e = assertThrows(ApiException.class,
                () -> service.get(user(false, Set.of(99L), Set.of(98L), Set.of(97L), "cmdb:view"), "CI-1"));

        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
    }

    @Test
    @DisplayName("资产在范围内但缺权限码：403（只校验数据范围也属缺陷）")
    void forbiddenWithoutPermissionCode() {
        givenAsset(asset(10L, 20L, 30L));

        ApiException e = assertThrows(ApiException.class,
                () -> service.get(user(false, Set.of(10L), Set.of(20L), Set.of(30L)), "CI-1"));

        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
    }

    @Test
    @DisplayName("资产无归属且用户非超管：403，不做默认放行")
    void forbiddenWhenAssetHasNoOwnership() {
        givenAsset(asset(null, null, null));

        ApiException e = assertThrows(ApiException.class,
                () -> service.get(user(false, Set.of(10L), Set.of(20L), Set.of(30L), "cmdb:view"), "CI-1"));

        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
    }

    @Test
    @DisplayName("超管：跳过数据范围判定（只影响范围，不改变权限码语义）")
    void superAdminBypassesScope() {
        givenAsset(asset(10L, 20L, 30L));

        // 超管持 cmdb:view 且资产不在其任何范围内，仍应可见
        assertNotNull(service.get(user(true, Set.of(), Set.of(), Set.of(), "cmdb:view"), "CI-1"));

        // 非超管在同样（空）范围下访问同一资产必须被拒，用来证明上一条是超管例外而非默认放行
        assertThrows(ApiException.class,
                () -> service.get(user(false, Set.of(), Set.of(), Set.of(), "cmdb:view"), "CI-1"));
    }
}
