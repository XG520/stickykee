package market

import (
	"math"
	"strings"
	"testing"
)

// 一买一卖：FIFO 已实现盈亏、到账单价、择时机会成本都按手算口径校验。
func TestAnalyzeJDTradesBasicFIFO(t *testing.T) {
	trades := []JDTrade{
		{Side: "buy", Gram: 10, Amount: 5000, Price: 500, Time: 1000, Success: true},
		{Side: "sell", Gram: 4, Amount: 2195.6, Price: 550, Fee: 4.4, Time: 2000, Success: true},
	}
	f := AnalyzeJDTrades(trades, 600, 6, 2000+40*86400000)
	if f == nil || !f.Available {
		t.Fatal("expect available trade flow")
	}
	if f.Buys != 1 || f.Sells != 1 {
		t.Fatalf("buys/sells = %d/%d", f.Buys, f.Sells)
	}
	// (2195.6/4 - 500) * 4 = 195.6
	if math.Abs(f.RealizedPnL-195.6) > 1e-6 {
		t.Fatalf("realized pnl = %v, want 195.6", f.RealizedPnL)
	}
	if math.Abs(f.RealizedPnLPct-9.78) > 1e-6 {
		t.Fatalf("realized pct = %v, want 9.78", f.RealizedPnLPct)
	}
	// (到账 + 手续费) / 克重
	if math.Abs(f.SellAvgPrice-550) > 1e-6 {
		t.Fatalf("sell avg = %v, want 550", f.SellAvgPrice)
	}
	if math.Abs(f.SellVsLivePct-(-8.3333333)) > 1e-5 {
		t.Fatalf("sell vs live = %v", f.SellVsLivePct)
	}
	if math.Abs(f.SellOpportunityCny-200) > 1e-6 {
		t.Fatalf("opportunity = %v, want 200", f.SellOpportunityCny)
	}
	if f.WinLots != 1 || math.Abs(f.WinRatePct-100) > 1e-9 {
		t.Fatalf("win = %d/%v", f.WinLots, f.WinRatePct)
	}
	if f.ClosedGram != 4 {
		t.Fatalf("closed gram = %v", f.ClosedGram)
	}
	// 剩余 6 克在持仓里
	if math.Abs(f.NetInflowGram-6) > 1e-9 {
		t.Fatalf("net inflow = %v, want 6", f.NetInflowGram)
	}
}

// 一笔卖出跨越两个买入批次，必须按 FIFO 顺序先消耗早的批次。
func TestAnalyzeJDTradesSpansTwoLots(t *testing.T) {
	trades := []JDTrade{
		{Side: "buy", Gram: 2, Amount: 1000, Price: 500, Time: 1000, Success: true},
		{Side: "buy", Gram: 2, Amount: 1200, Price: 600, Time: 2000, Success: true},
		{Side: "sell", Gram: 3, Amount: 1650, Price: 550, Fee: 0, Time: 3000, Success: true},
	}
	f := AnalyzeJDTrades(trades, 0, 1, 3000)
	if f == nil {
		t.Fatal("nil flow")
	}
	// (550-500)*2 + (550-600)*1 = 100 - 50 = 50
	if math.Abs(f.RealizedPnL-50) > 1e-6 {
		t.Fatalf("fifo pnl = %v, want 50", f.RealizedPnL)
	}
	if f.ClosedLots != 2 {
		t.Fatalf("closed lots = %d, want 2", f.ClosedLots)
	}
	if f.WinLots != 1 || math.Abs(f.WinRatePct-50) > 1e-9 {
		t.Fatalf("win rate = %v", f.WinRatePct)
	}
	if math.Abs(f.ClosedGram-3) > 1e-9 {
		t.Fatalf("closed gram = %v", f.ClosedGram)
	}
}

// 失败单必须剔除：有克重但不计入资产，混入会虚增卖出克重与手续费。
func TestAnalyzeJDTradesSkipsFailedOrders(t *testing.T) {
	trades := []JDTrade{
		{Side: "buy", Gram: 5, Amount: 2500, Price: 500, Time: 1000, Success: true},
		{Side: "sell", Gram: 5, Amount: 2600, Price: 520, Time: 2000, Success: false},
	}
	if f := AnalyzeJDTrades(trades, 520, 5, 3000); f != nil {
		t.Fatalf("expect nil when only one valid trade, got %+v", f)
	}

	trades = append(trades, JDTrade{Side: "buy", Gram: 1, Amount: 520, Price: 520, Time: 3000, Success: true})
	f := AnalyzeJDTrades(trades, 520, 6, 4000)
	if f == nil {
		t.Fatal("nil flow")
	}
	if f.FailedTrades != 1 {
		t.Fatalf("failed = %d, want 1", f.FailedTrades)
	}
	if f.Sells != 0 || math.Abs(f.SellGram) > 1e-9 {
		t.Fatalf("failed sell leaked: sells=%d gram=%v", f.Sells, f.SellGram)
	}
	if math.Abs(f.RealizedPnL) > 1e-9 {
		t.Fatalf("failed sell should not realize pnl, got %v", f.RealizedPnL)
	}
}

// 卖出克重超过可配对买入时（早期买入不在窗口内）不能出现负库存或 NaN。
func TestAnalyzeJDTradesUnmatchedSellIsIgnored(t *testing.T) {
	trades := []JDTrade{
		{Side: "buy", Gram: 1, Amount: 500, Price: 500, Time: 1000, Success: true},
		{Side: "sell", Gram: 10, Amount: 5500, Price: 550, Time: 2000, Success: true},
	}
	f := AnalyzeJDTrades(trades, 550, 0, 3000)
	if f == nil {
		t.Fatal("nil flow")
	}
	// 只有 1 克能配对：(550-500)*1 = 50
	if math.Abs(f.RealizedPnL-50) > 1e-6 {
		t.Fatalf("pnl = %v, want 50", f.RealizedPnL)
	}
	if f.ClosedGram != 1 {
		t.Fatalf("closed gram = %v", f.ClosedGram)
	}
	for _, v := range []float64{f.RealizedPnLPct, f.SellAvgPrice, f.FeePct, f.TurnoverRatio} {
		if math.IsNaN(v) || math.IsInf(v, 0) {
			t.Fatalf("non-finite value in flow: %+v", f)
		}
	}
}

// 持有天数按 FIFO 批次克重加权；换手率按当前持仓折算。
func TestAnalyzeJDTradesHoldDaysAndTurnover(t *testing.T) {
	day := int64(86400000)
	trades := []JDTrade{
		{Side: "buy", Gram: 10, Amount: 5000, Price: 500, Time: 0, Success: true},
		{Side: "sell", Gram: 10, Amount: 6000, Price: 600, Time: 10 * day, Success: true},
	}
	f := AnalyzeJDTrades(trades, 600, 10, 20*day)
	if f == nil {
		t.Fatal("nil flow")
	}
	if math.Abs(f.AvgHoldDays-10) > 1e-6 {
		t.Fatalf("hold days = %v, want 10", f.AvgHoldDays)
	}
	if math.Abs(f.TurnoverRatio-2) > 1e-9 {
		t.Fatalf("turnover = %v, want 2", f.TurnoverRatio)
	}
	// 买入在 20 天前、卖出在 10 天前，两笔均落在 30 天与 90 天窗口内
	if f.Recent30dTrades != 2 || f.Recent90dTrades != 2 {
		t.Fatalf("recent 30/90 = %d/%d, want 2/2", f.Recent30dTrades, f.Recent90dTrades)
	}
	if len(f.Notes) == 0 {
		t.Fatal("expect notes")
	}
}

// 交易记录维度要真正进入结论：执行质量差时只收紧仓位上限，不会放大仓位。
func TestWeighJDDimensionTradeFlowOnlyTightens(t *testing.T) {
	base := func() *QuantJDDimension {
		return &QuantJDDimension{
			Quality:     QuantJDQuality{DailyBars: 120, CoveragePct: 90, Score: 0.9},
			Premium:     QuantJDPremium{Last: 1, Mean: 1, ZScore: 0.2},
			Correlation: QuantJDCorrelation{Windows: []QuantCorrWindow{{Window: 60, Pearson: 0.8}}},
			Trend:       QuantJDTrend{Direction: "上行"},
		}
	}

	plain := base()
	wPlain := weighJDDimension(plain)
	if !wPlain.Applied {
		t.Fatalf("expect applied, gate=%q", wPlain.Gate)
	}

	bad := base()
	bad.TradeFlow = &QuantJDTradeFlow{Available: true, TurnoverRatio: 5, ClosedLots: 5, WinRatePct: 20}
	wBad := weighJDDimension(bad)
	if wBad.PositionCapFactor >= wPlain.PositionCapFactor {
		t.Fatalf("weak execution should tighten cap: plain=%v bad=%v", wPlain.PositionCapFactor, wBad.PositionCapFactor)
	}
	if math.Abs(wBad.PositionCapFactor-0.903) > 1e-6 {
		t.Fatalf("cap = %v, want 0.903 (1.0 × 0.95 × 0.95, 三位取整)", wBad.PositionCapFactor)
	}

	// 优秀执行质量不得放大仓位上限
	good := base()
	good.TradeFlow = &QuantJDTradeFlow{Available: true, TurnoverRatio: 0.4, ClosedLots: 9, WinRatePct: 88}
	wGood := weighJDDimension(good)
	if wGood.PositionCapFactor > wPlain.PositionCapFactor || wGood.PositionCapFactor > 1.0 {
		t.Fatalf("good execution must not raise cap: %v", wGood.PositionCapFactor)
	}
}

// 交易记录异常时给出对应的执行纪律建议。
func TestJDSuggestionsFromTradeFlow(t *testing.T) {
	dim := &QuantJDDimension{
		TradeFlow: &QuantJDTradeFlow{
			Available:          true,
			SellGram:           100,
			SellVsLivePct:      -5,
			SellOpportunityCny: 500,
			TurnoverRatio:      4,
			ClosedLots:         6,
			WinLots:            2,
			WinRatePct:         33,
			AvgHoldDays:        8,
		},
	}
	joined := strings.Join(jdSuggestions(dim), " | ")
	for _, want := range []string{"配对胜率", "机会成本", "换手率", "平均持有"} {
		if !strings.Contains(joined, want) {
			t.Fatalf("missing %q in suggestions: %s", want, joined)
		}
	}
	// 同期没有任何交易记录时不应出现这些建议
	if got := strings.Join(jdSuggestions(&QuantJDDimension{}), " | "); strings.Contains(got, "配对胜率") {
		t.Fatalf("trade suggestions leaked without trade flow: %s", got)
	}
}

// 影响说明需要携带交易记录的执行质量，便于在卡片上一眼核对口径。
func TestJDImpactTextMentionsTradeFlow(t *testing.T) {
	dim := &QuantJDDimension{
		Quality: QuantJDQuality{DailyBars: 120, Score: 0.9},
		Trend:   QuantJDTrend{Direction: "上行"},
		TradeFlow: &QuantJDTradeFlow{
			Available: true, WinRatePct: 55, ClosedLots: 11, TurnoverRatio: 1.4, RealizedPnL: 1234.56,
		},
		Correlation: QuantJDCorrelation{Windows: []QuantCorrWindow{{Window: 60, Pearson: 0.8}}},
	}
	dim.Weight = weighJDDimension(dim)
	txt := jdImpactText(dim)
	if !strings.Contains(txt, "FIFO 胜率 55%") {
		t.Fatalf("impact text missing trade flow: %s", txt)
	}
	if !strings.Contains(txt, "+1234.56") {
		t.Fatalf("impact text missing realized pnl: %s", txt)
	}
}

// 卖出均价高于现价时，机会成本应为负（多锁定的收益），文案不能说成「卖早了」。
func TestAnalyzeJDTradesNotesDirection(t *testing.T) {
	trades := []JDTrade{
		{Side: "buy", Gram: 10, Amount: 5000, Price: 500, Time: 1000, Success: true},
		{Side: "sell", Gram: 5, Amount: 3000, Price: 600, Time: 2000, Success: true},
	}
	f := AnalyzeJDTrades(trades, 500, 5, 3000)
	if f == nil {
		t.Fatal("nil flow")
	}
	if f.SellOpportunityCny >= 0 {
		t.Fatalf("opportunity should be negative, got %v", f.SellOpportunityCny)
	}
	joined := strings.Join(f.Notes, " ")
	if strings.Contains(joined, "卖早了") {
		t.Fatalf("wrong wording when sold above live price: %s", joined)
	}
}
