package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.mq.AuditEventPublisher;
import io.zmonit.cmdb.repo.AuditRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 审计写入（IR-05，§8.6）。
 *
 * <p>必埋点：登录、关工单、执行脚本、授权变更、修改配置。</p>
 *
 * <p>三条硬约束：</p>
 * <ol>
 *   <li>只写不改不删，本类不提供任何修改/删除方法；</li>
 *   <li>detail 不得包含凭据明文（调用方负责脱敏，本类再做长度截断）；</li>
 *   <li>写审计失败不阻断业务主流程，但必须 ERROR 级留痕到应用日志，避免「审计缺失却无人知」。</li>
 * </ol>
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final int DETAIL_MAX = 900;

    private final AuditRepository repo;
    private final AuditEventPublisher publisher;

    public AuditService(AuditRepository repo, AuditEventPublisher publisher) {
        this.repo = repo;
        this.publisher = publisher;
    }

    /** 动作码常量，避免各处拼字符串导致口径漂移 */
    public static final class Action {
        public static final String LOGIN = "LOGIN";
        public static final String LOGOUT = "LOGOUT";
        public static final String CONFIG_CHANGE = "CONFIG_CHANGE";
        public static final String TICKET_CLOSE = "TICKET_CLOSE";
        public static final String TICKET_TRANSFER = "TICKET_TRANSFER";
        public static final String TICKET_CANCEL = "TICKET_CANCEL";
        public static final String SCRIPT_EXEC = "SCRIPT_EXEC";
        public static final String GRANT_CHANGE = "GRANT_CHANGE";
        public static final String ES_REPORT = "ES_REPORT";
        public static final String ES_ACCEPT = "ES_ACCEPT";
        public static final String SERVICE_REQUEST = "SERVICE_REQUEST";
        public static final String SERVICE_APPROVE = "SERVICE_APPROVE";
        /** 告警未响应升级（FR-OM-08）：升级动作留痕，供复盘「有没有升、升给谁、送达没有」 */
        public static final String ALERT_ESCALATE = "ALERT_ESCALATE";
        /** 审计检索副本重建（CHK-STK-04）：执行类操作，成功与失败都要留痕 */
        public static final String INDEX_REBUILD = "INDEX_REBUILD";

        private Action() {
        }
    }

    public void ok(CurrentUser actor, String action, String targetType, String targetId, String detail) {
        record(actor == null ? 0L : actor.id(),
                actor == null ? "" : actor.displayName(),
                action, targetType, targetId, detail, "OK", now());
    }

    public void fail(CurrentUser actor, String action, String targetType, String targetId, String detail) {
        record(actor == null ? 0L : actor.id(),
                actor == null ? "" : actor.displayName(),
                action, targetType, targetId, detail, "FAIL", now());
    }

    /** 匿名场景（如登录失败只有用户名）单独开口，避免为写审计伪造 CurrentUser */
    public void recordAnonymous(String actorName, String action, String detail, boolean ok) {
        record(0L, actorName == null ? "" : actorName, action, "USER", "",
                detail, ok ? "OK" : "FAIL", now());
    }

    private void record(long actorId, String actorName, String action, String targetType,
                        String targetId, String detail, String result, LocalDateTime at) {
        String safe = detail == null ? "" : detail;
        if (safe.length() > DETAIL_MAX) {
            safe = safe.substring(0, DETAIL_MAX) + "…";
        }
        try {
            long auditId = repo.insert(actorId, actorName, action, targetType, targetId, safe,
                    result, terminal(), at);
            // 顺序不可反：先落主存再投递事件。反过来的话 ES 可能出现主库没有的记录（IR-05 主存唯一真源）
            publisher.publish(auditId, at);
        } catch (RuntimeException e) {
            // 审计失败不阻断业务，但必须显式告警（禁止静默丢审计）
            log.error("审计写入失败 action={} target={}:{} actor={} detail={}",
                    action, targetType, targetId, actorId, safe, e);
        }
    }

    /** 来源终端：优先取请求 IP，非 Web 线程（定时任务）记为 scheduler */
    private String terminal() {
        try {
            if (RequestContextHolder.getRequestAttributes()
                    instanceof ServletRequestAttributes attrs) {
                HttpServletRequest request = attrs.getRequest();
                String forwarded = request.getHeader("X-Forwarded-For");
                if (forwarded != null && !forwarded.isBlank()) {
                    return forwarded.split(",")[0].trim();
                }
                return request.getRemoteAddr();
            }
        } catch (RuntimeException ignored) {
            // 取不到就退回标识，不影响审计内容
        }
        return "scheduler";
    }

    private LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
