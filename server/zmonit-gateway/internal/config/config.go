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
	return nil
}
