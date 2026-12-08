// Package logic 采集网关业务逻辑。
//
// 覆盖 FR：FR-CE-07 注册密钥认证、FR-CE-08 心跳与离线阈值、FR-CE-10/11 认证与防重放、
// FR-CE-12 补传去重、FR-CE-04 任务标识校验。
package logic

import (
	"context"
	"encoding/json"
	"errors"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// Gateway 探针接入逻辑
type Gateway struct {
	cfg config.Config
	st  *store.Store
	// monitor 指标落库（FR-OM-01/03）：上报原文入 ce_collect_report 后，
	// 同步解析出聚合样本写 metric_sample，供监控观测查询。
	monitor *Monitor
}

// NewGateway 构造
func NewGateway(cfg config.Config, st *store.Store, monitor *Monitor) *Gateway {
	return &Gateway{cfg: cfg, st: st, monitor: monitor}
}

// Register 探针注册。
//
// 安全链路（FR-CE-07 / FR-CE-10 / FR-CE-11）：
//  1. 传输层由双向 TLS 保证（部署层配置，见 etc/gateway.yaml 注释）；
//  2. nonce 落唯一约束，重放同一 nonce 直接拒绝；
//  3. 已登记探针比对密钥摘要；未登记探针仅当命中引导白名单才建档，禁止匿名注册；
//  4. 校验通过下发短期凭据，明文仅此一次返回，库内只存摘要。
func (g *Gateway) Register(ctx context.Context, req *cev1.RegisterRequest) (*cev1.RegisterResponse, error) {
	if req.GetProbeId() == "" || req.GetProbeKey() == "" || req.GetNonce() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id / probe_key / nonce 均不可为空")
	}
	if len(req.GetProbeKey()) < 16 {
		return nil, status.Error(codes.InvalidArgument, "probe_key 长度不足")
	}

	if err := g.st.InsertNonce(ctx, req.GetNonce(), req.GetProbeId()); err != nil {
		if errors.Is(err, store.ErrDuplicated) {
			logx.WithContext(ctx).Errorf("注册重放被拒 probe_id=%s", req.GetProbeId())
			return nil, status.Error(codes.PermissionDenied, "nonce 重复，疑似重放")
		}
		logx.WithContext(ctx).Errorf("nonce 写入失败 probe_id=%s err=%v", req.GetProbeId(), err)
		return nil, status.Error(codes.Internal, "注册处理失败")
	}

	keyHash := hashSecret(g.cfg.ProbeKeyPepper, req.GetProbeKey())

	p, err := g.st.GetProbe(ctx, req.GetProbeId())
	exists := err == nil
	switch {
	case exists:
		if !equalHash(p.ProbeKeyHash, keyHash) {
			logx.WithContext(ctx).Errorf("探针密钥校验失败 probe_id=%s", req.GetProbeId())
			return nil, status.Error(codes.Unauthenticated, "探针密钥校验失败")
		}
	case errors.Is(err, store.ErrNotFound):
		want, ok := g.cfg.AuthorizedProbes[req.GetProbeId()]
		if !ok || !equalHash(want, keyHash) {
			logx.WithContext(ctx).Errorf("未授权探针拒绝注册 probe_id=%s", req.GetProbeId())
			return nil, status.Error(codes.Unauthenticated, "探针未授权，拒绝注册")
		}
		p = &store.Probe{
			ProbeID:      req.GetProbeId(),
			ProbeKeyHash: keyHash,
			RegisteredAt: time.Now().UTC(),
		}
	default:
		logx.WithContext(ctx).Errorf("查询探针失败 probe_id=%s err=%v", req.GetProbeId(), err)
		return nil, status.Error(codes.Internal, "注册处理失败")
	}

	// 刷新上报的身份信息（主机名/IP/版本/分组/标签），供资产比对与分组纳管（FR-CE-08）
	p.Hostname = req.GetHostname()
	p.IP = req.GetIp()
	p.OS = req.GetOs()
	p.Arch = req.GetArch()
	p.AgentVersion = req.GetAgentVersion()
	p.GroupName = req.GetGroupName()
	if len(req.GetTags()) > 0 {
		if raw, e := json.Marshal(req.GetTags()); e == nil {
			p.TagsJSON = string(raw)
		}
	}
	if p.TagsJSON == "" {
		p.TagsJSON = "{}"
	}

	if exists {
		if e := g.st.TouchProbe(ctx, p); e != nil {
			logx.WithContext(ctx).Errorf("刷新探针信息失败 probe_id=%s err=%v", req.GetProbeId(), e)
			return nil, status.Error(codes.Internal, "注册处理失败")
		}
	} else {
		if e := g.st.CreateProbe(ctx, p); e != nil && !errors.Is(e, store.ErrDuplicated) {
			logx.WithContext(ctx).Errorf("探针建档失败 probe_id=%s err=%v", req.GetProbeId(), e)
			return nil, status.Error(codes.Internal, "注册处理失败")
		}
	}

	credential, e := newCredential()
	if e != nil {
		return nil, status.Error(codes.Internal, "凭据生成失败")
	}
	now := time.Now().UTC()
	expireAt := now.Add(time.Duration(g.cfg.CredentialTTLSec) * time.Second)
	if e := g.st.InsertCredential(ctx, p.ProbeID, hashSecret(g.cfg.ProbeKeyPepper, credential), now, expireAt); e != nil {
		logx.WithContext(ctx).Errorf("凭据落库失败 probe_id=%s err=%v", p.ProbeID, e)
		return nil, status.Error(codes.Internal, "注册处理失败")
	}

	logx.WithContext(ctx).Infof("探针注册成功 probe_id=%s host=%s group=%s", p.ProbeID, p.Hostname, p.GroupName)
	return &cev1.RegisterResponse{
		ProbeId:              p.ProbeID,
		Credential:           credential,
		CredentialExpireAt:   expireAt.UnixMilli(),
		HeartbeatIntervalSec: int32(g.cfg.HeartbeatIntervalSec),
		CollectIntervalSec:   int32(g.cfg.CollectIntervalSec),
		ServerTs:             now.UnixMilli(),
	}, nil
}

// Heartbeat 心跳。凭据无效即拒绝；心跳周期与离线阈值由服务端下发（FR-CE-08）。
func (g *Gateway) Heartbeat(ctx context.Context, req *cev1.HeartbeatRequest) (*cev1.HeartbeatResponse, error) {
	if req.GetProbeId() == "" || req.GetCredential() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id / credential 均不可为空")
	}
	if _, err := g.authProbe(ctx, req.GetProbeId(), req.GetCredential()); err != nil {
		return nil, err
	}

	now := time.Now().UTC()
	if err := g.st.UpdateHeartbeat(ctx, req.GetProbeId(), now, req.GetAgentVersion()); err != nil {
		logx.WithContext(ctx).Errorf("心跳更新失败 probe_id=%s err=%v", req.GetProbeId(), err)
		return nil, status.Error(codes.Internal, "心跳处理失败")
	}
	return &cev1.HeartbeatResponse{
		Accepted:             true,
		ServerTs:             now.UnixMilli(),
		HeartbeatIntervalSec: int32(g.cfg.HeartbeatIntervalSec),
		CollectIntervalSec:   int32(g.cfg.CollectIntervalSec),
	}, nil
}

// Report 采集上报。凭据有效 + 任务标识齐备 + dedup_key 唯一 三道闸门（FR-CE-04 / FR-CE-12）。
func (g *Gateway) Report(ctx context.Context, req *cev1.ReportRequest) (*cev1.ReportResponse, error) {
	if req.GetProbeId() == "" || req.GetCredential() == "" {
		return nil, status.Error(codes.InvalidArgument, "probe_id / credential 均不可为空")
	}
	if _, err := g.authProbe(ctx, req.GetProbeId(), req.GetCredential()); err != nil {
		return nil, err
	}
	if req.GetTaskId() == "" {
		return nil, status.Error(codes.InvalidArgument, "缺少任务标识，拒收")
	}
	if req.GetDedupKey() == "" {
		return nil, status.Error(codes.InvalidArgument, "缺少幂等键 dedup_key，拒收")
	}
	if req.GetCollectedAt() <= 0 {
		return nil, status.Error(codes.InvalidArgument, "缺少采集时刻，拒收")
	}
	if g.cfg.MaxPayloadBytes > 0 && len(req.GetPayload()) > g.cfg.MaxPayloadBytes {
		return nil, status.Error(codes.ResourceExhausted, "上报载荷超出上限")
	}

	dup, err := g.st.InsertReport(ctx, &store.Report{
		ProbeID:     req.GetProbeId(),
		TaskID:      req.GetTaskId(),
		TargetID:    req.GetTargetId(),
		CollectType: req.GetCollectType(),
		Payload:     req.GetPayload(),
		DedupKey:    req.GetDedupKey(),
		BatchID:     req.GetBatchId(),
		FromCache:   req.GetFromCache(),
		CollectedAt: time.UnixMilli(req.GetCollectedAt()).UTC(),
	})
	if err != nil {
		logx.WithContext(ctx).Errorf("上报落库失败 probe_id=%s task=%s err=%v", req.GetProbeId(), req.GetTaskId(), err)
		return nil, status.Error(codes.Internal, "上报处理失败")
	}
	if dup {
		// 幂等命中仍返回成功，避免探针无限重试（IR-09）
		logx.WithContext(ctx).Infof("上报幂等命中 probe_id=%s dedup=%s", req.GetProbeId(), req.GetDedupKey())
		return &cev1.ReportResponse{Accepted: true, Duplicated: true, Message: "重复投递，已幂等忽略"}, nil
	}

	// 指标解析落库（FR-OM-01/03）：失败不阻断上报应答——
	// 原文已完整落在 ce_collect_report.payload，可事后回溯重放；
	// 若在此返回错误，探针会重试整次上报，反而制造重复数据。
	if g.monitor != nil {
		sourceIP := g.probeIP(ctx, req.GetProbeId())
		if err := g.monitor.IngestFromReport(ctx, req.GetProbeId(), sourceIP,
			req.GetCollectType(), req.GetPayload(), time.UnixMilli(req.GetCollectedAt())); err != nil {
			logx.WithContext(ctx).Errorf("指标解析落库失败（原文已留存，可重放） probe_id=%s err=%v",
				req.GetProbeId(), err)
		}
	}

	return &cev1.ReportResponse{Accepted: true, Duplicated: false}, nil
}

// probeIP 取探针 IP，用于指标样本的数据范围过滤（IR-10）。
//
// ce_probe 不携带组织归属，监控侧与告警侧共用同一口径：按来源 IP 与 CMDB 资产对齐。
func (g *Gateway) probeIP(ctx context.Context, probeID string) string {
	p, err := g.st.GetProbeRow(ctx, probeID)
	if err != nil {
		if !errors.Is(err, store.ErrNotFound) {
			logx.WithContext(ctx).Errorf("查询探针身份失败 probe_id=%s err=%v", probeID, err)
		}
		return ""
	}
	return p.IP
}

// authProbe 校验凭据归属，凭据与 probe_id 必须匹配，防止凭据被挪用。
func (g *Gateway) authProbe(ctx context.Context, probeID, credential string) (string, error) {
	owner, err := g.st.ResolveCredential(ctx, hashSecret(g.cfg.ProbeKeyPepper, credential))
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			return "", status.Error(codes.Unauthenticated, "凭据无效或已过期，请重新注册")
		}
		logx.WithContext(ctx).Errorf("凭据校验异常 probe_id=%s err=%v", probeID, err)
		return "", status.Error(codes.Internal, "鉴权处理失败")
	}
	if owner != probeID {
		logx.WithContext(ctx).Errorf("凭据挪用被拒 probe_id=%s owner=%s", probeID, owner)
		return "", status.Error(codes.PermissionDenied, "凭据与探针不匹配")
	}
	return owner, nil
}
