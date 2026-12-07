// Package topology 提供 CMDB 依赖拓扑快照的跨栈只读缓存与上游闭包计算。
//
// 背景（ASM-015 / docs/adr/ADR-001-ASM-015-topology-suppression.md）：
// 收敛第三步「依赖抑制」需要知道「谁是谁的上游」。拓扑数据属主是 Java 资产 CMDB，
// 告警收敛属主是本网关（AGENTS.md §0.9），两栈之间只允许 gRPC 与 RocketMQ，
// 因此本包只做一件事：经 gRPC 拉取拓扑快照，在内存里建邻接表，按需算上游集合。
//
// 方向语义（易错）：cmdb_ci_relation 是 from DEPENDS_ON to，即 from 依赖 to，
// to 是被依赖方（故障根因侧）。故「某资产的上游」= 从该资产出发沿 from → to 可达的节点。
//
// 降级原则：拓扑是降噪优化，不是告警链路的必要条件。拉取失败保留旧快照；
// 快照超期则停止使用并显式报错，由调用方按「未抑制」放行——漏抑制只多一条告警，
// 误抑制会让真实故障无人知晓。
package topology

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"

	cmdbv1 "github.com/gja000/operations/api/cmdb/v1"
	"github.com/gja000/operations/server/internal/tlsutil"
	"github.com/gja000/operations/server/zmonit-gateway/internal/tracex"
	"github.com/zeromicro/go-zero/core/logx"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials"
	"google.golang.org/grpc/credentials/insecure"
)

var (
	// ErrDisabled 拓扑抑制未启用（总开关关闭）
	ErrDisabled = errors.New("topology: 拓扑抑制未启用")
	// ErrNotReady 从未成功拉取过快照
	ErrNotReady = errors.New("topology: 尚未成功拉取拓扑快照")
	// ErrStale 快照已超过陈旧阈值，不再可信
	ErrStale = errors.New("topology: 拓扑快照已超过陈旧阈值")
	// ErrTooLarge 快照规模超过安全上限，拒绝装载以免打爆内存
	ErrTooLarge = errors.New("topology: 拓扑快照规模超过上限")
)

// 默认参与抑制的关系类型。
// CONNECTS_TO 刻意不参与：网络连通是双向的，无法判定谁是根因，参与会大量误抑制。
var defaultRelationTypes = []string{"DEPENDS_ON", "RUNS_ON"}

// Provider 收敛侧使用的最小接口，便于在自检中用桩实现替换真实缓存。
type Provider interface {
	// UpstreamIPs 返回某来源 IP 对应资产的全部上游（依赖方更上游的提供者）IP 集合。
	UpstreamIPs(ip string) ([]string, error)
}

// Node 拓扑节点（仅抑制判定所需字段）
type Node struct {
	CiID     uint64
	CiNo     string
	IP       string
	Hostname string
	CiType   string
	Status   string
}

// Snapshot 一份完整的拓扑快照，构建后只读。
type Snapshot struct {
	Version   string
	FetchedAt time.Time
	Truncated bool
	NodeCount int
	EdgeCount int

	nodeByID  map[uint64]Node
	ciIDsByIP map[string][]uint64
	upstream  map[uint64][]uint64
}

// UpstreamIPs 计算某 IP 对应资产的上游 IP 集合（不含自身）。
//
// 广度优先，带 visited 集合防环、带深度上限二次保护。
// 入参 IP 为空或未在台账登记时返回空集合，不猜测归属（禁止按主机名前缀推断）。
func (s *Snapshot) UpstreamIPs(ip string, maxDepth int) []string {
	if s == nil {
		return nil
	}
	ip = strings.TrimSpace(ip)
	if ip == "" {
		return nil
	}
	starts := s.ciIDsByIP[ip]
	if len(starts) == 0 {
		return nil
	}
	if maxDepth <= 0 {
		maxDepth = 1
	}

	visited := make(map[uint64]bool, len(starts)*4)
	seenIP := map[string]bool{ip: true}
	queue := make([]uint64, 0, len(starts))
	for _, id := range starts {
		if !visited[id] {
			visited[id] = true
			queue = append(queue, id)
		}
	}

	out := make([]string, 0, 8)
	for depth := 0; depth < maxDepth && len(queue) > 0; depth++ {
		next := make([]uint64, 0, len(queue)*2)
		for _, id := range queue {
			for _, up := range s.upstream[id] {
				if visited[up] {
					continue
				}
				visited[up] = true
				next = append(next, up)
				n, ok := s.nodeByID[up]
				if !ok || n.IP == "" || seenIP[n.IP] {
					continue
				}
				seenIP[n.IP] = true
				out = append(out, n.IP)
			}
		}
		queue = next
	}
	return out
}

// Config 拓扑缓存配置，全部由配置文件承载（AGENTS.md §0.11 ①）。
type Config struct {
	Enabled         bool
	Endpoint        string
	Plaintext       bool
	RefreshInterval time.Duration
	CallTimeout     time.Duration
	PageSize        int32
	MaxPages        int
	MaxDepth        int
	StaleTTL        time.Duration
	MaxNodes        int
	MaxEdges        int
	RelationTypes   []string

	// 双向 TLS（FR-CE-10）：Plaintext=false 时四项路径必须可读，缺项即报错
	CAFile     string
	CertFile   string
	KeyFile    string
	ServerName string
}

// Cache 拓扑快照缓存
type Cache struct {
	cfg        Config
	client     cmdbv1.TopologyQueryClient
	conn       *grpc.ClientConn
	relations  map[string]bool
	degradedOn bool

	mu          sync.RWMutex
	snap        *Snapshot
	lastErr     error
	lastSuccess time.Time
	lastAttempt time.Time
}

// New 构造缓存。未启用时返回一个可用但恒返回 ErrDisabled 的实例，调用方无需判空。
func New(cfg Config) (*Cache, error) {
	c := &Cache{cfg: cfg, relations: map[string]bool{}}

	types := cfg.RelationTypes
	if len(types) == 0 {
		types = defaultRelationTypes
		logx.Infof("拓扑抑制关系类型未配置，使用安全默认值 %v", defaultRelationTypes)
	}
	for _, t := range types {
		if v := strings.ToUpper(strings.TrimSpace(t)); v != "" {
			c.relations[v] = true
		}
	}
	if len(c.relations) == 0 {
		return nil, errors.New("topology: RelationTypes 配置为空且无默认值")
	}
	if !cfg.Enabled {
		return c, nil
	}
	if strings.TrimSpace(cfg.Endpoint) == "" {
		return nil, errors.New("topology: 已启用但 Endpoint 为空")
	}
	var transport credentials.TransportCredentials
	if cfg.Plaintext {
		logx.Infof("拓扑快照通道使用明文，仅限本地开发；生产必须启用双向 TLS target=%s", cfg.Endpoint)
		transport = insecure.NewCredentials()
	} else {
		// 双向 TLS：证书不完整直接失败，禁止静默降级为明文
		creds, err := tlsutil.Files{
			CAFile:     cfg.CAFile,
			CertFile:   cfg.CertFile,
			KeyFile:    cfg.KeyFile,
			ServerName: cfg.ServerName,
		}.ClientCredentials()
		if err != nil {
			return nil, fmt.Errorf("topology: 双向 TLS 初始化失败: %w", err)
		}
		transport = creds
		logx.Infof("拓扑快照通道已启用双向 TLS target=%s", cfg.Endpoint)
	}

	// 拉快照时把 trace_id 一并带给 Java，两侧日志可按同一 id 对账（CHK-STK-05）
	conn, err := grpc.NewClient(cfg.Endpoint,
		grpc.WithTransportCredentials(transport),
		grpc.WithChainUnaryInterceptor(tracex.UnaryClientInterceptor()))
	if err != nil {
		return nil, fmt.Errorf("topology: 建立 gRPC 通道失败: %w", err)
	}
	c.conn = conn
	c.client = cmdbv1.NewTopologyQueryClient(conn)
	return c, nil
}

// Enabled 是否启用拓扑抑制
func (c *Cache) Enabled() bool {
	return c != nil && c.cfg.Enabled
}

// Close 释放连接
func (c *Cache) Close() error {
	if c == nil || c.conn == nil {
		return nil
	}
	return c.conn.Close()
}

// Start 先同步拉一次（失败不阻塞启动），随后按周期刷新。
func (c *Cache) Start(ctx context.Context) {
	if !c.Enabled() {
		logx.Info("拓扑级依赖抑制未启用，收敛仅做同源降噪")
		return
	}
	if err := c.Refresh(ctx); err != nil {
		// 首拉失败不阻塞启动：告警链路优先，拓扑由下一轮补偿
		logx.Errorf("首次拉取拓扑快照失败，暂降级为仅同源抑制 err=%v", err)
	}
	go c.loop(ctx)
}

func (c *Cache) loop(ctx context.Context) {
	interval := c.cfg.RefreshInterval
	if interval <= 0 {
		interval = time.Minute
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			if err := c.Refresh(ctx); err != nil {
				c.logDegraded(err)
			}
		}
	}
}

// Refresh 拉取一轮完整快照并原子替换。任一页失败即整轮失败，保留旧快照。
func (c *Cache) Refresh(ctx context.Context) error {
	if !c.Enabled() {
		return ErrDisabled
	}
	start := time.Now().UTC()
	c.mu.Lock()
	c.lastAttempt = start
	c.mu.Unlock()

	var (
		version   string
		token     string
		nodes     []*cmdbv1.TopologyNode
		edges     []*cmdbv1.TopologyEdge
		truncated bool
	)

	for page := 0; ; page++ {
		if page >= c.cfg.MaxPages {
			return fmt.Errorf("topology: 分页数超过上限 %d，疑似服务端 next_page_token 未收敛", c.cfg.MaxPages)
		}
		callCtx, cancel := context.WithTimeout(ctx, c.cfg.CallTimeout)
		resp, err := c.client.ExportTopology(callCtx, &cmdbv1.ExportTopologyRequest{
			PageSize:  c.cfg.PageSize,
			PageToken: token,
			Version:   version,
		})
		cancel()
		if err != nil {
			return fmt.Errorf("topology: 第 %d 页拉取失败: %w", page+1, err)
		}
		if version == "" {
			version = resp.GetVersion()
		}
		nodes = append(nodes, resp.GetNodes()...)
		edges = append(edges, resp.GetEdges()...)
		truncated = truncated || resp.GetTruncated()

		// 规模保护：宁可整轮失败并沿用旧快照，也不让异常数据打爆内存
		if c.cfg.MaxNodes > 0 && len(nodes) > c.cfg.MaxNodes {
			return fmt.Errorf("%w: 节点数 > %d", ErrTooLarge, c.cfg.MaxNodes)
		}
		if c.cfg.MaxEdges > 0 && len(edges) > c.cfg.MaxEdges {
			return fmt.Errorf("%w: 边数 > %d", ErrTooLarge, c.cfg.MaxEdges)
		}

		token = resp.GetNextPageToken()
		if token == "" {
			break
		}
	}

	snap := buildSnapshot(version, start, truncated, nodes, edges, c.relations)

	c.mu.Lock()
	c.snap = snap
	c.lastSuccess = start
	c.lastErr = nil
	c.mu.Unlock()

	if truncated {
		logx.Errorf("拓扑快照被服务端截断（边数 %d），将导致漏抑制，需调整 cmdb 侧 max-edges", snap.EdgeCount)
	}
	if c.degradedOn {
		c.degradedOn = false
		logx.Info("拓扑快照已恢复，拓扑级依赖抑制重新生效")
	}
	logx.Infof("拓扑快照已刷新 version=%s nodes=%d edges=%d 耗时=%s",
		snap.Version, snap.NodeCount, snap.EdgeCount, time.Since(start))
	return nil
}

func buildSnapshot(version string, at time.Time, truncated bool,
	nodes []*cmdbv1.TopologyNode, edges []*cmdbv1.TopologyEdge, relations map[string]bool) *Snapshot {

	s := &Snapshot{
		Version:   version,
		FetchedAt: at,
		Truncated: truncated,
		NodeCount: len(nodes),
		nodeByID:  make(map[uint64]Node, len(nodes)),
		ciIDsByIP: make(map[string][]uint64, len(nodes)),
		upstream:  make(map[uint64][]uint64, len(edges)),
	}
	for _, n := range nodes {
		s.nodeByID[n.GetCiId()] = Node{
			CiID:     n.GetCiId(),
			CiNo:     n.GetCiNo(),
			IP:       strings.TrimSpace(n.GetIp()),
			Hostname: n.GetHostname(),
			CiType:   n.GetCiType(),
			Status:   n.GetStatus(),
		}
		if ip := strings.TrimSpace(n.GetIp()); ip != "" {
			s.ciIDsByIP[ip] = append(s.ciIDsByIP[ip], n.GetCiId())
		}
	}
	for _, e := range edges {
		if !relations[strings.ToUpper(strings.TrimSpace(e.GetRelationType()))] {
			continue
		}
		s.upstream[e.GetFromCiId()] = append(s.upstream[e.GetFromCiId()], e.GetToCiId())
	}
	s.EdgeCount = len(edges)
	return s
}

// UpstreamIPs 实现 Provider。返回 ErrNotReady / ErrStale 时调用方必须按「未抑制」放行。
func (c *Cache) UpstreamIPs(ip string) ([]string, error) {
	if !c.Enabled() {
		return nil, ErrDisabled
	}
	c.mu.RLock()
	snap := c.snap
	success := c.lastSuccess
	c.mu.RUnlock()

	if snap == nil {
		c.mu.RLock()
		err := c.lastErr
		c.mu.RUnlock()
		if err != nil {
			return nil, fmt.Errorf("%w: %v", ErrNotReady, err)
		}
		return nil, ErrNotReady
	}
	if ttl := c.cfg.StaleTTL; ttl > 0 && time.Since(success) > ttl {
		return nil, fmt.Errorf("%w: 最后成功时间 %s", ErrStale, success.Format(time.RFC3339))
	}
	return snap.UpstreamIPs(ip, c.cfg.MaxDepth), nil
}

// Status 供自检与运维观察
type Status struct {
	Enabled     bool
	Ready       bool
	Version     string
	FetchedAt   string
	AgeSeconds  int64
	Stale       bool
	NodeCount   int
	EdgeCount   int
	Truncated   bool
	LastError   string
	LastAttempt string
}

// Status 返回当前快照状态
func (c *Cache) Status() Status {
	if c == nil {
		return Status{}
	}
	st := Status{Enabled: c.cfg.Enabled}
	c.mu.RLock()
	defer c.mu.RUnlock()
	st.Ready = c.snap != nil
	if c.snap != nil {
		st.Version = c.snap.Version
		st.FetchedAt = c.snap.FetchedAt.Format(time.RFC3339)
		st.AgeSeconds = int64(time.Since(c.snap.FetchedAt).Seconds())
		st.NodeCount = c.snap.NodeCount
		st.EdgeCount = c.snap.EdgeCount
		st.Truncated = c.snap.Truncated
	}
	if !c.lastAttempt.IsZero() {
		st.LastAttempt = c.lastAttempt.Format(time.RFC3339)
	}
	if c.lastErr != nil {
		st.LastError = c.lastErr.Error()
	}
	if ttl := c.cfg.StaleTTL; ttl > 0 && !c.lastSuccess.IsZero() {
		st.Stale = time.Since(c.lastSuccess) > ttl
	}
	return st
}

func (c *Cache) logDegraded(err error) {
	c.mu.Lock()
	c.lastErr = err
	first := !c.degradedOn
	c.degradedOn = true
	c.mu.Unlock()
	if first {
		logx.Errorf("拓扑快照刷新失败，沿用旧快照继续降噪（若超期将自动跳过拓扑抑制），后续同类失败不再重复打印 err=%v", err)
	}
}
