package logic

import (
	"database/sql"
	"testing"
	"time"

	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
)

// TestLevelOf 阈值档位判定：方向由视图配置决定，不得假定「越大越差」。
func TestLevelOf(t *testing.T) {
	usage := &store.MetricView{
		ViewCode:      "cpu",
		HigherIsWorse: true,
		WarnThreshold: sql.NullFloat64{Float64: 85, Valid: true},
		CritThreshold: sql.NullFloat64{Float64: 95, Valid: true},
	}
	headroom := &store.MetricView{
		ViewCode:      "disk_free",
		HigherIsWorse: false,
		WarnThreshold: sql.NullFloat64{Float64: 20, Valid: true},
		CritThreshold: sql.NullFloat64{Float64: 10, Valid: true},
	}

	cases := []struct {
		name string
		v    float64
		view *store.MetricView
		want int32
	}{
		{"使用率正常", 60, usage, 0},
		{"使用率刚好警告", 85, usage, 1},
		{"使用率严重", 99, usage, 2},
		{"剩余量正常", 50, headroom, 0},
		{"剩余量刚好警告", 20, headroom, 1},
		{"剩余量严重", 5, headroom, 2},
		{"无视图不判定", 99, nil, 0},
	}
	for _, c := range cases {
		if got := levelOf(c.v, c.view); got != c.want {
			t.Fatalf("%s: levelOf(%v)=%d, want %d", c.name, c.v, got, c.want)
		}
	}
}

// TestLevelOfNoThreshold 未配置阈值的视图永远视为正常（如网络吞吐只观察趋势）。
func TestLevelOfNoThreshold(t *testing.T) {
	view := &store.MetricView{ViewCode: "net", HigherIsWorse: true}
	if got := levelOf(1e12, view); got != 0 {
		t.Fatalf("未配置阈值时不应判定为告警，got=%d", got)
	}
}

// TestBucketSeries 二次分桶：请求粒度大于库内粒度时按桶聚合，点数应减少且顺序稳定。
func TestBucketSeries(t *testing.T) {
	base := time.Date(2026, 12, 5, 10, 0, 0, 0, time.UTC)
	rows := []store.SeriesRow{
		{SampleAt: base, Avg: 10, Max: 12, Min: 8},
		{SampleAt: base.Add(time.Minute), Avg: 20, Max: 24, Min: 16},
		{SampleAt: base.Add(2 * time.Minute), Avg: 30, Max: 33, Min: 27},
		{SampleAt: base.Add(5 * time.Minute), Avg: 40, Max: 44, Min: 36},
	}

	view := &store.MetricView{
		HigherIsWorse: true,
		WarnThreshold: sql.NullFloat64{Float64: 85, Valid: true},
	}

	// 5 分钟分桶：前 3 条落同一桶，取均值 20，峰值 33
	points := bucketSeries(rows, 5*time.Minute, "AVG", view)
	if len(points) != 2 {
		t.Fatalf("期望 2 个桶，实际 %d", len(points))
	}
	if points[0].Value != 20 {
		t.Fatalf("第一桶均值期望 20，实际 %v", points[0].Value)
	}
	if points[1].Value != 40 {
		t.Fatalf("第二桶均值期望 40，实际 %v", points[1].Value)
	}

	// 同一批数据按 MAX 聚合时取桶内峰值
	maxPoints := bucketSeries(rows, 5*time.Minute, "MAX", view)
	if maxPoints[0].Value != 33 {
		t.Fatalf("第一桶峰值期望 33，实际 %v", maxPoints[0].Value)
	}

	// 桶内顺序必须按时间升序，前端曲线依赖该顺序
	if !(points[0].Ts < points[1].Ts) {
		t.Fatalf("桶未按时间升序返回: %d >= %d", points[0].Ts, points[1].Ts)
	}
}

// TestBucketSeriesEmpty 无数据时返回空切片而非 nil 之外的异常，前端据此显示「暂无采集数据」。
func TestBucketSeriesEmpty(t *testing.T) {
	if got := bucketSeries(nil, time.Minute, "AVG", nil); got != nil {
		t.Fatalf("空输入应返回 nil，实际 %v", got)
	}
}

// TestSplitCodes 大盘 view_codes 解析：容忍空格与空段，顺序保持。
func TestSplitCodes(t *testing.T) {
	got := splitCodes("cpu, mem ,, disk")
	want := []string{"cpu", "mem", "disk"}
	if len(got) != len(want) {
		t.Fatalf("长度不符 got=%v want=%v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("第 %d 项不符 got=%v want=%v", i, got, want)
		}
	}
	if splitCodes("") != nil {
		t.Fatal("空串应返回 nil")
	}
}
