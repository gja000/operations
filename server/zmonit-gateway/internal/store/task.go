package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"
)

// 任务状态（与 proto / 表注释保持一致，见 ADR-002 状态机）
const (
	TaskStatusPending    = 0 // 待执行
	TaskStatusClaimed    = 1 // 已领取（持有租约）
	TaskStatusRunning    = 2 // 执行中（探针可选上报）
	TaskStatusSucceeded  = 3 // 成功
	TaskStatusFailed     = 4 // 失败
	TaskStatusAbandoned  = 5 // 放弃（超过最大下发次数）
)

// 任务类型
const (
	TaskTypeCollect  = "COLLECT"
	TaskTypeInspect  = "INSPECT"
	TaskTypeSelfHeal = "SELF_HEAL"
	TaskTypeUpgrade  = "UPGRADE"
	TaskTypeScript   = "SCRIPT" // 需审批前置（IR-04），当前不实现
)

// Task 任务实体，对应表 ce_task
type Task struct {
	ID             int64
	TaskID         string
	TaskType       string
	ProbeID        string
	TargetID       string
	GroupName      string
	BatchID        string
	ParamsJSON     string
	Priority       int
	Status         int
	LeaseExpireAt  *time.Time
	AttemptCount   int
	MaxAttempt     int
	DeadlineAt     *time.Time
	ResultSummary  string
	ErrorCode      string
	DispatchedAt   *time.Time
	FinishedAt     *time.Time
	CreatedAt      time.Time
}

const taskSelectSQL = `SELECT id, task_id, task_type, probe_id, target_id, group_name, batch_id,
	       COALESCE(params, JSON_OBJECT()), priority, status, lease_expire_at, attempt_count,
	       max_attempt, deadline_at, result_summary, error_code, dispatched_at, finished_at, created_at
	  FROM ce_task`

func scanTaskRow(sc interface{ Scan(...any) error }) (*Task, error) {
	var (
		t         Task
		lease     sql.NullTime
		deadline  sql.NullTime
		dispatched sql.NullTime
		finished  sql.NullTime
	)
	err := sc.Scan(&t.ID, &t.TaskID, &t.TaskType, &t.ProbeID, &t.TargetID, &t.GroupName, &t.BatchID,
		&t.ParamsJSON, &t.Priority, &t.Status, &lease, &t.AttemptCount, &t.MaxAttempt, &deadline,
		&t.ResultSummary, &t.ErrorCode, &dispatched, &finished, &t.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, fmt.Errorf("读取任务失败: %w", err)
	}
	if lease.Valid {
		t.LeaseExpireAt = &lease.Time
	}
	if deadline.Valid {
		t.DeadlineAt = &deadline.Time
	}
	if dispatched.Valid {
		t.DispatchedAt = &dispatched.Time
	}
	if finished.Valid {
		t.FinishedAt = &finished.Time
	}
	return &t, nil
}

// CreateTask 建任务。task_id 唯一键保证重复建任务不产生重复行（IR-09）。
// 返回 duplicated=true 表示任务已存在（组级下发重复展开时属正常）。
func (s *Store) CreateTask(ctx context.Context, t Task) (bool, error) {
	now := time.Now().UTC()
	if t.Priority <= 0 {
		t.Priority = 100
	}
	if t.MaxAttempt <= 0 {
		t.MaxAttempt = 3
	}
	_, err := s.db.ExecContext(ctx, `
		INSERT INTO ce_task (task_id, task_type, probe_id, target_id, group_name, batch_id, params,
		                     priority, status, max_attempt, deadline_at, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		t.TaskID, t.TaskType, t.ProbeID, t.TargetID, t.GroupName, t.BatchID,
		nullableJSON(t.ParamsJSON), t.Priority, TaskStatusPending, t.MaxAttempt, t.DeadlineAt, now, now)
	if isDuplicate(err) {
		return true, nil
	}
	if err != nil {
		return false, fmt.Errorf("建任务失败: %w", err)
	}
	return false, nil
}

// ClaimTasks 领取待执行任务：先取候选，再用「status=0」条件更新逐条抢占。
//
// 为什么不用 SELECT ... FOR UPDATE：那是方言相关语法（ASM-009 多库未决，§0.11 ⑧ 要求核心查询
// 只用 ANSI SQL 交集），而条件更新本身是原子的——多实例并发时只有一条 UPDATE 的
// RowsAffected=1，天然完成抢占，不需要额外加锁。
//
// 租约写入后，其他探针/实例在同一租约期内看不到这些任务，避免重复执行。
func (s *Store) ClaimTasks(ctx context.Context, probeID string, limit int, leaseUntil time.Time) ([]Task, error) {
	if limit <= 0 {
		return nil, nil
	}
	now := time.Now().UTC()
	rows, err := s.db.QueryContext(ctx, taskSelectSQL+`
		 WHERE probe_id = ? AND status = ?
		   AND (deadline_at IS NULL OR deadline_at > ?)
		 ORDER BY priority ASC, id ASC
		 LIMIT ?`, probeID, TaskStatusPending, now, limit)
	if err != nil {
		return nil, fmt.Errorf("查询待执行任务失败: %w", err)
	}
	defer func() { _ = rows.Close() }()

	var candidates []*Task
	for rows.Next() {
		t, e := scanTaskRow(rows)
		if e != nil {
			return nil, e
		}
		candidates = append(candidates, t)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("遍历待执行任务失败: %w", err)
	}

	claimed := make([]Task, 0, len(candidates))
	for _, t := range candidates {
		res, e := s.db.ExecContext(ctx, `
			UPDATE ce_task
			   SET status = ?, lease_expire_at = ?, attempt_count = attempt_count + 1,
			       dispatched_at = COALESCE(dispatched_at, ?), updated_at = ?
			 WHERE id = ? AND status = ?`,
			TaskStatusClaimed, leaseUntil, now, now, t.ID, TaskStatusPending)
		if e != nil {
			return nil, fmt.Errorf("领取任务失败 task_id=%s: %w", t.TaskID, e)
		}
		if n, _ := res.RowsAffected(); n == 0 {
			// 已被其他实例领走，跳过（并发下的正常竞争结果）
			continue
		}
		t.Status = TaskStatusClaimed
		t.AttemptCount++
		t.LeaseExpireAt = &leaseUntil
		if t.DispatchedAt == nil {
			t.DispatchedAt = &now
		}
		claimed = append(claimed, *t)
	}
	return claimed, nil
}

// AckTask 回报执行结果：只允许从「已领取/执行中」进入终态。
//
// 重复回报本身幂等：任务已是终态时返回 duplicated=true 而不是报错，
// 避免探针因网络抖动无限重试（IR-09）。任务不属于该探针时返回 ErrNotFound，
// 防止跨探针篡改他人任务状态。
func (s *Store) AckTask(ctx context.Context, probeID, taskID string, success bool,
	resultSummary, errorCode string, finishedAt time.Time) (bool, error) {
	if finishedAt.IsZero() {
		finishedAt = time.Now().UTC()
	}
	status := TaskStatusFailed
	if success {
		status = TaskStatusSucceeded
		errorCode = ""
	}
	res, err := s.db.ExecContext(ctx, `
		UPDATE ce_task
		   SET status = ?, result_summary = ?, error_code = ?, finished_at = ?, updated_at = ?
		 WHERE task_id = ? AND probe_id = ? AND status IN (?, ?)`,
		status, truncate(resultSummary, 1000), errorCode, finishedAt, time.Now().UTC(),
		taskID, probeID, TaskStatusClaimed, TaskStatusRunning)
	if err != nil {
		return false, fmt.Errorf("回写任务结果失败: %w", err)
	}
	if n, _ := res.RowsAffected(); n > 0 {
		return false, nil
	}

	// 没有更新到：区分「已是终态」与「任务不存在/不属于该探针」
	t, e := s.GetTask(ctx, taskID)
	if e != nil {
		return false, e
	}
	if t.ProbeID != probeID {
		return false, ErrNotFound
	}
	if t.Status == TaskStatusSucceeded || t.Status == TaskStatusFailed || t.Status == TaskStatusAbandoned {
		return true, nil
	}
	return false, fmt.Errorf("任务状态不允许回报 status=%d", t.Status)
}

// ReclaimExpiredTasks 回收超租约任务：未超次数的退回待执行，超次数的置放弃。
// 返回 (回收数, 放弃数)。
func (s *Store) ReclaimExpiredTasks(ctx context.Context, now time.Time, limit int) (int, int, error) {
	if limit <= 0 {
		return 0, 0, nil
	}
	rows, err := s.db.QueryContext(ctx, `
		SELECT id, task_id, attempt_count, max_attempt FROM ce_task
		 WHERE status = ? AND lease_expire_at IS NOT NULL AND lease_expire_at < ?
		 ORDER BY lease_expire_at ASC
		 LIMIT ?`, TaskStatusClaimed, now, limit)
	if err != nil {
		return 0, 0, fmt.Errorf("查询超租约任务失败: %w", err)
	}
	defer func() { _ = rows.Close() }()

	type expired struct {
		id         int64
		taskID     string
		attempt    int
		maxAttempt int
	}
	var list []expired
	for rows.Next() {
		var e expired
		if err := rows.Scan(&e.id, &e.taskID, &e.attempt, &e.maxAttempt); err != nil {
			return 0, 0, fmt.Errorf("读取超租约任务失败: %w", err)
		}
		list = append(list, e)
	}
	if err := rows.Err(); err != nil {
		return 0, 0, fmt.Errorf("遍历超租约任务失败: %w", err)
	}

	reclaimed, abandoned := 0, 0
	for _, e := range list {
		if e.attempt >= e.maxAttempt {
			res, err := s.db.ExecContext(ctx, `
				UPDATE ce_task SET status = ?, error_code = ?, finished_at = ?, updated_at = ?
				 WHERE id = ? AND status = ?`,
				TaskStatusAbandoned, "LEASE_EXPIRED", now, now, e.id, TaskStatusClaimed)
			if err != nil {
				return reclaimed, abandoned, fmt.Errorf("放弃任务失败 task_id=%s: %w", e.taskID, err)
			}
			if n, _ := res.RowsAffected(); n > 0 {
				abandoned++
			}
			continue
		}
		res, err := s.db.ExecContext(ctx, `
			UPDATE ce_task SET status = ?, lease_expire_at = NULL, updated_at = ?
			 WHERE id = ? AND status = ?`,
			TaskStatusPending, now, e.id, TaskStatusClaimed)
		if err != nil {
			return reclaimed, abandoned, fmt.Errorf("回收任务失败 task_id=%s: %w", e.taskID, err)
		}
		if n, _ := res.RowsAffected(); n > 0 {
			reclaimed++
		}
	}
	return reclaimed, abandoned, nil
}

// GetTask 按任务标识查询
func (s *Store) GetTask(ctx context.Context, taskID string) (*Task, error) {
	return scanTaskRow(s.db.QueryRowContext(ctx, taskSelectSQL+` WHERE task_id = ?`, taskID))
}

// ListTasks 按探针与状态查询，供自检与运维排查
func (s *Store) ListTasks(ctx context.Context, probeID string, statuses []int, limit int) ([]*Task, error) {
	if limit <= 0 {
		limit = 50
	}
	q := taskSelectSQL
	args := make([]any, 0, len(statuses)+2)
	if probeID != "" {
		q += ` WHERE probe_id = ?`
		args = append(args, probeID)
	} else {
		q += ` WHERE 1 = 1`
	}
	if len(statuses) > 0 {
		q += ` AND status IN (` + probePlaceholders(len(statuses)) + `)`
		for _, st := range statuses {
			args = append(args, st)
		}
	}
	q += ` ORDER BY id DESC LIMIT ?`
	args = append(args, limit)

	rows, err := s.db.QueryContext(ctx, q, args...)
	if err != nil {
		return nil, fmt.Errorf("查询任务失败: %w", err)
	}
	defer func() { _ = rows.Close() }()

	var out []*Task
	for rows.Next() {
		t, e := scanTaskRow(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, t)
	}
	return out, rows.Err()
}

// AgentEvent 探针事件，对应表 ce_agent_event
type AgentEvent struct {
	EventKey         string
	ProbeID          string
	EventType        string
	TriggerCondition string
	Action           string
	Result           string
	Source           string
	TaskID           string
	Detail           string
	OccurredAt       time.Time
}

// InsertAgentEvents 批量写入探针事件，event_key 唯一键保证重复上报幂等。
// 返回实际落库数与幂等命中数。
func (s *Store) InsertAgentEvents(ctx context.Context, events []AgentEvent) (int, int, error) {
	recorded, duplicated := 0, 0
	now := time.Now().UTC()
	for _, e := range events {
		occurred := e.OccurredAt
		if occurred.IsZero() {
			occurred = now
		}
		_, err := s.db.ExecContext(ctx, `
			INSERT INTO ce_agent_event (event_key, probe_id, event_type, trigger_condition, action,
			                            result, source, task_id, detail, occurred_at, created_at)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
			e.EventKey, e.ProbeID, e.EventType, truncate(e.TriggerCondition, 255),
			truncate(e.Action, 255), e.Result, e.Source, e.TaskID, truncate(e.Detail, 1000),
			occurred, now)
		if isDuplicate(err) {
			duplicated++
			continue
		}
		if err != nil {
			return recorded, duplicated, fmt.Errorf("写入探针事件失败 event_key=%s: %w", e.EventKey, err)
		}
		recorded++
	}
	return recorded, duplicated, nil
}

// nullableJSON params 为空时写 NULL，避免把空串塞进 JSON 列导致语法错误。
func nullableJSON(s string) any {
	if s == "" {
		return nil
	}
	return s
}

// truncate 按字符（rune）截断，避免把中文截成半个字符写库报错。
func truncate(s string, max int) string {
	if max <= 0 || len(s) <= max {
		return s
	}
	r := []rune(s)
	if len(r) <= max {
		return s
	}
	return string(r[:max])
}
