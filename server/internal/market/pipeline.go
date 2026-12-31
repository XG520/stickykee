package market

// 量化全量数据管线：清洗 → 对齐 → 特征工程。
//
// 设计原则（改前先读）：
//  1. 只用真实上游数据，不补点、不造数：对齐时仅允许「最近一个交易日的收盘价顺延」，
//     且顺延跨度超过 quantMaxFillBars 根基准 K 线就判为缺失（Valid=false），不拿 0 或均值冒充；
//  2. 全量样本：不做随机抽样、不截断到「最近 N 根」；历史上限 quantFullHistoryMax 只防异常上游
//     返回超长数据把响应撑爆，并且被截断的根数会在清洗报告里显式披露；
//  3. 异常值只做有界缩尾（MAD 准则，8σ 外才动），不删除样本，避免「删掉不喜欢的行情」式选择偏差；
//  4. 所有因子值只用到 t 日及之前的数据；未来收益 fwd_h 用 t+1..t+h，严格避免未来函数。

import (
	"math"
	"sort"
	"time"
)

const (
	// quantOutlierSigma 异常值缩尾阈值：对数收益偏离中位数超过 8 倍稳健标准差（1.4826×MAD）才缩尾。
	quantOutlierSigma = 8.0
	// quantMaxFillBars 跨序列对齐时允许的最大顺延跨度（基准 K 线根数），覆盖周末/小长假。
	quantMaxFillBars = 5
	// quantFullHistoryMax 单序列最多保留的历史根数（约 24 年日线），仅防异常超长，非抽样窗口。
	quantFullHistoryMax = 6000
)

var quantCST = time.FixedZone("CST", 8*3600)

func cstDay(sec int64) string { return time.Unix(sec, 0).In(quantCST).Format("2006-01-02") }
func utcDay(sec int64) string { return time.Unix(sec, 0).UTC().Format("2006-01-02") }

// QuantCleanReport 清洗报告：每一个被丢弃/缩尾/去重的样本都要能说清原因与数量。
type QuantCleanReport struct {
	Raw                int    `json:"raw"`
	Kept               int    `json:"kept"`
	Deduped            int    `json:"deduped"`
	DroppedInvalid     int    `json:"dropped_invalid"`
	OutliersWinsorized int    `json:"outliers_winsorized"`
	From               string `json:"from,omitempty"`
	To                 string `json:"to,omitempty"`
	SpanBars           int    `json:"span_bars"`
	MaxGapBars         int    `json:"max_gap_bars"`
	Method             string `json:"method"`
}

// cleanCandleSeries 对日线序列做统一清洗：去重（同时间戳保留后者）、剔除非法值
// （时间≤0、收盘≤0、高低价倒挂）、按 MAD 准则对对日对数收益超过 8σ 的极端值做缩尾。
// dayFn 决定时间戳换算成哪个时区的交易日标签（黄金/汇率/商品用北京时间，BTC 用 UTC）。
func cleanCandleSeries(raw []Candle, dayFn func(int64) string) ([]Candle, QuantCleanReport) {
	rep := QuantCleanReport{
		Raw:    len(raw),
		Method: "去重(同时间戳保留后者) + 合法性过滤 + 对数收益 MAD(1.4826×) 8σ 缩尾；不删除样本、不插值",
	}
	if len(raw) == 0 {
		return nil, rep
	}
	sorted := make([]Candle, len(raw))
	copy(sorted, raw)
	sort.SliceStable(sorted, func(i, j int) bool { return sorted[i].T < sorted[j].T })
	out := make([]Candle, 0, len(sorted))
	for _, c := range sorted {
		if c.T <= 0 || c.Close <= 0 || math.IsNaN(c.Close) || math.IsInf(c.Close, 0) {
			rep.DroppedInvalid++
			continue
		}
		if c.High > 0 && c.Low > 0 && c.High < c.Low {
			rep.DroppedInvalid++
			continue
		}
		if len(out) > 0 && out[len(out)-1].T == c.T {
			rep.Deduped++
			out[len(out)-1] = c
			continue
		}
		out = append(out, c)
	}
	// 极端收益缩尾：用对数收益的中位数与 MAD 定界，只把越界的收盘价拉回边界，不改动其它样本。
	if len(out) > 2 {
		rets := make([]float64, 0, len(out)-1)
		for i := 1; i < len(out); i++ {
			rets = append(rets, math.Log(out[i].Close/out[i-1].Close))
		}
		med := quantMedian(rets)
		dev := make([]float64, len(rets))
		for i, r := range rets {
			dev[i] = math.Abs(r - med)
		}
		sigma := 1.4826 * quantMedian(dev)
		if sigma > 0 {
			lo, hi := med-quantOutlierSigma*sigma, med+quantOutlierSigma*sigma
			for i := 1; i < len(out); i++ {
				r := math.Log(out[i].Close / out[i-1].Close)
				if r < lo || r > hi {
					clamped := math.Max(lo, math.Min(hi, r))
					nc := out[i-1].Close * math.Exp(clamped)
					out[i].Close = nc
					if out[i].High < nc {
						out[i].High = nc
					}
					if out[i].Low <= 0 || out[i].Low > nc {
						out[i].Low = nc
					}
					rep.OutliersWinsorized++
				}
			}
		}
	}
	rep.Kept = len(out)
	if len(out) > 0 {
		rep.From = dayFn(out[0].T)
		rep.To = dayFn(out[len(out)-1].T)
		rep.SpanBars = len(out)
		if len(out) > 1 {
			span := int((out[len(out)-1].T - out[0].T) / 86400)
			rep.SpanBars = span + 1
			// 最大跳空（自然日）：用于披露节假日/停牌造成的空档
			for i := 1; i < len(out); i++ {
				gap := int((out[i].T - out[i-1].T) / 86400)
				if gap > rep.MaxGapBars {
					rep.MaxGapBars = gap
				}
			}
		}
	}
	return out, rep
}

func quantMedian(v []float64) float64 {
	if len(v) == 0 {
		return 0
	}
	cp := make([]float64, len(v))
	copy(cp, v)
	sort.Float64s(cp)
	n := len(cp)
	if n%2 == 1 {
		return cp[n/2]
	}
	return (cp[n/2-1] + cp[n/2]) / 2
}

// QuantAlignedSeries 以基准序列（黄金日线）的交易日为网格，对其余序列做按日对齐后的矩阵。
type QuantAlignedSeries struct {
	Dates []int64
	Keys  []string
	Close map[string][]float64
	Valid map[string][]bool
	Clean map[string]QuantCleanReport
}

// alignDailySeries 按交易日对齐：其他序列先按 dayFn 生成「日期→收盘」映射，
// 基准日没有该序列数据时，允许沿用最近一个已知收盘（最多连续 quantMaxFillBars 根基准 K 线）；
// 超过顺延跨度的位置标记为无效，不参与任何计算。
func alignDailySeries(base []Candle, others map[string][]Candle, dayFns map[string]func(int64) string, maxFill int) QuantAlignedSeries {
	res := QuantAlignedSeries{
		Dates: make([]int64, len(base)),
		Close: map[string][]float64{},
		Valid: map[string][]bool{},
		Clean: map[string]QuantCleanReport{},
	}
	for i, b := range base {
		res.Dates[i] = b.T
	}
	keys := make([]string, 0, len(others))
	for k := range others {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	res.Keys = keys
	n := len(base)
	for _, k := range keys {
		fn := dayFns[k]
		if fn == nil {
			fn = cstDay
		}
		bars, rep := cleanCandleSeries(others[k], fn)
		res.Clean[k] = rep
		vals := make([]float64, n)
		valid := make([]bool, n)
		if len(bars) > 0 {
			byDay := make(map[string]float64, len(bars))
			for _, b := range bars {
				byDay[fn(b.T)] = b.Close
			}
			lastVal, lastBase := 0.0, -1
			for i, b := range base {
				d := cstDay(b.T)
				if v, ok := byDay[d]; ok {
					vals[i] = v
					valid[i] = true
					lastVal, lastBase = v, i
					continue
				}
				if lastBase >= 0 && i-lastBase <= maxFill {
					vals[i] = lastVal
					valid[i] = true
				}
			}
		}
		res.Close[k] = vals
		res.Valid[k] = valid
	}
	return res
}

// QuantFactorSeries 一路因子在基准交易日网格上的取值。
type QuantFactorSeries struct {
	Key        string    `json:"key"`
	Name       string    `json:"name"`
	Category   string    `json:"category"`
	Hypothesis string    `json:"hypothesis"`
	Direction  int       `json:"direction"` // +1：因子值越大未来收益越高（假设方向）；-1 反之
	Values     []float64 `json:"-"`
	Valid      []bool    `json:"-"`
	Latest     float64   `json:"latest"`
	LatestOK   bool      `json:"latest_ok"`
}

// QuantFactorSet 因子库 + 未来收益标签（用于 IC 检验）。
type QuantFactorSet struct {
	Factors []QuantFactorSeries
	Fwd1    []float64
	Fwd1OK  []bool
	Fwd5    []float64
	Fwd5OK  []bool
	Fwd20   []float64
	Fwd20OK []bool
}

func forwardReturnSeries(closes []float64, horizon int) ([]float64, []bool) {
	n := len(closes)
	out := make([]float64, n)
	ok := make([]bool, n)
	for i := 0; i+horizon < n; i++ {
		if closes[i] > 0 && closes[i+horizon] > 0 {
			out[i] = (closes[i+horizon]/closes[i] - 1) * 100
			ok[i] = true
		}
	}
	return out, ok
}

func rsiSeries(closes []float64, period int) []float64 {
	n := len(closes)
	out := make([]float64, n)
	for i := range out {
		out[i] = 50
	}
	if n <= period {
		return out
	}
	pf := float64(period)
	var au, ad float64
	for i := 1; i <= period; i++ {
		d := closes[i] - closes[i-1]
		if d > 0 {
			au += d
		} else {
			ad -= d
		}
	}
	au /= pf
	ad /= pf
	set := func(i int) {
		if ad == 0 {
			out[i] = 100
			return
		}
		out[i] = 100 - 100/(1+au/ad)
	}
	set(period)
	for i := period + 1; i < n; i++ {
		d := closes[i] - closes[i-1]
		up, dn := 0.0, 0.0
		if d > 0 {
			up = d
		} else {
			dn = -d
		}
		au = (au*(pf-1) + up) / pf
		ad = (ad*(pf-1) + dn) / pf
		set(i)
	}
	return out
}

// buildQuantFactors 构建全量因子库。
// 所有因子只用 t 日及以前的数据（均线/RSI/MACD/波动/动量均为截至 t 日收盘的滚动值）。
func buildQuantFactors(gold []Candle, aligned QuantAlignedSeries) QuantFactorSet {
	n := len(gold)
	closes := make([]float64, n)
	for i, b := range gold {
		closes[i] = b.Close
	}
	set := QuantFactorSet{
		Fwd1:  mustFwd(closes, 1),
		Fwd5:  mustFwd(closes, 5),
		Fwd20: mustFwd(closes, 20),
	}
	set.Fwd1OK = mustFwdOK(closes, 1)
	set.Fwd5OK = mustFwdOK(closes, 5)
	set.Fwd20OK = mustFwdOK(closes, 20)

	ema20 := emaSeries(closes, 20)
	ema50 := emaSeries(closes, 50)
	ema200 := emaSeries(closes, 200)
	rsi := rsiSeries(closes, 14)
	e12 := emaSeries(closes, 12)
	e26 := emaSeries(closes, 26)
	dif := make([]float64, n)
	for i := range dif {
		dif[i] = e12[i] - e26[i]
	}
	dea := emaSeries(dif, 9)

	ret := make([]float64, n)
	for i := 1; i < n; i++ {
		if closes[i-1] > 0 {
			ret[i] = math.Log(closes[i] / closes[i-1])
		}
	}
	volAt := func(i, w int) float64 {
		if i < w {
			return 0
		}
		return stdSample(ret[i-w+1:i+1]) * math.Sqrt(252) * 100
	}
	vol20 := make([]float64, n)
	vol60 := make([]float64, n)
	for i := 0; i < n; i++ {
		vol20[i] = volAt(i, 20)
		vol60[i] = volAt(i, 60)
	}

	add := func(key, name, cat, hyp string, dir int, vals []float64, valid []bool) {
		f := QuantFactorSeries{
			Key: key, Name: name, Category: cat, Hypothesis: hyp, Direction: dir,
			Values: vals, Valid: valid,
		}
		for i := n - 1; i >= 0; i-- {
			if valid[i] {
				f.Latest = vals[i]
				f.LatestOK = true
				break
			}
		}
		set.Factors = append(set.Factors, f)
	}

	newArr := func(minIdx int) ([]float64, []bool) {
		return make([]float64, n), make([]bool, n)
	}

	// 1) 趋势类
	{
		v, ok := newArr(20)
		for i := 20; i < n; i++ {
			if ema20[i] > 0 {
				v[i] = (closes[i]/ema20[i] - 1) * 100
				ok[i] = true
			}
		}
		add("trend_ema20", "金价相对 EMA20 偏离", "趋势", "价格站上 20 日均线，趋势延续", 1, v, ok)
	}
	{
		v, ok := newArr(50)
		for i := 50; i < n; i++ {
			if ema50[i] > 0 {
				v[i] = (ema20[i]/ema50[i] - 1) * 100
				ok[i] = true
			}
		}
		add("trend_ema50", "EMA20 相对 EMA50 偏离", "趋势", "短期均线在长期均线上方，多头排列", 1, v, ok)
	}
	{
		v, ok := newArr(200)
		for i := 200; i < n; i++ {
			if ema200[i] > 0 {
				v[i] = (closes[i]/ema200[i] - 1) * 100
				ok[i] = true
			}
		}
		add("trend_ema200", "金价相对 EMA200 偏离", "趋势", "价格位于 200 日年线之上，长期趋势向上", 1, v, ok)
	}
	// 2) 动量类
	{
		v, ok := newArr(20)
		for i := 20; i < n; i++ {
			if closes[i-20] > 0 {
				v[i] = (closes[i]/closes[i-20] - 1) * 100
				ok[i] = true
			}
		}
		add("mom_20d", "20 日动量", "动量", "过去 20 日涨幅越大，未来延续概率越高（中期动量效应）", 1, v, ok)
	}
	{
		v, ok := newArr(60)
		for i := 60; i < n; i++ {
			if closes[i-60] > 0 {
				v[i] = (closes[i]/closes[i-60] - 1) * 100
				ok[i] = true
			}
		}
		add("mom_60d", "60 日动量", "动量", "季度级别趋势延续", 1, v, ok)
	}
	{
		v, ok := newArr(15)
		for i := 15; i < n; i++ {
			v[i] = rsi[i] - 50
			ok[i] = true
		}
		add("rsi14", "RSI14 相对 50 轴偏离", "动量", "RSI>50 说明买方主导，动能偏多", 1, v, ok)
	}
	{
		v, ok := newArr(34)
		for i := 34; i < n; i++ {
			if closes[i] > 0 {
				v[i] = (dif[i] - dea[i]) * 2 / closes[i] * 100
				ok[i] = true
			}
		}
		add("macd_hist", "MACD 柱（归一化）", "动量", "MACD 柱为正代表短期动能强于中期", 1, v, ok)
	}
	// 3) 波动类
	{
		v, ok := newArr(60)
		for i := 60; i < n; i++ {
			v[i] = vol20[i]
			ok[i] = true
		}
		add("vol_20d", "20 日已实现波动率（年化 %）", "波动", "低波动溢价：波动越低，未来风险调整收益越高", -1, v, ok)
	}
	{
		v, ok := newArr(60)
		for i := 60; i < n; i++ {
			if vol60[i] > 0 {
				v[i] = vol20[i] / vol60[i]
				ok[i] = true
			}
		}
		add("vol_ratio", "20 日/60 日波动比", "波动", "波动放大往往出现在趋势衰竭阶段，对未来收益偏负", -1, v, ok)
	}
	// 4) 反转类
	{
		v, ok := newArr(5)
		for i := 5; i < n; i++ {
			if closes[i-5] > 0 {
				v[i] = -(closes[i]/closes[i-5] - 1) * 100
				ok[i] = true
			}
		}
		add("rev_5d", "5 日短期反转（负的 5 日收益）", "反转", "短期涨幅过大后回调，跌多了反弹", 1, v, ok)
	}

	// 5) 跨市场：数字资产风险偏好 / 宏观商品 / 汇率 / 外盘金
	alignFactor := func(key, outKey, name, cat, hyp string, dir int, lag int, xform func(cur, prev float64) (float64, bool)) {
		vals, valid := aligned.Close[key], aligned.Valid[key]
		if len(vals) != n {
			return
		}
		// 至少 200 个有效点才纳入因子检验，否则视为数据源缺失。
		cnt := 0
		for _, ok := range valid {
			if ok {
				cnt++
			}
		}
		if cnt < 200 {
			return
		}
		v, ok := newArr(lag)
		for i := lag; i < n; i++ {
			if !valid[i] || !valid[i-lag] || prevZero(vals[i-lag]) {
				continue
			}
			if x, good := xform(vals[i], vals[i-lag]); good {
				v[i] = x
				ok[i] = true
			}
		}
		add(outKey, name, cat, hyp, dir, v, ok)
	}
	alignFactor("btc", "btc_mom_20d", "BTC 20 日动量", "跨市场-风险偏好", "加密资产领涨说明全球风险偏好回暖，利好黄金风险溢价", 1, 20, pctChange)
	alignFactor("btc", "btc_mom_5d", "BTC 5 日动量", "跨市场-风险偏好", "短期风险偏好变化", 1, 5, pctChange)
	alignFactor("crude", "crude_mom_20d", "原油 20 日动量", "宏观-商品", "原油上行抬升通胀预期，利多黄金保值需求", 1, 20, pctChange)
	alignFactor("silver", "silver_mom_20d", "白银 20 日动量", "跨市场-贵金属", "白银与黄金同属贵金属，银强则金强", 1, 20, pctChange)
	alignFactor("copper", "copper_mom_20d", "铜 20 日动量", "宏观-商品", "铜是经济景气温度量，景气回升利好风险资产与实物需求", 1, 20, pctChange)
	alignFactor("usdcny", "usdcny_mom_20d", "USDCNY 20 日变动", "宏观-汇率", "人民币贬值（USDCNY 上行）直接推升人民币计价金价", 1, 20, pctChange)
	alignFactor("comex", "comex_mom_20d", "COMEX 黄金 20 日动量", "行情-外盘", "外盘金价动量对国内金价有领先传导", 1, 20, pctChange)
	// 美债 10 年收益率（名义）：黄金定价的第一性宏观驱动。用 20 日变动（bp）而非绝对水平，
	// 收益率水平非平稳，变动才是可检验的信号方向（利率上行 → 持金机会成本上升 → 压制金价）。
	alignFactor("us10y", "us10y_chg_20d", "美债10年收益率 20 日变动（bp）", "宏观-利率", "美债利率快速上行提高持有无息资产的机会成本，历史上对金价偏负", -1, 20, bpChange)
	alignFactor("us10y", "us10y_chg_60d", "美债10年收益率 60 日变动（bp）", "宏观-利率", "季度级别的利率趋势对金价中期方向有主导影响", -1, 60, bpChange)
	// 金银比：黄金/白银的 20 日变化，比值上升=避险升温、白银跑输，往往出现在避险行情尾声，对未来金价偏负。
	alignFactor("gold_silver", "gold_silver_ratio_20d", "金银比 20 日变化", "跨市场-贵金属", "金银比走高代表避险/衰退交易，通常对未来金价偏负", -1, 20, pctChange)
	return set
}

// addGoldSilverRatio 用对齐后的黄金与白银收盘价推导「金银比」序列（两条都有效才算有效）。
// 单位常数（美元/盎司 vs 元/克）在 20 日变化率中抵消，不影响因子检验。
func addGoldSilverRatio(aligned *QuantAlignedSeries, gold []Candle) {
	n := len(gold)
	silver, ok := aligned.Close["silver"], aligned.Valid["silver"]
	if len(silver) != n || len(ok) != n {
		return
	}
	vals := make([]float64, n)
	valid := make([]bool, n)
	for i := 0; i < n; i++ {
		if ok[i] && silver[i] > 0 && gold[i].Close > 0 {
			vals[i] = gold[i].Close / silver[i]
			valid[i] = true
		}
	}
	aligned.Close["gold_silver"] = vals
	aligned.Valid["gold_silver"] = valid
	aligned.Keys = append(aligned.Keys, "gold_silver")
}

func prevZero(v float64) bool { return v == 0 || math.IsNaN(v) || math.IsInf(v, 0) }

func pctChange(cur, prev float64) (float64, bool) {
	if prev == 0 {
		return 0, false
	}
	return (cur/prev - 1) * 100, true
}

// bpChange 收益率/利差类序列的区间变动（% → bp）。
func bpChange(cur, prev float64) (float64, bool) {
	if prev == 0 {
		return 0, false
	}
	return (cur - prev) * 100, true
}

func mustFwd(closes []float64, h int) []float64 {
	v, _ := forwardReturnSeries(closes, h)
	return v
}
func mustFwdOK(closes []float64, h int) []bool {
	_, ok := forwardReturnSeries(closes, h)
	return ok
}
