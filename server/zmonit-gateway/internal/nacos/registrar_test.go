package nacos

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

type recordedCall struct {
	method string
	path   string
	query  map[string]string
}

type recorder struct {
	mu    sync.Mutex
	calls []recordedCall
	fail  int // 非 0 时所有请求返回该状态码
	beat  int
}

func (r *recorder) add(c recordedCall) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.calls = append(r.calls, c)
	if strings.HasSuffix(c.path, "/beat") && c.method == http.MethodPut {
		r.beat++
	}
}

func (r *recorder) snapshot() ([]recordedCall, int) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]recordedCall, len(r.calls))
	copy(out, r.calls)
	return out, r.beat
}

func newServer(t *testing.T, rec *recorder) *httptest.Server {
	t.Helper()
	return httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		rec.mu.Lock()
		fail := rec.fail
		rec.mu.Unlock()
		if fail != 0 {
			w.WriteHeader(fail)
			_, _ = w.Write([]byte(`{"error":"boom"}`))
			return
		}
		q := map[string]string{}
		for k, v := range req.URL.Query() {
			if len(v) > 0 {
				q[k] = v[0]
			}
		}
		rec.add(recordedCall{method: req.Method, path: req.URL.Path, query: q})
		w.Header().Set("Content-Type", "application/json")
		if strings.HasSuffix(req.URL.Path, "/beat") {
			_, _ = w.Write([]byte(`{"clientBeatInterval":1000,"code":10200}`))
			return
		}
		_, _ = w.Write([]byte(`ok`))
	}))
}

func baseConfig(addr string) Config {
	return Config{
		Enabled:         true,
		Addr:            addr,
		Group:           "DEFAULT_GROUP",
		ServiceName:     "zmonit-gateway",
		Cluster:         "DEFAULT",
		BeatIntervalSec: 1,
		TimeoutMs:       2000,
	}
}

func TestRegistrarLifecycle(t *testing.T) {
	rec := &recorder{}
	srv := newServer(t, rec)
	defer srv.Close()

	reg, err := New(baseConfig(strings.TrimPrefix(srv.URL, "http://")), 9090)
	if err != nil {
		t.Fatalf("构造注册器失败: %v", err)
	}
	if ip := reg.IP(); ip == "" || ip == "0.0.0.0" || ip == "127.0.0.1" {
		t.Fatalf("注册 IP 非法: %q（不得注册回环或通配地址）", ip)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	if err := reg.Start(ctx); err != nil {
		t.Fatalf("注册失败: %v", err)
	}

	// 等一次心跳：Nacos 靠心跳判定实例存活，只注册不心跳等于注册后过期
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if _, beat := rec.snapshot(); beat > 0 {
			break
		}
		time.Sleep(50 * time.Millisecond)
	}

	reg.Stop()

	calls, beat := rec.snapshot()
	if beat == 0 {
		t.Fatalf("未发出心跳，实例会在 Nacos 侧过期: %+v", calls)
	}

	var registered, deregistered bool
	for _, c := range calls {
		switch {
		case c.path == "/nacos/v1/ns/instance" && c.method == http.MethodPost:
			registered = true
			if c.query["serviceName"] != "zmonit-gateway" {
				t.Errorf("服务名不对: %v", c.query)
			}
			if c.query["port"] != "9090" {
				t.Errorf("端口应取自实际监听: %v", c.query)
			}
			if c.query["ephemeral"] != "true" {
				t.Errorf("应为临时实例（进程消失后自动摘除）: %v", c.query)
			}
			if c.query["groupName"] != "DEFAULT_GROUP" {
				t.Errorf("分组不对: %v", c.query)
			}
		case c.path == "/nacos/v1/ns/instance" && c.method == http.MethodDelete:
			deregistered = true
		}
	}
	if !registered {
		t.Fatalf("没有注册调用: %+v", calls)
	}
	if !deregistered {
		t.Fatalf("没有注销调用，路由会指向已停实例: %+v", calls)
	}
}

func TestRegistrarDisabledIsNoop(t *testing.T) {
	rec := &recorder{}
	srv := newServer(t, rec)
	defer srv.Close()

	cfg := baseConfig(srv.URL)
	cfg.Enabled = false
	reg, err := New(cfg, 9090)
	if err != nil {
		t.Fatalf("未启用时应可构造: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	if err := reg.Start(ctx); err != nil {
		t.Fatalf("未启用时 Start 不应报错: %v", err)
	}
	reg.Stop()

	if calls, _ := rec.snapshot(); len(calls) != 0 {
		t.Fatalf("未启用时不得访问 Nacos: %+v", calls)
	}
}

func TestRegistrarRejectsIncompleteConfig(t *testing.T) {
	cfg := baseConfig("")
	if _, err := New(cfg, 9090); err == nil {
		t.Fatal("Addr 为空时应拒绝构造")
	}
	cfg = baseConfig("127.0.0.1:8848")
	cfg.ServiceName = ""
	if _, err := New(cfg, 9090); err == nil {
		t.Fatal("ServiceName 为空时应拒绝构造")
	}
	cfg = baseConfig("127.0.0.1:8848")
	if _, err := New(cfg, 0); err == nil {
		t.Fatal("端口非法时应拒绝构造")
	}
}

func TestRegistrarStartFailsOnServerError(t *testing.T) {
	rec := &recorder{fail: http.StatusInternalServerError}
	srv := newServer(t, rec)
	defer srv.Close()

	reg, err := New(baseConfig(srv.URL), 9090)
	if err != nil {
		t.Fatalf("构造失败: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	// 注册失败必须返回错误，让调用方打 ERROR 日志；不得静默当成成功
	if err := reg.Start(ctx); err == nil {
		t.Fatal("注册返回 500 时应报错")
	}
	reg.Stop() // 未注册成功时 Stop 不应 panic
}
