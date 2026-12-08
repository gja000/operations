package executor

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	cev1 "github.com/gja000/operations/api/ce/v1"
	"github.com/gja000/operations/server/zmonit-agent/internal/config"
)

// 准备一个假的「当前可执行文件」与一个可下载的新包，返回 (exePath, 包内容, sha256hex, 服务端)
func upgradeFixture(t *testing.T, pkg []byte) (string, string) {
	t.Helper()
	dir := t.TempDir()
	exe := filepath.Join(dir, "zmonit-agent")
	if err := os.WriteFile(exe, []byte("OLD-BINARY"), 0o750); err != nil {
		t.Fatalf("写入旧版本失败: %v", err)
	}
	sum := sha256.Sum256(pkg)
	return exe, hex.EncodeToString(sum[:])
}

func upgradeCfg() config.Config {
	return config.Config{UpgradeMaxBytes: 1 << 20, CacheMaxBytes: 1 << 20}
}

// 升级成功：包落到目标路径，旧版本备份保留（供 -rollback-upgrade 回退）
func TestUpgradeReplacesBinaryAndKeepsBackup(t *testing.T) {
	pkg := []byte("NEW-BINARY-CONTENT")
	exe, sum := upgradeFixture(t, pkg)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write(pkg)
	}))
	defer srv.Close()

	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskId:   "task-upgrade-1",
		TaskType: "UPGRADE",
		Params:   `{"url":"` + srv.URL + `","sha256":"` + sum + `","version":"1.2.3"}`,
	}, upgradeCfg(), Options{ExePath: exe}, time.Now())

	if !out.Success {
		t.Fatalf("校验和一致应升级成功: %s", out.Summary)
	}
	got, err := os.ReadFile(exe)
	if err != nil {
		t.Fatalf("读取新版本失败: %v", err)
	}
	if string(got) != string(pkg) {
		t.Errorf("目标文件应是新包内容，实际 %q", string(got))
	}
	old, err := os.ReadFile(exe + ".old")
	if err != nil {
		t.Fatalf("旧版本必须备份为 .old，否则无法回退: %v", err)
	}
	if string(old) != "OLD-BINARY" {
		t.Errorf("备份内容应是旧版本，实际 %q", string(old))
	}
	if len(out.Events) != 1 || out.Events[0].Result != "SUCCESS" || out.Events[0].Source != "TASK" {
		t.Errorf("升级必须留痕 SUCCESS/TASK: %+v", out.Events)
	}
	if !strings.Contains(out.Summary, "重启后生效") {
		t.Errorf("摘要须说明重启生效（不自动重启是有意设计），实际 %q", out.Summary)
	}
}

// 校验和不符：拒绝安装，原文件不动，临时文件清掉
func TestUpgradeRejectsChecksumMismatch(t *testing.T) {
	pkg := []byte("TAMPERED")
	exe, _ := upgradeFixture(t, []byte("whatever"))
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write(pkg)
	}))
	defer srv.Close()

	bogus := strings.Repeat("ab", 32)
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskId:   "task-upgrade-2",
		TaskType: "UPGRADE",
		Params:   `{"url":"` + srv.URL + `","sha256":"` + bogus + `"}`,
	}, upgradeCfg(), Options{ExePath: exe}, time.Now())

	if out.Success || out.ErrorCode != ErrVerifyFail {
		t.Fatalf("校验和不符必须失败，实际 success=%v code=%s", out.Success, out.ErrorCode)
	}
	got, _ := os.ReadFile(exe)
	if string(got) != "OLD-BINARY" {
		t.Errorf("校验失败不得改动当前版本，实际 %q", string(got))
	}
	if _, err := os.Stat(exe + ".new"); !os.IsNotExist(err) {
		t.Error("校验失败后应清理临时文件 .new")
	}
	if _, err := os.Stat(exe + ".old"); !os.IsNotExist(err) {
		t.Error("校验失败不应产生 .old 备份")
	}
}

// 缺 sha256 一律拒绝：不校验就装二进制等于放弃完整性
func TestUpgradeRequiresChecksum(t *testing.T) {
	exe, _ := upgradeFixture(t, []byte("x"))
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "UPGRADE",
		Params:   `{"url":"http://127.0.0.1:1/agent.exe"}`,
	}, upgradeCfg(), Options{ExePath: exe}, time.Now())

	if out.Success || out.ErrorCode != ErrVerifyFail {
		t.Fatalf("缺校验和必须失败，实际 success=%v code=%s", out.Success, out.ErrorCode)
	}
}

// 包源未配置时显式失败，不假成功（否则「没升级」会被当成「已升级」）
func TestUpgradeFailsWhenURLMissing(t *testing.T) {
	exe, _ := upgradeFixture(t, []byte("x"))
	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "UPGRADE",
		Params:   `{"sha256":"deadbeef"}`,
	}, upgradeCfg(), Options{ExePath: exe}, time.Now())

	if out.Success || out.ErrorCode != ErrConfigMiss {
		t.Fatalf("未配置包源必须失败，实际 success=%v code=%s", out.Success, out.ErrorCode)
	}
}

// 超过大小上限时中止下载，避免磁盘被超大包塞满
func TestUpgradeRejectsOversizePackage(t *testing.T) {
	pkg := []byte(strings.Repeat("A", 4096))
	exe, sum := upgradeFixture(t, pkg)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write(pkg)
	}))
	defer srv.Close()

	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "UPGRADE",
		Params:   `{"url":"` + srv.URL + `","sha256":"` + sum + `","max_bytes":128}`,
	}, upgradeCfg(), Options{ExePath: exe}, time.Now())

	if out.Success {
		t.Fatal("超上限应失败")
	}
	if !strings.Contains(out.Summary, "超过大小上限") {
		t.Errorf("摘要应说明超限，实际 %q", out.Summary)
	}
}

// 回退：把 .old 还原为当前版本（FR-CE-09「升级失败可回退」）
func TestRollbackUpgradeRestoresPreviousVersion(t *testing.T) {
	pkg := []byte("NEW-BINARY-CONTENT")
	exe, sum := upgradeFixture(t, pkg)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write(pkg)
	}))
	defer srv.Close()

	out := Execute(context.Background(), &cev1.TaskSpec{
		TaskType: "UPGRADE",
		Params:   `{"url":"` + srv.URL + `","sha256":"` + sum + `"}`,
	}, upgradeCfg(), Options{ExePath: exe}, time.Now())
	if !out.Success {
		t.Fatalf("前置升级失败: %s", out.Summary)
	}

	if err := RollbackUpgrade(exe); err != nil {
		t.Fatalf("回退失败: %v", err)
	}
	got, err := os.ReadFile(exe)
	if err != nil {
		t.Fatalf("回退后读取失败: %v", err)
	}
	if string(got) != "OLD-BINARY" {
		t.Errorf("回退后应是旧版本内容，实际 %q", string(got))
	}
	if _, err := os.Stat(exe + ".old"); !os.IsNotExist(err) {
		t.Error("回退后 .old 应被消费掉")
	}
}

// 没有备份时回退必须报错，不能静默成功
func TestRollbackUpgradeFailsWithoutBackup(t *testing.T) {
	exe, _ := upgradeFixture(t, []byte("x"))
	if err := RollbackUpgrade(exe); err == nil {
		t.Fatal("无 .old 备份时应报错")
	}
}
