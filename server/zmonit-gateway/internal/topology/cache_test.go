package topology

import (
	"sort"
	"testing"
	"time"

	cmdbv1 "github.com/gja000/operations/api/cmdb/v1"
)

// relations 模拟网关侧的关系类型白名单（CONNECTS_TO 故意不参与）
func relations() map[string]bool {
	return map[string]bool{"DEPENDS_ON": true, "RUNS_ON": true}
}

func node(id uint64, ip string) *cmdbv1.TopologyNode {
	return &cmdbv1.TopologyNode{CiId: id, CiNo: "CI-" + ip, Ip: ip, CiType: "HOST", Status: "RUNNING"}
}

func edge(from, to uint64, rt string) *cmdbv1.TopologyEdge {
	return &cmdbv1.TopologyEdge{FromCiId: from, ToCiId: to, RelationType: rt}
}

func TestUpstreamIPsFollowsDependencyDirection(t *testing.T) {
	// 1 依赖 2，2 运行在 3 上：故障沿 3 → 2 → 1 传播，故 1 的上游是 {2, 3}
	snap := buildSnapshot("v1", time.Now().UTC(), false,
		[]*cmdbv1.TopologyNode{node(1, "10.0.0.1"), node(2, "10.0.0.2"), node(3, "10.0.0.3")},
		[]*cmdbv1.TopologyEdge{edge(1, 2, "DEPENDS_ON"), edge(2, 3, "RUNS_ON")},
		relations())

	got := snap.UpstreamIPs("10.0.0.1", 5)
	sort.Strings(got)
	want := []string{"10.0.0.2", "10.0.0.3"}
	if len(got) != len(want) {
		t.Fatalf("上游集合不符：got=%v want=%v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("上游集合不符：got=%v want=%v", got, want)
		}
	}

	// 方向不可逆：最深的上游 3 没有自己的上游
	if ups := snap.UpstreamIPs("10.0.0.3", 5); len(ups) != 0 {
		t.Fatalf("上游资产不应有上游：got=%v", ups)
	}
}

func TestUpstreamIPsSkipsNonWhitelistedRelation(t *testing.T) {
	// CONNECTS_TO 双向，不参与抑制；只有白名单内关系才能形成上游
	snap := buildSnapshot("v1", time.Now().UTC(), false,
		[]*cmdbv1.TopologyNode{node(1, "10.0.0.1"), node(2, "10.0.0.2")},
		[]*cmdbv1.TopologyEdge{edge(1, 2, "CONNECTS_TO")},
		relations())

	if ups := snap.UpstreamIPs("10.0.0.1", 5); len(ups) != 0 {
		t.Fatalf("CONNECTS_TO 不应产生上游：got=%v", ups)
	}
}

func TestUpstreamIPsStopsOnCycle(t *testing.T) {
	// 拓扑可能存在环（探针自动发现），闭包计算必须终止而不是死循环
	snap := buildSnapshot("v1", time.Now().UTC(), false,
		[]*cmdbv1.TopologyNode{node(1, "10.0.0.1"), node(2, "10.0.0.2")},
		[]*cmdbv1.TopologyEdge{edge(1, 2, "DEPENDS_ON"), edge(2, 1, "DEPENDS_ON")},
		relations())

	done := make(chan []string, 1)
	go func() { done <- snap.UpstreamIPs("10.0.0.1", 10) }()
	select {
	case got := <-done:
		if len(got) != 1 || got[0] != "10.0.0.2" {
			t.Fatalf("成环时应只返回对端一次：got=%v", got)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("成环时闭包计算未终止")
	}
}

func TestUpstreamIPsHonoursMaxDepth(t *testing.T) {
	// 1→2→3，深度 1 只取一跳，避免深层拓扑放大出无关注释
	snap := buildSnapshot("v1", time.Now().UTC(), false,
		[]*cmdbv1.TopologyNode{node(1, "10.0.0.1"), node(2, "10.0.0.2"), node(3, "10.0.0.3")},
		[]*cmdbv1.TopologyEdge{edge(1, 2, "DEPENDS_ON"), edge(2, 3, "DEPENDS_ON")},
		relations())

	got := snap.UpstreamIPs("10.0.0.1", 1)
	if len(got) != 1 || got[0] != "10.0.0.2" {
		t.Fatalf("maxDepth=1 应只返回一跳：got=%v", got)
	}
}

func TestUpstreamIPsUnknownIP(t *testing.T) {
	// 台账未登记的 IP 不做任何归属推断，返回空（禁止按网段/主机名猜测）
	snap := buildSnapshot("v1", time.Now().UTC(), false,
		[]*cmdbv1.TopologyNode{node(1, "10.0.0.1")}, nil, relations())

	if ups := snap.UpstreamIPs("192.168.99.99", 5); len(ups) != 0 {
		t.Fatalf("未登记 IP 不应有上游：got=%v", ups)
	}
	if ups := snap.UpstreamIPs("", 5); len(ups) != 0 {
		t.Fatalf("空 IP 不应有上游：got=%v", ups)
	}
}

func TestConfigValidation(t *testing.T) {
	// 启用但缺 Endpoint 必须失败，不允许静默降级
	if _, err := New(Config{Enabled: true, Plaintext: true}); err == nil {
		t.Fatal("启用拓扑抑制但 Endpoint 为空时应返回错误")
	}
	// 关闭明文但证书未就绪必须失败，不允许降级为明文
	if _, err := New(Config{Enabled: true, Endpoint: "127.0.0.1:9091", Plaintext: false}); err == nil {
		t.Fatal("Plaintext=false 且证书未实现时应返回错误")
	}
	// 未启用时允许构造，方法返回 ErrDisabled
	c, err := New(Config{Enabled: false})
	if err != nil {
		t.Fatalf("未启用时构造不应失败: %v", err)
	}
	if _, e := c.UpstreamIPs("10.0.0.1"); e != ErrDisabled {
		t.Fatalf("未启用时应返回 ErrDisabled，实际 %v", e)
	}
}
