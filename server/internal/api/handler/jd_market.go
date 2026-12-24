package handler

// 行情数据接口：期市速览 / 交易挂单时段 / 内外盘价差 / 黄金 ETF。
//
// 设计约束（与量化口径相关，改动前先读）：
//   - 这些接口只用公开、免登录的数据源，不读用户凭据，因此不按账号隔离，
//     也不参与「未配置京东凭证」的拦截；
//   - 所有字段都来自上游原始响应，不做插值、不补零、不造点：
//     上游没给的分钟点就直接缺，宁可图上断线也不编数据；
//   - 缓存只为省上游调用（期市/时段 30s，价差序列 60s），过期即重取。

import (
	"context"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/market"
	"stickykee/server/internal/quotes"
)

const (
	jdMarketTTL    = 30 * time.Second
	jdSpreadTTL    = 60 * time.Second
	jdOrderBookTTL = 60 * time.Second
	// jdSpreadMaxPoints 序列降采样上限：665 个分钟点在手机上画满无意义，压到 320。
	jdSpreadMaxPoints = 320
)

// MarketData 公开行情 handler。
type MarketData struct {
	jd  *jdfinance.Client
	etf *quotes.Client

	mu    sync.Mutex
	cache map[string]marketCacheEntry
}

type marketCacheEntry struct {
	at   time.Time
	body map[string]any
}

// NewMarketData 构造行情 handler（无状态依赖，可直接 new）。
func NewMarketData() *MarketData {
	return &MarketData{
		jd:    jdfinance.NewClient(),
		etf:   quotes.NewClient(),
		cache: make(map[string]marketCacheEntry),
	}
}

func (h *MarketData) take(key string, ttl time.Duration) map[string]any {
	h.mu.Lock()
	defer h.mu.Unlock()
	if e, ok := h.cache[key]; ok && time.Since(e.at) < ttl {
		return e.body
	}
	return nil
}

func (h *MarketData) put(key string, body map[string]any) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if len(h.cache) > 64 {
		for k, e := range h.cache {
			if time.Since(e.at) > 5*time.Minute {
				delete(h.cache, k)
			}
		}
	}
	h.cache[key] = marketCacheEntry{at: time.Now(), body: body}
}

// Overview GET /jd/market
//
// 返回期市速览（沪金/沪银/原油等）+ 当前交易/挂单窗口。
// 两者任一失败都不影响另一个：分别给 error 字段，前端按部分可用渲染。
func (h *MarketData) Overview(w http.ResponseWriter, r *http.Request) {
	if body := h.take("overview", jdMarketTTL); body != nil {
		WriteJSON(w, 200, body)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()

	body := map[string]any{
		"generatedAt": time.Now().UnixMilli(),
		"source":      "jd-gold-h5",
	}
	if items, err := h.jd.MarketQuotes(ctx); err != nil {
		body["quotesError"] = err.Error()
	} else {
		body["quotes"] = items
	}
	if win, err := h.jd.TradeWindows(ctx); err != nil {
		body["tradeError"] = err.Error()
	} else {
		body["trade"] = win
	}
	_, hasQuotes := body["quotes"]
	_, hasTrade := body["trade"]
	if !hasQuotes && !hasTrade {
		WriteErr(w, 502, "upstream_unavailable", "期市行情与交易时段均获取失败，请稍后重试")
		return
	}
	h.put("overview", body)
	WriteJSON(w, 200, body)
}

// Spread GET /jd/spread
//
// 同一时间轴上的伦敦金、上金所 AU9999 与内外价差（AU9999 - 伦敦金），
// 量化里用来判断国内溢价/折价与回归机会。
func (h *MarketData) Spread(w http.ResponseWriter, r *http.Request) {
	if body := h.take("spread", jdSpreadTTL); body != nil {
		WriteJSON(w, 200, body)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()

	series, err := h.jd.GoldSpreadSeries(ctx)
	if err != nil {
		writeJdError(w, err)
		return
	}
	london := downsampleGold(series.London, jdSpreadMaxPoints)
	au9999 := downsampleGold(series.Au9999, jdSpreadMaxPoints)
	spreads := downsampleGold(series.Spread, jdSpreadMaxPoints)

	body := map[string]any{
		"start":       series.Start,
		"end":         series.End,
		"middle":      series.Middle,
		"london":      london,
		"au9999":      au9999,
		"spread":      spreads,
		"count":       len(spreads),
		"generatedAt": time.Now().UnixMilli(),
		"source":      "jd-gold-h5",
	}
	if len(spreads) > 0 {
		body["last"] = spreads[len(spreads)-1]
		body["min"] = minGold(spreads)
		body["max"] = maxGold(spreads)
		body["avg"] = avgGold(spreads)
	}
	h.put("spread", body)
	WriteJSON(w, 200, body)
}

// OrderBook GET /jd/orderbook
//
// 京东金融「挂单报告」：全市场按价格档的买卖挂单分布（免登录）。
// 上游一张快照约 20 分钟一档，缓存 60s 只为挡住并发重复拉取；
// 实时拉取失败时回退到后端持久化缓存（market 包每 2 分钟定时刷新并覆盖）。
func (h *MarketData) OrderBook(w http.ResponseWriter, r *http.Request) {
	if body := h.take("orderbook", jdOrderBookTTL); body != nil {
		WriteJSON(w, 200, body)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 6*time.Second)
	defer cancel()

	// 实时优先；失败时回退后端最近保存的快照（后台定时刷新并覆盖），
	// 并在响应里显式标注 cached / savedAt，App 据此显示「后端缓存」。
	book, cached, savedAt, err := market.OrderBookWithFallback(ctx)
	if err != nil {
		writeJdError(w, err)
		return
	}
	body := map[string]any{
		"book":        book,
		"generatedAt": time.Now().UnixMilli(),
		"source":      "jd-opdataapi",
		"cached":      cached,
	}
	if cached {
		body["source"] = "backend-cache"
		if !savedAt.IsZero() {
			body["savedAt"] = savedAt.UnixMilli()
		}
	}
	h.put("orderbook", body)
	WriteJSON(w, 200, body)
}

// ETF GET /market/etf?code=518880&days=120
//
// 场内黄金 ETF 实时快照 + 日 K（东方财富公开接口）。
// days=0 时只回快照，省一次上游调用。
func (h *MarketData) ETF(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	code := strings.TrimSpace(q.Get("code"))
	if code == "" {
		code = "518880"
	}
	days := 120
	if raw := strings.TrimSpace(q.Get("days")); raw != "" {
		if v, err := strconv.Atoi(raw); err == nil {
			days = v
		}
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()

	quote, err := h.etf.Quote(ctx, code)
	if err != nil {
		WriteErr(w, 502, "upstream_unavailable", err.Error())
		return
	}
	body := map[string]any{
		"quote":       quote,
		"generatedAt": time.Now().UnixMilli(),
		"source":      "eastmoney",
	}
	if days > 0 {
		if bars, err := h.etf.DailyBars(ctx, code, days); err != nil {
			body["barsError"] = err.Error()
		} else {
			body["bars"] = bars
			body["count"] = len(bars)
		}
	}
	WriteJSON(w, 200, body)
}

// downsampleGold 均匀抽稀到至多 max 个点，保留首尾点。
//
// 价差序列是分钟级等距序列，均匀抽稀足以保留形态；不做 LTTB 是因为
// 三条序列必须共用同一批下标，否则伦敦金与 AU9999 会错位。
func downsampleGold(points []jdfinance.GoldPoint, max int) []jdfinance.GoldPoint {
	if max <= 2 || len(points) <= max {
		return points
	}
	out := make([]jdfinance.GoldPoint, 0, max)
	step := float64(len(points)-1) / float64(max-1)
	for i := 0; i < max; i++ {
		idx := int(float64(i)*step + 0.5)
		if idx >= len(points) {
			idx = len(points) - 1
		}
		out = append(out, points[idx])
	}
	return out
}

func minGold(points []jdfinance.GoldPoint) jdfinance.GoldPoint {
	out := points[0]
	for _, p := range points[1:] {
		if p.V < out.V {
			out = p
		}
	}
	return out
}

func maxGold(points []jdfinance.GoldPoint) jdfinance.GoldPoint {
	out := points[0]
	for _, p := range points[1:] {
		if p.V > out.V {
			out = p
		}
	}
	return out
}

func avgGold(points []jdfinance.GoldPoint) float64 {
	if len(points) == 0 {
		return 0
	}
	sum := 0.0
	for _, p := range points {
		sum += p.V
	}
	return sum / float64(len(points))
}
