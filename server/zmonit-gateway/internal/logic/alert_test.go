package logic

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/gja000/operations/server/zmonit-gateway/internal/topology"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// 收敛四步（§7.6）的顺序与短路必须可验证：
// ① 同源去重 ② 时间窗合并 ③ 依赖抑制 ④ 维护窗口静默。
// 这里用最小 fake 存储替代 *store.Store，生产路径零改动（见 alertIngestStore 注释）。

type fakeIngest struct {
	rule       *store.AlertRule
	ruleErr    error
	higherHit  bool
	higherErr  error
	upstreamID string // 非空表示上游命中该 IP
	upstreamErr error
	inWindow   bool
	windowName string
	windowErr  error
	merged     bool

	calls   []string
	last    store.AlertEvent
	upserts int
}

func (f *fakeIngest) FindAlertRule(context.Context, string, string) (*store.AlertRule, error) {
	f.calls = append(f.calls, "rule")
	if f.ruleErr != nil {
		return nil, f.ruleErr
	}
	return f.rule, nil
}

func (f *fakeIngest) HasActiveHigherLevelAlert(context.Context, string, string,
	time.Time, int, string) (bool, error) {
	f.calls = append(f.calls, "same_source")
	return f.higherHit, f.higherErr
}

func (f *fakeIngest) FindActiveHigherLevelAlertByIPs(_ context.Context, _ []string,
	_ time.Time, _ int, _ string) (string, string, bool, error) {
	f.calls = append(f.calls, "upstream")
	if f.upstreamErr != nil {
		return "", "", false, f.upstreamErr
	}
	if f.upstreamID == "" {
		return "", "", false, nil
	}
	return f.upstreamID, "AL-ROOT-1", true, nil
}

func (f *fakeIngest) InMaintenanceWindow(context.Context, string, string,
	time.Time) (bool, string, error) {
	f.calls = append(f.calls, "maintenance")
	return f.inWindow, f.windowName, f.windowErr
}

func (f *fakeIngest) UpsertAlert(_ context.Context, ev store.AlertEvent) (*store.AlertRow, bool, error) {
	f.calls = append(f.calls, "upsert")
	f.last = ev
	f.upserts++
	return &store.AlertRow{
		AlertNo:        "AL-UT-1",
		Level:          ev.Level,
		Status:         ev.Status,
		SuppressReason: ev.SuppressReason,
	}, f.merged, nil
}

type fakeTopo struct {
	ips []string
	err error
}

func (t *fakeTopo) UpstreamIPs(string) ([]string, error) { return t.ips, t.err }

func newTestAlert(st *fakeIngest, topo topology.Provider) *Alert {
	return &Alert{ingest: st, topo: topo, defaultPz: 20, maxPz: 100}
}

func baseReq() *cev1.IngestAlertRequest {
	return &cev1.IngestAlertRequest{
		SourceType: "PROBE",
		SourceId:   "probe-1",
		SourceIp:   "192.168.100.199",
		Metric:     "cpu_usage",
		Level:      -1, // 由规则决定，不自定义级别（IR-02）
	}
}

func okRule(level int) *store.AlertRule {
	return &store.AlertRule{RuleName: "CPU 高", Level: level, ThresholdDesc: ">=85", WindowSec: 300}
}

// 规则缺失必须拒绝，禁止用经验级别兜底。
func TestIngestRejectsMissingRule(t *testing.T) {
	st := &fakeIngest{ruleErr: store.ErrNotFound}
	a := newTestAlert(st, nil)

	_, err := a.Ingest(context.Background(), baseReq())

	if status.Code(err) != codes.FailedPrecondition {
		t.Fatalf("缺规则应返回 FailedPrecondition，实际 %v", err)
	}
	if st.upserts != 0 {
		t.Fatal("缺规则时不得落库")
	}
}

// 级别由规则决定；请求显式给了越界级别则拒绝。
func TestIngestLevelFromRuleAndBounds(t *testing.T) {
	st := &fakeIngest{rule: okRule(2)}
	a := newTestAlert(st, nil)

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("正常上报失败：%v", err)
	}
	if resp.Level != 2 {
		t.Fatalf("级别应取规则值 2，实际 %d", resp.Level)
	}

	bad := baseReq()
	bad.Level = 5
	if _, err := a.Ingest(context.Background(), bad); status.Code(err) != codes.InvalidArgument {
		t.Fatalf("越界级别应返回 InvalidArgument，实际 %v", err)
	}
}

// ② 时间窗合并：存储层判定为合并时，响应必须回 merged=true（供上层不重复成单）。
func TestIngestMarksMerged(t *testing.T) {
	st := &fakeIngest{rule: okRule(2), merged: true}
	a := newTestAlert(st, nil)

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("上报失败：%v", err)
	}
	if !resp.Merged {
		t.Fatal("存储层已合并，响应应为 merged=true")
	}
	if resp.Suppressed {
		t.Fatal("合并不等于抑制，不应置 suppressed")
	}
}

// ③-a 同源高等级活跃：落 suppressed，且不再进入 ④ 维护窗口判定（顺序短路）。
func TestIngestSuppressesBySameSourceThenSkipsMaintenance(t *testing.T) {
	st := &fakeIngest{rule: okRule(3), higherHit: true, inWindow: true, windowName: "不该被用到"}
	a := newTestAlert(st, nil)

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("上报失败：%v", err)
	}
	if !resp.Suppressed || resp.SuppressReason != "HIGHER_LEVEL_ACTIVE" {
		t.Fatalf("应为同源抑制，实际 suppressed=%v reason=%s", resp.Suppressed, resp.SuppressReason)
	}
	for _, c := range st.calls {
		if c == "maintenance" {
			t.Fatal("已判抑制后不应再判维护窗口（④ 必须被短路）")
		}
	}
	if st.last.Status != store.AlertStatusSuppressed {
		t.Fatalf("落库状态应为 suppressed，实际 %d", st.last.Status)
	}
}

// ③-b 拓扑级依赖抑制：上游存在更高等级活跃告警时，原因带根因 IP。
func TestIngestSuppressesByUpstream(t *testing.T) {
	st := &fakeIngest{rule: okRule(3), upstreamID: "10.0.0.9"}
	a := newTestAlert(st, &fakeTopo{ips: []string{"10.0.0.9"}})

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("上报失败：%v", err)
	}
	if resp.SuppressReason != "UPSTREAM_ACTIVE:10.0.0.9" {
		t.Fatalf("应为上游抑制并带根因 IP，实际 %s", resp.SuppressReason)
	}
}

// ③ 拓扑不可用时按「未抑制」放行：漏抑制只多一条告警，误抑制会让真实故障无人知晓。
func TestIngestPassesThroughWhenTopologyUnavailable(t *testing.T) {
	st := &fakeIngest{rule: okRule(3)}
	a := newTestAlert(st, &fakeTopo{err: errors.New("快照超期")})

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("拓扑不可用不应中断上报：%v", err)
	}
	if resp.Suppressed {
		t.Fatalf("拓扑不可用时应放行，实际 reason=%s", resp.SuppressReason)
	}
	if st.last.Status != store.AlertStatusPending {
		t.Fatalf("落库状态应为 pending，实际 %d", st.last.Status)
	}
}

// ③ P4（level=0）不参与依赖抑制判定，但仍可被维护窗口静默。
func TestIngestP4SkipsDependencySuppression(t *testing.T) {
	st := &fakeIngest{rule: okRule(0), higherHit: true, inWindow: true, windowName: "月度变更"}
	a := newTestAlert(st, &fakeTopo{ips: []string{"10.0.0.9"}})

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("上报失败：%v", err)
	}
	if resp.SuppressReason != "MAINTENANCE:月度变更" {
		t.Fatalf("P4 应跳过依赖抑制、进入维护窗口静默，实际 %s", resp.SuppressReason)
	}
	if st.last.Status != store.AlertStatusSilenced {
		t.Fatalf("落库状态应为 silenced，实际 %d", st.last.Status)
	}
	if got := strings.Join(st.calls, ","); strings.Contains(got, "same_source") {
		t.Fatalf("P4 不应查询同源高等级告警，调用序列 %s", got)
	}
}

// 四步全通过：pending，可通知可成单。
func TestIngestPendingWhenAllStepsPass(t *testing.T) {
	st := &fakeIngest{rule: okRule(2)}
	a := newTestAlert(st, &fakeTopo{ips: []string{"10.0.0.9"}})

	resp, err := a.Ingest(context.Background(), baseReq())
	if err != nil {
		t.Fatalf("上报失败：%v", err)
	}
	if resp.Suppressed || resp.SuppressReason != "" {
		t.Fatalf("不应被抑制，实际 reason=%s", resp.SuppressReason)
	}
	if st.last.Status != store.AlertStatusPending {
		t.Fatalf("落库状态应为 pending，实际 %d", st.last.Status)
	}
	if st.last.DedupKey != "PROBE:probe-1:cpu_usage" {
		t.Fatalf("去重键口径不一致：%s", st.last.DedupKey)
	}
	// 规则未给阈值描述时取规则表值，不编造
	if st.last.ThresholdDesc != ">=85" {
		t.Fatalf("阈值描述应取规则表，实际 %s", st.last.ThresholdDesc)
	}
}

// 参数校验：来源类型/来源标识/指标缺一即拒。
func TestIngestValidatesRequiredFields(t *testing.T) {
	a := newTestAlert(&fakeIngest{rule: okRule(2)}, nil)

	for _, req := range []*cev1.IngestAlertRequest{
		{SourceId: "p", Metric: "m"},
		{SourceType: "PROBE", Metric: "m"},
		{SourceType: "PROBE", SourceId: "p"},
	} {
		if _, err := a.Ingest(context.Background(), req); status.Code(err) != codes.InvalidArgument {
			t.Fatalf("缺必填字段应返回 InvalidArgument，实际 %v", err)
		}
	}
}
