// Package market 提供数字资产市场 USDⓈ-M 永续/线性期权公开行情代理与盘面分析数据。
// 不持有任何交易所密钥、不自动下单；只做公开行情读取、指标计算与数据整理。
package market

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"
)

// Error 统一业务错误，handler 层据此映射 HTTP 状态与错误码。
type Error struct {
	Status  int
	Code    string
	Message string
}

func (e *Error) Error() string { return e.Message }

func badRequest(msg string) error {
	return &Error{Status: 400, Code: "bad_request", Message: msg}
}

func upstreamError(msg string) error {
	return &Error{Status: 502, Code: "market_upstream", Message: msg}
}

// SymbolInfo 预置交易品种。
type SymbolInfo struct {
	Symbol string `json:"symbol"`
	Name   string `json:"name"`
}

// Presets 与看盘常用品种对齐；也允许输入自定义数字资产市场 U 本位永续代码。
var Presets = []SymbolInfo{
	{Symbol: "XAUUSDT", Name: "黄金"},
	{Symbol: "XAGUSDT", Name: "白银"},
	{Symbol: "BTCUSDT", Name: "比特币"},
	{Symbol: "ETHUSDT", Name: "以太坊"},
	{Symbol: "SOLUSDT", Name: "Solana"},
	{Symbol: "BNBUSDT", Name: "BNB"},
	{Symbol: "XRPUSDT", Name: "XRP"},
	{Symbol: "DOGEUSDT", Name: "狗狗币"},
}

// Intervals 支持的 K 线周期。
var Intervals = []string{"5m", "15m", "30m", "1h", "4h", "1d"}

var intervalSeconds = map[string]int64{
	"5m": 300, "15m": 900, "30m": 1800, "1h": 3600, "4h": 14400, "1d": 86400,
}

// Candle 单根 K 线，T 为开盘 UTC 秒。
type Candle struct {
	T                   int64   `json:"t"`
	Open                float64 `json:"open"`
	High                float64 `json:"high"`
	Low                 float64 `json:"low"`
	Close               float64 `json:"close"`
	Volume              float64 `json:"volume"`
	QuoteVolume         float64 `json:"quote_volume,omitempty"`
	Trades              int64   `json:"trades,omitempty"`
	TakerBuyVolume      float64 `json:"taker_buy_volume,omitempty"`
	TakerBuyQuoteVolume float64 `json:"taker_buy_quote_volume,omitempty"`
}

// Indicators 基于已收盘 K 线计算的技术指标。
type Indicators struct {
	ATR           float64 `json:"atr"`
	EMA20         float64 `json:"ema20"`
	MA5           float64 `json:"ma5"`
	MA10          float64 `json:"ma10"`
	MarketCycle   string  `json:"market_cycle"`
	Support       float64 `json:"support"`
	Resistance    float64 `json:"resistance"`
	VolatilityPct float64 `json:"volatility_pct"`
	ChangePct     float64 `json:"change_pct"`
}

// BarsResult K 线查询结果：已收盘 bars + 当前未收盘 forming。
type BarsResult struct {
	Symbol     string     `json:"symbol"`
	Interval   string     `json:"interval"`
	Bars       []Candle   `json:"bars"`
	Forming    *Candle    `json:"forming,omitempty"`
	Indicators Indicators `json:"indicators"`
	Source     string     `json:"source"`
	AsOfMs     int64      `json:"as_of_ms"`
}

// StateResult 看盘页一次轮询所需的聚合快照。
type StateResult struct {
	Symbol         string           `json:"symbol"`
	Name           string           `json:"name"`
	Interval       string           `json:"interval"`
	IntervalSec    int64            `json:"interval_sec"`
	BigInterval    string           `json:"big_interval"`
	BigIntervalSec int64            `json:"big_interval_sec"`
	Source         string           `json:"source"`
	Price          float64          `json:"price"`
	PriceTimeMs    int64            `json:"price_time_ms"`
	ChangePct      float64          `json:"change_pct"`
	Change24hPct   *float64         `json:"change_24h_pct"`
	Bars           []Candle         `json:"bars"`
	Forming        *Candle          `json:"forming,omitempty"`
	Indicators     Indicators       `json:"indicators"`
	BigBars        []Candle         `json:"big_bars,omitempty"`
	BigForming     *Candle          `json:"big_forming,omitempty"`
	BigIndicators  *Indicators      `json:"big_indicators,omitempty"`
	Orderflow      *OrderflowResult `json:"orderflow,omitempty"`
	Heat           *HeatPayload     `json:"heat,omitempty"`
	AI             *AIJobState      `json:"ai,omitempty"`
	Warnings       []string         `json:"warnings,omitempty"`
	AsOfMs         int64            `json:"as_of_ms"`
}

type klineCacheEntry struct {
	expires time.Time
	raw     [][]any
}

type tickerSnapshot struct {
	lastPrice float64
	changePct *float64
	quoteVol  float64
}

type tickerCacheEntry struct {
	expires time.Time
	snap    tickerSnapshot
}

// Service 行情服务：带短缓存，避免客户端高频轮询直接打满数字资产公开接口。
type Service struct {
	fapiBase string
	eapiBase string
	client   *http.Client

	mu          sync.Mutex
	klineCache  map[string]klineCacheEntry
	tickerCache map[string]tickerCacheEntry
	flowCache   map[string]flowCacheEntry
	optionsInfo cacheAny
	heat        *HeatStore
}

type cacheAny struct {
	expires time.Time
	data    any
}

// NewService 创建行情服务；支持用环境变量覆盖数字资产市场基址（便于本地测试/私有代理）。
func NewService() *Service {
	fapi := strings.TrimRight(envOr("SN_MARKET_FAPI_BASE", "https://fapi.binance.com"), "/")
	eapi := strings.TrimRight(envOr("SN_MARKET_EAPI_BASE", "https://eapi.binance.com"), "/")
	return newService(fapi, eapi)
}

func newService(fapi, eapi string) *Service {
	s := &Service{
		fapiBase:    strings.TrimRight(fapi, "/"),
		eapiBase:    strings.TrimRight(eapi, "/"),
		client:      &http.Client{Timeout: 12 * time.Second},
		klineCache:  make(map[string]klineCacheEntry),
		tickerCache: make(map[string]tickerCacheEntry),
		flowCache:   make(map[string]flowCacheEntry),
	}
	s.heat = NewHeatStore(s)
	return s
}

func envOr(key, def string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return def
}

// NormalizeSymbol 规范化并校验品种代码。
func NormalizeSymbol(raw string) (string, error) {
	sym := strings.ToUpper(strings.TrimSpace(raw))
	if sym == "" {
		return "", badRequest("请填写交易品种代码")
	}
	if len(sym) < 4 || len(sym) > 20 {
		return "", badRequest("交易品种代码长度不正确，例如 XAUUSDT、BTCUSDT")
	}
	for _, r := range sym {
		if !((r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9')) {
			return "", badRequest("交易品种代码只能包含字母和数字")
		}
	}
	return sym, nil
}

// NormalizeInterval 规范化并校验周期。
func NormalizeInterval(raw string) (string, error) {
	iv := strings.ToLower(strings.TrimSpace(raw))
	if iv == "" {
		iv = "15m"
	}
	if _, ok := intervalSeconds[iv]; !ok {
		return "", badRequest("不支持的周期，可用：" + strings.Join(Intervals, " / "))
	}
	return iv, nil
}

// IntervalSeconds 返回周期对应的秒数。
func IntervalSeconds(interval string) int64 {
	if sec, ok := intervalSeconds[interval]; ok {
		return sec
	}
	return 900
}

// BigInterval 主图周期对应的大周期参考。
func BigInterval(interval string) string {
	switch interval {
	case "5m", "15m", "30m":
		return "1h"
	case "1h", "4h":
		return "1d"
	default:
		return interval
	}
}

// SymbolName 返回预置中文名，未知品种返回代码本身。
func SymbolName(symbol string) string {
	for _, p := range Presets {
		if p.Symbol == symbol {
			return p.Name
		}
	}
	return symbol
}

func floatVal(v any) (float64, bool) {
	switch x := v.(type) {
	case json.Number:
		f, err := x.Float64()
		if err == nil {
			return f, true
		}
	case float64:
		return x, true
	case float32:
		return float64(x), true
	case int:
		return float64(x), true
	case int64:
		return float64(x), true
	case string:
		if f, err := strconv.ParseFloat(strings.TrimSpace(x), 64); err == nil {
			return f, true
		}
	case *float64:
		if x != nil {
			return *x, true
		}
	case *int64:
		if x != nil {
			return float64(*x), true
		}
	}
	return 0, false
}

func floatOr0(v any) float64 {
	if f, ok := floatVal(v); ok {
		return f
	}
	return 0
}

func int64Val(v any) int64 {
	if f, ok := floatVal(v); ok {
		return int64(f)
	}
	return 0
}

func strVal(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	return ""
}

func numPtr(v any) *float64 {
	f, ok := floatVal(v)
	if !ok {
		return nil
	}
	return &f
}

func int64Ptr(v any) *int64 {
	f, ok := floatVal(v)
	if !ok {
		return nil
	}
	n := int64(f)
	return &n
}

func arrVal(v any) []any {
	if a, ok := v.([]any); ok {
		return a
	}
	return nil
}

func mapVal(v any) map[string]any {
	if m, ok := v.(map[string]any); ok {
		return m
	}
	return nil
}

// getJSONAny 请求数字资产公开接口并解码为通用 JSON；带一次重试与中文错误归一。
func (s *Service) getJSONAny(ctx context.Context, base, path string, params url.Values) (any, error) {
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		if err := ctx.Err(); err != nil {
			return nil, contextError(err)
		}
		u := strings.TrimRight(base, "/") + path
		if len(params) > 0 {
			u += "?" + params.Encode()
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
		if err != nil {
			return nil, upstreamError("构造行情请求失败：" + err.Error())
		}
		req.Header.Set("User-Agent", "stickykee-market/1.0")
		req.Header.Set("Accept", "application/json")
		resp, err := s.client.Do(req)
		if err != nil {
			lastErr = err
			if attempt == 0 {
				select {
				case <-ctx.Done():
					return nil, contextError(ctx.Err())
				case <-time.After(350 * time.Millisecond):
				}
				continue
			}
			break
		}
		body, readErr := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
		resp.Body.Close()
		if readErr != nil {
			lastErr = readErr
			if attempt == 0 {
				continue
			}
			break
		}
		if resp.StatusCode == http.StatusOK {
			dec := json.NewDecoder(bytes.NewReader(body))
			dec.UseNumber()
			var out any
			if err := dec.Decode(&out); err != nil {
				return nil, upstreamError("币安返回数据格式异常")
			}
			return out, nil
		}
		if resp.StatusCode == 403 || resp.StatusCode == 451 {
			return nil, &Error{Status: 502, Code: "market_unavailable", Message: "币安行情接口当前不可用（可能受地区或网络限制），请检查服务端外网访问"}
		}
		if resp.StatusCode >= 500 {
			lastErr = upstreamError(fmt.Sprintf("币安接口暂时不可用（HTTP %d）", resp.StatusCode))
			if attempt == 0 {
				select {
				case <-ctx.Done():
					return nil, contextError(ctx.Err())
				case <-time.After(350 * time.Millisecond):
				}
				continue
			}
			break
		}
		var eb struct {
			Code int    `json:"code"`
			Msg  string `json:"msg"`
		}
		_ = json.Unmarshal(body, &eb)
		if eb.Code == -1121 || strings.Contains(strings.ToLower(eb.Msg), "invalid symbol") {
			return nil, &Error{Status: 400, Code: "invalid_symbol", Message: "无效的交易品种，请检查代码（如 XAUUSDT、BTCUSDT）"}
		}
		if strings.EqualFold(strings.TrimSpace(eb.Msg), "invalid interval") {
			return nil, &Error{Status: 400, Code: "bad_request", Message: "不支持的 K 线周期"}
		}
		if eb.Msg != "" {
			return nil, upstreamError("币安接口返回错误：" + eb.Msg)
		}
		return nil, upstreamError(fmt.Sprintf("币安接口返回 HTTP %d", resp.StatusCode))
	}
	if err := ctx.Err(); err != nil {
		return nil, contextError(err)
	}
	var netErr interface{ Timeout() bool }
	if errors.As(lastErr, &netErr) && netErr.Timeout() {
		return nil, &Error{Status: 504, Code: "market_timeout", Message: "行情请求超时，请稍后重试"}
	}
	if lastErr != nil {
		if _, ok := lastErr.(*Error); ok {
			return nil, lastErr
		}
		return nil, upstreamError("无法连接币安行情服务，请检查服务器外网访问与 DNS：" + lastErr.Error())
	}
	return nil, upstreamError("行情请求失败")
}

func contextError(err error) error {
	if errors.Is(err, context.DeadlineExceeded) {
		return &Error{Status: 504, Code: "market_timeout", Message: "行情请求超时，请稍后重试"}
	}
	return &Error{Status: 502, Code: "market_upstream", Message: "行情请求已取消"}
}

func (s *Service) fetchKlinesRaw(ctx context.Context, symbol, interval string, limit int, endTimeMs int64) ([][]any, error) {
	if limit <= 0 {
		limit = 120
	}
	if limit > 1500 {
		limit = 1500
	}
	params := url.Values{}
	params.Set("symbol", symbol)
	params.Set("interval", interval)
	params.Set("limit", strconv.Itoa(limit))
	if endTimeMs > 0 {
		params.Set("endTime", strconv.FormatInt(endTimeMs, 10))
	}
	v, err := s.getJSONAny(ctx, s.fapiBase, "/fapi/v1/klines", params)
	if err != nil {
		return nil, err
	}
	arr := arrVal(v)
	raw := make([][]any, 0, len(arr))
	for _, row := range arr {
		if r := arrVal(row); len(r) >= 6 {
			raw = append(raw, r)
		}
	}
	return raw, nil
}

func (s *Service) cachedKlines(ctx context.Context, symbol, interval string, limit int) ([][]any, error) {
	key := symbol + "|" + interval + "|" + strconv.Itoa(limit)
	now := time.Now()
	s.mu.Lock()
	if e, ok := s.klineCache[key]; ok && now.Before(e.expires) {
		raw := e.raw
		s.mu.Unlock()
		return raw, nil
	}
	s.mu.Unlock()
	raw, err := s.fetchKlinesRaw(ctx, symbol, interval, limit, 0)
	if err != nil {
		return nil, err
	}
	s.mu.Lock()
	if len(s.klineCache) > 300 {
		for k, e := range s.klineCache {
			if now.After(e.expires) {
				delete(s.klineCache, k)
			}
		}
	}
	s.klineCache[key] = klineCacheEntry{expires: now.Add(2 * time.Second), raw: raw}
	s.mu.Unlock()
	return raw, nil
}

func decodeKlines(raw [][]any, limit int, nowMs int64) ([]Candle, *Candle) {
	closed := make([]Candle, 0, len(raw))
	var forming *Candle
	for _, k := range raw {
		if len(k) < 6 {
			continue
		}
		bar := Candle{
			T:      int64Val(k[0]) / 1000,
			Open:   floatOr0(k[1]),
			High:   floatOr0(k[2]),
			Low:    floatOr0(k[3]),
			Close:  floatOr0(k[4]),
			Volume: floatOr0(k[5]),
		}
		closeTime := int64Val(k[6])
		if len(k) > 7 {
			bar.QuoteVolume = floatOr0(k[7])
		}
		if len(k) > 8 {
			bar.Trades = int64Val(k[8])
		}
		if len(k) > 9 {
			bar.TakerBuyVolume = floatOr0(k[9])
		}
		if closeTime >= nowMs {
			c := bar
			forming = &c
			continue
		}
		if len(k) > 10 {
			bar.TakerBuyQuoteVolume = floatOr0(k[10])
		}
		closed = append(closed, bar)
	}
	if limit > 0 && len(closed) > limit {
		closed = closed[len(closed)-limit:]
	}
	return closed, forming
}

// GetBars 读取指定品种/周期 K 线并计算指标；多取 60 根仅用于指标预热。
func (s *Service) GetBars(ctx context.Context, symbol, interval string, limit int) (*BarsResult, error) {
	sym, err := NormalizeSymbol(symbol)
	if err != nil {
		return nil, err
	}
	iv, err := NormalizeInterval(interval)
	if err != nil {
		return nil, err
	}
	if limit <= 0 {
		limit = 120
	}
	if limit > 300 {
		limit = 300
	}
	raw, err := s.cachedKlines(ctx, sym, iv, limit+61)
	if err != nil {
		return nil, err
	}
	nowMs := time.Now().UnixMilli()
	closed, forming := decodeKlines(raw, 0, nowMs)
	if len(closed) == 0 {
		return nil, &Error{Status: 502, Code: "market_upstream", Message: "币安暂无可用的已收盘 K 线，请稍后重试"}
	}
	ind := ComputeIndicators(closed)
	outBars := closed
	if len(outBars) > limit {
		outBars = outBars[len(outBars)-limit:]
	}
	return &BarsResult{
		Symbol:     sym,
		Interval:   iv,
		Bars:       outBars,
		Forming:    forming,
		Indicators: ind,
		Source:     "binance",
		AsOfMs:     nowMs,
	}, nil
}

func (s *Service) getTicker(ctx context.Context, symbol string) (tickerSnapshot, error) {
	now := time.Now()
	s.mu.Lock()
	if e, ok := s.tickerCache[symbol]; ok && now.Before(e.expires) {
		snap := e.snap
		s.mu.Unlock()
		return snap, nil
	}
	s.mu.Unlock()
	params := url.Values{}
	params.Set("symbol", symbol)
	v, err := s.getJSONAny(ctx, s.fapiBase, "/fapi/v1/ticker/24hr", params)
	if err != nil {
		return tickerSnapshot{}, err
	}
	m := mapVal(v)
	if m == nil {
		return tickerSnapshot{}, upstreamError("币安 24h 行情格式异常")
	}
	snap := tickerSnapshot{
		lastPrice: floatOr0(m["lastPrice"]),
		changePct: numPtr(m["priceChangePercent"]),
		quoteVol:  floatOr0(m["quoteVolume"]),
	}
	if snap.lastPrice <= 0 {
		return tickerSnapshot{}, upstreamError("币安未返回有效最新价")
	}
	s.mu.Lock()
	if len(s.tickerCache) > 100 {
		for k, e := range s.tickerCache {
			if now.After(e.expires) {
				delete(s.tickerCache, k)
			}
		}
	}
	s.tickerCache[symbol] = tickerCacheEntry{expires: now.Add(2 * time.Second), snap: snap}
	s.mu.Unlock()
	return snap, nil
}

// GetPrice 返回最新价（短缓存）。
func (s *Service) GetPrice(ctx context.Context, symbol string) (float64, error) {
	price, _, err := s.GetQuote(ctx, symbol)
	return price, err
}

// GetQuote 返回最新价与 24h 涨跌幅（可空），供黄金对比等轻量场景使用。
func (s *Service) GetQuote(ctx context.Context, symbol string) (float64, *float64, error) {
	sym, err := NormalizeSymbol(symbol)
	if err != nil {
		return 0, nil, err
	}
	snap, err := s.getTicker(ctx, sym)
	if err != nil {
		return 0, nil, err
	}
	var chg *float64
	if snap.changePct != nil {
		v := *snap.changePct
		chg = &v
	}
	return snap.lastPrice, chg, nil
}

// GetState 获取看盘聚合快照：主/大周期 K 线、指标、24h 涨跌与衍生品结构。
func (s *Service) GetState(ctx context.Context, symbol, interval string, includeFlow bool, includeHeat bool) (*StateResult, error) {
	sym, err := NormalizeSymbol(symbol)
	if err != nil {
		return nil, err
	}
	iv, err := NormalizeInterval(interval)
	if err != nil {
		return nil, err
	}
	bigIv := BigInterval(iv)
	state := &StateResult{
		Symbol:         sym,
		Name:           SymbolName(sym),
		Interval:       iv,
		IntervalSec:    IntervalSeconds(iv),
		BigInterval:    bigIv,
		BigIntervalSec: IntervalSeconds(bigIv),
		Source:         "binance",
		AsOfMs:         time.Now().UnixMilli(),
	}
	var wg sync.WaitGroup
	var mainRes *BarsResult
	var mainErr error
	var bigRes *BarsResult
	var bigErr error
	var ticker tickerSnapshot
	var tickerErr error
	var flow *OrderflowResult
	var heat *HeatPayload

	wg.Add(1)
	go func() {
		defer wg.Done()
		mainRes, mainErr = s.GetBars(ctx, sym, iv, 150)
	}()
	if bigIv != iv {
		wg.Add(1)
		go func() {
			defer wg.Done()
			bigRes, bigErr = s.GetBars(ctx, sym, bigIv, 80)
		}()
	}
	wg.Add(1)
	go func() {
		defer wg.Done()
		ticker, tickerErr = s.getTicker(ctx, sym)
	}()
	if includeFlow {
		wg.Add(1)
		go func() {
			defer wg.Done()
			res := s.GetOrderflow(ctx, sym, iv)
			flow = &res
		}()
	}
	if includeHeat {
		wg.Add(1)
		go func() {
			defer wg.Done()
			if hp, herr := s.GetHeat(ctx, sym, 60, 180); herr == nil {
				heat = hp
			}
		}()
	}
	wg.Wait()
	if mainErr != nil {
		return nil, mainErr
	}

	state.Bars = mainRes.Bars
	state.Forming = mainRes.Forming
	state.Indicators = mainRes.Indicators
	if bigRes != nil {
		state.BigBars = bigRes.Bars
		state.BigForming = bigRes.Forming
		bi := bigRes.Indicators
		state.BigIndicators = &bi
	} else if bigErr != nil {
		state.Warnings = append(state.Warnings, "大周期 "+bigIv+" 行情获取失败")
	}
	state.Orderflow = flow
	state.Heat = heat

	if tickerErr == nil && ticker.lastPrice > 0 {
		state.Price = ticker.lastPrice
		state.PriceTimeMs = time.Now().UnixMilli()
		state.Change24hPct = ticker.changePct
	} else {
		if tickerErr != nil {
			state.Warnings = append(state.Warnings, "24h 行情获取失败")
		}
		if mainRes.Forming != nil {
			state.Price = mainRes.Forming.Close
		} else if len(mainRes.Bars) > 0 {
			state.Price = mainRes.Bars[len(mainRes.Bars)-1].Close
		}
		state.PriceTimeMs = time.Now().UnixMilli()
	}
	state.ChangePct = mainRes.Indicators.ChangePct
	return state, nil
}
