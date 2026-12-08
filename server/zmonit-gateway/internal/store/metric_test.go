package store

import "testing"

// TestMetricScopeCondUnrestricted 不受限时不产生额外条件。
func TestMetricScopeCondUnrestricted(t *testing.T) {
	cond, args := metricScopeCond(MetricScope{Restricted: false}, "source_ip")
	if cond != "" || len(args) != 0 {
		t.Fatalf("不受限时不应产生条件，got cond=%q args=%v", cond, args)
	}
}

// TestMetricScopeCondEmptyWhitelist 受限但白名单为空必须返回 1=0。
//
// 这是 IR-10 的核心防线：无可见资产时若退化为「不过滤」，
// 等于把全部主机的指标暴露给该账号。
func TestMetricScopeCondEmptyWhitelist(t *testing.T) {
	cond, args := metricScopeCond(MetricScope{Restricted: true}, "source_ip")
	if cond != "1 = 0" {
		t.Fatalf("受限且白名单为空时应返回 1 = 0，实际 %q", cond)
	}
	if len(args) != 0 {
		t.Fatalf("1=0 不应带参数，实际 %v", args)
	}
}

// TestMetricScopeCondWithIPs 受限且白名单非空时按占位符绑定，值不得拼进 SQL。
func TestMetricScopeCondWithIPs(t *testing.T) {
	cond, args := metricScopeCond(MetricScope{Restricted: true, IPs: []string{"10.0.0.1", "10.0.0.2"}}, "source_ip")
	want := "source_ip IN (?,?)"
	if cond != want {
		t.Fatalf("条件不符 got=%q want=%q", cond, want)
	}
	if len(args) != 2 || args[0] != "10.0.0.1" || args[1] != "10.0.0.2" {
		t.Fatalf("参数不符 got=%v", args)
	}
}
