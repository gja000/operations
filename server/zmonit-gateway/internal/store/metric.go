package store

import (
	"context"
	"database/sql"
	"strings"
	"time"
)

// 监控观测数据访问（FR-OM-01~05）。
//
// 属主：metric_sample / monitor_view / monitor_dashboard 归采集网关，
// Java 侧只经 gRPC 读取（AGENTS.md §0.9），禁止直连。
//
// 方言与写法约束（§0.10）：显式列名禁止 SELECT *；值一律参数绑定；
// 时间一律 UTC；聚合与阈值口径来自 monitor_view，不在 SQL 里写死常数。

// MetricSample 单个聚合窗口的指标结果
type MetricSample struct {
	ProbeID     string
	SourceIP    string
	Hostname    string
	CiNo        string
	Metric      string
	Unit        string
	ValueAvg    float64
	ValueMax    float64
	ValueMin    float64
	SampleCount int
	SampleAt    time.Time
}

// MetricView 监控视图口径
type MetricView struct {
	ViewCode       string
	ViewName       string
	Metric         string
	Unit           string
	Agg            string
	WarnThreshold  sql.NullFloat64
	CritThreshold  sql.NullFloat64
	HigherIsWorse  bool
	SortNo         int
	Description    string
}

// MetricDashboard 大盘配置
type MetricDashboard struct {
	DashCode  string
	DashName  string
	ViewCodes string
	IsDefault bool
	Remark    string
}

// MetricScope 数据可见范围条件（由 Java 换算成 IP 白名单下推，IR-10）
type MetricScope struct {
	Restricted bool
	IPs        []string
}

// metricScopeCond 生成范围条件。
// 受限且白名单为空时返回 "1 = 0"，禁止退化为"不过滤"（IR-10）。
func metricScopeCond(scope MetricScope, column string) (string, []any) {
	if !scope.Restricted {
		return "", nil
	}
	if len(scope.IPs) == 0 {
		return "1 = 0", nil
	}
	args := make([]any, 0, len(scope.IPs))
	for _, ip := range scope.IPs {
		args = append(args, ip)
	}
	return column + " IN (" + probePlaceholders(len(scope.IPs)) + ")", args
}

// UpsertMetricSample 写入一个聚合窗口的指标。
//
// IR-09 幂等：同一 (probe_id, metric, sample_at) 只允许一行，重复上报与断网补传
// 走合并更新（均值按样本数加权、峰值取大、谷值取小），不产生重复数据点。
func (s *Store) UpsertMetricSample(ctx context.Context, m MetricSample) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO metric_sample
		     (probe_id, source_ip, hostname, ci_no, metric, unit,
		      value_avg, value_max, value_min, sample_count, sample_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
		 ON DUPLICATE KEY UPDATE
		     value_avg    = (value_avg * sample_count + VALUES(value_avg)) / (sample_count + 1),
		     value_max    = GREATEST(value_max, VALUES(value_max)),
		     value_min    = LEAST(value_min, VALUES(value_min)),
		     sample_count = sample_count + 1,
		     source_ip    = VALUES(source_ip),
		     hostname     = VALUES(hostname),
		     ci_no        = IF(ci_no = '', VALUES(ci_no), ci_no),
		     unit         = VALUES(unit)`,
		m.ProbeID, m.SourceIP, m.Hostname, m.CiNo, m.Metric, m.Unit,
		m.ValueAvg, m.ValueMax, m.ValueMin, m.SampleAt.UTC())
	if err != nil {
		return err
	}
	return nil
}

// ListMetricViews 视图口径列表
func (s *Store) ListMetricViews(ctx context.Context, enabledOnly bool) ([]MetricView, error) {
	query := `SELECT view_code, view_name, metric, unit, agg, warn_threshold, crit_threshold,
	                 higher_is_worse, sort_no, description
	            FROM monitor_view`
	if enabledOnly {
		query += " WHERE enabled = 1"
	}
	query += " ORDER BY sort_no ASC, id ASC"

	rows, err := s.db.QueryContext(ctx, query)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []MetricView
	for rows.Next() {
		var v MetricView
		if err := rows.Scan(&v.ViewCode, &v.ViewName, &v.Metric, &v.Unit, &v.Agg,
			&v.WarnThreshold, &v.CritThreshold, &v.HigherIsWorse, &v.SortNo, &v.Description); err != nil {
			return nil, err
		}
		out = append(out, v)
	}
	return out, rows.Err()
}

// ListMetricDashboards 大盘配置列表
func (s *Store) ListMetricDashboards(ctx context.Context, enabledOnly bool) ([]MetricDashboard, error) {
	query := `SELECT dash_code, dash_name, view_codes, is_default, remark FROM monitor_dashboard`
	if enabledOnly {
		query += " WHERE enabled = 1"
	}
	query += " ORDER BY is_default DESC, id ASC"

	rows, err := s.db.QueryContext(ctx, query)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []MetricDashboard
	for rows.Next() {
		var d MetricDashboard
		if err := rows.Scan(&d.DashCode, &d.DashName, &d.ViewCodes, &d.IsDefault, &d.Remark); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

// SeriesRow 曲线原始点（按窗口聚合前的库内行）
type SeriesRow struct {
	SampleAt time.Time
	Avg      float64
	Max      float64
	Min      float64
}

// SeriesFilter 曲线查询条件
type SeriesFilter struct {
	Metric   string
	ProbeID  string
	SourceIP string
	From     time.Time
	To       time.Time
	Scope    MetricScope
	MaxRows  int
}

// QueryMetricSeries 取时间区间内的聚合行，按时间升序。
// 不做二次分桶，分桶由 logic 层按请求 step 处理，保证通道层只负责取数。
func (s *Store) QueryMetricSeries(ctx context.Context, f SeriesFilter) ([]SeriesRow, error) {
	conds := []string{"metric = ?", "sample_at >= ?", "sample_at <= ?"}
	args := []any{f.Metric, f.From.UTC(), f.To.UTC()}

	if f.ProbeID != "" {
		conds = append(conds, "probe_id = ?")
		args = append(args, f.ProbeID)
	}
	if f.SourceIP != "" {
		conds = append(conds, "source_ip = ?")
		args = append(args, f.SourceIP)
	}
	scopeCond, scopeArgs := metricScopeCond(f.Scope, "source_ip")
	if scopeCond != "" {
		conds = append(conds, scopeCond)
		args = append(args, scopeArgs...)
	}

	limit := f.MaxRows
	if limit <= 0 {
		limit = 5000
	}
	args = append(args, limit)

	query := `SELECT sample_at, value_avg, value_max, value_min
	            FROM metric_sample
	           WHERE ` + strings.Join(conds, " AND ") + `
	           ORDER BY sample_at ASC
	           LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []SeriesRow
	for rows.Next() {
		var r SeriesRow
		if err := rows.Scan(&r.SampleAt, &r.Avg, &r.Max, &r.Min); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// LatestRow 某探针某指标的最新值
type LatestRow struct {
	ProbeID  string
	SourceIP string
	Hostname string
	CiNo     string
	Metric   string
	Unit     string
	Value    float64
	SampleAt time.Time
}

// LatestFilter 最新值查询条件
type LatestFilter struct {
	Metrics  []string
	Within   time.Duration
	Scope    MetricScope
	MaxHosts int
}

// QueryLatestMetrics 取每台探针每个指标在时间窗内的最新聚合行。
// 用于资产列表与拓扑视图着色，不做逐台多次查询（避免 N+1）。
func (s *Store) QueryLatestMetrics(ctx context.Context, f LatestFilter) ([]LatestRow, error) {
	since := time.Now().UTC().Add(-f.Within)

	conds := []string{"sample_at >= ?"}
	args := []any{since}
	if len(f.Metrics) > 0 {
		conds = append(conds, "metric IN ("+probePlaceholders(len(f.Metrics))+")")
		for _, m := range f.Metrics {
			args = append(args, m)
		}
	}
	scopeCond, scopeArgs := metricScopeCond(f.Scope, "source_ip")
	if scopeCond != "" {
		conds = append(conds, scopeCond)
		args = append(args, scopeArgs...)
	}
	where := strings.Join(conds, " AND ")

	limit := f.MaxHosts
	if limit <= 0 {
		limit = 5000
	}

	// 先按 (probe_id, metric) 取窗口内最新时间，再回表取该时间点的值。
	query := `SELECT m.probe_id, m.source_ip, m.hostname, m.ci_no, m.metric, m.unit,
	                 m.value_avg, m.sample_at
	            FROM metric_sample m
	            JOIN (
	                  SELECT probe_id, metric, MAX(sample_at) AS mx
	                    FROM metric_sample
	                   WHERE ` + where + `
	                   GROUP BY probe_id, metric
	                 ) t
	              ON m.probe_id = t.probe_id AND m.metric = t.metric AND m.sample_at = t.mx
	           ORDER BY m.probe_id ASC, m.metric ASC
	           LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, append(args, limit)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []LatestRow
	for rows.Next() {
		var r LatestRow
		if err := rows.Scan(&r.ProbeID, &r.SourceIP, &r.Hostname, &r.CiNo,
			&r.Metric, &r.Unit, &r.Value, &r.SampleAt); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// OverviewRow 单个指标在统计窗口内的整体情况
type OverviewRow struct {
	Metric    string
	AvgValue  float64
	MaxValue  float64
	MinValue  float64
	HostCount int64
	UpdatedAt time.Time
}

// HostMetricRow 按 (metric, probe) 聚合的窗口均值，供阈值分档统计
type HostMetricRow struct {
	Metric  string
	ProbeID string
	Value   float64
}

// QueryMetricOverview 大盘概览：按指标汇总整体均值/峰值/谷值与主机数。
func (s *Store) QueryMetricOverview(ctx context.Context, scope MetricScope, within time.Duration, metrics []string) ([]OverviewRow, error) {
	since := time.Now().UTC().Add(-within)

	conds := []string{"sample_at >= ?"}
	args := []any{since}
	if len(metrics) > 0 {
		conds = append(conds, "metric IN ("+probePlaceholders(len(metrics))+")")
		for _, m := range metrics {
			args = append(args, m)
		}
	}
	scopeCond, scopeArgs := metricScopeCond(scope, "source_ip")
	if scopeCond != "" {
		conds = append(conds, scopeCond)
		args = append(args, scopeArgs...)
	}

	query := `SELECT metric, AVG(value_avg), MAX(value_max), MIN(value_min),
	                 COUNT(DISTINCT probe_id), MAX(sample_at)
	            FROM metric_sample
	           WHERE ` + strings.Join(conds, " AND ") + `
	           GROUP BY metric`

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []OverviewRow
	for rows.Next() {
		var r OverviewRow
		if err := rows.Scan(&r.Metric, &r.AvgValue, &r.MaxValue, &r.MinValue,
			&r.HostCount, &r.UpdatedAt); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// QueryHostMetricAverages 取每台探针每个指标在窗口内的均值，供阈值分档统计。
func (s *Store) QueryHostMetricAverages(ctx context.Context, scope MetricScope, within time.Duration, metrics []string) ([]HostMetricRow, error) {
	since := time.Now().UTC().Add(-within)

	conds := []string{"sample_at >= ?"}
	args := []any{since}
	if len(metrics) > 0 {
		conds = append(conds, "metric IN ("+probePlaceholders(len(metrics))+")")
		for _, m := range metrics {
			args = append(args, m)
		}
	}
	scopeCond, scopeArgs := metricScopeCond(scope, "source_ip")
	if scopeCond != "" {
		conds = append(conds, scopeCond)
		args = append(args, scopeArgs...)
	}

	query := `SELECT metric, probe_id, AVG(value_avg)
	            FROM metric_sample
	           WHERE ` + strings.Join(conds, " AND ") + `
	           GROUP BY metric, probe_id`

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []HostMetricRow
	for rows.Next() {
		var r HostMetricRow
		if err := rows.Scan(&r.Metric, &r.ProbeID, &r.Value); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}
