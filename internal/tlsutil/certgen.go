package tlsutil

import (
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"fmt"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strings"
	"time"
)

const rsaBits = 2048

// Generate 生成一套本地联调用的自签材料：ca、server（ServerAuth）、client（ClientAuth）。
//
// 之所以放进 tlsutil 而不是留在 cmd/gencerts：握手测试需要现场生成临时证书，
// 复用同一份生成逻辑才能保证「测的证书」与「运维拿到的证书」结构一致。
//
// 安全边界：产物是开发用自签材料，私钥落盘，禁止用于生产；生产证书按 ASM-011 体系签发。
func Generate(outDir string, days int, hosts string) error {
	if days <= 0 {
		return fmt.Errorf("tlsutil: 有效期必须为正数")
	}
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return err
	}

	caKey, err := rsa.GenerateKey(rand.Reader, rsaBits)
	if err != nil {
		return err
	}
	notBefore := time.Now().Add(-1 * time.Hour) // 容忍小量时钟漂移
	notAfter := time.Now().Add(time.Duration(days) * 24 * time.Hour)

	caTmpl := &x509.Certificate{
		SerialNumber:          serial(),
		Subject:               pkix.Name{CommonName: "ZMONIT Root CA", Organization: []string{"ZMONIT Dev"}},
		NotBefore:             notBefore,
		NotAfter:              notAfter,
		IsCA:                  true,
		BasicConstraintsValid: true,
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign | x509.KeyUsageDigitalSignature,
	}
	caDER, err := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	if err != nil {
		return err
	}
	caCert, err := x509.ParseCertificate(caDER)
	if err != nil {
		return err
	}
	if err := writePEM(filepath.Join(outDir, "ca.crt"), "CERTIFICATE", caDER); err != nil {
		return err
	}
	if err := writeKey(filepath.Join(outDir, "ca.key"), caKey); err != nil {
		return err
	}

	// 服务端证书必须覆盖本地回环，否则本地联调会被 SAN 校验拦下（那时容易被误改成关校验）
	dnsNames := []string{"localhost"}
	ips := []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("::1")}
	for _, h := range strings.Split(hosts, ",") {
		h = strings.TrimSpace(h)
		if h == "" {
			continue
		}
		if ip := net.ParseIP(h); ip != nil {
			ips = append(ips, ip)
			continue
		}
		dnsNames = append(dnsNames, h)
	}
	if err := issue(outDir, "server", caCert, caKey, notBefore, notAfter,
		x509.ExtKeyUsageServerAuth, dnsNames, ips); err != nil {
		return err
	}
	// 客户端证书：真实部署应按实例分别签发以便单台吊销，本地联调共用一张
	return issue(outDir, "client", caCert, caKey, notBefore, notAfter,
		x509.ExtKeyUsageClientAuth, nil, nil)
}

func issue(outDir, name string, ca *x509.Certificate, caKey *rsa.PrivateKey,
	notBefore, notAfter time.Time, usage x509.ExtKeyUsage, dns []string, ips []net.IP) error {

	key, err := rsa.GenerateKey(rand.Reader, rsaBits)
	if err != nil {
		return err
	}
	tmpl := &x509.Certificate{
		SerialNumber:          serial(),
		Subject:               pkix.Name{CommonName: "zmonit-" + name, Organization: []string{"ZMONIT Dev"}},
		NotBefore:             notBefore,
		NotAfter:              notAfter,
		BasicConstraintsValid: true,
		KeyUsage:              x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
		ExtKeyUsage:           []x509.ExtKeyUsage{usage},
		DNSNames:              dns,
		IPAddresses:           ips,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, ca, &key.PublicKey, caKey)
	if err != nil {
		return err
	}
	if err := writePEM(filepath.Join(outDir, name+".crt"), "CERTIFICATE", der); err != nil {
		return err
	}
	return writeKey(filepath.Join(outDir, name+".key"), key)
}

func writePEM(path, typ string, der []byte) error {
	return os.WriteFile(path, pem.EncodeToMemory(&pem.Block{Type: typ, Bytes: der}), 0o644)
}

func writeKey(path string, key *rsa.PrivateKey) error {
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return err
	}
	return os.WriteFile(path, pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der}), 0o600)
}

func serial() *big.Int {
	limit := new(big.Int).Lsh(big.NewInt(1), 128)
	n, err := rand.Int(rand.Reader, limit)
	if err != nil {
		return big.NewInt(time.Now().UnixNano())
	}
	return n
}
