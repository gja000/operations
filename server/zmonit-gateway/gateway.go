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

	srv := zrpc.MustNewServer(c.RpcServerConf, func(grpcServer *grpc.Server) {
		cev1.RegisterAgentGatewayServer(grpcServer, server.NewAgentGatewayServer(gateway))
	})
	defer srv.Stop()

	// 离线看门狗：心跳缺失产生离线告警（FR-CE-08）
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go watchdog.New(c, st, watchdog.LogNotifier{}).Start(ctx)

	logx.Infof("采集网关启动 listen=%s", c.ListenOn)
	srv.Start()
}
