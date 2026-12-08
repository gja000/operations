// 监控查询 gRPC 适配层：只做协议转换，取数与聚合在 logic。
package server

import (
	"context"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
)

// MonitorQueryServer 监控观测对内服务
type MonitorQueryServer struct {
	cev1.UnimplementedMonitorQueryServer
	monitor *logic.Monitor
}

// NewMonitorQueryServer 构造
func NewMonitorQueryServer(m *logic.Monitor) *MonitorQueryServer {
	return &MonitorQueryServer{monitor: m}
}

func (s *MonitorQueryServer) ListViews(ctx context.Context, req *cev1.ListViewsRequest) (*cev1.ListViewsResponse, error) {
	return s.monitor.ListViews(ctx, req.GetEnabledOnly())
}

func (s *MonitorQueryServer) ListDashboards(ctx context.Context, req *cev1.ListDashboardsRequest) (*cev1.ListDashboardsResponse, error) {
	return s.monitor.ListDashboards(ctx, req.GetEnabledOnly())
}

func (s *MonitorQueryServer) QuerySeries(ctx context.Context, req *cev1.QuerySeriesRequest) (*cev1.QuerySeriesResponse, error) {
	return s.monitor.QuerySeries(ctx, req)
}

func (s *MonitorQueryServer) QueryLatest(ctx context.Context, req *cev1.QueryLatestRequest) (*cev1.QueryLatestResponse, error) {
	return s.monitor.QueryLatest(ctx, req)
}

func (s *MonitorQueryServer) QueryOverview(ctx context.Context, req *cev1.QueryOverviewRequest) (*cev1.QueryOverviewResponse, error) {
	return s.monitor.QueryOverview(ctx, req)
}
