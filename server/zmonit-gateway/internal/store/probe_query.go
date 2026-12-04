package store

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
	"time"
)

// ProbeFilter 探针列表查询条件
type ProbeFilter struct {
	GroupName string
	Status    int32 // -1 全部 / 0 离线 / 1 在线
	Keyword   string
	PageNo    int64
	PageSize  int64

	// 数据可见范围：ce_probe 本身不带组织归属，可见性由所属资产（cmdb_ci）决定，
	// 由调用方换算成 IP 白名单后下推（IR-10）。ScopeRestricted=false 表示不限。
	ScopeRestricted bool
	ScopeIPs        []string
}

// ProbeRow 探针台账视图（只读）
type ProbeRow struct {
	ProbeID           string
	Hostname          string
	IP                string
	OS                string
	Arch              string
	AgentVersion      string
	GroupName         string
	TagsJSON          string
	Status            int
	LastHeartbeatAt   *time.Time
	RegisteredAt      time.Time
	OfflineNotifiedAt *time.Time
}

// buildProbeWhere 构造参数化条件；值一律走占位符，禁止拼接用户输入。
func buildProbeWhere(f ProbeFilter) (string, []any) {
	var conds []string
	var args []any

	// 数据范围先于其它条件：受限且白名单为空时必须返回空集，禁止退化为"不过滤"（IR-10）。
	if f.ScopeRestricted {
		if len(f.ScopeIPs) == 0 {
			conds = append(conds, "1 = 0")
		} else {
			conds = append(conds, "ip IN ("+probePlaceholders(len(f.ScopeIPs))+")")
			for _, ip := range f.ScopeIPs {
				args = append(args, ip)
			}
		}
	}

	if f.GroupName != "" {
		conds = append(conds, "group_name = ?")
		args = append(args, f.GroupName)
	}
	if f.Status == 0 || f.Status == 1 {
		conds = append(conds, "status = ?")
		args = append(args, f.Status)
	}
	if kw := strings.TrimSpace(f.Keyword); kw != "" {
		// LIKE 通配符转义，避免用户输入 % 造成全表扫描
		pattern := "%" + escapeLike(kw) + "%"
		conds = append(conds, "(probe_id LIKE ? ESCAPE '\\\\' OR hostname LIKE ? ESCAPE '\\\\' OR ip LIKE ? ESCAPE '\\\\')")
		args = append(args, pattern, pattern, pattern)
	}

	if len(conds) == 0 {
		return "", args
	}
	return " WHERE " + strings.Join(conds, " AND "), args
}

func escapeLike(s string) string {
	r := strings.NewReplacer("\\", "\\\\", "%", "\\%", "_", "\\_")
	return r.Replace(s)
}

// probePlaceholders 生成 n 个占位符，仅用于占位符文本，值始终走参数绑定。
func probePlaceholders(n int) string {
	return strings.TrimSuffix(strings.Repeat("?,", n), ",")
}

// CountProbes 符合条件的总数
func (s *Store) CountProbes(ctx context.Context, f ProbeFilter) (int64, error) {
	where, args := buildProbeWhere(f)
	var total int64
	err := s.db.QueryRowContext(ctx, "SELECT COUNT(*) FROM ce_probe"+where, args...).Scan(&total)
	return total, err
}

// ListProbes 分页查询探针台账。
// 分页使用 LIMIT/OFFSET，调用方须限制 PageSize 上限，避免深翻页全表扫描（AGENTS.md §0.10）。
func (s *Store) ListProbes(ctx context.Context, f ProbeFilter) ([]ProbeRow, error) {
	where, args := buildProbeWhere(f)
	offset := (f.PageNo - 1) * f.PageSize
	if offset < 0 {
		offset = 0
	}
	args = append(args, f.PageSize, offset)

	query := "SELECT probe_id, hostname, ip, os, arch, agent_version, group_name," +
		" COALESCE(tags, JSON_OBJECT()), status, last_heartbeat_at, registered_at, offline_notified_at" +
		" FROM ce_probe" + where +
		" ORDER BY status DESC, probe_id ASC LIMIT ? OFFSET ?"

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []ProbeRow
	for rows.Next() {
		var (
			r       ProbeRow
			lhb     sql.NullTime
			ona     sql.NullTime
			regAt   sql.NullTime
		)
		if err := rows.Scan(&r.ProbeID, &r.Hostname, &r.IP, &r.OS, &r.Arch, &r.AgentVersion,
			&r.GroupName, &r.TagsJSON, &r.Status, &lhb, &regAt, &ona); err != nil {
			return nil, err
		}
		if lhb.Valid {
			r.LastHeartbeatAt = &lhb.Time
		}
		if ona.Valid {
			r.OfflineNotifiedAt = &ona.Time
		}
		if regAt.Valid {
			r.RegisteredAt = regAt.Time
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// GetProbeRow 按 probe_id 查单条，不存在返回 ErrNotFound
func (s *Store) GetProbeRow(ctx context.Context, probeID string) (*ProbeRow, error) {
	var (
		r     ProbeRow
		lhb   sql.NullTime
		ona   sql.NullTime
		regAt sql.NullTime
	)
	err := s.db.QueryRowContext(ctx,
		`SELECT probe_id, hostname, ip, os, arch, agent_version, group_name,
		        COALESCE(tags, JSON_OBJECT()), status, last_heartbeat_at, registered_at, offline_notified_at
		   FROM ce_probe WHERE probe_id = ?`, probeID).
		Scan(&r.ProbeID, &r.Hostname, &r.IP, &r.OS, &r.Arch, &r.AgentVersion,
			&r.GroupName, &r.TagsJSON, &r.Status, &lhb, &regAt, &ona)
	if err == sql.ErrNoRows {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if lhb.Valid {
		r.LastHeartbeatAt = &lhb.Time
	}
	if ona.Valid {
		r.OfflineNotifiedAt = &ona.Time
	}
	if regAt.Valid {
		r.RegisteredAt = regAt.Time
	}
	return &r, nil
}

// ProbeStats 在线/离线统计。
// 与 ListProbes 共用同一条件构造函数，保证统计卡片与列表口径一致（IR-10）。
// 调用方须将 Status 置为 -1，避免零值被当作"仅离线"。
func (s *Store) ProbeStats(ctx context.Context, f ProbeFilter) (total, online, offline int64, err error) {
	where, args := buildProbeWhere(f)
	query := "SELECT COUNT(*), SUM(CASE WHEN status = 1 THEN 1 ELSE 0 END)," +
		" SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END) FROM ce_probe" + where

	var on, off sql.NullInt64
	if err = s.db.QueryRowContext(ctx, query, args...).Scan(&total, &on, &off); err != nil {
		return 0, 0, 0, fmt.Errorf("统计探针状态失败: %w", err)
	}
	return total, on.Int64, off.Int64, nil
}
