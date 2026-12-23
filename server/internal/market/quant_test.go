package market

import (
	"math"
	"testing"
)

func synthBars(closes []float64) []Candle {
	out := make([]Candle, len(closes))
	for i, c := range closes {
		out[i] = Candle{
			T:     int64(1700000000000 + i*86400000),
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

func TestRealizedVolZeroOnFlat(t *testing.T) {
	closes := make([]float64, 80)
	for i := range closes {
		closes[i] = 700
	}
	if v := realizedVolAnn(synthBars(closes), 20, 252); v != 0 {
		t.Fatalf("价格不变时波动率应为 0，得到 %v", v)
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
