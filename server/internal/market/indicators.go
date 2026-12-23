package market

import "math"

// ComputeIndicators 在已收盘 K 线上计算 ATR14、EMA20、MA5/MA10、支撑阻力与市场周期。
// 只使用历史数据，不引入未来函数。
func ComputeIndicators(bars []Candle) Indicators {
	if len(bars) == 0 {
		return Indicators{}
	}
	closes := make([]float64, len(bars))
	for i, b := range bars {
		closes[i] = b.Close
	}
	last := closes[len(closes)-1]
	atr := ATR(bars, 14)
	ema20 := EMA(closes, 20)
	ma5 := SMA(closes, 5)
	ma10 := SMA(closes, 10)
	cycle := ClassifyCycle(bars, atr, ema20)
	support, resistance := SupportResistance(bars, 40)
	changePct := 0.0
	if len(closes) > 1 && closes[len(closes)-2] != 0 {
		changePct = (last/closes[len(closes)-2] - 1) * 100
	}
	volatilityPct := 0.0
	if last != 0 {
		volatilityPct = atr / math.Abs(last) * 100
	}
	return Indicators{
		ATR:           atr,
		EMA20:         ema20,
		MA5:           ma5,
		MA10:          ma10,
		MarketCycle:   cycle,
		Support:       support,
		Resistance:    resistance,
		VolatilityPct: volatilityPct,
		ChangePct:     changePct,
	}
}

// SMA 简单移动平均（取最后 n 个；不足 n 时取已有均值）。
func SMA(values []float64, n int) float64 {
	if len(values) == 0 || n <= 0 {
		return 0
	}
	if len(values) < n {
		n = len(values)
	}
	sum := 0.0
	for _, v := range values[len(values)-n:] {
		sum += v
	}
	return sum / float64(n)
}

// EMA 指数移动平均，返回最新值。n 不足时退化到可用长度。
func EMA(values []float64, n int) float64 {
	if len(values) == 0 || n <= 0 {
		return 0
	}
	if len(values) < n {
		n = len(values)
	}
	k := 2.0 / float64(n+1)
	seed := 0.0
	for _, v := range values[:n] {
		seed += v
	}
	seed /= float64(n)
	ema := seed
	for _, v := range values[n:] {
		ema = v*k + ema*(1-k)
	}
	return ema
}

// ATR 使用 Wilder 平滑的真实波幅（与回测/看盘常用口径一致）。
func ATR(bars []Candle, period int) float64 {
	if len(bars) == 0 || period <= 0 {
		return 0
	}
	if len(bars) == 1 {
		return bars[0].High - bars[0].Low
	}
	tr := make([]float64, 0, len(bars)-1)
	for i := 1; i < len(bars); i++ {
		prevClose := bars[i-1].Close
		tr = append(tr, math.Max(
			bars[i].High-bars[i].Low,
			math.Max(math.Abs(bars[i].High-prevClose), math.Abs(bars[i].Low-prevClose)),
		))
	}
	if len(tr) <= period {
		sum := 0.0
		for _, v := range tr {
			sum += v
		}
		return sum / float64(len(tr))
	}
	sum := 0.0
	for _, v := range tr[:period] {
		sum += v
	}
	atr := sum / float64(period)
	for i := period; i < len(tr); i++ {
		atr = (atr*float64(period-1) + tr[i]) / float64(period)
	}
	return atr
}

// SupportResistance 用最近 n 根 K 线的最低/最高价作为近期支撑与阻力。
func SupportResistance(bars []Candle, n int) (support, resistance float64) {
	if len(bars) == 0 {
		return 0, 0
	}
	if n <= 0 || len(bars) < n {
		n = len(bars)
	}
	seg := bars[len(bars)-n:]
	lo, hi := seg[0].Low, seg[0].High
	for _, b := range seg[1:] {
		if b.Low < lo {
			lo = b.Low
		}
		if b.High > hi {
			hi = b.High
		}
	}
	return lo, hi
}

// ClassifyCycle 基于最近一段收盘价的线性回归斜率（以 ATR 归一）与 R² 判断市场周期：
// 极速上涨 / 上涨通道 / 震荡区间 / 下跌通道 / 极速下跌。
func ClassifyCycle(bars []Candle, atr, ema20 float64) string {
	if len(bars) < 8 {
		return "震荡区间"
	}
	n := 30
	if len(bars) < n {
		n = len(bars)
	}
	seg := bars[len(bars)-n:]
	xs := make([]float64, n)
	ys := make([]float64, n)
	for i, b := range seg {
		xs[i] = float64(i)
		ys[i] = b.Close
	}
	slope, r2 := linearRegression(xs, ys)
	last := seg[len(seg)-1].Close
	scale := atr
	if scale <= 0 {
		scale = math.Abs(last) * 0.002
	}
	if scale <= 0 {
		scale = 1e-9
	}
	strength := slope / scale
	switch {
	case strength > 0.40 && r2 > 0.50 && last >= ema20:
		return "极速上涨"
	case strength < -0.40 && r2 > 0.50 && last <= ema20:
		return "极速下跌"
	case strength > 0.08 && r2 > 0.20 && last >= ema20:
		return "上涨通道"
	case strength < -0.08 && r2 > 0.20 && last <= ema20:
		return "下跌通道"
	default:
		return "震荡区间"
	}
}

func linearRegression(xs, ys []float64) (slope, r2 float64) {
	n := len(xs)
	if n < 2 || len(ys) != n {
		return 0, 0
	}
	var sumX, sumY, sumXY, sumXX, sumYY float64
	for i := 0; i < n; i++ {
		x, y := xs[i], ys[i]
		sumX += x
		sumY += y
		sumXY += x * y
		sumXX += x * x
		sumYY += y * y
	}
	fn := float64(n)
	den := fn*sumXX - sumX*sumX
	if math.Abs(den) < 1e-12 {
		return 0, 0
	}
	slope = (fn*sumXY - sumX*sumY) / den
	intercept := (sumY - slope*sumX) / fn
	var ssRes, ssTot float64
	meanY := sumY / fn
	for i := 0; i < n; i++ {
		pred := slope*xs[i] + intercept
		ssRes += (ys[i] - pred) * (ys[i] - pred)
		ssTot += (ys[i] - meanY) * (ys[i] - meanY)
	}
	if ssTot < 1e-12 {
		return slope, 0
	}
	r2 = 1 - ssRes/ssTot
	if r2 < 0 {
		r2 = 0
	}
	if r2 > 1 {
		r2 = 1
	}
	return slope, r2
}
