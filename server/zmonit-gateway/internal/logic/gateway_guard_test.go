package logic

import (
	"context"
	"testing"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// 这些闸门都在访问存储之前完成，因此用 nil store 即可验证——
// 目的是钉住「不合格请求一律进不到落库环节」，而不是依赖数据库状态。

func guardGateway() *Gateway {
	return NewGateway(config.Config{
		ProbeKeyPepper:        "pepper",
		HeartbeatIntervalSec:  30,
		CollectIntervalSec:    60,
		CredentialTTLSec:      3600,
		TaskMaxAttemptDefault: 3,
	}, nil, nil)
}

func assertCode(t *testing.T, err error, want codes.Code, scene string) {
	t.Helper()
	if err == nil {
		t.Fatalf("%s：应被拒绝，实际放行", scene)
	}
	st, ok := status.FromError(err)
	if !ok {
		t.Fatalf("%s：应返回 gRPC 状态错误，实际 %v", scene, err)
	}
	if st.Code() != want {
		t.Errorf("%s：期望 %s，实际 %s（%s）", scene, want, st.Code(), st.Message())
	}
}

// 注册缺字段必须拒绝（FR-CE-07）：空 probe_id / 空密钥 / 空 nonce 一律进不到落库
func TestRegisterRejectsIncompleteRequest(t *testing.T) {
	g := guardGateway()
	cases := []struct {
		name string
		req  *cev1.RegisterRequest
	}{
		{"缺 probe_id", &cev1.RegisterRequest{ProbeKey: "0123456789abcdef", Nonce: "n1"}},
		{"缺 probe_key", &cev1.RegisterRequest{ProbeId: "p1", Nonce: "n1"}},
		{"缺 nonce", &cev1.RegisterRequest{ProbeId: "p1", ProbeKey: "0123456789abcdef"}},
	}
	for _, c := range cases {
		_, err := g.Register(context.Background(), c.req)
		assertCode(t, err, codes.InvalidArgument, c.name)
	}
}

// 密钥过短直接拒绝：弱密钥等于没有认证
func TestRegisterRejectsShortKey(t *testing.T) {
	g := guardGateway()
	_, err := g.Register(context.Background(), &cev1.RegisterRequest{
		ProbeId: "p1", ProbeKey: "short", Nonce: "n-short",
	})
	assertCode(t, err, codes.InvalidArgument, "短密钥")
}

// 缺凭据的心跳/上报必须拒绝，不能靠「探针自己老实」保证身份
func TestHeartbeatAndReportRequireCredential(t *testing.T) {
	g := guardGateway()
	_, err := g.Heartbeat(context.Background(), &cev1.HeartbeatRequest{ProbeId: "p1"})
	assertCode(t, err, codes.InvalidArgument, "心跳缺凭据")

	_, err = g.Report(context.Background(), &cev1.ReportRequest{ProbeId: "p1"})
	assertCode(t, err, codes.InvalidArgument, "上报缺凭据")

	_, err = g.PullTasks(context.Background(), &cev1.PullTasksRequest{ProbeId: "p1"})
	assertCode(t, err, codes.InvalidArgument, "领取任务缺凭据")
}

// 任务类型白名单：未知类型不许进通道（FR-CE-04）
func TestDispatchRejectsUnknownTaskType(t *testing.T) {
	g := guardGateway()
	_, err := g.DispatchTask(context.Background(), &cev1.CreateTaskRequest{
		TaskId: "t1", ProbeId: "p1", TaskType: "REBOOT_HOST",
	})
	assertCode(t, err, codes.InvalidArgument, "未知任务类型")
}

// SCRIPT 无审批号一律拒发（IR-04 兜底）：审批判定在 Java，但网关不能当没看见
func TestDispatchRejectsScriptWithoutApproval(t *testing.T) {
	g := guardGateway()
	_, err := g.DispatchTask(context.Background(), &cev1.CreateTaskRequest{
		TaskId: "t2", ProbeId: "p1", TaskType: "SCRIPT",
		ParamsJson: `{"script_id":1,"content":"rm -rf /"}`,
	})
	assertCode(t, err, codes.FailedPrecondition, "脚本缺审批号")

	// 带审批号能通过闸门这一正路，由 E2E 的脚本下发链路覆盖
	// （本用例用 nil store，闸门之后必然会因取不到存储而失败，故不在此断言）
}

// 任务标识缺失必须拒绝（§0.8「无任务标识不入库」）
func TestDispatchRejectsMissingIdentity(t *testing.T) {
	g := guardGateway()
	_, err := g.DispatchTask(context.Background(), &cev1.CreateTaskRequest{ProbeId: "p1", TaskType: "COLLECT"})
	assertCode(t, err, codes.InvalidArgument, "缺 task_id")

	_, err = g.DispatchTask(context.Background(), &cev1.CreateTaskRequest{TaskId: "t4", TaskType: "COLLECT"})
	assertCode(t, err, codes.InvalidArgument, "缺 probe_id")
}
