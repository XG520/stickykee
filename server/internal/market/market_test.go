package market

import (
	"context"
	"encoding/json"
	"fmt"
	"math"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func makeBars(n int, start, step float64) []Candle {
	now := time.Now().Unix()
	bars := make([]Candle, 0, n)
	price := start
	for i := 0; i < n; i++ {
		o := price
		c := price + step + math.Sin(float64(i)/5)*0.15
		bars = append(bars, Candle{
			T:      now - int64((n-i)*900),
			Open:   o,
			High:   math.Max(o, c) + 0.4,
			Low:    math.Min(o, c) - 0.4,
			Close:  c,
			Volume: 100 + float64(i),
		})
		price = c
	}
	return bars
}

func TestComputeIndicatorsUptrend(t *testing.T) {
	bars := makeBars(120, 100, 0.8)
	ind := ComputeIndicators(bars)
	if ind.ATR <= 0 {
		t.Fatalf("expected positive ATR, got %v", ind.ATR)
	}
	if ind.EMA20 <= 0 || ind.MA5 <= 0 || ind.MA10 <= 0 {
		t.Fatalf("expected positive moving averages: %+v", ind)
	}
	if ind.MarketCycle != "极速上涨" && ind.MarketCycle != "上涨通道" {
		t.Fatalf("expected bullish cycle, got %s", ind.MarketCycle)
	}
	if !(ind.Support <= bars[len(bars)-1].Close) {
		t.Fatalf("support should be <= last close: support=%v close=%v", ind.Support, bars[len(bars)-1].Close)
	}
	if !(ind.Resistance >= bars[len(bars)-1].Close) {
		t.Fatalf("resistance should be >= last close: resistance=%v close=%v", ind.Resistance, bars[len(bars)-1].Close)
	}
	if ind.VolatilityPct <= 0 || ind.ChangePct == 0 {
		t.Fatalf("expected volatility and change pct: %+v", ind)
	}
}

func TestClassifyCycleDownAndRange(t *testing.T) {
	down := makeBars(80, 500, -1.2)
	ind := ComputeIndicators(down)
	if ind.MarketCycle != "极速下跌" && ind.MarketCycle != "下跌通道" {
		t.Fatalf("expected bearish cycle, got %s", ind.MarketCycle)
	}
	flat := make([]Candle, 0, 60)
	for i := 0; i < 60; i++ {
		p := 100 + math.Sin(float64(i))*0.2
		flat = append(flat, Candle{T: int64(i * 900), Open: p, High: p + 0.3, Low: p - 0.3, Close: p + math.Sin(float64(i+1))*0.05, Volume: 10})
	}
	fi := ComputeIndicators(flat)
	if fi.MarketCycle != "震荡区间" {
		t.Fatalf("expected range cycle, got %s", fi.MarketCycle)
	}
}

func TestDecodeKlinesSplitsForming(t *testing.T) {
	now := time.Now().UnixMilli()
	raw := [][]any{
		{json.Number(fmt.Sprint(now - 1900000)), "1", "2", "0.5", "1.5", "10", json.Number(fmt.Sprint(now - 1000000)), "100", json.Number("3"), "4", "40"},
		{json.Number(fmt.Sprint(now - 100000)), "1.5", "2.5", "1", "2", "20", json.Number(fmt.Sprint(now + 800000)), "200", json.Number("5"), "6", "60"},
	}
	closed, forming := decodeKlines(raw, 0, now)
	if len(closed) != 1 {
		t.Fatalf("expected 1 closed bar, got %d", len(closed))
	}
	if forming == nil || forming.Close != 2 {
		t.Fatalf("expected forming bar close=2, got %+v", forming)
	}
	if closed[0].T != (now-1900000)/1000 {
		t.Fatalf("unexpected bar time: %d", closed[0].T)
	}
}

func TestBuildVolumeProfile(t *testing.T) {
	bars := []Candle{
		{High: 101, Low: 99, Close: 100, Volume: 50},
		{High: 102, Low: 100, Close: 101, Volume: 150},
		{High: 103, Low: 101, Close: 102, Volume: 50},
	}
	p := BuildVolumeProfile(bars, 1, 72)
	if p == nil {
		t.Fatal("expected profile, got nil")
	}
	if p.POC < 99 || p.POC > 103 {
		t.Fatalf("poc out of range: %v", p.POC)
	}
	if p.VAL > p.POC || p.VAH < p.POC {
		t.Fatalf("value area should contain poc: val=%v poc=%v vah=%v", p.VAL, p.POC, p.VAH)
	}
	if len(p.Rows) == 0 || p.Total <= 0 {
		t.Fatalf("expected rows and total: %+v", p)
	}
	ratioSum := 0.0
	for _, r := range p.Rows {
		ratioSum += r.Ratio
	}
	if math.Abs(ratioSum-1) > 1e-6 {
		t.Fatalf("ratios should sum to 1, got %v", ratioSum)
	}
	if p.Bin != 1 {
		t.Fatalf("expected bin 1, got %v", p.Bin)
	}
}

func TestNiceBinAndMaxPain(t *testing.T) {
	if got := NiceBin(3780); got != 1 {
		t.Fatalf("NiceBin(3780)=%v, want 1", got)
	}
	if got := NiceBin(110000); got != 20 {
		t.Fatalf("NiceBin(110000)=%v, want 20", got)
	}
	call := map[float64]float64{100: 10, 110: 100}
	put := map[float64]float64{100: 100, 110: 10}
	mp := computeMaxPain(call, put)
	if mp == nil || *mp != 100 {
		t.Fatalf("expected max pain 100, got %v", mp)
	}
	pts := []wingPoint{{0.15, 0.4}, {0.35, 0.6}}
	iv25 := interpolateIV25(pts)
	if iv25 == nil || math.Abs(*iv25-0.5) > 1e-9 {
		t.Fatalf("expected iv25=0.5, got %v", iv25)
	}
}

func TestServiceWithMockBinance(t *testing.T) {
	nowMs := time.Now().UnixMilli()
	optExpiry := time.Now().Add(72 * time.Hour)
	expStr := optExpiry.UTC().Format("060102")
	expMs := optExpiry.UnixMilli()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/fapi/v1/klines":
			iv := r.URL.Query().Get("interval")
			stepMs := int64(900_000)
			if iv == "1h" {
				stepMs = 3_600_000
			} else if iv == "1d" {
				stepMs = 86_400_000
			}
			limit := 100
			rows := make([][]any, 0, limit)
			for i := 0; i < limit; i++ {
				openMs := nowMs - int64(limit-i)*stepMs
				closeMs := openMs + stepMs
				if i == limit-1 {
					closeMs = nowMs + stepMs
				}
				p := 4000 + float64(i)
				rows = append(rows, []any{
					openMs, fmt.Sprint(p), fmt.Sprint(p + 2), fmt.Sprint(p - 1), fmt.Sprint(p + 1), "10",
					closeMs, "40000", 5, "4", "16000",
				})
			}
			_ = json.NewEncoder(w).Encode(rows)
		case "/fapi/v1/ticker/24hr":
			_ = json.NewEncoder(w).Encode(map[string]any{"lastPrice": "4100.5", "priceChangePercent": "1.25", "quoteVolume": "1000000"})
		case "/futures/data/openInterestHist":
			ts := nowMs - 60000
			_ = json.NewEncoder(w).Encode([]map[string]any{
				{"sumOpenInterest": "1000", "timestamp": ts - 60000},
				{"sumOpenInterest": "1100", "timestamp": ts},
			})
		case "/futures/data/takerlongshortRatio":
			_ = json.NewEncoder(w).Encode([]map[string]any{
				{"buySellRatio": "1.10", "buyVol": "120", "sellVol": "100", "timestamp": nowMs - 60000},
				{"buySellRatio": "1.25", "buyVol": "140", "sellVol": "112", "timestamp": nowMs},
			})
		case "/futures/data/globalLongShortAccountRatio":
			_ = json.NewEncoder(w).Encode([]map[string]any{
				{"longShortRatio": "1.5", "longAccount": "0.6", "shortAccount": "0.4", "timestamp": nowMs},
			})
		case "/fapi/v1/premiumIndex":
			_ = json.NewEncoder(w).Encode(map[string]any{"lastFundingRate": "0.0001", "time": nowMs, "nextFundingTime": nowMs + 3600000})
		case "/eapi/v1/exchangeInfo":
			_ = json.NewEncoder(w).Encode(map[string]any{"optionSymbols": []map[string]any{
				{"symbol": "XAU-" + expStr + "-4000-C", "expiryDate": expMs},
				{"symbol": "XAU-" + expStr + "-4000-P", "expiryDate": expMs},
				{"symbol": "XAU-" + expStr + "-4100-C", "expiryDate": expMs},
			}})
		case "/eapi/v1/mark":
			if r.URL.Query().Get("underlying") != "XAUUSDT" {
				http.Error(w, `{"code":-1102,"msg":"Mandatory parameter 'symbol' or 'underlying' was not sent"}`, http.StatusBadRequest)
				return
			}
			_ = json.NewEncoder(w).Encode([]map[string]any{
				{"symbol": "XAU-" + expStr + "-4000-C", "markIV": "0.5", "delta": "0.5", "gamma": "0.002"},
				{"symbol": "XAU-" + expStr + "-4000-P", "markIV": "0.55", "delta": "-0.5", "gamma": "0.002"},
				{"symbol": "XAU-" + expStr + "-4100-C", "markIV": "0.45", "delta": "0.25", "gamma": "0.001"},
			})
		case "/eapi/v1/index":
			_ = json.NewEncoder(w).Encode(map[string]any{"indexPrice": "4000"})
		case "/eapi/v1/openInterest":
			_ = json.NewEncoder(w).Encode([]map[string]any{
				{"symbol": "XAU-" + expStr + "-4000-C", "sumOpenInterest": "10", "sumOpenInterestUsd": "40000", "timestamp": nowMs},
				{"symbol": "XAU-" + expStr + "-4000-P", "sumOpenInterest": "20", "sumOpenInterestUsd": "80000", "timestamp": nowMs},
				{"symbol": "XAU-" + expStr + "-4100-C", "sumOpenInterest": "5", "sumOpenInterestUsd": "20500", "timestamp": nowMs},
			})
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	svc := newService(srv.URL, srv.URL)
	state, err := svc.GetState(context.Background(), "xauusdt", "15m", true, false)
	if err != nil {
		t.Fatalf("GetState failed: %v", err)
	}
	if state.Symbol != "XAUUSDT" || state.Name != "黄金" {
		t.Fatalf("unexpected symbol/name: %s/%s", state.Symbol, state.Name)
	}
	if state.BigInterval != "1h" || len(state.BigBars) == 0 || state.BigIndicators == nil {
		t.Fatalf("expected big interval data, got interval=%s bars=%d", state.BigInterval, len(state.BigBars))
	}
	if math.Abs(state.Price-4100.5) > 1e-6 {
		t.Fatalf("unexpected price: %v", state.Price)
	}
	if state.Change24hPct == nil || math.Abs(*state.Change24hPct-1.25) > 1e-6 {
		t.Fatalf("unexpected 24h change: %v", state.Change24hPct)
	}
	if state.Orderflow == nil {
		t.Fatal("expected orderflow")
	}
	f := state.Orderflow.Futures
	if f.OI == nil || math.Abs(*f.OI-1100) > 1e-6 {
		t.Fatalf("unexpected OI: %v", f.OI)
	}
	if f.OIChangePct == nil || math.Abs(*f.OIChangePct-10) > 1e-6 {
		t.Fatalf("unexpected OI change pct: %v", f.OIChangePct)
	}
	if f.TakerRatio == nil || math.Abs(*f.TakerRatio-1.25) > 1e-6 {
		t.Fatalf("unexpected taker ratio: %v", f.TakerRatio)
	}
	if f.FundingRate == nil || math.Abs(*f.FundingRate-0.0001) > 1e-9 {
		t.Fatalf("unexpected funding rate: %v", f.FundingRate)
	}
	if len(state.Orderflow.Options.Expiries) != 1 {
		t.Fatalf("expected 1 options expiry, got %d (warnings=%v)", len(state.Orderflow.Options.Expiries), state.Orderflow.Warnings)
	}
	exp := state.Orderflow.Options.Expiries[0]
	if exp.PCR == nil || math.Abs(*exp.PCR-20.0/15.0) > 1e-9 {
		t.Fatalf("expected PCR=1.333, got %v", exp.PCR)
	}
	if exp.CallWall == nil || *exp.CallWall != 4000 {
		t.Fatalf("expected call wall 4000, got %v", exp.CallWall)
	}
	if exp.PutWall == nil || *exp.PutWall != 4000 {
		t.Fatalf("expected put wall 4000, got %v", exp.PutWall)
	}
	if exp.ATMIV == nil || math.Abs(*exp.ATMIV-0.525) > 1e-9 {
		t.Fatalf("expected ATM IV weighted average 0.525, got %v", exp.ATMIV)
	}
	if state.Orderflow.Text == "" || !strings.Contains(state.Orderflow.Text, "XAUUSDT") {
		t.Fatalf("expected orderflow text, got %q", state.Orderflow.Text)
	}

	msgs := BuildAIMessages(state)
	if len(msgs) != 2 {
		t.Fatalf("expected 2 chat messages, got %d", len(msgs))
	}
	parsed := ParseAIResponse("```json\n{\"cycle\":\"上涨通道\",\"bias\":\"偏多\",\"action\":\"等待回踩\",\"summary\":\"测试\",\"support\":3950,\"scenarios\":[\"A\"],\"risks\":[\"B\"]}\n```")
	if !parsed.Parsed || parsed.Cycle != "上涨通道" || parsed.Support == nil || *parsed.Support != 3950 {
		t.Fatalf("unexpected parsed analysis: %+v", parsed)
	}
	fallback := ParseAIResponse("纯文本输出")
	if fallback.Parsed || fallback.Summary != "纯文本输出" {
		t.Fatalf("expected raw fallback, got %+v", fallback)
	}

	// 模型偶发把 entry_zone 输出为区间数组、把数字输出为字符串时仍应正常解析。
	flexible := ParseAIResponse("{\"cycle\":\"震荡区间\",\"bias\":\"震荡\",\"action\":\"区间高抛低吸\",\"summary\":\"区间震荡\",\"entry_zone\":[3589.0,3592.0],\"support\":\"3588.84\",\"scenarios\":\"- 上破 3618 转强\\n- 跌破 3576 走弱\"}")
	if !flexible.Parsed {
		t.Fatalf("expected flexible JSON to parse, got raw=%q", flexible.Raw)
	}
	if flexible.EntryZone == nil || math.Abs(*flexible.EntryZone-3590.5) > 1e-9 {
		t.Fatalf("expected entry_zone midpoint 3590.5, got %v", flexible.EntryZone)
	}
	if flexible.Support == nil || math.Abs(*flexible.Support-3588.84) > 1e-9 {
		t.Fatalf("expected string support parsed, got %v", flexible.Support)
	}
	if len(flexible.Scenarios) != 2 {
		t.Fatalf("expected newline scenarios parsed, got %+v", flexible.Scenarios)
	}
}

func TestBuildHAGoldContextWithQuantLevels(t *testing.T) {
	in := &HAGoldInput{
		EntityID: "sensor.jing_dong_huang_jin_ji_cun_jin",
		Name:     "京东黄金·积存金",
		Unit:     "元/克",
		Price:    932,
		Interval: "1h",
	}
	q := &QuantResult{
		Decision: QuantDecision{
			Action:          "持有 / 轻仓试探",
			Score:           4,
			ScoreMax:        7,
			BuyZone:         [2]float64{900, 920},
			ConfirmRule:     "进入买入区且企稳确认",
			AddTrigger:      915,
			BreakoutTrigger: 950,
			StopLoss:        880,
			TakeProfit1:     940,
			TakeProfit2:     960,
			TakeProfit3:     975,
		},
		Indicators:    Indicators{Support: 900, Resistance: 960, EMA20: 915},
		EMA50:         910,
		EMA200:        880,
		RSI14:         55,
		MACDHist:      1.2,
		Vol20AnnPct:   15,
		PremiumSource: "昨收",
		PremiumCnyG:   12.3,
	}
	ctxText := BuildHAGoldContext(in, q)
	for _, want := range []string{"量化决策", "买入区间：900–920", "硬止损：880", "止盈①：940", "溢价按昨收锚定"} {
		if !strings.Contains(ctxText, want) {
			t.Fatalf("context missing %q:\n%s", want, ctxText)
		}
	}
	msgs := BuildHAGoldMessages(in, q)
	sys, _ := msgs[0]["content"].(string)
	if !strings.Contains(sys, "entry_zone 必须落在量化买入区间内") {
		t.Fatalf("system prompt should constrain AI levels to quant levels: %s", sys)
	}
	user, _ := msgs[1]["content"].(string)
	if !strings.Contains(user, "买入区间：900–920") {
		t.Fatalf("user prompt should include quant levels: %s", user)
	}
}

func TestHAGoldValidationAndMessages(t *testing.T) {
	price := 776.31
	prev := 778.70
	chg := -0.31
	grams := 20.0
	cost := 760.0
	xau := 3597.12
	xauChg := 1.20
	fx := 6.72
	xauCny := 777.0
	spread := -0.69
	spreadPct := -0.09
	td := 776.32
	tdChg := -0.21
	tdSpread := -0.01
	tdSpreadPct := 0.0
	in := &HAGoldInput{
		EntityID:  "sensor.jing_dong_huang_jin_ji_cun_jin",
		Name:      "京东黄金·积存金",
		Unit:      "元/克",
		Price:     price,
		PrevClose: &prev, ChangePct: &chg, Interval: "15m",
		HoldingsGrams: &grams, CostPrice: &cost,
		Bars: []Candle{
			{T: 1000, Open: 770, High: 774, Low: 769, Close: 772, Volume: 2},
			{T: 1900, Open: 772, High: 778, Low: 771, Close: 775, Volume: 3},
			{T: 2800, Open: 775, High: 779, Low: 774, Close: 776.31, Volume: 4},
		},
		Reference: &HAGoldReference{
			XAUUSDTPrice: &xau, XAUUSDTChangePct: &xauChg, ImpliedUSDCNY: &fx, XAUCnyPerGram: &xauCny,
			SpreadVsXauCny: &spread, SpreadVsXauPct: &spreadPct,
			GoldTDPrice: &td, GoldTDChangePct: &tdChg, SpreadVsTd: &tdSpread, SpreadVsTdPct: &tdSpreadPct,
		},
	}
	v, err := ValidateHAGoldInput(in)
	if err != nil {
		t.Fatalf("validate failed: %v", err)
	}
	if v.Name != "京东黄金·积存金" || v.Interval != "15m" || len(v.Bars) != 3 {
		t.Fatalf("unexpected validated input: %+v", v)
	}
	ctxText := BuildHAGoldContext(v)
	for _, want := range []string{"京东黄金·积存金", "持有克重", "成本均价", "浮动盈亏", "XAUUSDT", "黄金T+D", "价差"} {
		if !strings.Contains(ctxText, want) {
			t.Fatalf("context missing %q:\n%s", want, ctxText)
		}
	}
	msgs := BuildHAGoldMessages(v)
	if len(msgs) != 2 {
		t.Fatalf("expected 2 messages, got %d", len(msgs))
	}
	sys, _ := msgs[0]["content"].(string)
	if !strings.Contains(sys, "不要输出交易执行指令") && !strings.Contains(sys, "不要给出具体买卖克数") {
		t.Fatalf("system prompt should forbid trading instructions: %s", sys)
	}
	if _, err := ValidateHAGoldInput(&HAGoldInput{Price: 0}); err == nil {
		t.Fatal("expected invalid price rejected")
	}
	bad := *in
	bad.Bars = []Candle{{T: 1, Open: 1, High: 0.5, Low: 2, Close: 0.8}}
	cleaned, err := ValidateHAGoldInput(&bad)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cleaned.Bars[0].High < cleaned.Bars[0].Close || cleaned.Bars[0].Low > cleaned.Bars[0].Close {
		t.Fatalf("expected OHLC bounds normalized: %+v", cleaned.Bars[0])
	}
}
