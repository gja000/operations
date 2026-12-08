// Package watchdog 心跳与租约看门狗。
//
// 本文件负责任务租约回收（FR-CE-04，见 ADR-002）：
// 探针领取任务后若在租约期内没有回报结果（断网、进程崩溃、执行卡死），
// 任务会一直停在「已领取」，既不会被重试也不会失败。
// 回收器把超租约任务退回待执行，超过最大下发次数的置放弃。
package watchdog

import (
	"context"
	"time"

	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
	"github.com/zeromicro/go-zero/core/logx"
)

// TaskReclaimer 任务租约回收器
type TaskReclaimer struct {
	cfg config.Config
	st  *store.Store
}

// NewTaskReclaimer 构造
func NewTaskReclaimer(cfg config.Config, st *store.Store) *TaskReclaimer {
	return &TaskReclaimer{cfg: cfg, st: st}
}

// Start 阻塞运行，直到 ctx 取消
func (r *TaskReclaimer) Start(ctx context.Context) {
	interval := time.Duration(r.cfg.TaskReclaimIntervalSec) * time.Second
	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	logx.WithContext(ctx).Infof("任务租约回收器启动 扫描周期=%s 租约=%ds 最大下发次数=%d",
		interval, r.cfg.TaskLeaseSec, r.cfg.TaskMaxAttemptDefault)

	for {
		select {
		case <-ctx.Done():
			logx.WithContext(ctx).Info("任务租约回收器退出")
			return
		case <-ticker.C:
			r.scanOnce(ctx)
		}
	}
}

// scanOnce 单轮回收。并发多实例下由 UPDATE 的 status 条件保证同一条任务只被处理一次。
func (r *TaskReclaimer) scanOnce(ctx context.Context) {
	reclaimed, abandoned, err := r.st.ReclaimExpiredTasks(ctx, time.Now().UTC(), r.cfg.TaskReclaimBatch)
	if err != nil {
		logx.WithContext(ctx).Errorf("任务租约回收失败 err=%v", err)
		return
	}
	if reclaimed > 0 || abandoned > 0 {
		logx.WithContext(ctx).Infof("任务租约回收完成 退回待执行=%d 置放弃=%d", reclaimed, abandoned)
	}
}
