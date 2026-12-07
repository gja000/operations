package client

import (
	"encoding/hex"
	"testing"
)

// 注册/上报一次性凭据（FR-CE-11）：nonce 必须每次不同且不可预测。
// 复用同一 nonce 会被网关按唯一键判为重放，探针也就失去了防重放能力。
func TestNewNonceIsRandomAndFixedWidth(t *testing.T) {
	seen := make(map[string]bool, 200)
	for i := 0; i < 200; i++ {
		n, err := newNonce()
		if err != nil {
			t.Fatalf("生成 nonce 失败: %v", err)
		}
		if len(n) != 32 {
			t.Fatalf("nonce 应为 16 字节的 32 位十六进制，实际 %d 位: %q", len(n), n)
		}
		if _, err := hex.DecodeString(n); err != nil {
			t.Fatalf("nonce 不是合法十六进制: %q", n)
		}
		if seen[n] {
			t.Fatalf("出现重复 nonce: %q（重放校验会误判）", n)
		}
		seen[n] = true
	}
}
