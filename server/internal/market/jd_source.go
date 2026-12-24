package market

import (
	"fmt"
	"math"
	"sort"
	"time"
)

// ---------------- 京东金融实盘数据源（量化分析核心维度） ----------------
//
// 京东金融积存金报价是「用户实际成交的实盘口径」，与合成序列（伦敦金×汇率 + 溢价锚定）
// 在溢价水平、点差、报价时段、刷新频率上都存在结构性差异。因此把它作为独立维度接入
// 全流程分析，而不是简单地拼进历史序列：
//
//  1. 清洗：点位 → 去重、剔除脏点、按北京时区聚合成日线 OHLC，输出质量与一致性报告；
//  2. 趋势拟合：对数线性回归（斜率/年化/R²/残差波动）+ EMA/RSI + 与合成序列方向一致率；
//  3. 相关性校验：与合成人民币金、与 BTC 的 Pearson/Spearman、Beta、跟踪误差；
//  4. 风险测算：年化波动、下行波动、最大回撤、1 日 VaR95、溢价 Z 分位、持仓风险；
//  5. 影响权重：质量 × 样本 × 相关性强度 × 溢价稳定度 → 权重百分比，并给出置信度修正
//     与仓位系数，权重不足时自动降级为「仅参考」。
const (
	// jdMaxJumpLog 相邻点位对数收益上限：超过视为脏点（积存金日内波动远小于 25%）。
	jdMaxJumpLog = 0.25
	// jdMinBarsForAnalysis 参与结论修正所需的最少日线根数。
	jdMinBarsForAnalysis = 30
	// jdQualityGate 参与结论修正所需的最低质量分（0..1）。
	jdQualityGate = 0.5
)

// 京东金融报价时区（北京时间，无夏令时）。与合成序列对齐时统一用该时区取日期。
var jdZone = time.FixedZone("CST", 8*3600)

// JDPricePoint 上游报价点位（秒级时间戳 + 元/克）。
type JDPricePoint struct {
	T     int64   `json:"t"`
	Price float64 `json:"price"`
}

// QuantJDInput 调用方注入的京东金融数据源（凭证由用户在设置页自填，服务端拉取）。
type QuantJDInput struct {
	Source        string         `json:"source,omitempty"` // 数据来源说明
	Points        []JDPricePoint `json:"points,omitempty"` // 历史报价点位
	LivePrice     float64        `json:"live_price,omitempty"`
	HoldingsGram  float64        `json:"holdings_grams,omitempty"`
	AvailableGram float64        `json:"available_gram,omitempty"`
	CostPrice     float64        `json:"cost_price,omitempty"`
	TotalIncome   float64        `json:"total_income,omitempty"`
	// Trades 逐笔成交（含买入与卖出），用于 FIFO 已实现盈亏与执行质量分析。
	Trades []JDTrade `json:"trades,omitempty"`
}

// QuantJDQuality 数据质量与一致性报告。
type QuantJDQuality struct {
	SourcePoints    int              `json:"source_points"`
	DuplicatePoints int              `json:"duplicate_points"`
	InvalidPoints   int              `json:"invalid_points"`
	OutlierPoints   int              `json:"outlier_points"`
	IntradayPoints  int              `json:"intraday_points"`
	DailyBars       int              `json:"daily_bars"`
	SpanDays        int              `json:"span_days"`
	CoveragePct     float64          `json:"coverage_pct"`
	Score           float64          `json:"score"` // 0..1
	Checks          []QuantScoreItem `json:"checks"`
}

// QuantJDTrend 趋势拟合结果。
type QuantJDTrend struct {
	SlopeAnnPct           float64 `json:"slope_ann_pct"`
	R2                    float64 `json:"r2"`
	ResidualVolAnnPct     float64 `json:"residual_vol_ann_pct"`
	EMA20                 float64 `json:"ema20"`
	EMA60                 float64 `json:"ema60"`
	RSI14                 float64 `json:"rsi14"`
	Direction             string  `json:"direction"`
	AgreementWithSynthPct float64 `json:"agreement_with_synth_pct"`
	AgreementSamples      int     `json:"agreement_samples"`
	Divergent             bool    `json:"divergent"`
}

// QuantJDCorrelation 相关性校验结果。
type QuantJDCorrelation struct {
	Windows             []QuantCorrWindow `json:"windows"`
	PeerBTC             []QuantCorrWindow `json:"peer_btc"`
	Beta90              float64           `json:"beta_gold_90d"`
	TrackingErrorAnnPct float64           `json:"tracking_error_ann_pct"`
	SampleDays          int               `json:"sample_days"`
}

// QuantJDPremium 实盘相对合成序列的溢价结构。
type QuantJDPremium struct {
	Last    float64 `json:"last_cny_per_g"`
	Mean    float64 `json:"mean_cny_per_g"`
	Std     float64 `json:"std_cny_per_g"`
	ZScore  float64 `json:"zscore"`
	Pctile  float64 `json:"percentile"`
	Extreme bool    `json:"extreme"`
}

// QuantJDRisk 风险因子测算结果。
type QuantJDRisk struct {
	Vol20AnnPct       float64 `json:"vol20_ann_pct"`
	Vol60AnnPct       float64 `json:"vol60_ann_pct"`
	DownsideVolAnnPct float64 `json:"downside_vol_ann_pct"`
	MaxDDPct          float64 `json:"max_dd_pct"`
	VaR95Pct          float64 `json:"var95_pct"`
	VolVsSynthRatio   float64 `json:"vol_vs_synth_ratio"`
	Elevated          bool    `json:"elevated"`
}

// QuantJDPosition 实盘持仓风险。
type QuantJDPosition struct {
	HoldingsGram     float64 `json:"holdings_grams"`
	AvailableGram    float64 `json:"available_grams"`
	CostPrice        float64 `json:"cost_price"`
	MarketPrice      float64 `json:"market_price"`
	MarketValue      float64 `json:"market_value"`
	FloatingPnLCny   float64 `json:"floating_pnl_cny"`
	FloatingPnLPct   float64 `json:"floating_pnl_pct"`
	CostDeviationPct float64 `json:"cost_deviation_pct"`
	Note             string  `json:"note"`
}

// QuantJDWeightPart 影响权重分解项：ValuePct 为该因子得分，SharePct 为其权重占比。
type QuantJDWeightPart struct {
	Name     string  `json:"name"`
	ValuePct float64 `json:"value_pct"`
	SharePct float64 `json:"share_pct"`
	Detail   string  `json:"detail"`
}

// QuantJDWeight 影响权重与结论修正。
type QuantJDWeight struct {
	TotalPct            float64             `json:"total_pct"`
	Parts               []QuantJDWeightPart `json:"parts"`
	ConfidenceAdjustPct float64             `json:"confidence_adjust_pct"`
	PositionCapFactor   float64             `json:"position_cap_factor"`
	Applied             bool                `json:"applied"`
	Gate                string              `json:"gate"`
}

// QuantJDDimension 京东金融实盘维度完整输出。
type QuantJDDimension struct {
	Available   bool               `json:"available"`
	Source      string             `json:"source"`
	Quality     QuantJDQuality     `json:"quality"`
	Trend       QuantJDTrend       `json:"trend"`
	Correlation QuantJDCorrelation `json:"correlation"`
	Premium     QuantJDPremium     `json:"premium"`
	Risk        QuantJDRisk        `json:"risk"`
	Position    *QuantJDPosition   `json:"position,omitempty"`
	// TradeFlow 交易记录维度：FIFO 已实现盈亏、卖出择时质量、手续费与换手。
	TradeFlow   *QuantJDTradeFlow `json:"trade_flow,omitempty"`
	Weight      QuantJDWeight     `json:"weight"`
	KeyFeatures []string          `json:"key_features"`
	Suggestions []string          `json:"suggestions"`
	Impact      string            `json:"impact"`
}

// computeJDDimension 把京东金融实盘数据接入既有分析链路。
// gold 为合成人民币金日线（主序列），btc 为币安日线（风险偏好旁证），livePrice 为 HA 实时价。
// 传入 nil 或数据不足时返回 nil，调用方按「无该维度」继续，不影响原有结论。
func computeJDDimension(gold, btc []Candle, jd *QuantJDInput, livePrice float64) *QuantJDDimension {
	if jd == nil || len(jd.Points) < 8 {
		return nil
	}
	bars, quality := cleanJDPoints(jd.Points, livePrice)
	if len(bars) < 5 {
		return nil
	}
	closes := make([]float64, len(bars))
	for i, b := range bars {
		closes[i] = b.Close
	}

	dim := &QuantJDDimension{
		Available: true,
		Source:    jdSourceName(jd),
		Quality:   quality,
		Trend:     fitJDTrend(closes),
		Risk:      measureJDRisk(bars, closes, gold),
	}
	dim.Correlation, dim.Premium = crossCheckJD(bars, btc, gold)
	agreement, samples := trendAgreement(bars, gold)
	dim.Trend.AgreementWithSynthPct = agreement
	dim.Trend.AgreementSamples = samples
	dim.Trend.Divergent = samples >= 20 && agreement < 55 &&
		dim.Trend.Direction != "震荡" && dim.Trend.Direction != ""

	if jd.HoldingsGram > 0 && jd.CostPrice > 0 {
		dim.Position = buildJDPosition(jd, livePrice, closes[len(closes)-1])
	}
	// 交易记录维度：逐笔成交做 FIFO 配对，量化真实执行质量
	dim.TradeFlow = AnalyzeJDTrades(jd.Trades, livePrice, jd.HoldingsGram, time.Now().UnixMilli())

	dim.Weight = weighJDDimension(dim)
	dim.KeyFeatures = jdKeyFeatures(dim)
	dim.Suggestions = jdSuggestions(dim)
	dim.Impact = jdImpactText(dim)
	return dim
}

func jdSourceName(jd *QuantJDInput) string {
	if jd != nil && jd.Source != "" {
		return jd.Source
	}
	return "京东金融积存金实盘"
}

// cleanJDPoints 数据格式适配与清洗：点位 → 去重 → 剔除脏点 → 按日聚合 OHLC → 质量报告。
// 产出与既有分析数据集同构的 []Candle（T 为北京时间当日 0 点秒级时间戳）。
func cleanJDPoints(points []JDPricePoint, live float64) ([]Candle, QuantJDQuality) {
	q := QuantJDQuality{SourcePoints: len(points)}

	type rawPoint struct {
		t int64
		p float64
	}
	dedup := make(map[int64]float64, len(points))
	for _, p := range points {
		if p.T <= 0 || math.IsNaN(p.Price) || math.IsInf(p.Price, 0) || p.Price <= 0 || p.Price > 1e6 {
			q.InvalidPoints++
			continue
		}
		if _, dup := dedup[p.T]; dup {
			q.DuplicatePoints++
		}
		dedup[p.T] = p.Price
	}

	sorted := make([]rawPoint, 0, len(dedup))
	for t, p := range dedup {
		sorted = append(sorted, rawPoint{t: t, p: p})
	}
	sort.Slice(sorted, func(a, b int) bool { return sorted[a].t < sorted[b].t })

	// 跳变过滤：与上一有效点位比对数收益超过阈值即判为脏点，且不参与后续比较
	clean := make([]rawPoint, 0, len(sorted))
	for _, cur := range sorted {
		if len(clean) > 0 {
			prev := clean[len(clean)-1].p
			if prev > 0 && math.Abs(math.Log(cur.p/prev)) > jdMaxJumpLog {
				q.OutlierPoints++
				continue
			}
		}
		clean = append(clean, cur)
	}

	// 按北京时区聚合日线 OHLC（与合成序列的日期口径一致）
	type dayAgg struct {
		t          int64
		o, h, l, c float64
		n          int
	}
	byDay := make(map[string]*dayAgg, len(clean))
	for _, p := range clean {
		tm := time.Unix(p.t, 0).In(jdZone)
		key := tm.Format("2006-01-02")
		if b, ok := byDay[key]; ok {
			if p.p > b.h {
				b.h = p.p
			}
			if p.p < b.l {
				b.l = p.p
			}
			b.c = p.p
			b.n++
			continue
		}
		start := time.Date(tm.Year(), tm.Month(), tm.Day(), 0, 0, 0, 0, jdZone)
		byDay[key] = &dayAgg{t: start.Unix(), o: p.p, h: p.p, l: p.p, c: p.p, n: 1}
	}
	keys := make([]string, 0, len(byDay))
	for k := range byDay {
		keys = append(keys, k)
	}
	sort.Strings(keys)

	bars := make([]Candle, 0, len(keys))
	for _, k := range keys {
		b := byDay[k]
		bars = append(bars, Candle{T: b.t, Open: b.o, High: b.h, Low: b.l, Close: b.c})
		q.IntradayPoints += b.n
	}
	q.DailyBars = len(bars)
	if len(bars) >= 2 {
		q.SpanDays = int((bars[len(bars)-1].T-bars[0].T)/86400) + 1
	}
	if q.SpanDays > 0 {
		q.CoveragePct = float64(q.DailyBars) / float64(q.SpanDays) * 100
	}

	// 质量分：日覆盖率 45% + 样本充分度 35% + 脏点洁净度 20%
	coverage := clamp01(q.CoveragePct / 90)
	sample := clamp01(float64(q.DailyBars) / 60)
	dirty := 0.0
	if q.SourcePoints > 0 {
		dirty = clamp01(float64(q.OutlierPoints+q.InvalidPoints) / float64(q.SourcePoints) / 0.15)
	}
	q.Score = coverage*0.45 + sample*0.35 + (1-dirty)*0.20
	if q.Score > 1 {
		q.Score = 1
	}

	liveGap := 0.0
	if live > 0 && len(bars) > 0 && bars[len(bars)-1].Close > 0 {
		liveGap = math.Abs(bars[len(bars)-1].Close/live-1) * 100
	}
	dirtyPct := 0.0
	if q.SourcePoints > 0 {
		dirtyPct = float64(q.OutlierPoints+q.InvalidPoints) / float64(q.SourcePoints) * 100
	}
	q.Checks = []QuantScoreItem{
		{"日线样本≥60根", q.DailyBars >= 60, fmt.Sprintf("%d 根（跨 %d 天）", q.DailyBars, q.SpanDays)},
		{"日覆盖率≥60%", q.CoveragePct >= 60, fmt.Sprintf("%.0f%%", q.CoveragePct)},
		{"脏点比例≤10%", dirtyPct <= 10, fmt.Sprintf("%d 个 / %d 个点位（%.1f%%）", q.OutlierPoints+q.InvalidPoints, q.SourcePoints, dirtyPct)},
		{"与实时价偏差<5%", live <= 0 || liveGap < 5, func() string {
			if live <= 0 {
				return "未提供实时价，跳过"
			}
			return fmt.Sprintf("%.2f%%", liveGap)
		}()},
	}
	return bars, q
}

// fitJDTrend 趋势拟合：对数线性回归 + 均线/RSI。
func fitJDTrend(closes []float64) QuantJDTrend {
	n := len(closes)
	out := QuantJDTrend{}
	if n < 3 {
		return out
	}
	var sx, sy, sxx, sxy float64
	fn := float64(n)
	for i, c := range closes {
		if c <= 0 {
			return out
		}
		x := float64(i)
		y := math.Log(c)
		sx += x
		sy += y
		sxx += x * x
		sxy += x * y
	}
	den := fn*sxx - sx*sx
	if den == 0 {
		return out
	}
	slope := (fn*sxy - sx*sy) / den
	intercept := (sy - slope*sx) / fn
	out.SlopeAnnPct = (math.Exp(slope*252) - 1) * 100

	my := sy / fn
	var sst, sse float64
	for i, c := range closes {
		y := math.Log(c)
		fit := intercept + slope*float64(i)
		sst += (y - my) * (y - my)
		sse += (y - fit) * (y - fit)
	}
	if sst > 0 {
		out.R2 = clamp01(1 - sse/sst)
	}
	if n > 2 {
		out.ResidualVolAnnPct = math.Sqrt(sse/(fn-2)) * math.Sqrt(252) * 100
	}
	out.EMA20 = emaSeries(closes, 20)[n-1]
	out.EMA60 = emaSeries(closes, 60)[n-1]
	out.RSI14 = rsi14(closes)
	switch {
	case out.SlopeAnnPct >= 8:
		out.Direction = "上行"
	case out.SlopeAnnPct <= -8:
		out.Direction = "下行"
	default:
		out.Direction = "震荡"
	}
	return out
}

// crossCheckJD 相关性校验与溢价结构。
func crossCheckJD(jd, btc, gold []Candle) (QuantJDCorrelation, QuantJDPremium) {
	var corr QuantJDCorrelation
	var prem QuantJDPremium

	jdRet, jdDates := dailyReturnsByDate(jd)
	cmp := func(other []Candle) ([]float64, []float64, []string) {
		otherRet, _ := dailyReturnsByDate(other)
		var dates []string
		for _, d := range jdDates {
			if _, ok := otherRet[d]; ok {
				dates = append(dates, d)
			}
		}
		sort.Strings(dates)
		x := make([]float64, 0, len(dates))
		y := make([]float64, 0, len(dates))
		for _, d := range dates {
			x = append(x, otherRet[d])
			y = append(y, jdRet[d])
		}
		return x, y, dates
	}

	gx, gy, gdates := cmp(gold)
	corr.SampleDays = len(gdates)
	for _, w := range []int{30, 60, 90} {
		if len(gx) < w {
			continue
		}
		xs, ys := gx[len(gx)-w:], gy[len(gy)-w:]
		corr.Windows = append(corr.Windows, QuantCorrWindow{
			Window: w, N: w, Pearson: pearson(xs, ys), Spearman: spearman(xs, ys),
		})
	}
	if len(gx) >= 90 {
		xs, ys := gx[len(gx)-90:], gy[len(gy)-90:]
		mx, my := meanOf(xs), meanOf(ys)
		var cov, varx float64
		for i := range xs {
			cov += (xs[i] - mx) * (ys[i] - my)
			varx += (xs[i] - mx) * (xs[i] - mx)
		}
		if varx > 0 {
			corr.Beta90 = cov / varx
		}
	}
	if len(gx) >= 20 {
		diff := make([]float64, len(gx))
		for i := range gx {
			diff[i] = gx[i] - gy[i]
		}
		corr.TrackingErrorAnnPct = stdSample(diff) * math.Sqrt(252) * 100
	}

	bx, by, _ := cmp(btc)
	for _, w := range []int{30, 60, 90} {
		if len(bx) < w {
			continue
		}
		xs, ys := bx[len(bx)-w:], by[len(by)-w:]
		corr.PeerBTC = append(corr.PeerBTC, QuantCorrWindow{
			Window: w, N: w, Pearson: pearson(xs, ys), Spearman: spearman(xs, ys),
		})
	}

	// 溢价：同一天的实盘收盘 − 合成收盘（按日期升序，末值即当前溢价）
	jdByDate := closesByDate(jd)
	goldByDate := closesByDate(gold)
	var dates []string
	for d := range jdByDate {
		if g, ok := goldByDate[d]; ok && g > 0 {
			dates = append(dates, d)
		}
	}
	sort.Strings(dates)
	ord := make([]float64, 0, len(dates))
	for _, d := range dates {
		ord = append(ord, jdByDate[d]-goldByDate[d])
	}
	if len(ord) >= 10 {
		prem.Last = ord[len(ord)-1]
		prem.Mean = meanOf(ord)
		prem.Std = stdSample(ord)
		if prem.Std > 0 {
			prem.ZScore = (prem.Last - prem.Mean) / prem.Std
		}
		below := 0
		for _, v := range ord {
			if v <= prem.Last {
				below++
			}
		}
		prem.Pctile = float64(below) / float64(len(ord)) * 100
		prem.Extreme = math.Abs(prem.ZScore) >= 1.5
	}
	return corr, prem
}

// measureJDRisk 风险因子测算：波动 / 回撤 / VaR / 相对合成序列的波动比。
func measureJDRisk(bars []Candle, closes []float64, gold []Candle) QuantJDRisk {
	var r QuantJDRisk
	r.Vol20AnnPct = realizedVolAnn(bars, 20, 252) * 100
	r.Vol60AnnPct = realizedVolAnn(bars, 60, 252) * 100
	r.MaxDDPct = curveMaxDDPct(closes)

	rets := logReturns(bars)
	var down []float64
	for _, v := range rets {
		if v < 0 {
			down = append(down, v)
		}
	}
	if len(down) >= 5 {
		r.DownsideVolAnnPct = stdSample(down) * math.Sqrt(252) * 100
	}
	if len(rets) >= 20 {
		seg := rets
		if len(seg) > 60 {
			seg = seg[len(seg)-60:]
		}
		r.VaR95Pct = 1.645 * stdSample(seg) * 100
	}
	synthVol := realizedVolAnn(gold, 20, 252) * 100
	if synthVol > 0 {
		r.VolVsSynthRatio = r.Vol20AnnPct / synthVol
	}
	r.Elevated = r.VolVsSynthRatio >= 1.25 || r.MaxDDPct <= -12
	return r
}

// buildJDPosition 实盘持仓风险。
func buildJDPosition(jd *QuantJDInput, livePrice, lastClose float64) *QuantJDPosition {
	price := livePrice
	if price <= 0 {
		price = lastClose
	}
	if price <= 0 {
		return nil
	}
	p := &QuantJDPosition{
		HoldingsGram:   jd.HoldingsGram,
		AvailableGram:  jd.AvailableGram,
		CostPrice:      jd.CostPrice,
		MarketPrice:    price,
		MarketValue:    roundTo(jd.HoldingsGram*price, 2),
		FloatingPnLCny: roundTo((price-jd.CostPrice)*jd.HoldingsGram, 2),
		FloatingPnLPct: roundTo((price/jd.CostPrice-1)*100, 2),
	}
	if lastClose > 0 {
		p.CostDeviationPct = roundTo((jd.CostPrice/lastClose-1)*100, 2)
	}
	switch {
	case p.FloatingPnLPct >= 8:
		p.Note = "浮盈较厚，可用移动止盈锁定收益"
	case p.FloatingPnLPct <= -8:
		p.Note = "浮亏较深，优先控制仓位而非补仓摊薄"
	default:
		p.Note = "盈亏处于常态区间，按纪律执行"
	}
	return p
}

// weighJDDimension 影响权重与结论修正。
func weighJDDimension(dim *QuantJDDimension) QuantJDWeight {
	var w QuantJDWeight
	bestCorr := 0.0
	for _, c := range dim.Correlation.Windows {
		if math.Abs(c.Pearson) > math.Abs(bestCorr) {
			bestCorr = c.Pearson
		}
	}
	corrStrength := clamp01(math.Abs(bestCorr) / 0.8)
	premStab := clamp01(1 - math.Abs(dim.Premium.ZScore)/3)

	w.Parts = []QuantJDWeightPart{
		{"数据质量", roundTo(dim.Quality.Score*100, 1), 40,
			fmt.Sprintf("%d 根日线 / 覆盖 %.0f%% / 质量分 %.0f", dim.Quality.DailyBars, dim.Quality.CoveragePct, dim.Quality.Score*100)},
		{"样本充分度", roundTo(clamp01(float64(dim.Quality.DailyBars)/60)*100, 1), 25,
			fmt.Sprintf("%d 根（门槛 60 根）", dim.Quality.DailyBars)},
		{"相关性强度", roundTo(corrStrength*100, 1), 20,
			fmt.Sprintf("与合成序列最强相关 %.2f", bestCorr)},
		{"溢价稳定度", roundTo(premStab*100, 1), 15,
			fmt.Sprintf("溢价 Z=%.2f", dim.Premium.ZScore)},
	}
	for _, p := range w.Parts {
		w.TotalPct += p.ValuePct * p.SharePct / 100
	}
	w.TotalPct = roundTo(w.TotalPct, 1)

	// 结论修正：方向一致 + 相关性高 → 增强；分歧 / 溢价极端 / 波动抬升 → 减弱
	delta := 0.0
	if corrStrength >= 0.75 && !dim.Trend.Divergent {
		delta += 2
	}
	if dim.Trend.Direction == "上行" && bestCorr >= 0.6 {
		delta += 1
	}
	if dim.Trend.Divergent {
		delta -= 4
	}
	if dim.Premium.Extreme {
		delta -= 3
	}
	if dim.Risk.Elevated {
		delta -= 2
	}
	w.ConfidenceAdjustPct = roundTo(delta*clamp01(w.TotalPct/60), 1)
	if w.ConfidenceAdjustPct > 8 {
		w.ConfidenceAdjustPct = 8
	}
	if w.ConfidenceAdjustPct < -12 {
		w.ConfidenceAdjustPct = -12
	}

	factor := 1.0
	if dim.Risk.Elevated {
		factor *= 0.85
	}
	if dim.Trend.Divergent {
		factor *= 0.90
	}
	if dim.Premium.Extreme {
		factor *= 0.92
	}
	if corrStrength >= 0.75 && !dim.Trend.Divergent && !dim.Risk.Elevated {
		factor = math.Min(1.0, factor*1.05)
	}
	// 交易记录：执行质量偏弱（高换手、FIFO 胜率低）时只向下收紧仓位上限，不放大
	if tf := dim.TradeFlow; tf != nil && tf.Available {
		if tf.TurnoverRatio > 3 {
			factor *= 0.95
		}
		if tf.ClosedLots >= 3 && tf.WinRatePct < 40 {
			factor *= 0.95
		}
	}

	w.Applied = dim.Quality.DailyBars >= jdMinBarsForAnalysis && dim.Quality.Score >= jdQualityGate
	if w.Applied {
		w.PositionCapFactor = roundTo(factor, 3)
		w.Gate = "通过：数据质量与样本量满足结论修正门槛"
	} else {
		w.PositionCapFactor = 1
		w.Gate = fmt.Sprintf("降级：日线 %d 根 / 质量分 %.0f 未达门槛（需 ≥%d 根且 ≥%.0f），仅作参考",
			dim.Quality.DailyBars, dim.Quality.Score*100, jdMinBarsForAnalysis, jdQualityGate*100)
	}
	return w
}

func jdKeyFeatures(dim *QuantJDDimension) []string {
	out := []string{
		fmt.Sprintf("实盘趋势：%s（年化 %.1f%%，拟合 R²=%.2f，残差波动 %.1f%%）",
			dim.Trend.Direction, dim.Trend.SlopeAnnPct, dim.Trend.R2, dim.Trend.ResidualVolAnnPct),
	}
	if len(dim.Correlation.Windows) > 0 {
		last := dim.Correlation.Windows[len(dim.Correlation.Windows)-1]
		out = append(out, fmt.Sprintf("与合成人民币金 %d 日相关性 %.2f（Spearman %.2f），Beta %.2f，跟踪误差 %.1f%%/年",
			last.Window, last.Pearson, last.Spearman, dim.Correlation.Beta90, dim.Correlation.TrackingErrorAnnPct))
	}
	if dim.Correlation.SampleDays > 0 {
		out = append(out, fmt.Sprintf("溢价 %+.2f 元/克（均值 %+.2f，Z=%.2f，历史 %.0f 分位）",
			dim.Premium.Last, dim.Premium.Mean, dim.Premium.ZScore, dim.Premium.Pctile))
	}
	out = append(out, fmt.Sprintf("实盘风险：20 日年化波动 %.1f%%（合成序列的 %.2f 倍），最大回撤 %.1f%%，1 日 VaR95 %.2f%%",
		dim.Risk.Vol20AnnPct, dim.Risk.VolVsSynthRatio, dim.Risk.MaxDDPct, dim.Risk.VaR95Pct))
	if dim.Trend.AgreementSamples > 0 {
		out = append(out, fmt.Sprintf("与合成序列日涨跌方向一致率 %.0f%%（%d 个同交易日）",
			dim.Trend.AgreementWithSynthPct, dim.Trend.AgreementSamples))
	}
	if dim.Position != nil {
		out = append(out, fmt.Sprintf("持仓 %.2f 克（可用 %.2f 克），成本 %.2f，浮盈 %+.2f 元（%+.2f%%）",
			dim.Position.HoldingsGram, dim.Position.AvailableGram, dim.Position.CostPrice,
			dim.Position.FloatingPnLCny, dim.Position.FloatingPnLPct))
	}
	if !dim.Weight.Applied {
		out = append(out, dim.Weight.Gate)
	}
	return out
}

func jdSuggestions(dim *QuantJDDimension) []string {
	var out []string
	if dim.Premium.Extreme && dim.Premium.ZScore > 0 {
		out = append(out, fmt.Sprintf("实盘溢价处于历史 %.0f 分位（高于均值 %.2f 元/克），买入性价比偏低：等溢价回落至均值附近再分批建仓",
			dim.Premium.Pctile, dim.Premium.Last-dim.Premium.Mean))
	}
	if dim.Premium.Extreme && dim.Premium.ZScore < 0 {
		out = append(out, fmt.Sprintf("实盘溢价低于均值 %.2f 元/克（历史 %.0f 分位），是相对划算的买入窗口，可提高单笔买入比例",
			dim.Premium.Mean-dim.Premium.Last, dim.Premium.Pctile))
	}
	if dim.Trend.Divergent {
		out = append(out, fmt.Sprintf("实盘与合成序列方向分歧（一致率 %.0f%%）：以实盘口径为准，降低仓位并等方向收敛后再加仓",
			dim.Trend.AgreementWithSynthPct))
	}
	if dim.Risk.Elevated {
		out = append(out, fmt.Sprintf("实盘波动为合成序列的 %.2f 倍、最大回撤 %.1f%%：把仓位上限压到原上限的 %.0f%%，止损按实盘 ATR 收紧",
			dim.Risk.VolVsSynthRatio, dim.Risk.MaxDDPct, dim.Weight.PositionCapFactor*100))
	}
	if dim.Position != nil && dim.Position.FloatingPnLPct >= 8 {
		out = append(out, fmt.Sprintf("当前浮盈 %+.1f%%：可在接近止盈位分批减仓，剩余仓位用移动止盈保护",
			dim.Position.FloatingPnLPct))
	}
	if !dim.Weight.Applied {
		out = append(out, "实盘样本不足，结论仍以合成序列为主：建议在设置页保持京东金融凭证有效，持续积累日线后再启用结论修正")
	}
	// 交易记录：把过去的真实执行质量反馈到下一次操作方式上（不改变打分，只约束执行纪律）
	if tf := dim.TradeFlow; tf != nil && tf.Available {
		if tf.ClosedLots >= 3 && tf.WinRatePct < 50 {
			out = append(out, fmt.Sprintf(
				"FIFO 配对胜率仅 %.0f%%（%d/%d 批次）：过去入场点偏溢价高位，后续买入应以折价分位为前置条件",
				tf.WinRatePct, tf.WinLots, tf.ClosedLots))
		}
		if tf.SellGram > 0 && tf.SellVsLivePct < -2 && tf.SellOpportunityCny > 100 {
			out = append(out, fmt.Sprintf(
				"已卖部分均价低于现价 %.1f%%、机会成本约 %.0f 元：后续减仓改为按止盈位分批（单批 ≤ 计划量 1/3），避免一次性清仓",
				-tf.SellVsLivePct, tf.SellOpportunityCny))
		}
		if tf.TurnoverRatio > 3 {
			out = append(out, fmt.Sprintf(
				"换手率 %.1f 倍、手续费 %.2f 元（占成交额 %.2f%%）：交易偏频繁，建议把最小操作间隔拉长到 1 周以上",
				tf.TurnoverRatio, tf.FeeTotal, tf.FeePct))
		}
		if tf.AvgHoldDays > 0 && tf.AvgHoldDays < 15 && tf.ClosedLots >= 2 {
			out = append(out, fmt.Sprintf(
				"FIFO 平均持有仅 %.0f 天：短周期进出对买卖点差更敏感，可把持有目标提高到 30 天以上再评估",
				tf.AvgHoldDays))
		}
	}
	if len(out) == 0 {
		out = append(out, "实盘溢价与波动均处常态：按既有量化决策的分批建仓与止损纪律执行即可")
	}
	return out
}

func jdImpactText(dim *QuantJDDimension) string {
	corr := 0.0
	if len(dim.Correlation.Windows) > 0 {
		corr = dim.Correlation.Windows[len(dim.Correlation.Windows)-1].Pearson
	}
	desc := "中性"
	switch {
	case dim.Trend.Divergent:
		desc = "偏空（与主信号分歧，压低置信度与仓位上限）"
	case dim.Trend.Direction == "上行" && corr >= 0.6:
		desc = "偏多（趋势与主序列同向且高度相关，增强原结论）"
	case dim.Trend.Direction == "下行" && corr >= 0.6:
		desc = "偏空（实盘趋势向下且与主序列同向，削弱原结论）"
	}
	state := "已参与结论修正"
	if !dim.Weight.Applied {
		state = "仅作参考（未达修正门槛）"
	}
	tradeText := ""
	if tf := dim.TradeFlow; tf != nil && tf.Available {
		tradeText = fmt.Sprintf("；交易记录侧 FIFO 胜率 %.0f%%（%d 批次配对）、换手 %.2f 倍、已实现盈亏 %+.2f 元",
			tf.WinRatePct, tf.ClosedLots, tf.TurnoverRatio, tf.RealizedPnL)
	}
	return fmt.Sprintf("京东金融实盘维度影响权重 %.0f%%，对结论影响%s，置信度修正 %+.1f 个百分点，仓位系数 %.2f；%s%s",
		dim.Weight.TotalPct, desc, dim.Weight.ConfidenceAdjustPct, dim.Weight.PositionCapFactor, state, tradeText)
}

// ---------------- 内部工具 ----------------

func clamp01(v float64) float64 {
	if math.IsNaN(v) {
		return 0
	}
	if v < 0 {
		return 0
	}
	if v > 1 {
		return 1
	}
	return v
}

func meanOf(v []float64) float64 {
	if len(v) == 0 {
		return 0
	}
	s := 0.0
	for _, x := range v {
		s += x
	}
	return s / float64(len(v))
}

func roundTo(v float64, digits int) float64 {
	p := math.Pow(10, float64(digits))
	return math.Round(v*p) / p
}

// dailyReturnsByDate 按北京时区日期取日对数收益，返回收益表与升序日期列表。
func dailyReturnsByDate(bars []Candle) (map[string]float64, []string) {
	ret := make(map[string]float64, len(bars))
	dates := make([]string, 0, len(bars))
	for i := 1; i < len(bars); i++ {
		if bars[i-1].Close <= 0 || bars[i].Close <= 0 {
			continue
		}
		d := time.Unix(bars[i].T, 0).In(jdZone).Format("2006-01-02")
		ret[d] = math.Log(bars[i].Close / bars[i-1].Close)
		dates = append(dates, d)
	}
	return ret, dates
}

// closesByDate 按北京时区日期取收盘价。
func closesByDate(bars []Candle) map[string]float64 {
	out := make(map[string]float64, len(bars))
	for _, b := range bars {
		if b.Close <= 0 {
			continue
		}
		out[time.Unix(b.T, 0).In(jdZone).Format("2006-01-02")] = b.Close
	}
	return out
}

// trendAgreement 实盘与合成序列的日涨跌方向一致率。
func trendAgreement(jd, gold []Candle) (float64, int) {
	jdRet, jdDates := dailyReturnsByDate(jd)
	goldRet, _ := dailyReturnsByDate(gold)
	total, same := 0, 0
	for _, d := range jdDates {
		g, ok := goldRet[d]
		if !ok {
			continue
		}
		j := jdRet[d]
		if math.Abs(j) < 1e-9 || math.Abs(g) < 1e-9 {
			continue
		}
		total++
		if (j > 0) == (g > 0) {
			same++
		}
	}
	if total == 0 {
		return 0, 0
	}
	return float64(same) / float64(total) * 100, total
}
