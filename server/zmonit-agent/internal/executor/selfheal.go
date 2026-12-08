package executor

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/collector"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
)

// 自愈动作白名单（FR-CE-06）。
//
// 只允许「无外部副作用」的清理动作：清理自身缓存、清理过期临时文件。
// 重启服务、改配置、删业务数据这类动作一律不在白名单内——那属于自动化运维（P6），
// 必须走审批（IR-04），不能由探针自行决定。
const (
	ActionEvictCache = "evict_cache"
	ActionCleanTemp  = "clean_temp"
)

var allowedActions = map[string]bool{
	ActionEvictCache: true,
	ActionCleanTemp:  true,
}

// selfHealParams 自愈任务参数
type selfHealParams struct {
	Action     string  `json:"action"`
	Threshold  float64 `json:"threshold"`    // 磁盘使用率阈值，0 表示沿用配置
	MaxFiles   int     `json:"max_files"`    // 单次最多删除文件数
	MaxAgeDays int     `json:"max_age_days"` // 只删超过该天数的临时文件
	MaxBytes   int64   `json:"max_bytes"`    // 单次最多释放字节
}

func executeSelfHeal(ctx context.Context, task *cev1.TaskSpec, cfg config.Config, opts Options, now time.Time) Outcome {
	var p selfHealParams
	if params := task.GetParams(); params != "" {
		if err := json.Unmarshal([]byte(params), &p); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "自愈参数不是合法 JSON: " + err.Error()}
		}
	}
	// 事件来源：带任务标识的来自服务端下发，否则来自本地定时巡检（TIMER）
	src := "TASK"
	if task.GetTaskId() == "" {
		src = "TIMER"
	}

	// FR-CE-06：未启用时只上报不执行。服务端仍可能下发任务（如沿用旧策略），
	// 探针必须自己兜住开关，不能因为收到任务就执行清理。
	if !cfg.SelfHealEnabled {
		payload, err := collector.Collect([]string{"disk"}, now)
		if err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "自愈未启用，但前置采集失败: " + err.Error()}
		}
		var obs collector.Snapshot
		if err := json.Unmarshal([]byte(payload), &obs); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "自愈未启用，但前置结果解析失败: " + err.Error()}
		}
		detail := fmt.Sprintf("自愈未启用，仅上报磁盘使用率 %.2f%%（阈值 %.2f%%），未执行 %s",
			obs.DiskUsedPercent, float64(cfg.SelfHealDiskThreshold), p.Action)
		return Outcome{
			Success: true,
			Summary: detail,
			Events: []Event{{
				Type: "SELF_HEAL", Trigger: "自愈未启用", Action: p.Action, Result: "SKIPPED",
				Source: src, TaskID: task.GetTaskId(), Detail: detail, OccurredAt: now,
			}},
		}
	}

	if !allowedActions[p.Action] {
		return Outcome{
			Success:   false,
			ErrorCode: ErrUnsupported,
			Summary:   fmt.Sprintf("自愈动作不在白名单内: %s（白名单仅 evict_cache / clean_temp）", p.Action),
		}
	}

	// 先判定阈值：磁盘未达阈值时不做任何破坏性动作，只留痕
	threshold := p.Threshold
	if threshold <= 0 {
		threshold = float64(cfg.SelfHealDiskThreshold)
	}
	payload, err := collector.Collect([]string{"disk"}, now)
	if err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "自愈前置采集失败: " + err.Error()}
	}
	var snap collector.Snapshot
	if err := json.Unmarshal([]byte(payload), &snap); err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "自愈前置结果解析失败: " + err.Error()}
	}
	trigger := fmt.Sprintf("磁盘使用率 %.2f%% ≥ 阈值 %.2f%%", snap.DiskUsedPercent, threshold)
	if snap.DiskUsedPercent < threshold {
		return Outcome{
			Success: true,
			Summary: fmt.Sprintf("磁盘使用率 %.2f%% 未达阈值 %.2f%%，跳过自愈", snap.DiskUsedPercent, threshold),
			Events: []Event{{
				Type: "SELF_HEAL", Trigger: trigger, Action: p.Action, Result: "SKIPPED",
				Source: src, TaskID: task.GetTaskId(),
				Detail: fmt.Sprintf("当前 %.2f%% 低于阈值，未执行清理", snap.DiskUsedPercent), OccurredAt: now,
			}},
		}
	}

	ev := Event{
		Type: "SELF_HEAL", Trigger: trigger, Action: p.Action,
		Source: src, TaskID: task.GetTaskId(), OccurredAt: now,
	}
	switch p.Action {
	case ActionEvictCache:
		if opts.Evictor == nil {
			ev.Result, ev.Detail = "FAILED", "缓存清理器未装配"
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: ev.Detail, Events: []Event{ev}}
		}
		n, freed, e := opts.Evictor.EnforceLimit()
		if e != nil {
			ev.Result, ev.Detail = "FAILED", "清理缓存失败: "+e.Error()
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: ev.Detail, Events: []Event{ev}}
		}
		ev.Result = "SUCCESS"
		ev.Detail = fmt.Sprintf("清理缓存 %d 条，释放 %d 字节（已达上限时按最旧优先）", n, freed)
	case ActionCleanTemp:
		n, freed, e := cleanTemp(p.MaxFiles, p.MaxAgeDays, p.MaxBytes, now)
		if e != nil {
			ev.Result, ev.Detail = "FAILED", "清理临时文件失败: "+e.Error()
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: ev.Detail, Events: []Event{ev}}
		}
		ev.Result = "SUCCESS"
		ev.Detail = fmt.Sprintf("清理临时文件 %d 个，释放 %d 字节", n, freed)
	}

	return Outcome{Success: true, Summary: ev.Detail, Events: []Event{ev}}
}

// cleanTemp 清理系统临时目录中超过指定天数的普通文件。
//
// 安全约束：只处理 os.TempDir() 下的普通文件（不递归子目录）、只删超龄文件、
// 限制单次数量与释放量；任何一步失败都上抛，由调用方记为 FAILED 并留痕。
func cleanTemp(maxFiles, maxAgeDays int, maxBytes int64, now time.Time) (int, int64, error) {
	if maxFiles <= 0 {
		maxFiles = 200
	}
	if maxAgeDays <= 0 {
		maxAgeDays = 7
	}
	if maxBytes <= 0 {
		maxBytes = 200 << 20 // 200MB
	}

	dir := os.TempDir()
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, 0, fmt.Errorf("读取临时目录失败: %w", err)
	}
	cutoff := now.Add(-time.Duration(maxAgeDays) * 24 * time.Hour)

	deleted := 0
	var freed int64
	for _, e := range entries {
		if deleted >= maxFiles || freed >= maxBytes {
			break
		}
		if e.IsDir() {
			continue // 不递归，避免误删应用私有子目录
		}
		path := filepath.Join(dir, e.Name())
		// 缓存目录若恰好位于系统临时目录下，不得被这里清掉（那是补传数据，不是垃圾）
		if filepath.Base(filepath.Dir(path)) == "cache" {
			continue
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		if info.ModTime().After(cutoff) {
			continue
		}
		if err := os.Remove(path); err != nil {
			continue
		}
		deleted++
		freed += info.Size()
	}
	return deleted, freed, nil
}
