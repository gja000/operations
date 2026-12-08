// Package nacos 把采集网关注册到 Nacos，供 APISIX / 其他服务按服务名寻址（CHK-STK-01）。
//
// 边界（AGENTS.md §0.9）：
//   - 只做「注册 + 心跳 + 注销」三件事，不做配置中心；
//   - 不提供第二套服务发现：网关调用下游仍用配置文件里的 gRPC 地址；
//   - 不引入第三方注册插件，走 Nacos OpenAPI（HTTP），避免为一个注册动作多一个基线外依赖。
//
// 为什么用 OpenAPI 而不是 go-zero 的 nacos 注册插件：
//   DEC-001 只要求「服务注册发现用 Nacos」，没要求用某个 SDK；用 OpenAPI 能让仓库零新增依赖，
//   也便于用 httptest 覆盖注册/心跳/注销三个动作。
//
// 三条硬约束：
//  1. ASM-001（部署形态）与 ASM-012（注册地址跨机可达性）未确认前，Enabled 默认 false；
//  2. 注册失败不阻塞网关启动（探针经配置地址直连），但必须 ERROR 留痕，不许静默；
//  3. 注册 IP 取本机出口地址，不开放手工覆盖——手工改 IP 掩盖网络问题属禁止行为。
package nacos

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/zeromicro/go-zero/core/logx"
)

// Config 注册参数，全部来自配置文件，禁止在代码里写死地址与周期。
type Config struct {
	Enabled         bool   `json:",default=false"`                    // 总开关，默认关闭（ASM-012 未确认）
	Addr            string `json:",env=NACOS_ADDR,default=127.0.0.1:8848"` // Nacos HTTP 地址
	NamespaceID     string `json:",env=NACOS_NAMESPACE,optional"`     // 按环境隔离命名空间（§0.10）
	Group           string `json:",default=DEFAULT_GROUP"`            // 分组
	ServiceName     string `json:",default=zmonit-gateway"`           // 注册的服务名
	Cluster         string `json:",default=DEFAULT"`                  // 集群名
	Username        string `json:",env=NACOS_USERNAME,optional"`      // 开启鉴权时注入
	Password        string `json:",env=NACOS_PASSWORD,optional"`
	BeatIntervalSec int    `json:",default=5"`   // 心跳周期，须明显小于 Nacos 实例过期时间
	TimeoutMs       int    `json:",default=3000"` // 单次 HTTP 超时
}

// Validate 启动强校验：启用时必须把地址与服务名配全，禁止用默认值蒙混。
func (c Config) Validate() error {
	if !c.Enabled {
		return nil
	}
	if strings.TrimSpace(c.Addr) == "" {
		return errors.New("config: Nacos.Enabled=true 时 Nacos.Addr 不可为空")
	}
	if strings.TrimSpace(c.ServiceName) == "" {
		return errors.New("config: Nacos.Enabled=true 时 Nacos.ServiceName 不可为空")
	}
	if c.BeatIntervalSec <= 0 {
		return errors.New("config: Nacos.BeatIntervalSec 必须为正数")
	}
	return nil
}

// Registrar 一个网关实例的注册生命周期。
type Registrar struct {
	cfg     Config
	port    int
	ip      string
	http    *http.Client
	baseURL string

	mu     sync.Mutex
	beat   time.Duration
	cancel context.CancelFunc
	done   chan struct{}
}

// New 构造注册器；port 取自网关实际 gRPC 监听端口（不要另配一份，避免两处不一致）。
func New(cfg Config, port int) (*Registrar, error) {
	if err := cfg.Validate(); err != nil {
		return nil, err
	}
	if !cfg.Enabled {
		// 未启用时不探本机 IP、不建连接：注册是可选能力，不能让它影响未启用环境的启动
		return &Registrar{cfg: cfg, done: make(chan struct{})}, nil
	}
	if port <= 0 || port > 65535 {
		return nil, fmt.Errorf("config: 注册端口非法: %d", port)
	}
	addr := strings.TrimSpace(cfg.Addr)
	if !strings.HasPrefix(addr, "http://") && !strings.HasPrefix(addr, "https://") {
		addr = "http://" + addr
	}
	ip := localIP()
	if ip == "" {
		return nil, errors.New("config: 无法确定本机出口 IP，拒绝注册（不得注册 0.0.0.0 或 loopback）")
	}
	timeout := time.Duration(cfg.TimeoutMs) * time.Millisecond
	if timeout <= 0 {
		timeout = 3 * time.Second
	}
	return &Registrar{
		cfg:     cfg,
		port:    port,
		ip:      ip,
		http:    &http.Client{Timeout: timeout},
		baseURL: strings.TrimRight(addr, "/"),
		beat:    time.Duration(cfg.BeatIntervalSec) * time.Second,
		done:    make(chan struct{}),
	}, nil
}

// IP 注册使用的 IP（便于启动日志与取证核对）。
func (r *Registrar) IP() string { return r.ip }

// Start 注册并启动心跳协程。注册失败直接返回错误，由调用方决定「降级继续」还是「终止」。
func (r *Registrar) Start(ctx context.Context) error {
	if !r.cfg.Enabled {
		return nil
	}
	if err := r.register(); err != nil {
		return fmt.Errorf("nacos 注册失败: %w", err)
	}
	childCtx, cancel := context.WithCancel(ctx)
	r.mu.Lock()
	r.cancel = cancel
	r.mu.Unlock()
	go r.heartbeatLoop(childCtx)
	logx.Infof("nacos 注册成功 service=%s ip=%s port=%d namespace=%s",
		r.cfg.ServiceName, r.ip, r.port, r.cfg.NamespaceID)
	return nil
}

// Stop 注销实例并停心跳。注销失败只告警：实例在 Nacos 侧过期后自然消失。
func (r *Registrar) Stop() {
	r.mu.Lock()
	cancel := r.cancel
	beat := r.beat
	r.mu.Unlock()
	if cancel == nil {
		return
	}
	close(r.done)
	cancel()
	// 心跳周期内 Nacos 才会判失联，主动注销可让路由立刻摘掉本实例
	if err := r.deregister(); err != nil {
		logx.Errorf("nacos 注销失败（实例将按心跳超时自动下线）: %v", err)
		return
	}
	logx.Infof("nacos 注销成功 service=%s ip=%s port=%d beat=%s", r.cfg.ServiceName, r.ip, r.port, beat)
}

func (r *Registrar) heartbeatLoop(ctx context.Context) {
	ticker := time.NewTicker(r.currentBeat())
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-r.done:
			return
		case <-ticker.C:
			interval, err := r.beatOnce()
			if err != nil {
				// 心跳失败要让运维看见：实例可能在 Nacos 侧已被摘除
				logx.Errorf("nacos 心跳失败 service=%s ip=%s port=%d: %v",
					r.cfg.ServiceName, r.ip, r.port, err)
				continue
			}
			if interval > 0 && interval != r.currentBeat() {
				// Nacos 返回的 clientBeatInterval 优先：服务端可能调过过期时间
				r.mu.Lock()
				r.beat = interval
				r.mu.Unlock()
				ticker.Reset(interval)
			}
		}
	}
}

func (r *Registrar) currentBeat() time.Duration {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.beat <= 0 {
		return 5 * time.Second
	}
	return r.beat
}

// ------------------------------------------------------------------ Nacos OpenAPI

func (r *Registrar) register() error {
	q := r.commonQuery()
	q.Set("ip", r.ip)
	q.Set("port", strconv.Itoa(r.port))
	q.Set("weight", "1")
	q.Set("enabled", "true")
	q.Set("healthy", "true")
	q.Set("ephemeral", "true") // 临时实例：网关进程消失后由心跳超时自动摘除
	_, err := r.do(http.MethodPost, "/nacos/v1/ns/instance", q, nil)
	return err
}

func (r *Registrar) deregister() error {
	q := r.commonQuery()
	q.Set("ip", r.ip)
	q.Set("port", strconv.Itoa(r.port))
	q.Set("ephemeral", "true")
	_, err := r.do(http.MethodDelete, "/nacos/v1/ns/instance", q, nil)
	return err
}

// beatOnce 上报一次心跳，返回服务端下发的间隔（0 表示沿用当前值）。
func (r *Registrar) beatOnce() (time.Duration, error) {
	q := r.commonQuery()
	q.Set("ephemeral", "true")
	body, err := json.Marshal(map[string]any{
		"beat": map[string]any{
			"serviceName": r.cfg.ServiceName,
			"ip":          r.ip,
			"port":        r.port,
			"cluster":     r.cfg.Cluster,
			"weight":      1,
			"metadata":    map[string]string{"protocol": "grpc"},
			"scheduled":   false,
			"healthy":     true,
		},
	})
	if err != nil {
		return 0, err
	}
	raw, err := r.do(http.MethodPut, "/nacos/v1/ns/instance/beat", q, body)
	if err != nil {
		return 0, err
	}
	var resp struct {
		ClientBeatInterval int64 `json:"clientBeatInterval"`
	}
	if err := json.Unmarshal(raw, &resp); err == nil && resp.ClientBeatInterval > 0 {
		return time.Duration(resp.ClientBeatInterval) * time.Millisecond, nil
	}
	return 0, nil
}

func (r *Registrar) commonQuery() url.Values {
	q := url.Values{}
	q.Set("serviceName", r.cfg.ServiceName)
	q.Set("groupName", r.cfg.Group)
	q.Set("clusterName", r.cfg.Cluster)
	if r.cfg.NamespaceID != "" {
		q.Set("namespaceId", r.cfg.NamespaceID)
	}
	if r.cfg.Username != "" && r.cfg.Password != "" {
		q.Set("username", r.cfg.Username)
		q.Set("password", r.cfg.Password)
	}
	return q
}

func (r *Registrar) do(method, path string, q url.Values, body []byte) ([]byte, error) {
	u := r.baseURL + path + "?" + q.Encode()
	var reader io.Reader
	if body != nil {
		reader = bytes.NewReader(body)
	}
	req, err := http.NewRequest(method, u, reader)
	if err != nil {
		return nil, err
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := r.http.Do(req)
	if err != nil {
		return nil, err
	}
	defer func() { _ = resp.Body.Close() }()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 64*1024))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode >= 300 {
		return nil, fmt.Errorf("%s %s 返回 %d: %s", method, path, resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	return raw, nil
}

// localIP 取本机出口地址：优先「连出去看到的本地地址」，失败再退化为第一块非回环网卡。
func localIP() string {
	if conn, err := net.Dial("udp", "8.8.8.8:80"); err == nil {
		defer func() { _ = conn.Close() }()
		if addr, ok := conn.LocalAddr().(*net.UDPAddr); ok && addr.IP != nil && !addr.IP.IsLoopback() {
			return addr.IP.String()
		}
	}
	ifaces, err := net.Interfaces()
	if err != nil {
		return ""
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			if ipnet, ok := a.(*net.IPNet); ok && ipnet.IP.To4() != nil && !ipnet.IP.IsLoopback() {
				return ipnet.IP.String()
			}
		}
	}
	return ""
}
