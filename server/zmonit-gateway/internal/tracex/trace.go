// Package tracex 提供跨栈链路标识的读取、传递与打点（CHK-STK-05）。
//
// 约定与 Java 侧一致：
//   - 可读头 x-trace-id（32 位十六进制），人眼检索用；
//   - W3C traceparent 同时透传，便于后续接入 otel；
//   - 入站没有标识时新建，出站没有则新建后再发，保证每段都有 id 可查。
//
// 说明：go-zero 的 logx.WithContext 只输出它自己认识的 span 字段，
// 本包不修改全局日志格式，入口/出站两处显式记录 trace_id，
// 其余日志由 logx 的 trace 字段承担（两者可并存）。
package tracex

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"strings"

	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc"
	"google.golang.org/grpc/metadata"
)

const (
	// HeaderTraceID 可读追踪头
	HeaderTraceID = "x-trace-id"
	// HeaderTraceparent W3C 追踪头
	HeaderTraceparent = "traceparent"
)

type ctxKey struct{}

// New 生成 32 位十六进制追踪号（16 字节随机，不使用时间戳，避免并发碰撞）。
func New() string {
	buf := make([]byte, 16)
	if _, err := rand.Read(buf); err != nil {
		return ""
	}
	return hex.EncodeToString(buf)
}

// FromContext 读取当前追踪号，不存在返回空串。
func FromContext(ctx context.Context) string {
	if ctx == nil {
		return ""
	}
	if v, ok := ctx.Value(ctxKey{}).(string); ok {
		return v
	}
	return ""
}

// WithID 把追踪号放入上下文。
func WithID(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, ctxKey{}, id)
}

// Valid 只接受 16/32 位十六进制，避免把任意输入写进日志。
func Valid(id string) bool {
	v := strings.TrimSpace(id)
	if len(v) != 16 && len(v) != 32 {
		return false
	}
	_, err := hex.DecodeString(v)
	return err == nil
}

// TraceIDOf 从 traceparent（00-<32hex>-<16hex>-<flags>）取 trace-id，非法返回空串。
func TraceIDOf(traceparent string) string {
	parts := strings.Split(strings.TrimSpace(traceparent), "-")
	if len(parts) != 4 || len(parts[1]) != 32 || !Valid(parts[1]) {
		return ""
	}
	return parts[1]
}

func traceparent(id string) string {
	span := make([]byte, 8)
	if _, err := rand.Read(span); err != nil {
		return ""
	}
	return "00-" + id + "-" + hex.EncodeToString(span) + "-01"
}

func first(vals []string) string {
	if len(vals) == 0 {
		return ""
	}
	return vals[0]
}

// UnaryServerInterceptor 入站取追踪号：x-trace-id → traceparent → 新建。
func UnaryServerInterceptor() grpc.UnaryServerInterceptor {
	return func(ctx context.Context, req any, info *grpc.UnaryServerInfo,
		handler grpc.UnaryHandler) (any, error) {
		id := ""
		if md, ok := metadata.FromIncomingContext(ctx); ok {
			id = first(md.Get(HeaderTraceID))
			if !Valid(id) {
				id = TraceIDOf(first(md.Get(HeaderTraceparent)))
			}
		}
		if id == "" {
			id = New()
		}
		ctx = WithID(ctx, id)
		logx.WithContext(ctx).Infof("gRPC 入站 method=%s trace_id=%s", info.FullMethod, id)
		return handler(ctx, req)
	}
}

// UnaryClientInterceptor 出站带上追踪号；上下文里没有就新建，保证下游一定有可查的 id。
func UnaryClientInterceptor() grpc.UnaryClientInterceptor {
	return func(ctx context.Context, method string, req, reply any, cc *grpc.ClientConn,
		invoker grpc.UnaryInvoker, opts ...grpc.CallOption) error {
		id := FromContext(ctx)
		if id == "" {
			id = New()
			if id == "" {
				return invoker(ctx, method, req, reply, cc, opts...)
			}
			ctx = WithID(ctx, id)
		}
		pairs := []string{HeaderTraceID, id}
		if tp := traceparent(id); tp != "" {
			pairs = append(pairs, HeaderTraceparent, tp)
		}
		out, _ := metadata.FromOutgoingContext(ctx)
		ctx = metadata.NewOutgoingContext(ctx, metadata.Join(out, metadata.Pairs(pairs...)))
		logx.WithContext(ctx).Infof("gRPC 出站 method=%s trace_id=%s", method, id)
		return invoker(ctx, method, req, reply, cc, opts...)
	}
}
