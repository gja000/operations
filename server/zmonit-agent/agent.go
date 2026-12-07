// ZMONIT 采集执行端（探针）进程入口。
//
// 覆盖 FR：CE-01/02 采集、CE-04/05 任务执行、CE-06 自愈、CE-07 注册、
// CE-08 心跳与周期下发、CE-09 升级、CE-11/12 缓存淘汰与断网补传。
//
// 职责边界（AGENTS.md §0.9）：本进程运行在客户资产侧、需与 OS 直连，属 Go 栈；
// 只做「采集 + 执行 + 上报」，告警收敛在网关、工单与 CMDB 在 Java 侧，探针不越界。
//
// 启动方式：
//
//	$env:PROBE_ID='probe-demo-0001'
//	$env:PROBE_KEY='<16 位以上密钥>'
//	go run agent.go -f etc/agent.yaml
package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"strconv"
	"sync"
	"syscall"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/cache"
	"github.com/gja000/operations/server/zmonit-agent/internal/client"
	"github.com/gja000/operations/server/zmonit-agent/internal/collector"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
	"github.com/gja000/operations/server/zmonit-agent/internal/executor"
	"github.com/zeromicro/go-zero/core/conf"
	"github.com/zeromicro/go-zero/core/logx"
)

const (
	// taskPullMax 单轮领取条数。串行执行是刻意选择：升级任务会替换探针自身可执行文件，
	// 并行执行会让「谁的输出基于哪个版本」不可推理（FR-CE-05 灰度需逐台可回溯）。
	taskPullMax = 1
	// cacheFlushBatch 单轮补传上限，避免一次断网恢复后长时间占住轮询通道。
	cacheFlushBatch = 200
)

var (
	configFile      = flag.String("f", "etc/agent.yaml", "配置文件路径")
	rollbackUpgrade = flag.Bool("rollback-upgrade", false, "把上一版本备份还原为当前版本后退出（FR-CE-09 回退）")
)

func main() {
	flag.Parse()

	var cfg config.Config
	conf.MustLoad(*configFile, &cfg)

	// 关键配置非法拒绝启动，禁止用默认值兜底（§0.10）
	if err := cfg.Validate(); err != nil {
		logx.Must(err)
	}

	// 回退入口：替换失败由执行器自动还原，「新版本已生效但需人工回退」走这里
	if *rollbackUpgrade {
		if err := executor.RollbackUpgrade(""); err != nil {
			logx.Must(err)
		}
		logx.Info("已还原为上一版本，重启探针后生效")
		return
	}

	// 断网缓存（FR-CE-12）：容量上限与淘汰批次由配置给出，缓存实例同时充当自愈的执行器
	ck, err := cache.New(cfg.CacheDir, cfg.CacheMaxBytes, cfg.CacheEvictBatch)
	if err != nil {
		logx.Must(fmt.Errorf("缓存初始化失败: %w", err))
	}

	cli, err := client.New(cfg)
	if err != nil {
		logx.Must(fmt.Errorf("网关连接初始化失败: %w", err))
	}
	defer func() { _ = cli.Close() }()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	// 首轮注册必须有结果才进主循环：没有凭据时后续调用都会失败，
	// 早失败早暴露比「静默空转」更容易定位（网关未就绪时按退避重试）
	if err := registerWithBackoff(ctx, cli, cfg); err != nil {
		logx.Must(fmt.Errorf("注册未完成，探针退出: %w", err))
	}
	logx.Infof("探针已注册 probe_id=%s gateway=%s group=%s", cfg.ProbeID, cfg.GatewayAddr, cfg.GroupName)

	a := &agent{
		cfg:   cfg,
		gw:    cli,
		cache: ck,
		opts:  executor.Options{Evictor: ck},
	}

	var wg sync.WaitGroup
	start := func(name string, every func() time.Duration, fn func(context.Context) error) {
		wg.Add(1)
		go func() {
			defer wg.Done()
			runEvery(ctx, name, every, fn)
		}()
	}

	// 周期均取自客户端当前值：注册与心跳响应可动态调整（FR-CE-08）
	start("心跳", cli.HeartbeatEvery, cli.Heartbeat)
	// 周期采集（FR-CE-01「持续采集」）：探针自主节奏，保证没有任务时也持续产生数据。
	// 任务驱动的采集（FR-CE-02 按设备类型/采集项下发）另由任务轮询触发，两者并存。
	start("周期采集", cli.CollectEvery, a.collectTick)
	start("任务轮询", cli.PollEvery, a.poll)
	start("缓存补传", cli.PollEvery, a.flushCache)
	if cfg.SelfHealEnabled {
		start("自愈巡检", func() time.Duration {
			return time.Duration(cfg.SelfHealIntervalSec) * time.Second
		}, a.selfHealTick)
	}

	// 等所有循环退出（收到 SIGINT/SIGTERM 后 ctx 取消）
	wg.Wait()
	logx.Info("探针已停止")
}

// gateway 探针依赖的网关能力集合（真实实现见 client.Client）。
// 抽成接口是为了让「上报失败即入缓存」这类断网分支可被单测覆盖——
// 该分支只在网关不可达时触发，靠联调很难稳定复现（IR-08）。
type gateway interface {
	Register(ctx context.Context) error
	Heartbeat(ctx context.Context) error
	PullTasks(ctx context.Context, maxTasks int32) ([]*cev1.TaskSpec, error)
	AckTask(ctx context.Context, taskID string, success bool, summary, errCode string) error
	Report(ctx context.Context, r client.Report) error
	ReportEvents(ctx context.Context, events []*cev1.AgentEvent) error
	Now() time.Time
	HeartbeatEvery() time.Duration
	CollectEvery() time.Duration
	PollEvery() time.Duration
}

// agent 组装探针各条周期任务，持有配置、网关客户端与本地缓存
type agent struct {
	cfg   config.Config
	gw    gateway
	cache *cache.Cache
	opts  executor.Options
}

// collectTick 周期采集并上报（FR-CE-01「持续采集」）。
//
// 与任务驱动的 COLLECT 区分：本方法按探针自身节奏采集，保证「没有下发任务时也有数据」；
// 任务驱动的采集用于按需指定采集项（FR-CE-02）。两者写同一张报表，靠 dedup_key 去重。
func (a *agent) collectTick(ctx context.Context) error {
	now := a.gw.Now()
	payload, err := collector.Collect(a.cfg.CollectItems, now)
	if err != nil {
		// 采集失败不入缓存：数据本身没产生，缓存只会塞入空条目，恢复后也补不出东西
		return fmt.Errorf("周期采集失败: %w", err)
	}

	// 周期采集没有下发任务，但仍需带任务标识：
	// §0.8「无任务标识不入库」是硬约束，此处以 PERIODIC-<probe>-<分钟> 作为可追溯的自有标识，
	// 同时保证同一采集窗口重复上报命中同一 dedup_key（IR-09）。
	taskID := fmt.Sprintf("PERIODIC-%s-%d", a.cfg.ProbeID, now.Unix()/60)
	a.deliverReport(ctx, client.Report{
		TaskID:      taskID,
		CollectType: "metric",
		Payload:     payload,
		DedupKey:    executor.DedupKey(a.cfg.ProbeID, taskID, now),
		CollectedAt: now,
	})
	return nil
}

// poll 领取并串行执行任务（FR-CE-04）。领取失败直接返回，由调度在下一周期重试。
func (a *agent) poll(ctx context.Context) error {
	tasks, err := a.gw.PullTasks(ctx, taskPullMax)
	if err != nil {
		return err
	}
	for _, t := range tasks {
		a.runTask(ctx, t)
	}
	return nil
}

// runTask 执行一条任务并回报。
//
// 顺序固定为「执行 → 上报数据（失败入缓存）→ 回报结果」：
// 先回报再上报，一旦上报失败就没有补传机会，数据直接丢（IR-08 / FR-CE-12）。
func (a *agent) runTask(parent context.Context, t *cev1.TaskSpec) {
	now := a.gw.Now()

	execCtx := parent
	if dl := t.GetDeadlineAt(); dl > 0 {
		deadline := time.UnixMilli(dl).UTC()
		if !deadline.After(now) {
			// 过期任务不执行也不留半成品：直接回报超时，由网关决定是否重投
			a.ack(parent, t, executor.Outcome{
				Success: false, ErrorCode: executor.ErrTimeout,
				Summary: "任务已超过截止时间，未执行",
			})
			return
		}
		var cancel context.CancelFunc
		execCtx, cancel = context.WithDeadline(parent, deadline)
		defer cancel()
	}

	out := executor.Execute(execCtx, t, a.cfg, a.opts, now)

	for _, r := range out.Reports {
		a.deliverReport(parent, client.Report{
			TaskID:      r.TaskID,
			TargetID:    r.TargetID,
			CollectType: r.CollectType,
			Payload:     r.Payload,
			DedupKey:    r.DedupKey,
			BatchID:     r.BatchID,
			CollectedAt: r.CollectedAt,
		})
	}
	a.publishEvents(parent, out.Events)
	a.ack(parent, t, out)
}

// deliverReport 上报一条采集结果；失败即落缓存等恢复后补传（FR-CE-12）。
func (a *agent) deliverReport(ctx context.Context, r client.Report) {
	if err := a.gw.Report(ctx, r); err == nil {
		return
	} else {
		rec := cache.Record{
			TaskID:      r.TaskID,
			TargetID:    r.TargetID,
			CollectType: r.CollectType,
			Payload:     r.Payload,
			DedupKey:    r.DedupKey,
			BatchID:     r.BatchID,
			CollectedAt: r.CollectedAt.UnixMilli(),
		}
		if e := a.cache.Put(rec); e != nil {
			// 落盘也失败属最坏情况，必须显式告警，不能只记一条普通日志
			logx.Errorf("上报失败且入缓存失败，本条数据丢失 task_id=%s dedup=%s 上报错误=%v 缓存错误=%v",
				r.TaskID, r.DedupKey, err, e)
			return
		}
		logx.Errorf("上报失败已入缓存待补传 task_id=%s dedup=%s err=%v", r.TaskID, r.DedupKey, err)
		a.enforceCacheLimit(ctx)
	}
}

// flushCache 断网缓存补传（FR-CE-12）。补传顺序按采集时刻升序，失败即中断本轮，
// 保留剩余记录等下一周期——批量失败通常是网关仍不可达，继续发只会刷日志。
func (a *agent) flushCache(ctx context.Context) error {
	entries, err := a.cache.List(cacheFlushBatch)
	if err != nil {
		return err
	}
	if len(entries) == 0 {
		return nil
	}

	sent := 0
	for _, e := range entries {
		r := client.Report{
			TaskID:      e.Record.TaskID,
			TargetID:    e.Record.TargetID,
			CollectType: e.Record.CollectType,
			Payload:     e.Record.Payload,
			DedupKey:    e.Record.DedupKey,
			BatchID:     e.Record.BatchID,
			CollectedAt: time.UnixMilli(e.Record.CollectedAt).UTC(),
			FromCache:   true,
		}
		if err := a.gw.Report(ctx, r); err != nil {
			return fmt.Errorf("补传中断（本轮已补 %d 条）: %w", sent, err)
		}
		if err := a.cache.Remove(e.Path); err != nil {
			// 已上报成功但删除失败：下次补传会重复投递，由 dedup_key 唯一约束吸收（IR-09）
			logx.Errorf("补传成功但清理缓存失败 path=%s err=%v", e.Path, err)
		}
		sent++
	}
	logx.Infof("断网缓存补传完成 count=%d", sent)
	return nil
}

// selfHealTick 定时自愈巡检（FR-CE-06，事件来源 TIMER）。
//
// 只做「清理自身缓存」这一无外部副作用动作；清理系统临时文件需要数量/天数/字节参数，
// 只能由服务端任务下发（params 显式声明范围），探针不自行扩大动作面。
// 磁盘未达阈值时执行器直接返回 SKIPPED，不产生任何删除。
func (a *agent) selfHealTick(ctx context.Context) error {
	spec := &cev1.TaskSpec{
		TaskType: "SELF_HEAL",
		Params:   `{"action":"evict_cache"}`,
	}
	out := executor.Execute(ctx, spec, a.cfg, a.opts, a.gw.Now())
	a.publishEvents(ctx, out.Events)
	if !out.Success {
		return fmt.Errorf("自愈巡检失败: %s", out.Summary)
	}
	return nil
}

// enforceCacheLimit 写入后立即校验容量：达上限按最旧淘汰并留痕（FR-CE-11 不静默丢数）。
func (a *agent) enforceCacheLimit(ctx context.Context) {
	n, freed, err := a.cache.EnforceLimit()
	if err != nil {
		logx.Errorf("缓存淘汰失败: %v", err)
		return
	}
	if n == 0 {
		return
	}

	now := a.gw.Now()
	ev := newAgentEvent(a.cfg.ProbeID, executor.Event{
		Type:       "CACHE_EVICT",
		Trigger:    fmt.Sprintf("缓存占用超过上限 %d 字节", a.cfg.CacheMaxBytes),
		Action:     "evict_oldest",
		Result:     "SUCCESS",
		Source:     "TASK",
		Detail:     fmt.Sprintf("按最旧淘汰 %d 条，释放 %d 字节（达上限不静默丢数）", n, freed),
		OccurredAt: now,
	})
	if err := a.gw.ReportEvents(ctx, []*cev1.AgentEvent{ev}); err != nil {
		logx.Errorf("缓存淘汰留痕上报失败 evicted=%d freed=%d err=%v", n, freed, err)
	}
}

// publishEvents 上报探针事件（自愈 FR-CE-06 / 淘汰 FR-CE-11 / 升级 FR-CE-09）。
// 事件是低频留痕数据，失败重试一次；重试沿用同一 event_key，网关侧命中唯一键不重复记账。
func (a *agent) publishEvents(ctx context.Context, events []executor.Event) {
	if len(events) == 0 {
		return
	}
	list := make([]*cev1.AgentEvent, 0, len(events))
	for _, e := range events {
		list = append(list, newAgentEvent(a.cfg.ProbeID, e))
	}

	if err := a.gw.ReportEvents(ctx, list); err == nil {
		return
	} else {
		logx.Errorf("事件上报失败，重试一次 type=%s err=%v", events[0].Type, err)
	}

	select {
	case <-ctx.Done():
		return
	case <-time.After(time.Second):
	}
	if err := a.gw.ReportEvents(ctx, list); err != nil {
		logx.Errorf("事件上报重试仍失败 type=%s count=%d err=%v", events[0].Type, len(list), err)
	}
}

// ack 回报任务结果。失败不重试：网关按租约到期重投同一任务，执行器已按可重入实现（ADR-002 §五）。
func (a *agent) ack(ctx context.Context, t *cev1.TaskSpec, out executor.Outcome) {
	code := out.ErrorCode
	if !out.Success && code == "" {
		// 网关侧要求失败必须带 error_code，缺失会被拒收
		code = executor.ErrExecFailed
	}
	if err := a.gw.AckTask(ctx, t.GetTaskId(), out.Success, out.Summary, code); err != nil {
		logx.Errorf("任务回报失败 task_id=%s type=%s err=%v", t.GetTaskId(), t.GetTaskType(), err)
		return
	}
	logx.Infof("任务完成 task_id=%s type=%s success=%v summary=%s",
		t.GetTaskId(), t.GetTaskType(), out.Success, out.Summary)
}

// newAgentEvent 转成上报结构。event_key 取「probe_id + 类型 + 任务 + 动作 + 发生时刻」摘要，
// 同一条事件重复上报（网络重试）命中网关唯一键，不会重复留痕。
func newAgentEvent(probeID string, e executor.Event) *cev1.AgentEvent {
	at := e.OccurredAt.UTC().UnixMilli()
	raw := fmt.Sprintf("%s:%s:%s:%s:%d", probeID, e.Type, e.TaskID, e.Action, at)
	sum := sha256.Sum256([]byte(raw))
	return &cev1.AgentEvent{
		EventKey:         "ek:" + hex.EncodeToString(sum[:16]) + ":" + strconv.FormatInt(at, 10),
		EventType:        e.Type,
		TriggerCondition: e.Trigger,
		Action:           e.Action,
		Result:           e.Result,
		Source:           e.Source,
		TaskId:           e.TaskID,
		Detail:           e.Detail,
		OccurredAt:       at,
	}
}

// runEvery 执行一次后按动态周期等待。周期在每轮结束后重新读取，
// 使心跳/领取响应里的周期调整即时生效（FR-CE-08），无需重启探针。
func runEvery(ctx context.Context, name string, every func() time.Duration, fn func(context.Context) error) {
	for {
		if err := fn(ctx); err != nil && ctx.Err() == nil {
			logx.Errorf("%s执行失败: %v", name, err)
		}

		d := every()
		if d <= 0 {
			d = time.Second
		}
		timer := time.NewTimer(d)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
	}
}

// registerWithBackoff 启动期注册重试：网关未就绪或网络未通时按指数退避重试，
// 上限取 MaxRetryBackoffSec；ctx 取消（收到退出信号）时立即返回。
func registerWithBackoff(ctx context.Context, cli gateway, cfg config.Config) error {
	maxBackoff := time.Duration(cfg.MaxRetryBackoffSec) * time.Second
	if maxBackoff <= 0 {
		maxBackoff = time.Minute
	}
	backoff := time.Second
	for {
		err := cli.Register(ctx)
		if err == nil {
			return nil
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		logx.Errorf("注册失败，%s 后重试: %v", backoff, err)

		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(backoff):
		}
		if backoff < maxBackoff {
			backoff *= 2
			if backoff > maxBackoff {
				backoff = maxBackoff
			}
		}
	}
}
