package store

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

// Probe 探针台账实体，对应表 ce_probe
type Probe struct {
	ProbeID           string
	ProbeKeyHash      string
	Hostname          string
	IP                string
	OS                string
	Arch              string
	AgentVersion      string
	GroupName         string
	TagsJSON          string
	Status            int
	LastHeartbeatAt   *time.Time
	OfflineNotifiedAt *time.Time
	RegisteredAt      time.Time
}

// InsertNonce 记录注册 nonce；唯一键冲突即视为重放（FR-CE-11）。
func (s *Store) InsertNonce(ctx context.Context, nonce, probeID string) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO ce_probe_nonce (nonce, probe_id, created_at) VALUES (?, ?, ?)`,
		nonce, probeID, time.Now().UTC())
	if isDuplicate(err) {
		return ErrDuplicated
	}
	return err
}

// GetProbe 按 probe_id 查询；不存在返回 ErrNotFound。
func (s *Store) GetProbe(ctx context.Context, probeID string) (*Probe, error) {
	var (
		p   Probe
		lhb sql.NullTime
		ona sql.NullTime
	)
	err := s.db.QueryRowContext(ctx,
		`SELECT probe_id, probe_key_hash, hostname, ip, os, arch, agent_version, group_name,
		        COALESCE(tags, JSON_OBJECT()), status, last_heartbeat_at, offline_notified_at, registered_at
		   FROM ce_probe WHERE probe_id = ?`, probeID).
		Scan(&p.ProbeID, &p.ProbeKeyHash, &p.Hostname, &p.IP, &p.OS, &p.Arch, &p.AgentVersion,
			&p.GroupName, &p.TagsJSON, &p.Status, &lhb, &ona, &p.RegisteredAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if lhb.Valid {
		p.LastHeartbeatAt = &lhb.Time
	}
	if ona.Valid {
		p.OfflineNotifiedAt = &ona.Time
	}
	return &p, nil
}

// CreateProbe 首次注册建档。唯一键冲突说明并发注册同一探针，交由上层按幂等处理。
func (s *Store) CreateProbe(ctx context.Context, p *Probe) error {
	now := time.Now().UTC()
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO ce_probe
		   (probe_id, probe_key_hash, hostname, ip, os, arch, agent_version, group_name, tags,
		    status, last_heartbeat_at, registered_at, created_at, updated_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)`,
		p.ProbeID, p.ProbeKeyHash, p.Hostname, p.IP, p.OS, p.Arch, p.AgentVersion, p.GroupName,
		p.TagsJSON, now, now, now, now)
	if isDuplicate(err) {
		return ErrDuplicated
	}
	return err
}

// TouchProbe 刷新探针上报的身份信息并置为在线；恢复在线时清空离线告警标记。
func (s *Store) TouchProbe(ctx context.Context, p *Probe) error {
	now := time.Now().UTC()
	_, err := s.db.ExecContext(ctx,
		`UPDATE ce_probe
		    SET hostname = ?, ip = ?, os = ?, arch = ?, agent_version = ?, group_name = ?,
		        tags = ?, status = 1, last_heartbeat_at = ?, offline_notified_at = NULL, updated_at = ?
		  WHERE probe_id = ?`,
		p.Hostname, p.IP, p.OS, p.Arch, p.AgentVersion, p.GroupName, p.TagsJSON, now, now, p.ProbeID)
	return err
}

// UpdateHeartbeat 仅刷新心跳时间并置在线，恢复在线时清空离线标记（保证下次离线可再次告警）。
func (s *Store) UpdateHeartbeat(ctx context.Context, probeID string, at time.Time, agentVersion string) error {
	_, err := s.db.ExecContext(ctx,
		`UPDATE ce_probe
		    SET last_heartbeat_at = ?, status = 1, offline_notified_at = NULL,
		        agent_version = ?, updated_at = ?
		  WHERE probe_id = ?`,
		at, agentVersion, at, probeID)
	return err
}

// InsertCredential 落库短期凭据哈希（FR-CE-11），明文只在响应中出现一次。
func (s *Store) InsertCredential(ctx context.Context, probeID, hash string, issuedAt, expiresAt time.Time) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO ce_probe_credential (probe_id, credential_hash, issued_at, expires_at, created_at)
		 VALUES (?, ?, ?, ?, ?)`,
		probeID, hash, issuedAt, expiresAt, issuedAt)
	return err
}

// ResolveCredential 校验凭据有效性，返回所属 probe_id。失效、过期、吊销一律返回 ErrNotFound。
func (s *Store) ResolveCredential(ctx context.Context, hash string) (string, error) {
	var probeID string
	err := s.db.QueryRowContext(ctx,
		`SELECT probe_id FROM ce_probe_credential
		  WHERE credential_hash = ? AND revoked_at IS NULL AND expires_at > ?`,
		hash, time.Now().UTC()).Scan(&probeID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNotFound
	}
	if err != nil {
		return "", err
	}
	return probeID, nil
}

// ListTimedOutProbes 查询已超阈值且未告警过的在线探针，用于离线判定（FR-CE-08）。
func (s *Store) ListTimedOutProbes(ctx context.Context, threshold time.Time, limit int) ([]Probe, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT probe_id, hostname, group_name, last_heartbeat_at
		   FROM ce_probe
		  WHERE status = 1 AND last_heartbeat_at IS NOT NULL
		    AND last_heartbeat_at < ? AND offline_notified_at IS NULL
		  ORDER BY last_heartbeat_at ASC
		  LIMIT ?`, threshold, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []Probe
	for rows.Next() {
		var (
			p   Probe
			lhb sql.NullTime
		)
		if err := rows.Scan(&p.ProbeID, &p.Hostname, &p.GroupName, &lhb); err != nil {
			return nil, err
		}
		if lhb.Valid {
			p.LastHeartbeatAt = &lhb.Time
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

// MarkOffline 置离线并打上告警时间戳，保证同一离线周期只告警一次。
func (s *Store) MarkOffline(ctx context.Context, probeID string, at time.Time) error {
	_, err := s.db.ExecContext(ctx,
		`UPDATE ce_probe
		    SET status = 0, offline_notified_at = ?, updated_at = ?
		  WHERE probe_id = ? AND offline_notified_at IS NULL`,
		at, at, probeID)
	return err
}
