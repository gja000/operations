package logic

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
)

// hashSecret 计算密钥摘要：sha256(pepper + secret)。
//
// 库内只存摘要，明文仅在校验瞬间存在于内存（AGENTS.md §0.11 ⑥ 凭据不明文落库）。
func hashSecret(pepper, secret string) string {
	sum := sha256.Sum256([]byte(pepper + secret))
	return hex.EncodeToString(sum[:])
}

// HashSecret 导出同一算法，供自检与运维工具生成凭据摘要（例如为联调预置探针凭据）。
// 业务代码内部一律使用 hashSecret，不要经此函数绕开注册校验。
func HashSecret(pepper, secret string) string {
	return hashSecret(pepper, secret)
}

// NewCredential 导出短期凭据生成器，供自检构造联调用凭据。
func NewCredential() (string, error) {
	return newCredential()
}

// equalHash 常量时间比较，避免通过响应时延侧信道推断密钥（FR-CE-07）。
func equalHash(a, b string) bool {
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}

// newCredential 生成短期凭据明文（32 字节随机，base64url 无填充）。
// 明文只在注册响应中下发一次，网关侧仅保留摘要。
func newCredential() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

var errWeakSecret = errors.New("secret too short")
