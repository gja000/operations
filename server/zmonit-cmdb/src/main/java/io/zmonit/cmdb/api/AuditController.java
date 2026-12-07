package io.zmonit.cmdb.api;

import io.zmonit.cmdb.auth.AuthContext;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.common.ApiResponse;
import io.zmonit.cmdb.repo.AuditRepository;
import io.zmonit.cmdb.service.AuditIndexService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 审计查询接口（FR-OM-29，IR-05）。
 *
 * <p>只读：不提供任何删除/修改入口，归档在库侧按分区迁移完成。</p>
 *
 * <p>数据范围（IR-10）：审计角色看全域（否则无法发现跨域越权），
 * 其他持有 {@code audit:view} 的账号只能看自己的操作记录。</p>
 */
@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private static final String ROLE_AUDITOR = "AUDITOR";

    private final AuditRepository auditRepository;
    private final AuthService authService;
    private final AuditIndexService indexService;

    public AuditController(AuditRepository auditRepository, AuthService authService,
                           AuditIndexService indexService) {
        this.auditRepository = auditRepository;
        this.authService = authService;
        this.indexService = indexService;
    }

    @GetMapping("/logs")
    public ApiResponse<Map<String, Object>> logs(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Long actorId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize) {

        CurrentUser user = currentUser(userId);
        if (!user.hasPermission("audit:view")) {
            throw ApiException.forbidden("缺少权限：audit:view");
        }

        Long effectiveActor = actorId;
        if (!user.superAdmin() && !user.roles().contains(ROLE_AUDITOR)) {
            // 非审计员：强制只查自己，避免用过滤参数绕过范围
            effectiveActor = user.id();
        }

        long no = Math.max(pageNo, 1);
        long size = Math.min(Math.max(pageSize, 1), 100);
        var page = auditRepository.page(new AuditRepository.Query(action, effectiveActor,
                from, to, no, size));

        return ApiResponse.ok(Map.of(
                "total", page.total(),
                "pageNo", no,
                "pageSize", size,
                "list", page.items()));
    }

    /**
     * 重建审计检索副本（CHK-STK-04）：从 MySQL 主存全量回灌到 Elasticsearch 并切换别名。
     *
     * <p>不是查询接口而是执行类操作，故单独要 {@code audit:index} 权限（审计员只读，不给重建权）。
     * 重建只读主存、只写副本，不提供任何删除审计数据的通道（IR-05）。</p>
     */
    @PostMapping("/index/rebuild")
    public ApiResponse<AuditIndexService.RebuildResult> rebuildIndex(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        CurrentUser user = currentUser(userId);
        if (!user.hasPermission("audit:index")) {
            throw ApiException.forbidden("缺少权限：audit:index");
        }
        return ApiResponse.ok(indexService.rebuild(user));
    }

    /** 索引现状与条数对账：ES 不可达时返回 mysqlRows 与说明，检索仍走主存 */
    @GetMapping("/index/status")
    public ApiResponse<AuditIndexService.IndexStatus> indexStatus(
            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        CurrentUser user = currentUser(userId);
        if (!user.hasPermission("audit:index")) {
            throw ApiException.forbidden("缺少权限：audit:index");
        }
        return ApiResponse.ok(indexService.status());
    }

    private CurrentUser currentUser(Long userId) {
        CurrentUser current = AuthContext.current();
        if (current != null) {
            return current;
        }
        return authService.load(userId == null ? 1L : userId);
    }
}
