// Package collector 拓扑发现（FR-CE-03）。
//
// 设计取舍：只上报「本机自身」，不做网段扫描。
// 理由：主动扫描属高危操作（可能触发对方 IDS、影响生产网络），
// 且需求要求的「拓扑发现」在探针侧只需提供可核对的资产事实，
// 上下游依赖关系由 CMDB 维护或后续按协议（SNMP/ARP）单独评估后接入。
package collector

import (
	"encoding/json"
	"net"
	"os"
	"runtime"
	"strings"
	"time"
)

// TopoNode 一条发现记录，字段与 Java 侧 DiscoveryService 的解析口径一致
type TopoNode struct {
	IP       string `json:"ip"`
	Hostname string `json:"hostname"`
	OS       string `json:"os"`
	CIType   string `json:"ci_type"`
}

// Topology 一次拓扑发现结果
type Topology struct {
	CollectedAt int64      `json:"collected_at"` // epoch 毫秒
	Nodes       []TopoNode `json:"nodes"`
	Errors      []string   `json:"errors,omitempty"`
}

// CollectTopology 采集本机拓扑事实。
//
// 只取「有 IP 且非回环」的网卡地址：回环地址在多台机器上重复，
// 用它做台账比对会命中错误资产（IR-09 幂等键必须唯一指向一台机器）。
func CollectTopology(now time.Time) (string, error) {
	topo := Topology{CollectedAt: now.UnixMilli()}

	hostname, err := os.Hostname()
	if err != nil {
		topo.Errors = append(topo.Errors, "hostname: "+errText(err))
	}

	ips, ipErr := localIPv4()
	if ipErr != nil {
		topo.Errors = append(topo.Errors, "interfaces: "+ipErr.Error())
	}

	for _, ip := range ips {
		topo.Nodes = append(topo.Nodes, TopoNode{
			IP:       ip,
			Hostname: hostname,
			OS:       runtime.GOOS,
			CIType:   "HOST",
		})
	}

	if len(topo.Nodes) == 0 {
		// 没有任何可用 IP 时仍返回结构体（带 errors），由上游决定是否记异常，
		// 而不是报错让整次发现失败——失败会让台账长期不更新而不易察觉。
		topo.Errors = append(topo.Errors, "未发现可用的 IPv4 地址")
	}

	raw, err := json.Marshal(topo)
	if err != nil {
		return "", err
	}
	return string(raw), nil
}

// localIPv4 返回本机非回环 IPv4 地址列表（去重、稳定排序由调用方保证顺序一致）
func localIPv4() ([]string, error) {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil, err
	}
	seen := map[string]struct{}{}
	var out []string
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, addr := range addrs {
			var ip net.IP
			switch v := addr.(type) {
			case *net.IPNet:
				ip = v.IP
			case *net.IPAddr:
				ip = v.IP
			}
			if ip == nil || ip.IsLoopback() || ip.To4() == nil {
				continue
			}
			s := ip.String()
			if strings.HasPrefix(s, "169.254.") {
				// 链路本地地址代表没拿到 DHCP，不具台账价值
				continue
			}
			if _, ok := seen[s]; ok {
				continue
			}
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}
	return out, nil
}
