package executor

import (
	"context"
	"encoding/json"
	"fmt"
	"os/exec"
	"runtime"
	"strings"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
)

// maxScriptOutput 单次执行回传的输出上限。
// 截断而不是整段回传：脚本可能输出海量日志，超长会让上报触发网关载荷上限而整条丢弃。
const maxScriptOutput = 4096

// scriptParams 自动化脚本任务参数（由 Java 自动化中心下发）
type scriptParams struct {
	ScriptCode string            `json:"script_code"`
	ScriptType string            `json:"script_type"`
	Content    string            `json:"content"`
	Params     map[string]string `json:"params"`
	TimeoutSec int               `json:"timeout_sec"`
	// ApprovalNo 审批单号（IR-04）。网关已校验非空，探针再兜一层：
	// 协议被绕过时也不能执行无审批痕迹的高危命令。
	ApprovalNo string `json:"approval_no"`
}

// executeScript 执行自动化脚本。
//
// 安全边界（IR-04 的最后一环）：
//   - 无 approval_no 直接拒绝，不做任何命令拼接；
//   - 脚本类型必须与当前平台匹配，不允许在 Linux 上跑 PowerShell；
//   - 参数已在服务端按模板 pattern 校验，此处只做占位替换，不再二次解释。
func executeScript(ctx context.Context, task *cev1.TaskSpec, cfg config.Config, now time.Time) Outcome {
	var p scriptParams
	if params := task.GetParams(); params != "" {
		if err := json.Unmarshal([]byte(params), &p); err != nil {
			return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "脚本参数不是合法 JSON: " + err.Error()}
		}
	}

	if strings.TrimSpace(p.ApprovalNo) == "" {
		return Outcome{Success: false, ErrorCode: ErrUnsupported,
			Summary: "缺少审批单号，拒绝执行（IR-04）"}
	}
	if strings.TrimSpace(p.Content) == "" {
		return Outcome{Success: false, ErrorCode: ErrConfigMiss, Summary: "脚本正文为空"}
	}

	scriptType := strings.ToUpper(p.ScriptType)
	if scriptType == "" {
		scriptType = "SHELL"
	}
	if err := checkPlatform(scriptType); err != nil {
		return Outcome{Success: false, ErrorCode: ErrUnsupported, Summary: err.Error()}
	}

	rendered, err := renderScript(p.Content, p.Params)
	if err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: err.Error()}
	}

	execCtx := ctx
	if p.TimeoutSec > 0 {
		var cancel context.CancelFunc
		execCtx, cancel = context.WithTimeout(ctx, time.Duration(p.TimeoutSec)*time.Second)
		defer cancel()
	}

	var cmd *exec.Cmd
	if scriptType == "POWERSHELL" {
		cmd = exec.CommandContext(execCtx, "powershell.exe", "-NoProfile", "-NonInteractive", "-Command", rendered)
	} else {
		cmd = exec.CommandContext(execCtx, "sh", "-c", rendered)
	}

	started := time.Now()
	out, runErr := cmd.CombinedOutput()
	durationMs := time.Since(started).Milliseconds()
	output := truncate(string(out), maxScriptOutput)

	exitCode := 0
	if runErr != nil {
		if execCtx.Err() == context.DeadlineExceeded {
			return scriptOutcome(task, cfg, now, p, map[string]any{
				"status":      "timeout",
				"approval_no": p.ApprovalNo,
				"duration_ms": durationMs,
				"output":      output,
			}, false, "脚本执行超时")
		}
		if ee, ok := runErr.(*exec.ExitError); ok {
			exitCode = ee.ExitCode()
		} else {
			exitCode = -1
		}
	}

	payload, _ := json.Marshal(map[string]any{
		"status":      "done",
		"exit_code":   exitCode,
		"approval_no": p.ApprovalNo,
		"duration_ms": durationMs,
		"output":      output,
	})
	success := exitCode == 0
	summary := fmt.Sprintf("脚本 %s 执行完成 exit=%d 耗时=%dms", p.ScriptCode, exitCode, durationMs)
	return scriptOutcome(task, cfg, now, p, payload, success, summary)
}

// scriptOutcome 把结果同时作为「任务回执」与「采集报告」回传：
// 回执给任务通道，报告给审计与结果回读（collect_type=script）。
func scriptOutcome(task *cev1.TaskSpec, cfg config.Config, now time.Time,
	p scriptParams, payload any, success bool, summary string) Outcome {
	raw, err := json.Marshal(payload)
	if err != nil {
		return Outcome{Success: false, ErrorCode: ErrExecFailed, Summary: "结果序列化失败: " + err.Error()}
	}
	collected := now
	out := Outcome{
		Success: success,
		Summary: summary,
		Reports: []Report{{
			TaskID:      task.GetTaskId(),
			TargetID:    task.GetTargetId(),
			CollectType: "script",
			Payload:     string(raw),
			DedupKey:    DedupKey(cfg.ProbeID, task.GetTaskId(), collected),
			BatchID:     task.GetBatchId(),
			CollectedAt: collected,
		}},
	}
	if !success {
		out.ErrorCode = ErrExecFailed
	}
	return out
}

// checkPlatform 脚本类型与当前平台匹配性校验
func checkPlatform(scriptType string) error {
	if scriptType == "POWERSHELL" && runtime.GOOS != "windows" {
		return fmt.Errorf("PowerShell 脚本不能在 %s 上执行", runtime.GOOS)
	}
	if scriptType == "SHELL" && runtime.GOOS == "windows" {
		return fmt.Errorf("Shell 脚本不能在 windows 上执行")
	}
	return nil
}

// renderScript 用参数值替换 ${name} 占位。
//
// 只替换显式出现的已知键，未提供的占位保持原样并由调用方承担风险提示——
// 静默替换成空串会让「误删目录」这类事故变得难以从结果里看出来。
func renderScript(content string, params map[string]string) (string, error) {
	if len(params) == 0 {
		if strings.Contains(content, "${") {
			return "", fmt.Errorf("脚本含未替换的占位参数")
		}
		return content, nil
	}
	out := content
	for k, v := range params {
		out = strings.ReplaceAll(out, "${"+k+"}", v)
	}
	if strings.Contains(out, "${") {
		return "", fmt.Errorf("脚本存在未提供取值的占位参数")
	}
	return out, nil
}

func truncate(s string, limit int) string {
	if len(s) <= limit {
		return s
	}
	return s[:limit] + "...(truncated)"
}
