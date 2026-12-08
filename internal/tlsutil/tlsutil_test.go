package tlsutil

import (
	"strings"
	"testing"
)

// 核心约束：启用 TLS 时缺项必须报错，不允许静默降级为明文（CE-10 / §8.3）。
func TestValidateRejectsIncompleteFiles(t *testing.T) {
	cases := []struct {
		name string
		f    Files
	}{
		{"全空", Files{}},
		{"缺 CA", Files{CertFile: "a.pem", KeyFile: "b.pem"}},
		{"缺证书", Files{CAFile: "c.pem", KeyFile: "b.pem"}},
		{"缺私钥", Files{CAFile: "c.pem", CertFile: "a.pem"}},
	}
	for _, c := range cases {
		if err := c.f.Validate("测试"); err == nil {
			t.Fatalf("%s：配置不完整时应报错", c.name)
		}
	}
}

func TestValidateRejectsUnreadableFiles(t *testing.T) {
	f := Files{CAFile: "no-such-ca.pem", CertFile: "no-such-cert.pem", KeyFile: "no-such-key.pem"}
	err := f.Validate("测试")
	if err == nil {
		t.Fatal("文件不存在时应报错")
	}
	if !strings.Contains(err.Error(), "不可读") {
		t.Fatalf("错误信息应指明文件不可读，实际: %v", err)
	}
}

func TestConfiguredOnlyWhenAllPresent(t *testing.T) {
	if (Files{CertFile: "a", KeyFile: "b"}).Configured() {
		t.Fatal("缺 CA 不应视为已配置")
	}
	if !(Files{CAFile: "c", CertFile: "a", KeyFile: "b"}).Configured() {
		t.Fatal("三项齐备应视为已配置")
	}
}
