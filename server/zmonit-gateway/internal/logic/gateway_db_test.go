package logic

import (
	"context"
	"database/sql"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"

	_ "github.com/go-sql-driver/mysql"
	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"google.golang.org/grpc/codes"
)

// 这些用例要真实 MySQL（注册 nonce 唯一键、凭据过期、任务批次过滤都是 SQL 语义，
// 用桩替身测不出行为）。未设置 DSN 时跳过，避免 CI 无库环境失败。
//
//	ZMONIT_TEST_DSN="root:root@tcp(127.0.0.1:3306)/operations?parseTime=true" go test ./server/zmonit-gateway/internal/logic/
const itPepper = "it-pepper"

func dbEnv(t *testing.T) (*store.Store, string) {
	t.Helper()
	dsn := os.Getenv("ZMONIT_TEST_DSN")
	if dsn == "" {
		t.Skip("未设置 ZMONIT_TEST_DSN，跳过需要 MySQL 的集成用例")
	}
	st, err := store.New(dsn)
	if err != nil {
		t.Fatalf("连接数据库失败: %v", err)
	}
	raw, err := sql.Open("mysql", dsn)
	if err != nil {
		_ = st.Close()
		t.Fatalf("打开清理连接失败: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := st.Ping(ctx); err != nil {
		_ = raw.Close()
		_ = st.Close()
		t.Skipf("MySQL 不可用，跳过集成用例: %v", err)
	}

	// 用例自建探针，跑完按前缀清掉，不给开发库留垃圾
	probeID := "probe-it-" + strconv.FormatInt(time.Now().UnixNano(), 10)
	t.Cleanup(func() {
		// 用「精确 + 包含本次唯一后缀」两种条件：未授权探针用例会派生别的 probe_id
		like := "%" + probeID + "%"
		for _, q := range []string{
			"DELETE FROM ce_probe_nonce WHERE probe_id = ? OR probe_id LIKE ?",
			"DELETE FROM ce_probe_credential WHERE probe_id = ? OR probe_id LIKE ?",
			"DELETE FROM ce_task WHERE probe_id = ? OR probe_id LIKE ?",
			"DELETE FROM ce_probe WHERE probe_id = ? OR probe_id LIKE ?",
		} {
			_, _ = raw.Exec(q, probeID, like)
		}
		_ = raw.Close()
		_ = st.Close()
	})
	return st, probeID
}

func itConfig(probeID, key string) config.Config {
	return config.Config{
		ProbeKeyPepper:         itPepper,
		HeartbeatIntervalSec:   30,
		CollectIntervalSec:     60,
		OfflineThresholdSec:    90,
		OfflineScanIntervalSec: 15,
		CredentialTTLSec:       3600,
		TaskMaxAttemptDefault:  3,
		AuthorizedProbes:       map[string]string{probeID: hashSecret(itPepper, key)},
	}
}

// 注册链路：白名单 + 密钥摘要 + nonce 唯一（FR-CE-07 / FR-CE-11）
func TestRegisterEnforcesKeyAndNonce(t *testing.T) {
	st, probeID := dbEnv(t)
	key := "0123456789abcdef0123456789abcdef"
	g := NewGateway(itConfig(probeID, key), st, nil)
	ctx := context.Background()

	resp, err := g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: probeID, ProbeKey: key, Nonce: "nonce-a-" + probeID,
		Hostname: "it-host", Ip: "10.0.0.9", Os: "windows", GroupName: "it-group",
		Tags: map[string]string{"env": "it"},
	})
	if err != nil {
		t.Fatalf("白名单探针首次注册应成功: %v", err)
	}
	if resp.GetCredential() == "" {
		t.Fatal("注册必须下发短期凭据")
	}
	if resp.GetHeartbeatIntervalSec() != 30 || resp.GetCollectIntervalSec() != 60 {
		t.Errorf("注册应答应下发心跳/采集周期: hb=%d collect=%d",
			resp.GetHeartbeatIntervalSec(), resp.GetCollectIntervalSec())
	}
	if resp.GetCredentialExpireAt() <= time.Now().UnixMilli() {
		t.Error("凭据有效期必须晚于当前时间")
	}

	// 库内不得出现明文密钥：只存摘要；同时核对分组与标签已纳管（FR-CE-09）
	if p, err := st.GetProbe(ctx, probeID); err != nil {
		t.Fatalf("读取探针失败: %v", err)
	} else {
		if p.ProbeKeyHash == key {
			t.Fatal("ce_probe 中存了明文 probe_key，违反 FR-CE-07")
		}
		if p.GroupName != "it-group" {
			t.Errorf("注册上报的分组应落库（分组纳管），实际 %q", p.GroupName)
		}
		if !strings.Contains(p.TagsJSON, "env") {
			t.Errorf("注册上报的标签应落库，实际 %q", p.TagsJSON)
		}
	}

	// 同一 nonce 再来一次 → 判重放
	_, err = g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: probeID, ProbeKey: key, Nonce: "nonce-a-" + probeID,
	})
	assertCode(t, err, codes.PermissionDenied, "nonce 重放")

	// 新 nonce + 错误密钥 → 密钥校验失败
	_, err = g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: probeID, ProbeKey: "ffffffffffffffffffffffffffffffff", Nonce: "nonce-b-" + probeID,
	})
	assertCode(t, err, codes.Unauthenticated, "密钥错误")

	// 未登记的探针即使密钥对得上也不许注册（禁止匿名/自注册）
	_, err = g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: "probe-it-unknown-" + probeID, ProbeKey: key, Nonce: "nonce-c-" + probeID,
	})
	assertCode(t, err, codes.Unauthenticated, "未授权探针")

	// 已建档探针用新 nonce 重新注册 → 走刷新分支，换发新凭据
	resp2, err := g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: probeID, ProbeKey: key, Nonce: "nonce-d-" + probeID, Hostname: "it-host-2",
	})
	if err != nil {
		t.Fatalf("已建档探针重新注册应成功: %v", err)
	}
	if resp2.GetCredential() == resp.GetCredential() {
		t.Error("重新注册应换发新凭据，复用旧凭据会扩大泄露窗口")
	}
}

// 心跳凭据必须与 probe_id 绑定（FR-CE-08 / 凭据挪用防护）
func TestHeartbeatBindsCredentialToProbe(t *testing.T) {
	st, probeID := dbEnv(t)
	key := "0123456789abcdef0123456789abcdef"
	g := NewGateway(itConfig(probeID, key), st, nil)
	ctx := context.Background()

	resp, err := g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: probeID, ProbeKey: key, Nonce: "nonce-hb-" + probeID,
	})
	if err != nil {
		t.Fatalf("注册失败: %v", err)
	}

	hb, err := g.Heartbeat(ctx, &cev1.HeartbeatRequest{
		ProbeId: probeID, Credential: resp.GetCredential(), AgentVersion: "1.0.0",
	})
	if err != nil {
		t.Fatalf("有效凭据心跳应被接受: %v", err)
	}
	if !hb.GetAccepted() || hb.GetHeartbeatIntervalSec() != 30 {
		t.Errorf("心跳应答应接受并下发周期，实际 accepted=%v interval=%d",
			hb.GetAccepted(), hb.GetHeartbeatIntervalSec())
	}

	_, err = g.Heartbeat(ctx, &cev1.HeartbeatRequest{ProbeId: probeID, Credential: "not-a-credential"})
	assertCode(t, err, codes.Unauthenticated, "无效凭据")

	// 拿 A 的凭据冒充 B：即便凭据本身有效也必须拒
	_, err = g.Heartbeat(ctx, &cev1.HeartbeatRequest{ProbeId: "probe-it-other-" + probeID,
		Credential: resp.GetCredential()})
	assertCode(t, err, codes.PermissionDenied, "凭据挪用")
}

// 批次标记与幂等（FR-CE-05）：同批次可整批回溯，重复下发不产生第二条任务
func TestDispatchTaskCarriesBatchAndIsIdempotent(t *testing.T) {
	st, probeID := dbEnv(t)
	key := "0123456789abcdef0123456789abcdef"
	g := NewGateway(itConfig(probeID, key), st, nil)
	ctx := context.Background()

	if _, err := g.Register(ctx, &cev1.RegisterRequest{
		ProbeId: probeID, ProbeKey: key, Nonce: "nonce-batch-" + probeID,
	}); err != nil {
		t.Fatalf("注册失败: %v", err)
	}

	batch := "BATCH-IT-" + probeID
	other := batch + "-other"

	first, err := g.DispatchTask(ctx, &cev1.CreateTaskRequest{
		TaskId: batch + "-1", ProbeId: probeID, TaskType: "COLLECT", BatchId: batch,
		TargetId: "CI-1", ParamsJson: `{"items":["cpu"]}`,
	})
	if err != nil {
		t.Fatalf("下发任务失败: %v", err)
	}
	if first.GetBatchId() != batch {
		t.Errorf("任务必须带回批次标记，实际 %q", first.GetBatchId())
	}

	if _, err := g.DispatchTask(ctx, &cev1.CreateTaskRequest{
		TaskId: batch + "-2", ProbeId: probeID, TaskType: "COLLECT", BatchId: batch,
		TargetId: "CI-2", ParamsJson: `{"items":["mem"]}`,
	}); err != nil {
		t.Fatalf("同批次第二个任务下发失败: %v", err)
	}
	if _, err := g.DispatchTask(ctx, &cev1.CreateTaskRequest{
		TaskId: other + "-1", ProbeId: probeID, TaskType: "COLLECT", BatchId: other,
		TargetId: "CI-3", ParamsJson: `{"items":["disk"]}`,
	}); err != nil {
		t.Fatalf("另一批次任务下发失败: %v", err)
	}

	// 同一 task_id 重复下发：幂等，不新增任务
	again, err := g.DispatchTask(ctx, &cev1.CreateTaskRequest{
		TaskId: batch + "-1", ProbeId: probeID, TaskType: "COLLECT", BatchId: batch,
		TargetId: "CI-1", ParamsJson: `{"items":["cpu"]}`,
	})
	if err != nil {
		t.Fatalf("重复下发应幂等成功: %v", err)
	}
	if again.GetTaskId() != first.GetTaskId() {
		t.Errorf("重复下发应返回同一任务: %s vs %s", again.GetTaskId(), first.GetTaskId())
	}

	// 按批次过滤：只应取到本批次的 2 条，不能串到别的批次
	list, err := g.ListTasks(ctx, &cev1.ListTasksRequest{ProbeId: probeID, BatchId: batch, Limit: 50})
	if err != nil {
		t.Fatalf("按批次查询失败: %v", err)
	}
	if len(list.GetList()) != 2 {
		t.Fatalf("批次内应有 2 条任务，实际 %d 条: %+v", len(list.GetList()), list.GetList())
	}
	for _, task := range list.GetList() {
		if task.GetBatchId() != batch {
			t.Errorf("批次过滤串批: %s 属于 %s", task.GetTaskId(), task.GetBatchId())
		}
	}
}
