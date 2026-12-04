// 探针查询服务 gRPC 适配层：只做协议转换，业务判定在 logic。
package server

import (
	"context"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
)

// ProbeQueryServer 对内查询服务
type ProbeQueryServer struct {
	cev1.UnimplementedProbeQueryServer
	query *logic.ProbeQuery
}

// NewProbeQueryServer 构造
func NewProbeQueryServer(q *logic.ProbeQuery) *ProbeQueryServer {
	return &ProbeQueryServer{query: q}
}

func (s *ProbeQueryServer) ListProbes(ctx context.Context, req *cev1.ListProbesRequest) (*cev1.ListProbesResponse, error) {
	return s.query.ListProbes(ctx, req)
}

func (s *ProbeQueryServer) GetProbe(ctx context.Context, req *cev1.GetProbeRequest) (*cev1.ProbeView, error) {
	return s.query.GetProbe(ctx, req)
}

func (s *ProbeQueryServer) Stats(ctx context.Context, req *cev1.ProbeStatsRequest) (*cev1.ProbeStatsResponse, error) {
	return s.query.Stats(ctx, req)
}
