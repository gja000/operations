package io.zmonit.cmdb.grpc;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.zmonit.cmdb.common.TraceIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 出站 gRPC 透传链路标识（CHK-STK-05）。
 *
 * <p>同时带 {@code x-trace-id}（可读）与 {@code traceparent}（W3C，Go 侧 go-zero 的
 * otel 拦截器按此解析）。metadata 键必须小写，这是 gRPC 的硬约束。</p>
 */
public class TraceClientInterceptor implements ClientInterceptor {

    private static final Logger log = LoggerFactory.getLogger(TraceClientInterceptor.class);

    public static final Metadata.Key<String> TRACE_ID_KEY =
            Metadata.Key.of("x-trace-id", Metadata.ASCII_STRING_MARSHALLER);

    public static final Metadata.Key<String> TRACEPARENT_KEY =
            Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(MethodDescriptor<ReqT, RespT> method,
                                                               CallOptions callOptions,
                                                               Channel next) {
        String traceId = TraceIds.current();
        ClientCall<ReqT, RespT> call = next.newCall(method, callOptions);
        if (traceId.isEmpty()) {
            // 无追踪上下文（如定时任务线程未打标）时不编造，保持透明
            return call;
        }
        return new ForwardingClientCall.SimpleForwardingClientCall<>(call) {
            @Override
            public void start(Listener<RespT> responseListener, Metadata headers) {
                headers.put(TRACE_ID_KEY, traceId);
                headers.put(TRACEPARENT_KEY, TraceIds.traceparent(traceId));
                log.debug("gRPC 出站 {} trace={}", method.getFullMethodName(), traceId);
                super.start(responseListener, headers);
            }
        };
    }
}
