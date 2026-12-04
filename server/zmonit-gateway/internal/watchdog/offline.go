// Package watchdog 心跳看门狗：心跳缺失产生离线告警（FR-CE-08，P2 门禁第三条）。
//
// 通知渠道实现待 ASM-006 确认，本包只定义 OfflineNotifier 接口并对接日志实现，
// 后续接入企业微信/钉钉/短信时替换实现即可，业务侧不感知（禁止直连某服务商并写死地址）。
package watchdog

import (
	"context"
	"time"

	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
)

// OfflineNotifier 离线事件通知出口（ASM-006 待确认，先做接口抽象）
type OfflineNotifier interface {
	NotifyOffline(ctx context.Context, p store.Probe, lastHeartbeat time.Time) error
}

// LogNotifier 默认实现：仅落日志，便于 P2 阶段验证链路
type LogNotifier struct{}

// NotifyOffline 记录离线事件
func (LogNotifier) NotifyOffline(ctx context.Context, p store.Probe, lastHeartbeat time.Time) error {
	logx.WithContext(ctx).Errorf(
		"探针离线告警 probe_id=%s hostname=%s group=%s last_heartbeat=%s",
		p.ProbeID, p.Hostname, p.GroupName, lastHeartbeat.UTC().Format(time.RFC3339))
	return nil
}

// Watchdog 周期性扫描超时探针
type Watchdog struct {
	cfg      config.Config
	st       *store.Store
	notifier OfflineNotifier
}

// New 构造
func New(cfg config.Config, st *store.Store, notifier OfflineNotifier) *Watchdog {
	if notifier == nil {
		notifier = LogNotifier{}
	}
	return &Watchdog{cfg: cfg, st: st, notifier: notifier}
}

// Start 阻塞运行，直到 ctx 取消
func (w *Watchdog) Start(ctx context.Context) {
	interval := time.Duration(w.cfg.OfflineScanIntervalSec) * time.Second
	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	logx.WithContext(ctx).Infof("离线看门狗启动 扫描周期=%s 离线阈值=%ds",
		interval, w.cfg.OfflineThresholdSec)

	for {
		select {
		case <-ctx.Done():
			logx.WithContext(ctx).Info("离线看门狗退出")
			return
		case <-ticker.C:
			w.scanOnce(ctx)
		}
	}
}

// scanOnce 单轮扫描：超阈值且未告警过的在线探针，置离线并通知一次。
func (w *Watchdog) scanOnce(ctx context.Context) {
	threshold := time.Now().UTC().Add(-time.Duration(w.cfg.OfflineThresholdSec) * time.Second)
	probes, err := w.st.ListTimedOutProbes(ctx, threshold, 200)
	if err != nil {
		logx.WithContext(ctx).Errorf("离线扫描失败 err=%v", err)
		return
	}
	for _, p := range probes {
		// 先置位再通知：并发多实例下由 offline_notified_at IS NULL 条件保证只告警一次
		if err := w.st.MarkOffline(ctx, p.ProbeID, time.Now().UTC()); err != nil {
			logx.WithContext(ctx).Errorf("置离线失败 probe_id=%s err=%v", p.ProbeID, err)
			continue
		}
		var last time.Time
		if p.LastHeartbeatAt != nil {
			last = *p.LastHeartbeatAt
		}
		if err := w.notifier.NotifyOffline(ctx, p, last); err != nil {
			logx.WithContext(ctx).Errorf("离线通知失败 probe_id=%s err=%v", p.ProbeID, err)
		}
	}
}
