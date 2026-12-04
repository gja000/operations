// Package config 采集网关配置。
// 策略参数全部由此处承载，禁止在业务代码中写死数值（AGENTS.md §0.11 ①）。
package config

import (
	"errors"

	"github.com/zeromicro/go-zero/zrpc"
)

type Config struct {
	zrpc.RpcServerConf

	// 数据源与密钥，均由环境变量注入
	DataSource     string `json:",env=MYSQL_DSN"`          // 必填
	ProbeKeyPepper string `json:",env=PROBE_KEY_PEPPER"`   // 必填，缺失拒绝启动

	// 策略参数
	HeartbeatIntervalSec  int `json:",default=30"`    // 下发心跳周期
	CollectIntervalSec    int `json:",default=60"`    // 下发采集周期
	OfflineThresholdSec   int `json:",default=90"`    // 离线判定阈值
	CredentialTTLSec      int `json:",default=3600"`  // 凭据有效期
	OfflineScanIntervalSec int `json:",default=15"`   // 离线扫描周期
	MaxPayloadBytes       int `json:",default=1048576"` // 单次载荷上限

	// 查询服务分页保护：避免前端传入超大 pageSize 打满数据库
	DefaultPageSize       int `json:",default=20"`
	ProbeQueryMaxPageSize int `json:",default=100"`

	// 引导用注册白名单：probeId -> 密钥哈希
	AuthorizedProbes map[string]string `json:",optional"`

	// 拓扑级依赖抑制（§7.6 第三步，ASM-015 / ADR-001）
	Topology TopologyConf `json:",optional"`
}

// TopologyConf 拓扑快照通道与抑制策略。
//
// 全部参数配置化：拓扑属低频变更数据，刷新周期与陈旧阈值需要按部署规模调整，
// 不得写死在代码里（AGENTS.md §0.11 ①）。
type TopologyConf struct {
	Enabled       bool `json:",default=true"`        // 总开关：关闭后退化为仅同源降噪
	Endpoint      string `json:",default=127.0.0.1:9091"` // CMDB gRPC 导出服务地址
	Plaintext     bool `json:",default=true"`        // 仅本地开发为 true，生产必须双向 TLS
	RefreshSec    int  `json:",default=300"`         // 快照刷新周期
	CallTimeoutMs int  `json:",default=5000"`        // 单页拉取 deadline
	PageSize      int  `json:",default=500"`         // 分页大小
	MaxPages      int  `json:",default=2000"`        // 分页轮次上限，防 next_page_token 不收敛
	MaxDepth      int  `json:",default=5"`           // 上游闭包最大跳数，防深层拓扑放大查询
	StaleTTLSec   int  `json:",default=1800"`        // 超过该时长未刷新成功则停用快照
	MaxNodes      int  `json:",default=200000"`      // 快照节点数上限
	MaxEdges      int  `json:",default=500000"`      // 快照边数上限

	// 参与抑制的关系类型白名单，留空取安全默认 DEPENDS_ON,RUNS_ON。
	// CONNECTS_TO 不参与：网络连通双向，无法判定根因侧。
	RelationTypes []string `json:",optional"`
}

// Validate 启动强校验：关键配置缺失必须失败，禁止以默认值兜底启动（AGENTS.md §0.10 Nacos 类同约束）。
func (c Config) Validate() error {
	if c.DataSource == "" {
		return errors.New("config: DataSource 为空，须通过环境变量 MYSQL_DSN 注入")
	}
	if c.ProbeKeyPepper == "" {
		return errors.New("config: ProbeKeyPepper 为空，须通过环境变量 PROBE_KEY_PEPPER 注入")
	}
	if c.OfflineThresholdSec <= c.HeartbeatIntervalSec {
		return errors.New("config: OfflineThresholdSec 必须大于 HeartbeatIntervalSec，否则会误判离线")
	}
	if c.CredentialTTLSec <= 0 {
		return errors.New("config: CredentialTTLSec 必须为正数")
	}
	if c.Topology.Enabled {
		if c.Topology.Endpoint == "" {
			return errors.New("config: Topology.Enabled=true 时 Endpoint 不可为空")
		}
		if c.Topology.RefreshSec <= 0 {
			return errors.New("config: Topology.RefreshSec 必须为正数")
		}
		// 陈旧阈值不大于刷新周期时，每轮刷新前必然先判超期，拓扑抑制会长期失效而不易察觉
		if c.Topology.StaleTTLSec < c.Topology.RefreshSec {
			return errors.New("config: Topology.StaleTTLSec 不应小于 RefreshSec，否则快照会长期处于超期禁用状态")
		}
		if c.Topology.MaxDepth <= 0 {
			return errors.New("config: Topology.MaxDepth 必须为正数")
		}
	}
	return nil
}
