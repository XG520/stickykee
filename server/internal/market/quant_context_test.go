package market

// 跨市场与盘口维度的纯函数单测：不联网，全部用构造数据验证算法与门槛。

import (
	"math"
	"strings"
	"testing"
	"time"

	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/quotes"
)

func TestAnalyzeOrderBookImbalance(t *testing.T) {
	ob := &jdfinance.OrderBook{
		Price: 100,
		At:    1798112400000,
		Levels: []jdfinance.OrderLevel{
			{Price: 99.14, Buy: 1},
			{Price: 99.57, Buy: 5},
			{Price: 100.43, Sell: 1},
			{Price: 100.86, Sell: 0.5},
		},
	}
	got := analyzeOrderBook(ob, 100)
	if got == nil {
		t.Fatal("analyzeOrderBook 返回 nil")
	}
	if math.Abs(got.BuyNear-6) > 1e-9 || math.Abs(got.SellNear-1.5) > 1e-9 {
		t.Fatalf("近档买卖量算错：buy=%v sell=%v", got.BuyNear, got.SellNear)
	}
	if math.Abs(got.OBI2-0.6) > 1e-9 {
		t.Fatalf("OBI 应为 0.6，实际 %v", got.OBI2)
	}
	if got.BestBid != 99.57 || got.BestAsk != 100.43 {
		t.Fatalf("最优买卖价算错：%v / %v", got.BestBid, got.BestAsk)
	}
	wantMicro := (99.57*1 + 100.43*5) / 6
	if math.Abs(got.MicroPrice-wantMicro) > 1e-9 {
		t.Fatalf("微价格应为 %v，实际 %v", wantMicro, got.MicroPrice)
	}
	if got.MicroEdge <= 0 {
		t.Fatalf("买盘更厚时微价格应高于中间价，实际 edge=%v", got.MicroEdge)
	}
	if got.BidWall != 99.57 || got.AskWall != 100.43 {
		t.Fatalf("挂单墙价位算错：bid=%v ask=%v", got.BidWall, got.AskWall)
	}
	if got.BiasText == "" {
		t.Fatal("缺少盘口方向描述")
	}
}

func TestAnalyzeOrderBookSkipEmpty(t *testing.T) {
	if analyzeOrderBook(nil, 100) != nil {
		t.Fatal("元数据缺失时应返回 nil")
	}
	if analyzeOrderBook(&jdfinance.OrderBook{Price: 0}, 100) != nil {
		t.Fatal("缺少中间价时应返回 nil")
	}
}

func TestAnalyzeBasis(t *testing.T) {
	quotesIn := []jdfinance.MarketQuote{
		{Code: "ag2702", Name: "沪银2702", Price: 10136},
		{Code: "au2702", Name: "沪金2702", Price: 101.5, ChangePct: 1.22},
		{Code: "au2612", Name: "沪金2612", Price: 99.2},
	}
	spread := &jdfinance.GoldSpread{
		Au9999: []jdfinance.GoldPoint{{T: "20:00", V: 100.4}},
		London: []jdfinance.GoldPoint{{T: "20:00", V: 99.8}},
		Spread: []jdfinance.GoldPoint{{T: "20:00", V: 0.6}},
	}
	got := analyzeBasis(quotesIn, spread, 100)
	if !got.Available {
		t.Fatal("应判定为可用")
	}
	if got.FuturesCode != "au2702" {
		t.Fatalf("应选价格更高的沪金合约，实际 %s", got.FuturesCode)
	}
	if math.Abs(got.BasisCny-1.5) > 1e-9 || got.State != "期货升水" {
		t.Fatalf("基差判定错误：%v %s", got.BasisCny, got.State)
	}
	if math.Abs(got.BasisBps-150) > 1e-6 {
		t.Fatalf("基差 bp 应为 150，实际 %v", got.BasisBps)
	}
	if math.Abs(got.Au9999VsJd-0.4) > 1e-9 || !got.Au9999Valid {
		t.Fatalf("AU9999 对比积存金算错：%v", got.Au9999VsJd)
	}
	if got.InnerOuter != 0.6 {
		t.Fatalf("内外价差应透传上游值，实际 %v", got.InnerOuter)
	}
	if got.Note == "" {
		t.Fatal("缺少口径说明")
	}
}

func TestAnalyzeBasisWithoutFutures(t *testing.T) {
	got := analyzeBasis(nil, nil, 100)
	if got.Available {
		t.Fatal("无数据时不应标记可用")
	}
}

func TestAnalyzeETFCalibration(t *testing.T) {
	cst := time.FixedZone("CST", 8*3600)
	today := time.Now().In(cst)
	bars := make([]quotes.ETFCandle, 0, 22)
	gold := make([]Candle, 0, 22)
	for i := 22; i >= 1; i-- {
		d := today.AddDate(0, 0, -i)
		closeETF := 7.20 + float64(22-i)*0.01
		bars = append(bars, quotes.ETFCandle{Date: d.Format("2006-01-02"), Close: closeETF, Volume: 4_000_000})
		gold = append(gold, Candle{T: d.Unix(), Close: closeETF * 100})
	}
	q := &quotes.ETFQuote{Code: "518880", Name: "黄金ETF华安", Price: 7.471}
	got := analyzeETF(q, bars, gold, 760)
	if got == nil || !got.Available {
		t.Fatal("应判定为可用")
	}
	if got.CalibSamples < 5 {
		t.Fatalf("校准样本应 ≥5，实际 %d", got.CalibSamples)
	}
	if math.Abs(got.CalibFactor-100) > 0.5 {
		t.Fatalf("校准系数应≈100，实际 %v", got.CalibFactor)
	}
	if math.Abs(got.ImpliedGold-747.1) > 0.5 {
		t.Fatalf("ETF 隐含金价应为 747.1，实际 %v", got.ImpliedGold)
	}
	if !got.ChannelValid || math.Abs(got.ChannelSpread-(760-got.ImpliedGold)) > 1e-9 {
		t.Fatalf("渠道价差算错：%v（valid=%v）", got.ChannelSpread, got.ChannelValid)
	}
	if got.Ret20Pct == 0 || got.GoldRet20Pct == 0 {
		t.Fatalf("动量应可算：etf=%v gold=%v", got.Ret20Pct, got.GoldRet20Pct)
	}
	if got.Note == "" {
		t.Fatal("缺少渠道说明")
	}
}

func TestAnalyzeETFInsufficientSamples(t *testing.T) {
	cst := time.FixedZone("CST", 8*3600)
	today := time.Now().In(cst)
	bars := []quotes.ETFCandle{{Date: today.AddDate(0, 0, -1).Format("2006-01-02"), Close: 7.4}}
	q := &quotes.ETFQuote{Code: "518880", Price: 7.471}
	got := analyzeETF(q, bars, nil, 760)
	if got == nil || !got.Available {
		t.Fatal("报价可用时应返回结构")
	}
	if got.ChannelValid {
		t.Fatal("共同交易日不足时不应给出渠道价差")
	}
	if got.ChannelSpread != 0 {
		t.Fatalf("不应编造价差，实际 %v", got.ChannelSpread)
	}
}

func TestFuseQuantContextRules(t *testing.T) {
	book := &QuantBookFlow{OBI2: 0.6, BuyNear: 6, SellNear: 1.5, BiasText: "买盘明显更厚"}
	etf := &QuantETFLens{Available: true, ChannelValid: true, ChannelSpread: 2, ImpliedGold: 747}
	gate := &QuantTradeGate{Trading: false, Note: "当前不在积存金交易时段"}

	c := &QuantMarketContext{Book: book, ETF: etf, Gate: gate}
	fuseQuantContext(c)
	if c.Bias != 0 {
		t.Fatalf("盘口 +1 与渠道 −1 应抵消为 0，实际 %d", c.Bias)
	}
	if len(c.BiasItems) != 2 {
		t.Fatalf("应有 2 条修正明细，实际 %d", len(c.BiasItems))
	}
	if !c.BiasItems[0].Pass || c.BiasItems[1].Pass {
		t.Fatalf("明细方向应分别为支持/不支持：%+v", c.BiasItems)
	}
	if math.Abs(c.CapFactor-0.85) > 1e-9 {
		t.Fatalf("非交易时段应只乘 0.85，实际 %v", c.CapFactor)
	}

	drag := &QuantMarketContext{
		Book: &QuantBookFlow{OBI2: -0.5},
		ETF:  &QuantETFLens{ChannelValid: true, ChannelSpread: 5, ImpliedGold: 700},
		Gate: &QuantTradeGate{Trading: false},
	}
	fuseQuantContext(drag)
	if drag.Bias != -2 {
		t.Fatalf("盘口卖压 −1 与渠道偏贵 −1 应为 −2，实际 %d", drag.Bias)
	}
	if drag.CapFactor < quantCtxCapFloor || math.Abs(drag.CapFactor-quantCtxCapFloor) > 1e-9 {
		t.Fatalf("仓位系数应被 0.70 兜底，实际 %v", drag.CapFactor)
	}
}

func TestFuseQuantContextNoData(t *testing.T) {
	c := &QuantMarketContext{}
	fuseQuantContext(c)
	if c.Bias != 0 || c.CapFactor != 1 {
		t.Fatalf("无数据时不应改变结论：bias=%d cap=%v", c.Bias, c.CapFactor)
	}
}

func TestFuseNoteText(t *testing.T) {
	if got := fuseNoteText(4, 7, 0, "持有 / 轻仓试探"); got == "" {
		t.Fatal("缺少融合说明")
	}
	up := fuseNoteText(4, 7, 1, "买入（分批建仓）")
	if up == fuseNoteText(4, 7, -1, "持有 / 轻仓试探") {
		t.Fatal("加分与减分的说明应不同")
	}
}

func TestQuantContextNotesPlainTalk(t *testing.T) {
	c := &QuantMarketContext{
		Book:  &QuantBookFlow{BiasText: "买盘略厚", BuyNear: 6, SellNear: 4, BidWall: 99.5, BidWallVol: 3, AskWall: 101, AskWallVol: 2},
		Basis: &QuantBasis{Available: true, FuturesName: "沪金2702", FuturesPx: 101.5, BasisCny: 1.5, State: "期货升水"},
		ETF:   &QuantETFLens{ChannelValid: true, ChannelSpread: 2.4, Ret20Pct: 1.2, GoldRet20Pct: 0.6, MomentumGapPct: 0.6},
		Gate:  &QuantTradeGate{Note: "交易中"},
	}
	notes := quantContextNotes(c)
	if len(notes) != 4 {
		t.Fatalf("应有 4 段解读，实际 %d：%v", len(notes), notes)
	}
	for _, n := range notes {
		if n == "" {
			t.Fatal("解读不应为空")
		}
	}
}

func TestMedianOf(t *testing.T) {
	if got := medianOf([]float64{3, 1, 2}); got != 2 {
		t.Fatalf("奇数中位数应为 2，实际 %v", got)
	}
	if got := medianOf([]float64{4, 1, 3, 2}); got != 2.5 {
		t.Fatalf("偶数中位数应为 2.5，实际 %v", got)
	}
	if got := medianOf(nil); got != 0 {
		t.Fatalf("空集应为 0，实际 %v", got)
	}
}

func TestFillSpotBasisFallback(t *testing.T) {
	// 京东内外盘序列为空时，必须用新浪现货补上并刷新说明
	b := analyzeBasis(nil, nil, 784.45)
	if b.Available {
		t.Fatal("没有期货也没有价差时不应可用")
	}
	spot := &quotes.SpotQuote{Name: "上金所 AU9999", Price: 785.51, Date: time.Now().In(time.FixedZone("CST", 8*3600)).Format("2006-01-02"), Time: time.Now().In(time.FixedZone("CST", 8*3600)).Format("15:04:05")}
	if !fillSpotBasis(b, spot, 784.45) {
		t.Fatal("现货回填失败")
	}
	if !b.Available || !b.Au9999Valid || b.Au9999 != 785.51 {
		t.Fatalf("现货字段不对：%+v", b)
	}
	if b.Au9999VsJd < 1.05 || b.Au9999VsJd > 1.07 {
		t.Errorf("积存金 vs 现货 = %v，期望约 1.06", b.Au9999VsJd)
	}
	if !b.Au9999Fresh {
		t.Error("刚取的现货应判定为新鲜")
	}
	if b.Note == "" || !strings.Contains(b.Note, "AU9999") {
		t.Errorf("说明未刷新：%q", b.Note)
	}
}

func TestSpotFreshRejectsStale(t *testing.T) {
	cst := time.FixedZone("CST", 8*3600)
	stale := &quotes.SpotQuote{Date: "2026-12-24", Time: "15:30:01"}
	if spotFresh(stale, 15*time.Minute) {
		t.Error("收盘定格价不能算新鲜")
	}
	now := time.Now().In(cst)
	fresh := &quotes.SpotQuote{Date: now.Format("2006-01-02"), Time: now.Format("15:04:05")}
	if !spotFresh(fresh, 15*time.Minute) {
		t.Error("刚刚的报价应算新鲜")
	}
	if spotFresh(&quotes.SpotQuote{}, time.Minute) {
		t.Error("缺时间应判为不新鲜")
	}
}

func TestFuseSkipsStaleSpot(t *testing.T) {
	// 定格现货价即使偏离很大也不能改分，否则夜间会造出假买卖信号
	c := &QuantMarketContext{
		Basis:     &QuantBasis{Available: true, Au9999: 800, Au9999Valid: true, Au9999Fresh: false, Au9999VsJd: 15.55},
		BiasItems: []QuantContextItem{},
		CapFactor: 1,
	}
	fuseQuantContext(c)
	if c.Bias != 0 {
		t.Errorf("不新鲜现货不应加分，bias=%d", c.Bias)
	}
	items := 0
	for _, it := range c.BiasItems {
		if strings.Contains(it.Name, "现货比价") {
			items++
			if it.Pass {
				t.Error("定格现货不应计为通过")
			}
		}
	}
	if items != 1 {
		t.Errorf("现货比价应展示但不计分，实际条目 %d", items)
	}
}

func TestFuseScoresFreshSpot(t *testing.T) {
	c := &QuantMarketContext{
		Basis:     &QuantBasis{Available: true, Au9999: 786, Au9999Valid: true, Au9999Fresh: true, Au9999VsJd: 1.55},
		BiasItems: []QuantContextItem{},
		CapFactor: 1,
	}
	fuseQuantContext(c)
	if c.Bias != 1 {
		t.Errorf("积存金低于现货 1.55 元应 +1，bias=%d", c.Bias)
	}
}

func TestFuseDeltaAndCap(t *testing.T) {
	// 三条同向 +1 也必须封顶 ±2，且每条明细要带真实 delta（中性项是 0 而不是 -1）
	c := &QuantMarketContext{
		Book:      &QuantBookFlow{OBI2: 0.35, BiasText: "买盘偏厚", BuyNear: 8, SellNear: 4},
		ETF:       &QuantETFLens{ChannelValid: true, ChannelSpread: -2.5, ImpliedGold: 784, CalibSamples: 20},
		Basis:     &QuantBasis{Available: true, Au9999: 786, Au9999Valid: true, Au9999Fresh: true, Au9999VsJd: 1.6},
		BiasItems: []QuantContextItem{},
		CapFactor: 1,
	}
	fuseQuantContext(c)
	if c.Bias != quantCtxBiasCap {
		t.Errorf("同向三条应封顶 %d，实际 %d", quantCtxBiasCap, c.Bias)
	}
	if len(c.BiasItems) != 3 {
		t.Fatalf("明细数 = %d，期望 3", len(c.BiasItems))
	}
	for _, it := range c.BiasItems {
		if it.Delta != 1 {
			t.Errorf("%s 的 delta 应为 1，实际 %d", it.Name, it.Delta)
		}
	}

	neutral := &QuantMarketContext{
		Book:      &QuantBookFlow{OBI2: 0.01, BiasText: "买卖大致平衡"},
		BiasItems: []QuantContextItem{},
		CapFactor: 1,
	}
	fuseQuantContext(neutral)
	if neutral.Bias != 0 {
		t.Errorf("平衡盘口不应改分，bias=%d", neutral.Bias)
	}
	if len(neutral.BiasItems) != 1 || neutral.BiasItems[0].Delta != 0 {
		t.Errorf("中性项 delta 应为 0：%+v", neutral.BiasItems)
	}
}
