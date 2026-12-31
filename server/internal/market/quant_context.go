package market

// 跨市场与盘口结构维度：把「刚接入的四类实盘数据」揉进量化结论。
//
// 设计约束（改前先读）：
//   - 只使用免登录公开数据源：平台挂单报告、期市速览（沪金）、交易时段、黄金 ETF（公开市场源）。
//     与 JD 账号维度的差别在于：这里不需要用户凭证，因此每次量化都能拿到，不随账号登录态失效；
//   - 每个源独立超时、独立降级：任一源失败只影响本维度对应字段，绝不阻断原有技术面结论；
//   - 不做插值、不补点、不造数据：上游没给就不给，字段缺省由 available 标记兜底；
//   - 打分规则写死在 fuseQuantContext 里，且每条都能在 assumptions 里追溯，避免「黑箱加分」。
//
// 采用的主流做法（公开可查）：
//  1. 订单簿失衡 OBI = (V_bid − V_ask) / (V_bid + V_ask)：Cont, Kukanov & Stoikov (2014)
//     《The Price Impact of Order Book Events》给出的短周期方向指标，正数偏涨、负数偏跌；
//  2. 微价格 micro-price = (P_bid·V_ask + P_ask·V_bid) / (V_bid + V_ask)：Stoikov (2018)，
//     用两侧挂单量对买卖价加权，比中间价更贴近成交期望；
//  3. 深度衰减：远档挂单对短期供需的解释力弱于近档，权重取 exp(−距离/2 元)；
//  4. 渠道价差用「近 20 个共同交易日的收盘比中位数」把 ETF 份额换算成克，
//     而不是写死 100，避免分红/份额调整/口径不同导致换算出错；
//  5. 融合只做有界修正：盘口与渠道成本各贡献 ±1 分，仓位系数下限 0.70。

import (
	"context"
	"fmt"
	"math"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/quotes"
)

const (
	// quantCtxCacheTTL 原始数据缓存：挂单报告 20 分钟一档、ETF 报价 15 秒级，45 秒足够挡住重复拉取。
	quantCtxCacheTTL = 45 * time.Second
	// quantCtxFetchTO 单次拉取的整体上限（各源并行，回调最慢的那个决定耗时）。
	// 平台域名在服务器上 DNS 解析偶发 2~3 秒，8s 会把 ETF 等已就绪的源一起拖到超时。
	quantCtxFetchTO = 10 * time.Second
	// quantCtxOBFetchTO 挂单报告单源上限：比整体上限短，上游挂起时尽快回退后端缓存，
	// 不拖慢整轮量化（实测上游抖动时会挂到 9s+，正常 1~1.5s）。
	quantCtxOBFetchTO = 4 * time.Second
	// quantCtxNearBand 近档带宽（元/克）：决定「眼前供需」看多远。
	quantCtxNearBand = 2.0
	// quantCtxFarBand 远档带宽（元/克）：衡量整段挂单厚度。
	quantCtxFarBand = 10.0
	// quantCtxWallBand 找最大挂单墙的带宽（元/克）。
	quantCtxWallBand = 20.0
	// quantCtxOBIBuy 盘口失衡的加减分阈值（|OBI|）。
	quantCtxOBIBuy = 0.20
	// quantCtxChannelBuy 渠道价差加减分阈值（元/克）。
	quantCtxChannelBuy = 1.5
	// quantCtxSpotEdge 积存金与黄金现货市场现货的加减分阈值（元/克）：超过 1 元才认为有真实的
	// 相对贵贱，避免把报价时点差当成信号。
	quantCtxSpotEdge = 1.0
	// quantCtxBiasCap 跨市场/盘口修正的总分上限（±2）：三个维度同向也不能顶穿技术面结论。
	quantCtxBiasCap = 2
	// quantCtxSpotMaxAge 现货价时效上限：超过就只展示不打分（收盘后定格价不能拿来比实时价）。
	quantCtxSpotMaxAge = 15 * time.Minute
	// quantCtxBookScoreFreshMin 盘口快照计分的新鲜度上限（分钟）：挂单簿以秒级变化，
	// 超过该年龄的缓存快照只展示不计分（非交易时段的盘口同样不计分）。
	quantCtxBookScoreFreshMin = 30
	// quantCtxCapFloor 仓位系数下限：结构不利时收缩但不至于归零。
	quantCtxCapFloor = 0.70
	// quantETFCode 场内黄金 ETF：华安黄金 ETF，量化里作为积存金的替代渠道参照。
	quantETFCode = "518880"
)

var (
	quantJDClient  = jdfinance.NewClient()
	quantETFClient = quotes.NewClient()
)

// QuantBookFlow 挂单报告（盘口）结构。
type QuantBookFlow struct {
	SnapAtMs    int64   `json:"snap_at_ms"`
	Mid         float64 `json:"mid"`
	Levels      int     `json:"levels"`
	BuyTotal    float64 `json:"buy_total"`
	SellTotal   float64 `json:"sell_total"`
	BuyNear     float64 `json:"buy_near"`
	SellNear    float64 `json:"sell_near"`
	OBI2        float64 `json:"obi_near"`
	OBI10       float64 `json:"obi_far"`
	OBIDepth    float64 `json:"obi_depth_weighted"`
	BestBid     float64 `json:"best_bid"`
	BestAsk     float64 `json:"best_ask"`
	MicroPrice  float64 `json:"micro_price"`
	MicroEdge   float64 `json:"micro_edge_cny"`
	BidWall     float64 `json:"bid_wall_price"`
	BidWallVol  float64 `json:"bid_wall_vol"`
	AskWall     float64 `json:"ask_wall_price"`
	AskWallVol  float64 `json:"ask_wall_vol"`
	BiasText    string  `json:"bias_text"`
	SamplePrice float64 `json:"sample_price"`
	// Cached 为 true 表示本轮实时拉取失败，数据来自后端持久化的最近一次快照。
	Cached bool `json:"cached"`
	// CachedAtMs 后端最近一次成功拉到该快照的时间（毫秒）。
	CachedAtMs int64 `json:"cached_at_ms,omitempty"`
	// CacheAgeMin 自后端最近一次成功拉取到现在的分钟数（仅 Cached 时有意义）。
	CacheAgeMin float64 `json:"cache_age_min,omitempty"`
	// Stale 表示后端缓存已超过打分时效上限，只展示不计分。
	Stale bool `json:"stale,omitempty"`
}

// QuantContextItem 跨市场/盘口的一条修正明细。
// Delta 是这条实际加减的分数：+1 加分、-1 扣分、0 只展示不计分（例如收盘后的定格现货价）。
type QuantContextItem struct {
	Name   string `json:"name"`
	Pass   bool   `json:"pass"`
	Detail string `json:"detail"`
	Delta  int    `json:"delta"`
}

// QuantBasis 期货/现货与外盘比价。
type QuantBasis struct {
	Available   bool    `json:"available"`
	FuturesCode string  `json:"futures_code"`
	FuturesName string  `json:"futures_name"`
	FuturesPx   float64 `json:"futures_price"`
	FuturesPct  float64 `json:"futures_change_pct"`
	BasisCny    float64 `json:"basis_cny"`
	BasisBps    float64 `json:"basis_bps"`
	State       string  `json:"state"`
	Au9999      float64 `json:"au9999"`
	Au9999Src   string  `json:"au9999_source"` // 平台内外盘序列 / 公开现货
	// Au9999Fresh 现货价是否为「正在交易的实时价」。黄金现货市场日盘 15:30 后现货价定格，
	// 夜间拿定格价比实时积存金会凭空造出价差，所以不新鲜时只展示不参与打分。
	Au9999Fresh bool    `json:"au9999_fresh"`
	Au9999At    string  `json:"au9999_at"` // 现货报价时间（YYYY-MM-DD HH:MM:SS），为空表示上游没给
	London      float64 `json:"london"`
	InnerOuter  float64 `json:"inner_outer_spread"`
	Au9999VsJd  float64 `json:"au9999_vs_jd"`
	Au9999Valid bool    `json:"au9999_valid"`
	Note        string  `json:"note"`
}

// QuantETFLens 场内黄金 ETF 维度。
type QuantETFLens struct {
	Available    bool    `json:"available"`
	Code         string  `json:"code"`
	Name         string  `json:"name"`
	Price        float64 `json:"price"`
	ChangePct    float64 `json:"change_pct"`
	CalibSamples int     `json:"calib_samples"`
	CalibFactor  float64 `json:"calib_factor"`       // 每份 ETF 折多少元/克的金价（近 20 个共同交易日收盘比中位数）
	ImpliedGold  float64 `json:"implied_gold_price"` // 当前 ETF 价 × 校准系数
	// ChannelSpread 积存金 − 上式隐含金价：衡量「现在买积存金相对 ETF 渠道关系的偏离」，
	// 是相对口径（不是手续费绝对值），正数代表积存金这一侧偏贵。
	ChannelSpread  float64 `json:"channel_spread_cny"`
	ChannelValid   bool    `json:"channel_valid"`
	Ret5Pct        float64 `json:"ret5_pct"`
	Ret20Pct       float64 `json:"ret20_pct"`
	GoldRet20Pct   float64 `json:"gold_ret20_pct"`
	MomentumGapPct float64 `json:"momentum_gap_pct"`
	VolumeRatio    float64 `json:"volume_ratio_20d"`
	Note           string  `json:"note"`
}

// QuantTradeGate 交易窗口：能不能下单会直接影响「现在给的建议能不能执行」。
// Note 只描述是否处于交易时段（含距收盘时间），不再展开挂单窗口状态；
// OrderPlacement 仍随接口返回，供需要判断「可否挂单」的调用方自行取用。
type QuantTradeGate struct {
	Trading        bool   `json:"trading"`
	OrderPlacement bool   `json:"order_placement"`
	CloseInSeconds int    `json:"close_in_seconds"`
	Note           string `json:"note"`
}

// QuantMarketContext 跨市场与盘口结构维度的完整输出。
type QuantMarketContext struct {
	Available   bool               `json:"available"`
	GeneratedAt int64              `json:"generated_at"`
	Sources     []string           `json:"sources"`
	Book        *QuantBookFlow     `json:"book,omitempty"`
	Basis       *QuantBasis        `json:"basis,omitempty"`
	ETF         *QuantETFLens      `json:"etf,omitempty"`
	Gate        *QuantTradeGate    `json:"gate,omitempty"`
	Bias        int                `json:"bias"`
	BiasItems   []QuantContextItem `json:"bias_items"`
	CapFactor   float64            `json:"cap_factor"`
	FuseNote    string             `json:"fuse_note"`
	Notes       []string           `json:"notes"`
	Warnings    []string           `json:"warnings,omitempty"`
}

// quantMarketRaw 一次拉取的原始上游响应（缓存单位，不含任何计算）。
type quantMarketRaw struct {
	ob        *jdfinance.OrderBook
	obCached  bool // 挂单报告来自后端缓存（实时拉取失败）
	obSavedAt time.Time
	spread    *jdfinance.GoldSpread
	quotes    []jdfinance.MarketQuote
	window    *jdfinance.TradeWindow
	etf       *quotes.ETFQuote
	bars      []quotes.ETFCandle
	spot      *quotes.SpotQuote
	errs      []string
	fetched   time.Time
}

var quantRawCache struct {
	mu  sync.Mutex
	raw quantMarketRaw
	ok  bool
}

// fetchQuantMarketRaw 并行拉取四个免登录数据源，失败只记原因不中断。
func fetchQuantMarketRaw(ctx context.Context) quantMarketRaw {
	quantRawCache.mu.Lock()
	if quantRawCache.ok && time.Since(quantRawCache.raw.fetched) < quantCtxCacheTTL {
		raw := quantRawCache.raw
		quantRawCache.mu.Unlock()
		return raw
	}
	quantRawCache.mu.Unlock()

	// 共享抓取不继承调用方取消：结果会写入全局 45s 缓存并被后续请求/后台分析复用。
	// 若调用方（App 退页/重试/客户端超时）cancel 了请求 ctx，不能把这次抓取记成一堆
	// "context canceled" 伪故障、再让 45s 内所有请求都显示这些假告警。
	fctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), quantCtxFetchTO)
	defer cancel()

	var mu sync.Mutex
	var wg sync.WaitGroup
	raw := quantMarketRaw{fetched: time.Now()}
	fail := func(what string, err error) {
		mu.Lock()
		raw.errs = append(raw.errs, fmt.Sprintf("%s：%v", what, err))
		mu.Unlock()
	}

	wg.Add(7)
	go func() {
		defer wg.Done()
		// 现货市场 AU9999 现货：平台「内外盘价差」接口经常返回空序列，
		// 现货参照必须能独立拿到，否则「积存金 vs 黄金现货市场」这半个维度会长期空着。
		if sp, err := quantETFClient.SpotAU9999(fctx); err != nil {
			fail("上金所现货", err)
		} else {
			raw.spot = &sp
		}
	}()
	go func() {
		defer wg.Done()
		// 实时优先；拉失败回退后端最近保存的快照（后台每 2 分钟刷新并覆盖），
		// 不再因为单次上游抖动把盘口维度判成「未接入」。
		obCtx, obCancel := context.WithTimeout(fctx, quantCtxOBFetchTO)
		ob, cached, savedAt, err := OrderBookWithFallback(obCtx)
		obCancel()
		if err != nil {
			fail("挂单报告", err)
			return
		}
		mu.Lock()
		raw.ob = ob
		raw.obCached = cached
		raw.obSavedAt = savedAt
		if cached {
			ageMin := 0.0
			if !savedAt.IsZero() {
				ageMin = time.Since(savedAt).Minutes()
			}
			raw.errs = append(raw.errs, fmt.Sprintf("挂单报告：实时接口本次未取到，已使用后端缓存快照（%s，%.0f 分钟前）",
				formatOrderBookTime(ob.At), ageMin))
		}
		mu.Unlock()
	}()
	go func() {
		defer wg.Done()
		sp, err := quantJDClient.GoldSpreadSeries(fctx)
		// 平台域名在服务器上偶发 DNS/连接抖动，同一批的期市/时段往往正常；
		// 失败后短等重试一次，避免单独这个源把「内外盘价差」整块维度判成缺失。
		if err != nil && fctx.Err() == nil {
			select {
			case <-fctx.Done():
			case <-time.After(400 * time.Millisecond):
				sp, err = quantJDClient.GoldSpreadSeries(fctx)
			}
		}
		if err != nil {
			fail("内外盘价差", err)
			return
		}
		if len(sp.Au9999) == 0 && len(sp.London) == 0 && len(sp.Spread) == 0 {
			fail("内外盘价差", fmt.Errorf("上游未返回有效序列"))
			return
		}
		raw.spread = &sp
	}()
	go func() {
		defer wg.Done()
		if qs, err := quantJDClient.MarketQuotes(fctx); err != nil {
			fail("期市速览", err)
		} else {
			raw.quotes = qs
		}
	}()
	go func() {
		defer wg.Done()
		if tw, err := quantJDClient.TradeWindows(fctx); err != nil {
			fail("交易时段", err)
		} else {
			raw.window = &tw
		}
	}()
	go func() {
		defer wg.Done()
		if q, err := quantETFClient.Quote(fctx, quantETFCode); err != nil {
			fail("黄金 ETF 报价", err)
		} else {
			raw.etf = &q
		}
	}()
	go func() {
		defer wg.Done()
		// 公开市场源日 K 偶发 EOF（限流/连接被掐），重试一次比整块维度降级划算。
		var lastErr error
		for attempt := 0; attempt < 2; attempt++ {
			bars, err := quantETFClient.DailyBars(fctx, quantETFCode, 40)
			if err == nil {
				raw.bars = bars
				return
			}
			lastErr = err
			select {
			case <-fctx.Done():
				fail("黄金 ETF 日 K", lastErr)
				return
			case <-time.After(400 * time.Millisecond):
			}
		}
		fail("黄金 ETF 日 K", lastErr)
	}()
	wg.Wait()

	quantRawCache.mu.Lock()
	quantRawCache.raw = raw
	quantRawCache.ok = true
	quantRawCache.mu.Unlock()
	return raw
}

// computeQuantMarketContext 拉取 + 计算跨市场维度；任一源可用即返回非空结构。
func computeQuantMarketContext(ctx context.Context, live float64, gold []Candle) *QuantMarketContext {
	if live <= 0 {
		return nil
	}
	raw := fetchQuantMarketRaw(ctx)
	out := &QuantMarketContext{
		GeneratedAt: time.Now().UnixMilli(),
		BiasItems:   []QuantContextItem{},
		CapFactor:   1.0,
	}
	out.Book = analyzeOrderBook(raw.ob, live)
	if out.Book != nil && raw.obCached {
		out.Book.Cached = true
		if !raw.obSavedAt.IsZero() {
			out.Book.CachedAtMs = raw.obSavedAt.UnixMilli()
			out.Book.CacheAgeMin = time.Since(raw.obSavedAt).Minutes()
			out.Book.Stale = time.Since(raw.obSavedAt) > quantOrderBookScoreMaxAge
		} else {
			out.Book.Stale = true
		}
	}
	out.Basis = analyzeBasis(raw.quotes, raw.spread, live)
	spotFilled := fillSpotBasis(out.Basis, raw.spot, live)
	out.ETF = analyzeETF(raw.etf, raw.bars, gold, live)
	out.Gate = analyzeTradeGate(raw.window)
	for _, s := range []struct {
		name string
		ok   bool
	}{
		{"挂单报告", out.Book != nil},
		{"期市/内外盘", out.Basis != nil && out.Basis.Available},
		{"上金所现货", spotFilled},
		{"黄金 ETF", out.ETF != nil && out.ETF.Available},
		{"交易时段", out.Gate != nil},
	} {
		if s.ok {
			out.Sources = append(out.Sources, s.name)
		}
	}
	out.Warnings = append(out.Warnings, raw.errs...)
	out.Available = len(out.Sources) > 0
	if !out.Available {
		return out
	}
	fuseQuantContext(out)
	out.Notes = quantContextNotes(out)
	return out
}

// ---------------- 盘口 ----------------

// analyzeOrderBook 把挂单快照拆成买卖两侧，算 OBI、微价格与挂单墙。
func analyzeOrderBook(ob *jdfinance.OrderBook, live float64) *QuantBookFlow {
	if ob == nil || len(ob.Levels) == 0 {
		return nil
	}
	mid := ob.Price
	if mid <= 0 {
		mid = live
	}
	if mid <= 0 {
		return nil
	}
	flow := &QuantBookFlow{
		SnapAtMs:    ob.At,
		Mid:         mid,
		Levels:      len(ob.Levels),
		BuyTotal:    ob.BuyTotal,
		SellTotal:   ob.SellTotal,
		SamplePrice: live,
	}
	var bidNear, askNear, bidFar, askFar, wBid, wAsk float64
	bestBid, bestAsk := 0.0, 0.0
	bidAtBest, askAtBest := 0.0, 0.0
	for _, l := range ob.Levels {
		if l.Price <= 0 {
			continue
		}
		dist := math.Abs(l.Price - mid)
		isBid := l.Price < mid
		if isBid {
			if l.Buy > 0 {
				if bestBid == 0 || l.Price > bestBid {
					bestBid, bidAtBest = l.Price, l.Buy
				}
				if dist <= quantCtxNearBand {
					bidNear += l.Buy
				}
				if dist <= quantCtxFarBand {
					bidFar += l.Buy
					wBid += l.Buy * math.Exp(-dist/2.0)
				}
				if dist <= quantCtxWallBand && l.Buy > flow.BidWallVol {
					flow.BidWall, flow.BidWallVol = l.Price, l.Buy
				}
			}
			if l.Sell > 0 && dist <= quantCtxNearBand {
				// 同一档位也可能挂卖单（撮合队列里两侧并存），按侧计入。
				askNear += l.Sell
			}
		} else {
			if l.Sell > 0 {
				if bestAsk == 0 || l.Price < bestAsk {
					bestAsk, askAtBest = l.Price, l.Sell
				}
				if dist <= quantCtxNearBand {
					askNear += l.Sell
				}
				if dist <= quantCtxFarBand {
					askFar += l.Sell
					wAsk += l.Sell * math.Exp(-dist/2.0)
				}
				if dist <= quantCtxWallBand && l.Sell > flow.AskWallVol {
					flow.AskWall, flow.AskWallVol = l.Price, l.Sell
				}
			}
			if l.Buy > 0 && dist <= quantCtxNearBand {
				bidNear += l.Buy
			}
		}
	}
	flow.BuyNear, flow.SellNear = bidNear, askNear
	flow.OBI2 = orderBookImbalance(bidNear, askNear)
	flow.OBI10 = orderBookImbalance(bidFar, askFar)
	flow.OBIDepth = orderBookImbalance(wBid, wAsk)
	flow.BestBid, flow.BestAsk = bestBid, bestAsk
	if bestBid > 0 && bestAsk > 0 && bidAtBest > 0 && askAtBest > 0 {
		// 微价格：买价按卖量加权、卖价按买量加权（Stoikov 2018）。
		flow.MicroPrice = (bestBid*askAtBest + bestAsk*bidAtBest) / (bidAtBest + askAtBest)
		flow.MicroEdge = flow.MicroPrice - mid
	}
	flow.BiasText = orderBookBiasText(flow)
	return flow
}

func orderBookImbalance(bid, ask float64) float64 {
	sum := bid + ask
	if sum <= 0 {
		return 0
	}
	return (bid - ask) / sum
}

// goldFuturesRank 沪金合约选取优先级（值越小越优先）：
//  1. 名称含「主力」：交易所公布的主力合约，最优先；
//  2. 代码可解析出交割月（au2602 → 2026-02）：取距当前最近且未到期的合约（近月）；
//  3. 代码解析失败：中优先级，按价格低者优先；
//  4. 已到期合约：最低优先级，正常不应再出现在行情列表里。
//
// 只用确定性规则，不依赖成交量字段（平台期市速览接口不提供成交量）。
func goldFuturesRank(code, name string) int {
	if strings.Contains(name, "主力") {
		return -1 << 30
	}
	digits := strings.TrimPrefix(strings.ToLower(strings.TrimSpace(code)), "au")
	if len(digits) == 4 {
		if v, err := strconv.Atoi(digits); err == nil {
			yy, mm := v/100, v%100
			if mm >= 1 && mm <= 12 && yy >= 0 {
				now := time.Now().In(time.FixedZone("CST", 8*3600))
				curYY, curMM := now.Year(), int(now.Month())
				months := (yy + 2000) * 12
				curMonths := curYY*12 + curMM
				delta := months - curMonths
				if delta >= 0 {
					return delta // 最近未到期月份
				}
				return 1<<24 + delta // 已到期：远低于任何正常合约
			}
		}
	}
	return 1 << 20 // 解析失败：介于「正常近月」与「已到期」之间，同分按价格低者优先
}

func orderBookBiasText(f *QuantBookFlow) string {
	switch {
	case f.OBI2 >= quantCtxOBIBuy*2:
		return "买盘明显更厚"
	case f.OBI2 >= quantCtxOBIBuy:
		return "买盘略厚"
	case f.OBI2 <= -quantCtxOBIBuy*2:
		return "卖压明显更重"
	case f.OBI2 <= -quantCtxOBIBuy:
		return "卖压略重"
	default:
		return "买卖大致平衡"
	}
}

// ---------------- 期货/内外盘 ----------------

// analyzeBasis 期现基差（沪金 − 积存金）与内外盘价差（AU9999 − 伦敦金）。
func analyzeBasis(quotesIn []jdfinance.MarketQuote, spread *jdfinance.GoldSpread, live float64) *QuantBasis {
	out := &QuantBasis{}
	var fut *jdfinance.MarketQuote
	futRank, futPrice := 0, 0.0
	for i := range quotesIn {
		q := quotesIn[i]
		code := strings.ToLower(strings.TrimSpace(q.Code))
		if q.Price <= 0 {
			continue
		}
		// 沪金合约代码形如 au2602 / au2702；名称含「沪金」时也认。
		if !strings.HasPrefix(code, "au") && !strings.Contains(q.Name, "沪金") {
			continue
		}
		rank := goldFuturesRank(code, q.Name)
		// 同优先级取价格更低者：远月合约天然升水，取价高合约会把基差系统性读成「期货升水」。
		if fut == nil || rank < futRank || (rank == futRank && q.Price < futPrice) {
			fut, futRank, futPrice = &quotesIn[i], rank, q.Price
		}
	}
	if fut != nil && live > 0 {
		out.Available = true
		out.FuturesCode = fut.Code
		out.FuturesName = fut.Name
		out.FuturesPx = fut.Price
		out.FuturesPct = fut.ChangePct
		out.BasisCny = fut.Price - live
		out.BasisBps = out.BasisCny / live * 1e4
		switch {
		case out.BasisCny > 0.5:
			out.State = "期货升水"
		case out.BasisCny < -0.5:
			out.State = "期货贴水"
		default:
			out.State = "期现平水"
		}
	}
	if spread != nil {
		if n := len(spread.Au9999); n > 0 {
			out.Au9999 = spread.Au9999[n-1].V
			out.Au9999Valid = out.Au9999 > 0
			if out.Au9999Valid {
				out.Au9999Src = "京东内外盘序列"
				out.Au9999Fresh = true
			}
			if live > 0 && out.Au9999Valid {
				out.Au9999VsJd = out.Au9999 - live
			}
		}
		if n := len(spread.London); n > 0 {
			out.London = spread.London[n-1].V
		}
		if n := len(spread.Spread); n > 0 {
			out.InnerOuter = spread.Spread[n-1].V
		}
		if out.Au9999Valid || out.London > 0 {
			out.Available = true
		}
	}
	if out.Available {
		out.Note = basisNote(out)
	}
	return out
}

func basisNote(b *QuantBasis) string {
	var parts []string
	if b.FuturesPx > 0 {
		parts = append(parts, fmt.Sprintf("%s %s %.2f 元/克（%+.2f vs 积存金，%.0f bp）",
			b.FuturesName, b.State, b.FuturesPx, b.BasisCny, b.BasisBps))
	}
	if b.Au9999Valid {
		parts = append(parts, fmt.Sprintf("上金所 AU9999 %.2f（积存金%s %.2f）",
			b.Au9999, ternary(b.Au9999VsJd >= 0, "低于", "高于"), math.Abs(b.Au9999VsJd)))
	}
	if b.London > 0 {
		parts = append(parts, fmt.Sprintf("伦敦金折人民币 %.2f，内外价差 %+.2f", b.London, b.InnerOuter))
	}
	return strings.Join(parts, "；")
}

// fillSpotBasis 用公开行情源黄金现货市场现货补上「积存金 vs 实物现货」这半个维度。
// 平台内外盘序列常空，补上后基差维度仍能给出可执行的参照价。
func fillSpotBasis(b *QuantBasis, spot *quotes.SpotQuote, live float64) bool {
	if b == nil || spot == nil || spot.Price <= 0 || b.Au9999Valid {
		return false
	}
	b.Au9999 = spot.Price
	b.Au9999Valid = true
	b.Au9999Src = "新浪现货"
	b.Au9999At = strings.TrimSpace(spot.Date + " " + spot.Time)
	b.Au9999Fresh = spotFresh(spot, quantCtxSpotMaxAge)
	if live > 0 {
		b.Au9999VsJd = b.Au9999 - live
	}
	b.Available = true
	b.Note = basisNote(b)
	return true
}

// spotFresh 判断现货报价值是否够新（黄金现货市场收盘后 sina 会一直返回收盘价）。
func spotFresh(spot *quotes.SpotQuote, maxAge time.Duration) bool {
	if spot.Date == "" || spot.Time == "" {
		return false
	}
	cst := time.FixedZone("CST", 8*3600)
	ts, err := time.ParseInLocation("2006-01-02 15:04:05", spot.Date+" "+spot.Time, cst)
	if err != nil {
		return false
	}
	return time.Since(ts) <= maxAge
}

// ---------------- 黄金 ETF ----------------

// analyzeETF 用近 20 个共同交易日收盘比校准「每份 ETF 对应多少克」，再算渠道价差与动量背离。
func analyzeETF(q *quotes.ETFQuote, bars []quotes.ETFCandle, gold []Candle, live float64) *QuantETFLens {
	if q == nil || q.Price <= 0 {
		return nil
	}
	out := &QuantETFLens{
		Available: true,
		Code:      q.Code,
		Name:      q.Name,
		Price:     q.Price,
		ChangePct: q.ChangePct,
	}
	cst := time.FixedZone("CST", 8*3600)
	today := time.Now().In(cst).Format("2006-01-02")
	goldClose := make(map[string]float64, len(gold))
	for _, c := range gold {
		goldClose[candleDate(c.T, cst)] = c.Close
	}
	// 校准：只取已收盘的共同交易日（今天的 ETF 收盘价是盘中现价，会和积存金现价双重计时）。
	var ratios []float64
	for _, b := range bars {
		if b.Date >= today || b.Close <= 0 {
			continue
		}
		if g, ok := goldClose[b.Date]; ok && g > 0 {
			ratios = append(ratios, g/b.Close)
		}
	}
	if len(ratios) >= 5 {
		if len(ratios) > 20 {
			ratios = ratios[len(ratios)-20:]
		}
		out.CalibSamples = len(ratios)
		out.CalibFactor = medianOf(ratios)
		out.ImpliedGold = q.Price * out.CalibFactor
		if live > 0 && out.ImpliedGold > 0 {
			out.ChannelSpread = live - out.ImpliedGold
			out.ChannelValid = true
		}
	}
	// 动量：ETF 与积存金都只用已收盘日线，避免盘中口径错位。
	var closes []float64
	for _, b := range bars {
		if b.Date < today && b.Close > 0 {
			closes = append(closes, b.Close)
		}
	}
	if len(closes) >= 21 {
		out.Ret5Pct = (closes[len(closes)-1]/closes[len(closes)-6] - 1) * 100
		out.Ret20Pct = (closes[len(closes)-1]/closes[len(closes)-21] - 1) * 100
	}
	if len(gold) >= 21 {
		out.GoldRet20Pct = (gold[len(gold)-1].Close/gold[len(gold)-21].Close - 1) * 100
	}
	if out.Ret20Pct != 0 || out.GoldRet20Pct != 0 {
		out.MomentumGapPct = out.Ret20Pct - out.GoldRet20Pct
	}
	if len(bars) >= 22 {
		// 量比只用已收盘柱：当日未收盘柱的成交量只走了半天，直接比前 20 日均量会系统性低估。
		completed := bars[:len(bars)-1]
		last := completed[len(completed)-1]
		seg := completed[len(completed)-21 : len(completed)-1]
		avg := 0.0
		for _, b := range seg {
			avg += b.Volume
		}
		avg /= float64(len(seg))
		if avg > 0 && last.Volume > 0 {
			out.VolumeRatio = last.Volume / avg
		}
	}
	out.Note = etfNote(out)
	return out
}

func etfNote(e *QuantETFLens) string {
	if !e.ChannelValid {
		return "ETF 与积存金的共同交易日不足 5 天，本次不做渠道价差对比"
	}
	rel := "高于"
	abs := e.ChannelSpread
	if abs < 0 {
		rel = "低于"
		abs = -abs
	}
	return fmt.Sprintf("近 %d 个交易日 1 份 ETF 平均折 %.2f 元/克的金价；当前积存金比这个关系%s %.2f 元/克（相对偏离，不是绝对手续费）",
		e.CalibSamples, e.CalibFactor, rel, abs)
}

// ---------------- 交易窗口 ----------------

func analyzeTradeGate(tw *jdfinance.TradeWindow) *QuantTradeGate {
	if tw == nil {
		return nil
	}
	out := &QuantTradeGate{
		Trading:        tw.Trading,
		OrderPlacement: tw.OrderPlacement,
		CloseInSeconds: tw.CloseInSeconds,
	}
	switch {
	case !tw.Trading:
		out.Note = "当前不在积存金交易时段，结论按下次开市参考"
	case tw.CloseInSeconds > 0:
		out.Note = fmt.Sprintf("当前处于积存金交易时段，距收盘约 %d 分钟", tw.CloseInSeconds/60)
	default:
		out.Note = "当前处于积存金交易时段"
	}
	return out
}

// ---------------- 融合打分 ----------------

// fuseQuantContext 把各维度折算成有限的有界修正：±1 分/条、合计封顶 ±2，仓位系数有下限。
func fuseQuantContext(c *QuantMarketContext) {
	bias := 0
	capFactor := 1.0
	items := make([]QuantContextItem, 0, 3)

	if b := c.Book; b != nil {
		base := ""
		if b.Cached {
			base = fmt.Sprintf("【后端缓存快照 %s】", formatOrderBookTime(b.SnapAtMs))
		}
		// 盘口是快照型微观结构信号，只在「快照够新且处于交易时段」时才允许计分：
		// 挂单簿以秒级速度变化，休市期间或超过半小时的旧快照拿来 ±1 计分只会注入噪声。
		trading := c.Gate == nil || c.Gate.Trading
		fresh := !b.Cached || b.CacheAgeMin <= quantCtxBookScoreFreshMin
		switch {
		case b.Stale:
			items = append(items, QuantContextItem{
				Name:  "盘口挂单失衡（±2 元）",
				Pass:  false,
				Delta: 0,
				Detail: fmt.Sprintf("%s%s：OBI %+.2f（买 %.2f 克 / 卖 %.2f 克）；缓存已超过 %.0f 小时，本次只展示不计分",
					base, b.BiasText, b.OBI2, b.BuyNear, b.SellNear, quantOrderBookScoreMaxAge.Hours()),
			})
		case !trading:
			items = append(items, QuantContextItem{
				Name:  "盘口挂单失衡（±2 元）",
				Pass:  false,
				Delta: 0,
				Detail: fmt.Sprintf("%s%s：OBI %+.2f（买 %.2f 克 / 卖 %.2f 克）；当前不在积存金交易时段，盘口为休市前快照，只展示不计分",
					base, b.BiasText, b.OBI2, b.BuyNear, b.SellNear),
			})
		case !fresh:
			items = append(items, QuantContextItem{
				Name:  "盘口挂单失衡（±2 元）",
				Pass:  false,
				Delta: 0,
				Detail: fmt.Sprintf("%s%s：OBI %+.2f（买 %.2f 克 / 卖 %.2f 克）；快照已 %.0f 分钟，盘口结构可能已变化，只展示不计分",
					base, b.BiasText, b.OBI2, b.BuyNear, b.SellNear, b.CacheAgeMin),
			})
		default:
			support := b.OBI2 >= quantCtxOBIBuy
			drag := b.OBI2 <= -quantCtxOBIBuy
			delta := 0
			switch {
			case support:
				delta = 1
			case drag:
				delta = -1
				capFactor *= 0.90
			}
			bias += delta
			items = append(items, QuantContextItem{
				Name:  "盘口挂单失衡（±2 元）",
				Pass:  support,
				Delta: delta,
				Detail: fmt.Sprintf("%s%s：OBI %+.2f（买 %.2f 克 / 卖 %.2f 克，微价格 %+.2f 元）",
					base, b.BiasText, b.OBI2, b.BuyNear, b.SellNear, b.MicroEdge),
			})
		}
	}
	if e := c.ETF; e != nil && e.ChannelValid {
		cheap := e.ChannelSpread <= -quantCtxChannelBuy
		pricey := e.ChannelSpread >= quantCtxChannelBuy
		delta := 0
		switch {
		case cheap:
			delta = 1
		case pricey:
			delta = -1
			if e.ChannelSpread >= 3 {
				capFactor *= 0.90
			}
		}
		bias += delta
		bp := 0.0
		if e.ImpliedGold > 0 {
			bp = e.ChannelSpread / e.ImpliedGold * 1e4
		}
		items = append(items, QuantContextItem{
			Name:   "渠道成本（积存金 vs 场内 ETF）",
			Pass:   cheap,
			Delta:  delta,
			Detail: fmt.Sprintf("相对近 %d 日 ETF 换算关系偏离 %+.2f 元/克（%.0f bp）", e.CalibSamples, e.ChannelSpread, bp),
		})
	}
	if bs := c.Basis; bs != nil && bs.Au9999Valid && bs.Au9999 > 0 {
		// 积存金跟现货市场 AU9999 现货本应几乎持平；明显便宜是买入安全边际，
		// 明显贵则说明此刻买入在给渠道溢价买单。阈值 1 元/克（≈13bp）。
		// 只有现货价仍在跳动时才打分，否则夜间定格价会造出假信号。
		if bs.Au9999Fresh {
			cheap := bs.Au9999VsJd >= quantCtxSpotEdge
			pricey := bs.Au9999VsJd <= -quantCtxSpotEdge
			delta := 0
			switch {
			case cheap:
				delta = 1
			case pricey:
				delta = -1
			}
			bias += delta
			items = append(items, QuantContextItem{
				Name:  "现货比价（积存金 vs 上金所 AU9999）",
				Pass:  cheap,
				Delta: delta,
				Detail: fmt.Sprintf("AU9999 %.2f（%s），积存金%s现货 %.2f 元/克",
					bs.Au9999, bs.Au9999Src, ternary(bs.Au9999VsJd >= 0, "低于", "高于"), math.Abs(bs.Au9999VsJd)),
			})
		} else {
			items = append(items, QuantContextItem{
				Name:  "现货比价（积存金 vs 上金所 AU9999）",
				Pass:  false,
				Delta: 0,
				Detail: fmt.Sprintf("AU9999 %.2f 是 %s 的定格价（来源%s），与实时积存金不同步，本次只展示不计分",
					bs.Au9999, ternary(bs.Au9999At != "", bs.Au9999At, "收盘"), bs.Au9999Src),
			})
		}
	}
	if g := c.Gate; g != nil && !g.Trading {
		capFactor *= 0.85
	}
	if capFactor < quantCtxCapFloor {
		capFactor = quantCtxCapFloor
	}
	// 合计封顶 ±2：避免三个维度同向时把技术面结论顶穿。
	if bias > quantCtxBiasCap {
		bias = quantCtxBiasCap
	}
	if bias < -quantCtxBiasCap {
		bias = -quantCtxBiasCap
	}
	c.Bias = bias
	c.BiasItems = items
	c.CapFactor = capFactor
}

// quantContextNotes 生成给用户看的大白话结论（每条都能对到上面的字段）。
func quantContextNotes(c *QuantMarketContext) []string {
	var out []string
	if b := c.Book; b != nil {
		line := fmt.Sprintf("盘口%s：现价上下 2 元内买盘 %.2f 克、卖盘 %.2f 克", b.BiasText, b.BuyNear, b.SellNear)
		if b.BidWall > 0 {
			line += fmt.Sprintf("；最厚买墙 %.2f（%.2f 克）", b.BidWall, b.BidWallVol)
		}
		if b.AskWall > 0 {
			line += fmt.Sprintf("，最厚卖墙 %.2f（%.2f 克）", b.AskWall, b.AskWallVol)
		}
		out = append(out, line+"。挂单是意向不是成交，只代表短期供需。")
		if b.Cached {
			note := fmt.Sprintf("挂单报告本次实时接口未取到，使用后端缓存的最近一次快照（快照 %s，缓存 %.0f 分钟前）",
				formatOrderBookTime(b.SnapAtMs), b.CacheAgeMin)
			if b.Stale {
				note += "；缓存已超过打分时效上限，只展示不计分"
			}
			out = append(out, note)
		}
	}
	if bs := c.Basis; bs != nil && bs.Available && bs.FuturesPx > 0 {
		dir := "高于"
		if bs.BasisCny < 0 {
			dir = "低于"
		}
		out = append(out, fmt.Sprintf("%s %.2f 元/克，%s积存金 %.2f 元/克（%s）：期货看的是未来交割，升水说明市场愿意为后移的货多付钱。",
			bs.FuturesName, bs.FuturesPx, dir, math.Abs(bs.BasisCny), bs.State))
	}
	if e := c.ETF; e != nil && e.ChannelValid {
		cmp := "偏高"
		if e.ChannelSpread < 0 {
			cmp = "偏低"
		}
		out = append(out, fmt.Sprintf("积存金比「近 %d 日 ETF 换算关系」%s %.2f 元/克；ETF 近 20 日 %+.2f%%，积存金 %+.2f%%，差 %.2f 个百分点。",
			e.CalibSamples, cmp, math.Abs(e.ChannelSpread), e.Ret20Pct, e.GoldRet20Pct, e.MomentumGapPct))
	}
	if g := c.Gate; g != nil && g.Note != "" {
		out = append(out, g.Note+"。")
	}
	return out
}

// fuseNoteText 一句话说明总分是怎么被加减的。
func fuseNoteText(baseScore, baseMax, bias int, action string) string {
	if bias == 0 {
		return fmt.Sprintf("技术面 %d/%d 分，跨市场/盘口/因子无加减分，结论维持「%s」。", baseScore, baseMax, action)
	}
	sign := "+"
	if bias < 0 {
		sign = ""
	}
	return fmt.Sprintf("技术面 %d/%d 分，跨市场/盘口/因子修正 %s%d 分，合计 %d 分，结论「%s」。",
		baseScore, baseMax, sign, bias, baseScore+bias, action)
}

func medianOf(v []float64) float64 {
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

// candleDate 取 K 线所属交易日的日期字符串。
//
// Candle.T 在不同数据源里单位不一致：公开行情源/汇率系是「北京时间当日 0 点的 Unix 秒」，
// 数字资产系是毫秒。这里按量级归一，避免按日对齐时整体错到几万年以后。
func candleDate(t int64, loc *time.Location) string {
	for t > 1e12 { // 毫秒
		t /= 1000
	}
	return time.Unix(t, 0).In(loc).Format("2006-01-02")
}

func ternary[T any](cond bool, a, b T) T {
	if cond {
		return a
	}
	return b
}
