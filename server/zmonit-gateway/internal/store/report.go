package store

import (
	"context"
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
