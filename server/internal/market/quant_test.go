package market

import (
	"math"
	"math/rand"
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
	if wf.FoldBarsMin < 20 || wf.FoldBarsMax > quantWFTestBars || wf.FoldBarsMin > wf.FoldBarsMax {
		t.Fatalf("invalid fold length stats: %+v", wf)
	}
	if wf.SignTestP <= 0 || wf.SignTestP > 1 || !strings.Contains(wf.Summary, "p≈") {
		t.Fatalf("sign test must be reported: %+v", wf)
	}
	if wf.BootP10Pct > wf.BootP90Pct {
		t.Fatalf("bootstrap CI must be ordered: %+v", wf)
	}
	// 数据过短时不生成窗口。
	shortWF := quantWalkForward(bars[:100])
	if shortWF.FoldCount != 0 || shortWF.Summary == "" {
		t.Fatalf("short history should not produce folds: %+v", shortWF)
	}
}

// TestWalkForwardChainMatchesFoldReturns 防回归：拼接后的累计收益必须严格等于各窗口收益的几何连乘。
// 历史缺陷是把窗口内累计净值当作日收益率重复连乘，导致累计收益与买入持有数值数量级爆炸
// （真机曾出现「累计 +1599.1%、买入持有 +4925119.7%」，同时窗口收益均值仅 1.88%，自相矛盾）。
func TestWalkForwardChainMatchesFoldReturns(t *testing.T) {
	closes := make([]float64, 480)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.25 + 30*math.Sin(float64(i)/15)
	}
	wf := quantWalkForward(synthBars(closes))
	if wf.FoldCount < 2 {
		t.Fatalf("need multiple folds, got %d", wf.FoldCount)
	}
	geo, geoBH := 1.0, 1.0
	for _, f := range wf.Folds {
		geo *= 1 + f.TotalRetPct/100
		geoBH *= 1 + f.BuyHoldRetPct/100
	}
	wantRet := (geo - 1) * 100
	if math.Abs(wf.TotalRetPct-wantRet) > 1e-6*math.Max(1, math.Abs(wantRet)) {
		t.Fatalf("chained strategy return %.6f%% must equal product of fold returns %.6f%%", wf.TotalRetPct, wantRet)
	}
	wantBH := (geoBH - 1) * 100
	if math.Abs(wf.BuyHoldRetPct-wantBH) > 1e-6*math.Max(1, math.Abs(wantBH)) {
		t.Fatalf("chained buy&hold return %.6f%% must equal product of fold returns %.6f%%", wf.BuyHoldRetPct, wantBH)
	}
	// 几何累计的上界：每窗收益有界时，累计不得超过 (1+max|r|)^n。
	maxAbs := 0.0
	for _, f := range wf.Folds {
		if a := math.Abs(f.TotalRetPct); a > maxAbs {
			maxAbs = a
		}
	}
	bound := (math.Pow(1+maxAbs/100, float64(wf.FoldCount)) - 1) * 100
	if math.Abs(wf.TotalRetPct) > bound+1e-6 {
		t.Fatalf("chained return %.2f%% exceeds bound %.2f%% implied by fold returns", wf.TotalRetPct, bound)
	}
	// 净值曲线最大回撤必须落在 [-100%, 0]；越界说明曲线不是净值序列。
	if wf.MaxDDPct > 0 || wf.MaxDDPct < -100 {
		t.Fatalf("chained max drawdown must be within [-100,0], got %.2f", wf.MaxDDPct)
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

// 窗口口径：策略与买入持有必须同点起算，窗口末仍持仓的头寸计为一次强制平仓交易。
func TestWindowMetricsAndForcedExit(t *testing.T) {
	closes := make([]float64, 400)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.8
	}
	bars := synthBars(closes)
	folds := quantFoldRanges(len(bars))
	if len(folds) < 2 {
		t.Fatalf("expected multiple folds, got %d", len(folds))
	}
	prevEnd := 0
	for _, f := range folds {
		if f.start < quantWFWarmupBars || f.end > len(bars) || f.end-f.start < 20 {
			t.Fatalf("fold out of spec: %+v", f)
		}
		if prevEnd > 0 && f.start != prevEnd {
			t.Fatalf("folds must be contiguous and non-overlapping: %+v (prev end %d)", f, prevEnd)
		}
		prevEnd = f.end
		run := quantRunBacktestWindow(bars[:f.end], defaultQuantParams(), f.start)
		if run.Bars != len(run.equityCurve) || run.Bars != len(run.bhCurve) {
			t.Fatalf("Bars must equal curve points: %d vs %d/%d", run.Bars, len(run.equityCurve), len(run.bhCurve))
		}
		if run.bhCurve[0] != 1 || run.equityCurve[0] > 1 {
			t.Fatalf("strategy and buy-and-hold must start at the same bar: bh=%v eq=%v", run.bhCurve[0], run.equityCurve[0])
		}
		// 单边上涨不会触发止损：窗口末的持仓必须计为一次交易，否则胜率统计漏掉最大的一笔
		if run.Trades != 1 || run.WinRatePct != 100 {
			t.Fatalf("window-end position must count as a forced-exit trade: %+v", run.QuantBacktest)
		}
		if run.TotalRetPct >= run.BuyHoldRetPct {
			t.Fatalf("cost and T+1 must show up: strategy %v%% vs buy-and-hold %v%%", run.TotalRetPct, run.BuyHoldRetPct)
		}
	}
}

// 窗口开始处的指标只能用窗口前的历史：单独用窗口前的数据计算必须得到同一个值。
func TestFoldIndicatorsUseOnlyPastData(t *testing.T) {
	closes := make([]float64, 480)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.25 + 30*math.Sin(float64(i)/15)
	}
	folds := quantFoldRanges(len(closes))
	if len(folds) < 2 {
		t.Fatalf("expected folds, got %d", len(folds))
	}
	fullFast, fullSlow := emaSeries(closes, 20), emaSeries(closes, 50)
	for _, f := range folds {
		headFast, headSlow := emaSeries(closes[:f.start], 20), emaSeries(closes[:f.start], 50)
		if math.Abs(fullFast[f.start-1]-headFast[len(headFast)-1]) > 1e-12 {
			t.Fatalf("EMA20 at fold start %d leaked future data", f.start)
		}
		if math.Abs(fullSlow[f.start-1]-headSlow[len(headSlow)-1]) > 1e-12 {
			t.Fatalf("EMA50 at fold start %d leaked future data", f.start)
		}
	}
}

func TestBinomTwoSidedPValue(t *testing.T) {
	if p := binomTwoSidedP(10, 10); math.Abs(p-0.001953125) > 1e-9 {
		t.Fatalf("10/10 正收益窗口的双侧 p 应约为 0.001953，得到 %v", p)
	}
	if p := binomTwoSidedP(10, 5); p != 1 {
		t.Fatalf("半数正收益不应给出显著 p，得到 %v", p)
	}
	if p := binomTwoSidedP(10, 4); p >= 1 || p <= 0 {
		t.Fatalf("4/10 应给出 (0,1) 内的双侧 p，得到 %v", p)
	}
	if p := binomTwoSidedP(0, 0); p != 1 {
		t.Fatalf("无窗口时 p 应为 1，得到 %v", p)
	}
	closes := make([]float64, 480)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.25 + 30*math.Sin(float64(i)/15)
	}
	wf := quantWalkForward(synthBars(closes))
	if wf.FoldCount > 0 && (wf.SignTestP <= 0 || wf.SignTestP > 1) {
		t.Fatalf("p must be a probability: %v", wf.SignTestP)
	}
}

func TestBootstrapPercentilesReproducible(t *testing.T) {
	vals := []float64{3.2, -1.1, 0.5, 2.4, 4.0, -0.3, 1.7, 3.1}
	lo1, hi1 := bootstrapMeanPercentiles(vals, 500, rand.New(rand.NewSource(7)))
	lo2, hi2 := bootstrapMeanPercentiles(vals, 500, rand.New(rand.NewSource(7)))
	if lo1 != lo2 || hi1 != hi2 {
		t.Fatalf("同一种子必须可复现：%.4f/%.4f vs %.4f/%.4f", lo1, hi1, lo2, hi2)
	}
	if lo1 > hi1 {
		t.Fatalf("百分位必须有序：%v > %v", lo1, hi1)
	}
	minV, maxV := math.Inf(-1), math.Inf(1)
	for _, v := range vals {
		if v < minV {
			minV = v
		}
		if v > maxV {
			maxV = v
		}
	}
	if lo1 < minV || hi1 > maxV {
		t.Fatalf("置信区间必须落在窗口收益区间 [%v, %v] 内，得到 %v/%v", minV, maxV, lo1, hi1)
	}
	if lo, hi := bootstrapMeanPercentiles(vals[:1], 500, rand.New(rand.NewSource(1))); lo != 0 || hi != 0 {
		t.Fatalf("单窗口样本太小不应给出置信区间：%v/%v", lo, hi)
	}
}

func TestBreakEvenCostAndCostMonotonicity(t *testing.T) {
	// 边际很小的序列：盈亏平衡成本落在 (基准假设, 求解上限) 之间
	closes := make([]float64, 100)
	for i := range closes {
		closes[i] = 500 * (1 + 0.0005*float64(i)) * (1 + 0.0001*math.Sin(float64(i)/4))
	}
	bars := synthBars(closes)
	p := defaultQuantParams()
	cost, note := quantBreakEvenCostPct(bars)
	if math.Abs(quantRunBacktestWithParams(bars, p).TotalRetPct) < 1e-9 {
		t.Fatalf("构造序列应能成交并产生成本前正收益")
	}
	if cost <= quantCostRT*100 || cost >= 5 {
		t.Fatalf("盈亏平衡成本应高于基准假设且低于上限，得到 %v%%（%s）", cost, note)
	}
	if got := quantRunBacktestWithParams(bars, quantParamsWithCost(p, cost/100)).TotalRetPct; math.Abs(got) > 1e-6 {
		t.Fatalf("盈亏平衡成本处收益应约为 0，得到 %v%%", got)
	}
	if got := quantRunBacktestWithParams(bars, quantParamsWithCost(p, cost/100+0.005)).TotalRetPct; got > 0 {
		t.Fatalf("高于盈亏平衡成本必须转负，得到 %v%%", got)
	}
	low := quantRunBacktestWithParams(bars, quantParamsWithCost(p, 0.001)).TotalRetPct
	high := quantRunBacktestWithParams(bars, quantParamsWithCost(p, 0.003)).TotalRetPct
	if low <= high {
		t.Fatalf("成本上升收益必须单调下降：%.4f%% vs %.4f%%", low, high)
	}

	// 无成本前优势：直接返回 0 并说明原因
	if got, n := quantBreakEvenCostPct(synthBars(make([]float64, 140))); got != 0 || !strings.Contains(n, "零成本") {
		t.Fatalf("无正收益时应给出零成本结论，得到 %v%%（%s）", got, n)
	}

	// 边际大于上限：标记上限而不是无解
	big := make([]float64, 400)
	for i := range big {
		big[i] = 500 + float64(i)*0.8
	}
	if got, n := quantBreakEvenCostPct(synthBars(big)); got != 5 || !strings.Contains(n, "上限") {
		t.Fatalf("边际超过求解上限时应标记上限，得到 %v%%（%s）", got, n)
	}
}

func TestSensitivityReportsFoldCountsAndBreakEven(t *testing.T) {
	closes := make([]float64, 400)
	for i := range closes {
		closes[i] = 500 + float64(i)*0.8
	}
	bars := synthBars(closes)
	sen := quantParamSensitivity(bars)
	if sen.FoldCount < 2 {
		t.Fatalf("expected folds for sensitivity, got %d", sen.FoldCount)
	}
	// 单边上涨每窗都盈利：基准逐窗正收益数应等于窗口数
	if sen.BaseFoldWins != sen.FoldCount {
		t.Fatalf("uptrend should win every fold: %d/%d", sen.BaseFoldWins, sen.FoldCount)
	}
	if sen.MinFoldWins < 0 || sen.MinFoldWins > sen.BaseFoldWins {
		t.Fatalf("invalid min fold wins: %+v", sen)
	}
	for _, row := range sen.Rows {
		if row.PositiveFolds < 0 || row.PositiveFolds > sen.FoldCount {
			t.Fatalf("row fold wins out of range: %+v", row)
		}
	}
	if !strings.Contains(sen.Summary, "逐窗") || !strings.Contains(sen.Summary, "盈亏平衡") {
		t.Fatalf("summary must report per-fold wins and break-even cost: %q", sen.Summary)
	}
	if sen.BreakEvenCostPct < 0 || sen.BreakEvenCostPct > 5 || sen.BreakEvenNote == "" {
		t.Fatalf("invalid break-even report: %+v", sen)
	}
}

// 序列顺序归一化：乱序/重复/非法时间戳输入必须被升序去重，否则指标与回测在倒序数据上系统性出错。
func TestNormalizeCandlesAsc(t *testing.T) {
	in := []Candle{
		{T: 300, Close: 3},
		{T: 100, Close: 1},
		{T: 200, Close: 2},
		{T: 0, Close: 0},     // 非法时间戳应被丢弃
		{T: 200, Close: 2.5}, // 重复时间戳应被去重（保留先到者）
		{T: 400, Close: 4},
	}
	got := normalizeCandlesAsc(in)
	if len(got) != 4 {
		t.Fatalf("expected 4 bars after dropping invalid/dup, got %d: %+v", len(got), got)
	}
	want := []int64{100, 200, 300, 400}
	for i, c := range got {
		if c.T != want[i] {
			t.Fatalf("bars not sorted ascending at %d: %+v", i, got)
		}
	}
	if got[1].Close != 2 {
		t.Fatalf("duplicate at same T must keep first occurrence, got %+v", got[1])
	}
}
