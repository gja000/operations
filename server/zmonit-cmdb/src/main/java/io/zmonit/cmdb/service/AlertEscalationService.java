package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.ce.AlertQueryClient;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.notify.AlertNotifyProperties;
import io.zmonit.cmdb.notify.NotifyService;
import io.zmonit.cmdb.repo.AlertEscalationRepository;
import io.zmonit.cmdb.repo.TicketRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 告警未响应升级（FR-OM-08，需求 §7.1）。
 *
 * <p>规则（与 {@code db/ddl/V2.4__alert_escalation.sql} 头部一致）：</p>
 * <ol>
 *   <li>计时起点取告警「通知完成时刻」，不是发生时刻——未通知出去的告警不存在「未响应」；</li>
 *   <li>「已响应」= 关联工单存在首次响应（{@code first_response_at} 非空），
 *       或工单已关闭/已取消（闭环或误报撤销，无需升级）；</li>
 *   <li>超过级别时限仍未响应 → 按策略表升级通知负责人并落 {@code alert_escalation}；</li>
 *   <li>P4 不强制升级（策略表 {@code after_minutes = -1}）。</li>
 * </ol>
 *
 * <p>时限与接收角色全部取自策略表，表缺该级别时回落配置 {@code zmonit.alert.escalation-*}，
 * 再回落需求建议值并打 WARN——禁止在代码中写死（IR-02、§0.11 ①）。</p>
 *
 * <p>幂等：一条告警只升级一次，靠 {@code uk_escalation_alert} 唯一键抢占；
 * 抢占成功才发通知，避免并发扫描把同一条告警升级两遍（IR-09）。</p>
 */
@Service
public class AlertEscalationService {

    private static final Logger log = LoggerFactory.getLogger(AlertEscalationService.class);

    private static final String PERM_VIEW = "alert:view";
    private static final String PERM_HANDLE = "alert:handle";

    /** 已闭环状态：关闭或取消，代表无需再升级 */
    private static final Set<String> TERMINAL_STATUS = Set.of("CLOSED", "CANCELED");

    /**
     * 需要参与升级判定的告警状态（网关侧定义，见 alert_query.proto 文件头）：
     * 1=已通知待成单、2=已成单。
     *
     * <p>必须包含 2：成单不等于有人响应，工单可能一直停在「待派单」；
     * 只扫状态 1 会让升级在成单的那一瞬间就失效。</p>
     */
    private static final int[] CANDIDATE_STATUS = {1, 2};

    private final AlertEscalationRepository repo;
    private final AlertQueryClient alertClient;
    private final TicketRepository ticketRepository;
    private final NotifyService notifyService;
    private final AlertNotifyProperties props;
    private final AuditService auditService;

    private final int maxTargetsPerLevel;

    public AlertEscalationService(AlertEscalationRepository repo,
                                  AlertQueryClient alertClient,
                                  TicketRepository ticketRepository,
                                  NotifyService notifyService,
                                  AlertNotifyProperties props,
                                  AuditService auditService,
                                  @Value("${zmonit.alert.escalation-scan-limit:100}") int maxTargetsPerLevel) {
        this.repo = repo;
        this.alertClient = alertClient;
        this.ticketRepository = ticketRepository;
        this.notifyService = notifyService;
        this.props = props;
        this.auditService = auditService;
        this.maxTargetsPerLevel = maxTargetsPerLevel <= 0 ? 100 : maxTargetsPerLevel;
    }

    /** 单轮扫描结果，供接口与日志核对 */
    public record ScanResult(int scanned, int escalated, int responded, int notDue, int failed) {
    }

    /**
     * 执行一轮升级扫描。
     *
     * <p>逐级别处理：拉取该级别「已通知」告警 → 判时限 → 判响应 → 升级。
     * 单条失败不影响其余条目，避免一条坏数据卡住整条升级链路。</p>
     */
    public ScanResult scanOnce() {
        if (!props.isEscalationEnabled()) {
            log.debug("告警升级开关已关闭，跳过本轮扫描");
            return new ScanResult(0, 0, 0, 0, 0);
        }
        int scanned = 0;
        int escalated = 0;
        int responded = 0;
        int notDue = 0;
        int failed = 0;
        LocalDateTime now = utcNow();

        for (int level = 0; level <= 4; level++) {
            Optional<Policy> policyOpt = resolvePolicy(level);
            if (policyOpt.isEmpty()) {
                continue;
            }
            Policy policy = policyOpt.get();
            if (policy.afterMinutes() < 0) {
                // P4「不强制升级」或策略停用
                continue;
            }

            java.util.Set<String> handled = new java.util.HashSet<>();
            for (int status : CANDIDATE_STATUS) {
                List<AlertQueryClient.AlertDto> alerts;
                try {
                    alerts = alertClient.list(1, maxTargetsPerLevel, level, status, "",
                            false, List.of()).list();
                } catch (RuntimeException e) {
                    // 网关不可用时保留待处理，下一轮自然重试，不抛给调度器
                    log.warn("拉取 P{} 状态 {} 告警失败，本轮跳过：{}", level, status, e.getMessage());
                    failed++;
                    continue;
                }

                for (AlertQueryClient.AlertDto alert : alerts) {
                    // 同一条告警只在一个状态里；跨状态去重是防御（状态在扫描期间被推进时不重复计数）
                    if (!handled.add(alert.alertNo())) {
                        continue;
                    }
                    scanned++;
                    try {
                        LocalDateTime notifiedAt = parseIso(alert.notifiedAt());
                        if (notifiedAt == null) {
                            // 已通知却没有通知时刻属数据异常，跳过并留痕，不猜测计时起点
                            log.warn("告警 {} 状态 {} 但缺少 notified_at，跳过升级判定",
                                    alert.alertNo(), status);
                            failed++;
                            continue;
                        }
                        LocalDateTime deadline = notifiedAt.plusMinutes(policy.afterMinutes());
                        if (now.isBefore(deadline)) {
                            notDue++;
                            continue;
                        }

                        Optional<TicketRepository.ResponseState> ticket =
                                ticketRepository.findResponseState("ALERT", alert.alertNo());
                        if (ticket.isPresent()) {
                            TicketRepository.ResponseState state = ticket.get();
                            if (state.firstResponseAt() != null
                                    || TERMINAL_STATUS.contains(state.status())) {
                                responded++;
                                continue;
                            }
                        }

                        if (escalate(alert, policy, notifiedAt, deadline, ticket.orElse(null), now)) {
                            escalated++;
                        }
                    } catch (RuntimeException e) {
                        failed++;
                        log.error("告警 {} 升级处理失败，继续处理其余告警", alert.alertNo(), e);
                    }
                }
            }
        }

        if (escalated > 0 || failed > 0) {
            log.info("告警升级扫描完成 scanned={} escalated={} responded={} notDue={} failed={}",
                    scanned, escalated, responded, notDue, failed);
        }
        return new ScanResult(scanned, escalated, responded, notDue, failed);
    }

    /**
     * 升级单条告警：先抢唯一键再通知，保证并发与重试下只升级一次。
     *
     * @return true 表示本次确实发起了升级
     */
    private boolean escalate(AlertQueryClient.AlertDto alert, Policy policy,
                             LocalDateTime notifiedAt, LocalDateTime deadline,
                             TicketRepository.ResponseState ticket, LocalDateTime now) {
        List<String> roles = policy.roles().isEmpty() ? props.getEscalationRoles() : policy.roles();
        String ticketNo = ticket == null ? null : ticket.ticketNo();
        String reason = "P" + alert.level() + " 通知后 " + policy.afterMinutes()
                + " 分钟未响应（截止 " + deadline + "）";

        boolean claimed = repo.claim(alert.alertNo(), alert.level(), ticketNo, notifiedAt,
                deadline, now, String.join(",", roles), reason);
        if (!claimed) {
            // 已被其他扫描轮次或并发实例处理，直接跳过（IR-09）
            log.debug("告警 {} 已升级过，跳过", alert.alertNo());
            return false;
        }

        NotifyService.NotifyResult result = notifyService.dispatchEscalation(alert, roles);
        String channels = result.anyDelivered() ? String.join(",", result.delivered()) : "NONE";
        repo.complete(alert.alertNo(), channels, result.anyDelivered() ? "NOTIFIED" : "FAILED");

        if (!result.anyDelivered()) {
            log.error("告警 {} 升级通知全部未送达（跳过 {}），已记录 FAILED 等待人工介入",
                    alert.alertNo(), result.skipped());
        }
        auditService.recordAnonymous("SYSTEM", AuditService.Action.ALERT_ESCALATE,
                "告警 " + alert.alertNo() + " 升级至 " + String.join(",", roles)
                        + "；渠道 " + channels + "；" + reason,
                result.anyDelivered());
        return true;
    }

    // ------------------------------------------------------------------ 策略

    /** 升级策略视图（缺该级别时返回配置兜底结果，便于前端展示「实际生效值」） */
    public record Policy(int level, int afterMinutes, List<String> roles, boolean enabled, String source) {
    }

    private Optional<Policy> resolvePolicy(int level) {
        Optional<AlertEscalationRepository.PolicyRow> row = repo.findPolicy(level);
        if (row.isPresent()) {
            AlertEscalationRepository.PolicyRow r = row.get();
            if (!r.enabled()) {
                return Optional.empty();
            }
            return Optional.of(new Policy(level, r.afterMinutes(), parseRoles(r.escalateRoles()), true, "TABLE"));
        }
        int minutes = props.escalationMinutesOf(level);
        log.warn("升级策略表缺少 P{}，按配置兜底 {} 分钟（-1 表示不升级），请补齐 alert_escalation_policy",
                level, minutes);
        return Optional.of(new Policy(level, minutes, props.getEscalationRoles(), true, "CONFIG"));
    }

    /** 策略列表：0-4 逐级给出实际生效值，前端据此展示配置来源 */
    public List<Policy> policies(CurrentUser user) {
        requirePermission(user, PERM_VIEW);
        List<Policy> out = new ArrayList<>(5);
        for (int level = 0; level <= 4; level++) {
            out.add(resolvePolicy(level).orElse(
                    new Policy(level, -1, List.of(), false, "DISABLED")));
        }
        return out;
    }

    /**
     * 更新某级别升级策略。
     *
     * <p>写操作即「改配置」，按 IR-05 必须入审计；变更前后值一并记录，便于追溯口径变化。</p>
     */
    public void updatePolicy(CurrentUser user, int level, int afterMinutes, String roles, boolean enabled) {
        requirePermission(user, PERM_HANDLE);
        if (level < 0 || level > 4) {
            throw ApiException.badRequest("级别只能是 0-4（P0-P4）");
        }
        if (afterMinutes < -1) {
            throw ApiException.badRequest("升级时限不能小于 -1（-1 表示不升级）");
        }
        List<String> parsed = parseRoles(roles);
        if (afterMinutes >= 0 && parsed.isEmpty() && props.getEscalationRoles().isEmpty()) {
            throw ApiException.badRequest("升级接收角色不能为空（可留空由配置兜底，但配置也为空）");
        }
        String before = repo.findPolicy(level)
                .map(p -> p.afterMinutes() + "min/" + p.escalateRoles() + "/" + p.enabled())
                .orElse("未配置");
        repo.upsertPolicy(level, afterMinutes, String.join(",", parsed), enabled);
        auditService.ok(user, AuditService.Action.CONFIG_CHANGE, "ALERT_ESCALATION_POLICY",
                "P" + level, "升级策略变更 " + before + " → " + afterMinutes + "min/"
                        + String.join(",", parsed) + "/" + enabled);
    }

    public List<AlertEscalationRepository.EscalationRow> escalations(CurrentUser user, int limit) {
        requirePermission(user, PERM_VIEW);
        return repo.listEscalations(limit);
    }

    // ------------------------------------------------------------------ 工具

    private static List<String> parseRoles(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
    }

    private static LocalDateTime parseIso(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(iso), ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static void requirePermission(CurrentUser user, String permission) {
        if (user == null || !user.hasPermission(permission)) {
            throw ApiException.forbidden("缺少权限：" + permission);
        }
    }
}
