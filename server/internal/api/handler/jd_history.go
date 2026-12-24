package handler

import (
	"context"
	"math"
	"net/http"
	"sort"
	"strings"
	"time"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/jdfinance"
)

// 京东金融积存金价格走势（供 App 复刻京东金融走势图）。
//
// 上游 cfGetPriceTrendChart 一次返回整段秒级报价点位（回溯一年可达数万条），
// 直接下发给手机既浪费流量，也让 Canvas 逐点描线掉帧。这里在服务端统一处理三件事：
//  1. 按 range 换算回看天数与目标点数上限；
//  2. 用 LTTB（Largest-Triangle-Three-Buckets）保形降采样 —— 时间序列可视化的
//     主流算法，能保留峰谷与转折形态，比等距取点更不容易把尖顶抹平；
//  3. 顺带挑出区间最高/最低点，供图上 LIKE 京东那样的红绿气泡标注。
//
// 报价只取买入价/卖出价两个口径，与上游 priceType 对齐，不自行合成中间价。

// jdTrendCacheTTL 走势缓存时长：上游报价按分钟级更新，一分钟内重复进入页面直接命中。
const jdTrendCacheTTL = 60 * time.Second

// jdTrendMaxPoints 单次下发的最大点位数量。
const jdTrendMaxPoints = 600

// jdTrendRange 一个走势周期的时间口径。
type jdTrendRange struct {
	Label string // 与 App 周期条一致的展示名
	Days  int    // 回溯自然日
	Max   int    // 目标点位上限
	DayK  bool   // 是否按自然日聚合成 OHLC（京东「日K」）
	// Period 每日历史价的上游周期（w/m/q/h/y）。为空表示该周期走当天分时接口。
	Period string
	// Bars 日K 最多下发的柱数（手机屏宽放不下更多）。
	Bars int
}

// jdTrendRanges 周期表：与京东金融 App 的「实时 / 近一月 / 近半年 / 近一年 / 日K」对齐。
//
// 实时走 cfGetPriceTrendChart（当天分钟级分时）；其余四个周期走 historyPrices，
// 上游按 period 返回「每天一个价」——这正是此前四个周期全都退化成一当天曲线的原因。
var jdTrendRanges = map[string]jdTrendRange{
	"realtime": {Label: "实时", Days: 1, Max: 720},
	"1m":       {Label: "近一月", Days: 30, Max: 420, Period: "m"},
	"6m":       {Label: "近半年", Days: 183, Max: 460, Period: "h"},
	"1y":       {Label: "近一年", Days: 365, Max: 500, Period: "y"},
	"dayk":     {Label: "日K", Days: 183, Max: 126, DayK: true, Period: "h", Bars: 120},
}

// jdTrendPoint 走势点位。
type jdTrendPoint struct {
	T     int64   `json:"t"`
	Price float64 `json:"price"`
}

// jdTrendBar 日 K 柱（由点位按自然日聚合，非交易所逐笔）。
type jdTrendBar struct {
	T     int64   `json:"t"`
	Open  float64 `json:"open"`
	High  float64 `json:"high"`
	Low   float64 `json:"low"`
	Close float64 `json:"close"`
}

// jdTrendCacheEntry 走势缓存项。
type jdTrendCacheEntry struct {
	at   time.Time
	body map[string]any
}

// History GET /jd/history?range=&type= 积存金价格走势。
//
// range: realtime | 1m | 6m | 1y | dayk，缺省 realtime
// type:  buy | sell，缺省 buy
func (h *JDFinance) History(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	cred, ok := h.loadCredential(r.Context(), ident.Username)
	if !ok {
		writeJdError(w, &jdfinance.Error{
			Status:  400,
			Code:    jdfinance.CodeNotConfigured,
			Message: "尚未配置京东金融凭证，请先填写 Cookie 并保存",
		})
		return
	}

	q := r.URL.Query()
	rangeKey := strings.ToLower(strings.TrimSpace(q.Get("range")))
	if rangeKey == "" {
		rangeKey = "realtime"
	}
	if rangeKey == "day" {
		rangeKey = "dayk"
	}
	spec, ok := jdTrendRanges[rangeKey]
	if !ok {
		WriteErr(w, 400, "bad_request", "range 仅支持 realtime / 1m / 6m / 1y / dayk")
		return
	}
	priceType := strings.ToLower(strings.TrimSpace(q.Get("type")))
	if priceType != "sell" {
		priceType = "buy"
	}

	cacheKey := ident.Username + "|" + rangeKey + "|" + priceType
	if body := h.cachedTrend(cacheKey); body != nil {
		WriteJSON(w, 200, body)
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), jdRequestTimeout)
	defer cancel()

	// 实时 = 当天分时；其余周期 = 每日历史价。两条上游口径不同，不能混用。
	var points []jdfinance.PricePoint
	var err error
	if spec.Period == "" {
		points, err = h.client.PriceHistory(ctx, cred.Cookie, spec.Days, priceType)
	} else {
		points, err = h.client.DailyPrices(ctx, cred.Cookie, spec.Period, priceType)
	}
	if err != nil {
		auditJD("history", ident.Username, "fail", "range", rangeKey, "reason", "upstream")
		writeJdError(w, err)
		return
	}

	now := time.Now().In(beijingZone())
	// 「实时」只看当天：上游按回溯天数返回，这里再按北京时间自然日切一刀。
	if rangeKey == "realtime" {
		dayStart := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, now.Location()).Unix()
		points = filterSince(points, dayStart)
	}
	if len(points) == 0 {
		auditJD("history", ident.Username, "fail", "range", rangeKey, "reason", "empty")
		WriteErr(w, 502, "upstream_empty", "京东金融「价格走势」当前区间没有报价点位")
		return
	}

	body := map[string]any{
		"range":       rangeKey,
		"label":       spec.Label,
		"type":        priceType,
		"generatedAt": time.Now().UnixMilli(),
		"source":      jdTrendSource(spec),
	}
	if spec.DayK {
		// 每日历史价只有收盘价，没有日内高低：开=前一交易日收盘，高低取开收极值，
		// 并显式标注 basis，App 据此说明口径，绝不冒充交易所逐笔 OHLC。
		bars := dailyCloseBars(points)
		if spec.Bars > 0 && len(bars) > spec.Bars {
			bars = bars[len(bars)-spec.Bars:]
		}
		body["basis"] = "daily-close"
		body["bars"] = bars
		body["count"] = len(bars)
		if len(bars) > 0 {
			body["first"] = jdTrendPoint{T: bars[0].T, Price: bars[0].Open}
			body["last"] = jdTrendPoint{T: bars[len(bars)-1].T, Price: bars[len(bars)-1].Close}
		}
	} else {
		sampled := lttb(points, spec.Max)
		body["points"] = sampled
		body["count"] = len(sampled)
		if len(sampled) > 0 {
			body["first"] = sampled[0]
			body["last"] = sampled[len(sampled)-1]
		}
	}
	// 极值点：图上红/绿气泡标注用，避免客户端再扫一遍。
	if hi, lo, ok := extremes(points); ok {
		body["high"] = hi
		body["low"] = lo
	}

	h.putTrend(cacheKey, body)
	auditJD("history", ident.Username, "ok", "range", rangeKey, "type", priceType, "raw", len(points))
	WriteJSON(w, 200, body)
}

// beijingZone 京东报价时区（北京时间）。
func beijingZone() *time.Location { return time.FixedZone("CST", 8*3600) }

// filterSince 保留时间戳不早于 since 的点位。
func filterSince(points []jdfinance.PricePoint, since int64) []jdfinance.PricePoint {
	out := make([]jdfinance.PricePoint, 0, len(points))
	for _, p := range points {
		if p.T >= since {
			out = append(out, p)
		}
	}
	return out
}

// extremes 区间最高价与最低价（同价取较早出现的点）。
func extremes(points []jdfinance.PricePoint) (jdTrendPoint, jdTrendPoint, bool) {
	if len(points) == 0 {
		return jdTrendPoint{}, jdTrendPoint{}, false
	}
	hi, lo := points[0], points[0]
	for _, p := range points {
		if p.Price > hi.Price {
			hi = p
		}
		if p.Price < lo.Price {
			lo = p
		}
	}
	return jdTrendPoint{T: hi.T, Price: hi.Price}, jdTrendPoint{T: lo.T, Price: lo.Price}, true
}

// lttb Largest-Triangle-Three-Buckets 降采样。
//
// 把序列切成 n 个等宽桶，每桶只保留与前后锚点构成三角形面积最大的点，
// 因此峰谷与转折会被优先保留；点数少于目标值时原样返回。
func lttb(points []jdfinance.PricePoint, threshold int) []jdTrendPoint {
	if threshold < 3 || len(points) <= threshold {
		out := make([]jdTrendPoint, 0, len(points))
		for _, p := range points {
			out = append(out, jdTrendPoint{T: p.T, Price: p.Price})
		}
		return out
	}

	n := len(points)
	out := make([]jdTrendPoint, 0, threshold)
	out = append(out, jdTrendPoint{T: points[0].T, Price: points[0].Price})

	every := float64(n-2) / float64(threshold-2)
	a := 0 // 上一个被选中的点下标
	for i := 0; i < threshold-2; i++ {
		// 下一个桶的平均点（作为三角形第三个顶点）
		avgStart := int(math.Floor(float64(i+1)*every)) + 1
		avgEnd := int(math.Floor(float64(i+2)*every)) + 1
		if avgEnd > n-1 {
			avgEnd = n - 1
		}
		if avgStart >= avgEnd {
			avgStart = avgEnd - 1
		}
		if avgStart < 0 {
			avgStart = 0
		}
		var avgT, avgP float64
		cnt := 0
		for j := avgStart; j < avgEnd; j++ {
			avgT += float64(points[j].T)
			avgP += points[j].Price
			cnt++
		}
		if cnt > 0 {
			avgT /= float64(cnt)
			avgP /= float64(cnt)
		}

		rangeStart := int(math.Floor(float64(i)*every)) + 1
		rangeEnd := int(math.Floor(float64(i+1)*every)) + 1
		if rangeEnd > n-1 {
			rangeEnd = n - 1
		}
		ax, ay := float64(points[a].T), points[a].Price
		bestArea := -1.0
		bestIdx := rangeStart
		for j := rangeStart; j < rangeEnd; j++ {
			area := math.Abs((ax-avgT)*(points[j].Price-ay)-(ax-float64(points[j].T))*(avgP-ay)) * 0.5
			if area > bestArea {
				bestArea = area
				bestIdx = j
			}
		}
		if bestIdx < 0 || bestIdx >= n {
			bestIdx = rangeStart
		}
		out = append(out, jdTrendPoint{T: points[bestIdx].T, Price: points[bestIdx].Price})
		a = bestIdx
	}

	out = append(out, jdTrendPoint{T: points[n-1].T, Price: points[n-1].Price})
	return out
}

// jdTrendSource 数据源口径说明（随响应下发，App 直接展示，避免文案与数据源脱节）。
func jdTrendSource(spec jdTrendRange) string {
	switch {
	case spec.DayK:
		return "京东金融积存金每日收盘价（日K由收盘价序列生成，开=前收）"
	case spec.Period == "":
		return "京东金融积存金当天分时报价"
	default:
		return "京东金融积存金每日历史价"
	}
}

// dailyCloseBars 把「每天一个收盘价」序列转成日K柱。
//
// 上游每日历史价只有收盘价，没有日内高低与成交量，因此这里只做纯派生：
// 收=当日收盘价，开=前一交易日收盘价（首根用自身收盘），高/低取开收极值。
// 不猜日内波动、不合成成交量，口径在响应里用 basis=daily-close 显式标注。
func dailyCloseBars(points []jdfinance.PricePoint) []jdTrendBar {
	loc := beijingZone()
	buckets := make(map[int64]float64, 128)
	keys := make([]int64, 0, 128)
	for _, p := range points {
		if p.Price <= 0 {
			continue
		}
		day := time.Unix(p.T, 0).In(loc)
		start := time.Date(day.Year(), day.Month(), day.Day(), 0, 0, 0, 0, loc).Unix()
		if _, ok := buckets[start]; !ok {
			keys = append(keys, start)
		}
		// 同一天多笔时取最后一笔（升序遍历，后写覆盖）
		buckets[start] = p.Price
	}
	sort.Slice(keys, func(i, j int) bool { return keys[i] < keys[j] })
	out := make([]jdTrendBar, 0, len(keys))
	prevClose := 0.0
	for _, k := range keys {
		close := buckets[k]
		open := prevClose
		if open <= 0 {
			open = close
		}
		high, low := open, close
		if close > open {
			high, low = close, open
		}
		out = append(out, jdTrendBar{T: k, Open: open, High: high, Low: low, Close: close})
		prevClose = close
	}
	return out
}

// cachedTrend 读取未过期的走势缓存。
func (h *JDFinance) cachedTrend(key string) map[string]any {
	h.trendMu.Lock()
	defer h.trendMu.Unlock()
	entry, ok := h.trendCache[key]
	if !ok || time.Since(entry.at) > jdTrendCacheTTL {
		return nil
	}
	return entry.body
}

// putTrend 写入走势缓存，并顺带清理过期项，避免长期运行后 map 无界增长。
func (h *JDFinance) putTrend(key string, body map[string]any) {
	h.trendMu.Lock()
	defer h.trendMu.Unlock()
	if h.trendCache == nil {
		h.trendCache = make(map[string]jdTrendCacheEntry)
	}
	for k, v := range h.trendCache {
		if time.Since(v.at) > jdTrendCacheTTL {
			delete(h.trendCache, k)
		}
	}
	h.trendCache[key] = jdTrendCacheEntry{at: time.Now(), body: body}
}
