package logic

import (
	"context"
	"encoding/json"
	"strings"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// TaskDispatch 对内任务通道（FR-OM-15~17 巡检、FR-OM-21~23 自动化、FR-CE-03 拓扑发现）。
//
// 边界：通道只负责建任务与读回执，不理解业务语义。
// 审批是否通过、报告是否异常、拓扑是否需要回写台账，全部由调用方（Java）判定。

// DispatchTask 下发任务。task_id 为幂等键，重复下发返回已有任务（IR-09）。
func (g *Gateway) DispatchTask(ctx context.Context, req *cev1.CreateTaskRequest) (*cev1.TaskView, error) {
	if req.GetTaskId() == "" || req.GetProbeId() == "" || req.GetTaskType() == "" {
		return nil, status.Error(codes.InvalidArgument, "task_id / probe_id / task_type 均不可为空")
	}

	var deadline *time.Time
	if req.GetDeadlineAt() > 0 {
		d := time.UnixMilli(req.GetDeadlineAt()).UTC()
		deadline = &d
	}

	t := store.Task{
		TaskID:     req.GetTaskId(),
		TaskType:   req.GetTaskType(),
		ProbeID:    req.GetProbeId(),
		TargetID:   req.GetTargetId(),
		GroupName:  req.GetGroupName(),
		BatchID:    req.GetBatchId(),
		ParamsJSON: req.GetParamsJson(),
		Priority:   int(req.GetPriority()),
		MaxAttempt: int(req.GetMaxAttempt()),
		DeadlineAt: deadline,
	}
	if t.ParamsJSON == "" {
		t.ParamsJSON = "{}"
	}

	got, _, err := g.CreateTask(ctx, t)
	if err != nil {
		// 类型校验与审批兜底都以 gRPC 状态抛出，调用方按 FailedPrecondition 区分「需补审批」
		return nil, err
	}
	logx.WithContext(ctx).Infof("任务下发 task_id=%s type=%s probe=%s status=%d",
		got.TaskID, got.TaskType, got.ProbeID, got.Status)
	return toTaskView(got), nil
}

// ListTasks 查询任务状态，供巡检与自动化页面追踪进度。
func (g *Gateway) ListTasks(ctx context.Context, req *cev1.ListTasksRequest) (*cev1.ListTasksResponse, error) {
	limit := int(req.GetLimit())
	if limit <= 0 || limit > 200 {
		limit = 200
	}

	// 按 task_ids 批量查询走 IN 条件；其余维度走列表查询，两者都带上限保护
	if len(req.GetTaskIds()) > 0 {
		ids := req.GetTaskIds()
		if len(ids) > 200 {
			ids = ids[:200]
		}
		out := make([]*cev1.TaskView, 0, len(ids))
		for _, id := range ids {
			t, err := g.st.GetTask(ctx, id)
			if err != nil {
				if err == store.ErrNotFound {
					continue
				}
				logx.WithContext(ctx).Errorf("查询任务失败 task_id=%s err=%v", id, err)
				return nil, status.Error(codes.Internal, "查询任务失败")
			}
			out = append(out, toTaskView(t))
		}
		return &cev1.ListTasksResponse{List: out}, nil
	}

	tasks, err := g.st.ListTasks(ctx, req.GetProbeId(), nil, limit)
	if err != nil {
		logx.WithContext(ctx).Errorf("查询任务列表失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询任务列表失败")
	}
	out := make([]*cev1.TaskView, 0, len(tasks))
	for _, t := range tasks {
		if b := req.GetBatchId(); b != "" && t.BatchID != b {
			continue
		}
		out = append(out, toTaskView(t))
	}
	return &cev1.ListTasksResponse{List: out}, nil
}

// ListReports 读取采集回执原文（巡检报告、拓扑发现结果）。
//
// payload 原样返回，不在网关侧做解析或截断：解析规则属业务方，
// 且 §0.8 要求解析失败时保留原始片段供回溯。
func (g *Gateway) ListReports(ctx context.Context, req *cev1.ListReportsRequest) (*cev1.ListReportsResponse, error) {
	if len(req.GetTaskIds()) == 0 && req.GetProbeId() == "" && req.GetCollectType() == "" {
		// 无条件查询会扫全表，直接拒绝而不是默默返回空
		return nil, status.Error(codes.InvalidArgument,
			"task_ids / probe_id / collect_type 至少提供一个查询条件")
	}

	var from time.Time
	if req.GetFromTs() > 0 {
		from = time.UnixMilli(req.GetFromTs()).UTC()
	}

	rows, total, err := g.st.ListReports(ctx, store.ReportFilter{
		TaskIDs:     req.GetTaskIds(),
		ProbeID:     req.GetProbeId(),
		CollectType: req.GetCollectType(),
		From:        from,
		Limit:       int(req.GetLimit()),
	})
	if err != nil {
		logx.WithContext(ctx).Errorf("查询采集回执失败 err=%v", err)
		return nil, status.Error(codes.Internal, "查询采集回执失败")
	}

	out := make([]*cev1.CollectReport, 0, len(rows))
	for _, r := range rows {
		out = append(out, &cev1.CollectReport{
			ProbeId:     r.ProbeID,
			TaskId:      r.TaskID,
			TargetId:    r.TargetID,
			CollectType: r.CollectType,
			Payload:     r.Payload,
			CollectedAt: r.CollectedAt.UnixMilli(),
			ReceivedAt:  r.ReceivedAt.UnixMilli(),
			FromCache:   r.FromCache,
		})
	}
	return &cev1.ListReportsResponse{List: out, Total: total}, nil
}

// hasApprovalNo 参数里是否存在非空审批号。用于 SCRIPT 任务的审批兜底（IR-04）。
func hasApprovalNo(paramsJSON string) bool {
	if strings.TrimSpace(paramsJSON) == "" {
		return false
	}
	var m map[string]any
	if err := json.Unmarshal([]byte(paramsJSON), &m); err != nil {
		return false
	}
	v, ok := m["approval_no"]
	if !ok {
		return false
	}
	s, ok := v.(string)
	return ok && strings.TrimSpace(s) != ""
}

func toTaskView(t *store.Task) *cev1.TaskView {
	v := &cev1.TaskView{
		TaskId:        t.TaskID,
		TaskType:      t.TaskType,
		ProbeId:       t.ProbeID,
		TargetId:      t.TargetID,
		BatchId:       t.BatchID,
		Status:        int32(t.Status),
		AttemptCount:  int32(t.AttemptCount),
		MaxAttempt:    int32(t.MaxAttempt),
		ResultSummary: t.ResultSummary,
		ErrorCode:     t.ErrorCode,
		CreatedAt:     t.CreatedAt.UnixMilli(),
	}
	if t.DispatchedAt != nil {
		v.DispatchedAt = t.DispatchedAt.UnixMilli()
	}
	if t.FinishedAt != nil {
		v.FinishedAt = t.FinishedAt.UnixMilli()
	}
	if t.DeadlineAt != nil {
		v.DeadlineAt = t.DeadlineAt.UnixMilli()
	}
	return v
}
