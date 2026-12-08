// Package logic 监控观测业务逻辑（FR-OM-01~05）。
//
// 职责边界（AGENTS.md §0.9）：metric_* 三表属主在本网关，Java 侧「监控观测」
// 只经 MonitorQuery gRPC 只读；本包不做权限判定，只接受调用方下推的数据范围。
package logic

import (
	"context"
	"encoding/json"
	"fmt"
	"math"
	"sort"
	"strings"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// Monitor 监控观测逻辑
type Monitor struct {
	cfg config.Config
	st  *store.Store
}

// NewMonitor 构造
func NewMonitor(cfg config.Config, st *store.Store) *Monitor {
	return &Monitor{cfg: cfg, st: st}
}

// agentSnapshot 探针上报载荷中与指标相关的字段。
//
// 用指针区分「未采到」与「采到且为 0」：collector 单项失败时不写该字段，
// 此时不应落一个假的 0 值污染曲线（§0.8 数据采集：解析失败保留原始片段）。
type agentSnapshot struct {
	Hostname        string   `json:"hostname"`
	CPUPercent      *float64 `json:"cpu_percent"`
	MemUsedPercent  *float64 `json:"mem_used_percent"`
	DiskUsedPercent *float64 `json:"disk_used_percent"`
	NetBytesSent    *float64 `json:"net_bytes_sent"`
	NetBytesRecv    *float64 `json:"net_bytes_recv"`
}

// metricExtractor 指标提取器
type metricExtractor struct {
	metric string
	unit   string
	get    func(*agentSnapshot) *float64
}

// metricExtractors 采集载荷到指标键的映射。
// 新增指标只改这里与 monitor_view 配置，不在查询侧写死口径。
var metricExtractors = []metricExtractor{
	{"cpu_usage", "%", func(s *agentSnapshot) *float64 { return s.CPUPercent }},
	{"mem_used_percent", "%", func(s *agentSnapshot) *float64 { return s.MemUsedPercent }},
	{"disk_used_percent", "%", func(s *agentSnapshot) *float64 { return s.DiskUsedPercent }},
	{"net_bytes_sent", "bytes", func(s *agentSnapshot) *float64 { return s.NetBytesSent }},
	{"net_bytes_recv", "bytes", func(s *agentSnapshot) *float64 { return s.NetBytesRecv }},
}

// IngestFromReport 把一次采集上报解析为指标聚合行。
//
// 只处理 collect_type=metric 的上报；解析失败不阻断上报主流程（原文已落
// ce_collect_report.payload，可事后回溯重放），由调用方决定是否记录告警。
func (m *Monitor) IngestFromReport(ctx context.Context, probeID, sourceIP, collectType, payload string, collectedAt time.Time) error {
	if !m.cfg.MetricIngestEnabled {
		return nil
	}
	if collectType != "" && collectType != "metric" {
		return nil
	}

	var snap agentSnapshot
	if err := json.Unmarshal([]byte(payload), &snap); err != nil {
		return fmt.Errorf("指标载荷解析失败: %w", err)
	}

	aggSec := m.cfg.MetricAggregateSec
	sampleAt := collectedAt.UTC().Truncate(time.Duration(aggSec) * time.Second)

	written := 0
	for _, ex := range metricExtractors {
		v := ex.get(&snap)
		if v == nil {
			continue
		}
		if math.IsNaN(*v) || math.IsInf(*v, 0) {
			// 异常数值不落库，避免污染聚合与阈值判定
			continue
		}
		sample := store.MetricSample{
			ProbeID:     probeID,
			SourceIP:    sourceIP,
			Hostname:    snap.Hostname,
			Metric:      ex.metric,
			Unit:        ex.unit,
			ValueAvg:    *v,
			ValueMax:    *v,
			ValueMin:    *v,
			SampleCount: 1,
			SampleAt:    sampleAt,
		}
		if err := m.st.UpsertMetricSample(ctx, sample); err != nil {
			return fmt.Errorf("指标落库失败 metric=%s: %w", ex.metric, err)
		}
		written++
	}
	if written == 0 {
		return fmt.Errorf("载荷中无可识别指标项")
	}
	logx.WithContext(ctx).Infof("指标落库 probe_id=%s window=%s metrics=%d", probeID, sampleAt.Format(time.RFC3339), written)
	return nil
}

// ListViews 视图口径
func (m *Monitor) ListViews(ctx context.Context, enabledOnly bool) (*cev1.ListViewsResponse, error) {
	views, err := m.st.ListMetricViews(ctx, enabledOnly)
	if err != nil {
		logx.WithContext(ctx).Errorf("查询监控视图失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询监控视图失败")
	}
	resp := &cev1.ListViewsResponse{}
	for _, v := range views {
		resp.List = append(resp.List, &cev1.MonitorView{
			ViewCode:       v.ViewCode,
			ViewName:       v.ViewName,
			Metric:         v.Metric,
			Unit:           v.Unit,
			Agg:            v.Agg,
			WarnThreshold:  nullFloat(v.WarnThreshold.Valid, v.WarnThreshold.Float64),
			CritThreshold:  nullFloat(v.CritThreshold.Valid, v.CritThreshold.Float64),
			HasWarn:        v.WarnThreshold.Valid,
			HasCrit:        v.CritThreshold.Valid,
			HigherIsWorse:  v.HigherIsWorse,
			SortNo:         int32(v.SortNo),
			Description:    v.Description,
		})
	}
	return resp, nil
}

// ListDashboards 大盘配置
func (m *Monitor) ListDashboards(ctx context.Context, enabledOnly bool) (*cev1.ListDashboardsResponse, error) {
	ds, err := m.st.ListMetricDashboards(ctx, enabledOnly)
	if err != nil {
		logx.WithContext(ctx).Errorf("查询监控大盘失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询监控大盘失败")
	}
	resp := &cev1.ListDashboardsResponse{}
	for _, d := range ds {
		resp.List = append(resp.List, &cev1.Dashboard{
			DashCode:  d.DashCode,
			DashName:  d.DashName,
			ViewCodes: splitCodes(d.ViewCodes),
			IsDefault: d.IsDefault,
			Remark:    d.Remark,
		})
	}
	return resp, nil
}

// QuerySeries 指标曲线。
//
// 数据已是聚合窗口粒度；请求 step 更大时在此做二次分桶，
// 保证「一分钟能查一天」（1440 点）而不是把原始点全量返回。
func (m *Monitor) QuerySeries(ctx context.Context, req *cev1.QuerySeriesRequest) (*cev1.QuerySeriesResponse, error) {
	if req.GetMetric() == "" {
		return nil, status.Error(codes.InvalidArgument, "metric 不可为空")
	}
	if req.GetScopeRestricted() && len(req.GetScopeIps()) == 0 {
		// 受限但无白名单：明确返回空集，禁止退化为全量（IR-10）
		return &cev1.QuerySeriesResponse{Metric: req.GetMetric()}, nil
	}

	view, err := m.viewByMetric(ctx, req.GetMetric())
	if err != nil {
		return nil, err
	}

	to := time.Now().UTC()
	if req.GetToTs() > 0 {
		to = time.UnixMilli(req.GetToTs()).UTC()
	}
	from := to.Add(-time.Duration(m.cfg.MetricDefaultSeriesSec) * time.Second)
	if req.GetFromTs() > 0 {
		from = time.UnixMilli(req.GetFromTs()).UTC()
	}
	if !from.Before(to) {
		return nil, status.Error(codes.InvalidArgument, "from_ts 必须早于 to_ts")
	}

	// 多取一条用于判定是否截断：截断数要如实回报，不能静默裁剪让用户误判为数据缺失
	maxPoints := m.cfg.MetricSeriesMaxPoints
	rows, err := m.st.QueryMetricSeries(ctx, store.SeriesFilter{
		Metric:   req.GetMetric(),
		ProbeID:  req.GetProbeId(),
		SourceIP: req.GetSourceIp(),
		From:     from,
		To:       to,
		Scope:    scopeOf(req.GetScopeRestricted(), req.GetScopeIps()),
		MaxRows:  maxPoints + 1,
	})
	if err != nil {
		logx.WithContext(ctx).Errorf("查询指标曲线失败 metric=%s err=%v", req.GetMetric(), err)
		return nil, status.Error(codes.Internal, "查询指标曲线失败")
	}
	truncated := 0
	if len(rows) > maxPoints {
		truncated = len(rows) - maxPoints
		rows = rows[:maxPoints]
	}

	agg := req.GetAgg()
	if agg == "" && view != nil {
		agg = view.Agg
	}
	if agg == "" {
		agg = "AVG"
	}

	step := time.Duration(req.GetStepSec()) * time.Second
	if step <= 0 {
		step = time.Duration(m.cfg.MetricAggregateSec) * time.Second
	}

	points := bucketSeries(rows, step, agg, view)
	return &cev1.QuerySeriesResponse{
		Metric:    req.GetMetric(),
		Unit:      unitOf(view),
		Points:    points,
		Truncated: int64(truncated),
	}, nil
}

// QueryLatest 各主机最新指标（资产与拓扑着色）
func (m *Monitor) QueryLatest(ctx context.Context, req *cev1.QueryLatestRequest) (*cev1.QueryLatestResponse, error) {
	if req.GetScopeRestricted() && len(req.GetScopeIps()) == 0 {
		return &cev1.QueryLatestResponse{}, nil
	}
	within := time.Duration(req.GetWithinSec()) * time.Second
	if within <= 0 {
		within = time.Duration(m.cfg.MetricLatestWindowSec) * time.Second
	}

	metrics := req.GetMetrics()
	views, err := m.st.ListMetricViews(ctx, true)
	if err != nil {
		logx.WithContext(ctx).Errorf("查询监控视图失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询监控视图失败")
	}
	if len(metrics) == 0 {
		for _, v := range views {
			metrics = append(metrics, v.Metric)
		}
	}

	rows, err := m.st.QueryLatestMetrics(ctx, store.LatestFilter{
		Metrics:  metrics,
		Within:   within,
		Scope:    scopeOf(req.GetScopeRestricted(), req.GetScopeIps()),
		MaxHosts: m.cfg.MetricSeriesMaxPoints,
	})
	if err != nil {
		logx.WithContext(ctx).Errorf("查询最新指标失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询最新指标失败")
	}

	byMetric := indexViews(views)
	resp := &cev1.QueryLatestResponse{}
	hosts := map[string]struct{}{}
	for _, r := range rows {
		hosts[r.ProbeID] = struct{}{}
		resp.List = append(resp.List, &cev1.HostMetric{
			ProbeId:  r.ProbeID,
			SourceIp: r.SourceIP,
			Hostname: r.Hostname,
			CiNo:     r.CiNo,
			Metric:   r.Metric,
			Unit:     r.Unit,
			Value:    r.Value,
			SampleAt: r.SampleAt.UnixMilli(),
			Level:    levelOf(r.Value, byMetric[r.Metric]),
		})
	}
	resp.TotalHosts = int64(len(hosts))
	return resp, nil
}

// QueryOverview 大盘概览：一次返回各视图的整体情况与告警台数。
func (m *Monitor) QueryOverview(ctx context.Context, req *cev1.QueryOverviewRequest) (*cev1.QueryOverviewResponse, error) {
	if req.GetScopeRestricted() && len(req.GetScopeIps()) == 0 {
		return &cev1.QueryOverviewResponse{}, nil
	}
	within := time.Duration(req.GetWithinSec()) * time.Second
	if within <= 0 {
		within = time.Duration(m.cfg.MetricOverviewWindowSec) * time.Second
	}

	views, err := m.st.ListMetricViews(ctx, true)
	if err != nil {
		logx.WithContext(ctx).Errorf("查询监控视图失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询监控视图失败")
	}
	metrics := make([]string, 0, len(views))
	for _, v := range views {
		metrics = append(metrics, v.Metric)
	}
	scope := scopeOf(req.GetScopeRestricted(), req.GetScopeIps())

	overview, err := m.st.QueryMetricOverview(ctx, scope, within, metrics)
	if err != nil {
		logx.WithContext(ctx).Errorf("统计大盘概览失败 err=%v", err)
		return nil, status.Error(codes.Internal, "统计大盘概览失败")
	}
	perHost, err := m.st.QueryHostMetricAverages(ctx, scope, within, metrics)
	if err != nil {
		logx.WithContext(ctx).Errorf("统计主机指标失败 err=%v", err)
		return nil, status.Error(codes.Internal, "统计主机指标失败")
	}

	// 逐主机分档，避免把「整体均值正常但个别机器爆表」算成健康
	warnCnt := map[string]int64{}
	critCnt := map[string]int64{}
	byMetric := indexViews(views)
	for _, h := range perHost {
		switch levelOf(h.Value, byMetric[h.Metric]) {
		case 2:
			critCnt[h.Metric]++
		case 1:
			warnCnt[h.Metric]++
		}
	}

	ovMap := map[string]store.OverviewRow{}
	for _, o := range overview {
		ovMap[o.Metric] = o
	}

	resp := &cev1.QueryOverviewResponse{HasData: len(overview) > 0}
	var earliest int64
	for _, v := range views {
		o, ok := ovMap[v.Metric]
		stat := &cev1.ViewStat{
			ViewCode: v.ViewCode,
			ViewName: v.ViewName,
			Metric:   v.Metric,
			Unit:     v.Unit,
			WarnCount: warnCnt[v.Metric],
			CritCount: critCnt[v.Metric],
		}
		if ok {
			stat.AvgValue = round2(o.AvgValue)
			stat.MaxValue = round2(o.MaxValue)
			stat.MinValue = round2(o.MinValue)
			stat.HostCount = o.HostCount
			stat.UpdatedAt = o.UpdatedAt.UnixMilli()
			if earliest == 0 || o.UpdatedAt.UnixMilli() < earliest {
				earliest = o.UpdatedAt.UnixMilli()
			}
		}
		resp.List = append(resp.List, stat)
	}

	// 主机总数按 perHost 去重，与视图的 HostCount 口径不同（同一主机多指标）
	hostSet := map[string]struct{}{}
	for _, h := range perHost {
		hostSet[h.ProbeID] = struct{}{}
	}
	resp.TotalHosts = int64(len(hostSet))
	resp.DataFrom = earliest
	return resp, nil
}

// ---------------------------------------------------------------- 内部工具

func (m *Monitor) viewByMetric(ctx context.Context, metric string) (*store.MetricView, error) {
	views, err := m.st.ListMetricViews(ctx, false)
	if err != nil {
		logx.WithContext(ctx).Errorf("查询监控视图失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询监控视图失败")
	}
	for i := range views {
		if views[i].Metric == metric {
			return &views[i], nil
		}
	}
	// 未配置视图的指标仍然可查，只是没有单位与阈值
	return nil, nil
}

func indexViews(views []store.MetricView) map[string]*store.MetricView {
	out := make(map[string]*store.MetricView, len(views))
	for i := range views {
		out[views[i].Metric] = &views[i]
	}
	return out
}

// levelOf 按视图阈值判定档位：0 正常 / 1 警告 / 2 严重。
// 阈值方向由 higher_is_worse 决定，禁止在代码里假定「越大越差」。
func levelOf(v float64, view *store.MetricView) int32 {
	if view == nil {
		return 0
	}
	if view.HigherIsWorse {
		if view.CritThreshold.Valid && v >= view.CritThreshold.Float64 {
			return 2
		}
		if view.WarnThreshold.Valid && v >= view.WarnThreshold.Float64 {
			return 1
		}
		return 0
	}
	if view.CritThreshold.Valid && v <= view.CritThreshold.Float64 {
		return 2
	}
	if view.WarnThreshold.Valid && v <= view.WarnThreshold.Float64 {
		return 1
	}
	return 0
}

// bucketSeries 按 step 二次分桶聚合。
//
// 返回丢弃点数（>0 表示超出点数上限被截断）而非静默裁剪：
// 前端须显式提示「数据已抽样」，否则用户会误判为采集缺失。
func bucketSeries(rows []store.SeriesRow, step time.Duration, agg string, view *store.MetricView) []*cev1.SeriesPoint {
	if len(rows) == 0 {
		return nil
	}

	type bucket struct {
		ts      time.Time
		sum     float64
		max     float64
		min     float64
		count   int
	}

	buckets := make(map[int64]*bucket, len(rows))
	order := make([]int64, 0, len(rows))

	for _, r := range rows {
		start := r.SampleAt.Truncate(step)
		key := start.UnixMilli()
		b, ok := buckets[key]
		if !ok {
			b = &bucket{ts: start, max: r.Max, min: r.Min}
			buckets[key] = b
			order = append(order, key)
		}
		b.sum += r.Avg
		b.count++
		if r.Max > b.max {
			b.max = r.Max
		}
		if r.Min < b.min {
			b.min = r.Min
		}
	}

	sort.Slice(order, func(i, j int) bool { return order[i] < order[j] })

	points := make([]*cev1.SeriesPoint, 0, len(order))
	for _, key := range order {
		b := buckets[key]
		var v float64
		switch agg {
		case "MAX":
			v = b.max
		case "MIN":
			v = b.min
		default:
			v = b.sum / float64(b.count)
		}
		v = round2(v)
		points = append(points, &cev1.SeriesPoint{
			Ts:    key,
			Value: v,
			Level: levelOf(v, view),
		})
	}
	return points
}

func nullFloat(valid bool, v float64) float64 {
	if !valid {
		return 0
	}
	return v
}

func unitOf(view *store.MetricView) string {
	if view == nil {
		return ""
	}
	return view.Unit
}

func scopeOf(restricted bool, ips []string) store.MetricScope {
	return store.MetricScope{Restricted: restricted, IPs: ips}
}

func splitCodes(s string) []string {
	if s == "" {
		return nil
	}
	parts := strings.Split(s, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}

func round2(v float64) float64 {
	return math.Round(v*100) / 100
}
