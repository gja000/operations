package executor

import (
	"context"
	"strings"
	"testing"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
)

// fakeEvictor 记录是否被调用，用来证明「未达阈值时不执行任何破坏性动作」。
type fakeEvictor struct {
	calls int
	n     int
	freed int64
	err   error
}

func (f *fakeEvictor) EnforceLimit() (int, int64, error) {
	f.calls++
	return f.n, f.freed, f.err
}

func selfHealCfg(enabled bool) config.Config {
	return config.Config{
		SelfHealEnabled:       enabled,
		SelfHealDiskThreshold: 90,
		UpgradeMaxBytes:       1 << 20,
		CacheMaxBytes:         1 << 20,
	}
}

// 未达阈值时只能留痕，不能真的删东西（FR-CE-06「未达阈值不产生删除」）
func TestSelfHealSkipsWhenUnderThreshold(t *testing.T) {
	ev := &fakeEvictor{}
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "SELF_HEAL",
		Params:   `{"action":"evict_cache","threshold":101}`,
	}, selfHealCfg(true), Options{Evictor: ev}, time.Now())

	if !out.Success {
		t.Fatalf("未达阈值应判成功（跳过），实际失败: %s", out.Summary)
	}
	if ev.calls != 0 {
		t.Fatalf("未达阈值时不得执行清理，实际调用 %d 次", ev.calls)
	}
	if len(out.Events) != 1 {
		t.Fatalf("跳过也要留痕，事件数=%d", len(out.Events))
	}
	e := out.Events[0]
	if e.Result != "SKIPPED" {
		t.Errorf("事件结果应为 SKIPPED，实际 %s", e.Result)
	}
	if e.Source != "TIMER" {
		t.Errorf("无任务标识的巡检来源应为 TIMER，实际 %s", e.Source)
	}
	if !strings.Contains(e.Detail, "未执行清理") {
		t.Errorf("详情应说明未执行清理，实际 %q", e.Detail)
	}
}

// 达阈值时执行清理并留痕：条数与释放字节必须出现在详情里（可复盘删了多少）
func TestSelfHealEvictsAndRecordsDetail(t *testing.T) {
	ev := &fakeEvictor{n: 7, freed: 4096}
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "SELF_HEAL",
		Params:   `{"action":"evict_cache","threshold":1}`,
	}, selfHealCfg(true), Options{Evictor: ev}, time.Now())

	if !out.Success {
		t.Fatalf("达阈值应执行成功: %s", out.Summary)
	}
	if ev.calls != 1 {
		t.Fatalf("应调用清理器 1 次，实际 %d", ev.calls)
	}
	if len(out.Events) != 1 || out.Events[0].Result != "SUCCESS" {
		t.Fatalf("应产生 1 条 SUCCESS 事件: %+v", out.Events)
	}
	detail := out.Events[0].Detail
	if !strings.Contains(detail, "7 条") || !strings.Contains(detail, "4096 字节") {
		t.Errorf("详情应含清理条数与释放字节，实际 %q", detail)
	}
}

// 白名单外的动作直接拒绝：探针不得执行重启服务这类有外部副作用的动作（FR-CE-06）
func TestSelfHealRejectsActionOutsideWhitelist(t *testing.T) {
	ev := &fakeEvictor{}
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "SELF_HEAL",
		Params:   `{"action":"restart_service"}`,
	}, selfHealCfg(true), Options{Evictor: ev}, time.Now())

	if out.Success {
		t.Fatal("白名单外动作必须拒绝，不能判成功")
	}
	if out.ErrorCode != ErrUnsupported {
		t.Errorf("错误码应为 %s，实际 %s", ErrUnsupported, out.ErrorCode)
	}
	if ev.calls != 0 {
		t.Error("拒绝时不得触碰清理器")
	}
}

// 关闭自愈后：收到任务也只上报不执行，开关由探针自己兜住（不信任服务端是否已关策略）
func TestSelfHealDisabledOnlyReports(t *testing.T) {
	ev := &fakeEvictor{n: 3}
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "SELF_HEAL",
		Params:   `{"action":"evict_cache","threshold":1}`,
	}, selfHealCfg(false), Options{Evictor: ev}, time.Now())

	if !out.Success {
		t.Fatalf("未启用时应判成功（仅上报）: %s", out.Summary)
	}
	if ev.calls != 0 {
		t.Fatal("自愈未启用时不得执行清理")
	}
	if len(out.Events) != 1 || out.Events[0].Result != "SKIPPED" {
		t.Fatalf("应留一条 SKIPPED 事件: %+v", out.Events)
	}
	if !strings.Contains(out.Events[0].Detail, "自愈未启用") {
		t.Errorf("详情应写明未启用，实际 %q", out.Events[0].Detail)
	}
}

// 参数不是合法 JSON 直接失败，不能把「没执行」当成功
func TestSelfHealRejectsBadParams(t *testing.T) {
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "SELF_HEAL",
		Params:   `{"action":`,
	}, selfHealCfg(true), Options{}, time.Now())

	if out.Success || out.ErrorCode != ErrExecFailed {
		t.Fatalf("非法参数应判失败，实际 success=%v code=%s", out.Success, out.ErrorCode)
	}
}
