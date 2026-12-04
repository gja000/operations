package watchdog

import (
	"context"
	"fmt"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
)

// AlertNotifier 把「探针离线」这一类真实事件接入告警收敛链路（P4 环节③）。
//
// 与 LogNotifier 的区别：LogNotifier 只打日志，本实现把事件送进
// logic.Alert.Ingest，由收敛规则决定是否通知与成单（IR-01）。
// 走的是与外部源上报完全相同的入口，保证「同一故障只判定一次」的口径唯一。
type AlertNotifier struct {
	cfg    config.Config
	alerts *logic.Alert
}

// NewAlertNotifier 构造
func NewAlertNotifier(cfg config.Config, alerts *logic.Alert) AlertNotifier {
	return AlertNotifier{cfg: cfg, alerts: alerts}
}

// NotifyOffline 产生一条探针离线告警事件。
//
// 要素按《需求文档》§5.4 携带：来源资产（probe_id/ip/hostname）、指标（offline）、
// 阈值（心跳阈值）、级别（交由规则判定，不在此写死）、时间（最后心跳时刻）。
func (n AlertNotifier) NotifyOffline(ctx context.Context, p store.Probe, lastHeartbeat time.Time) error {
	occurAt := lastHeartbeat
	if occurAt.IsZero() {
		occurAt = time.Now().UTC()
	}
	title := fmt.Sprintf("探针离线：%s", p.Hostname)
	if p.Hostname == "" {
		title = fmt.Sprintf("探针离线：%s", p.ProbeID)
	}

	resp, err := n.alerts.Ingest(ctx, &cev1.IngestAlertRequest{
		SourceType:    "PROBE",
		SourceId:      p.ProbeID,
		SourceIp:      p.IP,
		Hostname:      p.Hostname,
		Metric:        "offline",
		Level:         -1, // 交由 alert_rule 判定级别
		Title:         title,
		Content:       fmt.Sprintf("探针 %s 最后心跳时间 %s，已超过 %d 秒阈值未上报。", p.ProbeID, occurAt.UTC().Format(time.RFC3339), n.cfg.OfflineThresholdSec),
		ThresholdDesc: fmt.Sprintf("超过心跳阈值 %d 秒未上报", n.cfg.OfflineThresholdSec),
		OccurAt:       occurAt.UnixMilli(),
	})
	if err != nil {
		return fmt.Errorf("离线告警收敛失败 probe_id=%s: %w", p.ProbeID, err)
	}
	// 被依赖抑制或维护窗口静默属于预期行为（§7.6 第三、四步），不是失败，
	// 告警已落库并带 suppress_reason，可由告警中心回溯，此处不再当作错误上抛。
	_ = resp
	return nil
}
