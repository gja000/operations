package logic

import (
	"context"
	"errors"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// 任务通道实现（FR-CE-04/05/06/09），选型见 docs/adr/ADR-002-ce-task-channel.md。
//
// 通道形态：探针主动轮询 PullTasks 领取任务，执行后 AckTask 回报结果；
// 任务带租约，租约内不会重复下发，超租约由网关回收重投，超次数置放弃。
//
// 鉴权沿用 Report 的短期凭据（authProbe）：凭据与 probe_id 必须匹配，防止挪用。
// nonce 在 PullTasks/AckTask 中不落库校验——探针每 5 秒轮询一次，逐次落 nonce 会让
// ce_probe_nonce 无意义膨胀；这两个接口的身份由短期凭据保证，重放同一请求也只会得到
// 相同结果（PullTasks 幂等在租约，AckTask 幂等在终态）。注册接口仍强制校验 nonce。

// schedulableTaskTypes 当前允许下发的任务类型。
//
// SCRIPT 自 P6 起开放（自动化运维 FR-OM-21~23），但必须携带审批号：
// 审批判定在 Java（自动化域属主）完成，本网关只做「有无审批痕迹」的兜底校验，
// 避免绕过审批直接下发高危脚本（IR-04）。
var schedulableTaskTypes = map[string]bool{
	store.TaskTypeCollect:  true,
	store.TaskTypeInspect:  true,
	store.TaskTypeSelfHeal: true,
	store.TaskTypeUpgrade:  true,
	store.TaskTypeScript:   true,
}

// CreateTask 建任务（带类型校验）。重复建同一 task_id 幂等返回已有任务。
//
// 这是网关内部的建任务入口，P3/P6 的巡检与自动化在接入时直接调用，
// 不额外开对外 HTTP 接口——当前没有运维界面需求，先保证通道可用。
func (g *Gateway) CreateTask(ctx context.Context, t store.Task) (*store.Task, bool, error) {
	if t.TaskID == "" || t.ProbeID == "" {
		return nil, false, status.Error(codes.InvalidArgument, "task_id / probe_id 不可为空")
	}
	if !schedulableTaskTypes[t.TaskType] {
		return nil, false, status.Errorf(codes.InvalidArgument, "未知任务类型 %s", t.TaskType)
	}
	// 高危脚本必须有审批痕迹（IR-04）：网关不做业务判定，但拒绝无审批号的 SCRIPT 任务，
	// 防止调用方漏判导致高危操作直达资产。
	if t.TaskType == store.TaskTypeScript && !hasApprovalNo(t.ParamsJSON) {
		return nil, false, status.Error(codes.FailedPrecondition,
			"SCRIPT 任务缺少审批号 approval_no，拒绝下发（IR-04）")
	}
	if t.MaxAttempt <= 0 {
		t.MaxAttempt = g.cfg.TaskMaxAttemptDefault
	}

	dup, err := g.st.CreateTask(ctx, t)
	if err != nil {
		logx.WithContext(ctx).Errorf("建任务失败 task_id=%s err=%v", t.TaskID, err)
		return nil, false, status.Error(codes.Internal, "建任务失败")
	}
	got, err := g.st.GetTask(ctx, t.TaskID)
	if err != nil {
		logx.WithContext(ctx).Errorf("读取任务失败 task_id=%s err=%v", t.TaskID, err)
		return nil, false, status.Error(codes.Internal, "建任务失败")
	}
	return got, dup, nil
}

// PullTasks 探针领取待执行任务。
//
// 领取动作在存储层用「status=0」条件更新完成抢占，多网关实例并发时同一任务只会被领走一次；
// 写入租约后，其他实例在租约期内看不到它，因此不需要会话路由或分布式锁。
func (g *Gateway) PullTasks(ctx context.Context, req *cev1.PullTasksRequest) (*cev1.PullTasksResponse, error) {
	if req.GetProbeId() == "" || req.GetCredential() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id / credential 均不可为空")
	}
	if _, err := g.authProbe(ctx, req.GetProbeId(), req.GetCredential()); err != nil {
		return nil, err
	}

	limit := int(req.GetMaxTasks())
	if limit <= 0 {
		limit = g.cfg.TaskPullDefault
	}
	if limit > g.cfg.TaskPullMax {
		limit = g.cfg.TaskPullMax
	}
	leaseUntil := time.Now().UTC().Add(time.Duration(g.cfg.TaskLeaseSec) * time.Second)

	tasks, err := g.st.ClaimTasks(ctx, req.GetProbeId(), limit, leaseUntil)
	if err != nil {
		logx.WithContext(ctx).Errorf("领取任务失败 probe_id=%s err=%v", req.GetProbeId(), err)
		return nil, status.Error(codes.Internal, "领取任务失败")
	}

	specs := make([]*cev1.TaskSpec, 0, len(tasks))
	for _, t := range tasks {
		specs = append(specs, &cev1.TaskSpec{
			TaskId:        t.TaskID,
			TaskType:      t.TaskType,
			TargetId:      t.TargetID,
			Params:        t.ParamsJSON,
			BatchId:       t.BatchID,
			Priority:      int32(t.Priority),
			LeaseExpireAt: toMillisPtr(t.LeaseExpireAt),
			Attempt:       int32(t.AttemptCount),
			DeadlineAt:    toMillisPtr(t.DeadlineAt),
		})
	}
	if len(specs) > 0 {
		logx.WithContext(ctx).Infof("下发任务 probe_id=%s count=%d lease_until=%s",
			req.GetProbeId(), len(specs), leaseUntil.Format(time.RFC3339))
	}
	return &cev1.PullTasksResponse{
		Accepted:             true,
		Tasks:                specs,
		ServerTs:             time.Now().UTC().UnixMilli(),
		NextPollIntervalSec:  int32(g.cfg.TaskPollIntervalSec),
	}, nil
}

// AckTask 探针回报执行结果。终态任务重复回报返回 duplicated=true（幂等，IR-09）。
func (g *Gateway) AckTask(ctx context.Context, req *cev1.AckTaskRequest) (*cev1.AckTaskResponse, error) {
	if req.GetProbeId() == "" || req.GetCredential() == "" || req.GetTaskId() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id / credential / task_id 均不可为空")
	}
	if _, err := g.authProbe(ctx, req.GetProbeId(), req.GetCredential()); err != nil {
		return nil, err
	}

	if !req.GetSuccess() && req.GetErrorCode() == "" {
		return nil, status.Error(codes.InvalidArgument, "失败回报必须携带 error_code")
	}

	finished := time.Now().UTC()
	if req.GetFinishedAt() > 0 {
		finished = time.UnixMilli(req.GetFinishedAt()).UTC()
	}

	duplicated, err := g.st.AckTask(ctx, req.GetProbeId(), req.GetTaskId(), req.GetSuccess(),
		req.GetResultSummary(), req.GetErrorCode(), finished)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			// 任务不存在或不属于该探针，统一返回 NotFound，不泄漏他人任务是否存在
			return nil, status.Error(codes.NotFound, "任务不存在")
		}
		logx.WithContext(ctx).Errorf("回写任务结果失败 task_id=%s err=%v", req.GetTaskId(), err)
		return nil, status.Error(codes.Internal, "回写任务结果失败")
	}
	if duplicated {
		return &cev1.AckTaskResponse{Accepted: true, Duplicated: true, Message: "任务已终结，本次回报幂等忽略"}, nil
	}
	logx.WithContext(ctx).Infof("任务终结 probe_id=%s task_id=%s success=%v",
		req.GetProbeId(), req.GetTaskId(), req.GetSuccess())
	return &cev1.AckTaskResponse{Accepted: true}, nil
}

// ReportEvents 探针事件上报（自愈记录 FR-CE-06、缓存淘汰 FR-CE-11、升级留痕 FR-CE-09）。
//
// 与采集数据分开通道：事件是低频运维回溯数据，混进 ce_collect_report 会污染 P3 的指标查询口径。
func (g *Gateway) ReportEvents(ctx context.Context, req *cev1.ReportEventsRequest) (*cev1.ReportEventsResponse, error) {
	if req.GetProbeId() == "" || req.GetCredential() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id / credential 均不可为空")
	}
	if _, err := g.authProbe(ctx, req.GetProbeId(), req.GetCredential()); err != nil {
		return nil, err
	}
	if len(req.GetEvents()) == 0 {
		return nil, status.Error(codes.InvalidArgument, "事件列表为空")
	}
	if g.cfg.AgentEventBatchMax > 0 && len(req.GetEvents()) > g.cfg.AgentEventBatchMax {
		return nil, status.Errorf(codes.InvalidArgument, "单次事件数超过上限 %d", g.cfg.AgentEventBatchMax)
	}

	events := make([]store.AgentEvent, 0, len(req.GetEvents()))
	for _, e := range req.GetEvents() {
		if e.GetEventKey() == "" {
			return nil, status.Error(codes.InvalidArgument, "event_key 不可为空")
		}
		if !validEventType(e.GetEventType()) {
			return nil, status.Errorf(codes.InvalidArgument, "未知事件类型 %s", e.GetEventType())
		}
		var occurred time.Time
		if e.GetOccurredAt() > 0 {
			occurred = time.UnixMilli(e.GetOccurredAt()).UTC()
		}
		events = append(events, store.AgentEvent{
			EventKey:         e.GetEventKey(),
			ProbeID:          req.GetProbeId(),
			EventType:        e.GetEventType(),
			TriggerCondition: e.GetTriggerCondition(),
			Action:           e.GetAction(),
			Result:           e.GetResult(),
			Source:           e.GetSource(),
			TaskID:           e.GetTaskId(),
			Detail:           e.GetDetail(),
			OccurredAt:       occurred,
		})
	}

	recorded, duplicated, err := g.st.InsertAgentEvents(ctx, events)
	if err != nil {
		logx.WithContext(ctx).Errorf("探针事件落库失败 probe_id=%s err=%v", req.GetProbeId(), err)
		return nil, status.Error(codes.Internal, "事件落库失败")
	}
	if duplicated > 0 {
		logx.WithContext(ctx).Infof("探针事件幂等命中 probe_id=%s duplicated=%d", req.GetProbeId(), duplicated)
	}
	return &cev1.ReportEventsResponse{
		Accepted:   true,
		Recorded:   int32(recorded),
		Duplicated: int32(duplicated),
	}, nil
}

func validEventType(t string) bool {
	switch t {
	case "SELF_HEAL", "CACHE_EVICT", "UPGRADE":
		return true
	}
	return false
}

func toMillisPtr(t *time.Time) int64 {
	if t == nil || t.IsZero() {
		return 0
	}
	return t.UnixMilli()
}
