package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.common.ApiResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 告警接入（FR-OM-06 外部监控/日志数据源接入的入口，OM 端）。
 *
 * <p>链路：接入方推送 → 本接口做参数与权限校验 → 网关 {@code IngestAlert}
 * 执行「同源去重 → 时间窗合并 → 依赖抑制 → 维护静默」，收敛通过才外发通知与成单（IR-01）。</p>
 *
 * <p>本接口<b>不</b>做任何自身收敛或直接成单：一旦在这里绕过，收敛口径就会分叉，
 * 出现「有的告警收敛了、有的没有」的脏数据。<b>被抑制是正常结果</b>，
 * 调用方必须按 {@code suppressed} 字段决定是否继续后续动作。</p>
 *
 * <p>接入方身份：ASM-002/007 未确认（对接协议与身份源待定），当前按运维/值班账号的
 * {@code alert:handle} 权限放行，确认后改为机器身份 + 独立凭据。</p>
 */
@RestController
@RequestMapping("/api/v1/alerts")
public class AlertIngestController {

    private static final String PERM_INGEST = "alert:handle";

    private final AlertQueryClient alertClient;
    private final AuthService authService;

    public AlertIngestController(AlertQueryClient alertClient, AuthService authService) {
        this.alertClient = alertClient;
        this.authService = authService;
    }

    /** 接入请求体；字段与网关 IngestAlertRequest 一一对应，由本层做非空与取值范围校验 */
    public record IngestRequest(String sourceType, String sourceId, String sourceIp, String hostname,
                                String metric, Integer level, String title, String content,
                                String thresholdDesc, Long occurAt) {
    }

    @PostMapping("/ingest")
    public ApiResponse<Map<String, Object>> ingest(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestBody IngestRequest req) {
        CurrentUser user = currentUser(userId);
        if (!user.hasPermission(PERM_INGEST)) {
            throw ApiException.forbidden("缺少权限：" + PERM_INGEST);
        }
        if (req.sourceType() == null || req.sourceType().isBlank()) {
            throw ApiException.badRequest("sourceType 不可为空");
        }
        if (req.title() == null || req.title().isBlank()) {
            throw ApiException.badRequest("title 不可为空");
        }
        // 级别由规则判定，接入方只给建议值；超出 P0-P4 一律拒绝，避免自定义级别（IR-02）
        int level = req.level() == null ? -1 : req.level();
        if (level < -1 || level > 4) {
            throw ApiException.badRequest("level 取值范围为 -1（交由规则判定）或 0~4");
        }

        long occurAt = req.occurAt() == null || req.occurAt() <= 0
                ? System.currentTimeMillis() : req.occurAt();
        AlertQueryClient.IngestResult r = alertClient.ingest(req.sourceType(), req.sourceId(),
                req.sourceIp(), req.hostname(), req.metric(), level, req.title(),
                req.content(), req.thresholdDesc(), occurAt);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("alertNo", r.alertNo());
        out.put("merged", r.merged());
        out.put("suppressed", r.suppressed());
        out.put("suppressReason", r.suppressReason());
        out.put("level", r.level());
        return ApiResponse.ok(out);
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
