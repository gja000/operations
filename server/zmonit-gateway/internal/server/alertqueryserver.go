// 告警服务 gRPC 适配层：只做协议转换，收敛与判定在 logic。
package server

import (
	"context"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
)

// AlertQueryServer 告警对内服务
type AlertQueryServer struct {
	cev1.UnimplementedAlertQueryServer
	alerts *logic.Alert
}

// NewAlertQueryServer 构造
func NewAlertQueryServer(a *logic.Alert) *AlertQueryServer {
	return &AlertQueryServer{alerts: a}
}

func (s *AlertQueryServer) IngestAlert(ctx context.Context, req *cev1.IngestAlertRequest) (*cev1.IngestAlertResponse, error) {
	return s.alerts.Ingest(ctx, req)
}

func (s *AlertQueryServer) ListAlerts(ctx context.Context, req *cev1.ListAlertsRequest) (*cev1.ListAlertsResponse, error) {
	return s.alerts.List(ctx, req)
}

func (s *AlertQueryServer) GetAlert(ctx context.Context, req *cev1.GetAlertRequest) (*cev1.AlertView, error) {
	return s.alerts.Get(ctx, req.GetAlertNo())
}

func (s *AlertQueryServer) AlertStats(ctx context.Context, req *cev1.AlertStatsRequest) (*cev1.AlertStatsResponse, error) {
	return s.alerts.Stats(ctx, req)
}

func (s *AlertQueryServer) ListPendingAlerts(ctx context.Context, req *cev1.ListPendingAlertsRequest) (*cev1.ListAlertsResponse, error) {
	return s.alerts.ListPending(ctx, req.GetLimit())
}

func (s *AlertQueryServer) MarkAlertNotified(ctx context.Context, req *cev1.MarkNotifiedRequest) (*cev1.MarkAck, error) {
	return s.alerts.MarkNotified(ctx, req)
}

func (s *AlertQueryServer) MarkAlertTicketed(ctx context.Context, req *cev1.MarkTicketedRequest) (*cev1.MarkAck, error) {
	return s.alerts.MarkTicketed(ctx, req)
}
