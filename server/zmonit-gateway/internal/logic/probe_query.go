package logic

import (
	"context"
	"encoding/json"
	"errors"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// ProbeQuery 探针对内查询。
//
// 供 OM/CE 管理端经 gRPC 读取探针台账；ce_probe 属主为本服务，
// Java 侧不直连数据库（AGENTS.md §0.9）。
type ProbeQuery struct {
	cfg config.Config
	st  *store.Store
}

// NewProbeQuery 构造
func NewProbeQuery(cfg config.Config, st *store.Store) *ProbeQuery {
	return &ProbeQuery{cfg: cfg, st: st}
}

// ListProbes 分页查询探针台账
func (q *ProbeQuery) ListProbes(ctx context.Context, req *cev1.ListProbesRequest) (*cev1.ListProbesResponse, error) {
	pageNo := req.GetPageNo()
	if pageNo <= 0 {
		pageNo = 1
	}
	pageSize := req.GetPageSize()
	if pageSize <= 0 {
		pageSize = int64(q.cfg.DefaultPageSize)
	}
	// 服务端强制上限，防止前端传入超大 pageSize 打满数据库（AGENTS.md §0.10）
	if max := int64(q.cfg.ProbeQueryMaxPageSize); max > 0 && pageSize > max {
		pageSize = max
	}

	filter := store.ProbeFilter{
		GroupName:       req.GetGroupName(),
		Status:          req.GetStatus(),
		Keyword:         req.GetKeyword(),
		PageNo:          pageNo,
		PageSize:        pageSize,
		ScopeRestricted: req.GetScopeRestricted(),
		ScopeIPs:        req.GetScopeIps(),
	}

	total, err := q.st.CountProbes(ctx, filter)
	if err != nil {
		logx.WithContext(ctx).Errorf("探针计数失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询探针失败")
	}

	resp := &cev1.ListProbesResponse{Total: total, PageNo: pageNo, PageSize: pageSize}
	if total == 0 {
		return resp, nil
	}

	rows, err := q.st.ListProbes(ctx, filter)
	if err != nil {
		logx.WithContext(ctx).Errorf("探针列表查询失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询探针失败")
	}
	for i := range rows {
		resp.List = append(resp.List, toProbeView(&rows[i]))
	}
	return resp, nil
}

// GetProbe 查询单个探针
func (q *ProbeQuery) GetProbe(ctx context.Context, req *cev1.GetProbeRequest) (*cev1.ProbeView, error) {
	if req.GetProbeId() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id 不可为空")
	}
	row, err := q.st.GetProbeRow(ctx, req.GetProbeId())
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			return nil, status.Error(codes.NotFound, "探针不存在")
		}
		logx.WithContext(ctx).Errorf("探针详情查询失败 probe_id=%s err=%v", req.GetProbeId(), err)
		return nil, status.Error(codes.Internal, "查询探针失败")
	}
	return toProbeView(row), nil
}

// Stats 在线/离线统计，用于管理端概览卡片
func (q *ProbeQuery) Stats(ctx context.Context, req *cev1.ProbeStatsRequest) (*cev1.ProbeStatsResponse, error) {
	// Status 显式置 -1（不限），否则零值会被当作"仅离线"，与列表口径不一致。
	filter := store.ProbeFilter{
		GroupName:       req.GetGroupName(),
		Status:          -1,
		ScopeRestricted: req.GetScopeRestricted(),
		ScopeIPs:        req.GetScopeIps(),
	}
	total, online, offline, err := q.st.ProbeStats(ctx, filter)
	if err != nil {
		logx.WithContext(ctx).Errorf("探针统计失败 err=%v", err)
		return nil, status.Error(codes.Internal, "统计探针失败")
	}
	return &cev1.ProbeStatsResponse{Total: total, Online: online, Offline: offline}, nil
}

// toProbeView 存储行转视图；时间统一转 UTC 毫秒，未发生则为 0。
func toProbeView(r *store.ProbeRow) *cev1.ProbeView {
	view := &cev1.ProbeView{
		ProbeId:      r.ProbeID,
		Hostname:     r.Hostname,
		Ip:           r.IP,
		Os:           r.OS,
		Arch:         r.Arch,
		AgentVersion: r.AgentVersion,
		GroupName:    r.GroupName,
		Status:       int32(r.Status),
		Tags:         parseTags(r.TagsJSON),
	}
	if r.LastHeartbeatAt != nil {
		view.LastHeartbeatAt = r.LastHeartbeatAt.UTC().UnixMilli()
	}
	if !r.RegisteredAt.IsZero() {
		view.RegisteredAt = r.RegisteredAt.UTC().UnixMilli()
	}
	if r.OfflineNotifiedAt != nil {
		view.OfflineNotifiedAt = r.OfflineNotifiedAt.UTC().UnixMilli()
	}
	return view
}

// parseTags 解析标签 JSON；解析失败返回空表而非报错，避免单条脏数据影响列表。
func parseTags(raw string) map[string]string {
	if raw == "" || raw == "{}" {
		return nil
	}
	out := map[string]string{}
	if err := json.Unmarshal([]byte(raw), &out); err != nil {
		return nil
	}
	return out
}
