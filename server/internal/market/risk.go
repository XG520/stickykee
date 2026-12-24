package market

// 风险评估与预期收益：全部基于全量历史日线（不抽样、不截断）。
//
// 口径（公开可查）：
//   - VaR / CVaR：历史模拟法（Historical Simulation），取全样本日对数收益的经验分位数；
//     VaR95 = −5% 分位数，CVaR95 = 尾部 5% 的平均损失，正值代表亏损幅度（%）；
//   - 最大回撤：峰谷法，记录峰值日、谷底日、修复日与持续交易日数，并列出历史前三大回撤事件作为压力情景；
//   - Sortino = (年化收益 − 无风险利率) ÷ 下行波动（只统计负收益的标准差，年化）；
//   - Calmar = 年化收益 ÷ 最大回撤；
//   - 预期收益：对全样本日收益做「移动块自助法」（Moving Block Bootstrap，块长 20 日，
//     保留短期自相关与波动聚集），固定随机种子 2000 次重采样，给出 5/20/60/252 交易日的前瞻分布。

import (
	"math"
	"math/rand"
	"sort"
)

const (
	quantRiskBootIters = 2000
	quantRiskBlockLen  = 20
	quantRiskBootSeed  = 20261224
)

// QuantStressEpisode 一次历史回撤事件（压力情景）。
type QuantStressEpisode struct {
	PeakDate     string  `json:"peak_date"`
	TroughDate   string  `json:"trough_date"`
	RecoveryDate string  `json:"recovery_date,omitempty"`
	DepthPct     float64 `json:"depth_pct"` // 负值
	DeclineBars  int     `json:"decline_bars"`
	RecoveryBars int     `json:"recovery_bars,omitempty"`
	Recovered    bool    `json:"recovered"`
}

// QuantHorizonReturn 某个持有期限的预期收益分布（块自助法）。
type QuantHorizonReturn struct {
	HorizonDays  int     `json:"horizon_days"`
	Label        string  `json:"label"`
	Iterations   int     `json:"iterations"`
	MeanPct      float64 `json:"mean_pct"`
	P5Pct        float64 `json:"p05_pct"`
	P25Pct       float64 `json:"p25_pct"`
	P50Pct       float64 `json:"p50_pct"`
	P75Pct       float64 `json:"p75_pct"`
	P95Pct       float64 `json:"p95_pct"`
	ProbLossPct  float64 `json:"prob_loss_pct"`
	ProbGain5Pct float64 `json:"prob_gain_5pct"`
}

// QuantRiskProfile 风险评估完整画像。
type QuantRiskProfile struct {
	SampleBars     int                  `json:"sample_bars"`
	From           string               `json:"from"`
	To             string               `json:"to"`
	AnnRetPct      float64              `json:"ann_ret_pct"`
	AnnVolPct      float64              `json:"ann_vol_pct"`
	DownsideVolPct float64              `json:"downside_vol_pct"`
	Sharpe         float64              `json:"sharpe"`
	Sortino        float64              `json:"sortino"`
	Calmar         float64              `json:"calmar"`
	VaR95Pct       float64              `json:"var_95_pct"`
	VaR99Pct       float64              `json:"var_99_pct"`
	CVaR95Pct      float64              `json:"cvar_95_pct"`
	CVaR99Pct      float64              `json:"cvar_99_pct"`
	MaxDDPct       float64              `json:"max_dd_pct"`
	MaxDDUpdate    string               `json:"max_dd_update"`
	CurrentDDPct   float64              `json:"current_dd_pct"`
	Skew           float64              `json:"skew"`
	ExcessKurt     float64              `json:"excess_kurt"`
	WorstDayPct    float64              `json:"worst_day_pct"`
	BestDayPct     float64              `json:"best_day_pct"`
	DownDayPct     float64              `json:"down_day_pct"`
	Roll60VolPct   float64              `json:"roll60_vol_pct"`
	VolRegime      string               `json:"vol_regime"`
	BetaBTC60      float64              `json:"beta_btc_60d"`
	BetaCrude60    float64              `json:"beta_crude_60d"`
	BetaSilver60   float64              `json:"beta_silver_60d"`
	BetaUSDCNY60   float64              `json:"beta_usdcny_60d"`
	Stress         []QuantStressEpisode `json:"stress_episodes"`
	Expected       []QuantHorizonReturn `json:"expected_returns"`
	RiskLevel      string               `json:"risk_level"`
	Notes          []string             `json:"notes"`
}

func quantileSorted(sorted []float64, q float64) float64 {
	if len(sorted) == 0 {
		return 0
	}
	if q <= 0 {
		return sorted[0]
	}
	if q >= 1 {
		return sorted[len(sorted)-1]
	}
	pos := q * float64(len(sorted)-1)
	lo := int(math.Floor(pos))
	hi := int(math.Ceil(pos))
	if lo == hi {
		return sorted[lo]
	}
	w := pos - float64(lo)
	return sorted[lo]*(1-w) + sorted[hi]*w
}

// computeQuantRisk 基于全量黄金日线 + 对齐后的跨资产序列计算风险画像。
func computeQuantRisk(gold []Candle, aligned QuantAlignedSeries) QuantRiskProfile {
	rp := QuantRiskProfile{Notes: []string{
		"VaR/CVaR 为历史模拟法（正值=亏损幅度），基于全样本日对数收益，不代表未来最大损失",
		"预期收益为移动块自助法（块长 20 日、2000 次、固定种子）得到的经验分布，不是收益预测承诺",
	}}
	n := len(gold)
	if n < 30 {
		rp.RiskLevel = "样本不足"
		return rp
	}
	closes := make([]float64, n)
	for i, b := range gold {
		closes[i] = b.Close
	}
	rets := make([]float64, n-1)
	for i := 1; i < n; i++ {
		rets[i-1] = math.Log(closes[i] / closes[i-1])
	}
	rp.SampleBars = n
	rp.From, rp.To = cstDay(gold[0].T), cstDay(gold[n-1].T)

	mean := 0.0
	for _, r := range rets {
		mean += r
	}
	mean /= float64(len(rets))
	annVol := stdSample(rets) * math.Sqrt(252)
	rp.AnnVolPct = annVol * 100
	rp.AnnRetPct = (math.Pow(closes[n-1]/closes[0], 252.0/float64(n-1)) - 1) * 100
	// 下行波动：只取负收益的均方根（以 0 为目标）
	ds := 0.0
	downCnt := 0
	for _, r := range rets {
		if r < 0 {
			ds += r * r
			downCnt++
		}
	}
	downVol := 0.0
	if downCnt > 1 {
		downVol = math.Sqrt(ds/float64(downCnt)) * math.Sqrt(252)
	}
	rp.DownsideVolPct = downVol * 100
	rp.DownDayPct = float64(downCnt) / float64(len(rets)) * 100
	if annVol > 0 {
		rp.Sharpe = (mean*252 - quantRF) / annVol
	}
	if downVol > 0 {
		rp.Sortino = (mean*252 - quantRF) / downVol
	}

	// 分位数风险
	sorted := make([]float64, len(rets))
	copy(sorted, rets)
	sort.Float64s(sorted)
	q05 := quantileSorted(sorted, 0.05)
	q01 := quantileSorted(sorted, 0.01)
	rp.VaR95Pct = -q05 * 100
	rp.VaR99Pct = -q01 * 100
	rp.WorstDayPct = sorted[0] * 100
	rp.BestDayPct = sorted[len(sorted)-1] * 100
	sumTail := func(q float64) float64 {
		s, c := 0.0, 0
		for _, r := range rets {
			if r <= q {
				s += r
				c++
			}
		}
		if c == 0 {
			return 0
		}
		return -s / float64(c) * 100
	}
	rp.CVaR95Pct = sumTail(q05)
	rp.CVaR99Pct = sumTail(q01)

	// 偏度与超额峰度
	if len(rets) > 3 {
		var m2, m3, m4 float64
		for _, r := range rets {
			d := r - mean
			m2 += d * d
			m3 += d * d * d
			m4 += d * d * d * d
		}
		m2 /= float64(len(rets))
		m3 /= float64(len(rets))
		m4 /= float64(len(rets))
		if m2 > 0 {
			rp.Skew = m3 / math.Pow(m2, 1.5)
			rp.ExcessKurt = m4/(m2*m2) - 3
		}
	}

	// 最大回撤与历史回撤事件
	type ep struct {
		peak, trough, rec int
		depth             float64
	}
	var episodes []ep
	var cur ep
	peak := 0
	inDD := false
	for i := 1; i < n; i++ {
		if closes[i] >= closes[peak] {
			if inDD {
				cur.rec = i
				episodes = append(episodes, cur)
				inDD = false
			}
			peak = i
			continue
		}
		if !inDD {
			cur = ep{peak: peak, trough: i, rec: -1, depth: closes[i]/closes[peak] - 1}
			inDD = true
		} else if closes[i] < closes[cur.trough] {
			cur.trough = i
			cur.depth = closes[i]/closes[peak] - 1
		}
	}
	if inDD {
		cur.rec = -1
		episodes = append(episodes, cur)
	}
	for _, e := range episodes {
		depthPct := e.depth * 100
		if depthPct < rp.MaxDDPct {
			rp.MaxDDPct = depthPct
			rp.MaxDDUpdate = cstDay(gold[e.trough].T)
		}
	}
	if rp.MaxDDPct < 0 {
		rp.Calmar = rp.AnnRetPct / math.Abs(rp.MaxDDPct)
	}
	// 当前回撤
	curPeak := closes[0]
	for _, c := range closes {
		if c > curPeak {
			curPeak = c
		}
	}
	rp.CurrentDDPct = (closes[n-1]/curPeak - 1) * 100

	// 压力情景：按深度排序取前三大回撤（不足三个就全部列出）
	eps := make([]ep, len(episodes))
	copy(eps, episodes)
	sort.Slice(eps, func(i, j int) bool { return eps[i].depth < eps[j].depth })
	limit := 3
	if len(eps) < limit {
		limit = len(eps)
	}
	for i := 0; i < limit; i++ {
		e := eps[i]
		if e.depth > -0.03 && i > 0 {
			break
		}
		se := QuantStressEpisode{
			PeakDate: cstDay(gold[e.peak].T), TroughDate: cstDay(gold[e.trough].T),
			DepthPct: e.depth * 100, DeclineBars: e.trough - e.peak, Recovered: e.rec >= 0,
		}
		if e.rec >= 0 {
			se.RecoveryDate = cstDay(gold[e.rec].T)
			se.RecoveryBars = e.rec - e.trough
		}
		rp.Stress = append(rp.Stress, se)
	}

	// 近 60 日波动与波动状态
	if len(rets) >= 60 {
		rp.Roll60VolPct = stdSample(rets[len(rets)-60:]) * math.Sqrt(252) * 100
	}
	switch {
	case rp.AnnVolPct >= 22:
		rp.RiskLevel = "高波动"
	case rp.AnnVolPct >= 13:
		rp.RiskLevel = "中等波动"
	default:
		rp.RiskLevel = "低波动"
	}
	if rp.Roll60VolPct > 0 && rp.AnnVolPct > 0 {
		ratio := rp.Roll60VolPct / rp.AnnVolPct
		switch {
		case ratio >= 1.3:
			rp.VolRegime = "当前波动高于历史常态（放量期）"
		case ratio <= 0.7:
			rp.VolRegime = "当前波动低于历史常态（缩量期）"
		default:
			rp.VolRegime = "当前波动接近历史常态"
		}
	}

	// 60 日 Beta（相对 BTC / 原油 / 白银 / 汇率）
	betaVs := func(key string) float64 {
		v, ok := aligned.Close[key], aligned.Valid[key]
		if len(v) != n {
			return 0
		}
		type xy struct{ g, a float64 }
		var pairs []xy
		for i := n - 1; i >= 1 && len(pairs) < 60; i-- {
			if ok[i] && ok[i-1] && v[i] > 0 && v[i-1] > 0 {
				pairs = append(pairs, xy{math.Log(closes[i] / closes[i-1]), math.Log(v[i] / v[i-1])})
			}
		}
		if len(pairs) < 20 {
			return 0
		}
		mg, ma := 0.0, 0.0
		for _, p := range pairs {
			mg += p.g
			ma += p.a
		}
		mg /= float64(len(pairs))
		ma /= float64(len(pairs))
		var cov, vara float64
		for _, p := range pairs {
			cov += (p.g - mg) * (p.a - ma)
			vara += (p.a - ma) * (p.a - ma)
		}
		if vara <= 0 {
			return 0
		}
		return cov / vara
	}
	rp.BetaBTC60 = betaVs("btc")
	rp.BetaCrude60 = betaVs("crude")
	rp.BetaSilver60 = betaVs("silver")
	rp.BetaUSDCNY60 = betaVs("usdcny")

	// 移动块自助法：预期收益分布
	rng := rand.New(rand.NewSource(quantRiskBootSeed))
	horizons := []struct {
		d int
		l string
	}{{5, "5 个交易日（约 1 周）"}, {20, "20 个交易日（约 1 月）"}, {60, "60 个交易日（约 1 季度）"}, {252, "252 个交易日（约 1 年）"}}
	for _, h := range horizons {
		vals := make([]float64, quantRiskBootIters)
		negative, gain5 := 0, 0
		for it := 0; it < quantRiskBootIters; it++ {
			acc := 0.0
			got := 0
			for got < h.d {
				start := rng.Intn(len(rets))
				for k := 0; k < quantRiskBlockLen && got < h.d; k++ {
					acc += rets[(start+k)%len(rets)]
					got++
				}
			}
			pct := (math.Exp(acc) - 1) * 100
			vals[it] = pct
			if pct < 0 {
				negative++
			}
			if pct >= 5 {
				gain5++
			}
		}
		sort.Float64s(vals)
		sum := 0.0
		for _, v := range vals {
			sum += v
		}
		rp.Expected = append(rp.Expected, QuantHorizonReturn{
			HorizonDays: h.d, Label: h.l, Iterations: quantRiskBootIters,
			MeanPct: sum / float64(len(vals)),
			P5Pct:   quantileSorted(vals, 0.05), P25Pct: quantileSorted(vals, 0.25),
			P50Pct: quantileSorted(vals, 0.50), P75Pct: quantileSorted(vals, 0.75),
			P95Pct:       quantileSorted(vals, 0.95),
			ProbLossPct:  float64(negative) / float64(len(vals)) * 100,
			ProbGain5Pct: float64(gain5) / float64(len(vals)) * 100,
		})
	}
	return rp
}

// quantStressLoss 在给定仓位下按历史压力情景估算对总资金的冲击（仓位 × 回撤幅度），用于报告。
func quantStressLoss(positionPct, depthPct float64) float64 {
	return positionPct / 100 * depthPct
}
