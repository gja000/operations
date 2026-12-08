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
	"net"
	"strconv"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
	"github.com/gja000/operations/server/zmonit-gateway/internal/nacos"
	"github.com/gja000/operations/server/zmonit-gateway/internal/server"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/gja000/operations/server/zmonit-gateway/internal/topology"
	"github.com/gja000/operations/server/zmonit-gateway/internal/tracex"
	"github.com/gja000/operations/server/zmonit-gateway/internal/watchdog"
	"github.com/zeromicro/go-zero/core/conf"
	"github.com/zeromicro/go-zero/core/logx"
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

	// 拓扑级依赖抑制的数据源（ASM-015 通道，ADR-001）：
	// 拓扑属主在 Java CMDB，本网关经 gRPC 只读拉取快照后本地算上游闭包，不直连 cmdb 表。
	topoCache, err := topology.New(topology.Config{
		Enabled:         c.Topology.Enabled,
		Endpoint:        c.Topology.Endpoint,
		// 拓扑通道与网关共用 TLS 开关：网关开了 mTLS，拓扑通道不得留在明文
		Plaintext: c.Topology.Plaintext && !c.Tls.Enabled,
		RefreshInterval: time.Duration(c.Topology.RefreshSec) * time.Second,
		CallTimeout:     time.Duration(c.Topology.CallTimeoutMs) * time.Millisecond,
		PageSize:        int32(c.Topology.PageSize),
		MaxPages:        c.Topology.MaxPages,
		MaxDepth:        c.Topology.MaxDepth,
		StaleTTL:        time.Duration(c.Topology.StaleTTLSec) * time.Second,
		MaxNodes:        c.Topology.MaxNodes,
		MaxEdges:        c.Topology.MaxEdges,
		RelationTypes:   c.Topology.RelationTypes,
		// 拓扑通道的 TLS 与网关自身共用同一套证书配置：同一进程内不引入第二套信任源
		CAFile:     c.Tls.CAFile,
		CertFile:   c.Tls.CertFile,
		KeyFile:    c.Tls.KeyFile,
		ServerName: c.Tls.ServerName,
	})
	if err != nil {
		logx.Must(fmt.Errorf("拓扑快照通道初始化失败: %w", err))
	}
	defer func() { _ = topoCache.Close() }()

	monitor := logic.NewMonitor(c, st)
	gateway := logic.NewGateway(c, st, monitor)
	probeQuery := logic.NewProbeQuery(c, st)
	alerts := logic.NewAlert(st, topoCache, c.DefaultPageSize, c.ProbeQueryMaxPageSize)

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	// 注册到 Nacos（CHK-STK-01）：默认关闭（ASM-001/ASM-012 未确认）。
	// 开启后注册失败不阻塞启动——探针按配置地址直连，注册只影响南北向寻址；
	// 但失败必须 ERROR 留痕，不允许「没注册成功却像成功」。
	if c.Nacos.Enabled {
		port, err := listenPort(c.ListenOn)
		if err != nil {
			logx.Must(err)
		}
		reg, err := nacos.New(c.Nacos, port)
		if err != nil {
			logx.Must(fmt.Errorf("Nacos 注册参数非法: %w", err))
		}
		if err := reg.Start(ctx); err != nil {
			logx.Errorf("Nacos 注册失败，网关继续以配置地址服务: %v", err)
		} else {
			defer reg.Stop()
			logx.Infof("Nacos 注册已开启 service=%s addr=%s ip=%s", c.Nacos.ServiceName, c.Nacos.Addr, reg.IP())
		}
	} else {
		logx.Infof("Nacos 注册未启用（Nacos.Enabled=false，ASM-012 待确认）")
	}

	// 先同步拉一次快照（失败不阻塞启动，由周期任务补偿），再进入周期刷新
	topoCache.Start(ctx)

	// 传输安全（FR-CE-10，§8.3）：探针上报与指令下发必须加密并双向认证。
	// 说明：go-zero zrpc 的服务端封装（v1.11.0）未开放 TransportCredentials 入口，
	// 为落地双向 TLS 直接使用 grpc.NewServer；注册发现仍走既有 Nacos 实现，
	// 未新增第二套注册/配置机制（§0.9 红线）。
	creds, err := c.Tls.Credentials()
	if err != nil {
		logx.Must(fmt.Errorf("gRPC 双向 TLS 初始化失败: %w", err))
	}
	serverOpts := []grpc.ServerOption{
		// 链路标识：接住 Java 经 metadata 传来的 traceId，入口日志带 trace_id（CHK-STK-05）
		grpc.ChainUnaryInterceptor(tracex.UnaryServerInterceptor()),
	}
	if creds != nil {
		serverOpts = append(serverOpts, grpc.Creds(creds))
		logx.Infof("gRPC 已启用双向 TLS：客户端证书必验（Tls.Enabled=true）")
	} else {
		logx.Infof("gRPC 使用明文（Tls.Enabled=false），仅限本地开发；生产必须启用双向 TLS")
	}

	lis, err := net.Listen("tcp", c.ListenOn)
	if err != nil {
		logx.Must(fmt.Errorf("监听失败 %s: %w", c.ListenOn, err))
	}

	grpcServer := grpc.NewServer(serverOpts...)
	// 探针接入服务（对外，生产必须 mTLS）
	cev1.RegisterAgentGatewayServer(grpcServer, server.NewAgentGatewayServer(gateway))
	// 探针对内查询服务（供 OM/CE 管理端经 gRPC 读取，Java 侧不直连 ce_probe）
	// 生产应拆分为独立端口并只在内网暴露，当前开发期同端口注册。
	cev1.RegisterProbeQueryServer(grpcServer, server.NewProbeQueryServer(probeQuery))
	// 告警服务（P4）：alert 表属主在本网关，Java 工单侧经 gRPC 读取与回写状态
	cev1.RegisterAlertQueryServer(grpcServer, server.NewAlertQueryServer(alerts))
	// 监控观测（P3）：metric_sample 属主在本网关，Java 监控中心经 gRPC 只读查询
	cev1.RegisterMonitorQueryServer(grpcServer, server.NewMonitorQueryServer(monitor))
	// 任务下发通道（P6）：巡检与自动化经此下发，Java 侧不直连 ce_task
	cev1.RegisterTaskDispatchServer(grpcServer, server.NewTaskDispatchServer(gateway))
	defer grpcServer.GracefulStop()

	// 离线看门狗：心跳缺失产生离线事件，经告警收敛链路决定是否通知与成单（FR-CE-08 / IR-01）
	go watchdog.New(c, st, watchdog.NewAlertNotifier(c, alerts)).Start(ctx)

	// 任务租约回收（FR-CE-04，ADR-002）：超租约任务退回待执行，超次数置放弃
	go watchdog.NewTaskReclaimer(c, st).Start(ctx)

	logx.Infof("采集网关启动 listen=%s", c.ListenOn)
	if err := grpcServer.Serve(lis); err != nil {
		logx.Must(fmt.Errorf("gRPC 服务异常退出: %w", err))
	}
}

// listenPort 从 ListenOn 取注册端口：端口只在配置里写一份，避免注册端口与实际监听端口漂移。
func listenPort(listenOn string) (int, error) {
	_, portStr, err := net.SplitHostPort(listenOn)
	if err != nil {
		return 0, fmt.Errorf("config: ListenOn 格式非法（应为 host:port）: %s", listenOn)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return 0, fmt.Errorf("config: ListenOn 端口非法: %s", listenOn)
	}
	return port, nil
}
