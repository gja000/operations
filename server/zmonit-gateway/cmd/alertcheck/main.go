// 告警收敛链路自检工具（开发用）。
//
// 用途：以真实 gRPC 调用验证 AlertQuery 服务的收敛行为，覆盖：
//  ① 首次上报（新增告警）
//  ② 重复上报（同源去重 + 时间窗合并，merged=true）
//  ③ 规则缺失（拒绝上报，禁止用经验级别兜底）
//  ④ 依赖抑制（同来源已有更高级别活跃告警时，低级别不外发）
//
// 不是造数脚本：所有告警都由网关按真实收敛规则判定并落库。
//
// 用法：
//
//	go run ./server/zmonit-gateway/cmd/alertcheck -addr 127.0.0.1:9090
package main

import (
	"context"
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
	sourceID := flag.String("source", "probe-verify-01", "告警来源标识")
	sourceIP := flag.String("ip", "10.20.3.11", "来源 IP（用于数据范围过滤验证）")
	flag.Parse()

	conn, err := grpc.NewClient(*addr, grpc.WithTransportCredentials(insecure.NewCredentials()))
	if err != nil {
		fmt.Println("连接失败:", err)
		os.Exit(1)
	}
	defer func() { _ = conn.Close() }()

	client := cev1.NewAlertQueryClient(conn)
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	failures := 0
	check := func(name string, ok bool, detail string) {
		if ok {
			fmt.Printf("[PASS] %s — %s\n", name, detail)
			return
		}
		failures++
		fmt.Printf("[FAIL] %s — %s\n", name, detail)
	}

	// ① 首次上报：探针离线（规则 level=P2）
	first, err := client.IngestAlert(ctx, &cev1.IngestAlertRequest{
		SourceType: "PROBE", SourceId: *sourceID, SourceIp: *sourceIP, Hostname: "alertcheck-host",
		Metric: "offline", Level: -1,
		Title:   "自检：探针离线",
		Content: "由 alertcheck 触发，用于验证收敛链路。",
	})
	if err != nil {
		fmt.Println("首次上报失败:", describe(err))
		os.Exit(1)
	}
	check("首次上报新增告警", !first.GetMerged() && first.GetAlertNo() != "",
		fmt.Sprintf("alert_no=%s level=P%d merged=%v", first.GetAlertNo(), first.GetLevel(), first.GetMerged()))
	check("分级取自规则表", first.GetLevel() == 2, fmt.Sprintf("offline 期望 P2，实际 P%d", first.GetLevel()))

	// ② 重复上报：同源同指标落在同一时间窗 → 合并，不新增
	second, err := client.IngestAlert(ctx, &cev1.IngestAlertRequest{
		SourceType: "PROBE", SourceId: *sourceID, SourceIp: *sourceIP, Hostname: "alertcheck-host",
		Metric: "offline", Level: -1, Title: "自检：探针离线",
	})
	if err != nil {
		fmt.Println("重复上报失败:", describe(err))
		os.Exit(1)
	}
	check("重复上报合并而非新增", second.GetMerged() && second.GetAlertNo() == first.GetAlertNo(),
		fmt.Sprintf("alert_no=%s merged=%v（应与首次相同）", second.GetAlertNo(), second.GetMerged()))

	view, err := client.GetAlert(ctx, &cev1.GetAlertRequest{AlertNo: first.GetAlertNo()})
	if err != nil {
		fmt.Println("查询告警失败:", describe(err))
		os.Exit(1)
	}
	check("合并计数累加", view.GetOccurCount() >= 2, fmt.Sprintf("occur_count=%d", view.GetOccurCount()))

	// ③ 规则缺失：未配置的指标必须被拒绝
	_, err = client.IngestAlert(ctx, &cev1.IngestAlertRequest{
		SourceType: "PROBE", SourceId: *sourceID, Metric: "no_such_metric", Level: -1,
	})
	check("未配置规则的事件被拒绝", status.Code(err) == 9 /* FailedPrecondition */, describe(err))

	// ④ 依赖抑制：先产生 P0，再产生低级别，后者应被抑制
	p0, err := client.IngestAlert(ctx, &cev1.IngestAlertRequest{
		SourceType: "PROBE", SourceId: *sourceID, SourceIp: *sourceIP,
		Metric: "db_conn", Level: -1, Title: "自检：数据库连接爆满",
	})
	if err != nil {
		fmt.Println("P0 上报失败:", describe(err))
		os.Exit(1)
	}
	check("P0 事件未被抑制", !p0.GetSuppressed(), fmt.Sprintf("alert_no=%s level=P%d", p0.GetAlertNo(), p0.GetLevel()))

	low, err := client.IngestAlert(ctx, &cev1.IngestAlertRequest{
		SourceType: "PROBE", SourceId: *sourceID, SourceIp: *sourceIP,
		Metric: "offline", Level: -1, Title: "自检：探针离线（应被抑制）",
		// 换一个时间点，避开上一条同源告警的合并窗口，确保走抑制判定而不是合并
		OccurAt: time.Now().Add(10 * time.Minute).UnixMilli(),
	})
	if err != nil {
		fmt.Println("低级别上报失败:", describe(err))
		os.Exit(1)
	}
	check("同源高等级告警抑制低级别", low.GetSuppressed() && low.GetSuppressReason() == "HIGHER_LEVEL_ACTIVE",
		fmt.Sprintf("suppressed=%v reason=%s", low.GetSuppressed(), low.GetSuppressReason()))

	fmt.Println()
	if failures > 0 {
		fmt.Printf("自检未通过：%d 项失败\n", failures)
		os.Exit(1)
	}
	fmt.Println("全部自检通过")
}

func describe(err error) string {
	if err == nil {
		return "ok"
	}
	if st, ok := status.FromError(err); ok {
		return st.Code().String() + " " + st.Message()
	}
	return err.Error()
}
