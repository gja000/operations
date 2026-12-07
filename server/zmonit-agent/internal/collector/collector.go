// Package collector 主机指标采集（FR-CE-01/02）。
//
// 跨平台依赖 gopsutil/v4：Windows 与 Linux 用同一套 API，避免两套解析实现漂移。
// 这属新增第三方依赖，已在提交信息中单列必要性（G-06）。
//
// 采集原则（§0.8 数据采集）：单项失败不影响其余项，失败原因写进 payload 的 errors，
// 由上游按「解析失败保留原始片段」处理，而不是让整次采集失败、丢掉其它可用指标。
package collector

import (
	"encoding/json"
	"fmt"
	"os"
	"runtime"
	"strings"
	"time"

	"github.com/shirou/gopsutil/v4/cpu"
	"github.com/shirou/gopsutil/v4/disk"
	"github.com/shirou/gopsutil/v4/mem"
	"github.com/shirou/gopsutil/v4/net"
)

// Snapshot 一次采集的结果。字段名即上报 JSON 的键，P3 监控按此口径解析。
type Snapshot struct {
	CollectedAt int64  `json:"collected_at"` // epoch 毫秒（已按服务端时钟对齐）
	Hostname    string `json:"hostname"`
	OS          string `json:"os"`
	Arch        string `json:"arch"`

	CPUPercent float64 `json:"cpu_percent,omitempty"`
	CPUCores   int     `json:"cpu_cores,omitempty"`

	MemTotalBytes  uint64  `json:"mem_total_bytes,omitempty"`
	MemUsedBytes   uint64  `json:"mem_used_bytes,omitempty"`
	MemUsedPercent float64 `json:"mem_used_percent,omitempty"`

	DiskPath        string  `json:"disk_path,omitempty"`
	DiskTotalBytes  uint64  `json:"disk_total_bytes,omitempty"`
	DiskUsedBytes   uint64  `json:"disk_used_bytes,omitempty"`
	DiskUsedPercent float64 `json:"disk_used_percent,omitempty"`

	NetBytesSent uint64 `json:"net_bytes_sent,omitempty"`
	NetBytesRecv uint64 `json:"net_bytes_recv,omitempty"`

	// Errors 采集失败项及原因；非空表示本次结果部分可用
	Errors []string `json:"errors,omitempty"`
}

// DiskUsagePercent 返回磁盘使用率，供自愈判定复用（避免二次采集）
func (s Snapshot) DiskUsagePercent() float64 { return s.DiskUsedPercent }

// Collect 按采集项采集主机指标，返回序列化后的 payload。
//
// items 为空时取默认全集；仅当所有采集项都失败时才返回 error——
// 部分失败属正常（例如容器内无磁盘权限），应带着 errors 上报而不是整体丢弃。
func Collect(items []string, now time.Time) (string, error) {
	if len(items) == 0 {
		items = []string{"cpu", "mem", "disk", "net"}
	}

	snap := Snapshot{
		CollectedAt: now.UnixMilli(),
		OS:          runtime.GOOS,
		Arch:        runtime.GOARCH,
	}
	if h, err := os.Hostname(); err == nil {
		snap.Hostname = h
	}

	attempted := 0
	for _, item := range items {
		switch strings.ToLower(strings.TrimSpace(item)) {
		case "cpu":
			attempted++
			// interval=0 表示与上次调用间隔，不阻塞调度
			if pcts, err := cpu.Percent(0, false); err != nil || len(pcts) == 0 {
				snap.Errors = append(snap.Errors, "cpu: "+errText(err))
			} else {
				snap.CPUPercent = round2(pcts[0])
			}
			if n, err := cpu.Counts(true); err == nil {
				snap.CPUCores = n
			}
		case "mem":
			attempted++
			if vm, err := mem.VirtualMemory(); err != nil {
				snap.Errors = append(snap.Errors, "mem: "+errText(err))
			} else {
				snap.MemTotalBytes = vm.Total
				snap.MemUsedBytes = vm.Used
				snap.MemUsedPercent = round2(vm.UsedPercent)
			}
		case "disk":
			attempted++
			root := diskRoot()
			snap.DiskPath = root
			if du, err := disk.Usage(root); err != nil {
				snap.Errors = append(snap.Errors, "disk: "+errText(err))
			} else {
				snap.DiskTotalBytes = du.Total
				snap.DiskUsedBytes = du.Used
				snap.DiskUsedPercent = round2(du.UsedPercent)
			}
		case "net":
			attempted++
			if counters, err := net.IOCounters(false); err != nil || len(counters) == 0 {
				snap.Errors = append(snap.Errors, "net: "+errText(err))
			} else {
				for _, c := range counters {
					snap.NetBytesSent += c.BytesSent
					snap.NetBytesRecv += c.BytesRecv
				}
			}
		default:
			snap.Errors = append(snap.Errors, "unknown item: "+item)
		}
	}

	if attempted == 0 {
		return "", fmt.Errorf("采集项为空或全部不可识别")
	}
	// 所有项都失败时仍返回 payload（带 errors），交给上游决定是否告警；
	// 这里只在完全没有可采集项时报错。
	raw, err := json.Marshal(snap)
	if err != nil {
		return "", fmt.Errorf("序列化采集结果失败: %w", err)
	}
	return string(raw), nil
}

func diskRoot() string {
	if runtime.GOOS == "windows" {
		if d := os.Getenv("SystemDrive"); d != "" {
			return d + "\\"
		}
		return "C:\\"
	}
	return "/"
}

func round2(v float64) float64 {
	return float64(int64(v*100+0.5)) / 100
}

func errText(err error) string {
	if err == nil {
		return "no data"
	}
	return err.Error()
}
