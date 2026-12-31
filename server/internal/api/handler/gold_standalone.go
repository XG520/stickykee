package handler

// 积存金独立行情聚合层：服务端自行拉取公开行情，直接组装量化分析输入。
//
// 不读取 Home Assistant 实体状态、不依赖外部传感器，也不强制要求用户登录凭证：
//   - 实时报价：积存金公开实时价接口（现价 / 昨收 / 涨跌 / 时间）；
//   - 分时与日线：公开分时图与每日历史价接口（用于 K 线聚合与平台维度点位）；
//   - 黄金对比：公开快照接口的伦敦金、离岸人民币、美元指数、国内黄金 T+D。
//
// 用户凭证只作为可选增强（真实持仓与逐笔成交），缺失时分析照常进行。

import (
	"context"
	"fmt"
	"math"
	"sync"
	"time"

	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/market"
)

const (
	goldStandaloneName   = "积存金"
	goldStandaloneUnit   = "元/克"
	goldTroyOunceGrams   = 31.1034768
	goldIntradayCacheTTL = 30 * time.Second
	goldDailyCacheTTL    = 10 * time.Minute
	goldLatestFallback   = 2 * time.Minute
)

// goldPublicProvider 公开行情聚合与短时缓存。
type goldPublicProvider struct {
	client *jdfinance.Client

	mu         sync.Mutex
	latest     jdfinance.PublicPrice
	latestAt   time.Time
	intraday   []jdfinance.PricePoint
	intradayAt time.Time
	daily      []jdfinance.PricePoint
	dailyAt    time.Time
}

func newGoldPublicProvider() *goldPublicProvider {
	return &goldPublicProvider{client: jdfinance.NewClient()}
}

// goldStandaloneData 单次聚合结果：输入快照 + 实时报价统计 + 公开平台维度点位。
type goldStandaloneData struct {
	Input    *market.HAGoldInput
	Quote    *JDMonitorQuote
	PublicJD *market.QuantJDInput
	Response goldStandaloneResponse
}

// goldStandaloneResponse 看盘页使用的独立行情响应（不依赖任何设备实体）。
type goldStandaloneResponse struct {
	GeneratedAt  int64                   `json:"generated_at"`
	Name         string                  `json:"name"`
	Unit         string                  `json:"unit"`
	Price        float64                 `json:"price"`
	PrevClose    *float64                `json:"prev_close,omitempty"`
	ChangeAmount *float64                `json:"change_amount,omitempty"`
	ChangePct    *float64                `json:"change_pct,omitempty"`
	UpdatedAtMs  int64                   `json:"updated_at_ms"`
	Interval     string                  `json:"interval"`
	BigInterval  string                  `json:"big_interval,omitempty"`
	Bars         []market.Candle         `json:"bars,omitempty"`
	BigBars      []market.Candle         `json:"big_bars,omitempty"`
	Reference    *market.HAGoldReference `json:"reference,omitempty"`
}

// load 拉取并组装指定周期的独立行情。
func (p *goldPublicProvider) load(ctx context.Context, interval string, now time.Time) (*goldStandaloneData, error) {
	if p == nil || p.client == nil {
		return nil, fmt.Errorf("公开行情客户端未初始化")
	}
	iv, err := market.NormalizeInterval(interval)
	if err != nil {
		return nil, err
	}

	var (
		wg                           sync.WaitGroup
		latest                       jdfinance.PublicPrice
		latestErr                    error
		intraday, daily              []jdfinance.PricePoint
		intradayErr, dailyErr        error
		xau, fx, dxy, td             jdfinance.PublicMarketQuote
		xauErr, fxErr, dxyErr, tdErr error
	)
	wg.Add(7)
	go func() {
		defer wg.Done()
		latest, latestErr = p.fetchLatest(ctx)
	}()
	go func() {
		defer wg.Done()
		intraday, intradayErr = p.fetchIntraday(ctx)
	}()
	go func() {
		defer wg.Done()
		daily, dailyErr = p.fetchDaily(ctx)
	}()
	go func() {
		defer wg.Done()
		xau, xauErr = p.client.QuoteXAUUSD(ctx)
	}()
	go func() {
		defer wg.Done()
		fx, fxErr = p.client.QuoteUSDCNH(ctx)
	}()
	go func() {
		defer wg.Done()
		dxy, dxyErr = p.client.QuoteDXY(ctx)
	}()
	go func() {
		defer wg.Done()
		td, tdErr = p.client.QuoteGoldTD(ctx)
	}()
	wg.Wait()

	if latestErr != nil {
		return nil, fmt.Errorf("积存金实时报价不可用：%w", latestErr)
	}
	if latest.Price <= 0 {
		return nil, fmt.Errorf("积存金实时报价为空")
	}
	// 分时与日线彼此独立降级：任一可用即可，二者都失败时仍保留现价分析与报价。
	_ = intradayErr
	_ = dailyErr

	atMs := latest.TimeMs
	if atMs <= 0 {
		atMs = now.UnixMilli()
	}
	in := &market.HAGoldInput{
		EntityID:    "standalone",
		Name:        goldStandaloneName,
		Unit:        goldStandaloneUnit,
		Price:       latest.Price,
		UpdatedAtMs: atMs,
		Interval:    iv,
	}
	if latest.PrevClose > 0 {
		in.PrevClose = floatPtr(latest.PrevClose)
	}
	if latest.ChangeAmount != 0 {
		in.ChangeAmount = floatPtr(latest.ChangeAmount)
	}
	if latest.ChangePct != 0 {
		in.ChangePct = floatPtr(latest.ChangePct)
	}

	ref := buildGoldReference(latest.Price, xau, xauErr, fx, fxErr, dxy, dxyErr, td, tdErr)
	if ref != nil {
		in.Reference = ref
	}
	liveAtMs := atMs
	if liveAtMs <= 0 {
		liveAtMs = now.UnixMilli()
	}
	in.Bars, in.BigInterval, in.BigBars = buildStandaloneBars(iv, latest.Price, intraday, daily, now.UnixMilli(), liveAtMs)

	quote := quoteFromStandalone(latest, intraday, now)
	publicPts := daily
	if len(publicPts) < 2 {
		publicPts = intraday
	}
	var publicJD *market.QuantJDInput
	if len(publicPts) > 0 {
		pts := make([]market.JDPricePoint, 0, len(publicPts))
		for _, pt := range publicPts {
			if pt.T > 0 && pt.Price > 0 {
				pts = append(pts, market.JDPricePoint{T: pt.T, Price: pt.Price})
			}
		}
		if len(pts) > 0 {
			publicJD = &market.QuantJDInput{
				Source:    "积存金公开行情",
				Points:    pts,
				LivePrice: latest.Price,
			}
		}
	}

	resp := goldStandaloneResponse{
		GeneratedAt:  now.UnixMilli(),
		Name:         in.Name,
		Unit:         in.Unit,
		Price:        in.Price,
		PrevClose:    in.PrevClose,
		ChangeAmount: in.ChangeAmount,
		ChangePct:    in.ChangePct,
		UpdatedAtMs:  in.UpdatedAtMs,
		Interval:     in.Interval,
		BigInterval:  in.BigInterval,
		Bars:         in.Bars,
		BigBars:      in.BigBars,
		Reference:    in.Reference,
	}
	return &goldStandaloneData{Input: in, Quote: quote, PublicJD: publicJD, Response: resp}, nil
}

func (p *goldPublicProvider) fetchLatest(ctx context.Context) (jdfinance.PublicPrice, error) {
	p.mu.Lock()
	cached, cachedAt := p.latest, p.latestAt
	p.mu.Unlock()
	price, err := p.client.PublicLatestPrice(ctx)
	if err == nil && price.Price > 0 {
		p.mu.Lock()
		p.latest = price
		p.latestAt = time.Now()
		p.mu.Unlock()
		return price, nil
	}
	if err == nil {
		err = fmt.Errorf("未返回有效实时价")
	}
	if !cachedAt.IsZero() && cached.Price > 0 && time.Since(cachedAt) <= goldLatestFallback {
		return cached, nil
	}
	return jdfinance.PublicPrice{}, err
}

func (p *goldPublicProvider) fetchIntraday(ctx context.Context) ([]jdfinance.PricePoint, error) {
	p.mu.Lock()
	if len(p.intraday) > 0 && time.Since(p.intradayAt) <= goldIntradayCacheTTL {
		pts := append([]jdfinance.PricePoint(nil), p.intraday...)
		p.mu.Unlock()
		return pts, nil
	}
	p.mu.Unlock()
	pts, err := p.client.PriceHistory(ctx, "", 1, "buy")
	if err != nil {
		return nil, err
	}
	p.mu.Lock()
	p.intraday = append([]jdfinance.PricePoint(nil), pts...)
	p.intradayAt = time.Now()
	p.mu.Unlock()
	return pts, nil
}

func (p *goldPublicProvider) fetchDaily(ctx context.Context) ([]jdfinance.PricePoint, error) {
	p.mu.Lock()
	if len(p.daily) > 0 && time.Since(p.dailyAt) <= goldDailyCacheTTL {
		pts := append([]jdfinance.PricePoint(nil), p.daily...)
		p.mu.Unlock()
		return pts, nil
	}
	p.mu.Unlock()
	pts, err := p.client.DailyPrices(ctx, "", "h", "buy")
	if err != nil {
		return nil, err
	}
	p.mu.Lock()
	p.daily = append([]jdfinance.PricePoint(nil), pts...)
	p.dailyAt = time.Now()
	p.mu.Unlock()
	return pts, nil
}

func buildGoldReference(price float64, xau jdfinance.PublicMarketQuote, xauErr error, fx jdfinance.PublicMarketQuote, fxErr error, dxy jdfinance.PublicMarketQuote, dxyErr error, td jdfinance.PublicMarketQuote, tdErr error) *market.HAGoldReference {
	ref := &market.HAGoldReference{}
	used := false
	var xauPrice, fxPrice float64
	if xauErr == nil && xau.Price > 0 {
		xauPrice = xau.Price
		ref.XAUUSDTPrice = floatPtr(xau.Price)
		ref.XAUUSDTChangePct = floatPtr(xau.ChangePct)
		used = true
	}
	if fxErr == nil && fx.Price > 4 && fx.Price < 10 {
		fxPrice = fx.Price
		ref.ImpliedUSDCNY = floatPtr(fx.Price)
		used = true
	}
	if xauPrice > 0 && fxPrice > 0 && price > 0 {
		cny := xauPrice * fxPrice / goldTroyOunceGrams
		if cny > 0 && !math.IsNaN(cny) && !math.IsInf(cny, 0) {
			ref.XAUCnyPerGram = floatPtr(cny)
			ref.SpreadVsXauCny = floatPtr(price - cny)
			ref.SpreadVsXauPct = floatPtr((price/cny - 1) * 100)
		}
	}
	if tdErr == nil && td.Price > 0 {
		ref.GoldTDPrice = floatPtr(td.Price)
		ref.GoldTDChangePct = floatPtr(td.ChangePct)
		if price > 0 {
			ref.SpreadVsTd = floatPtr(price - td.Price)
			ref.SpreadVsTdPct = floatPtr((price/td.Price - 1) * 100)
		}
		used = true
	}
	if dxyErr == nil && dxy.Price > 0 {
		ref.DXYPrice = floatPtr(dxy.Price)
		ref.DXYChangePct = floatPtr(dxy.ChangePct)
		used = true
	}
	if !used {
		return nil
	}
	return ref
}

func buildStandaloneBars(interval string, live float64, intraday, daily []jdfinance.PricePoint, nowMs, liveAtMs int64) ([]market.Candle, string, []market.Candle) {
	intraPts := chartPointsFromPricePoints(intraday)
	dailyPts := chartPointsFromPricePoints(daily)
	bigIv := market.BigInterval(interval)
	if interval == "1d" {
		bars := buildHACandles(dailyPts, market.IntervalSeconds("1d"), live, nowMs, 120)
		if len(bars) == 0 {
			bars = buildHACandles(intraPts, market.IntervalSeconds("1d"), live, nowMs, 120)
		}
		return bars, bigIv, nil
	}
	pts := intraPts
	if len(pts) < 2 {
		pts = dailyPts
	}
	// 用报价自身时间对齐实时柱，避免收盘后再按当前时间多出一根等价的空柱。
	bars := buildHACandles(pts, market.IntervalSeconds(interval), live, liveAtMs, 90)
	if bigIv == interval {
		return bars, bigIv, nil
	}
	bBig := pts
	if bigIv == "1d" && len(dailyPts) >= 2 {
		bBig = dailyPts
	}
	bigBars := buildHACandles(bBig, market.IntervalSeconds(bigIv), live, liveAtMs, 60)
	return bars, bigIv, bigBars
}

func chartPointsFromPricePoints(points []jdfinance.PricePoint) []haChartPoint {
	out := make([]haChartPoint, 0, len(points))
	for _, p := range points {
		if p.T > 0 && p.Price > 0 {
			out = append(out, haChartPoint{t: p.T * 1000, v: p.Price})
		}
	}
	return out
}

// quoteFromStandalone 用公开分时点计算当日高低点与近 30 分钟涨跌，供后台提醒使用。
func quoteFromStandalone(price jdfinance.PublicPrice, points []jdfinance.PricePoint, now time.Time) *JDMonitorQuote {
	atMs := price.TimeMs
	if atMs <= 0 {
		atMs = now.UnixMilli()
	}
	q := &JDMonitorQuote{Price: price.Price, PrevClose: price.PrevClose, AtMs: atMs}
	loc := time.FixedZone("CST", 8*3600)
	n := now.In(loc)
	dayStart := time.Date(n.Year(), n.Month(), n.Day(), 0, 0, 0, 0, loc).Unix()
	var lastT int64
	for _, pt := range points {
		if pt.T < dayStart || pt.Price <= 0 || math.IsNaN(pt.Price) {
			continue
		}
		q.TodayPoints++
		if q.TodayFirst <= 0 {
			q.TodayFirst = pt.Price
		}
		if q.TodayHigh <= 0 || pt.Price > q.TodayHigh {
			q.TodayHigh = pt.Price
		}
		if q.TodayLow <= 0 || pt.Price < q.TodayLow {
			q.TodayLow = pt.Price
			q.TodayLowAtMs = pt.T * 1000
		}
		if pt.T > lastT {
			lastT = pt.T
		}
	}
	if q.TodayPoints >= 2 && lastT > 0 {
		target := lastT - 30*60
		baseT := int64(0)
		base := 0.0
		for _, pt := range points {
			if pt.T < dayStart || pt.Price <= 0 || pt.T >= lastT {
				continue
			}
			if pt.T <= target {
				baseT, base = pt.T, pt.Price
			}
		}
		if base <= 0 {
			base = q.TodayFirst
			for _, pt := range points {
				if pt.T >= dayStart && pt.Price > 0 {
					baseT = pt.T
					break
				}
			}
		}
		if base > 0 && baseT > 0 && lastT > baseT {
			q.RecentWindowMn = int((lastT - baseT) / 60)
			if q.RecentWindowMn < 1 {
				q.RecentWindowMn = 1
			}
			q.RecentChgPct = (q.Price/base - 1) * 100
		}
	}
	return q
}

// mergeGoldJDSource 合并真实账户数据与公开行情点位；无凭证时也能独立完成平台维度分析。
func mergeGoldJDSource(account, publicSrc *market.QuantJDInput, live float64, manualHoldings, manualCost *float64) *market.QuantJDInput {
	var out *market.QuantJDInput
	if account != nil {
		cp := *account
		cp.Points = append([]market.JDPricePoint(nil), account.Points...)
		cp.Trades = append([]market.JDTrade(nil), account.Trades...)
		out = &cp
	} else if publicSrc != nil && len(publicSrc.Points) > 0 {
		cp := *publicSrc
		cp.Points = append([]market.JDPricePoint(nil), publicSrc.Points...)
		out = &cp
	} else if manualHoldings != nil || manualCost != nil {
		out = &market.QuantJDInput{Source: "积存金公开行情"}
	}
	if out == nil {
		return nil
	}
	if out.Source == "" {
		out.Source = "积存金公开行情"
	}
	if out.LivePrice <= 0 {
		out.LivePrice = live
	}
	if publicSrc != nil && len(publicSrc.Points) > 0 {
		seen := make(map[int64]struct{}, len(out.Points)+len(publicSrc.Points))
		for _, p := range out.Points {
			seen[p.T] = struct{}{}
		}
		for _, p := range publicSrc.Points {
			if _, ok := seen[p.T]; ok {
				continue
			}
			seen[p.T] = struct{}{}
			out.Points = append(out.Points, p)
		}
	}
	if out.HoldingsGram <= 0 && manualHoldings != nil {
		out.HoldingsGram = *manualHoldings
	}
	if out.CostPrice <= 0 && manualCost != nil {
		out.CostPrice = *manualCost
	}
	return out
}

func applyGoldPositionToInput(in *market.HAGoldInput, jd *market.QuantJDInput, manualHoldings, manualCost *float64) {
	if in == nil {
		return
	}
	if jd != nil && jd.HoldingsGram > 0 {
		in.HoldingsGrams = floatPtr(jd.HoldingsGram)
	} else if manualHoldings != nil && *manualHoldings > 0 {
		in.HoldingsGrams = floatPtr(*manualHoldings)
	} else {
		in.HoldingsGrams = nil
	}
	if jd != nil && jd.CostPrice > 0 {
		in.CostPrice = floatPtr(jd.CostPrice)
	} else if manualCost != nil && *manualCost > 0 {
		in.CostPrice = floatPtr(*manualCost)
	} else {
		in.CostPrice = nil
	}
}

func floatPtr(v float64) *float64 {
	if math.IsNaN(v) || math.IsInf(v, 0) {
		return nil
	}
	return &v
}

func positiveOrNil(p *float64) *float64 {
	if p == nil || math.IsNaN(*p) || math.IsInf(*p, 0) || *p <= 0 {
		return nil
	}
	v := *p
	return &v
}
