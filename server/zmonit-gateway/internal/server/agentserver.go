// Package server gRPC 服务实现，只做协议适配，业务判定全部下沉到 logic。
package server

import (
	"context"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
)

// AgentGatewayServer 探针接入服务
type AgentGatewayServer struct {
	cev1.UnimplementedAgentGatewayServer
	gateway *logic.Gateway
}

// NewAgentGatewayServer 构造
func NewAgentGatewayServer(g *logic.Gateway) *AgentGatewayServer {
	return &AgentGatewayServer{gateway: g}
}

func (s *AgentGatewayServer) Register(ctx context.Context, req *cev1.RegisterRequest) (*cev1.RegisterResponse, error) {
	return s.gateway.Register(ctx, req)
}

func (s *AgentGatewayServer) Heartbeat(ctx context.Context, req *cev1.HeartbeatRequest) (*cev1.HeartbeatResponse, error) {
	return s.gateway.Heartbeat(ctx, req)
}

func (s *AgentGatewayServer) Report(ctx context.Context, req *cev1.ReportRequest) (*cev1.ReportResponse, error) {
	return s.gateway.Report(ctx, req)
}

func (s *AgentGatewayServer) PullTasks(ctx context.Context, req *cev1.PullTasksRequest) (*cev1.PullTasksResponse, error) {
	return s.gateway.PullTasks(ctx, req)
}

func (s *AgentGatewayServer) AckTask(ctx context.Context, req *cev1.AckTaskRequest) (*cev1.AckTaskResponse, error) {
	return s.gateway.AckTask(ctx, req)
}

func (s *AgentGatewayServer) ReportEvents(ctx context.Context, req *cev1.ReportEventsRequest) (*cev1.ReportEventsResponse, error) {
	return s.gateway.ReportEvents(ctx, req)
}
