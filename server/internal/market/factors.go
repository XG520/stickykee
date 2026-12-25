package market

// 因子有效性检验与相关性分析。
//
// 方法论（公开可查）：
//   - 时间序列因子检验用 Spearman 秩相关 IC（秩相关对极端值不敏感，避免个别暴涨日主导结论）；
//   - 把全样本按时间顺序切成不重叠的 20 交易日区块，逐块计算 IC，得到 IC 均值、标准差、ICIR
//     （IC 均值 ÷ IC 标准差）与 t 统计量 t = mean ÷ (std/√块数)，双侧 p 值用正态近似；
//   - 多重检验：同时检验 10+ 个因子时，用 Benjamini-Hochberg 控制错误发现率（FDR q=0.05），
//     避免「多试几次总有一个显著」的假阳性；
//   - 分组收益：按因子值取最高 30% 与最低 30%，比较未来 5 日平均收益（多空收益差）；
//   - 所有检验使用全样本（全部有效交易日），不抽样、不挑窗口；样本量 N 在结果里如实给出。

import (
	"math"
	"sort"
)

const (
	quantICPrimaryHorizon = 5
	quantICBlockBars      = 20
	quantFDRQ             = 0.05
)

// QuantFactorTest 单个因子的有效性检验结果。
type QuantFactorTest struct {
	Key          string  `json:"key"`
	Name         string  `json:"name"`
	Category     string  `json:"category"`
	Hypothesis   string  `json:"hypothesis"`
	Direction    int     `json:"direction"`
	N            int     `json:"n"` // 参与检验的有效样本数（全样本）
	ValidTotal   int     `json:"valid_total"`
	IC1D         float64 `json:"ic_1d"`
	IC5D         float64 `json:"ic_5d"`
	IC20D        float64 `json:"ic_20d"`
	IC           float64 `json:"ic"` // 主口径 = 5 日
	BlockN       int     `json:"block_n"`
	ICMean       float64 `json:"ic_mean"`
	ICStd        float64 `json:"ic_std"`
	ICIR         float64 `json:"ic_ir"`
	ICIRAnn      float64 `json:"ic_ir_ann"`
	TStat        float64 `json:"t_stat"`
	PValue       float64 `json:"p_value"`
	SignHitPct   float64 `json:"sign_hit_pct"`
	TopRetPct    float64 `json:"top_ret_pct"`
	BotRetPct    float64 `json:"bot_ret_pct"`
	LongShortPct float64 `json:"long_short_pct"`
	EffectSize   string  `json:"effect_size"`
	FDRPassed    bool    `json:"fdr_passed"`
	Significant  bool    `json:"significant"`
	Consistent   bool    `json:"consistent"`
	Verdict      string  `json:"verdict"`
	Note         string  `json:"note"`
}

// QuantCorrPair 单个资产与黄金的日收益相关性。
type QuantCorrPair struct {
	Key            string  `json:"key"`
	Label          string  `json:"label"`
	Pearson        float64 `json:"pearson"`
	Spearman       float64 `json:"spearman"`
	Roll60Pear     float64 `json:"roll60_pearson"`
	N              int     `json:"n"`
	Interpretation string  `json:"interpretation"`
}

// QuantCorrMatrix 跨资产日对数收益相关矩阵。
type QuantCorrMatrix struct {
	Keys     []string        `json:"keys"`
	Labels   []string        `json:"labels"`
	Pearson  [][]float64     `json:"pearson"`
	Spearman [][]float64     `json:"spearman"`
	N        [][]int         `json:"n"`
	WithGold []QuantCorrPair `json:"with_gold"`
	From     string          `json:"from"`
	To       string          `json:"to"`
	Note     string          `json:"note"`
}

// avgRanks 平均秩（并列取平均），用于带并列值的 Spearman。
func avgRanks(v []float64) []float64 {
	n := len(v)
	idx := make([]int, n)
	for i := range idx {
		idx[i] = i
	}
	sort.SliceStable(idx, func(a, b int) bool { return v[idx[a]] < v[idx[b]] })
	out := make([]float64, n)
	for i := 0; i < n; {
		j := i
		for j+1 < n && v[idx[j+1]] == v[idx[i]] {
			j++
		}
		r := float64(i+j)/2 + 1
		for k := i; k <= j; k++ {
			out[idx[k]] = r
		}
		i = j + 1
	}
	return out
}

func quantSpearman(x, y []float64) float64 {
	if len(x) < 3 || len(x) != len(y) {
		return 0
	}
	return pearson(avgRanks(x), avgRanks(y))
}

// normalTwoSidedP 双侧正态近似 p 值：p = erfc(|t|/√2)。
func normalTwoSidedP(t float64) float64 {
	if math.IsNaN(t) || math.IsInf(t, 0) {
		return 0
	}
	return math.Erfc(math.Abs(t) / math.Sqrt2)
}

func countTrue(ok []bool) int {
	c := 0
	for _, v := range ok {
		if v {
			c++
		}
	}
	return c
}

// evalFactor 对单因子做全样本 IC / ICIR / t 检验 / 分组收益。
func evalFactor(f QuantFactorSeries, set QuantFactorSet) QuantFactorTest {
	n := len(f.Values)
	res := QuantFactorTest{
		Key: f.Key, Name: f.Name, Category: f.Category, Hypothesis: f.Hypothesis,
		Direction: f.Direction, ValidTotal: countTrue(f.Valid),
	}
	if n == 0 || res.ValidTotal < 60 {
		res.Verdict = "样本不足"
		res.Note = "有效样本少于 60 个交易日，不做结论"
		return res
	}
	icAt := func(fwd []float64, ok []bool) (float64, int) {
		xs, ys := make([]float64, 0, n), make([]float64, 0, n)
		for i := 0; i < n; i++ {
			if f.Valid[i] && ok[i] {
				xs = append(xs, f.Values[i])
				ys = append(ys, fwd[i])
			}
		}
		if len(xs) < 30 {
			return 0, len(xs)
		}
		return quantSpearman(xs, ys), len(xs)
	}
	res.IC1D, _ = icAt(set.Fwd1, set.Fwd1OK)
	res.IC5D, res.N = icAt(set.Fwd5, set.Fwd5OK)
	res.IC20D, _ = icAt(set.Fwd20, set.Fwd20OK)
	res.IC = res.IC5D

	// 主口径（5 日）的成对样本，按时间顺序切成不重叠块。
	xs, ys := make([]float64, 0, res.N), make([]float64, 0, res.N)
	for i := 0; i < n; i++ {
		if f.Valid[i] && set.Fwd5OK[i] {
			xs = append(xs, f.Values[i])
			ys = append(ys, set.Fwd5[i])
		}
	}
	if res.N < quantICBlockBars*4 {
		res.Verdict = "样本不足"
		res.Note = "全样本不足以切分 4 个 IC 区块"
		return res
	}
	blocks := res.N / quantICBlockBars
	blockIC := make([]float64, 0, blocks)
	for b := 0; b < blocks; b++ {
		s, e := b*quantICBlockBars, (b+1)*quantICBlockBars
		blockIC = append(blockIC, quantSpearman(xs[s:e], ys[s:e]))
	}
	res.BlockN = len(blockIC)
	mean, sd := 0.0, 0.0
	for _, v := range blockIC {
		mean += v
	}
	mean /= float64(len(blockIC))
	for _, v := range blockIC {
		sd += (v - mean) * (v - mean)
	}
	if len(blockIC) > 1 {
		sd = math.Sqrt(sd / float64(len(blockIC)-1))
	}
	res.ICMean, res.ICStd = mean, sd
	if sd > 0 {
		res.ICIR = mean / sd
		res.ICIRAnn = res.ICIR * math.Sqrt(252.0/float64(quantICBlockBars))
		res.TStat = mean / (sd / math.Sqrt(float64(len(blockIC))))
		res.PValue = normalTwoSidedP(res.TStat)
	} else {
		res.PValue = 1
	}
	hit := 0
	for _, v := range blockIC {
		if (v > 0 && res.IC > 0) || (v < 0 && res.IC < 0) {
			hit++
		}
	}
	res.SignHitPct = float64(hit) / float64(len(blockIC)) * 100

	// 分组收益：按因子值排序，最低 30% / 最高 30% 的未来 5 日平均收益。
	type pair struct{ x, y float64 }
	ps := make([]pair, len(xs))
	for i := range xs {
		ps[i] = pair{xs[i], ys[i]}
	}
	sort.Slice(ps, func(i, j int) bool { return ps[i].x < ps[j].x })
	m := int(float64(len(ps)) * 0.30)
	if m < 10 {
		m = 10
	}
	if m > len(ps)/2 {
		m = len(ps) / 2
	}
	sumBot, sumTop := 0.0, 0.0
	cnt := 0
	for i := 0; i < len(ps); i++ {
		if i < m {
			sumBot += ps[i].y
			cnt++
		} else if i >= len(ps)-m {
			sumTop += ps[i].y
			cnt++
		}
	}
	res.BotRetPct = sumBot / float64(m)
	res.TopRetPct = sumTop / float64(m)
	if f.Direction < 0 {
		// 假设是反向因子：值越低未来收益越高，多空收益差 = 低组 − 高组
		res.LongShortPct = res.BotRetPct - res.TopRetPct
	} else {
		res.LongShortPct = res.TopRetPct - res.BotRetPct
	}

	res.Significant = res.PValue < 0.05
	// 方向一致性：不仅总体 IC 要与假设同向，分块 IC 均值也要同向，
	// 否则说明相关性由个别时段主导、方向不稳定（趋势因子常见）。
	res.Consistent = (res.IC > 0 && f.Direction > 0) || (res.IC < 0 && f.Direction < 0)
	if res.Consistent && len(blockIC) > 0 && ((res.ICMean > 0 && res.IC < 0) || (res.ICMean < 0 && res.IC > 0)) {
		res.Consistent = false
	}
	// 经济显著性（效应量）：|IC| 门槛参考公开实践：<0.02 可忽略、≥0.02 弱、≥0.03 中等、≥0.05 强。
	// 大样本下 p 值很容易显著，但 IC=0.01 的信号扣掉成本后没有经济价值，所以判定同时要求 |IC|≥0.02。
	absIC := math.Abs(res.IC)
	switch {
	case absIC >= 0.05:
		res.EffectSize = "强"
	case absIC >= 0.03:
		res.EffectSize = "中等"
	case absIC >= 0.02:
		res.EffectSize = "弱"
	default:
		res.EffectSize = "可忽略"
	}
	switch {
	case res.N < 250:
		res.Verdict = "样本不足"
		res.Note = "全样本不足 250 个交易日，统计效力有限"
	case absIC < 0.02:
		res.Verdict = "可忽略"
		res.Note = "|IC|<0.02，经济显著性不足（即使 p<0.05 也不构成可利用信号）"
	case !res.Significant:
		res.Verdict = "不显著"
		res.Note = "IC 与 0 无显著差异，不能作为决策依据"
	case res.Consistent && res.PValue < 0.01 && absIC >= 0.05:
		res.Verdict = "强有效"
		res.Note = "方向与分块均值一致，|IC|≥0.05 且 p<0.01"
	case res.Consistent:
		res.Verdict = "有效"
		res.Note = "方向与分块均值一致，|IC|≥0.02 且 p<0.05"
	default:
		res.Verdict = "反向"
		res.Note = "显著但与假设方向相反（或总体与分块方向不一致），假设不成立"
	}
	return res
}

// applyFactorFDR 对全部因子检验做 Benjamini-Hochberg FDR 校正（q=0.05）。
func applyFactorFDR(tests []QuantFactorTest) {
	m := len(tests)
	if m == 0 {
		return
	}
	idx := make([]int, m)
	for i := range idx {
		idx[i] = i
	}
	sort.SliceStable(idx, func(a, b int) bool { return tests[idx[a]].PValue < tests[idx[b]].PValue })
	maxRank := 0
	for rank, id := range idx {
		thr := float64(rank+1) / float64(m) * quantFDRQ
		if tests[id].PValue <= thr {
			maxRank = rank + 1
		}
	}
	for rank, id := range idx {
		tests[id].FDRPassed = rank < maxRank
		v := tests[id].Verdict
		if tests[id].Significant && !tests[id].FDRPassed && (v == "强有效" || v == "有效") {
			tests[id].Verdict = "弱有效"
			tests[id].Note = "单次检验显著（|IC|≥0.02 且 p<0.05），但未通过多重检验 FDR 校正，仅作参考"
		}
	}
}

// analyzeQuantFactors 对所有因子做检验 + 相关性矩阵。
func analyzeQuantFactors(gold []Candle, set QuantFactorSet, aligned QuantAlignedSeries) ([]QuantFactorTest, QuantCorrMatrix) {
	tests := make([]QuantFactorTest, 0, len(set.Factors))
	for _, f := range set.Factors {
		tests = append(tests, evalFactor(f, set))
	}
	applyFactorFDR(tests)

	keys := []string{"gold"}
	labels := []string{"人民币金"}
	nameMap := map[string]string{
		"gold": "人民币金", "btc": "BTC", "crude": "WTI原油", "silver": "白银",
		"copper": "COMEX铜", "usdcny": "USDCNY", "comex": "COMEX黄金", "us10y": "美债10年收益率",
	}
	goldCloses := make([]float64, len(gold))
	goldValid := make([]bool, len(gold))
	for i, b := range gold {
		goldCloses[i] = b.Close
		goldValid[i] = b.Close > 0
	}
	series := map[string][]float64{"gold": goldCloses}
	valid := map[string][]bool{"gold": goldValid}
	order := []string{"btc", "crude", "silver", "copper", "usdcny", "comex", "us10y"}
	for _, k := range order {
		v, ok := aligned.Close[k], aligned.Valid[k]
		if len(v) != len(gold) || countTrue(ok) < 60 {
			continue
		}
		keys = append(keys, k)
		labels = append(labels, nameMap[k])
		series[k] = v
		valid[k] = ok
	}
	dim := len(keys)
	cm := QuantCorrMatrix{
		Keys: keys, Labels: labels,
		Pearson:  make([][]float64, dim),
		Spearman: make([][]float64, dim),
		N:        make([][]int, dim),
		Note:     "全样本日对数收益的 Pearson 与 Spearman 秩相关；不同资产按共同有效交易日成对计算（N 为各格样本数），Roll60 为最近 60 个共同交易日 Pearson。",
	}
	if len(gold) > 0 {
		cm.From, cm.To = cstDay(gold[0].T), cstDay(gold[len(gold)-1].T)
	}
	returnsOf := func(k string) ([]float64, []bool) {
		v, ok := series[k], valid[k]
		r := make([]float64, len(v))
		rok := make([]bool, len(v))
		for i := 1; i < len(v); i++ {
			if ok[i] && ok[i-1] && v[i] > 0 && v[i-1] > 0 {
				r[i] = math.Log(v[i] / v[i-1])
				rok[i] = true
			}
		}
		return r, rok
	}
	rets := map[string][]float64{}
	retsOK := map[string][]bool{}
	for _, k := range keys {
		rets[k], retsOK[k] = returnsOf(k)
	}
	for i := 0; i < dim; i++ {
		cm.Pearson[i] = make([]float64, dim)
		cm.Spearman[i] = make([]float64, dim)
		cm.N[i] = make([]int, dim)
		for j := 0; j < dim; j++ {
			xs, ys := make([]float64, 0, len(gold)), make([]float64, 0, len(gold))
			for t := 1; t < len(gold); t++ {
				if retsOK[keys[i]][t] && retsOK[keys[j]][t] {
					xs = append(xs, rets[keys[i]][t])
					ys = append(ys, rets[keys[j]][t])
				}
			}
			cm.N[i][j] = len(xs)
			if len(xs) >= 20 {
				cm.Pearson[i][j] = pearson(xs, ys)
				cm.Spearman[i][j] = quantSpearman(xs, ys)
			}
		}
	}
	// 与黄金的相关性摘要：全样本 + 最近 60 个共同交易日
	for j := 1; j < dim; j++ {
		k := keys[j]
		xs, ys := make([]float64, 0, len(gold)), make([]float64, 0, len(gold))
		for t := 1; t < len(gold); t++ {
			if retsOK["gold"][t] && retsOK[k][t] {
				xs = append(xs, rets["gold"][t])
				ys = append(ys, rets[k][t])
			}
		}
		if len(xs) < 30 {
			continue
		}
		pair := QuantCorrPair{
			Key: k, Label: nameMap[k],
			Pearson: cm.Pearson[0][j], Spearman: cm.Spearman[0][j], N: len(xs),
		}
		if len(xs) > 60 {
			pair.Roll60Pear = pearson(xs[len(xs)-60:], ys[len(ys)-60:])
		} else {
			pair.Roll60Pear = pearson(xs, ys)
		}
		pair.Interpretation = corrText(pair.Pearson, pair.Roll60Pear)
		cm.WithGold = append(cm.WithGold, pair)
	}
	return tests, cm
}

func corrText(full, roll float64) string {
	abs := math.Abs(full)
	base := "基本不相关"
	switch {
	case abs >= 0.7:
		base = "强相关"
	case abs >= 0.4:
		base = "中等相关"
	case abs >= 0.2:
		base = "弱相关"
	}
	if math.Abs(roll-full) >= 0.25 {
		return base + "（近 60 日相关性与全样本差异较大，关系可能正在漂移）"
	}
	return base
}
