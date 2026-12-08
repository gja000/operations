// 探针链路自检工具（开发用）。
//
// 用途：以真实 gRPC 调用验证采集网关的 Register / Heartbeat / Report 三个 RPC。
// 不是造数脚本——所有记录均由网关真实处理产生。
//
// 用法：
//
//	go run ./server/zmonit-gateway/cmd/probecheck -addr 127.0.0.1:9090 -probe demo-0001 -key <probeKey>
package main

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"flag"
	"fmt"
	"os"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/status"
)

func main() {
	addr := flag.String("addr", "127.0.0.1:9090", "网关 gRPC 地址")
	probeSuffix := flag.String("probe", "demo-0001", "探针标识后缀，最终为 probe-<后缀>")
	probeKey := flag.String("key", "", "探针密钥明文（必填）")
	rounds := flag.Int("rounds", 2, "心跳轮次")
	// 与 CMDB 台账关联用：OM 端按资产 IP 查该资产上的探针，
	// 因此演示时应填台账里真实存在的 HOST 类资产 IP（如 10.20.3.11）。
	ip := flag.String("ip", "127.0.0.1", "探针上报的本机 IP，建议与 cmdb_ci.ip 一致")
	hostname := flag.String("hostname", "demo-host-01", "主机名")
	flag.Parse()

	if *probeKey == "" {
		fmt.Println("必须提供 -key")
		os.Exit(2)
	}

	conn, err := grpc.NewClient(*addr, grpc.WithTransportCredentials(insecure.NewCredentials()))
	if err != nil {
		fmt.Println("连接失败:", err)
		os.Exit(1)
	}
	defer func() { _ = conn.Close() }()

	client := cev1.NewAgentGatewayClient(conn)
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()

	probeID := "probe-" + *probeSuffix

	// 1. 注册
	reg, err := client.Register(ctx, &cev1.RegisterRequest{
		ProbeId:      probeID,
		ProbeKey:     *probeKey,
		Hostname:     *hostname,
		Ip:           *ip,
		Os:           "windows",
		Arch:         "amd64",
		AgentVersion: "0.1.0",
		GroupName:    "default",
		Tags:         map[string]string{"env": "dev", "owner": "ops"},
		Nonce:        randomNonce(),
		ClientTs:     time.Now().UnixMilli(),
	})
	if err != nil {
		fmt.Println("注册失败:", describe(err))
		os.Exit(1)
	}
	fmt.Printf("注册成功 probe_id=%s 心跳周期=%ds 采集周期=%ds 凭据到期=%s\n",
		reg.GetProbeId(), reg.GetHeartbeatIntervalSec(), reg.GetCollectIntervalSec(),
		time.UnixMilli(reg.GetCredentialExpireAt()).UTC().Format(time.RFC3339))

	// 2. 心跳
	for i := 1; i <= *rounds; i++ {
		hb, err := client.Heartbeat(ctx, &cev1.HeartbeatRequest{
			ProbeId:      probeID,
			Credential:   reg.GetCredential(),
			AgentVersion: "0.1.0",
			ClientTs:     time.Now().UnixMilli(),
			Nonce:        randomNonce(),
		})
		if err != nil {
			fmt.Printf("心跳 #%d 失败: %s\n", i, describe(err))
			os.Exit(1)
		}
		fmt.Printf("心跳 #%d accepted=%v server_time=%s\n", i, hb.GetAccepted(),
			time.UnixMilli(hb.GetServerTs()).UTC().Format(time.RFC3339))
		time.Sleep(500 * time.Millisecond)
	}

	// 3. 上报（同一 dedup_key 提交两次，验证幂等）
	collectedAt := time.Now().UTC().UnixMilli()
	taskID := fmt.Sprintf("task-%d", collectedAt)
	dedupKey := fmt.Sprintf("%s|%s|%d", probeID, taskID, collectedAt)
	for i := 1; i <= 2; i++ {
		rep, err := client.Report(ctx, &cev1.ReportRequest{
			ProbeId:     probeID,
			Credential:  reg.GetCredential(),
			TaskId:      taskID,
			TargetId:    "APP-demo",
			CollectType: "metric",
			Payload:     `{"cpu":0.32,"mem":0.51}`,
			DedupKey:    dedupKey,
			CollectedAt: collectedAt,
		})
		if err != nil {
			fmt.Printf("上报 #%d 失败: %s\n", i, describe(err))
			os.Exit(1)
		}
		fmt.Printf("上报 #%d accepted=%v duplicated=%v msg=%s\n",
			i, rep.GetAccepted(), rep.GetDuplicated(), rep.GetMessage())
	}

	// 4. 越权自检：伪造凭据必须被拒
	_, err = client.Heartbeat(ctx, &cev1.HeartbeatRequest{
		ProbeId:    probeID,
		Credential: "forged-credential",
	})
	if err == nil {
		fmt.Println("异常：伪造凭据未被拒绝")
		os.Exit(1)
	}
	fmt.Println("越权自检通过：伪造凭据被拒 ->", describe(err))
}

func describe(err error) string {
	if st, ok := status.FromError(err); ok {
		return st.Code().String() + " " + st.Message()
	}
	return err.Error()
}

func randomNonce() string {
	buf := make([]byte, 16)
	_, _ = rand.Read(buf)
	return base64.RawURLEncoding.EncodeToString(buf)
}
