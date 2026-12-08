package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"
)

// 告警状态（与 proto / 表注释保持一致）
const (
	AlertStatusPending    = 0 // 待通知
	AlertStatusNotified   = 1 // 已通知，待成单
	AlertStatusTicketed   = 2 // 已成单
	AlertStatusSuppressed = 3 // 被依赖抑制
	AlertStatusSilenced   = 4 // 维护窗口静默
)

// AlertRule 分级与合并窗口规则，对应表 alert_rule
type AlertRule struct {
	RuleName      string
	Level         int
	ThresholdDesc string
	WindowSec     int
}

// AlertEvent 进入收敛链路的原始告警事件（已由 logic 层完成规则匹配与窗口对齐）
type AlertEvent struct {
	SourceType     string
	SourceID       string
	SourceIP       string
	Hostname       string
	Metric         string
	Level          int
	Title          string
	Content        string
	ThresholdDesc  string
	DedupKey       string
	WindowStart    time.Time
	OccurAt        time.Time
	Status         int
	SuppressReason string
}

// AlertRow 告警单只读视图
type AlertRow struct {
	ID             int64
	AlertNo        string
	DedupKey       string
	SourceType     string
	SourceID       string
	SourceIP       string
	Hostname       string
	Metric         string
	Level          int
	Title          string
	Content        string
	ThresholdDesc  string
	FirstOccurAt   time.Time
	LastOccurAt    time.Time
	OccurCount     int
	Status         int
	SuppressReason string
	NotifyChannels string
	NotifiedAt     *time.Time
	TicketNo       string
	TicketedAt     *time.Time
	CreatedAt      time.Time
}

// FindAlertRule 按优先级匹配分级规则；source_type/metric 支持 '*' 通配。
// 规则缺失时返回 ErrNotFound，由调用方决定兜底级别（禁止在此写死默认级别）。
func (s *Store) FindAlertRule(ctx context.Context, sourceType, metric string) (*AlertRule, error) {
	var r AlertRule
	err := s.db.QueryRowContext(ctx, `
		SELECT rule_name, level, threshold_desc, window_sec
		  FROM alert_rule
		 WHERE enabled = 1
		   AND (source_type = ? OR source_type = '*')
		   AND (metric = ? OR metric = '*')
		 ORDER BY priority ASC, id ASC
		 LIMIT 1`, sourceType, metric).
		Scan(&r.RuleName, &r.Level, &r.ThresholdDesc, &r.WindowSec)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, fmt.Errorf("查询告警规则失败: %w", err)
	}
	return &r, nil
}

// InMaintenanceWindow 判定某一时刻是否落在维护窗口内（§7.6 第四步）。
func (s *Store) InMaintenanceWindow(ctx context.Context, sourceType, sourceID string, at time.Time) (bool, string, error) {
	var name string
	err := s.db.QueryRowContext(ctx, `
		SELECT name FROM alert_maintenance_window
		 WHERE enabled = 1
		   AND ? >= starts_at AND ? < ends_at
		   AND (source_type = ? OR source_type = '*')
		   AND (source_id = ? OR source_id = '*')
		 ORDER BY id ASC
		 LIMIT 1`, at, at, sourceType, sourceID).Scan(&name)
	if errors.Is(err, sql.ErrNoRows) {
		return false, "", nil
	}
	if err != nil {
		return false, "", fmt.Errorf("查询维护窗口失败: %w", err)
	}
	return true, name, nil
}

// HasActiveHigherLevelAlert 同来源是否已存在更高级别的活跃告警。
//
// 这是「依赖抑制」的同源部分：同一来源（如同一台主机）在窗口内已有更高等级告警时，
// 更低等级的衍生告警不再重复通知，避免同一故障触发多条外呼。
//
// 跨资产的部分见 FindActiveHigherLevelAlertByIPs（依赖 CMDB 拓扑，通道见 ADR-001）。
func (s *Store) HasActiveHigherLevelAlert(ctx context.Context, sourceType, sourceID string,
	since time.Time, level int, excludeDedupKey string) (bool, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `
		SELECT COUNT(*) FROM alert
		 WHERE source_type = ? AND source_id = ?
		   AND level < ?
		   AND last_occur_at >= ?
		   AND status IN (0, 1, 2)
		   AND dedup_key <> ?`,
		sourceType, sourceID, level, since, excludeDedupKey).Scan(&n)
	if err != nil {
		return false, fmt.Errorf("查询同源高等级告警失败: %w", err)
	}
	return n > 0, nil
}

// FindActiveHigherLevelAlertByIPs 拓扑级依赖抑制判定（§7.6 第三步，通道见 ADR-001）。
//
// 在「上游资产 IP 集合」中查找是否存在更高级别的活跃告警：存在则说明本条告警大概率是
// 上游故障的衍生结果，不应再外发与成单。返回命中的上游 IP 与告警号，
// 供 suppress_reason 记录根因，便于回溯「这条为什么没通知」。
//
// 只匹配 level 数值更小（更严重）的告警：上游的 P4 提示不应当压制下游的 P0 致命告警。
// 上游 IP 集合由调用方通过 CMDB 拓扑快照算出，本方法不做任何归属推断。
func (s *Store) FindActiveHigherLevelAlertByIPs(ctx context.Context, ips []string, since time.Time,
	level int, excludeDedupKey string) (rootIP, alertNo string, hit bool, err error) {
	if len(ips) == 0 {
		return "", "", false, nil
	}
	args := make([]any, 0, len(ips)+3)
	for _, ip := range ips {
		args = append(args, ip)
	}
	args = append(args, level, since, excludeDedupKey)

	err = s.db.QueryRowContext(ctx, `
		SELECT source_ip, alert_no FROM alert
		 WHERE source_ip IN (`+probePlaceholders(len(ips))+`)
		   AND level < ?
		   AND last_occur_at >= ?
		   AND status IN (0, 1, 2)
		   AND dedup_key <> ?
		 ORDER BY level ASC, last_occur_at DESC
		 LIMIT 1`, args...).Scan(&rootIP, &alertNo)
	if errors.Is(err, sql.ErrNoRows) {
		return "", "", false, nil
	}
	if err != nil {
		return "", "", false, fmt.Errorf("查询上游活跃告警失败: %w", err)
	}
	return rootIP, alertNo, true, nil
}

// UpsertAlert 落库并完成「同源去重 + 时间窗合并」（§7.6 第一、二步）。
//
// 幂等依据是唯一键 uk_dedup_window(dedup_key, window_start)：
// 并发或重复投递时插入会撞唯一键，转为累加 occur_count，绝不会产生第二条告警（IR-09）。
// 返回 merged=true 表示并入已有告警。
func (s *Store) UpsertAlert(ctx context.Context, ev AlertEvent) (*AlertRow, bool, error) {
	now := time.Now().UTC()
	occurAt := ev.OccurAt
	if occurAt.IsZero() {
		occurAt = now
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, false, fmt.Errorf("开启事务失败: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	res, err := tx.ExecContext(ctx, `
		INSERT INTO alert (alert_no, dedup_key, window_start, source_type, source_id, source_ip, hostname,
		                   metric, level, title, content, threshold_desc, first_occur_at, last_occur_at,
		                   occur_count, status, suppress_reason, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)`,
		// alert_no 先占位，插入后按自增 id 回填，保证对外编号可读且唯一
		fmt.Sprintf("TMP-%d-%s", now.UnixNano(), ev.DedupKey[:min(8, len(ev.DedupKey))]),
		ev.DedupKey, ev.WindowStart, ev.SourceType, ev.SourceID, ev.SourceIP, ev.Hostname,
		ev.Metric, ev.Level, ev.Title, ev.Content, ev.ThresholdDesc, occurAt, occurAt,
		ev.Status, ev.SuppressReason, now, now)

	if err != nil {
		if isDuplicate(err) {
			// 命中时间窗内已有告警：合并计数，不新增
			if _, e := tx.ExecContext(ctx, `
				UPDATE alert SET last_occur_at = ?, occur_count = occur_count + 1, updated_at = ?
				 WHERE dedup_key = ? AND window_start = ?`,
				occurAt, now, ev.DedupKey, ev.WindowStart); e != nil {
				return nil, false, fmt.Errorf("合并告警失败: %w", e)
			}
			row, e := scanAlertRow(tx.QueryRowContext(ctx, alertSelectSQL+`
				 WHERE dedup_key = ? AND window_start = ?`, ev.DedupKey, ev.WindowStart))
			if e != nil {
				return nil, false, e
			}
			if e = tx.Commit(); e != nil {
				return nil, false, fmt.Errorf("提交事务失败: %w", e)
			}
			return row, true, nil
		}
		return nil, false, fmt.Errorf("写入告警失败: %w", err)
	}

	id, err := res.LastInsertId()
	if err != nil {
		return nil, false, fmt.Errorf("获取告警主键失败: %w", err)
	}
	alertNo := fmt.Sprintf("AL%s-%06d", occurAt.Format("20060102"), id)
	if _, err = tx.ExecContext(ctx, `UPDATE alert SET alert_no = ? WHERE id = ?`, alertNo, id); err != nil {
		return nil, false, fmt.Errorf("回填告警号失败: %w", err)
	}
	if err = tx.Commit(); err != nil {
		return nil, false, fmt.Errorf("提交事务失败: %w", err)
	}

	return &AlertRow{
		ID: id, AlertNo: alertNo, DedupKey: ev.DedupKey, SourceType: ev.SourceType,
		SourceID: ev.SourceID, SourceIP: ev.SourceIP, Hostname: ev.Hostname, Metric: ev.Metric,
		Level: ev.Level, Title: ev.Title, Content: ev.Content, ThresholdDesc: ev.ThresholdDesc,
		FirstOccurAt: occurAt, LastOccurAt: occurAt, OccurCount: 1, Status: ev.Status,
		SuppressReason: ev.SuppressReason, CreatedAt: now,
	}, false, nil
}

const alertSelectSQL = `SELECT id, alert_no, dedup_key, source_type, source_id, source_ip, hostname, metric,
	       level, title, content, threshold_desc, first_occur_at, last_occur_at, occur_count,
	       status, suppress_reason, notify_channels, notified_at, ticket_no, ticketed_at, created_at
	  FROM alert`

func scanAlertRow(row *sql.Row) (*AlertRow, error) {
	var (
		r          AlertRow
		notifiedAt sql.NullTime
		ticketedAt sql.NullTime
		ticketNo   sql.NullString
	)
	err := row.Scan(&r.ID, &r.AlertNo, &r.DedupKey, &r.SourceType, &r.SourceID, &r.SourceIP,
		&r.Hostname, &r.Metric, &r.Level, &r.Title, &r.Content, &r.ThresholdDesc,
		&r.FirstOccurAt, &r.LastOccurAt, &r.OccurCount, &r.Status, &r.SuppressReason,
		&r.NotifyChannels, &notifiedAt, &ticketNo, &ticketedAt, &r.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, fmt.Errorf("读取告警失败: %w", err)
	}
	if notifiedAt.Valid {
		r.NotifiedAt = &notifiedAt.Time
	}
	if ticketedAt.Valid {
		r.TicketedAt = &ticketedAt.Time
	}
	if ticketNo.Valid {
		r.TicketNo = ticketNo.String
	}
	return &r, nil
}

// AlertFilter 告警列表查询条件
type AlertFilter struct {
	Level  int32 // -1 全部
	Status int32 // -1 全部
	// OnlyStatus 非 -1 时优先作为唯一状态过滤（供 pending 扫描使用，避免与 Status 语义混淆）
	Keyword   string
	FromTs    int64
	ToTs      int64
	PageNo    int64
	PageSize  int64
	StatusIn  []int32
	ScopeRestricted bool
	ScopeIPs        []string
}

func buildAlertWhere(f AlertFilter) (string, []any) {
	var conds []string
	var args []any

	if f.ScopeRestricted {
		if len(f.ScopeIPs) == 0 {
			conds = append(conds, "1 = 0")
		} else {
			conds = append(conds, "source_ip IN ("+probePlaceholders(len(f.ScopeIPs))+")")
			for _, ip := range f.ScopeIPs {
				args = append(args, ip)
			}
		}
	}
	if f.Level >= 0 {
		conds = append(conds, "level = ?")
		args = append(args, f.Level)
	}
	if len(f.StatusIn) > 0 {
		conds = append(conds, "status IN ("+probePlaceholders(len(f.StatusIn))+")")
		for _, st := range f.StatusIn {
			args = append(args, st)
		}
	} else if f.Status >= 0 {
		conds = append(conds, "status = ?")
		args = append(args, f.Status)
	}
	if f.FromTs > 0 {
		conds = append(conds, "last_occur_at >= ?")
		args = append(args, time.UnixMilli(f.FromTs).UTC())
	}
	if f.ToTs > 0 {
		conds = append(conds, "last_occur_at <= ?")
		args = append(args, time.UnixMilli(f.ToTs).UTC())
	}
	if k := strings.TrimSpace(f.Keyword); k != "" {
		like := "%" + escapeLike(k) + "%"
		conds = append(conds, "(alert_no LIKE ? OR source_id LIKE ? OR source_ip LIKE ? OR title LIKE ?)")
		args = append(args, like, like, like, like)
	}
	if len(conds) == 0 {
		return "", args
	}
	return " WHERE " + strings.Join(conds, " AND "), args
}

// CountAlerts 统计条数，与 ListAlerts 复用同一条件构造，保证分页总数一致
func (s *Store) CountAlerts(ctx context.Context, f AlertFilter) (int64, error) {
	where, args := buildAlertWhere(f)
	var n int64
	if err := s.db.QueryRowContext(ctx, "SELECT COUNT(*) FROM alert"+where, args...).Scan(&n); err != nil {
		return 0, fmt.Errorf("统计告警失败: %w", err)
	}
	return n, nil
}

// ListAlerts 分页查询告警
func (s *Store) ListAlerts(ctx context.Context, f AlertFilter) ([]*AlertRow, error) {
	where, args := buildAlertWhere(f)
	args = append(args, f.PageSize, (f.PageNo-1)*f.PageSize)
	rows, err := s.db.QueryContext(ctx, alertSelectSQL+where+` ORDER BY last_occur_at DESC, id DESC LIMIT ? OFFSET ?`, args...)
	if err != nil {
		return nil, fmt.Errorf("查询告警列表失败: %w", err)
	}
	defer func() { _ = rows.Close() }()

	out := make([]*AlertRow, 0, 16)
	for rows.Next() {
		var (
			r          AlertRow
			notifiedAt sql.NullTime
			ticketedAt sql.NullTime
			ticketNo   sql.NullString
		)
		if err := rows.Scan(&r.ID, &r.AlertNo, &r.DedupKey, &r.SourceType, &r.SourceID, &r.SourceIP,
			&r.Hostname, &r.Metric, &r.Level, &r.Title, &r.Content, &r.ThresholdDesc,
			&r.FirstOccurAt, &r.LastOccurAt, &r.OccurCount, &r.Status, &r.SuppressReason,
			&r.NotifyChannels, &notifiedAt, &ticketNo, &ticketedAt, &r.CreatedAt); err != nil {
			return nil, fmt.Errorf("读取告警行失败: %w", err)
		}
		if notifiedAt.Valid {
			r.NotifiedAt = &notifiedAt.Time
		}
		if ticketedAt.Valid {
			r.TicketedAt = &ticketedAt.Time
		}
		if ticketNo.Valid {
			r.TicketNo = ticketNo.String
		}
		out = append(out, &r)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("遍历告警列表失败: %w", err)
	}
	return out, nil
}

// GetAlert 按告警号查询
func (s *Store) GetAlert(ctx context.Context, alertNo string) (*AlertRow, error) {
	return scanAlertRow(s.db.QueryRowContext(ctx, alertSelectSQL+" WHERE alert_no = ?", alertNo))
}

// CountByLevel 分级统计
func (s *Store) CountByLevel(ctx context.Context, f AlertFilter) (map[int]int64, error) {
	where, args := buildAlertWhere(f)
	rows, err := s.db.QueryContext(ctx, "SELECT level, COUNT(*) FROM alert"+where+" GROUP BY level", args...)
	if err != nil {
		return nil, fmt.Errorf("分级统计失败: %w", err)
	}
	defer func() { _ = rows.Close() }()
	out := map[int]int64{}
	for rows.Next() {
		var lv int
		var n int64
		if err := rows.Scan(&lv, &n); err != nil {
			return nil, fmt.Errorf("读取分级统计失败: %w", err)
		}
		out[lv] = n
	}
	return out, rows.Err()
}

// CountByStatus 状态计数，供统计卡片使用
func (s *Store) CountByStatus(ctx context.Context, f AlertFilter) (map[int]int64, error) {
	where, args := buildAlertWhere(f)
	rows, err := s.db.QueryContext(ctx, "SELECT status, COUNT(*) FROM alert"+where+" GROUP BY status", args...)
	if err != nil {
		return nil, fmt.Errorf("状态统计失败: %w", err)
	}
	defer func() { _ = rows.Close() }()
	out := map[int]int64{}
	for rows.Next() {
		var st int
		var n int64
		if err := rows.Scan(&st, &n); err != nil {
			return nil, fmt.Errorf("读取状态统计失败: %w", err)
		}
		out[st] = n
	}
	return out, rows.Err()
}

// SumOccurCount 原始告警事件数（合并前）：∑occur_count。
// 用于报表「收敛前后对比」（FR-OM-25）：收敛后条数由 COUNT(*) 得出，
// 两者相除即为降噪率，口径可回溯到每条告警的 occur_count。
func (s *Store) SumOccurCount(ctx context.Context, f AlertFilter) (int64, error) {
	where, args := buildAlertWhere(f)
	var n int64
	if err := s.db.QueryRowContext(ctx, "SELECT COALESCE(SUM(occur_count), 0) FROM alert"+where, args...).Scan(&n); err != nil {
		return 0, fmt.Errorf("统计原始告警事件失败: %w", err)
	}
	return n, nil
}

// MarkAlertNotified 通知完成回写：仅允许 0→1，重复调用幂等。
func (s *Store) MarkAlertNotified(ctx context.Context, alertNo string, channels []string, at time.Time) (bool, error) {
	if at.IsZero() {
		at = time.Now().UTC()
	}
	res, err := s.db.ExecContext(ctx, `
		UPDATE alert SET status = ?, notify_channels = ?, notified_at = ?, updated_at = ?
		 WHERE alert_no = ? AND status = ?`,
		AlertStatusNotified, strings.Join(channels, ","), at, time.Now().UTC(),
		alertNo, AlertStatusPending)
	if err != nil {
		return false, fmt.Errorf("回写通知状态失败: %w", err)
	}
	n, _ := res.RowsAffected()
	return n > 0, nil
}

// MarkAlertTicketed 成单完成回写：仅允许 1→2，且工单号不可被覆盖为不同值。
// 这条约束保证「重复投递不重复成单」（IR-09）。
func (s *Store) MarkAlertTicketed(ctx context.Context, alertNo, ticketNo string, at time.Time) (bool, error) {
	if at.IsZero() {
		at = time.Now().UTC()
	}
	res, err := s.db.ExecContext(ctx, `
		UPDATE alert SET status = ?, ticket_no = ?, ticketed_at = ?, updated_at = ?
		 WHERE alert_no = ? AND status = ?`,
		AlertStatusTicketed, ticketNo, at, time.Now().UTC(), alertNo, AlertStatusNotified)
	if err != nil {
		return false, fmt.Errorf("回写成单状态失败: %w", err)
	}
	n, _ := res.RowsAffected()
	return n > 0, nil
}

// ListPendingAlerts 待处理告警，供 Java 工单侧扫描。
//
// 同时包含「待通知(0)」与「已通知待成单(1)」两种状态：
//   - 0 → 尚未通知，调用方需先通知再成单；
//   - 1 → 已通知但上次成单失败，本轮只补偿成单，不重复通知（避免短信/电话轰炸）。
//
// 结论为 2/3/4 的记录不会再进入本查询，天然满足「未收敛/被抑制不得成单」（IR-01）。
func (s *Store) ListPendingAlerts(ctx context.Context, limit int64) ([]*AlertRow, error) {
	return s.ListAlerts(ctx, AlertFilter{
		Level:    -1,
		StatusIn: []int32{AlertStatusPending, AlertStatusNotified},
		// 内部扫描不做用户数据范围过滤，鉴权与范围在 Java 侧生效
		PageNo:   1,
		PageSize: limit,
	})
}
