package market

import (
	"math"
	"strings"
	"testing"
)

func synthBars(closes []float64) []Candle {
	out := make([]Candle, len(closes))
	for i, c := range closes {
		out[i] = Candle{
			T:     int64(1700000000 + i*86400),
			Open:  c,
			High:  c * 1.01,
			Low:   c * 0.99,
			Close: c,
		}
	}
	return out
}

func TestPearsonKnown(t *testing.T) {
	x := []float64{1, 2, 3, 4, 5}
	y := []float64{2, 4, 6, 8, 10}
	if got := pearson(x, y); math.Abs(got-1) > 1e-9 {
		t.Fatalf("完全正相关应为 1，得到 %v", got)
	}
	if got := pearson(x, []float64{10, 8, 6, 4, 2}); math.Abs(got+1) > 1e-9 {
		t.Fatalf("完全负相关应为 -1，得到 %v", got)
	}
	if got := spearman(x, []float64{1, 4, 9, 16, 25}); math.Abs(got-1) > 1e-9 {
		t.Fatalf("单调非线性 Spearman 应为 1，得到 %v", got)
	}
}

func TestEMASeriesMatchesEMA(t *testing.T) {
	vals := make([]float64, 120)
	for i := range vals {
		vals[i] = 100 + float64(i)*0.5 + math.Sin(float64(i)/3)*4
	}
	for _, n := range []int{12, 20, 26, 50} {
		series := emaSeries(vals, n)
		if math.Abs(series[len(series)-1]-EMA(vals, n)) > 1e-9 {
			t.Fatalf("EMA%d 序列末值与项目 EMA 口径不一致", n)
		}
	}
}

func TestRSI14Bounds(t *testing.T) {
	up := make([]float64, 60)
	for i := range up {
		up[i] = 100 + float64(i)
	}
	if got := rsi14(up); got < 99 {
		t.Fatalf("单边上涨 RSI 应接近 100，得到 %v", got)
	}
	down := make([]float64, 60)
	for i := range down {
		down[i] = 200 - float64(i)
	}
	if got := rsi14(down); got > 1 {
		t.Fatalf("单边下跌 RSI 应接近 0，得到 %v", got)
	}
}

func TestBacktestUptrendProfitable(t *testing.T) {
	closes := make([]float64, 400)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.8
	}
	res := quantRunBacktest(synthBars(closes))
	if res.TotalRetPct <= 0 {
		t.Fatalf("单边上涨回测应盈利，得到 %v%%", res.TotalRetPct)
	}
	if res.BuyHoldRetPct <= 0 {
		t.Fatalf("单边上涨买入持有基准应为正")
	}
	if res.MaxDDPct < -15 {
		t.Fatalf("单边上涨回撤不应过大，得到 %v%%", res.MaxDDPct)
	}
}

func TestBacktestDowntrendFlat(t *testing.T) {
	closes := make([]float64, 400)
	for i := range closes {
		closes[i] = 900 - float64(i)*0.8
	}
	res := quantRunBacktest(synthBars(closes))
	if res.Trades != 0 {
		t.Fatalf("单边下跌（EMA20<EMA50）不应入场，得到 %d 笔", res.Trades)
	}
	if math.Abs(res.TotalRetPct) > 1e-9 {
		t.Fatalf("空仓净值应不变，得到 %v%%", res.TotalRetPct)
	}
	if res.BuyHoldRetPct >= 0 {
		t.Fatalf("买入持有基准应为负收益")
	}
}

// TestBacktestNoLookahead 只改最后一根 K 线的盘中最高价（不改收盘）：
// 信号与止损全部基于前一日数据，最后一根的盘中数据不应改变任何交易与净值。
func TestBacktestNoLookahead(t *testing.T) {
	closes := make([]float64, 300)
	for i := range closes {
		closes[i] = 600 + 40*math.Sin(float64(i)/18) + float64(i)*0.2
	}
	base := synthBars(closes)
	resA := quantRunBacktest(base)
	mod := append([]Candle(nil), base...)
	last := mod[len(mod)-1]
	last.High *= 1.5
	mod[len(mod)-1] = last
	resB := quantRunBacktest(mod)
	if resA.Trades != resB.Trades {
		t.Fatalf("未来数据泄漏：末根盘中改动改变了历史交易数 %d→%d", resA.Trades, resB.Trades)
	}
	if math.Abs(resA.TotalRetPct-resB.TotalRetPct) > 1e-9 {
		t.Fatalf("未来数据泄漏：末根盘中改动改变了净值 %v→%v", resA.TotalRetPct, resB.TotalRetPct)
	}
}

func TestWalkForwardRollingWindows(t *testing.T) {
	closes := make([]float64, 480)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.25 + 30*math.Sin(float64(i)/15)
	}
	bars := synthBars(closes)
	wf := quantWalkForward(bars)
	if wf.FoldCount < 2 || len(wf.Folds) != wf.FoldCount {
		t.Fatalf("expected multiple rolling folds, got count=%d len=%d", wf.FoldCount, len(wf.Folds))
	}
	for i := 1; i < len(wf.Folds); i++ {
		if wf.Folds[i].Start <= wf.Folds[i-1].Start {
			t.Fatalf("folds should roll forward in time: %v then %v", wf.Folds[i-1].Start, wf.Folds[i].Start)
		}
	}
	if wf.Summary == "" || !strings.Contains(wf.Summary, "滚动样本外窗口") {
		t.Fatalf("unexpected walk-forward summary: %q", wf.Summary)
	}
	if math.IsNaN(wf.TotalRetPct) || math.IsNaN(wf.Sharpe) || math.IsNaN(wf.MaxDDPct) {
		t.Fatalf("walk-forward metrics contain NaN: %+v", wf)
	}
	if wf.PositiveFolds < 0 || wf.PositiveFolds > wf.FoldCount || wf.BeatBuyHoldFolds > wf.FoldCount {
		t.Fatalf("invalid fold counts: %+v", wf)
	}
	// 数据过短时不生成窗口。
	shortWF := quantWalkForward(bars[:100])
	if shortWF.FoldCount != 0 || shortWF.Summary == "" {
		t.Fatalf("short history should not produce folds: %+v", shortWF)
	}
}

func TestParamSensitivityRows(t *testing.T) {
	closes := make([]float64, 400)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.8
	}
	bars := synthBars(closes)
	sen := quantParamSensitivity(bars)
	if sen.TotalCount != 13 || len(sen.Rows) != 13 {
		t.Fatalf("expected 13 parameter rows, got total=%d len=%d", sen.TotalCount, len(sen.Rows))
	}
	if !sen.Rows[0].IsBase || sen.Rows[0].Group != "基准" {
		t.Fatalf("first row should be base: %+v", sen.Rows[0])
	}
	base := quantRunBacktest(bars)
	if math.Abs(sen.BaseRetPct-base.TotalRetPct) > 1e-9 || math.Abs(sen.BaseSharpe-base.Sharpe) > 1e-9 {
		t.Fatalf("base sensitivity row should match full backtest: sen=%+v bt=%+v", sen, base)
	}
	if sen.PositiveCount < 1 || sen.PositiveCount > sen.TotalCount {
		t.Fatalf("invalid positive count: %d/%d", sen.PositiveCount, sen.TotalCount)
	}
	if sen.TotalRetMinPct > sen.TotalRetMaxPct || sen.SharpeMin > sen.SharpeMax {
		t.Fatalf("invalid min/max: %+v", sen)
	}
	if !strings.Contains(sen.Summary, "组参数") {
		t.Fatalf("unexpected sensitivity summary: %q", sen.Summary)
	}
}

func TestRealizedVolZeroOnFlat(t *testing.T) {
	closes := make([]float64, 80)
	for i := range closes {
		closes[i] = 700
	}
	if v := realizedVolAnn(synthBars(closes), 20, 252); v != 0 {
		t.Fatalf("价格不变时波动率应为 0，得到 %v", v)
	}
}

func TestResolveGoldPremiumAnchors(t *testing.T) {
	synLast := 800.0
	fx := 7.0
	prev := 912.0
	price := 935.0

	// 优先用昨收锚定：日内现价变化不改变溢价，历史价位不会随现价平移。
	in := &HAGoldInput{Price: price, PrevClose: &prev}
	prem, src := resolveGoldPremium(in, synLast, fx)
	if src != "昨收" || math.Abs(prem-112) > 1e-9 {
		t.Fatalf("prev close anchor: got premium=%f src=%q", prem, src)
	}
	in.Price = 960
	prem2, _ := resolveGoldPremium(in, synLast, fx)
	if math.Abs(prem2-prem) > 1e-9 {
		t.Fatalf("premium should not depend on live price when prev close exists: %f vs %f", prem, prem2)
	}

	// 无昨收时用实时黄金对比折算价：溢价=积存金现价-实时折算人民币金价。
	xauCny := 905.0
	in2 := &HAGoldInput{Price: 930, Reference: &HAGoldReference{XAUCnyPerGram: &xauCny}}
	prem, src = resolveGoldPremium(in2, synLast, fx)
	if src != "实时黄金对比" || math.Abs(prem-25) > 1e-9 {
		t.Fatalf("live reference anchor: got premium=%f src=%q", prem, src)
	}

	// 仅有 XAUUSDT 与汇率时按 XAU×FX÷盎司 折算。
	xauUSD := 4000.0
	in3 := &HAGoldInput{Price: 930, Reference: &HAGoldReference{XAUUSDTPrice: &xauUSD}}
	prem, src = resolveGoldPremium(in3, synLast, fx)
	want := 930 - 4000*fx/quantOzToGram
	if src != "实时黄金对比" || math.Abs(prem-want) > 1e-9 {
		t.Fatalf("xauusdt anchor: got premium=%f src=%q want=%f", prem, src, want)
	}

	// 两者都缺失时兜底并标记来源，调用方会附带告警。
	prem, src = resolveGoldPremium(&HAGoldInput{Price: 930}, synLast, fx)
	if src != "现价兜底" || math.Abs(prem-130) > 1e-9 {
		t.Fatalf("fallback anchor: got premium=%f src=%q", prem, src)
	}
}

func TestATRSeriesMatchesComputeIndicators(t *testing.T) {
	closes := make([]float64, 100)
	for i := range closes {
		closes[i] = 700 + 10*math.Sin(float64(i)/5)
	}
	bars := synthBars(closes)
	series := atrSeries(bars, 14)
	ind := ComputeIndicators(bars)
	if math.Abs(series[len(series)-1]-ind.ATR) > 1e-9 {
		t.Fatalf("ATR 序列末值 %v 与 ComputeIndicators %v 不一致", series[len(series)-1], ind.ATR)
	}
}
