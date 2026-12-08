// Package tlsutil 双向 TLS 证书装配（FR-CE-10、§8.3）。
//
// 设计取向：
//  1. 只认 PEM 文件路径，密钥不进代码、不进配置文件正文（G-17）；
//  2. 启用 TLS 时三项（CA/Cert/Key）必须齐备且可读，缺一项直接报错——
//     「以为加密了其实是明文」比明文更危险，禁止静默降级；
//  3. 服务端强制校验客户端证书（RequireAndVerifyClientCert），客户端校验服务端，
//     双向认证缺一不可（§8.3「双向认证」）。
package tlsutil

import (
	"crypto/tls"
	"crypto/x509"
	"fmt"
	"os"

	"google.golang.org/grpc/credentials"
)

// Files 证书文件路径三件套。
type Files struct {
	CAFile     string // 对端证书签发者（CA），用于校验对端
	CertFile   string // 本端证书链
	KeyFile    string // 本端私钥
	ServerName string // 客户端校验用的服务名；留空按目标地址推导
}

// Configured 三项是否齐备（齐备才允许启用 TLS）。
func (f Files) Configured() bool {
	return f.CAFile != "" && f.CertFile != "" && f.KeyFile != ""
}

// Validate 启用前强校验：缺项或文件不可读即报错。
func (f Files) Validate(role string) error {
	if !f.Configured() {
		return fmt.Errorf("tls: %s 启用双向 TLS 时 CAFile/CertFile/KeyFile 必须同时配置，当前不完整", role)
	}
	for _, p := range []string{f.CAFile, f.CertFile, f.KeyFile} {
		if _, err := os.Stat(p); err != nil {
			return fmt.Errorf("tls: %s 证书文件不可读 %s: %w", role, p, err)
		}
	}
	return nil
}

// ServerCredentials 服务端凭据：出示本端证书，并要求客户端出示可验证的证书。
func (f Files) ServerCredentials() (credentials.TransportCredentials, error) {
	if err := f.Validate("gRPC 服务端"); err != nil {
		return nil, err
	}
	cert, err := tls.LoadX509KeyPair(f.CertFile, f.KeyFile)
	if err != nil {
		return nil, fmt.Errorf("tls: 加载服务端证书失败: %w", err)
	}
	pool, err := loadPool(f.CAFile)
	if err != nil {
		return nil, err
	}
	return credentials.NewTLS(&tls.Config{
		Certificates: []tls.Certificate{cert},
		ClientCAs:    pool,
		ClientAuth:   tls.RequireAndVerifyClientCert, // 双向认证：客户端证书必验
		MinVersion:   tls.VersionTLS12,
	}), nil
}

// ClientCredentials 客户端凭据：出示本端证书，并校验服务端证书链。
func (f Files) ClientCredentials() (credentials.TransportCredentials, error) {
	if err := f.Validate("gRPC 客户端"); err != nil {
		return nil, err
	}
	cert, err := tls.LoadX509KeyPair(f.CertFile, f.KeyFile)
	if err != nil {
		return nil, fmt.Errorf("tls: 加载客户端证书失败: %w", err)
	}
	pool, err := loadPool(f.CAFile)
	if err != nil {
		return nil, err
	}
	cfg := &tls.Config{
		Certificates: []tls.Certificate{cert},
		RootCAs:      pool,
		MinVersion:   tls.VersionTLS12,
	}
	if f.ServerName != "" {
		cfg.ServerName = f.ServerName
	}
	return credentials.NewTLS(cfg), nil
}

func loadPool(caFile string) (*x509.CertPool, error) {
	pem, err := os.ReadFile(caFile)
	if err != nil {
		return nil, fmt.Errorf("tls: 读取 CA 失败 %s: %w", caFile, err)
	}
	pool := x509.NewCertPool()
	if !pool.AppendCertsFromPEM(pem) {
		return nil, fmt.Errorf("tls: CA 文件不含可用证书 %s", caFile)
	}
	return pool, nil
}
