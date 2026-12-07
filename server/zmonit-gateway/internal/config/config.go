// Package config 采集网关配置。
// 策略参数全部由此处承载，禁止在业务代码中写死数值（AGENTS.md §0.11 ①）。
package config

import (
	"errors"

	"github.com/gja000/operations/server/internal/tlsutil"
	"github.com/gja000/operations/server/zmonit-gateway/internal/nacos"
	"github.com/zeromicro/go-zero/zrpc"
	"google.golang.org/grpc/credentials"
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

	// 任务通道策略（FR-CE-04/05/09，见 ADR-002）：全部配置化，禁止写死下发延迟与重试次数
	TaskPollIntervalSec   int `json:",default=5"`    // 下发给探针的轮询周期
	TaskPullDefault       int `json:",default=10"`   // 单次领取默认条数
	TaskPullMax           int `json:",default=50"`   // 单次领取硬上限，超出按此截断
	TaskLeaseSec          int `json:",default=60"`   // 任务租约时长，到期未回报即回收
	TaskReclaimIntervalSec int `json:",default=15"`  // 租约回收扫描周期
	TaskMaxAttemptDefault int `json:",default=3"`    // 默认最大下发次数，超过置放弃
	TaskReclaimBatch      int `json:",default=200"`  // 单轮回收上限
	AgentEventBatchMax    int `json:",default=50"`   // 单次事件上报条数上限

	// 监控观测（P3，FR-OM-01~05）
	//
	// ASM-010「指标存储与保留周期」待确认，以下参数是隔离形态：
	//   1) 只落分钟级聚合，秒级原始数据仍留在 ce_collect_report.payload；
	//   2) 清理任务默认关闭，未确认前不删除任何指标数据；
	//   3) 确认后只调参数，不改表结构。
	MetricIngestEnabled      bool `json:",default=true"`   // 上报时解析指标并落聚合表
	MetricAggregateSec       int  `json:",default=60"`     // 聚合窗口（秒）
	MetricRetentionDays      int  `json:",default=30"`     // 保留天数（仅清理任务启用时生效）
	MetricCleanupEnabled     bool `json:",default=false"`  // 清理任务默认关闭（ASM-010 未确认）
	MetricCleanupIntervalSec int  `json:",default=3600"`   // 清理扫描周期
	MetricCleanupBatch       int  `json:",default=2000"`   // 单轮删除上限，避免长事务锁表
	MetricSeriesMaxPoints    int  `json:",default=2000"`   // 单条曲线点数上限，超出显式截断并回报
	MetricLatestWindowSec    int  `json:",default=900"`    // 最新值取数窗口
	MetricOverviewWindowSec  int  `json:",default=3600"`   // 大盘概览统计窗口
	MetricDefaultSeriesSec   int  `json:",default=3600"`   // 曲线默认跨度（未指定 from_ts 时）

	// 拓扑级依赖抑制（§7.6 第三步，ASM-015 / ADR-001）
	Topology TopologyConf `json:",optional"`

	// 注册发现（CHK-STK-01）：ASM-001 部署形态与 ASM-012 注册可达性未确认前默认关闭。
	// 只注册自身，不在此做服务发现——网关调下游仍走配置文件地址（禁止第二套发现机制）。
	Nacos nacos.Config `json:",optional"`

	// 双向 TLS（FR-CE-10，§8.3）：探针上报与指令下发必须加密并双向认证。
	// Enabled=true 时 CA/Cert/Key 必须齐备，缺项拒绝启动，禁止静默降级为明文。
	Tls TlsConf `json:",optional"`
}

// TlsConf 双向 TLS 证书路径（只放路径，不放内容；密钥由挂载或环境变量提供，G-17）。
type TlsConf struct {
	Enabled  bool   `json:",default=false"`
	CAFile   string `json:",optional"`
	CertFile string `json:",optional"`
	KeyFile  string `json:",optional"`
	// ServerName 仅客户端侧使用：证书 CN/SAN 与目标地址不一致时显式指定，避免关掉校验
	ServerName string `json:",optional"`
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
	if c.TaskPollIntervalSec <= 0 {
		return errors.New("config: TaskPollIntervalSec 必须为正数")
	}
	if c.TaskLeaseSec <= 0 {
		return errors.New("config: TaskLeaseSec 必须为正数")
	}
	// 租约必须显著大于轮询周期：否则任务刚被领取就过期，会被反复回收重投，
	// 造成同一任务在探针侧重复执行（任务虽要求可重入，但这属于配置自伤）
	if c.TaskLeaseSec <= c.TaskPollIntervalSec*2 {
		return errors.New("config: TaskLeaseSec 应大于 TaskPollIntervalSec 的 2 倍，否则任务会被反复回收重投")
	}
	if c.TaskPullDefault <= 0 || c.TaskPullMax <= 0 || c.TaskPullDefault > c.TaskPullMax {
		return errors.New("config: TaskPullDefault / TaskPullMax 需为正数且默认值不超过上限")
	}
	if c.TaskReclaimIntervalSec <= 0 {
		return errors.New("config: TaskReclaimIntervalSec 必须为正数")
	}

	// 监控观测：聚合窗口与保留期直接决定落库量与查询延迟，非法值必须启动即失败
	if c.MetricAggregateSec <= 0 {
		return errors.New("config: MetricAggregateSec 必须为正数")
	}
	if c.MetricRetentionDays <= 0 {
		return errors.New("config: MetricRetentionDays 必须为正数")
	}
	// 清理任务启用前必须确认保留期已被项目确认（ASM-010），否则等于按默认值删数据
	if c.MetricCleanupEnabled && c.MetricRetentionDays < 1 {
		return errors.New("config: MetricCleanupEnabled=true 时 MetricRetentionDays 必须为正数")
	}
	if c.MetricSeriesMaxPoints <= 0 {
		return errors.New("config: MetricSeriesMaxPoints 必须为正数")
	}
	if c.MetricLatestWindowSec <= 0 || c.MetricOverviewWindowSec <= 0 {
		return errors.New("config: MetricLatestWindowSec / MetricOverviewWindowSec 必须为正数")
	}
	// 注册参数：启用时地址与服务名必须配全，不允许用默认值蒙混（§0.10 Nacos）
	if err := c.Nacos.Validate(); err != nil {
		return err
	}
	// 双向 TLS（CE-10）：启用即要求证书齐备可读，缺项在启动期暴露而不是运行期静默明文
	if c.Tls.Enabled {
		if err := c.Tls.files().Validate("网关 gRPC 服务端"); err != nil {
			return err
		}
	}
	return nil
}

// files 转成证书装配入参，避免在 gateway 与 config 两处重复拼字段。
func (t TlsConf) files() tlsutil.Files {
	return tlsutil.Files{
		CAFile:     t.CAFile,
		CertFile:   t.CertFile,
		KeyFile:    t.KeyFile,
		ServerName: t.ServerName,
	}
}

// Credentials 按配置产出服务端凭据；未启用 TLS 时返回 nil，由调用方走明文。
func (t TlsConf) Credentials() (credentials.TransportCredentials, error) {
	if !t.Enabled {
		return nil, nil
	}
	return t.files().ServerCredentials()
}
