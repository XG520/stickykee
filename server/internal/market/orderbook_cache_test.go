package market

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"testing"
	"time"

	"stickykee/server/internal/jdfinance"
)

func resetOrderBookCacheForTest(t *testing.T, dir string) {
	t.Helper()
	quantOrderBookStore.mu.Lock()
	quantOrderBookStore.dir = dir
	quantOrderBookStore.loaded = false
	quantOrderBookStore.cache = nil
	quantOrderBookStore.lastErr = ""
	quantOrderBookStore.mu.Unlock()
	t.Cleanup(func() {
		quantOrderBookStore.mu.Lock()
		quantOrderBookStore.dir = ""
		quantOrderBookStore.loaded = false
		quantOrderBookStore.cache = nil
		quantOrderBookStore.lastErr = ""
		quantOrderBookStore.mu.Unlock()
	})
}

func testOrderBook(at int64) *jdfinance.OrderBook {
	return &jdfinance.OrderBook{
		Pair:      "AU9999",
		Price:     800,
		At:        at,
		Levels:    []jdfinance.OrderLevel{{Price: 799, Buy: 12.5}, {Price: 801, Sell: 8.0}},
		BuyTotal:  12.5,
		SellTotal: 8.0,
	}
}

func TestOrderBookCachePersistsAndOverwrites(t *testing.T) {
	dir := t.TempDir()
	resetOrderBookCacheForTest(t, dir)

	first := testOrderBook(1_700_000_000_000)
	RecordOrderBook(first)

	path := filepath.Join(dir, quantOrderBookCacheFileName)
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("缓存文件未写入: %v", err)
	}
	var f orderBookCacheFile
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatalf("缓存文件不是合法 JSON: %v", err)
	}
	if f.Book == nil || f.Book.At != first.At || len(f.Book.Levels) != 2 {
		t.Fatalf("缓存内容不符: %+v", f)
	}
	if f.SavedAtMs <= 0 {
		t.Fatalf("SavedAtMs 未记录: %+v", f)
	}

	// 模拟进程重启：清掉内存重新从磁盘加载。
	quantOrderBookStore.mu.Lock()
	quantOrderBookStore.loaded = false
	quantOrderBookStore.cache = nil
	quantOrderBookStore.mu.Unlock()

	got, savedAt, ok := CachedOrderBook()
	if !ok || got == nil || got.At != first.At {
		t.Fatalf("重启后未恢复缓存: ok=%v book=%+v", ok, got)
	}
	if savedAt.IsZero() {
		t.Fatalf("重启后保存时间丢失")
	}

	// 新快照覆盖旧快照。
	newer := testOrderBook(first.At + 20*60*1000)
	newer.Price = 802
	newer.Levels = []jdfinance.OrderLevel{{Price: 801, Buy: 99}, {Price: 803, Sell: 1}}
	RecordOrderBook(newer)
	got, _, _ = CachedOrderBook()
	if got == nil || got.At != newer.At || got.Price != 802 || got.Levels[0].Buy != 99 {
		t.Fatalf("新快照未覆盖旧快照: %+v", got)
	}

	// 更旧的快照不允许覆盖更新的快照。
	older := testOrderBook(first.At)
	RecordOrderBook(older)
	got, _, _ = CachedOrderBook()
	if got == nil || got.At != newer.At {
		t.Fatalf("旧快照覆盖了新快照: %+v", got)
	}
}

func TestOrderBookWithFallbackUsesBackendCache(t *testing.T) {
	dir := t.TempDir()
	resetOrderBookCacheForTest(t, dir)

	origFetcher := quantOrderBookFetcher
	t.Cleanup(func() { quantOrderBookFetcher = origFetcher })

	// 实时失败 + 没有缓存 → 返回错误。
	quantOrderBookFetcher = func(context.Context) (*jdfinance.OrderBook, error) {
		return nil, errors.New("upstream 502")
	}
	if _, _, _, err := OrderBookWithFallback(context.Background()); err == nil {
		t.Fatalf("无缓存时应返回错误")
	}

	// 先成功一次写入缓存。
	stored := testOrderBook(1_700_000_000_000)
	quantOrderBookFetcher = func(context.Context) (*jdfinance.OrderBook, error) {
		return stored, nil
	}
	book, cached, _, err := OrderBookWithFallback(context.Background())
	if err != nil || cached || book == nil || book.At != stored.At {
		t.Fatalf("实时成功路径不符: book=%+v cached=%v err=%v", book, cached, err)
	}

	// 之后实时失败 → 回退后端缓存，cached=true。
	quantOrderBookFetcher = func(context.Context) (*jdfinance.OrderBook, error) {
		return nil, errors.New("context deadline exceeded")
	}
	book, cached, savedAt, err := OrderBookWithFallback(context.Background())
	if err != nil {
		t.Fatalf("有缓存时不应报错: %v", err)
	}
	if !cached || book == nil || book.At != stored.At || savedAt.IsZero() {
		t.Fatalf("未回退到后端缓存: cached=%v book=%+v savedAt=%v", cached, book, savedAt)
	}
}

func TestCachedOrderBookStaleOnlyDisplays(t *testing.T) {
	fresh := &QuantBookFlow{
		BiasText:    "买盘略厚",
		OBI2:        0.30,
		BuyNear:     30,
		SellNear:    10,
		Cached:      true,
		CachedAtMs:  time.Now().Add(-10 * time.Minute).UnixMilli(),
		CacheAgeMin: 10,
	}
	ctxFresh := &QuantMarketContext{Book: fresh}
	fuseQuantContext(ctxFresh)
	if ctxFresh.Bias != 1 {
		t.Fatalf("新鲜缓存应参与打分, bias=%d", ctxFresh.Bias)
	}
	if len(ctxFresh.BiasItems) == 0 || ctxFresh.BiasItems[0].Delta != 1 {
		t.Fatalf("新鲜缓存明细不符: %+v", ctxFresh.BiasItems)
	}

	stale := &QuantBookFlow{
		BiasText:    "买盘略厚",
		OBI2:        0.30,
		BuyNear:     30,
		SellNear:    10,
		Cached:      true,
		CachedAtMs:  time.Now().Add(-100 * time.Hour).UnixMilli(),
		CacheAgeMin: 6000,
		Stale:       true,
	}
	ctxStale := &QuantMarketContext{Book: stale}
	fuseQuantContext(ctxStale)
	if ctxStale.Bias != 0 {
		t.Fatalf("过期缓存不应计分, bias=%d", ctxStale.Bias)
	}
	if len(ctxStale.BiasItems) == 0 || ctxStale.BiasItems[0].Delta != 0 {
		t.Fatalf("过期缓存明细应标不计分: %+v", ctxStale.BiasItems)
	}
}
