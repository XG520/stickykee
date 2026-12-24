package market

import (
	"math"
	"testing"
	"time"
)

func synthGoldBars(n int, startPrice float64) []Candle {
	bars := make([]Candle, n)
	t0 := time.Date(2016, 1, 4, 0, 0, 0, 0, quantCST).Unix()
	p := startPrice
	for i := 0; i < n; i++ {
		// 趋势 + 周期波动，保证波动率非零
		drift := 0.0004 + 0.006*math.Sin(float64(i)/9.0)
		p = p * math.Exp(drift)
		bars[i] = Candle{
			T: t0 + int64(i)*86400, Open: p * 0.998, High: p * 1.004, Low: p * 0.996, Close: p,
		}
	}
	return bars
}

func TestCleanCandleSeriesDedupeInvalidWinsorize(t *testing.T) {
	base := synthGoldBars(120, 300)
	// 追加非法值、重复时间戳、极端跳变
	raw := append([]Candle{}, base...)
	raw = append(raw, Candle{T: base[10].T, Close: base[10].Close * 1.001}) // 同时间戳 → 去重
	raw = append(raw, Candle{T: base[119].T + 86400, Close: 0})             // 非法 close
	raw = append(raw, Candle{T: base[119].T + 2*86400, Close: base[119].Close * 1.8})
	clean, rep := cleanCandleSeries(raw, cstDay)
	if rep.Deduped != 1 {
		t.Errorf("deduped=%d, want 1", rep.Deduped)
	}
	if rep.DroppedInvalid != 1 {
		t.Errorf("droppedInvalid=%d, want 1", rep.DroppedInvalid)
	}
	if rep.OutliersWinsorized != 1 {
		t.Errorf("outliersWinsorized=%d, want 1", rep.OutliersWinsorized)
	}
	if len(clean) != 121 {
		t.Fatalf("kept=%d, want 121", len(clean))
	}
	if clean[120].Close >= base[119].Close*1.8 {
		t.Errorf("极端值未被缩尾：%f", clean[120].Close)
	}
	if rep.From == "" || rep.To == "" {
		t.Errorf("清洗报告缺少区间：%+v", rep)
	}
}

func TestAlignDailySeriesForwardFillLimit(t *testing.T) {
	base := synthGoldBars(12, 300)
	other := []Candle{{T: base[0].T, Close: 100}}
	// 第 7 根基准 K 线有新鲜数据，中间 1..6 应顺延（但 maxFill=3 时第 4..6 判缺失）
	al := alignDailySeries(base, map[string][]Candle{"x": other}, map[string]func(int64) string{"x": cstDay}, 3)
	v := al.Valid["x"]
	if !v[0] || !v[1] || !v[3] {
		t.Errorf("顺延范围内应有效：%v", v[:4])
	}
	if v[4] || v[5] || v[6] {
		t.Errorf("超过 maxFill=3 应判缺失：%v", v[:8])
	}
	for i := 1; i <= 3; i++ {
		if al.Close["x"][i] != 100 {
			t.Errorf("第 %d 根应顺延为 100，实际 %f", i, al.Close["x"][i])
		}
	}
}

func TestEvalFactorPositiveICAndFDR(t *testing.T) {
	n := 800
	fs := QuantFactorSeries{Key: "k", Name: "测试", Category: "测试", Direction: 1}
	fs.Values = make([]float64, n)
	fs.Valid = make([]bool, n)
	set := QuantFactorSet{
		Fwd1: make([]float64, n), Fwd1OK: make([]bool, n),
		Fwd5: make([]float64, n), Fwd5OK: make([]bool, n),
		Fwd20: make([]float64, n), Fwd20OK: make([]bool, n),
	}
	for i := 0; i < n; i++ {
		x := math.Sin(float64(i) / 13.0)
		fs.Values[i] = x
		fs.Valid[i] = true
		if i < n-5 {
			// 未来收益与因子正相关 + 周期性噪声（让分块 IC 有波动）
			set.Fwd5[i] = 0.5*x + 0.4*math.Sin(float64(i)/5.0)
			set.Fwd5OK[i] = true
		}
		if i < n-1 {
			set.Fwd1[i] = 0.3 * x
			set.Fwd1OK[i] = true
		}
		if i < n-20 {
			set.Fwd20[i] = 0.8 * x
			set.Fwd20OK[i] = true
		}
	}
	res := evalFactor(fs, set)
	if res.N != n-5 {
		t.Errorf("N=%d, want %d（全量有效样本）", res.N, n-5)
	}
	if res.IC <= 0.3 {
		t.Errorf("IC=%f，应显著为正", res.IC)
	}
	if !res.Consistent || !res.Significant || res.Verdict == "不显著" {
		t.Errorf("判定异常：%+v", res)
	}
	if res.LongShortPct <= 0 {
		t.Errorf("多空收益差应为正：%f", res.LongShortPct)
	}
	// 反向因子：同样数据但假设方向 -1 → 判定为反向
	fs2 := fs
	fs2.Direction = -1
	res2 := evalFactor(fs2, set)
	if res2.Consistent || res2.Verdict != "反向" {
		t.Errorf("反向因子应判为反向：%+v", res2)
	}
	// FDR：0.001 / 0.02 / 0.5，BH(q=0.05) 前两个通过
	ts := []QuantFactorTest{{PValue: 0.001}, {PValue: 0.02}, {PValue: 0.5}}
	applyFactorFDR(ts)
	if !ts[0].FDRPassed || !ts[1].FDRPassed || ts[2].FDRPassed {
		t.Errorf("FDR 结果异常：%+v", ts)
	}
}

func TestComputeQuantRiskDeterministic(t *testing.T) {
	gold := synthGoldBars(600, 280)
	al := QuantAlignedSeries{
		Dates: make([]int64, len(gold)),
		Close: map[string][]float64{},
		Valid: map[string][]bool{},
	}
	btc := make([]float64, len(gold))
	ok := make([]bool, len(gold))
	for i := range gold {
		btc[i] = 1000 * math.Exp(0.001*float64(i))
		ok[i] = true
	}
	al.Close["btc"], al.Valid["btc"] = btc, ok
	r1 := computeQuantRisk(gold, al)
	r2 := computeQuantRisk(gold, al)
	if r1.VaR95Pct != r2.VaR95Pct || len(r1.Expected) != len(r2.Expected) {
		t.Fatalf("同输入应得到完全一致的风险画像")
	}
	if r1.VaR95Pct <= 0 || r1.MaxDDPct >= 0 {
		t.Errorf("VaR/MaxDD 符号异常：VaR=%.3f DD=%.3f", r1.VaR95Pct, r1.MaxDDPct)
	}
	if len(r1.Expected) != 4 {
		t.Fatalf("预期收益期限数=%d，want 4", len(r1.Expected))
	}
	for _, h := range r1.Expected {
		if !(h.P5Pct <= h.P50Pct && h.P50Pct <= h.P95Pct) {
			t.Errorf("分位数乱序：%+v", h)
		}
		if h.ProbLossPct < 0 || h.ProbLossPct > 100 {
			t.Errorf("亏损概率越界：%+v", h)
		}
	}
	if len(r1.Stress) == 0 {
		t.Errorf("应至少识别出一段历史回撤")
	}
	if r1.BetaBTC60 == 0 {
		t.Errorf("BTC 60 日 Beta 应可计算")
	}
}

func TestParseSinaHFQuotesAndNews(t *testing.T) {
	body := `var hq_str_hf_GC="3655.888,,3653.800,3654.100,3677.600,3621.400,20:42:16,3618.600,3641.600,0,4,1,2026-12-24,纽约黄金,0";
var hq_str_hf_CL="80.628,,80.630,80.640,81.430,80.520,20:42:09,81.290,81.180,0,7,1,2026-12-24,纽约原油,0";
var hq_str_hf_DX="";`
	qs := parseSinaHFQuotes(body)
	if len(qs) != 2 {
		t.Fatalf("应解析 2 个品种，实际 %d", len(qs))
	}
	if math.Abs(qs["GC"].Price-3655.888) > 1e-6 || math.Abs(qs["GC"].Prev-3618.6) > 1e-6 {
		t.Errorf("GC 字段解析错误：%+v", qs["GC"])
	}
	if qs["GC"].Pct <= 0 {
		t.Errorf("GC 涨跌幅应为正：%f", qs["GC"].Pct)
	}

	news := analyzeNewsHeadlines([]string{
		"黄金大涨创新高，避险资金涌入",
		"金价暴跌，美元走强打压贵金属",
		"美股三大指数收涨",
		"美联储降息预期升温，金价走高",
	})
	if news.Scanned != 4 || news.Relevant != 3 {
		t.Fatalf("扫描/相关条数错误：%+v", news)
	}
	if news.Positive != 2 || news.Negative != 1 || news.Neutral != 0 {
		t.Errorf("多空计数错误：%+v", news)
	}
	if math.Abs(news.Score-1.0/3.0) > 1e-9 || news.Label != "偏多" {
		t.Errorf("情绪分/标签错误：%+v", news)
	}
}

func fullQuantReportInputs(t *testing.T) quantReportInputs {
	t.Helper()
	gold := synthGoldBars(500, 300)
	goldCleanRep := QuantCleanReport{Raw: len(gold), Kept: len(gold), From: cstDay(gold[0].T), To: cstDay(gold[len(gold)-1].T), SpanBars: len(gold)}
	// 构造对齐序列：usdcny / btc / comex 均有值
	mk := func(seed float64) ([]float64, []bool) {
		v := make([]float64, len(gold))
		ok := make([]bool, len(gold))
		for i := range gold {
			v[i] = seed * (1 + 0.1*math.Sin(float64(i)/17.0))
			ok[i] = true
		}
		return v, ok
	}
	al := QuantAlignedSeries{
		Dates: make([]int64, len(gold)),
		Keys:  []string{"btc", "comex", "usdcny"},
		Close: map[string][]float64{}, Valid: map[string][]bool{}, Clean: map[string]QuantCleanReport{},
	}
	for i, b := range gold {
		al.Dates[i] = b.T
	}
	for k, seed := range map[string]float64{"usdcny": 7.1, "btc": 90000, "comex": 3600} {
		v, ok := mk(seed)
		al.Close[k], al.Valid[k] = v, ok
		al.Clean[k] = QuantCleanReport{Raw: len(gold), Kept: len(gold)}
	}
	addGoldSilverRatio(&al, gold)
	fs := buildQuantFactors(gold, al)
	tests, corr := analyzeQuantFactors(gold, fs, al)
	risk := computeQuantRisk(gold, al)
	if len(tests) < 8 {
		t.Fatalf("因子数量过少：%d", len(tests))
	}
	return quantReportInputs{
		now: time.Now(), gold: gold, goldClean: goldCleanRep, goldSrc: "sina_xau_usdcny_synthetic", goldRawBars: len(gold),
		aligned: al, alignedOrder: []string{"usdcny", "btc", "comex"},
		tests: tests, corr: corr, risk: risk,
		in:        &HAGoldInput{Price: gold[len(gold)-1].Close, UpdatedAtMs: time.Now().UnixMilli()},
		livePrice: gold[len(gold)-1].Close, premium: 2.5, premiumSrc: "快照锚定",
		decision:    QuantDecision{Action: "持有 / 轻仓试探", Score: 4, ScoreMax: 7, PositionCapPct: 40, NewPositionPct: 20, BuyZone: [2]float64{1, 2}, StopLoss: 1, TakeProfit1: 2, TakeProfit2: 3, TakeProfit3: 4},
		scoreItems:  []QuantScoreItem{{Name: "现价>EMA20", Pass: true, Detail: "x"}},
		btFull:      QuantBacktest{Bars: len(gold), Start: rep0(gold), End: rep1(gold)},
		btTest:      QuantBacktest{Bars: 150},
		wf:          QuantWalkForward{FoldCount: 3},
		sensitivity: QuantSensitivity{TotalCount: 13, PositiveCount: 5},
	}
}

func TestBuildQuantReportIntegrityPass(t *testing.T) {
	rep := buildQuantReport(fullQuantReportInputs(t))
	if !rep.Integrity.Passed {
		for _, c := range rep.Integrity.Checks {
			if !c.Passed {
				t.Errorf("完整性校验未通过：%s → %s", c.Name, c.Detail)
			}
		}
		t.Fatalf("完整性校验应通过：%+v", rep.Integrity.Checks)
	}
	if rep.CoveragePct < 100 {
		t.Errorf("覆盖度应包含全部可用源：%.1f%%", rep.CoveragePct)
	}
	if len(rep.DataGaps) < 2 {
		t.Errorf("应显式披露未接入的基本面数据：%v", rep.DataGaps)
	}
	if len(rep.Markdown) < 1000 || rep.Markdown == "" {
		t.Errorf("Markdown 报告过短：%d", len(rep.Markdown))
	}
	for _, want := range []string{"数据覆盖范围", "因子有效性检验", "风险评估", "预期收益", "数据完整性校验", "决策依据"} {
		if !contains(rep.Markdown, want) {
			t.Errorf("报告缺少章节：%s", want)
		}
	}
}

func TestBuildQuantReportCachedOrderBookDegraded(t *testing.T) {
	in := fullQuantReportInputs(t)
	cachedAt := time.Now().Add(-25 * time.Minute)
	book := &QuantBookFlow{
		SnapAtMs:    cachedAt.UnixMilli(),
		Mid:         800,
		Levels:      41,
		BuyNear:     12,
		SellNear:    8,
		OBI2:        0.2,
		BiasText:    "买盘略厚",
		Cached:      true,
		CachedAtMs:  cachedAt.UnixMilli(),
		CacheAgeMin: 25,
	}
	in.ctx = &QuantMarketContext{
		Available: true,
		Sources:   []string{"挂单报告"},
		Book:      book,
		Bias:      1,
	}
	rep := buildQuantReport(in)

	var ob *QuantCoverageItem
	for i := range rep.Coverage {
		if rep.Coverage[i].Key == "orderbook" {
			ob = &rep.Coverage[i]
			break
		}
	}
	if ob == nil {
		t.Fatalf("报告缺少挂单报告覆盖项")
	}
	if ob.Status != "degraded" || !ob.Used || !ob.InScore {
		t.Fatalf("后端缓存挂单报告状态应为 degraded 且参与分析: %+v", ob)
	}
	if !contains(ob.Note, "后端缓存") || !contains(ob.Note, "分钟前") {
		t.Fatalf("覆盖说明未标注后端缓存: %s", ob.Note)
	}
	if ob.At == "" {
		t.Fatalf("覆盖项应记录快照时间 At")
	}
	if !rep.Integrity.Passed {
		for _, c := range rep.Integrity.Checks {
			if !c.Passed {
				t.Errorf("完整性校验未通过：%s → %s", c.Name, c.Detail)
			}
		}
	}

	// 超过时效上限：只展示不计分。
	in2 := fullQuantReportInputs(t)
	stale := *book
	stale.Stale = true
	stale.CacheAgeMin = 5000
	in2.ctx = &QuantMarketContext{Available: true, Sources: []string{"挂单报告"}, Book: &stale}
	rep2 := buildQuantReport(in2)
	for _, it := range rep2.Coverage {
		if it.Key == "orderbook" {
			if it.InScore {
				t.Fatalf("过期缓存不应进入打分: %+v", it)
			}
			if !contains(it.Note, "仅展示不参与打分") {
				t.Fatalf("过期缓存说明缺失: %s", it.Note)
			}
		}
	}
}

func rep0(g []Candle) string { return cstDay(g[0].T) }
func rep1(g []Candle) string { return cstDay(g[len(g)-1].T) }

func contains(s, sub string) bool {
	return len(s) >= len(sub) && (func() bool {
		for i := 0; i+len(sub) <= len(s); i++ {
			if s[i:i+len(sub)] == sub {
				return true
			}
		}
		return false
	})()
}
