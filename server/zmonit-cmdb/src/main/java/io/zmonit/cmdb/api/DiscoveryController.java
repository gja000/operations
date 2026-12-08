package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.DiscoveryRepository;
import io.zmonit.cmdb.service.DiscoveryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * 拓扑发现回写接口（FR-CE-03）。
 *
 * <p>两条入口：</p>
 * <ul>
 *   <li>{@code POST /apply}：从采集网关拉取最近的拓扑发现报告后回写（生产主路径）；</li>
 *   <li>{@code POST /apply-raw}：直接提交发现原文（联调、离线导入与重放使用）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/discovery")
public class DiscoveryController {

    private final DiscoveryService discoveryService;
    private final AuthService authService;

    public DiscoveryController(DiscoveryService discoveryService, AuthService authService) {
        this.discoveryService = discoveryService;
        this.authService = authService;
    }

    @GetMapping("/batches")
    public ApiResponse<List<DiscoveryRepository.BatchRow>> batches(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(discoveryService.batches(currentUser(userId), limit));
    }

    @GetMapping("/batches/{batchNo}")
    public ApiResponse<DiscoveryService.BatchDetail> detail(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @PathVariable String batchNo) {
        return ApiResponse.ok(discoveryService.batchDetail(currentUser(userId), batchNo));
    }

    /** 从采集网关拉取最新拓扑发现报告并回写台账 */
    @PostMapping("/apply")
    public ApiResponse<Map<String, Object>> apply(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        String batchNo = discoveryService.applyFromReports(currentUser(userId));
        if (batchNo == null) {
            return ApiResponse.ok(Map.of("applied", false, "message", "网关暂无拓扑发现报告"));
        }
        return ApiResponse.ok(Map.of("applied", true, "batchNo", batchNo));
    }

    /**
     * 直接回写一份发现原文。
     *
     * <p>请求体为探针上报的原始 payload（{@code {"nodes":[{...}]}}），
     * 与网关侧保存的原文完全同构，便于把线上原文拿来重放。</p>
     */
    @PostMapping("/apply-raw")
    public ApiResponse<Map<String, Object>> applyRaw(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody String payload) {
        CurrentUser user = currentUser(userId);
        String batchNo = discoveryService.applyPayload(payload, "manual", LocalDateTime.now(ZoneOffset.UTC));
        return ApiResponse.ok(Map.of("applied", true, "batchNo", batchNo, "by", user.username()));
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
