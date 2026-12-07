package config

import (
	"testing"

	"github.com/zeromicro/go-zero/core/conf"
)

// 配置文件与结构体字段名对不上时，go-zero 会静默取默认值——这类问题在运行期很难发现，
// 所以在单测里直接加载真实 etc/gateway.yaml，钉住关键字段确实被解析到。
func TestLoadGatewayYamlParsesNacosSection(t *testing.T) {
	// conf.Load 会调用 Config.Validate：敏感项走环境变量是设计如此，测试里按生产方式注入
	t.Setenv("MYSQL_DSN", "user:pass@tcp(127.0.0.1:3306)/operations?parseTime=true")
	t.Setenv("PROBE_KEY_PEPPER", "test-pepper")

	var c Config
	if err := conf.Load("../../etc/gateway.yaml", &c); err != nil {
		t.Fatalf("加载 etc/gateway.yaml 失败: %v", err)
	}

	// 默认必须关闭：ASM-012（注册地址跨机可达）未确认，开启会让 NAT 后的内网 IP 被注册出去
	if c.Nacos.Enabled {
		t.Fatal("etc/gateway.yaml 的 Nacos.Enabled 默认应为 false")
	}
	if c.Nacos.ServiceName != "zmonit-gateway" {
		t.Fatalf("ServiceName 未被解析（结构体与 yaml 键名不一致？）: %q", c.Nacos.ServiceName)
	}
	if c.Nacos.BeatIntervalSec != 5 {
		t.Fatalf("BeatIntervalSec 未被解析: %d", c.Nacos.BeatIntervalSec)
	}
	if c.Nacos.Group != "DEFAULT_GROUP" {
		t.Fatalf("Group 未被解析: %q", c.Nacos.Group)
	}

	// 顺带钉住几条既有策略参数，防止后续改字段名时静默退化为默认值
	if c.HeartbeatIntervalSec == 0 || c.OfflineThresholdSec == 0 || c.TaskLeaseSec == 0 {
		t.Fatalf("策略参数未解析: heartbeat=%d offline=%d lease=%d",
			c.HeartbeatIntervalSec, c.OfflineThresholdSec, c.TaskLeaseSec)
	}
	if c.ListenOn == "" {
		t.Fatal("ListenOn 未解析")
	}
}

func TestValidateRejectsNacosEnabledWithoutAddr(t *testing.T) {
	c := Config{DataSource: "dsn", ProbeKeyPepper: "pepper",
		HeartbeatIntervalSec: 30, OfflineThresholdSec: 90, CredentialTTLSec: 3600,
		TaskPollIntervalSec: 5, TaskLeaseSec: 60, TaskPullDefault: 10, TaskPullMax: 50,
		TaskReclaimIntervalSec: 15, MetricAggregateSec: 60, MetricRetentionDays: 30,
		MetricSeriesMaxPoints: 2000, MetricLatestWindowSec: 900, MetricOverviewWindowSec: 3600}
	c.Nacos.Enabled = true
	if err := c.Validate(); err == nil {
		t.Fatal("Nacos 启用但地址为空时应拒绝启动")
	}

	c.Nacos.Addr = "127.0.0.1:8848"
	c.Nacos.ServiceName = "zmonit-gateway"
	c.Nacos.BeatIntervalSec = 5
	if err := c.Validate(); err != nil {
		t.Fatalf("配置补全后不应报错: %v", err)
	}
}
