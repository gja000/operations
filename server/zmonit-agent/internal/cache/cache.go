// Package cache 断网缓存与补传（FR-CE-12 / FR-CE-11）。
//
// 设计要求（§0.8 安全与缓存）：
//   - 网关不可达时数据落本地，恢复后补传，禁止丢数据；
//   - 缓存必须有容量上限，达上限按最旧淘汰并留痕（不静默丢数）；
//   - 补传必须带去重键，重复补传不得产生重复记录。
//
// 实现选择：一条记录一个文件，文件名以采集时刻毫秒开头，字典序即时间序。
// 不用内嵌数据库（SQLite 属基线外组件）；不用单一大文件（破损会全丢，且无法增量淘汰）。
// 写入先落 .tmp 再 rename，避免半写文件被当成有效记录。
package cache

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// suffix 缓存文件后缀
const suffix = ".json"

// Record 待补传的一条采集结果，字段与上报请求一一对应
type Record struct {
	TaskID      string `json:"task_id"`
	TargetID    string `json:"target_id"`
	CollectType string `json:"collect_type"`
	Payload     string `json:"payload"`
	DedupKey    string `json:"dedup_key"`
	BatchID     string `json:"batch_id"`
	CollectedAt int64  `json:"collected_at"` // epoch 毫秒
}

// Entry 缓存条目（路径 + 内容）
type Entry struct {
	Path   string
	Record Record
}

// Cache 本地缓存
type Cache struct {
	dir        string
	maxBytes   int64
	evictBatch int

	mu  sync.Mutex
	seq uint64
}

// New 创建缓存目录并返回实例
func New(dir string, maxBytes int64, evictBatch int) (*Cache, error) {
	if maxBytes <= 0 {
		return nil, fmt.Errorf("cache: 容量上限必须为正数")
	}
	if evictBatch <= 0 {
		evictBatch = 20
	}
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return nil, fmt.Errorf("cache: 创建目录失败: %w", err)
	}
	return &Cache{dir: dir, maxBytes: maxBytes, evictBatch: evictBatch}, nil
}

// Dir 缓存目录
func (c *Cache) Dir() string { return c.dir }

// Put 写入一条记录（原子写）
func (c *Cache) Put(r Record) error {
	if r.DedupKey == "" {
		// 去重键缺失的缓存毫无意义：补传时会被网关拒收，等于白占空间
		return fmt.Errorf("cache: dedup_key 不可为空")
	}
	c.mu.Lock()
	c.seq++
	seq := c.seq
	c.mu.Unlock()

	at := r.CollectedAt
	if at <= 0 {
		at = time.Now().UTC().UnixMilli()
	}
	name := fmt.Sprintf("%013d-%06d%s", at, seq%1000000, suffix)
	path := filepath.Join(c.dir, name)
	tmp := path + ".tmp"

	raw, err := json.Marshal(r)
	if err != nil {
		return fmt.Errorf("cache: 序列化失败: %w", err)
	}
	if err := os.WriteFile(tmp, raw, 0o640); err != nil {
		return fmt.Errorf("cache: 写临时文件失败: %w", err)
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		return fmt.Errorf("cache: 落盘失败: %w", err)
	}
	return nil
}

// List 按采集时刻升序返回最多 limit 条（最旧的先补传）
func (c *Cache) List(limit int) ([]Entry, error) {
	names, err := c.names()
	if err != nil {
		return nil, err
	}
	if limit > 0 && len(names) > limit {
		names = names[:limit]
	}

	out := make([]Entry, 0, len(names))
	for _, name := range names {
		path := filepath.Join(c.dir, name)
		raw, err := os.ReadFile(path)
		if err != nil {
			// 文件被外部删除或占用：跳过，不阻断整批补传
			continue
		}
		var r Record
		if err := json.Unmarshal(raw, &r); err != nil {
			// 破损文件直接清掉，否则每次补传都会卡在同一条上
			_ = os.Remove(path)
			continue
		}
		out = append(out, Entry{Path: path, Record: r})
	}
	return out, nil
}

// Remove 删除已成功补传的记录
func (c *Cache) Remove(path string) error {
	err := os.Remove(path)
	if err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}

// Stats 返回当前条数与占用字节
func (c *Cache) Stats() (int, int64, error) {
	names, err := c.names()
	if err != nil {
		return 0, 0, err
	}
	var total int64
	for _, name := range names {
		if info, e := os.Stat(filepath.Join(c.dir, name)); e == nil {
			total += info.Size()
		}
	}
	return len(names), total, nil
}

// EnforceLimit 达上限时按最旧淘汰，返回淘汰条数与释放字节。
//
// 淘汰目标留 20% 余量，避免刚删完就被下一条写满、每轮都触发淘汰。
// 单轮最多淘汰 evictBatch 条；若删完仍超限（例如单条记录就超过目标的极端情况），
// 由调用方在下一轮继续，并在事件里累计记录，不做「一次删空」这种不可控操作。
func (c *Cache) EnforceLimit() (int, int64, error) {
	names, err := c.names()
	if err != nil {
		return 0, 0, err
	}
	var total int64
	sizes := make([]int64, len(names))
	for i, name := range names {
		info, e := os.Stat(filepath.Join(c.dir, name))
		if e != nil {
			continue
		}
		sizes[i] = info.Size()
		total += info.Size()
	}
	if total <= c.maxBytes {
		return 0, 0, nil
	}

	target := c.maxBytes * 4 / 5
	evicted := 0
	var freed int64
	for i, name := range names {
		if total <= target || evicted >= c.evictBatch {
			break
		}
		if err := os.Remove(filepath.Join(c.dir, name)); err != nil {
			continue
		}
		total -= sizes[i]
		freed += sizes[i]
		evicted++
	}
	return evicted, freed, nil
}

// names 返回按文件名升序（= 采集时刻升序）的记录文件名
func (c *Cache) names() ([]string, error) {
	entries, err := os.ReadDir(c.dir)
	if err != nil {
		if os.IsNotExist(err) {
			return nil, nil
		}
		return nil, fmt.Errorf("cache: 读取目录失败: %w", err)
	}
	out := make([]string, 0, len(entries))
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), suffix) {
			continue
		}
		out = append(out, e.Name())
	}
	sort.Strings(out)
	return out, nil
}
