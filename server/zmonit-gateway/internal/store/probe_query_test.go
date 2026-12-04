package store

import (
	"strings"
	"testing"
)

// TestBuildProbeWhereScope 覆盖数据可见范围的三条关键语义（IR-10）：
// 不受限、受限但白名单为空（必须返回空集）、受限且非空（必须参数化 IN）。
func TestBuildProbeWhereScope(t *testing.T) {
	cases := []struct {
		name        string
		filter      ProbeFilter
		wantWhere   []string
		wantArgLen  int
		notWantCond string
	}{
		{
			name:       "不受限时不产生任何条件",
			filter:     ProbeFilter{Status: -1},
			wantWhere:  nil,
			wantArgLen: 0,
		},
		{
			name:       "受限且白名单为空必须返回空集",
			filter:     ProbeFilter{Status: -1, ScopeRestricted: true},
			wantWhere:  []string{"WHERE", "1 = 0"},
			wantArgLen: 0,
		},
		{
			name:       "受限且白名单非空按 IN 参数化",
			filter:     ProbeFilter{Status: -1, ScopeRestricted: true, ScopeIPs: []string{"10.0.0.1", "10.0.0.2"}},
			wantWhere:  []string{"WHERE", "ip IN (?,?)"},
			wantArgLen: 2,
		},
		{
			name: "范围条件与关键字条件以 AND 组合",
			filter: ProbeFilter{
				Status:          -1,
				Keyword:         "host",
				ScopeRestricted: true,
				ScopeIPs:        []string{"10.0.0.1"},
			},
			wantWhere:  []string{"ip IN (?)", "hostname LIKE ?", "AND"},
			wantArgLen: 4, // 1 个 IP + 3 个 LIKE 模式
		},
		{
			name:       "受限时白名单中的 IP 必须走占位符而非拼接",
			filter:     ProbeFilter{Status: -1, ScopeRestricted: true, ScopeIPs: []string{"10.0.0.1"}},
			wantWhere:  []string{"?"},
			wantArgLen: 1,
			// 值不得出现在 SQL 文本中，避免注入
			notWantCond: "10.0.0.1",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			where, args := buildProbeWhere(tc.filter)
			for _, frag := range tc.wantWhere {
				if !strings.Contains(where, frag) {
					t.Fatalf("条件缺少片段 %q，实际=%q", frag, where)
				}
			}
			if len(args) != tc.wantArgLen {
				t.Fatalf("参数个数期望 %d，实际 %d（%v）", tc.wantArgLen, len(args), args)
			}
			if tc.notWantCond != "" && strings.Contains(where, tc.notWantCond) {
				t.Fatalf("SQL 文本中不应出现字面值 %q：%q", tc.notWantCond, where)
			}
		})
	}
}

// TestBuildProbeWhereStatusDefault 确认零值 Status 会被当作"仅离线"，
// 因此统计入口必须显式传 -1（ProbeQuery.Stats 已这样做），避免卡片口径漂移。
func TestBuildProbeWhereStatusDefault(t *testing.T) {
	where, args := buildProbeWhere(ProbeFilter{Status: 0})
	if !strings.Contains(where, "status = ?") || len(args) != 1 {
		t.Fatalf("零值 Status 应生成 status = 0 条件，实际 where=%q args=%v", where, args)
	}
	if v, ok := args[0].(int32); !ok || v != 0 {
		t.Fatalf("status 参数应为 int32(0)，实际 %T(%v)", args[0], args[0])
	}
}

// TestProbePlaceholders 占位符生成不得出现尾逗号
func TestProbePlaceholders(t *testing.T) {
	if got := probePlaceholders(1); got != "?" {
		t.Fatalf("1 个占位符期望 ?, 实际 %q", got)
	}
	if got := probePlaceholders(3); got != "?,?,?" {
		t.Fatalf("3 个占位符期望 ?,?,?, 实际 %q", got)
	}
}
