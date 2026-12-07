package store

import (
	"context"
	"strings"
	"time"
)

// Report 采集上报实体，对应表 ce_collect_report
type Report struct {
	ProbeID     string
	TaskID      string
	TargetID    string
	CollectType string
	Payload     string
	DedupKey    string
	BatchID     string
	FromCache   bool
	CollectedAt time.Time
}

// InsertReport 落库采集上报。
//
// 幂等实现：依赖 uk_report_dedup 唯一约束，命中冲突即判定为重复投递（IR-09 / FR-CE-12）。
// 禁止改为「先查再插」，并发下不成立。
func (s *Store) InsertReport(ctx context.Context, r *Report) (duplicated bool, err error) {
	fromCache := 0
	if r.FromCache {
		fromCache = 1
	}
	_, err = s.db.ExecContext(ctx,
		`INSERT INTO ce_collect_report
		   (probe_id, task_id, target_id, collect_type, payload, dedup_key, batch_id,
		    from_cache, collected_at, received_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		r.ProbeID, r.TaskID, r.TargetID, r.CollectType, r.Payload, r.DedupKey, r.BatchID,
		fromCache, r.CollectedAt, time.Now().UTC())
	if isDuplicate(err) {
		return true, nil
	}
	if err != nil {
		return false, err
	}
	return false, nil
}

// ReportRow 采集回执视图（只读）
type ReportRow struct {
	ProbeID     string
	TaskID      string
	TargetID    string
	CollectType string
	Payload     string
	FromCache   bool
	CollectedAt time.Time
	ReceivedAt  time.Time
}

// ReportFilter 回执查询条件
type ReportFilter struct {
	TaskIDs     []string
	ProbeID     string
	CollectType string
	From        time.Time
	Limit       int
}

// buildReportWhere 构造参数化条件；占位符数量只由入参长度决定，值始终绑定。
func buildReportWhere(f ReportFilter) (string, []any) {
	var conds []string
	var args []any

	// 空集合必须显式返回空集，禁止因「没有条件」退化为全表扫描
	if len(f.TaskIDs) > 0 {
		conds = append(conds, "task_id IN ("+probePlaceholders(len(f.TaskIDs))+")")
		for _, id := range f.TaskIDs {
			args = append(args, id)
		}
	}
	if f.ProbeID != "" {
		conds = append(conds, "probe_id = ?")
		args = append(args, f.ProbeID)
	}
	if f.CollectType != "" {
		conds = append(conds, "collect_type = ?")
		args = append(args, f.CollectType)
	}
	if !f.From.IsZero() {
		conds = append(conds, "collected_at >= ?")
		args = append(args, f.From.UTC())
	}
	if len(conds) == 0 {
		return " WHERE 1 = 0", nil
	}
	return " WHERE " + strings.Join(conds, " AND "), args
}

// ListReports 读取采集回执原文。payload 不做截断，解析交给调用方。
func (s *Store) ListReports(ctx context.Context, f ReportFilter) ([]ReportRow, int64, error) {
	where, args := buildReportWhere(f)

	var total int64
	if err := s.db.QueryRowContext(ctx, "SELECT COUNT(*) FROM ce_collect_report"+where, args...).Scan(&total); err != nil {
		return nil, 0, err
	}

	limit := f.Limit
	if limit <= 0 || limit > 500 {
		limit = 200
	}
	query := `SELECT probe_id, task_id, target_id, collect_type, payload, from_cache,
	                 collected_at, received_at
	            FROM ce_collect_report` + where + `
	           ORDER BY collected_at DESC, id DESC
	           LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, append(args, limit)...)
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()

	var out []ReportRow
	for rows.Next() {
		var (
			r      ReportRow
			cached int
		)
		if err := rows.Scan(&r.ProbeID, &r.TaskID, &r.TargetID, &r.CollectType, &r.Payload,
			&cached, &r.CollectedAt, &r.ReceivedAt); err != nil {
			return nil, 0, err
		}
		r.FromCache = cached == 1
		out = append(out, r)
	}
	return out, total, rows.Err()
}
