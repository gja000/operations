package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.dto.Dtos.AssetUpsertRequest;
import io.zmonit.cmdb.dto.Dtos.AssetView;
import io.zmonit.cmdb.dto.Dtos.ChangeView;
import io.zmonit.cmdb.dto.Dtos.MetaView;
import io.zmonit.cmdb.dto.Dtos.PageResult;
import io.zmonit.cmdb.dto.Dtos.RelationView;
import io.zmonit.cmdb.dto.Dtos.VersionView;
import io.zmonit.cmdb.repo.AssetRepository;
import io.zmonit.cmdb.service.AssetService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * CMDB 对外接口（P1）。
 *
 * <p>鉴权说明：P1 阶段由网关注入 X-User-Id 模拟登录（P8 接入 JWT/SSO 后改为令牌解析），
 * 但权限码与数据范围的服务端校验已在本次落地，禁止只靠前端隐藏（STK-09 / G-20）。</p>
 */
@RestController
@RequestMapping("/api/v1/cmdb")
public class AssetController {

    private final AssetService assetService;
    private final AuthService authService;

    public AssetController(AssetService assetService, AuthService authService) {
        this.assetService = assetService;
        this.authService = authService;
    }

    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
        return ApiResponse.ok(Map.of("status", "ok", "service", "zmonit-cmdb"));
    }

    @GetMapping("/me")
    public ApiResponse<Map<String, Object>> me(@RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(assetService.describeMe(user(userId)));
    }

    @GetMapping("/meta")
    public ApiResponse<MetaView> meta(@RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return ApiResponse.ok(assetService.meta(user(userId)));
    }

    @GetMapping("/assets")
    public ApiResponse<PageResult<AssetView>> list(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String ciType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) Long idcId,
            @RequestParam(required = false) Long bizId,
            @RequestParam(required = false) String keyword) {
        int safePage = Math.max(pageNo, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), 200);
        AssetRepository.Query query = new AssetRepository.Query(
                ciType, status, deptId, idcId, bizId, keyword, safePage, safeSize);
        return ApiResponse.ok(assetService.search(user(userId), query));
    }

    @GetMapping("/assets/{ciNo}")
    public ApiResponse<AssetView> detail(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                         @PathVariable String ciNo) {
        return ApiResponse.ok(assetService.get(user(userId), ciNo));
    }

    @GetMapping("/assets/{ciNo}/relations")
    public ApiResponse<List<RelationView>> relations(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                     @PathVariable String ciNo,
                                                     @RequestParam(defaultValue = "forward") String direction) {
        return ApiResponse.ok(assetService.relations(user(userId), ciNo, direction));
    }

    /**
     * 变更追溯（FR-OM-20）：谁改的、改了什么、什么时间、关联哪张工单。
     *
     * <p>此前只有写入（`insertChange`/`insertVersion`），没有读取入口，
     * 导致「变更可追溯」无法被验证也无法被使用。</p>
     */
    @GetMapping("/assets/{ciNo}/changes")
    public ApiResponse<List<ChangeView>> changes(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                @PathVariable String ciNo,
                                                @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(assetService.changes(user(userId), ciNo, limit));
    }

    @GetMapping("/assets/{ciNo}/versions")
    public ApiResponse<List<VersionView>> versions(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                   @PathVariable String ciNo,
                                                   @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(assetService.versions(user(userId), ciNo, limit));
    }

    @PostMapping("/assets")
    public ApiResponse<AssetView> create(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                         @Valid @RequestBody AssetUpsertRequest request) {
        return ApiResponse.ok(assetService.create(user(userId), request));
    }

    @PutMapping("/assets/{ciNo}")
    public ApiResponse<AssetView> update(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                         @PathVariable String ciNo,
                                         @Valid @RequestBody AssetUpsertRequest request) {
        return ApiResponse.ok(assetService.update(user(userId), ciNo, request));
    }

    @DeleteMapping("/assets/{ciNo}")
    public ApiResponse<Void> delete(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @PathVariable String ciNo) {
        assetService.delete(user(userId), ciNo);
        return ApiResponse.ok(null);
    }

    /**
     * 取当前用户：优先使用拦截器解析出的登录态（Bearer 令牌）；
     * 仅在未经过拦截器的场景下回退到 X-User-Id 模拟（dev-header-auth 控制）。
     */
    private CurrentUser user(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
