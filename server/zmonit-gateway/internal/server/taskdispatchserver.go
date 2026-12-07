// 任务下发 gRPC 适配层：只做协议转换，建任务与读回执在 logic。
package server

import (
	"context"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
)

// TaskDispatchServer 任务通道对内服务
type TaskDispatchServer struct {
	cev1.UnimplementedTaskDispatchServer
	gateway *logic.Gateway
}

// NewTaskDispatchServer 构造
func NewTaskDispatchServer(g *logic.Gateway) *TaskDispatchServer {
	return &TaskDispatchServer{gateway: g}
}

func (s *TaskDispatchServer) CreateTask(ctx context.Context, req *cev1.CreateTaskRequest) (*cev1.TaskView, error) {
	return s.gateway.DispatchTask(ctx, req)
}

func (s *TaskDispatchServer) ListTasks(ctx context.Context, req *cev1.ListTasksRequest) (*cev1.ListTasksResponse, error) {
	return s.gateway.ListTasks(ctx, req)
}

func (s *TaskDispatchServer) ListReports(ctx context.Context, req *cev1.ListReportsRequest) (*cev1.ListReportsResponse, error) {
	return s.gateway.ListReports(ctx, req)
}
