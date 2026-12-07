package main

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/cache"
	"github.com/gja000/operations/server/zmonit-agent/internal/client"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
	"github.com/gja000/operations/server/zmonit-agent/internal/executor"
)

// fakeGateway 网关桩：用于覆盖断网、上报顺序、超时等真实联调难复现的分支
type fakeGateway struct {
	now       time.Time
	reportErr error
	calls     []string
	reports   []client.Report
	acks      []ackCall
	events    []*cev1.AgentEvent
}

type ackCall struct {
	taskID  string
	success bool
	summary string
	errCode string
}

func (f *fakeGateway) Register(context.Context) error  { return nil }
func (f *fakeGateway) Heartbeat(context.Context) error { return nil }

func (f *fakeGateway) PullTasks(context.Context, int32) ([]*cev1.TaskSpec, error) {
	return nil, nil
}

func (f *fakeGateway) AckTask(_ context.Context, taskID string, success bool, summary, errCode string) error {
	f.calls = append(f.calls, "ack")
	f.acks = append(f.acks, ackCall{taskID: taskID, success: success, summary: summary, errCode: errCode})
	return nil
}

func (f *fakeGateway) Report(_ context.Context, r client.Report) error {
	if f.reportErr != nil {
		return f.reportErr
	}
	f.calls = append(f.calls, "report")
	f.reports = append(f.reports, r)
	return nil
}

func (f *fakeGateway) ReportEvents(_ context.Context, events []*cev1.AgentEvent) error {
	f.calls = append(f.calls, "events")
	f.events = append(f.events, events...)
	return nil
}

func (f *fakeGateway) Now() time.Time {
	if f.now.IsZero() {
		return time.Now().UTC()
	}
	return f.now
}

func (f *fakeGateway) HeartbeatEvery() time.Duration { return time.Second }
func (f *fakeGateway) CollectEvery() time.Duration   { return time.Minute }
func (f *fakeGateway) PollEvery() time.Duration      { return time.Second }

func newTestAgent(t *testing.T, gw gateway, maxBytes int64) *agent {
	t.Helper()
	ck, err := cache.New(t.TempDir(), maxBytes, 20)
	if err != nil {
		t.Fatalf("初始化缓存失败: %v", err)
	}
	return &agent{
		cfg:   config.Config{ProbeID: "probe-test-01", CacheMaxBytes: maxBytes},
		gw:    gw,
		cache: ck,
		opts:  executor.Options{Evictor: ck},
	}
}

// 断网时采集结果必须落缓存，只有入缓存也失败才算丢数据（FR-CE-12 / IR-08）
func TestRunTaskCachesReportWhenUploadFails(t *testing.T) {
	gw := &fakeGateway{reportErr: errors.New("网关不可达")}
	a := newTestAgent(t, gw, 1<<20)

	a.runTask(context.Background(), &cev1.TaskSpec{
		TaskId:   "task-offline-1",
		TaskType: "COLLECT",
		Params:   `{"items":["mem"]}`,
	})

	entries, err := a.cache.List(10)
	if err != nil {
		t.Fatalf("读取缓存失败: %v", err)
	}
	if len(entries) != 1 {
		t.Fatalf("应缓存 1 条待补传记录，实际 %d 条", len(entries))
	}
	if entries[0].Record.TaskID != "task-offline-1" {
		t.Errorf("缓存记录任务标识错误: %s", entries[0].Record.TaskID)
	}
	if entries[0].Record.DedupKey == "" {
		t.Error("缓存记录缺少 dedup_key，补传会被网关拒收")
	}
	if len(gw.acks) != 1 || !gw.acks[0].success {
		t.Fatalf("数据已入缓存时任务应回成功，实际 acks=%+v", gw.acks)
	}
}

// 先上报再回报：顺序颠倒会在上报失败时丢掉补传机会
func TestRunTaskReportsBeforeAck(t *testing.T) {
	gw := &fakeGateway{}
	a := newTestAgent(t, gw, 1<<20)

	a.runTask(context.Background(), &cev1.TaskSpec{
		TaskId:   "task-order-1",
		TaskType: "COLLECT",
		Params:   `{"items":["mem"]}`,
	})

	if len(gw.calls) < 2 {
		t.Fatalf("调用次数不足: %v", gw.calls)
	}
	if gw.calls[0] != "report" || gw.calls[1] != "ack" {
		t.Errorf("期望顺序 report→ack，实际 %v", gw.calls)
	}
	entries, _ := a.cache.List(10)
	if len(entries) != 0 {
		t.Errorf("上报成功不应残留缓存，实际 %d 条", len(entries))
	}
}

// 已过截止时间的任务不执行，直接以 TIMEOUT 回报，避免留半成品
func TestRunTaskRejectsExpiredDeadline(t *testing.T) {
	gw := &fakeGateway{now: time.Now().UTC()}
	a := newTestAgent(t, gw, 1<<20)

	a.runTask(context.Background(), &cev1.TaskSpec{
		TaskId:     "task-expired-1",
		TaskType:   "COLLECT",
		Params:     `{"items":["mem"]}`,
		DeadlineAt: time.Now().Add(-time.Minute).UnixMilli(),
	})

	if len(gw.reports) != 0 {
		t.Errorf("过期任务不应产生上报，实际 %d 条", len(gw.reports))
	}
	if len(gw.acks) != 1 {
		t.Fatalf("应回报 1 次，实际 %d 次", len(gw.acks))
	}
	if gw.acks[0].errCode != executor.ErrTimeout {
		t.Errorf("过期任务应以 %s 回报，实际 %s", executor.ErrTimeout, gw.acks[0].errCode)
	}
}

// 补传按最旧优先，成功后删除缓存；失败则保留剩余记录等下一轮
func TestFlushCacheSendsAndRemoves(t *testing.T) {
	gw := &fakeGateway{}
	a := newTestAgent(t, gw, 1<<20)

	for i := 0; i < 3; i++ {
		if err := a.cache.Put(cache.Record{
			TaskID:      "task-cache",
			CollectType: "metric",
			Payload:     `{"cpu_percent":1}`,
			DedupKey:    "k-" + string(rune('a'+i)),
			CollectedAt: time.Now().UTC().UnixMilli() + int64(i),
		}); err != nil {
			t.Fatalf("写缓存失败: %v", err)
		}
	}

	if err := a.flushCache(context.Background()); err != nil {
		t.Fatalf("补传失败: %v", err)
	}
	if len(gw.reports) != 3 {
		t.Fatalf("应补传 3 条，实际 %d 条", len(gw.reports))
	}
	for _, r := range gw.reports {
		if !r.FromCache {
			t.Error("补传记录必须标记 from_cache=true，便于统计补传量")
		}
	}
	entries, _ := a.cache.List(10)
	if len(entries) != 0 {
		t.Errorf("补传成功后缓存应清空，实际残留 %d 条", len(entries))
	}
}

// 补传中断时不得删除未发出的记录（宁可重复投递，也不丢数据）
func TestFlushCacheKeepsRecordsWhenGatewayDown(t *testing.T) {
	gw := &fakeGateway{reportErr: errors.New("网关不可达")}
	a := newTestAgent(t, gw, 1<<20)

	if err := a.cache.Put(cache.Record{
		TaskID: "task-cache", CollectType: "metric", Payload: `{}`,
		DedupKey: "k-down", CollectedAt: time.Now().UTC().UnixMilli(),
	}); err != nil {
		t.Fatalf("写缓存失败: %v", err)
	}

	if err := a.flushCache(context.Background()); err == nil {
		t.Fatal("网关不可达时补传应返回错误")
	}
	entries, _ := a.cache.List(10)
	if len(entries) != 1 {
		t.Errorf("补传失败必须保留记录，实际残留 %d 条", len(entries))
	}
}

// event_key 必须稳定（重试不重复留痕）且不超列宽 128
func TestNewAgentEventKeyStableAndBounded(t *testing.T) {
	at := time.Date(2026, 12, 5, 8, 0, 0, 0, time.UTC)
	e := executor.Event{Type: "SELF_HEAL", Action: "evict_cache", OccurredAt: at}

	first := newAgentEvent("probe-test-01", e)
	second := newAgentEvent("probe-test-01", e)
	if first.GetEventKey() != second.GetEventKey() {
		t.Error("同一事件重复生成的 event_key 必须一致，否则网关幂等失效")
	}
	if len(first.GetEventKey()) > 128 {
		t.Errorf("event_key 超长: %d", len(first.GetEventKey()))
	}

	e.OccurredAt = at.Add(time.Minute)
	if third := newAgentEvent("probe-test-01", e); third.GetEventKey() == first.GetEventKey() {
		t.Error("不同时刻的事件必须生成不同 event_key，否则会被误判重复")
	}
}

// 任务驱动的采集必须用任务参数里的采集项，而不是探针本地默认项（FR-CE-02）。
// 这是「按设备类型/采集项下发」的落地点：服务端指定什么就采什么。
func TestRunTaskCollectFollowsTaskItems(t *testing.T) {
	gw := &fakeGateway{}
	a := newTestAgent(t, gw, 1<<20)

	a.runTask(context.Background(), &cev1.TaskSpec{
		TaskId:   "task-collect-1",
		TaskType: "COLLECT",
		Params:   `{"items":["mem"]}`,
	})

	if len(gw.reports) != 1 {
		t.Fatalf("应上报 1 条采集结果，实际 %d 条", len(gw.reports))
	}
	r := gw.reports[0]
	if r.TaskID != "task-collect-1" {
		t.Errorf("结果必须按任务标识关联，实际 %q", r.TaskID)
	}
	if r.CollectType != "metric" {
		t.Errorf("默认采集类型应为 metric，实际 %q", r.CollectType)
	}
	if r.DedupKey == "" {
		t.Error("缺少 dedup_key，补传会被网关拒收")
	}
	if !strings.Contains(r.Payload, "mem") {
		t.Errorf("上报载荷应包含任务指定的采集项 mem: %s", r.Payload)
	}
	if len(gw.acks) != 1 || !gw.acks[0].success {
		t.Fatalf("采集成功后应回报成功，实际 acks=%+v", gw.acks)
	}
	if !strings.Contains(gw.acks[0].summary, "[mem]") {
		t.Errorf("回报摘要应体现任务参数里的采集项，实际 %q（说明用了本地默认项）", gw.acks[0].summary)
	}
}

// 缓存达上限淘汰后必须留痕（FR-CE-11 不静默丢数）
func TestEnforceCacheLimitReportsEvent(t *testing.T) {
	gw := &fakeGateway{}
	a := newTestAgent(t, gw, 200)

	for i := 0; i < 4; i++ {
		if err := a.cache.Put(cache.Record{
			TaskID:      "task-evict",
			CollectType: "metric",
			Payload:     `{"payload":"0123456789012345678901234567890123456789012345678901234567890123456789"}`,
			DedupKey:    "k-evict-" + string(rune('a'+i)),
			CollectedAt: time.Now().UTC().UnixMilli() + int64(i),
		}); err != nil {
			t.Fatalf("写缓存失败: %v", err)
		}
	}

	a.enforceCacheLimit(context.Background())

	if len(gw.events) != 1 {
		t.Fatalf("淘汰后应上报 1 条留痕事件，实际 %d 条", len(gw.events))
	}
	if gw.events[0].GetEventType() != "CACHE_EVICT" {
		t.Errorf("事件类型应为 CACHE_EVICT，实际 %s", gw.events[0].GetEventType())
	}
}
