package tracex

import (
	"context"
	"strings"
	"testing"

	"google.golang.org/grpc"
	"google.golang.org/grpc/metadata"
)

func TestNewReturns32Hex(t *testing.T) {
	id := New()
	if len(id) != 32 || !Valid(id) {
		t.Fatalf("New 应返回 32 位十六进制，实际 %q", id)
	}
	if New() == id {
		t.Fatal("两次生成的追踪号不应相同")
	}
}

func TestValidRejectsForeignInput(t *testing.T) {
	// 日志注入防护：非十六进制或长度不符一律不接受
	for _, bad := range []string{"", "abc", "zzzzzzzzzzzzzzzz", "1234567890abcdef0"} {
		if Valid(bad) {
			t.Fatalf("%q 不应被判为合法追踪号", bad)
		}
	}
	if !Valid("0123456789abcdef0123456789abcdef") {
		t.Fatal("32 位十六进制应合法")
	}
}

func TestTraceIDOf(t *testing.T) {
	const id = "0123456789abcdef0123456789abcdef"
	if got := TraceIDOf("00-" + id + "-00f067aa0ba902b7-01"); got != id {
		t.Fatalf("应解析出 trace-id，实际 %q", got)
	}
	for _, bad := range []string{"", "00-xyz-00f067aa0ba902b7-01", "01-abc-01"} {
		if got := TraceIDOf(bad); got != "" {
			t.Fatalf("非法 traceparent %q 应返回空串，实际 %q", bad, got)
		}
	}
}

func TestServerInterceptorKeepsUpstreamTraceID(t *testing.T) {
	const id = "aaaabbbbccccddddeeeeffff00001111"
	md := metadata.Pairs(HeaderTraceID, id)
	ctx := metadata.NewIncomingContext(context.Background(), md)

	var seen string
	_, err := UnaryServerInterceptor()(ctx, "req", &grpc.UnaryServerInfo{FullMethod: "/ce.v1.AlertQuery/List"},
		func(ctx context.Context, _ any) (any, error) {
			seen = FromContext(ctx)
			return nil, nil
		})
	if err != nil {
		t.Fatalf("拦截器不应返回错误：%v", err)
	}
	if seen != id {
		t.Fatalf("入站应沿用上游 traceId，实际 %q", seen)
	}
}

func TestServerInterceptorFallsBackToTraceparent(t *testing.T) {
	const id = "11112222333344445555666677778888"
	md := metadata.Pairs(HeaderTraceparent, "00-"+id+"-00f067aa0ba902b7-01")
	ctx := metadata.NewIncomingContext(context.Background(), md)

	var seen string
	_, _ = UnaryServerInterceptor()(ctx, "req", &grpc.UnaryServerInfo{FullMethod: "/ce.v1.Topology/Export"},
		func(ctx context.Context, _ any) (any, error) {
			seen = FromContext(ctx)
			return nil, nil
		})
	if seen != id {
		t.Fatalf("无 x-trace-id 时应从 traceparent 取，实际 %q", seen)
	}
}

func TestServerInterceptorGeneratesWhenAbsent(t *testing.T) {
	var seen string
	_, _ = UnaryServerInterceptor()(context.Background(), "req",
		&grpc.UnaryServerInfo{FullMethod: "/ce.v1.Monitor/Query"},
		func(ctx context.Context, _ any) (any, error) {
			seen = FromContext(ctx)
			return nil, nil
		})
	if !Valid(seen) {
		t.Fatalf("无上游标识时应新建合法追踪号，实际 %q", seen)
	}
}

func TestClientInterceptorInjectsBothHeaders(t *testing.T) {
	const id = "deadbeefdeadbeefdeadbeefdeadbeef"
	ctx := WithID(context.Background(), id)

	var got metadata.MD
	err := UnaryClientInterceptor()(ctx, "/cmdb.v1.TopologyQuery/ExportTopology", nil, nil, nil,
		func(ctx context.Context, _ string, _, _ any, _ *grpc.ClientConn, _ ...grpc.CallOption) error {
			got, _ = metadata.FromOutgoingContext(ctx)
			return nil
		})
	if err != nil {
		t.Fatalf("出站拦截器不应返回错误：%v", err)
	}
	if v := got.Get(HeaderTraceID); len(v) == 0 || v[0] != id {
		t.Fatalf("应注入 x-trace-id=%s，实际 %v", id, v)
	}
	tp := got.Get(HeaderTraceparent)
	if len(tp) == 0 || !strings.HasPrefix(tp[0], "00-"+id+"-") {
		t.Fatalf("应注入匹配的 traceparent，实际 %v", tp)
	}
}

func TestClientInterceptorGeneratesWhenAbsent(t *testing.T) {
	var got metadata.MD
	_ = UnaryClientInterceptor()(context.Background(), "/cmdb.v1.TopologyQuery/ExportTopology", nil, nil, nil,
		func(ctx context.Context, _ string, _, _ any, _ *grpc.ClientConn, _ ...grpc.CallOption) error {
			got, _ = metadata.FromOutgoingContext(ctx)
			return nil
		})
	v := got.Get(HeaderTraceID)
	if len(v) == 0 || !Valid(v[0]) {
		t.Fatalf("无上下文时应新建并注入合法追踪号，实际 %v", v)
	}
}
