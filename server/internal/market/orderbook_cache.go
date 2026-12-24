package market

// 挂单报告后端持久化：
//   - 京东「挂单报告」接口偶尔取不到数据（限流/上游抖动），但一张快照本身是按整点/半小时出的，
//     没必要因为一次拉取失败就把整个盘口维度判成「未接入」；
//   - 后台定时刷新（启动即拉 + 每 2 分钟一次），拉到新快照就原子覆盖磁盘文件
//     <dataDir>/cache/jd_orderbook.json，进程重启后自动恢复；
//   - 量化分析优先用实时拉取结果（成功同样会覆盖缓存），实时失败时回退到后端最近保存的快照，
//     并在结果里显式标记 cached / 快照时间 / 缓存年龄；超过 quantOrderBookScoreMaxAge
//     的旧快照只展示不计分，避免拿几周前的盘口影响结论。

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"os"
	"path/filepath"
	"sync"
	"time"

	"stickykee/server/internal/jdfinance"
)

const (
	// quantOrderBookRefreshInterval 后台刷新周期：上游快照约 20 分钟一档，
	// 2 分钟拉一次足够在新快照出现后尽快覆盖，单次请求很轻。
	quantOrderBookRefreshInterval = 2 * time.Minute
	// quantOrderBookFetchTimeout 后台刷新单次请求上限。
	quantOrderBookFetchTimeout = 8 * time.Second
	// quantOrderBookScoreMaxAge 后端缓存超过该年龄后只展示、不计入打分（覆盖周末休市）。
	quantOrderBookScoreMaxAge = 72 * time.Hour
	// quantOrderBookCacheFileName 缓存文件名（位于 <dataDir>/cache/ 下）。
	quantOrderBookCacheFileName = "jd_orderbook.json"
)

type orderBookCacheFile struct {
	SavedAtMs    int64                `json:"saved_at_ms"`
	SnapshotAtMs int64                `json:"snapshot_at_ms"`
	Book         *jdfinance.OrderBook `json:"book"`
}

var quantOrderBookStore struct {
	mu      sync.RWMutex
	dir     string
	loaded  bool
	cache   *orderBookCacheFile
	lastErr string
}

// quantOrderBookFetcher 实时拉取入口，测试可替换。
var quantOrderBookFetcher = func(ctx context.Context) (*jdfinance.OrderBook, error) {
	return quantJDClient.OrderBook(ctx)
}

// ConfigureOrderBookCacheDir 设置挂单报告缓存目录（一般是 <dataDir>/cache）。
// 空串表示不落盘、只保留内存缓存。
func ConfigureOrderBookCacheDir(dir string) {
	quantOrderBookStore.mu.Lock()
	defer quantOrderBookStore.mu.Unlock()
	if dir != quantOrderBookStore.dir {
		quantOrderBookStore.dir = dir
		quantOrderBookStore.loaded = false
		quantOrderBookStore.cache = nil
	}
}

func (f *orderBookCacheFile) valid() bool {
	return f != nil && f.Book != nil && len(f.Book.Levels) > 0
}

func cloneOrderBook(ob *jdfinance.OrderBook) *jdfinance.OrderBook {
	if ob == nil {
		return nil
	}
	cp := *ob
	cp.Levels = append([]jdfinance.OrderLevel(nil), ob.Levels...)
	return &cp
}

// ensureOrderBookLoadedLocked 首次访问时从磁盘恢复缓存，调用方必须持有写锁。
func ensureOrderBookLoadedLocked() {
	s := &quantOrderBookStore
	if s.loaded {
		return
	}
	s.loaded = true
	if s.dir == "" {
		return
	}
	path := filepath.Join(s.dir, quantOrderBookCacheFileName)
	raw, err := os.ReadFile(path)
	if err != nil {
		return
	}
	var f orderBookCacheFile
	if err := json.Unmarshal(raw, &f); err != nil {
		slog.Warn("orderbook cache: 忽略损坏的缓存文件", "path", path, "err", err.Error())
		return
	}
	if !f.valid() {
		return
	}
	if f.SavedAtMs <= 0 {
		f.SavedAtMs = f.Book.At
	}
	if f.SnapshotAtMs <= 0 {
		f.SnapshotAtMs = f.Book.At
	}
	s.cache = &f
}

// RecordOrderBook 保存一张成功拿到的挂单报告快照：
//   - 比已保存的快照更旧（快照时间倒挂）不覆盖；
//   - 内容完全一致不重复写盘；
//   - 否则更新内存并原子写盘（临时文件 + rename），写盘失败只告警、内存仍可用。
func RecordOrderBook(ob *jdfinance.OrderBook) {
	if ob == nil || len(ob.Levels) == 0 {
		return
	}
	book := cloneOrderBook(ob)

	s := &quantOrderBookStore
	s.mu.Lock()
	ensureOrderBookLoadedLocked()
	if s.cache.valid() {
		old := s.cache.Book
		if book.At > 0 && old.At > 0 && book.At < old.At {
			s.mu.Unlock()
			return
		}
		if book.At == old.At && orderBookEqual(old, book) {
			// 同一张快照，只刷新保存时间（不写盘，避免同内容反复落盘）。
			s.cache.SavedAtMs = time.Now().UnixMilli()
			s.mu.Unlock()
			return
		}
	}
	now := time.Now().UnixMilli()
	f := &orderBookCacheFile{SavedAtMs: now, SnapshotAtMs: book.At, Book: book}
	s.cache = f
	dir := s.dir
	s.mu.Unlock()

	if dir == "" {
		return
	}
	if err := writeOrderBookCacheFile(dir, f); err != nil {
		slog.Warn("orderbook cache: 写入缓存失败", "dir", dir, "err", err.Error())
	}
}

func orderBookEqual(a, b *jdfinance.OrderBook) bool {
	if a == b {
		return true
	}
	if a == nil || b == nil {
		return false
	}
	if a.Pair != b.Pair || a.Price != b.Price || a.Floor != b.Floor || a.Ceil != b.Ceil ||
		a.Step != b.Step || a.Period != b.Period || a.At != b.At || a.View != b.View ||
		a.BuyTotal != b.BuyTotal || a.SellTotal != b.SellTotal || len(a.Levels) != len(b.Levels) {
		return false
	}
	for i := range a.Levels {
		if a.Levels[i] != b.Levels[i] {
			return false
		}
	}
	return true
}

func writeOrderBookCacheFile(dir string, f *orderBookCacheFile) error {
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(f, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(dir, ".jd_orderbook-*.tmp")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	defer os.Remove(tmpPath)
	if _, err := tmp.Write(raw); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Chmod(0o644); err != nil {
		// Windows 上 Chmod 可能不支持，忽略。
		_ = err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmpPath, filepath.Join(dir, quantOrderBookCacheFileName))
}

// CachedOrderBook 返回后端最近保存的挂单报告快照（拷贝）、保存时间以及是否存在。
func CachedOrderBook() (book *jdfinance.OrderBook, savedAt time.Time, ok bool) {
	s := &quantOrderBookStore
	s.mu.Lock()
	ensureOrderBookLoadedLocked()
	f := s.cache
	if !f.valid() {
		s.mu.Unlock()
		return nil, time.Time{}, false
	}
	book = cloneOrderBook(f.Book)
	savedMs := f.SavedAtMs
	s.mu.Unlock()
	if savedMs > 0 {
		savedAt = time.UnixMilli(savedMs)
	}
	return book, savedAt, true
}

// OrderBookWithFallback 实时拉取挂单报告；成功则写入后端缓存并返回 cached=false，
// 失败时回退到后端最近保存的快照并返回 cached=true。两边都没有才返回错误。
func OrderBookWithFallback(ctx context.Context) (book *jdfinance.OrderBook, cached bool, savedAt time.Time, err error) {
	ob, ferr := quantOrderBookFetcher(ctx)
	if ferr == nil && ob != nil && len(ob.Levels) > 0 {
		RecordOrderBook(ob)
		return ob, false, time.Now(), nil
	}
	if ferr == nil {
		ferr = errors.New("挂单报告返回空数据")
	}
	if cb, at, ok := CachedOrderBook(); ok {
		return cb, true, at, nil
	}
	return nil, false, time.Time{}, ferr
}

// formatOrderBookTime 把上游快照时间（毫秒）格式化成东八区「01-02 15:04」。
func formatOrderBookTime(ms int64) string {
	if ms <= 0 {
		return "未知时间"
	}
	return time.UnixMilli(ms).In(quantCST).Format("01-02 15:04")
}

// StartOrderBookKeeper 启动挂单报告后台保活：立即拉一次，之后按 quantOrderBookRefreshInterval 定时刷新。
// 拉到新快照即覆盖后端缓存；实时失败保留旧缓存，只在首次失败/恢复时打一行日志，避免刷屏。
func StartOrderBookKeeper(ctx context.Context) {
	go func() {
		refreshOrderBookOnce(ctx)
		ticker := time.NewTicker(quantOrderBookRefreshInterval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				refreshOrderBookOnce(ctx)
			}
		}
	}()
}

func refreshOrderBookOnce(ctx context.Context) {
	fctx, cancel := context.WithTimeout(ctx, quantOrderBookFetchTimeout)
	defer cancel()
	ob, err := quantOrderBookFetcher(fctx)

	s := &quantOrderBookStore
	s.mu.Lock()
	prevErr := s.lastErr
	if err == nil && (ob == nil || len(ob.Levels) == 0) {
		err = errors.New("挂单报告返回空数据")
	}
	if err != nil {
		s.lastErr = err.Error()
		s.mu.Unlock()
		if prevErr == "" {
			_, _, has := CachedOrderBook()
			if has {
				slog.Warn("orderbook keeper: 实时拉取失败，回退后端缓存", "err", err.Error(), "has_cache", true)
			} else {
				slog.Warn("orderbook keeper: 实时拉取失败，且暂无后端缓存", "err", err.Error(), "has_cache", false)
			}
		}
		return
	}
	s.lastErr = ""
	s.mu.Unlock()
	if prevErr != "" {
		slog.Info("orderbook keeper: 实时拉取已恢复", "snapshot_at_ms", ob.At, "levels", len(ob.Levels))
	}
	RecordOrderBook(ob)
}
