package logic

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/gja000/operations/server/zmonit-gateway/internal/topology"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// suppressReasonMaxLen 与 alert.suppress_reason 列宽一致（VARCHAR(64)），
// 超长会触发数据库严格模式报错，故落库前必须收敛长度。
const suppressReasonMaxLen = 64

// Alert 告警收敛与查询逻辑。
//
// 收敛链路严格按《需求文档》§7.6 顺序执行：
//   ① 同源去重（dedup_key）→ ② 时间窗合并（window_start 对齐）
//   → ③ 依赖抑制（同源高等级抑制 + 上游故障抑制下游衍生）→ ④ 维护窗口静默
// 只有通过 ③④ 的告警才允许对外通知与成单（IR-01）。
//
// 策略参数（级别、合并窗口、维护窗口）全部来自 alert_rule / alert_maintenance_window，
// 代码内不写死任何级别或时限（§0.11 ①、ASM-005）。
type Alert struct {
	st        *store.Store
	ingest    alertIngestStore
	topo      topology.Provider
	defaultPz int64
	maxPz     int64
}

// alertIngestStore 是 Ingest 所需的最小存储契约。
//
// 抽成接口只为让「收敛四步顺序」可在无数据库的情况下被单测覆盖：
// *store.Store 的方法集与之一致，生产路径仍注入原 Store，行为零变化。
type alertIngestStore interface {
	FindAlertRule(ctx context.Context, sourceType, metric string) (*store.AlertRule, error)
	HasActiveHigherLevelAlert(ctx context.Context, sourceType, sourceID string,
		since time.Time, level int, excludeDedupKey string) (bool, error)
	FindActiveHigherLevelAlertByIPs(ctx context.Context, ips []string, since time.Time,
		level int, excludeDedupKey string) (rootIP, rootAlertNo string, hit bool, err error)
	InMaintenanceWindow(ctx context.Context, sourceType, sourceID string, at time.Time) (bool, string, error)
	UpsertAlert(ctx context.Context, ev store.AlertEvent) (*store.AlertRow, bool, error)
}

// NewAlert 构造告警逻辑。
//
// topo 为拓扑级依赖抑制的数据来源（CMDB 拓扑快照缓存，见 ADR-001），
// 传 nil 表示不做拓扑抑制，仅保留同源降噪。
func NewAlert(st *store.Store, topo topology.Provider, defaultPageSize, maxPageSize int) *Alert {
	if defaultPageSize <= 0 {
		defaultPageSize = 20
	}
	if maxPageSize <= 0 {
		maxPageSize = 100
	}
	return &Alert{st: st, ingest: st, topo: topo,
		defaultPz: int64(defaultPageSize), maxPz: int64(maxPageSize)}
}

// Ingest 告警统一入口：外部源上报与探针看门狗共用，保证收敛口径唯一。
func (a *Alert) Ingest(ctx context.Context, req *cev1.IngestAlertRequest) (*cev1.IngestAlertResponse, error) {
	sourceType := strings.TrimSpace(req.GetSourceType())
	sourceID := strings.TrimSpace(req.GetSourceId())
	metric := strings.TrimSpace(req.GetMetric())
	if sourceType == "" || sourceID == "" || metric == "" {
		return nil, status.Error(codes.InvalidArgument, "source_type / source_id / metric 均不可为空")
	}

	occurAt := time.Now().UTC()
	if ms := req.GetOccurAt(); ms > 0 {
		occurAt = time.UnixMilli(ms).UTC()
	}

	// 分级与合并窗口由规则表决定，缺失即拒绝，禁止在代码里兜底一个"经验级别"
	rule, err := a.ingest.FindAlertRule(ctx, sourceType, metric)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			logx.WithContext(ctx).Errorf("告警缺少分级规则 source_type=%s metric=%s", sourceType, metric)
			return nil, status.Error(codes.FailedPrecondition,
				"未配置该指标的分级规则，请在告警规则中补充后再上报")
		}
		logx.WithContext(ctx).Errorf("查询告警规则失败 err=%v", err)
		return nil, status.Error(codes.Internal, "告警规则查询失败")
	}

	level := int(req.GetLevel())
	if level < 0 {
		level = rule.Level
	}
	if level < 0 || level > 4 {
		return nil, status.Error(codes.InvalidArgument, "level 必须在 0-4 之间")
	}

	windowSec := rule.WindowSec
	if windowSec <= 0 {
		// 规则未配置窗口时取合并窗口下限，避免同一秒内反复成单
		windowSec = 60
	}
	windowStart := time.Unix(occurAt.Unix()/int64(windowSec)*int64(windowSec), 0).UTC()
	dedupKey := fmt.Sprintf("%s:%s:%s", sourceType, sourceID, metric)

	title := strings.TrimSpace(req.GetTitle())
	if title == "" {
		title = fmt.Sprintf("%s（%s）", rule.RuleName, sourceID)
	}
	threshold := strings.TrimSpace(req.GetThresholdDesc())
	if threshold == "" {
		threshold = rule.ThresholdDesc
	}

	// ③ 依赖抑制：两段判定，先同源、后跨资产。
	//
	// 判定基准是「当下」而非事件自报时间：上游故障是否仍在持续，取决于最近一段时间
	// 内有没有该来源的高等级告警，而不是这条低等级事件自称发生在何时
	// （补报历史事件时用 occurAt 计算会漏判）。
	alertStatus := store.AlertStatusPending
	suppressReason := ""
	if level > 0 {
		since := time.Now().UTC().Add(-time.Duration(windowSec) * time.Second)
		if hit, e := a.ingest.HasActiveHigherLevelAlert(ctx, sourceType, sourceID, since, level, dedupKey); e == nil && hit {
			alertStatus = store.AlertStatusSuppressed
			suppressReason = "HIGHER_LEVEL_ACTIVE"
		} else if e != nil {
			// 抑制判定失败不能静默放行，也不能阻断链路：记录后按"未抑制"继续，
			// 由下游通知频控兜底；此处必须留痕以便排查漏报
			logx.WithContext(ctx).Errorf("依赖抑制判定失败 source=%s err=%v", sourceID, e)
		} else if rootIP, reason, e := a.checkUpstreamSuppression(ctx, strings.TrimSpace(req.GetSourceIp()), since, level, dedupKey); e != nil {
			// 拓扑不可用（未就绪/超期/CMDB 不可达）时按"未抑制"放行：
			// 漏抑制只多一条告警，误抑制会让真实故障无人知晓
			logx.WithContext(ctx).Errorf("拓扑级依赖抑制不可用，本条按未抑制放行 source=%s ip=%s err=%v",
				sourceID, req.GetSourceIp(), e)
		} else if rootIP != "" {
			alertStatus = store.AlertStatusSuppressed
			suppressReason = reason
		}
	}

	// ④ 维护窗口静默
	if alertStatus == store.AlertStatusPending {
		if in, name, e := a.ingest.InMaintenanceWindow(ctx, sourceType, sourceID, occurAt); e == nil && in {
			alertStatus = store.AlertStatusSilenced
			suppressReason = "MAINTENANCE:" + name
		} else if e != nil {
			logx.WithContext(ctx).Errorf("维护窗口判定失败 source=%s err=%v", sourceID, e)
		}
	}

	row, merged, err := a.ingest.UpsertAlert(ctx, store.AlertEvent{
		SourceType:     sourceType,
		SourceID:       sourceID,
		SourceIP:       strings.TrimSpace(req.GetSourceIp()),
		Hostname:       strings.TrimSpace(req.GetHostname()),
		Metric:         metric,
		Level:          level,
		Title:          title,
		Content:        req.GetContent(),
		ThresholdDesc:  threshold,
		DedupKey:       dedupKey,
		WindowStart:    windowStart,
		OccurAt:        occurAt,
		Status:         alertStatus,
		SuppressReason: suppressReason,
	})
	if err != nil {
		logx.WithContext(ctx).Errorf("告警落库失败 source=%s err=%v", sourceID, err)
		return nil, status.Error(codes.Internal, "告警落库失败")
	}

	logx.WithContext(ctx).Infof("告警收敛 alert_no=%s merged=%v status=%d level=%d source=%s metric=%s",
		row.AlertNo, merged, row.Status, row.Level, sourceID, metric)

	return &cev1.IngestAlertResponse{
		AlertNo:        row.AlertNo,
		Merged:         merged,
		Suppressed:     row.Status == store.AlertStatusSuppressed || row.Status == store.AlertStatusSilenced,
		SuppressReason: row.SuppressReason,
		Level:          int32(row.Level),
	}, nil
}

// checkUpstreamSuppression 拓扑级依赖抑制（§7.6 第三步的上游部分）。
//
// 链路：告警来源 IP → CMDB 拓扑快照算出上游资产 IP 集合 → 查上游是否存在
// 更高级别的活跃告警。存在则本条是上游故障的衍生结果，应落 suppression 且不外发。
//
// 返回 (根因IP, 抑制原因, err)：
//   - 未启用/未登记该 IP/上游为空：返回 ("", "", nil)，不抑制；
//   - 拓扑不可用：返回 ("", "", err)，由调用方按「未抑制」放行并留痕；
//   - 命中抑制：返回 (根因IP, "UPSTREAM_ACTIVE:<根因IP>", nil)。
//
// 这里不做任何归属推断（禁止按 IP 段/主机名前缀猜上下游），关联依据完全来自 CMDB 台账。
func (a *Alert) checkUpstreamSuppression(ctx context.Context, sourceIP string, since time.Time,
	level int, dedupKey string) (string, string, error) {
	if a.topo == nil || sourceIP == "" {
		return "", "", nil
	}
	upstreamIPs, err := a.topo.UpstreamIPs(sourceIP)
	if err != nil {
		// 总开关关闭属于正常配置，不算异常，不刷日志
		if errors.Is(err, topology.ErrDisabled) {
			return "", "", nil
		}
		return "", "", err
	}
	if len(upstreamIPs) == 0 {
		return "", "", nil
	}

	rootIP, rootAlertNo, hit, err := a.ingest.FindActiveHigherLevelAlertByIPs(ctx, upstreamIPs, since, level, dedupKey)
	if err != nil {
		return "", "", err
	}
	if !hit {
		return "", "", nil
	}

	logx.WithContext(ctx).Infof("拓扑级依赖抑制 ip=%s 根因IP=%s 根因告警=%s 上游资产数=%d 本级=P%d",
		sourceIP, rootIP, rootAlertNo, len(upstreamIPs), level)

	reason := "UPSTREAM_ACTIVE:" + rootIP
	if len(reason) > suppressReasonMaxLen {
		// 极长 IPv6 会超出列宽，此时保留原因码、丢弃 IP（完整 IP 已进日志，可回溯）
		reason = "UPSTREAM_ACTIVE"
	}
	return rootIP, reason, nil
}

// List 告警分页列表
func (a *Alert) List(ctx context.Context, req *cev1.ListAlertsRequest) (*cev1.ListAlertsResponse, error) {
	f := store.AlertFilter{
		Level:           req.GetLevel(),
		Status:          req.GetStatus(),
		Keyword:         req.GetKeyword(),
		FromTs:          req.GetFromTs(),
		ToTs:            req.GetToTs(),
		PageNo:          clampPageNo(req.GetPageNo()),
		PageSize:        clampPageSize(req.GetPageSize(), a.defaultPz, a.maxPz),
		ScopeRestricted: req.GetScopeRestricted(),
		ScopeIPs:        req.GetScopeIps(),
	}
	total, err := a.st.CountAlerts(ctx, f)
	if err != nil {
		return nil, status.Error(codes.Internal, "统计告警失败")
	}
	rows, err := a.st.ListAlerts(ctx, f)
	if err != nil {
		return nil, status.Error(codes.Internal, "查询告警失败")
	}
	out := make([]*cev1.AlertView, 0, len(rows))
	for _, r := range rows {
		out = append(out, toAlertView(r))
	}
	return &cev1.ListAlertsResponse{Total: total, PageNo: f.PageNo, PageSize: f.PageSize, List: out}, nil
}

// Get 告警详情
func (a *Alert) Get(ctx context.Context, alertNo string) (*cev1.AlertView, error) {
	if strings.TrimSpace(alertNo) == "" {
		return nil, status.Error(codes.InvalidArgument, "alert_no 不可为空")
	}
	row, err := a.st.GetAlert(ctx, alertNo)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			return nil, status.Error(codes.NotFound, "告警不存在")
		}
		return nil, status.Error(codes.Internal, "查询告警失败")
	}
	return toAlertView(row), nil
}

// Stats 统计口径与列表一致（同一条件构造函数）
func (a *Alert) Stats(ctx context.Context, req *cev1.AlertStatsRequest) (*cev1.AlertStatsResponse, error) {
	f := store.AlertFilter{
		Level:           -1,
		Status:          -1,
		ScopeRestricted: req.GetScopeRestricted(),
		ScopeIPs:        req.GetScopeIps(),
	}
	byStatus, err := a.st.CountByStatus(ctx, f)
	if err != nil {
		return nil, status.Error(codes.Internal, "告警状态统计失败")
	}
	byLevel, err := a.st.CountByLevel(ctx, f)
	if err != nil {
		return nil, status.Error(codes.Internal, "告警分级统计失败")
	}
	rawEvents, err := a.st.SumOccurCount(ctx, f)
	if err != nil {
		return nil, status.Error(codes.Internal, "原始告警事件统计失败")
	}
	var total int64
	for _, n := range byStatus {
		total += n
	}
	levels := make([]*cev1.LevelCount, 0, 5)
	for lv := 0; lv <= 4; lv++ {
		levels = append(levels, &cev1.LevelCount{Level: int32(lv), Count: byLevel[lv]})
	}
	return &cev1.AlertStatsResponse{
		Total:         total,
		PendingNotify: byStatus[store.AlertStatusPending],
		Notified:      byStatus[store.AlertStatusNotified],
		Ticketed:      byStatus[store.AlertStatusTicketed],
		Suppressed:    byStatus[store.AlertStatusSuppressed] + byStatus[store.AlertStatusSilenced],
		ByLevel:       levels,
		RawEvents:     rawEvents,
	}, nil
}

// ListPending 待成单告警（状态=已通知），供 Java 工单侧扫描
func (a *Alert) ListPending(ctx context.Context, limit int64) (*cev1.ListAlertsResponse, error) {
	if limit <= 0 || limit > a.maxPz {
		limit = a.maxPz
	}
	rows, err := a.st.ListPendingAlerts(ctx, limit)
	if err != nil {
		return nil, status.Error(codes.Internal, "查询待成单告警失败")
	}
	out := make([]*cev1.AlertView, 0, len(rows))
	for _, r := range rows {
		out = append(out, toAlertView(r))
	}
	return &cev1.ListAlertsResponse{Total: int64(len(out)), PageNo: 1, PageSize: limit, List: out}, nil
}

// MarkNotified 通知完成回写，幂等
func (a *Alert) MarkNotified(ctx context.Context, req *cev1.MarkNotifiedRequest) (*cev1.MarkAck, error) {
	at := time.Now().UTC()
	if req.GetNotifiedAt() > 0 {
		at = time.UnixMilli(req.GetNotifiedAt()).UTC()
	}
	ok, err := a.st.MarkAlertNotified(ctx, req.GetAlertNo(), req.GetChannels(), at)
	if err != nil {
		return nil, status.Error(codes.Internal, "回写通知状态失败")
	}
	if !ok {
		// 已是已通知/已成单/被抑制：幂等返回成功，避免调用方无限重试
		return &cev1.MarkAck{Ok: true, Message: "状态未变更（幂等）"}, nil
	}
	return &cev1.MarkAck{Ok: true}, nil
}

// MarkTicketed 成单完成回写，幂等
func (a *Alert) MarkTicketed(ctx context.Context, req *cev1.MarkTicketedRequest) (*cev1.MarkAck, error) {
	if req.GetAlertNo() == "" || req.GetTicketNo() == "" {
		return nil, status.Error(codes.InvalidArgument, "alert_no / ticket_no 均不可为空")
	}
	at := time.Now().UTC()
	if req.GetTicketedAt() > 0 {
		at = time.UnixMilli(req.GetTicketedAt()).UTC()
	}
	ok, err := a.st.MarkAlertTicketed(ctx, req.GetAlertNo(), req.GetTicketNo(), at)
	if err != nil {
		return nil, status.Error(codes.Internal, "回写成单状态失败")
	}
	if !ok {
		return &cev1.MarkAck{Ok: true, Message: "状态未变更（幂等）"}, nil
	}
	return &cev1.MarkAck{Ok: true}, nil
}

func toAlertView(r *store.AlertRow) *cev1.AlertView {
	v := &cev1.AlertView{
		AlertNo:        r.AlertNo,
		DedupKey:       r.DedupKey,
		SourceType:     r.SourceType,
		SourceId:       r.SourceID,
		SourceIp:       r.SourceIP,
		Hostname:       r.Hostname,
		Metric:         r.Metric,
		Level:          int32(r.Level),
		Title:          r.Title,
		Content:        r.Content,
		ThresholdDesc:  r.ThresholdDesc,
		FirstOccurAt:   r.FirstOccurAt.UnixMilli(),
		LastOccurAt:    r.LastOccurAt.UnixMilli(),
		OccurCount:     int32(r.OccurCount),
		Status:         int32(r.Status),
		SuppressReason: r.SuppressReason,
		NotifyChannels: r.NotifyChannels,
		TicketNo:       r.TicketNo,
		CreatedAt:      r.CreatedAt.UnixMilli(),
	}
	if r.NotifiedAt != nil {
		v.NotifiedAt = r.NotifiedAt.UnixMilli()
	}
	if r.TicketedAt != nil {
		v.TicketedAt = r.TicketedAt.UnixMilli()
	}
	return v
}

func clampPageNo(v int64) int64 {
	if v <= 0 {
		return 1
	}
	return v
}

func clampPageSize(v, def, max int64) int64 {
	if v <= 0 {
		return def
	}
	if v > max {
		return max
	}
	return v
}
