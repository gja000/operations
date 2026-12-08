// 任务通道自检工具（开发用）。
//
// 用途：验证 FR-CE-04/05/06/09 的指令下发链路，覆盖：
//  ① 建任务（COLLECT 可建，SCRIPT 按 IR-04 拒绝）
//  ② 凭据鉴权（错误凭据领取被拒）
//  ③ 领取与租约互斥（同一任务租约内不重复下发、跨探针不可见）
//  ④ 租约回收（超租约退回待执行，attempt 累加）
//  ⑤ 结果回写与幂等（终态重复回报不报错）
//  ⑥ 跨探针篡改被拒
//  ⑦ 事件上报幂等（自愈/淘汰留痕）
//
// 说明：本工具需要数据库访问——建任务与租约回收发生在网关进程内，
// 自检只能经 store 观测状态；协议调用仍走真实 gRPC，不使用任何桩数据。
//
// 用法：
//
//	$env:MYSQL_DSN='user:pass@tcp(127.0.0.1:3306)/operations?...'
//	$env:PROBE_KEY_PEPPER='<与网关一致的盐>'
//	go run ./server/zmonit-gateway/cmd/taskcheck -addr 127.0.0.1:9090
package main

import (
	"context"
	"database/sql"
	"errors"
	"flag"
	"fmt"
	"os"
	"time"

	_ "github.com/go-sql-driver/mysql"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/logic"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/status"
)

func main() {
	addr := flag.String("addr", "127.0.0.1:9090", "网关 gRPC 地址")
	dsn := flag.String("dsn", os.Getenv("MYSQL_DSN"), "MySQL DSN，缺省取环境变量 MYSQL_DSN")
	pepper := flag.String("pepper", os.Getenv("PROBE_KEY_PEPPER"), "探针密钥盐，必须与网关一致")
	flag.Parse()

	if *dsn == "" || *pepper == "" {
		fmt.Println("缺少 MYSQL_DSN 或 PROBE_KEY_PEPPER")
		os.Exit(1)
	}

	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()

	st, err := store.New(*dsn)
	if err != nil {
		fmt.Println("数据库连接失败:", err)
		os.Exit(1)
	}
	defer func() { _ = st.Close() }()

	rawDB, err := sql.Open("mysql", *dsn)
	if err != nil {
		fmt.Println("数据库直连失败:", err)
		os.Exit(1)
	}
	defer func() { _ = rawDB.Close() }()

	conn, err := grpc.NewClient(*addr, grpc.WithTransportCredentials(insecure.NewCredentials()))
	if err != nil {
		fmt.Println("连接网关失败:", err)
		os.Exit(1)
	}
	defer func() { _ = conn.Close() }()
	client := cev1.NewAgentGatewayClient(conn)

	cfg := config.Config{
		ProbeKeyPepper:        *pepper,
		TaskPollIntervalSec:   5,
		TaskPullDefault:       10,
		TaskPullMax:           50,
		TaskLeaseSec:          60,
		TaskMaxAttemptDefault: 3,
		AgentEventBatchMax:    50,
	}
	gw := logic.NewGateway(cfg, st, logic.NewMonitor(cfg, st))

	failures := 0
	check := func(name string, ok bool, detail string) {
		if ok {
			fmt.Printf("[PASS] %s — %s\n", name, detail)
			return
		}
		failures++
		fmt.Printf("[FAIL] %s — %s\n", name, detail)
	}

	const (
		probeA = "probe-taskcheck-a"
		probeB = "probe-taskcheck-b"
	)
	credA, credB, err := prepareProbes(ctx, st, *pepper, probeA, probeB)
	if err != nil {
		fmt.Println("预置探针失败:", err)
		os.Exit(1)
	}

	runTag := time.Now().UnixNano() % 1_000_000_000
	taskID := fmt.Sprintf("TC%d-COLLECT-01", runTag)

	// ① 建任务
	task, dup, err := gw.CreateTask(ctx, store.Task{
		TaskID:   taskID,
		TaskType: store.TaskTypeCollect,
		ProbeID:  probeA,
		TargetID: "10.20.3.11",
		ParamsJSON: `{"items":["cpu","mem","disk"],"interval_sec":60}`,
		BatchID:  fmt.Sprintf("B%d", runTag),
	})
	check("建 COLLECT 任务", err == nil && !dup && task.Status == store.TaskStatusPending,
		fmt.Sprintf("task_id=%s status=%d err=%v", taskID, statusOf(task), err))

	// ② SCRIPT 类型按 IR-04 拒绝：审批前置未接入前不得下发
	_, _, err = gw.CreateTask(ctx, store.Task{
		TaskID: fmt.Sprintf("TC%d-SCRIPT-01", runTag), TaskType: store.TaskTypeScript, ProbeID: probeA,
	})
	check("SCRIPT 任务被拒绝（审批前置未接入）", status.Code(err) == codes.FailedPrecondition, describe(err))

	// ③ 错误凭据领取被拒
	_, err = client.PullTasks(ctx, &cev1.PullTasksRequest{ProbeId: probeA, Credential: "not-a-valid-credential"})
	check("错误凭据领取被拒", status.Code(err) == codes.Unauthenticated, describe(err))

	// ④ 正常领取
	pulled, err := client.PullTasks(ctx, &cev1.PullTasksRequest{ProbeId: probeA, Credential: credA})
	if err != nil {
		fmt.Println("领取任务失败:", describe(err))
		os.Exit(1)
	}
	var spec *cev1.TaskSpec
	for _, t := range pulled.GetTasks() {
		if t.GetTaskId() == taskID {
			spec = t
		}
	}
	check("领取任务成功且带租约", spec != nil && spec.GetAttempt() == 1 && spec.GetLeaseExpireAt() > 0,
		fmt.Sprintf("task_id=%s attempt=%d lease_expire_at=%d", taskID, attemptOf(spec), leaseOf(spec)))

	// ⑤ 租约内不重复下发
	again, err := client.PullTasks(ctx, &cev1.PullTasksRequest{ProbeId: probeA, Credential: credA})
	if err != nil {
		fmt.Println("二次领取失败:", describe(err))
		os.Exit(1)
	}
	check("租约内不重复下发", !contains(again.GetTasks(), taskID),
		fmt.Sprintf("本次返回 %d 条，是否含目标任务=%v", len(again.GetTasks()), contains(again.GetTasks(), taskID)))

	// ⑥ 跨探针不可见：别的探针领不到这台探针的任务
	other, err := client.PullTasks(ctx, &cev1.PullTasksRequest{ProbeId: probeB, Credential: credB})
	if err != nil {
		fmt.Println("探针 B 领取失败:", describe(err))
		os.Exit(1)
	}
	check("跨探针任务不可见", !contains(other.GetTasks(), taskID),
		fmt.Sprintf("探针 B 返回 %d 条，是否含目标任务=%v", len(other.GetTasks()), contains(other.GetTasks(), taskID)))

	// ⑦ 租约回收：把租约改到过去，模拟探针执行中掉线
	if _, e := rawDB.ExecContext(ctx,
		`UPDATE ce_task SET lease_expire_at = ? WHERE task_id = ?`,
		time.Now().UTC().Add(-time.Minute), taskID); e != nil {
		fmt.Println("模拟租约过期失败:", e)
		os.Exit(1)
	}
	reclaimed, abandoned, err := st.ReclaimExpiredTasks(ctx, time.Now().UTC(), 100)
	if err != nil {
		fmt.Println("租约回收失败:", err)
		os.Exit(1)
	}
	afterReclaim, err := st.GetTask(ctx, taskID)
	check("超租约任务退回待执行", reclaimed >= 1 && abandoned == 0 &&
		afterReclaim.Status == store.TaskStatusPending && afterReclaim.AttemptCount == 1,
		fmt.Sprintf("reclaimed=%d abandoned=%d status=%d attempt=%d",
			reclaimed, abandoned, statusOf(afterReclaim), attemptOfStore(afterReclaim)))

	// ⑧ 回收后可再次领取，attempt 累加（体现重投次数上限的作用）
	pulled2, err := client.PullTasks(ctx, &cev1.PullTasksRequest{ProbeId: probeA, Credential: credA})
	if err != nil {
		fmt.Println("回收后领取失败:", describe(err))
		os.Exit(1)
	}
	var spec2 *cev1.TaskSpec
	for _, t := range pulled2.GetTasks() {
		if t.GetTaskId() == taskID {
			spec2 = t
		}
	}
	check("回收后可重新领取且 attempt 累加", spec2 != nil && spec2.GetAttempt() == 2,
		fmt.Sprintf("attempt=%d", attemptOf(spec2)))

	// ⑨ 结果回写
	ack, err := client.AckTask(ctx, &cev1.AckTaskRequest{
		ProbeId: probeA, Credential: credA, TaskId: taskID,
		Success: true, ResultSummary: "采集完成：cpu/mem/disk",
	})
	done, _ := st.GetTask(ctx, taskID)
	check("结果回写成功", err == nil && ack.GetAccepted() && !ack.GetDuplicated() &&
		done.Status == store.TaskStatusSucceeded,
		fmt.Sprintf("ack.accepted=%v duplicated=%v status=%d", ack.GetAccepted(), ack.GetDuplicated(), statusOf(done)))

	// ⑩ 重复回报幂等：探针网络抖动会重试，不得报错
	dupAck, err := client.AckTask(ctx, &cev1.AckTaskRequest{
		ProbeId: probeA, Credential: credA, TaskId: taskID, Success: true, ResultSummary: "重复回报",
	})
	check("终态重复回报幂等", err == nil && dupAck.GetDuplicated(), describe(err))

	// ⑪ 跨探针篡改被拒
	_, err = client.AckTask(ctx, &cev1.AckTaskRequest{
		ProbeId: probeB, Credential: credB, TaskId: taskID, Success: true,
	})
	check("跨探针回写被拒", status.Code(err) == codes.NotFound, describe(err))

	// ⑫ 事件上报（自愈/淘汰留痕）与幂等
	eventKey := fmt.Sprintf("EV%d-CACHE-EVICT", runTag)
	ev := &cev1.AgentEvent{
		EventKey:         eventKey,
		EventType:        "CACHE_EVICT",
		TriggerCondition: "缓存达到容量上限 128MB",
		Action:           "按最旧优先淘汰 3 条",
		Result:           "SUCCESS",
		Source:           "THRESHOLD",
		Detail:           "淘汰记录留痕，不静默丢数",
		OccurredAt:       time.Now().UTC().UnixMilli(),
	}
	first, err := client.ReportEvents(ctx, &cev1.ReportEventsRequest{
		ProbeId: probeA, Credential: credA, Events: []*cev1.AgentEvent{ev},
	})
	check("事件上报落库", err == nil && first.GetRecorded() == 1, describe(err))

	second, err := client.ReportEvents(ctx, &cev1.ReportEventsRequest{
		ProbeId: probeA, Credential: credA, Events: []*cev1.AgentEvent{ev},
	})
	check("事件重复上报幂等", err == nil && second.GetDuplicated() == 1, describe(err))

	// ⑬ 未知事件类型被拒（防止把任意文本写进事件表）
	_, err = client.ReportEvents(ctx, &cev1.ReportEventsRequest{
		ProbeId: probeA, Credential: credA,
		Events: []*cev1.AgentEvent{{EventKey: eventKey + "-BAD", EventType: "UNKNOWN"}},
	})
	check("未知事件类型被拒", status.Code(err) == codes.InvalidArgument, describe(err))

	// ⑭ 超过最大下发次数置放弃：防止一条永远执行不了的任务被无限重投
	abandonID := fmt.Sprintf("TC%d-COLLECT-ABANDON", runTag)
	if _, _, e := gw.CreateTask(ctx, store.Task{
		TaskID: abandonID, TaskType: store.TaskTypeCollect, ProbeID: probeB, MaxAttempt: 1,
	}); e != nil {
		fmt.Println("建放弃用例任务失败:", describe(e))
		os.Exit(1)
	}
	if _, e := client.PullTasks(ctx, &cev1.PullTasksRequest{ProbeId: probeB, Credential: credB}); e != nil {
		fmt.Println("领取放弃用例任务失败:", describe(e))
		os.Exit(1)
	}
	if _, e := rawDB.ExecContext(ctx,
		`UPDATE ce_task SET lease_expire_at = ? WHERE task_id = ?`,
		time.Now().UTC().Add(-time.Minute), abandonID); e != nil {
		fmt.Println("模拟放弃用例租约过期失败:", e)
		os.Exit(1)
	}
	_, abandonedCount, err := st.ReclaimExpiredTasks(ctx, time.Now().UTC(), 100)
	if err != nil {
		fmt.Println("放弃用例回收失败:", err)
		os.Exit(1)
	}
	abandonedTask, _ := st.GetTask(ctx, abandonID)
	check("超过最大下发次数置放弃",
		abandonedCount >= 1 && abandonedTask.Status == store.TaskStatusAbandoned &&
			abandonedTask.ErrorCode == "LEASE_EXPIRED",
		fmt.Sprintf("abandoned=%d status=%d error_code=%s attempt=%d/%d",
			abandonedCount, statusOf(abandonedTask), errorCodeOf(abandonedTask),
			attemptOfStore(abandonedTask), maxAttemptOf(abandonedTask)))

	fmt.Println()
	if failures > 0 {
		fmt.Printf("自检未通过：%d 项失败\n", failures)
		os.Exit(1)
	}
	fmt.Println("全部自检通过")
}

// prepareProbes 幂等预置两台探针并签发短期凭据。
// 不走注册 RPC 是为了让自检不依赖网关的引导白名单（白名单是部署配置，不该被测试改动）。
func prepareProbes(ctx context.Context, st *store.Store, pepper, a, b string) (string, string, error) {
	if err := ensureProbe(ctx, st, pepper, a, "taskcheck-key-a-0123456789"); err != nil {
		return "", "", err
	}
	if err := ensureProbe(ctx, st, pepper, b, "taskcheck-key-b-0123456789"); err != nil {
		return "", "", err
	}
	credA, err := issueCredential(ctx, st, pepper, a)
	if err != nil {
		return "", "", err
	}
	credB, err := issueCredential(ctx, st, pepper, b)
	if err != nil {
		return "", "", err
	}
	return credA, credB, nil
}

func ensureProbe(ctx context.Context, st *store.Store, pepper, probeID, key string) error {
	_, err := st.GetProbe(ctx, probeID)
	if err == nil {
		return nil
	}
	if !errors.Is(err, store.ErrNotFound) {
		return err
	}
	err = st.CreateProbe(ctx, &store.Probe{
		ProbeID:      probeID,
		ProbeKeyHash: logic.HashSecret(pepper, key),
		Hostname:     probeID,
		OS:           "windows",
		Arch:         "amd64",
		GroupName:    "taskcheck",
		TagsJSON:     "{}", // JSON 列不接受空串
		RegisteredAt: time.Now().UTC(),
	})
	if err != nil && !errors.Is(err, store.ErrDuplicated) {
		return err
	}
	return nil
}

func issueCredential(ctx context.Context, st *store.Store, pepper, probeID string) (string, error) {
	cred, err := logic.NewCredential()
	if err != nil {
		return "", err
	}
	now := time.Now().UTC()
	if err := st.InsertCredential(ctx, probeID, logic.HashSecret(pepper, cred), now, now.Add(time.Hour)); err != nil {
		return "", err
	}
	return cred, nil
}

func contains(list []*cev1.TaskSpec, taskID string) bool {
	for _, t := range list {
		if t.GetTaskId() == taskID {
			return true
		}
	}
	return false
}

func statusOf(t *store.Task) int {
	if t == nil {
		return -1
	}
	return t.Status
}

func attemptOfStore(t *store.Task) int {
	if t == nil {
		return -1
	}
	return t.AttemptCount
}

func maxAttemptOf(t *store.Task) int {
	if t == nil {
		return -1
	}
	return t.MaxAttempt
}

func errorCodeOf(t *store.Task) string {
	if t == nil {
		return ""
	}
	return t.ErrorCode
}

func attemptOf(t *cev1.TaskSpec) int32 {
	if t == nil {
		return -1
	}
	return t.GetAttempt()
}

func leaseOf(t *cev1.TaskSpec) int64 {
	if t == nil {
		return 0
	}
	return t.GetLeaseExpireAt()
}

func describe(err error) string {
	if err == nil {
		return "ok"
	}
	if st, ok := status.FromError(err); ok {
		return st.Code().String() + " " + st.Message()
	}
	return err.Error()
}
