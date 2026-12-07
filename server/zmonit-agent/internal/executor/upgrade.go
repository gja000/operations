package executor

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
)

// 升级（FR-CE-09）。
//
// 实现范围：下载 → 校验和比对 → 原子替换 → 保留旧版本供回退。
// 不自动重启：重启自身会让升级过程无法回报结果（Ack 发不出去就变成「升级成功但任务失败」），
// 且不同部署形态（服务/计划任务/容器）重启方式不同，属部署层能力。
// 因此本实现交付「包已就位、重启后生效」，并把「自动重启」列为遗留。
//
// 回退：替换前把当前可执行文件重命名为 .old，替换失败立即还原；
// 已生效的新版本若需回退，由运维执行 `-rollback-upgrade`（见 main）。

// upgradeParams 升级任务参数
type upgradeParams struct {
	URL        string `json:"url"`
	SHA256     string `json:"sha256"`
	TargetPath string `json:"target_path"`
	MaxBytes   int64  `json:"max_bytes"`
	Version    string `json:"version"`
}

func executeUpgrade(ctx context.Context, task *cev1.TaskSpec, cfg config.Config, opts Options, now time.Time) Outcome {
	var p upgradeParams
	if params := task.GetParams(); params != "" {
		if err := json.Unmarshal([]byte(params), &p); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "升级参数不是合法 JSON: " + err.Error()}
		}
	}
	if p.URL == "" {
		p.URL = cfg.UpgradeURL
	}
	if p.URL == "" {
		// 包源未配置时显式失败，绝不假成功——否则会把「没升级」当成「已升级」
		return Outcome{
			Success:   false,
			ErrorCode: ErrConfigMiss,
			Summary:   "未配置升级包地址（任务参数 url 与 UpgradeURL 均为空）",
		}
	}
	if p.SHA256 == "" {
		return Outcome{
			Success:   false,
			ErrorCode: ErrVerifyFail,
			Summary:   "缺少 sha256 校验和，拒绝安装未校验的二进制",
		}
	}

	exe := p.TargetPath
	if exe == "" {
		exe = opts.ExePath
	}
	if exe == "" {
		var err error
		exe, err = os.Executable()
		if err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "无法确定当前可执行文件路径: " + err.Error()}
		}
	}

	maxBytes := p.MaxBytes
	if maxBytes <= 0 {
		maxBytes = cfg.UpgradeMaxBytes
	}

	newPath := exe + ".new"
	oldPath := exe + ".old"

	sum, size, err := downloadVerified(ctx, p.URL, newPath, maxBytes)
	if err != nil {
		_ = os.Remove(newPath)
		ev := Event{
			Type: "UPGRADE", Trigger: "远程升级任务", Action: "download+verify",
			Result: "FAILED", Source: "TASK", TaskID: task.GetTaskId(),
			Detail: err.Error(), OccurredAt: now,
		}
		return Outcome{Success: false, ErrorCode: ErrVerifyFail, Summary: err.Error(), Events: []Event{ev}}
	}
	if !strings.EqualFold(sum, p.SHA256) {
		_ = os.Remove(newPath)
		msg := fmt.Sprintf("校验和不匹配：期望 %s 实际 %s", p.SHA256, sum)
		return Outcome{
			Success: false, ErrorCode: ErrVerifyFail, Summary: msg,
			Events: []Event{{
				Type: "UPGRADE", Trigger: "远程升级任务", Action: "verify",
				Result: "FAILED", Source: "TASK", TaskID: task.GetTaskId(), Detail: msg, OccurredAt: now,
			}},
		}
	}

	// 原子替换：先备份旧版本，再换入新版本；任一步失败立即还原
	if err := replaceBinary(exe, newPath, oldPath); err != nil {
		ev := Event{
			Type: "UPGRADE", Trigger: "远程升级任务", Action: "replace",
			Result: "FAILED", Source: "TASK", TaskID: task.GetTaskId(),
			Detail: err.Error(), OccurredAt: now,
		}
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: err.Error(), Events: []Event{ev}}
	}

	summary := fmt.Sprintf("升级包已就位 version=%s size=%d sha256=%s，重启后生效（旧版本保留在 %s）",
		p.Version, size, sum[:12], filepath.Base(oldPath))
	return Outcome{
		Success: true, Summary: summary,
		Events: []Event{{
			Type: "UPGRADE", Trigger: "远程升级任务", Action: "replace",
			Result: "SUCCESS", Source: "TASK", TaskID: task.GetTaskId(),
			Detail: summary, OccurredAt: now,
		}},
	}
}

// downloadVerified 下载并计算校验和，返回 (sha256hex, 字节数, error)
func downloadVerified(ctx context.Context, url, dst string, maxBytes int64) (string, int64, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return "", 0, fmt.Errorf("构造下载请求失败: %w", err)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return "", 0, fmt.Errorf("下载失败: %w", err)
	}
	defer func() { _ = resp.Body.Close() }()
	if resp.StatusCode != http.StatusOK {
		return "", 0, fmt.Errorf("下载失败: HTTP %d", resp.StatusCode)
	}

	f, err := os.OpenFile(dst, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o750)
	if err != nil {
		return "", 0, fmt.Errorf("创建临时文件失败: %w", err)
	}
	defer func() { _ = f.Close() }()

	hasher := sha256.New()
	limit := maxBytes
	if limit <= 0 {
		limit = 200 << 20
	}
	n, err := io.Copy(io.MultiWriter(f, hasher), io.LimitReader(resp.Body, limit+1))
	if err != nil {
		return "", 0, fmt.Errorf("写入失败: %w", err)
	}
	if n > limit {
		return "", 0, fmt.Errorf("升级包超过大小上限 %d 字节", limit)
	}
	if err := f.Sync(); err != nil {
		return "", 0, fmt.Errorf("落盘失败: %w", err)
	}
	return hex.EncodeToString(hasher.Sum(nil)), n, nil
}

// replaceBinary 用新文件替换目标可执行文件，旧版本备份为 oldPath。
func replaceBinary(exe, newPath, oldPath string) error {
	_ = os.Remove(oldPath) // 上一轮遗留的备份，先清掉避免 rename 冲突

	if err := os.Rename(exe, oldPath); err != nil {
		// Windows 上对正在运行的可执行文件 rename 通常允许，但被占用时会失败；
		// 失败即明确报错，不做「先删再写」这种会留下空窗的兜底
		return fmt.Errorf("备份旧版本失败（可能被占用）: %w", err)
	}
	if err := os.Rename(newPath, exe); err != nil {
		// 还原，避免既没有旧版本也没有新版本
		if e := os.Rename(oldPath, exe); e != nil {
			return fmt.Errorf("换入新版本失败且还原失败，需人工介入: 换入=%v 还原=%v", err, e)
		}
		return fmt.Errorf("换入新版本失败（已还原旧版本）: %w", err)
	}
	return nil
}

// RollbackUpgrade 把 .old 还原为当前版本，供运维手动回退。
func RollbackUpgrade(exe string) error {
	if exe == "" {
		var err error
		exe, err = os.Executable()
		if err != nil {
			return fmt.Errorf("无法确定当前可执行文件路径: %w", err)
		}
	}
	old := exe + ".old"
	if _, err := os.Stat(old); err != nil {
		return fmt.Errorf("未找到旧版本备份 %s: %w", old, err)
	}
	if err := os.Remove(exe); err != nil {
		return fmt.Errorf("删除当前版本失败（运行中无法替换，请先停止探针）: %w", err)
	}
	if err := os.Rename(old, exe); err != nil {
		return fmt.Errorf("还原旧版本失败: %w", err)
	}
	return nil
}
