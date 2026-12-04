// ZMONIT 采集网关（go-zero，CE 端）
//
// 职责边界（AGENTS.md §0.9）：仅承载采集 Agent、采集网关、告警收敛，不得实现工单、CMDB、权限审计。
// 覆盖 FR：FR-CE-04/07/08/10/11/12。
//
// 启动方式：
//
//	$env:MYSQL_DSN='user:pass@tcp(127.0.0.1:3306)/operations?parseTime=true&loc=UTC&time_zone=%27%2B00%3A00%27'
//	$env:PROBE_KEY_PEPPER='<随机盐>'
//	go run gateway.go -f etc/gateway.yaml
package main

import (
	"context"
	"flag"
	"fmt"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
	"github.com/gja000/operations/server/zmonit-gateway/internal/server"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/gja000/operations/server/zmonit-gateway/internal/watchdog"
	"github.com/zeromicro/go-zero/core/conf"
	"github.com/zeromicro/go-zero/core/logx"
	"github.com/zeromicro/go-zero/zrpc"
	"google.golang.org/grpc"
)

var configFile = flag.String("f", "etc/gateway.yaml", "配置文件路径")

func main() {
	flag.Parse()

	var c config.Config
	conf.MustLoad(*configFile, &c)

	// 关键配置缺失拒绝启动，禁止以默认值兜底（AGENTS.md §0.10）
	if err := c.Validate(); err != nil {
		logx.Must(err)
	}

	st, err := store.New(c.DataSource)
	if err != nil {
		logx.Must(fmt.Errorf("数据库连接失败: %w", err))
	}
	defer func() { _ = st.Close() }()

	gateway := logic.NewGateway(c, st)
	probeQuery := logic.NewProbeQuery(c, st)
	alerts := logic.NewAlert(st, c.DefaultPageSize, c.ProbeQueryMaxPageSize)

	srv := zrpc.MustNewServer(c.RpcServerConf, func(grpcServer *grpc.Server) {
		// 探针接入服务（对外，mTLS）
		cev1.RegisterAgentGatewayServer(grpcServer, server.NewAgentGatewayServer(gateway))
		// 探针对内查询服务（供 OM/CE 管理端经 gRPC 读取，Java 侧不直连 ce_probe）
		// 生产应拆分为独立端口并只在内网暴露，当前开发期同端口注册。
		cev1.RegisterProbeQueryServer(grpcServer, server.NewProbeQueryServer(probeQuery))
		// 告警服务（P4）：alert 表属主在本网关，Java 工单侧经 gRPC 读取与回写状态
		cev1.RegisterAlertQueryServer(grpcServer, server.NewAlertQueryServer(alerts))
	})
	defer srv.Stop()

	// 离线看门狗：心跳缺失产生离线事件，经告警收敛链路决定是否通知与成单（FR-CE-08 / IR-01）
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go watchdog.New(c, st, watchdog.NewAlertNotifier(c, alerts)).Start(ctx)

	logx.Infof("采集网关启动 listen=%s", c.ListenOn)
	srv.Start()
}
