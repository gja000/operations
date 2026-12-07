package io.zmonit.cmdb.grpc;

import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.zmonit.cmdb.common.TraceIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 入站 gRPC 接收链路标识（CHK-STK-05）。
 *
 * <p>无上游标识时（例如 Go 侧定时拉快照没有 HTTP 入口）新建一个，
 * 保证服务端日志始终可串，不出现"这条日志属于哪个请求"无法回答的情况。</p>
 *
 * <p>MDC 在同一线程内可见，{@code onComplete/onCancel} 时清理，避免线程复用串号。</p>
 */
public class TraceServerInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(TraceServerInterceptor.class);

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                                                                 Metadata headers,
                                                                 ServerCallHandler<ReqT, RespT> next) {
        String traceId = headers.get(TraceClientInterceptor.TRACE_ID_KEY);
        if (!TraceIds.valid(traceId)) {
            traceId = TraceIds.traceIdOf(headers.get(TraceClientInterceptor.TRACEPARENT_KEY));
        }
        if (traceId.isEmpty()) {
            traceId = TraceIds.newId();
        }
        TraceIds.put(traceId);
        log.debug("gRPC 入站 method={} trace={}", call.getMethodDescriptor().getFullMethodName(), traceId);

        ServerCall.Listener<ReqT> delegate;
        try {
            delegate = next.startCall(call, headers);
        } catch (RuntimeException e) {
            TraceIds.clear();
            throw e;
        }
        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(delegate) {
            @Override
            public void onComplete() {
                try {
                    super.onComplete();
                } finally {
                    TraceIds.clear();
                }
            }

            @Override
            public void onCancel() {
                try {
                    super.onCancel();
                } finally {
                    TraceIds.clear();
                }
            }
        };
    }
}
