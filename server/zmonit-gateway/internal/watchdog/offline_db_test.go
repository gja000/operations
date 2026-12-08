package watchdog

import (
	"context"
	"database/sql"
	"os"
	"strconv"
	"sync"
	"testing"
	"time"

	_ "github.com/go-sql-driver/mysql"
	"github.com/gja000/operations/server/zmonit-gateway/internal/config"
	"github.com/gja000/operations/server/zmonit-gateway/internal/store"
)

// 离线判定与「只告警一次」是 SQL 条件语义（status/offline_notified_at），
// 必须连真库验证。未设置 DSN 时跳过。
//
//	ZMONIT_TEST_DSN="root:root@tcp(127.0.0.1:3306)/operations?parseTime=true" go test ./server/zmonit-gateway/internal/watchdog/
type recordNotifier struct {
	mu    sync.Mutex
	calls []string
}

func (r *recordNotifier) NotifyOffline(_ context.Context, p store.Probe, _ time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.calls = append(r.calls, p.ProbeID)
	return nil
}

func (r *recordNotifier) count(probeID string) int {
	r.mu.Lock()
	defer r.mu.Unlock()
	n := 0
	for _, id := range r.calls {
		if id == probeID {
			n++
		}
	}
	return n
}

func wdEnv(t *testing.T) (*store.Store, string) {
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
	probeID := "probe-it-wd-" + strconv.FormatInt(time.Now().UnixNano(), 10)
	t.Cleanup(func() {
		_, _ = raw.Exec("DELETE FROM ce_probe WHERE probe_id = ?", probeID)
		_ = raw.Close()
		_ = st.Close()
	})
	return st, probeID
}

// 心跳缺失超阈值 → 置离线并告警一次；重复扫描不得重复告警（FR-CE-08）
func TestScanMarksOfflineAndNotifiesOnce(t *testing.T) {
	st, probeID := wdEnv(t)
	ctx := context.Background()

	if err := st.CreateProbe(ctx, &store.Probe{
		ProbeID: probeID, ProbeKeyHash: "hash", Hostname: "wd-host", GroupName: "wd-group", TagsJSON: "{}",
	}); err != nil {
		t.Fatalf("建档失败: %v", err)
	}
	// 心跳停在 10 分钟前，超过 90 秒阈值
	old := time.Now().UTC().Add(-10 * time.Minute)
	if err := st.UpdateHeartbeat(ctx, probeID, old, "1.0.0"); err != nil {
		t.Fatalf("写入心跳失败: %v", err)
	}

	notifier := &recordNotifier{}
	w := New(config.Config{OfflineThresholdSec: 90, OfflineScanIntervalSec: 15}, st, notifier)

	w.scanOnce(ctx)
	if got := notifier.count(probeID); got != 1 {
		t.Fatalf("超阈值应告警 1 次，实际 %d 次", got)
	}
	p, err := st.GetProbe(ctx, probeID)
	if err != nil {
		t.Fatalf("读取探针失败: %v", err)
	}
	if p.Status != 0 {
		t.Errorf("探针应被置为离线（status=0），实际 %d", p.Status)
	}
	if p.OfflineNotifiedAt == nil {
		t.Error("应写入 offline_notified_at，否则会反复告警")
	}

	// 第二轮扫描：仍离线，但不得再告警
	w.scanOnce(ctx)
	if got := notifier.count(probeID); got != 1 {
		t.Fatalf("同一离线周期只能告警一次，实际 %d 次", got)
	}

	// 心跳恢复 → 不应再被判离线，且 offline_notified_at 被清空（下个周期可再次告警）
	if err := st.UpdateHeartbeat(ctx, probeID, time.Now().UTC(), "1.0.0"); err != nil {
		t.Fatalf("恢复心跳失败: %v", err)
	}
	w.scanOnce(ctx)
	if got := notifier.count(probeID); got != 1 {
		t.Errorf("心跳已恢复不应继续告警，实际 %d 次", got)
	}
	p2, err := st.GetProbe(ctx, probeID)
	if err != nil {
		t.Fatalf("再次读取探针失败: %v", err)
	}
	if p2.Status != 1 {
		t.Errorf("心跳恢复后应回到在线，实际 status=%d", p2.Status)
	}
	if p2.OfflineNotifiedAt != nil {
		t.Error("恢复在线后应清空离线告警标记，否则下次离线不会告警")
	}
}
