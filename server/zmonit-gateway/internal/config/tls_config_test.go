package config

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/zeromicro/go-zero/core/conf"
)

// 这组用例防的是「配置写了但没生效」：go-zero 的 conf 对未知字段是静默忽略的，
// 若 yaml 里 Tls 的字段名与结构体不一致，Enabled 会一直是 false，链路悄悄跑在明文上。
func TestTlsConfigIsParsed(t *testing.T) {
	path := writeConf(t, `
Name: zmonit-gateway
ListenOn: 127.0.0.1:0
DataSource: root:pwd@tcp(127.0.0.1:3306)/operations
ProbeKeyPepper: 0123456789abcdef0123456789abcdef
Tls:
  Enabled: true
  CAFile: ./no-such-ca.crt
  CertFile: ./no-such-server.crt
  KeyFile: ./no-such-server.key
`)
	var c Config
	// 用 Load 而不是 MustLoad：MustLoad 在 Validate 失败时会直接 Fatal，测试里拿不到错误
	err := conf.Load(path, &c)

	if !c.Tls.Enabled {
		t.Fatal("yaml 里的 Tls.Enabled=true 没有被解析到，说明字段名与结构体不匹配")
	}
	// 证书文件不存在，Validate 必须拦下（而不是带着空转的 TLS 配置启动）
	if err == nil {
		t.Fatal("证书路径无效时应拒绝启动")
	}
	if !strings.Contains(err.Error(), "tls:") {
		t.Fatalf("错误应来自 TLS 证书装配，实际: %v", err)
	}
}

func TestTlsDisabledSkipsFileCheck(t *testing.T) {
	path := writeConf(t, `
Name: zmonit-gateway
ListenOn: 127.0.0.1:0
DataSource: root:pwd@tcp(127.0.0.1:3306)/operations
ProbeKeyPepper: 0123456789abcdef0123456789abcdef
Tls:
  Enabled: false
  CAFile: ./no-such-ca.crt
`)
	var c Config
	if err := conf.Load(path, &c); err != nil {
		t.Fatalf("未启用 TLS 时不应因证书路径缺失而失败: %v", err)
	}

	if c.Tls.Enabled {
		t.Fatal("默认应为 false")
	}
	creds, err := c.Tls.Credentials()
	if err != nil || creds != nil {
		t.Fatalf("未启用 TLS 时应返回 nil 凭据与 nil error，实际 creds=%v err=%v", creds, err)
	}
}

func writeConf(t *testing.T, content string) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "gateway.yaml")
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		t.Fatalf("写临时配置失败: %v", err)
	}
	return path
}
