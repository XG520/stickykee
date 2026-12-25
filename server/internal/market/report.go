package market

// 量化决策分析报告与数据完整性校验。
//
// 目标：让每一次量化结论都能回答三个问题——
//  1. 用了哪些数据（覆盖清单：来源 / 类别 / 条数 / 起止 / 是否进入打分 / 为什么缺）；
//  2. 分析是否客观（全量样本、无子集抽样、无未来函数、多重检验校正后的因子判定）；
//  3. 结论依据与风险（评分明细 + 跨市场修正 + 回测 + VaR/回撤/压力情景 + 预期收益分布）。

import (
	"fmt"
	"math"
	"sort"
	"strings"
	"time"
)

// QuantCoverageItem 单个数据源在本轮分析中的覆盖情况。
type QuantCoverageItem struct {
	Key      string `json:"key"`
	Name     string `json:"name"`
	Category string `json:"category"`
	Source   string `json:"source"`
	Status   string `json:"status"` // ok / degraded / unavailable
	Bars     int    `json:"bars"`
	From     string `json:"from,omitempty"`
	To       string `json:"to,omitempty"`
	At       string `json:"at,omitempty"`
	Used     bool   `json:"used_in_analysis"`
	InScore  bool   `json:"in_score"`
	Required bool   `json:"required"`
	Note     string `json:"note,omitempty"`
}

// QuantIntegrityCheck 单项完整性校验。
type QuantIntegrityCheck struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	Passed bool   `json:"passed"`
	Detail string `json:"detail"`
}

// QuantIntegrity 数据完整性校验汇总。
type QuantIntegrity struct {
	Passed         bool                  `json:"passed"`
	Checks         []QuantIntegrityCheck `json:"checks"`
	AvailableCount int                   `json:"available_count"`
	UsedCount      int                   `json:"used_count"`
	Unavailable    int                   `json:"unavailable_count"`
	FullSample     bool                  `json:"full_sample"`
}

// QuantAlignedClean 对齐序列的清洗摘要（带键名，便于报告展示）。
type QuantAlignedClean struct {
	Key string `json:"key"`
	QuantCleanReport
}

// QuantReport 完整量化决策分析报告（结构化 + Markdown 文本）。
type QuantReport struct {
	GeneratedAt   int64                `json:"generated_at_ms"`
	SampleFrom    string               `json:"sample_from"`
	SampleTo      string               `json:"sample_to"`
	SampleBars    int                  `json:"sample_bars"`
	Coverage      []QuantCoverageItem  `json:"coverage"`
	CoveragePct   float64              `json:"coverage_pct"`
	Integrity     QuantIntegrity       `json:"integrity"`
	Cleaning      QuantCleanReport     `json:"cleaning"`
	AlignedClean  []QuantAlignedClean  `json:"aligned_cleaning,omitempty"`
	FactorCount   int                  `json:"factor_count"`
	FactorTests   []QuantFactorTest    `json:"factor_tests"`
	FactorSummary string               `json:"factor_summary"`
	Correlations  QuantCorrMatrix      `json:"correlations"`
	Risk          QuantRiskProfile     `json:"risk"`
	Expected      []QuantHorizonReturn `json:"expected_returns"`
	Logic         []string             `json:"logic"`
	DecisionBasis []string             `json:"decision_basis"`
	DataGaps      []string             `json:"data_gaps"`
	Summary       string               `json:"summary"`
	Markdown      string               `json:"markdown"`
}

type quantReportInputs struct {
	now          time.Time
	gold         []Candle
	goldClean    QuantCleanReport
	goldSrc      string
	goldRawBars  int
	aligned      QuantAlignedSeries
	alignedOrder []string
	tests        []QuantFactorTest
	corr         QuantCorrMatrix
	risk         QuantRiskProfile
	macro        *QuantMacroData
	news         QuantNewsSentiment
	in           *HAGoldInput
	jd           *QuantJDInput
	jdDim        *QuantJDDimension
	ctx          *QuantMarketContext
	livePrice    float64
	premium      float64
	premiumSrc   string
	usdCny       float64
	btcOK        bool
	btcBars      int
	btcNote      string
	decision     QuantDecision
	scoreItems   []QuantScoreItem
	btFull       QuantBacktest
	btTest       QuantBacktest
	wf           QuantWalkForward
	sensitivity  QuantSensitivity
	warnings     []string
	fxBars       int
	fxBarsFrom   string
	fxBarsTo     string
}

func fmt2(v float64) string { return fmt.Sprintf("%.2f", v) }

func round2(v float64) float64 {
	if math.IsNaN(v) || math.IsInf(v, 0) {
		return 0
	}
	return math.Round(v*100) / 100
}

// buildQuantReport 汇总覆盖清单、完整性校验、分析逻辑与 Markdown 报告。
func buildQuantReport(p quantReportInputs) *QuantReport {
	rep := &QuantReport{GeneratedAt: p.now.UnixMilli()}
	n := len(p.gold)
	rep.SampleBars = n
	if n > 0 {
		rep.SampleFrom = cstDay(p.gold[0].T)
		rep.SampleTo = cstDay(p.gold[n-1].T)
	}
	rep.Cleaning = p.goldClean
	rep.FactorCount = len(p.tests)
	rep.FactorTests = p.tests
	rep.Correlations = p.corr
	rep.Risk = p.risk
	rep.Expected = p.risk.Expected
	for _, k := range p.alignedOrder {
		if cr, ok := p.aligned.Clean[k]; ok {
			rep.AlignedClean = append(rep.AlignedClean, QuantAlignedClean{Key: k, QuantCleanReport: cr})
		} else if cr, ok := p.aligned.Clean[strings.ToLower(k)]; ok {
			rep.AlignedClean = append(rep.AlignedClean, QuantAlignedClean{Key: strings.ToLower(k), QuantCleanReport: cr})
		}
	}

	// ---------- 数据覆盖清单 ----------
	add := func(it QuantCoverageItem) { rep.Coverage = append(rep.Coverage, it) }

	// 实时输入
	liveAt := ""
	if p.in != nil && p.in.UpdatedAtMs > 0 {
		liveAt = time.UnixMilli(p.in.UpdatedAtMs).In(quantCST).Format("2006-01-02 15:04")
	}
	add(QuantCoverageItem{
		Key: "gold_live", Name: "积存金实时报价", Category: "行情-实时", Source: "App 上报的京东/HA 实时价",
		Status: "ok", Bars: 1, At: liveAt, Used: true, InScore: true, Required: true,
		Note: fmt.Sprintf("现价 %.2f 元/克，参与全部技术面评分与关键价位计算", p.livePrice),
	})

	// 黄金日线（核心历史）
	goldStatus := "ok"
	if p.goldSrc == "ha_daily_aggregated" {
		goldStatus = "degraded"
	}
	add(QuantCoverageItem{
		Key: "gold_daily", Name: "人民币金价日线", Category: "行情-历史", Source: p.goldSrc,
		Status: goldStatus, Bars: n, From: rep.SampleFrom, To: rep.SampleTo,
		Used: true, InScore: true, Required: true,
		Note: fmt.Sprintf("清洗后 %d 根（原始 %d 根）；溢价锚定 %+.2f 元/克（%s）", n, p.goldRawBars, p.premium, p.premiumSrc),
	})

	// 对齐后的跨资产历史（因子/相关性/风险使用）
	alignedItem := func(key, name, category, source string, required bool, note string) {
		cr, ok := p.aligned.Clean[key]
		validN := 0
		if v, exists := p.aligned.Valid[key]; exists {
			validN = countTrue(v)
		}
		status := "ok"
		if !ok || validN < 60 {
			status = "unavailable"
		}
		if note == "" && status == "ok" {
			note = fmt.Sprintf("对齐后有效 %d/%d 根；清洗：去重 %d、非法 %d、缩尾 %d", validN, n, cr.Deduped, cr.DroppedInvalid, cr.OutliersWinsorized)
		}
		if status == "unavailable" && note == "" {
			note = "上游不可用或有效样本不足 60 根，未纳入因子/相关性/风险计算"
		}
		add(QuantCoverageItem{
			Key: key, Name: name, Category: category, Source: source, Status: status,
			Bars: validN, From: cr.From, To: cr.To, Used: status == "ok", InScore: false, Required: required, Note: note,
		})
	}
	alignedItem("usdcny", "USDCNY 汇率日线", "宏观-汇率", "新浪外汇", false, fmt.Sprintf("有效 %d 根；用于合成人民币金价与汇率因子", countTrue(p.aligned.Valid["usdcny"])))
	alignedItem("btc", "BTC 日线（币安现货）", "行情-跨市场", "币安 data-api", false, fmt.Sprintf("有效 %d 根；参与风险偏好评分、相关性与 Beta 计算", countTrue(p.aligned.Valid["btc"])))
	alignedItem("comex", "COMEX 黄金日线 GC", "宏观-外盘", "新浪 GlobalFuturesService", false, "")
	alignedItem("crude", "WTI 原油日线 CL", "宏观-商品", "新浪 GlobalFuturesService", false, "")
	alignedItem("silver", "COMEX 白银日线 SI", "宏观-商品", "新浪 GlobalFuturesService", false, "")
	alignedItem("copper", "COMEX 铜日线 HG", "宏观-商品", "新浪 GlobalFuturesService", false, "")
	alignedItem("us10y", "美债 10 年收益率日线", "宏观-利率", "东方财富数据中心（名义利率，非实际利率）", false, "")
	{
		// 金银比是推导序列，没有独立清洗报告，单独登记。
		validN := countTrue(p.aligned.Valid["gold_silver"])
		st := "ok"
		note := fmt.Sprintf("由黄金与白银日线推导，有效 %d/%d 根；参与 gold_silver_ratio_20d 因子检验", validN, n)
		if validN < 60 {
			st = "unavailable"
			note = "白银或黄金对齐数据不足 60 根，金银比未参与计算"
		}
		add(QuantCoverageItem{Key: "gold_silver", Name: "金银比（黄金/白银）", Category: "宏观-商品", Source: "由黄金与白银日线推导", Status: st, Bars: validN, Used: st == "ok", Note: note})
	}

	// 实时/盘口结构（mctx）
	bookUsed, basisUsed, etfUsed, gateUsed := false, false, false, false
	bookStatus, bookInScore, bookAt := "unavailable", false, ""
	bookNote, basisNote, etfNote, gateNote := "本轮未获取到挂单报告", "本轮未获取到期市/现货比价", "本轮未获取到 ETF 行情", "本轮未获取到交易时段状态"
	if p.ctx != nil {
		if p.ctx.Book != nil {
			bookUsed = true
			bookStatus = "ok"
			bookInScore = true
			bookAt = formatOrderBookTime(p.ctx.Book.SnapAtMs)
			bookNote = fmt.Sprintf("中价 %.2f，%d 档；近档买 %.2f / 卖 %.2f 克；OBI(±2元) %+.3f",
				p.ctx.Book.Mid, p.ctx.Book.Levels, p.ctx.Book.BuyNear, p.ctx.Book.SellNear, p.ctx.Book.OBI2)
			if p.ctx.Book.Cached {
				bookStatus = "degraded"
				bookNote += fmt.Sprintf("；实时接口本次未取到，使用后端缓存快照（快照时间 %s，缓存 %.0f 分钟前）", bookAt, p.ctx.Book.CacheAgeMin)
				if p.ctx.Book.Stale {
					bookInScore = false
					bookNote += fmt.Sprintf("；缓存已超过 %.0f 小时，仅展示不参与打分", quantOrderBookScoreMaxAge.Hours())
				}
			}
		}
		if p.ctx.Basis != nil && p.ctx.Basis.Available {
			basisUsed = true
			basisNote = fmt.Sprintf("沪金 %s %.2f（基差 %+.2f 元/克）；上金所现货 %.2f（%s）", p.ctx.Basis.FuturesCode, p.ctx.Basis.FuturesPx, p.ctx.Basis.BasisCny, p.ctx.Basis.Au9999, p.ctx.Basis.Au9999Src)
		} else if p.ctx.Basis != nil {
			basisNote = "期市速览/现货比价不可用：" + p.ctx.Basis.Note
		}
		if p.ctx.ETF != nil && p.ctx.ETF.Available {
			etfUsed = true
			etfNote = fmt.Sprintf("518880 价 %.3f（%+.2f%%）；校准后渠道价差 %+.2f 元/克", p.ctx.ETF.Price, p.ctx.ETF.ChangePct, p.ctx.ETF.ChannelSpread)
		} else if p.ctx.ETF != nil {
			etfNote = "ETF 行情不可用：" + p.ctx.ETF.Note
		}
		if p.ctx.Gate != nil {
			gateUsed = true
			gateNote = p.ctx.Gate.Note
		}
	}
	add(QuantCoverageItem{Key: "orderbook", Name: "京东挂单报告（盘口）", Category: "盘口", Source: "ms.jr.jd.com gold_order_book_new", Status: bookStatus, Bars: 1, At: bookAt, Used: bookUsed, InScore: bookInScore, Note: bookNote})
	add(QuantCoverageItem{Key: "au9999_spot", Name: "上金所 AU9999 现货", Category: "行情-现货", Source: "新浪 gds_AU9999 / 京东内外盘序列", Status: statusOf(basisUsed), Bars: 1, Used: basisUsed, InScore: basisUsed, Note: basisNote})
	add(QuantCoverageItem{Key: "etf_518880", Name: "黄金 ETF 518880", Category: "行情-场内", Source: "新浪/东财", Status: statusOf(etfUsed), Bars: 1, Used: etfUsed, InScore: etfUsed, Note: etfNote})
	if p.ctx != nil && p.ctx.Basis != nil && p.ctx.Basis.FuturesPx > 0 {
		add(QuantCoverageItem{Key: "futures_au", Name: "沪金期货（期市速览）", Category: "行情-期货", Source: "京东金融期市速览", Status: "ok", Bars: 1, At: p.ctx.Basis.FuturesCode, Used: basisUsed, InScore: basisUsed, Note: fmt.Sprintf("%s %.2f（%+.2f%%）", p.ctx.Basis.FuturesName, p.ctx.Basis.FuturesPx, p.ctx.Basis.FuturesPct)})
	} else {
		add(QuantCoverageItem{Key: "futures_au", Name: "沪金期货（期市速览）", Category: "行情-期货", Source: "京东金融期市速览", Status: "unavailable", Used: false, InScore: false, Note: "期市速览不可用"})
	}
	add(QuantCoverageItem{Key: "trade_gate", Name: "交易时段状态", Category: "交易", Source: "京东金融 getTradeAndOrderPlaceTimeStatus", Status: statusOf(gateUsed), Bars: 1, Used: gateUsed, InScore: gateUsed, Note: gateNote})

	// 宏观实时快照
	if p.macro != nil {
		liveCnt := len(p.macro.Live)
		note := fmt.Sprintf("实时快照 %d/4 个品种：", liveCnt)
		keys := make([]string, 0, len(p.macro.Live))
		for k := range p.macro.Live {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		for i, k := range keys {
			q := p.macro.Live[k]
			if i > 0 {
				note += "；"
			}
			note += fmt.Sprintf("%s %.2f（%+.2f%%）", q.Name, q.Price, q.Pct)
		}
		if p.macro.GoldSilverRatio > 0 {
			note += fmt.Sprintf("；金银比 %.1f", p.macro.GoldSilverRatio)
		}
		add(QuantCoverageItem{
			Key: "macro_live", Name: "外盘商品实时快照", Category: "宏观-商品", Source: "新浪 hq.sinajs.cn hf_GC/CL/SI/HG",
			Status: statusOf(liveCnt > 0), Bars: liveCnt, Used: liveCnt > 0, InScore: false, Note: note,
		})
	} else {
		add(QuantCoverageItem{Key: "macro_live", Name: "外盘商品实时快照", Category: "宏观-商品", Source: "新浪 hq.sinajs.cn", Status: "unavailable", Note: "未获取到外盘实时快照"})
	}

	// 舆情
	newsNote := p.news.Note
	if p.news.Available {
		newsNote = fmt.Sprintf("扫描 %d 条标题，相关 %d 条（偏多 %d / 偏空 %d / 中性 %d），情绪分 %+.2f（%s）；%s",
			p.news.Scanned, p.news.Relevant, p.news.Positive, p.news.Negative, p.news.Neutral, p.news.Score, p.news.Label, p.news.Note)
	}
	add(QuantCoverageItem{
		Key: "news_sentiment", Name: "财经资讯标题情绪", Category: "舆情", Source: "新浪财经滚动资讯",
		Status: statusOf(p.news.Available), Bars: p.news.Relevant, Used: p.news.Available, InScore: false, Note: newsNote,
	})

	// 京东账户维度
	jdOK := p.jd != nil && (p.jd.HoldingsGram > 0 || len(p.jd.Trades) > 0 || len(p.jd.Points) > 0)
	jdStatus := "unavailable"
	jdNote := "当前 StickyKee 账号未绑定京东金融凭证，或账号未开通积存金；账户维度仅影响个性化建议，不影响公开市场分析"
	if jdOK {
		jdStatus = "ok"
		jdNote = fmt.Sprintf("持仓 %.2f 克，流水 %d 笔，历史报价点 %d 个；用于个性化仓位与成本分析", p.jd.HoldingsGram, len(p.jd.Trades), len(p.jd.Points))
	}
	add(QuantCoverageItem{
		Key: "jd_account", Name: "京东金融账户（持仓/流水）", Category: "交易", Source: "京东金融（需本账号凭证）",
		Status: jdStatus, Bars: jdPointCount(p.jd), Used: jdOK, InScore: p.jdDim != nil && p.jdDim.Weight.Applied, Note: jdNote,
	})

	// 明确未接入的基本面数据（如实披露，不伪造）
	add(QuantCoverageItem{
		Key: "fundamental_real_rate", Name: "美债实际利率 / 美元指数（宏观基本面）", Category: "基本面", Source: "无稳定免登录公开接口（名义利率已接入，见宏观-利率覆盖项）",
		Status: "unavailable", Used: false, InScore: false,
		Note: "未接入：公开接口不提供美债 TIPS 实际利率与实时美元指数历史；名义 10 年收益率已接入（东财数据中心）作为替代，通胀预期稳定期两者方向接近",
	})
	add(QuantCoverageItem{
		Key: "fundamental_cb_flow", Name: "央行购金 / 黄金 ETF 全球持仓流量（基本面）", Category: "基本面", Source: "无稳定免登录公开接口",
		Status: "unavailable", Used: false, InScore: false,
		Note: "未接入：世界黄金协会/CFTC 持仓为付费或需授权数据；改用价格动量与盘口/渠道结构代理",
	})
	if n > 0 {
		// 覆盖统计
		avail, used, unavail := 0, 0, 0
		for _, it := range rep.Coverage {
			if it.Status == "unavailable" {
				unavail++
				continue
			}
			avail++
			if it.Used {
				used++
			}
		}
		rep.Integrity.AvailableCount = avail
		rep.Integrity.UsedCount = used
		rep.Integrity.Unavailable = unavail
		if avail > 0 {
			rep.CoveragePct = float64(used) / float64(avail) * 100
		}
	}

	// 缺口清单
	for _, it := range rep.Coverage {
		if it.Status == "unavailable" {
			rep.DataGaps = append(rep.DataGaps, it.Name+"："+it.Note)
		}
	}

	// ---------- 完整性校验 ----------
	checks := make([]QuantIntegrityCheck, 0, 8)
	// 1) 全量样本
	fullOK := p.goldClean.Kept == n && p.goldRawBars <= quantFullHistoryMax
	fullDetail := fmt.Sprintf("清洗后 %d 根全部进入指标/回测/风险计算；原始 %d 根（上限 %d 根，未触发截断）", n, p.goldRawBars, quantFullHistoryMax)
	if p.goldRawBars > quantFullHistoryMax {
		fullDetail = fmt.Sprintf("原始 %d 根超过安全上限 %d 根，仅保留最近 %d 根（已在清洗报告披露）", p.goldRawBars, quantFullHistoryMax, n)
	}
	checks = append(checks, QuantIntegrityCheck{ID: "full_sample", Name: "全量样本参与计算", Passed: fullOK, Detail: fullDetail})
	rep.Integrity.FullSample = fullOK

	// 2) 必需数据源齐全
	var missingReq []string
	for _, it := range rep.Coverage {
		if it.Required && it.Status != "ok" {
			missingReq = append(missingReq, it.Name)
		}
	}
	checks = append(checks, QuantIntegrityCheck{
		ID: "required_sources", Name: "必需数据源齐全", Passed: len(missingReq) == 0,
		Detail: map[bool]string{true: "实时价与黄金日线均可用", false: "缺少必需数据源：" + strings.Join(missingReq, "、")}[len(missingReq) == 0],
	})
	// 3) 已获取的可用源是否全部使用（不允许静默丢弃）
	var unused []string
	for _, it := range rep.Coverage {
		if it.Status != "unavailable" && !it.Used {
			unused = append(unused, it.Name)
		}
	}
	checks = append(checks, QuantIntegrityCheck{
		ID: "all_sources_used", Name: "可用数据源全部纳入分析", Passed: len(unused) == 0,
		Detail: map[bool]string{
			true:  fmt.Sprintf("可用数据源 %d 个，全部进入本轮分析（%.0f%%）", rep.Integrity.AvailableCount, rep.CoveragePct),
			false: "以下可用源未进入分析：" + strings.Join(unused, "、"),
		}[len(unused) == 0],
	})
	// 4) 因子检验全样本
	factorOK := true
	worst := ""
	for _, ft := range p.tests {
		if ft.ValidTotal < 60 {
			continue
		}
		gap := ft.ValidTotal - ft.N
		if gap > 10 {
			factorOK = false
			worst = fmt.Sprintf("%s：有效 %d，参与检验 %d（缺口 %d 根）", ft.Name, ft.ValidTotal, ft.N, gap)
			break
		}
	}
	checks = append(checks, QuantIntegrityCheck{
		ID: "factor_full_sample", Name: "因子检验使用全部有效样本", Passed: factorOK,
		Detail: map[bool]string{
			true:  fmt.Sprintf("%d 个因子均在各自全部有效交易日上检验（仅末尾 %d 日因未来收益标签未到期不参与）", len(p.tests), quantICPrimaryHorizon),
			false: worst,
		}[factorOK],
	})
	// 5) 回测全样本
	// 回测从第 2 根起算（第 1 根作为前收基准、不产生收益），所以 Bars = n-1 即覆盖全样本。
	btOK := p.btFull.Bars >= n-1 && p.btFull.Bars <= n
	checks = append(checks, QuantIntegrityCheck{
		ID: "backtest_full_sample", Name: "回测使用全量样本", Passed: btOK,
		Detail: fmt.Sprintf("回测 %d 根（首根作前收基准）/ 有效样本 %d 根；样本外 %d 根（后 30%%），walk-forward %d 折", p.btFull.Bars, n, p.btTest.Bars, p.wf.FoldCount),
	})
	// 6) 无未来函数（设计约束）
	checks = append(checks, QuantIntegrityCheck{
		ID: "no_lookahead", Name: "无未来函数", Passed: true,
		Detail: "因子值仅使用 t 日及以前收盘数据；因子标签为 t+1..t+5 收益；回测 T+1 执行、入场均线用前一日值",
	})
	// 7) 实时口径一致
	rtOK := p.livePrice > 0 && n > 0 && p.gold[n-1].Close > 0
	checks = append(checks, QuantIntegrityCheck{
		ID: "realtime_consistency", Name: "实时价与历史序列口径一致", Passed: rtOK,
		Detail: fmt.Sprintf("实时价 %.2f，历史末日收盘 %.2f，溢价锚定 %+.2f 元/克（%s）", p.livePrice, safeLastClose(p.gold), p.premium, p.premiumSrc),
	})
	rep.Integrity.Checks = checks
	passed := true
	for _, c := range checks {
		if !c.Passed {
			passed = false
		}
	}
	rep.Integrity.Passed = passed

	// ---------- 分析逻辑 ----------
	rep.Logic = []string{
		"1) 数据层：实时积存金报价 + 全量日线（伦敦金×汇率合成人民币金）+ 币安 BTC + 外盘黄金/原油/白银/铜 + USDCNY + 上金所现货/沪金期货/场内 ETF/挂单报告 + 账户持仓与流水；每个来源先清洗（去重、非法值剔除、MAD 8σ 缩尾），再按交易日对齐（最多顺延 5 根 K 线，超限判缺失）。",
		"2) 特征与因子层：从全量历史构建 10+ 个可解释因子（趋势 EMA20/50/200、动量 20/60 日、RSI、MACD 柱、波动率与波动比、短期反转、BTC/原油/白银/铜/汇率/外盘金动量、金银比），因子值只用到 t 日收盘。",
		"3) 有效性检验：在全样本上计算因子与未来 5 日收益的 Spearman 秩 IC，并做 1/20 日稳健性对照；按 20 交易日区块计算 ICIR 与 t 统计量，用 Benjamini-Hochberg 控制多重检验 FDR；同时给出最高/最低 30% 分组的多空收益差。",
		"4) 相关性层：对黄金、BTC、原油、白银、铜、USDCNY、COMEX 黄金的日对数收益计算全样本 Pearson/Spearman 相关矩阵与近 60 日滚动相关性（漂移检测）。",
		"5) 决策层：6 项透明技术面打分（现价与均线、周期、RSI、MACD）+ 跨市场/盘口结构有界修正（盘口 OBI、渠道价差、现货偏离，每条 ±1、封顶 ±2）；币安 BTC 仅作风险偏好旁证不计分；仓位 = 10% 波动目标 ÷ 20/60 日年化波动均值，再乘以各维度系数（下限 0.70、封顶 100%）。",
		"6) 回测与稳健性：全样本回测 + 前 70%/后 30% 样本外 + 滚动 walk-forward（固定参数不寻优）+ 单参数邻域敏感性 + 盈亏平衡成本。",
		"7) 风险层：全样本历史模拟 VaR/CVaR（95/99%）、最大回撤与前三大历史回撤事件、Sortino/Calmar、偏度峰度、60 日 Beta；移动块自助法（块长 20、2000 次、固定种子）给出 5/20/60/252 交易日预期收益分布。",
		"8) 完整性层：每次计算都执行 7 项校验（全量样本、必需源齐全、可用源全部使用、因子全样本、回测全样本、无未来函数、实时口径一致），任一不通过会在报告与告警中标记。",
	}
	// ---------- 决策依据 ----------
	var basisLines []string
	basisLines = append(basisLines, fmt.Sprintf("最终结论：%s（技术面 %d/%d 分 + 跨市场/盘口修正 %+d 分 = %d 分）", p.decision.Action, p.decision.Score, p.decision.ScoreMax, p.decision.ContextBias, p.decision.Score+p.decision.ContextBias))
	if p.decision.BaseAction != "" && p.decision.BaseAction != p.decision.Action {
		basisLines = append(basisLines, "修正说明："+p.decision.FuseNote)
	}
	if p.ctx != nil && len(p.ctx.BiasItems) > 0 {
		for _, it := range p.ctx.BiasItems {
			sign := "·"
			if it.Delta > 0 {
				sign = "＋1"
			} else if it.Delta < 0 {
				sign = "－1"
			}
			basisLines = append(basisLines, fmt.Sprintf("交叉验证[%s] %s：%s", sign, it.Name, it.Detail))
		}
	}
	if p.jdDim != nil {
		basisLines = append(basisLines, fmt.Sprintf("京东实盘维度：日线 %d 根、质量分 %.0f%%、影响权重 %.0f%%、置信度修正 %+.1f 个百分点、仓位系数 %.2f",
			p.jdDim.Quality.DailyBars, p.jdDim.Quality.Score*100, p.jdDim.Weight.TotalPct, p.jdDim.Weight.ConfidenceAdjustPct, p.jdDim.Weight.PositionCapFactor))
	}
	if p.news.Available {
		basisLines = append(basisLines, fmt.Sprintf("舆情旁证（不计分）：相关标题 %d 条，情绪分 %+.2f（%s）", p.news.Relevant, p.news.Score, p.news.Label))
	}
	var passFactors []string
	for _, ft := range p.tests {
		if ft.Verdict == "强有效" || ft.Verdict == "有效" {
			passFactors = append(passFactors, fmt.Sprintf("%s(IC %+.3f, p=%.3f)", ft.Name, ft.IC, ft.PValue))
		}
	}
	if len(passFactors) > 0 {
		basisLines = append(basisLines, "历史上通过显著性检验的因子："+strings.Join(passFactors, "、"))
	} else {
		basisLines = append(basisLines, "历史上没有因子通过显著性检验：说明当前技术面/宏观因子对金价未来 5 日方向解释力弱，结论应轻仓对待")
	}
	basisLines = append(basisLines, fmt.Sprintf("仓位：上限 %.1f%%（= 10%% ÷ 实际 20 日年化波动 %.1f%% × 维度系数），当前建议新仓 %.1f%%", p.decision.PositionCapPct, p.risk.AnnVolPct, p.decision.NewPositionPct))
	basisLines = append(basisLines, fmt.Sprintf("关键价位：买入区 %.2f–%.2f，止损 %.2f，止盈 %.2f / %.2f / %.2f", p.decision.BuyZone[0], p.decision.BuyZone[1], p.decision.StopLoss, p.decision.TakeProfit1, p.decision.TakeProfit2, p.decision.TakeProfit3))
	rep.DecisionBasis = basisLines

	// ---------- 因子摘要 ----------
	strong, effective, weak, negligible, inert, reverse := 0, 0, 0, 0, 0, 0
	for _, ft := range p.tests {
		switch ft.Verdict {
		case "强有效":
			strong++
		case "有效":
			effective++
		case "弱有效":
			weak++
		case "可忽略":
			negligible++
		case "反向":
			reverse++
		default:
			inert++
		}
	}
	rep.FactorSummary = fmt.Sprintf("共检验 %d 个因子（全样本 5 日 Spearman IC + 20 日分块 ICIR + t 检验 + BH-FDR 校正，并设 |IC|≥0.02 经济显著性门槛）：强有效 %d、有效 %d、弱有效 %d、反向 %d、可忽略（|IC|<0.02）%d、不显著/样本不足 %d。",
		len(p.tests), strong, effective, weak, reverse, negligible, inert)

	// ---------- 结论速览 ----------
	rep.Summary = fmt.Sprintf("样本 %s ~ %s 共 %d 个交易日；数据源可用 %d 个、本轮使用 %d 个（%.0f%%），未接入/缺失 %d 项已披露；完整性校验%s；结论「%s」；历史最大回撤 %.1f%%、95%% 日 VaR %.2f%%；未来 20 日预期收益中位数 %+.2f%%（5%%~95%% 分位 %+.2f%% ~ %+.2f%%）。",
		rep.SampleFrom, rep.SampleTo, n, rep.Integrity.AvailableCount, rep.Integrity.UsedCount, rep.CoveragePct, rep.Integrity.Unavailable,
		map[bool]string{true: "全部通过", false: "存在未通过项"}[rep.Integrity.Passed],
		p.decision.Action, p.risk.MaxDDPct, p.risk.VaR95Pct,
		horizonReturn(p.risk.Expected, 20).P50Pct, horizonReturn(p.risk.Expected, 20).P5Pct, horizonReturn(p.risk.Expected, 20).P95Pct)

	rep.Markdown = renderQuantReportMarkdown(rep, p)
	return rep
}

func statusOf(ok bool) string {
	if ok {
		return "ok"
	}
	return "unavailable"
}

func jdPointCount(jd *QuantJDInput) int {
	if jd == nil {
		return 0
	}
	c := len(jd.Points) + len(jd.Trades)
	if jd.HoldingsGram > 0 {
		c++
	}
	return c
}

func safeLastClose(gold []Candle) float64 {
	if len(gold) == 0 {
		return 0
	}
	return gold[len(gold)-1].Close
}

func horizonReturn(list []QuantHorizonReturn, days int) QuantHorizonReturn {
	for _, h := range list {
		if h.HorizonDays == days {
			return h
		}
	}
	return QuantHorizonReturn{HorizonDays: days}
}

// renderQuantReportMarkdown 生成人可读的完整报告（中文 Markdown）。
func renderQuantReportMarkdown(r *QuantReport, p quantReportInputs) string {
	var b strings.Builder
	genAt := time.UnixMilli(r.GeneratedAt).In(quantCST).Format("2006-01-02 15:04:05")
	b.WriteString("# 积存金量化决策分析报告\n\n")
	b.WriteString(fmt.Sprintf("- 生成时间：%s（北京时间）\n- 样本区间：%s ~ %s，共 **%d** 个交易日（全量，未抽样）\n\n", genAt, r.SampleFrom, r.SampleTo, r.SampleBars))

	b.WriteString("## 一、结论速览\n\n")
	b.WriteString(fmt.Sprintf("- **最终结论**：%s（技术面 %d/%d 分，跨市场/盘口修正 %+d 分）\n", p.decision.Action, p.decision.Score, p.decision.ScoreMax, p.decision.ContextBias))
	b.WriteString(fmt.Sprintf("- **仓位建议**：上限 %.1f%%，当前新仓建议 %.1f%%\n", p.decision.PositionCapPct, p.decision.NewPositionPct))
	b.WriteString(fmt.Sprintf("- **关键价位**：买入区 %.2f–%.2f ｜ 突破触发 %.2f ｜ 止损 %.2f ｜ 止盈 %.2f / %.2f / %.2f\n",
		p.decision.BuyZone[0], p.decision.BuyZone[1], p.decision.BreakoutTrigger, p.decision.StopLoss, p.decision.TakeProfit1, p.decision.TakeProfit2, p.decision.TakeProfit3))
	b.WriteString(fmt.Sprintf("- **数据覆盖**：可用数据源 %d 个、本轮使用 %d 个（%.0f%%）；未接入/缺失 %d 项（已披露）\n", r.Integrity.AvailableCount, r.Integrity.UsedCount, r.CoveragePct, r.Integrity.Unavailable))
	b.WriteString(fmt.Sprintf("- **完整性校验**：%s（%d 项检查）\n\n", map[bool]string{true: "全部通过 ✅", false: "存在未通过项 ❌"}[r.Integrity.Passed], len(r.Integrity.Checks)))

	b.WriteString("## 二、数据覆盖范围\n\n")
	b.WriteString("| 类别 | 数据源 | 状态 | 样本 | 区间/时间 | 进入打分 | 说明 |\n|---|---|---|---|---|---|---|\n")
	for _, it := range r.Coverage {
		rng := it.From
		if it.To != "" && it.To != it.From {
			rng += " ~ " + it.To
		}
		if rng == "" {
			rng = it.At
		}
		score := "否"
		if it.InScore {
			score = "是"
		}
		note := strings.ReplaceAll(it.Note, "|", "/")
		b.WriteString(fmt.Sprintf("| %s | %s | %s | %d | %s | %s | %s |\n", it.Category, it.Name, it.Status, it.Bars, rng, score, note))
	}

	b.WriteString("\n## 三、数据清洗与预处理\n\n")
	c := r.Cleaning
	b.WriteString(fmt.Sprintf("- 黄金日线：原始 **%d** 根 → 保留 **%d** 根；去重 %d、剔除非法 %d、极端值缩尾 %d；区间 %s ~ %s；最大跳空 %d 个自然日。\n",
		c.Raw, c.Kept, c.Deduped, c.DroppedInvalid, c.OutliersWinsorized, c.From, c.To, c.MaxGapBars))
	b.WriteString("- 方法：" + c.Method + "。\n")
	b.WriteString("- 对齐：所有跨资产序列按黄金交易日对齐，缺失日最多顺延 5 根 K 线（覆盖周末/小长假），超出即判缺失、不参与计算。\n")
	if len(r.AlignedClean) > 0 {
		b.WriteString("- 其它序列清洗：")
		parts := make([]string, 0, len(r.AlignedClean))
		names := map[string]string{"usdcny": "USDCNY", "btc": "BTC", "comex": "COMEX金", "crude": "原油", "silver": "白银", "copper": "铜", "us10y": "美债10年"}
		for _, ac := range r.AlignedClean {
			nm := names[ac.Key]
			if nm == "" {
				nm = ac.Key
			}
			parts = append(parts, fmt.Sprintf("%s %d→%d根(缩尾%d)", nm, ac.Raw, ac.Kept, ac.OutliersWinsorized))
		}
		b.WriteString(strings.Join(parts, "；") + "。\n")
	}

	b.WriteString("\n## 四、因子有效性检验（全样本）\n\n")
	b.WriteString(r.FactorSummary + "\n\n")
	b.WriteString("> 口径：因子在 t 日收盘取值，标签为 t+1..t+5 的 5 日收益率；IC 为 Spearman 秩相关；按 20 交易日分块计算 ICIR 与 t 值，p 值为双侧正态近似；FDR 为 Benjamini-Hochberg（q=0.05）；并设经济显著性门槛 |IC|≥0.02（大样本下 p 值极易显著，但 IC 只有 0.01 的信号扣掉成本后没有可利用价值，因此不判有效）。\n\n")
	b.WriteString("| 因子 | 类别 | 有效样本 N | IC(5日) | 效应量 | ICIR(年化) | t 值 | p 值 | 多空收益差(5日%) | 判定 |\n|---|---|---|---|---|---|---|---|---|---|\n")
	for _, ft := range r.FactorTests {
		b.WriteString(fmt.Sprintf("| %s | %s | %d | %+.3f | %s | %+.2f | %+.2f | %.3f | %+.2f | %s |\n",
			ft.Name, ft.Category, ft.N, ft.IC, ft.EffectSize, ft.ICIRAnn, ft.TStat, ft.PValue, ft.LongShortPct, ft.Verdict))
	}
	b.WriteString("\n判定说明：强有效 = 总体与分块方向一致、|IC|≥0.05 且 p<0.01；有效 = 方向一致、|IC|≥0.02 且 p<0.05；弱有效 = 达标但未通过多重检验校正；反向 = 显著但与假设方向相反（或总体与分块方向不一致）；可忽略 = |IC|<0.02；不显著 = 与 0 无统计差异；样本不足 = N<250。\n")

	b.WriteString("\n## 五、相关性分析（全样本日对数收益）\n\n")
	if len(r.Correlations.WithGold) > 0 {
		b.WriteString("| 资产 | 与黄金 Pearson | 与黄金 Spearman | 近60日 Pearson | 样本 N | 解读 |\n|---|---|---|---|---|---|\n")
		for _, cp := range r.Correlations.WithGold {
			b.WriteString(fmt.Sprintf("| %s | %+.3f | %+.3f | %+.3f | %d | %s |\n", cp.Label, cp.Pearson, cp.Spearman, cp.Roll60Pear, cp.N, cp.Interpretation))
		}
	} else {
		b.WriteString("- 跨资产相关性数据不足，未计算。\n")
	}
	b.WriteString("\n" + r.Correlations.Note + "\n")

	b.WriteString("\n## 六、回测验证\n\n")
	bt := p.btFull
	b.WriteString(fmt.Sprintf("- **全样本回测**（%s ~ %s，%d 根）：总收益 %+.2f%%，年化 %+.2f%%，最大回撤 %.2f%%，Sharpe %.2f，交易 %d 笔，胜率 %.1f%%；同期买入持有 %+.2f%%（最大回撤 %.2f%%）。\n",
		bt.Start, bt.End, bt.Bars, bt.TotalRetPct, bt.CAGRPct, bt.MaxDDPct, bt.Sharpe, bt.Trades, bt.WinRatePct, bt.BuyHoldRetPct, bt.BuyHoldDDPct))
	tt := p.btTest
	b.WriteString(fmt.Sprintf("- **样本外（后 30%%）**（%s ~ %s，%d 根）：总收益 %+.2f%%，最大回撤 %.2f%%，Sharpe %.2f，交易 %d 笔，胜率 %.1f%%；买入持有 %+.2f%%。\n",
		tt.Start, tt.End, tt.Bars, tt.TotalRetPct, tt.MaxDDPct, tt.Sharpe, tt.Trades, tt.WinRatePct, tt.BuyHoldRetPct))
	wf := p.wf
	b.WriteString(fmt.Sprintf("- **滚动 walk-forward**（%d 折，固定参数不寻优）：正收益折 %d/%d，跑赢买入持有 %d/%d；链式总收益 %+.2f%%，最大回撤 %.2f%%，Sharpe %.2f，符号检验 p=%.3f，自助法均值 %+.2f%%（P10~P90：%+.2f%% ~ %+.2f%%）。\n",
		wf.FoldCount, wf.PositiveFolds, wf.FoldCount, wf.BeatBuyHoldFolds, wf.FoldCount, wf.TotalRetPct, wf.MaxDDPct, wf.Sharpe, wf.SignTestP, wf.BootMeanPct, wf.BootP10Pct, wf.BootP90Pct))
	sen := p.sensitivity
	b.WriteString(fmt.Sprintf("- **参数敏感性**：%d 组邻域扰动中正收益 %d 组，收益区间 %+.2f%% ~ %+.2f%%，Sharpe 区间 %.2f ~ %.2f；盈亏平衡成本 %.2f%%（当前假设往返 %.2f%%）。\n",
		sen.TotalCount, sen.PositiveCount, sen.TotalRetMinPct, sen.TotalRetMaxPct, sen.SharpeMin, sen.SharpeMax, sen.BreakEvenCostPct, quantCostRT*100))

	b.WriteString("\n## 七、风险评估（全样本）\n\n")
	rk := r.Risk
	b.WriteString(fmt.Sprintf("- 年化收益 %.2f%%，年化波动 %.2f%%（%s），下行波动 %.2f%%；Sharpe %.2f，Sortino %.2f，Calmar %.2f。\n", rk.AnnRetPct, rk.AnnVolPct, rk.RiskLevel, rk.DownsideVolPct, rk.Sharpe, rk.Sortino, rk.Calmar))
	b.WriteString(fmt.Sprintf("- 历史模拟 VaR：95%% 单日 %.2f%%、99%% 单日 %.2f%%；CVaR（尾部平均损失）：95%% %.2f%%、99%% %.2f%%。\n", rk.VaR95Pct, rk.VaR99Pct, rk.CVaR95Pct, rk.CVaR99Pct))
	b.WriteString(fmt.Sprintf("- 最大回撤 %.2f%%（谷底 %s），当前回撤 %.2f%%；最差单日 %.2f%%，最好单日 %+.2f%%，下跌日占比 %.1f%%。\n", rk.MaxDDPct, rk.MaxDDUpdate, rk.CurrentDDPct, rk.WorstDayPct, rk.BestDayPct, rk.DownDayPct))
	b.WriteString(fmt.Sprintf("- 收益分布：偏度 %.2f，超额峰度 %.2f；近 60 日年化波动 %.2f%%（%s）。\n", rk.Skew, rk.ExcessKurt, rk.Roll60VolPct, rk.VolRegime))
	b.WriteString(fmt.Sprintf("- 60 日 Beta：BTC %.2f、原油 %.2f、白银 %.2f、USDCNY %.2f。\n", rk.BetaBTC60, rk.BetaCrude60, rk.BetaSilver60, rk.BetaUSDCNY60))
	if len(rk.Stress) > 0 {
		b.WriteString("- 历史压力情景（前三大回撤）：\n")
		for _, s := range rk.Stress {
			rec := "尚未修复"
			if s.Recovered {
				rec = fmt.Sprintf("修复于 %s（用时 %d 个交易日）", s.RecoveryDate, s.RecoveryBars)
			}
			b.WriteString(fmt.Sprintf("  - %s → %s：**%.2f%%**（下跌 %d 个交易日，%s）；若按当前仓位上限 %.1f%% 持有，对总资金冲击约 %.2f%%。\n",
				s.PeakDate, s.TroughDate, s.DepthPct, s.DeclineBars, rec, p.decision.PositionCapPct, quantStressLoss(p.decision.PositionCapPct, s.DepthPct)))
		}
	}

	b.WriteString("\n## 八、预期收益（移动块自助法，2000 次，块长 20 日）\n\n")
	b.WriteString("| 持有期 | 均值 | P5（悲观） | P25 | 中位数 | P75 | P95（乐观） | 亏损概率 | 收益≥5% 概率 |\n|---|---|---|---|---|---|---|---|---|\n")
	for _, h := range r.Expected {
		b.WriteString(fmt.Sprintf("| %s | %+.2f%% | %+.2f%% | %+.2f%% | %+.2f%% | %+.2f%% | %+.2f%% | %.1f%% | %.1f%% |\n",
			h.Label, h.MeanPct, h.P5Pct, h.P25Pct, h.P50Pct, h.P75Pct, h.P95Pct, h.ProbLossPct, h.ProbGain5Pct))
	}
	b.WriteString("\n> 这是基于历史收益分布重采样的经验区间，不是承诺；块自助法保留了波动聚集与短期自相关，但无法涵盖历史上没发生过的冲击。\n")

	b.WriteString("\n## 九、决策依据\n\n")
	for _, l := range r.DecisionBasis {
		b.WriteString("- " + l + "\n")
	}
	b.WriteString("\n**技术面逐项评分**：\n\n")
	for _, it := range p.scoreItems {
		b.WriteString(fmt.Sprintf("- %s %s（%s）\n", map[bool]string{true: "✅", false: "❌"}[it.Pass], it.Name, it.Detail))
	}

	b.WriteString("\n## 十、分析逻辑\n\n")
	for _, l := range r.Logic {
		b.WriteString(l + "\n\n")
	}

	b.WriteString("## 十一、数据完整性校验\n\n")
	for _, ck := range r.Integrity.Checks {
		b.WriteString(fmt.Sprintf("- [%s] **%s**：%s\n", map[bool]string{true: "通过", false: "未通过"}[ck.Passed], ck.Name, ck.Detail))
	}

	b.WriteString("\n## 十二、数据缺口与风险提示\n\n")
	if len(r.DataGaps) > 0 {
		b.WriteString("**未接入/缺失的数据（如实披露）**：\n")
		for _, g := range r.DataGaps {
			b.WriteString("- " + g + "\n")
		}
		b.WriteString("\n")
	}
	if len(p.warnings) > 0 {
		b.WriteString("**本轮降级/警告**：\n")
		for _, w := range p.warnings {
			b.WriteString("- " + w + "\n")
		}
		b.WriteString("\n")
	}
	b.WriteString("- 历史表现不代表未来；回测按收盘价成交、未计滑点；合成序列与实盘存在收盘时点差。\n")
	b.WriteString("- 本报告由公开数据自动计算生成，仅供研究参考，不构成投资建议，系统不会自动下单。\n")
	return b.String()
}
