package io.zmonit.cmdb.config;

import io.zmonit.cmdb.common.TraceIds;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 入站链路标识（CHK-STK-05）。
 *
 * <p>取值顺序：W3C {@code traceparent} → {@code X-Trace-Id} → 新建。
 * 只接受合法十六进制，非法值一律新建，避免把用户输入原样写进日志（日志注入）。</p>
 *
 * <p>必须最先执行：后续任何过滤器/业务日志都要能取到 traceId。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(TraceFilter.class);

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String traceId = "";
        if (request instanceof HttpServletRequest http) {
            traceId = TraceIds.traceIdOf(http.getHeader(TraceIds.TRACEPARENT));
            if (traceId.isEmpty() && TraceIds.valid(http.getHeader(TraceIds.HEADER))) {
                traceId = http.getHeader(TraceIds.HEADER).trim().toLowerCase();
            }
        }
        if (traceId.isEmpty()) {
            traceId = TraceIds.newId();
        }

        TraceIds.put(traceId);
        if (log.isDebugEnabled() && request instanceof HttpServletRequest http) {
            // 入口打一条：一个 traceId 从这里开始，后续 gRPC 出站与 Go 侧日志按同一 id 串
            log.debug("HTTP 入站 {} {} trace={}", http.getMethod(), http.getRequestURI(), traceId);
        }
        try {
            if (response instanceof HttpServletResponse http) {
                // 回写响应头，便于前端/网关把用户反馈的编号与后台日志对上
                http.setHeader(TraceIds.HEADER, traceId);
            }
            chain.doFilter(request, response);
        } finally {
            TraceIds.clear();
        }
    }
}
