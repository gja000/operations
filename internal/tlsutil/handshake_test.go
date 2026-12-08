package tlsutil

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"net"
	"os"
	"path/filepath"
	"testing"
	"time"

	"google.golang.org/grpc"
	"google.golang.org/grpc/connectivity"
	"google.golang.org/grpc/credentials"
	"google.golang.org/grpc/credentials/insecure"
)

// 真实握手验证（CE-10 / §8.3）：证「双向认证」不是只写了配置，而是真的两向都校验证书。
// 三种客户端分别对应：正常探针、误配成明文的探针、只装了 CA 没装客户端证书的探针。
func TestMutualTLSHandshake(t *testing.T) {
	dir := t.TempDir()
	if err := Generate(dir, 1, "localhost"); err != nil {
		t.Fatalf("生成自签证书失败: %v", err)
	}

	serverFiles := Files{
		CAFile:   filepath.Join(dir, "ca.crt"),
		CertFile: filepath.Join(dir, "server.crt"),
		KeyFile:  filepath.Join(dir, "server.key"),
	}
	serverCreds, err := serverFiles.ServerCredentials()
	if err != nil {
		t.Fatalf("服务端凭据装配失败: %v", err)
	}

	srv := grpc.NewServer(grpc.Creds(serverCreds))
	lis, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("监听失败: %v", err)
	}
	go func() { _ = srv.Serve(lis) }()
	defer srv.Stop()
	addr := lis.Addr().String()

	t.Run("带客户端证书可握手", func(t *testing.T) {
		creds, err := Files{
			CAFile:   filepath.Join(dir, "ca.crt"),
			CertFile: filepath.Join(dir, "client.crt"),
			KeyFile:  filepath.Join(dir, "client.key"),
		}.ClientCredentials()
		if err != nil {
			t.Fatalf("客户端凭据装配失败: %v", err)
		}
		conn, err := grpc.NewClient(addr, grpc.WithTransportCredentials(creds))
		if err != nil {
			t.Fatalf("建立连接失败: %v", err)
		}
		defer conn.Close()
		waitState(t, conn, true)
	})

	t.Run("明文客户端被拒", func(t *testing.T) {
		conn, err := grpc.NewClient(addr, grpc.WithTransportCredentials(insecure.NewCredentials()))
		if err != nil {
			t.Fatalf("建立连接失败: %v", err)
		}
		defer conn.Close()
		waitState(t, conn, false)
	})

	t.Run("只有 CA 无客户端证书被拒", func(t *testing.T) {
		pem, err := os.ReadFile(filepath.Join(dir, "ca.crt"))
		if err != nil {
			t.Fatalf("读取 CA 失败: %v", err)
		}
		pool := x509.NewCertPool()
		if !pool.AppendCertsFromPEM(pem) {
			t.Fatal("CA 解析失败")
		}
		// 只校验服务端、不出示客户端证书：服务端 REQUIRE 客户端证书时应被拒
		creds := credentials.NewTLS(&tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS12})
		conn, err := grpc.NewClient(addr, grpc.WithTransportCredentials(creds))
		if err != nil {
			t.Fatalf("建立连接失败: %v", err)
		}
		defer conn.Close()
		waitState(t, conn, false)
	})
}

// waitState 等到连接达到 READY（wantReady=true）或进入失败态（wantReady=false）。
func waitState(t *testing.T, conn *grpc.ClientConn, wantReady bool) {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	conn.Connect()
	for {
		st := conn.GetState()
		switch {
		case st == connectivity.Ready:
			if !wantReady {
				t.Fatal("期望握手失败，实际连接就绪：双向认证未生效")
			}
			return
		case st == connectivity.TransientFailure || st == connectivity.Shutdown:
			if wantReady {
				t.Fatalf("期望握手成功，实际进入 %v", st)
			}
			return
		}
		if !conn.WaitForStateChange(ctx, st) {
			t.Fatalf("等待连接状态变化超时，当前 %v", st)
		}
	}
}
