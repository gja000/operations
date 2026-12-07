// Package executor 任务执行（FR-CE-04/05/06/09）。
//
// 执行器只负责「把一条任务变成结果」，不负责上报与重试——上报由主循环统一处理，
// 这样断网时结果能进缓存，而不是随任务一起失败。
//
// 幂等要求（ADR-002 §五）：租约过期会重投同一任务，因此每种任务都必须可重入。
// 采集天然幂等；升级以「内容校验和」判定，重复执行不会破坏已就位的文件。
package executor

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"strings"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/collector"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
)

// Report 一次采集结果，主循环据此上报或入缓存
type Report struct {
	TaskID      string
	TargetID    string
	CollectType string
	Payload     string
	DedupKey    string
	BatchID     string
	CollectedAt time.Time
}

// Event 需要上报的探针事件（自愈/淘汰/升级留痕）
type Event struct {
	Type       string
	Trigger    string
	Action     string
	Result     string
	Source     string
	TaskID     string
	Detail     string
	OccurredAt time.Time
}

// Outcome 任务执行结果
type Outcome struct {
	Success   bool
	Summary   string
	ErrorCode string
	Reports   []Report
	Events    []Event
}

// CacheEvictor 缓存清理能力，由本地缓存实现注入（避免 executor 反向依赖 cache 包）
type CacheEvictor interface {
	EnforceLimit() (int, int64, error)
}

// Options 执行器可选依赖
type Options struct {
	Evictor CacheEvictor
	ExePath string // 升级目标；空则取当前进程可执行文件
}

// 错误分层码（与网关侧约定一致，见 proto 注释）
const (
	ErrUnsupported = "UNSUPPORTED"
	ErrExecFailed  = "EXEC_FAILED"
	ErrTimeout     = "TIMEOUT"
	ErrConfigMiss  = "CONFIG_MISSING"
	ErrVerifyFail  = "VERIFY_FAILED"
)

// Execute 执行一条任务。ctx 带任务截止时间（由主循环按 deadline_at 设置）。
func Execute(ctx context.Context, task *cev1.TaskSpec, cfg config.Config, opts Options, now time.Time) Outcome {
	switch task.GetTaskType() {
	case "COLLECT":
		return executeCollect(task, cfg, now)
	case "INSPECT":
		return executeInspect(task, cfg, now)
	case "SELF_HEAL":
		return executeSelfHeal(ctx, task, cfg, opts, now)
	case "UPGRADE":
		return executeUpgrade(ctx, task, cfg, opts, now)
	case "SCRIPT":
		return executeScript(ctx, task, cfg, now)
	default:
		return Outcome{Success: false, ErrorCode: ErrUnsupported, Summary: "不支持的任务类型: " + task.GetTaskType()}
	}
}

// collectParams 采集任务的参数
type collectParams struct {
	Items []string `json:"items"`
	// CollectType 为空按 metric 处理；topology 走拓扑发现（FR-CE-03）
	CollectType string `json:"collect_type"`
}

func executeCollect(task *cev1.TaskSpec, cfg config.Config, now time.Time) Outcome {
	var p collectParams
	if params := task.GetParams(); params != "" {
		if err := json.Unmarshal([]byte(params), &p); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "任务参数不是合法 JSON: " + err.Error()}
		}
	}

	items := p.Items
	if len(items) == 0 {
		items = cfg.CollectItems
	}

	collectType := p.CollectType
	if collectType == "" {
		collectType = "metric"
	}

	var (
		payload string
		err     error
		summary string
	)
	if collectType == "topology" {
		// 拓扑发现只报本机事实，不做网段扫描（避免触发对端安全策略）
		payload, err = collector.CollectTopology(now)
		summary = "拓扑发现完成"
	} else {
		payload, err = collector.Collect(items, now)
		summary = fmt.Sprintf("采集完成 items=%v", items)
	}
	if err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "采集失败: " + err.Error()}
	}

	collected := now
	return Outcome{
		Success: true,
		Summary: fmt.Sprintf("%s bytes=%d", summary, len(payload)),
		Reports: []Report{{
			TaskID:      task.GetTaskId(),
			TargetID:    task.GetTargetId(),
			CollectType: collectType,
			Payload:     payload,
			DedupKey:    DedupKey(cfg.ProbeID, task.GetTaskId(), collected),
			BatchID:     task.GetBatchId(),
			CollectedAt: collected,
		}},
	}
}

// inspectParams 巡检任务参数（由 Java 巡检中心按模板下发）
type inspectParams struct {
	TemplateCode string          `json:"template_code"`
	Items        json.RawMessage `json:"items"`
	TimeoutSec   int             `json:"timeout_sec"`
	CINo         string          `json:"ci_no"`
}

// inspectItem 模板中的一项检查
type inspectItem struct {
	Key     string `json:"key"`
	Name    string `json:"name"`
	Command string `json:"command"` // collect:cpu 形式，表示复用采集通道取值
}

// executeInspect 执行巡检：按模板检查项取值，回传逐项结果。
//
// 只复用采集通道取值（collect:<item>），不执行任意命令——
// 巡检项若需要高危命令，应走自动化脚本通道并经过审批（IR-04）。
func executeInspect(task *cev1.TaskSpec, cfg config.Config, now time.Time) Outcome {
	var p inspectParams
	if params := task.GetParams(); params != "" {
		if err := json.Unmarshal([]byte(params), &p); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "巡检参数不是合法 JSON: " + err.Error()}
		}
	}

	var items []inspectItem
	if len(p.Items) > 0 {
		if err := json.Unmarshal(p.Items, &items); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "检查项清单不是合法 JSON: " + err.Error()}
		}
	}
	if len(items) == 0 {
		return Outcome{Success: false, ErrorCode: ErrConfigMiss, Summary: "检查项为空，无法执行巡检"}
	}

	// 一次采集覆盖所有检查项，避免逐项采集造成重复开销
	raw, err := collector.Collect(nil, now)
	if err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "巡检取值失败: " + err.Error()}
	}
	var snap collector.Snapshot
	if err := json.Unmarshal([]byte(raw), &snap); err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "采集结果解析失败: " + err.Error()}
	}

	type result struct {
		Key   string   `json:"key"`
		Name  string   `json:"name"`
		Value *float64 `json:"value"`
		Unit  string   `json:"unit"`
		Error string   `json:"error,omitempty"`
	}
	out := make([]result, 0, len(items))
	for _, it := range items {
		r := result{Key: it.Key, Name: it.Name}
		switch strings.TrimPrefix(it.Command, "collect:") {
		case "cpu":
			v := snap.CPUPercent
			r.Value, r.Unit = &v, "%"
		case "mem":
			v := snap.MemUsedPercent
			r.Value, r.Unit = &v, "%"
		case "disk":
			v := snap.DiskUsedPercent
			r.Value, r.Unit = &v, "%"
		default:
			r.Error = "不支持取值的检查项: " + it.Command
		}
		out = append(out, r)
	}

	payload, err := json.Marshal(map[string]any{
		"hostname": snap.Hostname,
		"items":    out,
	})
	if err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "巡检结果序列化失败: " + err.Error()}
	}

	collected := now
	return Outcome{
		Success: true,
		Summary: fmt.Sprintf("巡检完成 项目=%d 模板=%s", len(out), p.TemplateCode),
		Reports: []Report{{
			TaskID:      task.GetTaskId(),
			TargetID:    task.GetTargetId(),
			CollectType: "inspect",
			Payload:     string(payload),
			DedupKey:    DedupKey(cfg.ProbeID, task.GetTaskId(), collected),
			BatchID:     task.GetBatchId(),
			CollectedAt: collected,
		}},
	}
}

// DedupKey 生成补传去重键：probe_id + task_id + 采集时刻（FR-CE-12）。
// 超长时用摘要压缩，避免超过网关 160 字符的列宽被截断后撞键。
func DedupKey(probeID, taskID string, at time.Time) string {
	raw := fmt.Sprintf("%s:%s:%d", probeID, taskID, at.UTC().UnixMilli())
	if len(raw) <= 150 {
		return raw
	}
	sum := sha256.Sum256([]byte(raw))
	return fmt.Sprintf("k:%s:%d", hex.EncodeToString(sum[:20]), at.UTC().UnixMilli())
}
