// Package config 探针配置。
//
// 约束（AGENTS.md §0.11 ①）：所有周期、阈值、容量上限一律配置化，禁止在采集或执行代码里写死。
// 敏感项（probe_key）只经环境变量注入，配置文件与仓库内不出现明文（§0.11 ⑥、G-17）。
package config

import "errors"

type Config struct {
	// 身份：probe_id 与 probe_key 由安装时预置，二者共同构成注册凭据（FR-CE-07）
	ProbeID  string `json:",env=PROBE_ID"`
	ProbeKey string `json:",env=PROBE_KEY"`

	// 接入
	GatewayAddr  string `json:",default=127.0.0.1:9090"`
	Plaintext    bool   `json:",default=true"` // 仅本地开发；生产必须双向 TLS（ASM-011）
	AgentVersion string `json:",default=0.1.0"`

	// 纳管：分组与标签，注册时上报，支持按组下发（FR-CE-08）
	GroupName string            `json:",default="`
	Tags      map[string]string `json:",optional"`

	// 断网缓存（FR-CE-12）：容量上限必须有，达上限淘汰最旧并留痕，不静默丢数（FR-CE-11）
	CacheDir        string `json:",default=./data/cache"`
	CacheMaxBytes   int64  `json:",default=134217728"` // 128MB
	CacheEvictBatch int    `json:",default=20"`        // 单次淘汰条数

	// 周期：初值仅用于首次注册前的空窗期，注册后以服务端下发为准
	HeartbeatIntervalSec int `json:",default=30"`
	CollectIntervalSec   int `json:",default=60"`
	TaskPollIntervalSec  int `json:",default=5"`

	// 网络：单次调用 deadline 与退避上限
	RequestTimeoutMs   int `json:",default=5000"`
	MaxRetryBackoffSec int `json:",default=60"`

	// 采集项：为空时取默认全集。按设备类型下发时由任务参数覆盖（FR-CE-01/02）
	CollectItems []string `json:",optional"`

	// 自愈（FR-CE-06）：阈值与动作白名单，未启用时只上报不执行
	SelfHealEnabled       bool `json:",default=true"`
	SelfHealDiskThreshold int  `json:",default=90"`
	SelfHealIntervalSec   int  `json:",default=300"` // 自愈巡检周期，与心跳/采集周期同属主循环消费

	// 升级（FR-CE-09）：包源地址，为空时升级任务显式失败而不是假成功
	UpgradeURL      string `json:",default="`
	UpgradeMaxBytes int64  `json:",default=209715200"` // 升级包大小上限 200MB
}

// DefaultCollectItems 默认采集项
var DefaultCollectItems = []string{"cpu", "mem", "disk", "net"}

// Validate 启动强校验：缺身份或非法周期直接拒绝启动，禁止用默认值兜底（§0.10）
func (c *Config) Validate() error {
	if c.ProbeID == "" {
		return errors.New("config: ProbeID 为空，须通过环境变量 PROBE_ID 注入")
	}
	if len(c.ProbeKey) < 16 {
		return errors.New("config: ProbeKey 为空或过短，须通过环境变量 PROBE_KEY 注入")
	}
	if c.GatewayAddr == "" {
		return errors.New("config: GatewayAddr 不可为空")
	}
	if !c.Plaintext {
		// 双向 TLS 证书体系待 ASM-011 确认，禁止静默降级为明文
		return errors.New("config: 需先配置 gRPC 双向 TLS 证书（ASM-011 未确认），请勿关闭 plaintext")
	}
	if c.CacheMaxBytes <= 0 {
		return errors.New("config: CacheMaxBytes 必须为正数，否则无法保证达上限不静默丢数")
	}
	if c.CacheEvictBatch <= 0 {
		return errors.New("config: CacheEvictBatch 必须为正数")
	}
	if c.HeartbeatIntervalSec <= 0 || c.CollectIntervalSec <= 0 || c.TaskPollIntervalSec <= 0 {
		return errors.New("config: 心跳/采集/轮询周期必须为正数")
	}
	if c.RequestTimeoutMs <= 0 {
		return errors.New("config: RequestTimeoutMs 必须为正数")
	}
	if c.SelfHealEnabled && (c.SelfHealDiskThreshold <= 0 || c.SelfHealDiskThreshold >= 100) {
		return errors.New("config: SelfHealDiskThreshold 须在 (0,100) 之间")
	}
	if c.UpgradeMaxBytes <= 0 {
		return errors.New("config: UpgradeMaxBytes 必须为正数，否则下载不受大小约束")
	}
	if c.SelfHealEnabled && c.SelfHealIntervalSec <= 0 {
		return errors.New("config: SelfHealIntervalSec 必须为正数")
	}
	if len(c.CollectItems) == 0 {
		c.CollectItems = DefaultCollectItems
	}
	return nil
}
