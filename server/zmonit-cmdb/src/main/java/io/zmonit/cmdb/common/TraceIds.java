package io.zmonit.cmdb.common;

import org.slf4j.MDC;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 链路追踪标识（CHK-STK-05）。
 *
 * <p>目标：一次告警从进入 Java、经 gRPC 到 Go 收敛、再回到 Java 成单的整段日志
 * 能用一个 id 串起来。约定：</p>
 * <ul>
 *   <li>对外的可读头是 {@code X-Trace-Id}（32 位十六进制），人眼看日志时用它检索；</li>
 *   <li>跨栈传递同时带 W3C {@code traceparent}，Go 侧 go-zero 的 otel 拦截器可直接 Extract；</li>
 *   <li>Java 内部用 MDC 承载，日志 pattern 里 {@code %X{traceId}} 输出。</li>
 * </ul>
 *
 * <p>不使用自增或时间戳作为 id：并发下必须无碰撞，故用 32 位随机十六进制。</p>
 */
public final class TraceIds {

    /** 可读追踪头，同时作为 Java 侧对外回写的响应头 */
    public static final String HEADER = "X-Trace-Id";

    /** W3C 追踪头，用于跨栈（Go 侧 go-zero 按此格式解析） */
    public static final String TRACEPARENT = "traceparent";

    /** 日志 MDC 键，与 logging.pattern 中的 %X{traceId} 对应 */
    public static final String MDC_KEY = "traceId";

    private TraceIds() {
    }

    public static String current() {
        String v = MDC.get(MDC_KEY);
        return v == null ? "" : v;
    }

    public static void put(String traceId) {
        MDC.put(MDC_KEY, traceId);
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    public static String newId() {
        StringBuilder sb = new StringBuilder(32);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        // 两次 long 拼 32 位十六进制，避免逐位取随机数
        sb.append(String.format("%016x", r.nextLong()));
        sb.append(String.format("%016x", r.nextLong()));
        return sb.toString();
    }

    /**
     * 从 traceparent 中取出 trace-id：格式 {@code 00-<32hex>-<16hex>-<flags>}。
     * 非法格式返回空串，由调用方决定是否新建，不做猜测性修复。
     */
    public static String traceIdOf(String traceparent) {
        if (traceparent == null) {
            return "";
        }
        String[] parts = traceparent.trim().split("-");
        if (parts.length != 4) {
            return "";
        }
        String id = parts[1];
        if (id.length() != 32 || !id.chars().allMatch(TraceIds::isHex)) {
            return "";
        }
        return id;
    }

    /** 组装 traceparent；span-id 每次调用随机，本系统不做细分 span，只保证链路可串 */
    public static String traceparent(String traceId) {
        String span = String.format("%016x", ThreadLocalRandom.current().nextLong());
        return "00-" + traceId + "-" + span + "-01";
    }

    /** 只接受 16/32 位十六进制，避免把任意用户输入写进日志与响应头 */
    public static boolean valid(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        String v = id.trim();
        if (v.length() != 16 && v.length() != 32) {
            return false;
        }
        return v.chars().allMatch(TraceIds::isHex);
    }

    private static boolean isHex(int c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}
