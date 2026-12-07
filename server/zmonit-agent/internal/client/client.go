// Package client 探针到采集网关的 gRPC 客户端。
//
// 覆盖 FR-CE-07 注册密钥认证、FR-CE-08 心跳与周期下发、FR-CE-10/11 凭据与防重放、
// FR-CE-12 上报幂等、FR-CE-04 任务领取与回报。
//
// 设计要点：
//   - 注册是唯一需要 probe_key 的动作，凭据到手后所有调用只用短期凭据；
//   - 凭据临近过期（提前 30 秒）自动重新注册，避免长跑探针因过期集体失联；
//   - 服务端时间与本地时间的偏移记录下来，采集时刻按服务端时钟对齐，
//     否则多台探针时钟漂移会把同一时间窗的告警/指标打散。
package client

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"net"
	"os"
	"runtime"
	"sync"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
)

// credentialRefreshMargin 凭据提前刷新的余量，避免卡在过期边界上失败
const credentialRefreshMargin = 30 * time.Second

// Client 网关客户端
type Client struct {
	cfg  config.Config
	conn *grpc.ClientConn
	gw   cev1.AgentGatewayClient

	mu             sync.RWMutex
	credential     string
	expireAt       time.Time
	clockOffset    time.Duration
	heartbeatEvery time.Duration
	collectEvery   time.Duration
	pollEvery      time.Duration
}

// New 建立连接（lazy，不在此处注册）
func New(cfg config.Config) (*Client, error) {
	// 传输安全（FR-CE-10，§8.3）：生产必须双向 TLS；Plaintext=true 仅限本地开发。
	// 证书缺项时直接失败而不是退回明文，避免「配错了照样能跑」。
	transport := insecure.NewCredentials()
	if !cfg.Plaintext {
		creds, err := cfg.TLSFiles().ClientCredentials()
		if err != nil {
			return nil, fmt.Errorf("双向 TLS 初始化失败: %w", err)
		}
		transport = creds
	}
	conn, err := grpc.NewClient(cfg.GatewayAddr, grpc.WithTransportCredentials(transport))
	if err != nil {
		return nil, fmt.Errorf("连接网关失败: %w", err)
	}
	return &Client{
		cfg:            cfg,
		conn:           conn,
		gw:             cev1.NewAgentGatewayClient(conn),
		heartbeatEvery: time.Duration(cfg.HeartbeatIntervalSec) * time.Second,
		collectEvery:   time.Duration(cfg.CollectIntervalSec) * time.Second,
		pollEvery:      time.Duration(cfg.TaskPollIntervalSec) * time.Second,
	}, nil
}

// Close 释放连接
func (c *Client) Close() error {
	if c.conn == nil {
		return nil
	}
	return c.conn.Close()
}

// Now 以服务端时钟为基准的当前时间（UTC）
func (c *Client) Now() time.Time {
	c.mu.RLock()
	off := c.clockOffset
	c.mu.RUnlock()
	return time.Now().UTC().Add(off)
}

// HeartbeatEvery 心跳周期（服务端可动态调整）
func (c *Client) HeartbeatEvery() time.Duration {
	c.mu.RLock()
	defer c.mu.RUnlock()
	return c.heartbeatEvery
}

// CollectEvery 采集周期
func (c *Client) CollectEvery() time.Duration {
	c.mu.RLock()
	defer c.mu.RUnlock()
	return c.collectEvery
}

// PollEvery 任务轮询周期
func (c *Client) PollEvery() time.Duration {
	c.mu.RLock()
	defer c.mu.RUnlock()
	return c.pollEvery
}

// Register 注册并领取短期凭据（FR-CE-07）。
func (c *Client) Register(ctx context.Context) error {
	nonce, err := newNonce()
	if err != nil {
		return fmt.Errorf("生成 nonce 失败: %w", err)
	}
	host, _ := os.Hostname()
	local := time.Now().UTC()

	callCtx, cancel := c.withTimeout(ctx)
	defer cancel()
	resp, err := c.gw.Register(callCtx, &cev1.RegisterRequest{
		ProbeKey:     c.cfg.ProbeKey,
		Hostname:     host,
		Ip:           localIP(),
		Os:           runtime.GOOS,
		Arch:         runtime.GOARCH,
		AgentVersion: c.cfg.AgentVersion,
		GroupName:    c.cfg.GroupName,
		Tags:         c.cfg.Tags,
		Nonce:        nonce,
		ClientTs:     local.UnixMilli(),
		ProbeId:      c.cfg.ProbeID,
	})
	if err != nil {
		return fmt.Errorf("注册失败: %w", err)
	}

	c.mu.Lock()
	c.credential = resp.GetCredential()
	c.expireAt = time.UnixMilli(resp.GetCredentialExpireAt()).UTC()
	if resp.GetServerTs() > 0 {
		c.clockOffset = time.UnixMilli(resp.GetServerTs()).Sub(local)
	}
	if resp.GetHeartbeatIntervalSec() > 0 {
		c.heartbeatEvery = time.Duration(resp.GetHeartbeatIntervalSec()) * time.Second
	}
	if resp.GetCollectIntervalSec() > 0 {
		c.collectEvery = time.Duration(resp.GetCollectIntervalSec()) * time.Second
	}
	c.mu.Unlock()
	return nil
}

// EnsureCredential 确有需要时注册；凭据临近过期也会自动续期。
func (c *Client) EnsureCredential(ctx context.Context) error {
	c.mu.RLock()
	need := c.credential == "" || time.Now().UTC().Add(credentialRefreshMargin).After(c.expireAt)
	c.mu.RUnlock()
	if !need {
		return nil
	}
	return c.Register(ctx)
}

func (c *Client) credentialOrErr() (string, error) {
	c.mu.RLock()
	defer c.mu.RUnlock()
	if c.credential == "" {
		return "", fmt.Errorf("尚未注册，无可用凭据")
	}
	return c.credential, nil
}

// Heartbeat 心跳（FR-CE-08），并接收服务端下发的周期调整
func (c *Client) Heartbeat(ctx context.Context) error {
	if err := c.EnsureCredential(ctx); err != nil {
		return err
	}
	cred, err := c.credentialOrErr()
	if err != nil {
		return err
	}
	nonce, _ := newNonce()

	callCtx, cancel := c.withTimeout(ctx)
	defer cancel()
	resp, err := c.gw.Heartbeat(callCtx, &cev1.HeartbeatRequest{
		ProbeId:      c.cfg.ProbeID,
		Credential:   cred,
		AgentVersion: c.cfg.AgentVersion,
		ClientTs:     time.Now().UTC().UnixMilli(),
		Nonce:        nonce,
	})
	if err != nil {
		return fmt.Errorf("心跳失败: %w", err)
	}
	c.mu.Lock()
	if resp.GetHeartbeatIntervalSec() > 0 {
		c.heartbeatEvery = time.Duration(resp.GetHeartbeatIntervalSec()) * time.Second
	}
	if resp.GetCollectIntervalSec() > 0 {
		c.collectEvery = time.Duration(resp.GetCollectIntervalSec()) * time.Second
	}
	c.mu.Unlock()
	return nil
}

// PullTasks 领取任务（FR-CE-04/05）
func (c *Client) PullTasks(ctx context.Context, maxTasks int32) ([]*cev1.TaskSpec, error) {
	if err := c.EnsureCredential(ctx); err != nil {
		return nil, err
	}
	cred, err := c.credentialOrErr()
	if err != nil {
		return nil, err
	}
	nonce, _ := newNonce()

	callCtx, cancel := c.withTimeout(ctx)
	defer cancel()
	resp, err := c.gw.PullTasks(callCtx, &cev1.PullTasksRequest{
		ProbeId:    c.cfg.ProbeID,
		Credential: cred,
		MaxTasks:   maxTasks,
		Nonce:      nonce,
		ClientTs:   time.Now().UTC().UnixMilli(),
	})
	if err != nil {
		return nil, fmt.Errorf("领取任务失败: %w", err)
	}
	if resp.GetNextPollIntervalSec() > 0 {
		c.mu.Lock()
		c.pollEvery = time.Duration(resp.GetNextPollIntervalSec()) * time.Second
		c.mu.Unlock()
	}
	return resp.GetTasks(), nil
}

// AckTask 回报任务结果（FR-CE-04）
func (c *Client) AckTask(ctx context.Context, taskID string, success bool, summary, errCode string) error {
	cred, err := c.credentialOrErr()
	if err != nil {
		return err
	}
	nonce, _ := newNonce()

	callCtx, cancel := c.withTimeout(ctx)
	defer cancel()
	_, err = c.gw.AckTask(callCtx, &cev1.AckTaskRequest{
		ProbeId:       c.cfg.ProbeID,
		Credential:    cred,
		TaskId:        taskID,
		Success:       success,
		ResultSummary: summary,
		ErrorCode:     errCode,
		FinishedAt:    time.Now().UTC().UnixMilli(),
		Nonce:         nonce,
	})
	if err != nil {
		return fmt.Errorf("回报任务结果失败: %w", err)
	}
	return nil
}

// Report 采集数据上报（FR-CE-12 幂等由 dedup_key 保证）
type Report struct {
	TaskID      string
	TargetID    string
	CollectType string
	Payload     string
	DedupKey    string
	BatchID     string
	CollectedAt time.Time
	FromCache   bool
}

// Report 上报一条采集结果
func (c *Client) Report(ctx context.Context, r Report) error {
	cred, err := c.credentialOrErr()
	if err != nil {
		return err
	}
	callCtx, cancel := c.withTimeout(ctx)
	defer cancel()
	resp, err := c.gw.Report(callCtx, &cev1.ReportRequest{
		ProbeId:     c.cfg.ProbeID,
		Credential:  cred,
		TaskId:      r.TaskID,
		TargetId:    r.TargetID,
		CollectType: r.CollectType,
		Payload:     r.Payload,
		DedupKey:    r.DedupKey,
		CollectedAt: r.CollectedAt.UnixMilli(),
		FromCache:   r.FromCache,
		BatchId:     r.BatchID,
	})
	if err != nil {
		return fmt.Errorf("上报失败: %w", err)
	}
	if !resp.GetAccepted() {
		return fmt.Errorf("上报被拒: %s", resp.GetMessage())
	}
	return nil
}

// ReportEvents 探针事件上报（自愈 FR-CE-06、缓存淘汰 FR-CE-11、升级 FR-CE-09）
func (c *Client) ReportEvents(ctx context.Context, events []*cev1.AgentEvent) error {
	if len(events) == 0 {
		return nil
	}
	cred, err := c.credentialOrErr()
	if err != nil {
		return err
	}
	nonce, _ := newNonce()
	callCtx, cancel := c.withTimeout(ctx)
	defer cancel()
	_, err = c.gw.ReportEvents(callCtx, &cev1.ReportEventsRequest{
		ProbeId:    c.cfg.ProbeID,
		Credential: cred,
		Events:     events,
		Nonce:      nonce,
	})
	if err != nil {
		return fmt.Errorf("事件上报失败: %w", err)
	}
	return nil
}

func (c *Client) withTimeout(ctx context.Context) (context.Context, context.CancelFunc) {
	return context.WithTimeout(ctx, time.Duration(c.cfg.RequestTimeoutMs)*time.Millisecond)
}

func newNonce() (string, error) {
	buf := make([]byte, 16)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

// localIP 取本机可用于资产比对的 IPv4（ASM-014 按 IP 关联）。
//
// 排除两类地址，否则会与台账错误关联（一台机器被认成另一台）：
//   - 回环：所有机器都相同，必然错配；
//   - 链路本地 169.254.0.0/16：拿不到 DHCP 时的临时地址，重启即变，
//     且同一网段内可能重复出现，作为资产标识不可信。
//
// 与 collector.localIPv4 保持同一口径：注册上报的 IP 与拓扑发现上报的 IP 必须一致，
// 否则会出现「探针按 A 关联、发现按 B 关联」的双份记录。
func localIP() string {
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return ""
	}
	for _, a := range addrs {
		ipNet, ok := a.(*net.IPNet)
		if !ok || ipNet.IP.IsLoopback() {
			continue
		}
		v4 := ipNet.IP.To4()
		if v4 == nil {
			continue
		}
		if v4.IsLinkLocalUnicast() {
			continue
		}
		return v4.String()
	}
	return ""
}
