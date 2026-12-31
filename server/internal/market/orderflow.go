package market

import (
	"context"
	"fmt"
	"math"
	"net/url"
	"sort"
	"strings"
	"sync"
	"time"
)

// FlowPoint 持仓量/主动买卖比历史点。
type FlowPoint struct {
	TimeMs int64   `json:"time_ms"`
	Value  float64 `json:"value"`
}

// FuturesFlow 数字资产市场 U 本位永续衍生品结构快照。
type FuturesFlow struct {
	Symbol            string      `json:"symbol"`
	Period            string      `json:"period"`
	OI                *float64    `json:"oi"`
	OIChangePct       *float64    `json:"oi_change_pct"`
	OITimeMs          *int64      `json:"oi_time_ms"`
	TakerRatio        *float64    `json:"taker_ratio"`
	BuyVol            *float64    `json:"buy_vol"`
	SellVol           *float64    `json:"sell_vol"`
	TakerTimeMs       *int64      `json:"taker_time_ms"`
	AccountRatio      *float64    `json:"account_ratio"`
	LongFraction      *float64    `json:"long_fraction"`
	ShortFraction     *float64    `json:"short_fraction"`
	AccountTimeMs     *int64      `json:"account_time_ms"`
	FundingRate       *float64    `json:"last_funding_rate"`
	FundingTimeMs     *int64      `json:"funding_time_ms"`
	NextFundingTimeMs *int64      `json:"next_funding_time_ms"`
	OIHistory         []FlowPoint `json:"oi_history"`
	TakerHistory      []FlowPoint `json:"taker_history"`
	Missing           []string    `json:"missing,omitempty"`
}

// OptionWall 单个方向的期权 OI 峰（最多 3 档）。
type OptionWall struct {
	Strike float64  `json:"strike"`
	OI     float64  `json:"oi"`
	OIUSD  *float64 `json:"oi_usd,omitempty"`
}

// OptionsProfile 单个到期日的线性期权结构（不含交易方向推断）。
type OptionsProfile struct {
	Expiry          string       `json:"expiry"`
	ExpiryMs        int64        `json:"expiry_ms"`
	HoursToExpiry   float64      `json:"hours_to_expiry"`
	PCR             *float64     `json:"pcr_oi"`
	MaxPain         *float64     `json:"max_pain"`
	ATMStrike       *float64     `json:"atm_strike"`
	ATMIV           *float64     `json:"atm_iv"`
	RR25            *float64     `json:"rr25"`
	CallWall        *float64     `json:"call_wall"`
	PutWall         *float64     `json:"put_wall"`
	CallOI          *float64     `json:"call_oi"`
	PutOI           *float64     `json:"put_oi"`
	GammaPeakStrike *float64     `json:"gamma_peak_strike"`
	CallWalls       []OptionWall `json:"call_walls"`
	PutWalls        []OptionWall `json:"put_walls"`
	Missing         []string     `json:"missing,omitempty"`
}

// OptionsData 标对应的数字资产市场期权概览。
type OptionsData struct {
	Underlying string           `json:"underlying"`
	IndexPrice *float64         `json:"index_price"`
	Expiries   []OptionsProfile `json:"expiries"`
	Missing    []string         `json:"missing,omitempty"`
}

// OrderflowResult 订单流/期权合并结果。
type OrderflowResult struct {
	Symbol       string      `json:"symbol"`
	Period       string      `json:"period"`
	ObservedAtMs int64       `json:"observed_at_ms"`
	Futures      FuturesFlow `json:"futures"`
	Options      OptionsData `json:"options"`
	Text         string      `json:"text"`
	Warnings     []string    `json:"warnings,omitempty"`
}

type flowCacheEntry struct {
	expires time.Time
	data    OrderflowResult
}

type wingPoint struct {
	delta float64
	iv    float64
}

var optionsUnderlyings = map[string]string{
	"BTCUSDT": "BTC", "ETHUSDT": "ETH", "BNBUSDT": "BNB", "SOLUSDT": "SOL",
	"XRPUSDT": "XRP", "DOGEUSDT": "DOGE", "XAUUSDT": "XAU", "XAGUSDT": "XAG",
}

var futuresPeriods = map[string]bool{
	"5m": true, "15m": true, "30m": true, "1h": true, "2h": true,
	"4h": true, "6h": true, "12h": true, "1d": true,
}

func flowPeriod(interval string) string {
	if futuresPeriods[interval] {
		return interval
	}
	return "15m"
}

// GetOrderflow 读取数字资产公开衍生品数据；带 60 秒缓存，部分数据缺失降级为 warnings。
func (s *Service) GetOrderflow(ctx context.Context, symbol, interval string) OrderflowResult {
	period := flowPeriod(interval)
	key := symbol + "|" + period
	now := time.Now()
	s.mu.Lock()
	if e, ok := s.flowCache[key]; ok && now.Before(e.expires) {
		data := e.data
		s.mu.Unlock()
		return data
	}
	s.mu.Unlock()

	observed := time.Now().UnixMilli()
	res := OrderflowResult{
		Symbol:       symbol,
		Period:       period,
		ObservedAtMs: observed,
		Futures:      s.fetchFutures(ctx, symbol, period),
		Options:      OptionsData{Expiries: []OptionsProfile{}},
	}
	opt, warnings := s.fetchOptions(ctx, symbol, observed)
	res.Options = opt
	res.Warnings = append(res.Warnings, warnings...)
	res.Text = buildFlowText(res)

	s.mu.Lock()
	if len(s.flowCache) > 100 {
		for k, e := range s.flowCache {
			if now.After(e.expires) {
				delete(s.flowCache, k)
			}
		}
	}
	s.flowCache[key] = flowCacheEntry{expires: now.Add(60 * time.Second), data: res}
	s.mu.Unlock()
	return res
}

func (s *Service) fetchFutures(ctx context.Context, symbol, period string) FuturesFlow {
	flow := FuturesFlow{Symbol: symbol, Period: period}
	var (
		wg                                sync.WaitGroup
		oiRaw, takerRaw, acctRaw, premRaw any
		oiErr, takerErr, acctErr, premErr error
	)
	limit := "4"
	wg.Add(4)
	go func() {
		defer wg.Done()
		q := url.Values{"symbol": {symbol}, "period": {period}, "limit": {limit}}
		oiRaw, oiErr = s.getJSONAny(ctx, s.fapiBase, "/futures/data/openInterestHist", q)
	}()
	go func() {
		defer wg.Done()
		q := url.Values{"symbol": {symbol}, "period": {period}, "limit": {limit}}
		takerRaw, takerErr = s.getJSONAny(ctx, s.fapiBase, "/futures/data/takerlongshortRatio", q)
	}()
	go func() {
		defer wg.Done()
		q := url.Values{"symbol": {symbol}, "period": {period}, "limit": {limit}}
		acctRaw, acctErr = s.getJSONAny(ctx, s.fapiBase, "/futures/data/globalLongShortAccountRatio", q)
	}()
	go func() {
		defer wg.Done()
		q := url.Values{"symbol": {symbol}}
		premRaw, premErr = s.getJSONAny(ctx, s.fapiBase, "/fapi/v1/premiumIndex", q)
	}()
	wg.Wait()

	// 持仓量历史
	if oiErr == nil {
		type item struct {
			ts  int64
			val float64
		}
		items := make([]item, 0, 4)
		for _, row := range arrVal(oiRaw) {
			m := mapVal(row)
			if m == nil {
				continue
			}
			ts := int64Val(m["timestamp"])
			v := numPtr(m["sumOpenInterest"])
			if v == nil {
				v = numPtr(m["openInterest"])
			}
			if ts > 0 && v != nil {
				items = append(items, item{ts: ts, val: *v})
			}
		}
		sort.Slice(items, func(i, j int) bool { return items[i].ts < items[j].ts })
		for _, it := range items {
			flow.OIHistory = append(flow.OIHistory, FlowPoint{TimeMs: it.ts, Value: it.val})
		}
		if len(items) > 0 {
			last := items[len(items)-1]
			flow.OI = &last.val
			ts := last.ts
			flow.OITimeMs = &ts
			if len(items) > 1 && items[0].val > 0 {
				chg := (last.val/items[0].val - 1) * 100
				flow.OIChangePct = &chg
			}
		}
	}
	// 主动买卖比
	if takerErr == nil {
		type item struct {
			ts        int64
			ratio     float64
			buy, sell *float64
		}
		items := make([]item, 0, 4)
		for _, row := range arrVal(takerRaw) {
			m := mapVal(row)
			if m == nil {
				continue
			}
			ts := int64Val(m["timestamp"])
			ratio := numPtr(m["buySellRatio"])
			if ts > 0 && ratio != nil {
				items = append(items, item{ts: ts, ratio: *ratio, buy: numPtr(m["buyVol"]), sell: numPtr(m["sellVol"])})
			}
		}
		sort.Slice(items, func(i, j int) bool { return items[i].ts < items[j].ts })
		for _, it := range items {
			flow.TakerHistory = append(flow.TakerHistory, FlowPoint{TimeMs: it.ts, Value: it.ratio})
		}
		if len(items) > 0 {
			last := items[len(items)-1]
			r := last.ratio
			flow.TakerRatio = &r
			flow.BuyVol = last.buy
			flow.SellVol = last.sell
			ts := last.ts
			flow.TakerTimeMs = &ts
		}
	}
	// 全市场账户多空比
	if acctErr == nil {
		type item struct {
			ts      int64
			ratio   float64
			long, s *float64
		}
		items := make([]item, 0, 4)
		for _, row := range arrVal(acctRaw) {
			m := mapVal(row)
			if m == nil {
				continue
			}
			ts := int64Val(m["timestamp"])
			ratio := numPtr(m["longShortRatio"])
			if ts > 0 && ratio != nil {
				items = append(items, item{
					ts: ts, ratio: *ratio,
					long: numPtr(m["longAccount"]), s: numPtr(m["shortAccount"]),
				})
			}
		}
		sort.Slice(items, func(i, j int) bool { return items[i].ts < items[j].ts })
		if len(items) > 0 {
			last := items[len(items)-1]
			r := last.ratio
			flow.AccountRatio = &r
			flow.LongFraction = last.long
			flow.ShortFraction = last.s
			ts := last.ts
			flow.AccountTimeMs = &ts
		}
	}
	// 资金费率
	if premErr == nil {
		if m := mapVal(premRaw); m != nil {
			flow.FundingRate = numPtr(m["lastFundingRate"])
			flow.FundingTimeMs = int64Ptr(m["time"])
			flow.NextFundingTimeMs = int64Ptr(m["nextFundingTime"])
		}
	}
	for _, k := range []string{"oi", "oi_change_pct", "taker_ratio", "account_ratio", "oi_time_ms", "taker_time_ms", "account_time_ms", "last_funding_rate", "funding_time_ms"} {
		if flowFieldNil(flow, k) {
			flow.Missing = append(flow.Missing, k)
		}
	}
	return flow
}

func flowFieldNil(f FuturesFlow, key string) bool {
	switch key {
	case "oi":
		return f.OI == nil
	case "oi_change_pct":
		return f.OIChangePct == nil
	case "taker_ratio":
		return f.TakerRatio == nil
	case "account_ratio":
		return f.AccountRatio == nil
	case "oi_time_ms":
		return f.OITimeMs == nil
	case "taker_time_ms":
		return f.TakerTimeMs == nil
	case "account_time_ms":
		return f.AccountTimeMs == nil
	case "last_funding_rate":
		return f.FundingRate == nil
	case "funding_time_ms":
		return f.FundingTimeMs == nil
	}
	return true
}

type optionContract struct {
	strike float64
	side   string
	oi     *float64
	oiUSD  *float64
	iv     *float64
	delta  *float64
	gamma  *float64
}

func (s *Service) getOptionsInfo(ctx context.Context) (any, error) {
	now := time.Now()
	s.mu.Lock()
	if !s.optionsInfo.expires.IsZero() && now.Before(s.optionsInfo.expires) {
		v := s.optionsInfo.data
		s.mu.Unlock()
		return v, nil
	}
	s.mu.Unlock()
	v, err := s.getJSONAny(ctx, s.eapiBase, "/eapi/v1/exchangeInfo", nil)
	if err != nil {
		return nil, err
	}
	s.mu.Lock()
	s.optionsInfo = cacheAny{expires: now.Add(time.Hour), data: v}
	s.mu.Unlock()
	return v, nil
}

func (s *Service) fetchOptions(ctx context.Context, symbol string, nowMs int64) (OptionsData, []string) {
	out := OptionsData{Expiries: []OptionsProfile{}}
	prefix, ok := optionsUnderlyings[symbol]
	if !ok {
		out.Missing = []string{"options.unmapped"}
		return out, nil
	}
	out.Underlying = prefix
	info, err := s.getOptionsInfo(ctx)
	if err != nil {
		return out, []string{"币安期权基础信息获取失败：" + err.Error()}
	}

	type expiryItem struct {
		expiry string
		ms     int64
	}
	expMap := map[string]int64{}
	if infoMap := mapVal(info); infoMap != nil {
		for _, row := range arrVal(infoMap["optionSymbols"]) {
			m := mapVal(row)
			if m == nil {
				continue
			}
			sym := strVal(m["symbol"])
			parts := strings.Split(sym, "-")
			if len(parts) != 4 || parts[0] != prefix || len(parts[1]) != 6 {
				continue
			}
			end := int64Val(m["expiryDate"])
			if end == 0 {
				if t, err := time.Parse("060102", parts[1]); err == nil {
					end = t.Add(8 * time.Hour).UnixMilli()
				}
			}
			if end > nowMs {
				expMap[parts[1]] = end
			}
		}
	}
	exps := make([]expiryItem, 0, len(expMap))
	for k, v := range expMap {
		exps = append(exps, expiryItem{expiry: k, ms: v})
	}
	sort.Slice(exps, func(i, j int) bool { return exps[i].ms < exps[j].ms })
	if len(exps) > 3 {
		exps = exps[:3]
	}
	if len(exps) == 0 {
		out.Missing = []string{"options.expiries"}
		return out, nil
	}

	var (
		wg       sync.WaitGroup
		markRaw  any
		markErr  error
		indexRaw any
		indexErr error
		oiRaws   = make([]any, len(exps))
		oiErrs   = make([]error, len(exps))
	)
	wg.Add(2 + len(exps))
	go func() {
		defer wg.Done()
		// 数字资产市场 /eapi/v1/mark 必须携带 symbol 或 underlying，否则返回参数错误；
		// 这里按标的整体拉取，避免逐个合约请求。
		q := url.Values{"underlying": {prefix + "USDT"}}
		markRaw, markErr = s.getJSONAny(ctx, s.eapiBase, "/eapi/v1/mark", q)
	}()
	go func() {
		defer wg.Done()
		q := url.Values{"underlying": {prefix + "USDT"}}
		indexRaw, indexErr = s.getJSONAny(ctx, s.eapiBase, "/eapi/v1/index", q)
	}()
	for i := range exps {
		i := i
		go func() {
			defer wg.Done()
			q := url.Values{"underlyingAsset": {prefix}, "expiration": {exps[i].expiry}}
			oiRaws[i], oiErrs[i] = s.getJSONAny(ctx, s.eapiBase, "/eapi/v1/openInterest", q)
		}()
	}
	wg.Wait()

	var warnings []string
	if indexErr == nil {
		if m := mapVal(indexRaw); m != nil {
			out.IndexPrice = numPtr(m["indexPrice"])
		}
	}
	if markErr != nil {
		warnings = append(warnings, "币安期权标记行情获取失败")
	}
	if indexErr != nil {
		warnings = append(warnings, "币安期权指数价获取失败")
	}

	for i, exp := range exps {
		if oiErrs[i] != nil {
			warnings = append(warnings, fmt.Sprintf("期权 %s 持仓量获取失败", exp.expiry))
		}
		profile := buildOptionProfile(prefix, exp.expiry, exp.ms, nowMs, out.IndexPrice, oiRaws[i], markRaw)
		out.Expiries = append(out.Expiries, profile)
	}
	return out, warnings
}

func buildOptionProfile(prefix, expiry string, endMs, nowMs int64, indexPrice *float64, oiRaw, markRaw any) OptionsProfile {
	profile := OptionsProfile{Expiry: expiry, ExpiryMs: endMs, HoursToExpiry: float64(endMs-nowMs) / 3600000}
	contracts := map[string]*optionContract{}
	load := func(rows []any, isMark bool) {
		for _, row := range rows {
			m := mapVal(row)
			if m == nil {
				continue
			}
			sym := strVal(m["symbol"])
			parts := strings.Split(sym, "-")
			if len(parts) != 4 || parts[0] != prefix || parts[1] != expiry {
				continue
			}
			if parts[3] != "C" && parts[3] != "P" {
				continue
			}
			strike := floatOr0(parts[2])
			if strike <= 0 {
				continue
			}
			c := contracts[sym]
			if c == nil {
				c = &optionContract{strike: strike, side: parts[3]}
				contracts[sym] = c
			}
			if isMark {
				if v := numPtr(m["markIV"]); v != nil {
					c.iv = v
				}
				if v := numPtr(m["delta"]); v != nil {
					c.delta = v
				}
				if v := numPtr(m["gamma"]); v != nil {
					c.gamma = v
				}
			} else {
				oi := numPtr(m["sumOpenInterest"])
				if oi == nil {
					oi = numPtr(m["openInterest"])
				}
				if oi != nil && *oi >= 0 {
					c.oi = oi
				}
				if v := numPtr(m["sumOpenInterestUsd"]); v != nil && *v >= 0 {
					c.oiUSD = v
				}
			}
		}
	}
	load(arrVal(oiRaw), false)
	load(arrVal(markRaw), true)

	callOI := map[float64]float64{}
	putOI := map[float64]float64{}
	callWallsRaw := make([]OptionWall, 0)
	putWallsRaw := make([]OptionWall, 0)
	ivs := map[float64]map[string]float64{}
	callWings := make([]wingPoint, 0)
	putWings := make([]wingPoint, 0)
	gammaByStrike := map[float64]float64{}

	strikesSet := map[float64]bool{}
	for _, c := range contracts {
		strikesSet[c.strike] = true
		if c.iv != nil && *c.iv > 0 {
			if ivs[c.strike] == nil {
				ivs[c.strike] = map[string]float64{}
			}
			ivs[c.strike][c.side] = *c.iv
			if c.delta != nil {
				d := *c.delta
				if c.side == "P" {
					d = -d
				}
				if d >= 0 && d <= 1 {
					if c.side == "C" {
						callWings = append(callWings, wingPoint{d, *c.iv})
					} else {
						putWings = append(putWings, wingPoint{d, *c.iv})
					}
				}
			}
		}
		if c.oi != nil {
			if c.side == "C" {
				callOI[c.strike] += *c.oi
				callWallsRaw = append(callWallsRaw, OptionWall{Strike: c.strike, OI: *c.oi, OIUSD: c.oiUSD})
			} else {
				putOI[c.strike] += *c.oi
				putWallsRaw = append(putWallsRaw, OptionWall{Strike: c.strike, OI: *c.oi, OIUSD: c.oiUSD})
			}
			if c.oi != nil && *c.oi > 0 && c.gamma != nil {
				gammaByStrike[c.strike] += *c.oi * *c.gamma
			}
		}
	}
	wallSort := func(items []OptionWall) []OptionWall {
		sort.Slice(items, func(i, j int) bool {
			if items[i].OI == items[j].OI {
				return items[i].Strike < items[j].Strike
			}
			return items[i].OI > items[j].OI
		})
		if len(items) > 3 {
			items = items[:3]
		}
		return items
	}
	callWalls := wallSort(callWallsRaw)
	putWalls := wallSort(putWallsRaw)
	profile.CallWalls = callWalls
	profile.PutWalls = putWalls
	if len(callWalls) > 0 {
		v := callWalls[0].Strike
		profile.CallWall = &v
	}
	if len(putWalls) > 0 {
		v := putWalls[0].Strike
		profile.PutWall = &v
	}
	if sum := sumMap(callOI); len(callOI) > 0 {
		profile.CallOI = &sum
	}
	if sum := sumMap(putOI); len(putOI) > 0 {
		profile.PutOI = &sum
	}
	if profile.CallOI != nil && profile.PutOI != nil && *profile.CallOI > 0 {
		pcr := *profile.PutOI / *profile.CallOI
		profile.PCR = &pcr
	}
	if len(callOI) > 0 && len(putOI) > 0 {
		profile.MaxPain = computeMaxPain(callOI, putOI)
	}
	if indexPrice != nil && *indexPrice > 0 && len(strikesSet) > 0 {
		strikes := make([]float64, 0, len(strikesSet))
		for k := range strikesSet {
			strikes = append(strikes, k)
		}
		sort.Float64s(strikes)
		nearest := strikes[0]
		for _, k := range strikes[1:] {
			if math.Abs(k-*indexPrice) < math.Abs(nearest-*indexPrice) {
				nearest = k
			}
		}
		if ivMap := ivs[nearest]; len(ivMap) == 2 {
			profile.ATMStrike = &nearest
			avg := (ivMap["C"] + ivMap["P"]) / 2
			profile.ATMIV = &avg
		}
	}
	call25 := interpolateIV25(callWings)
	put25 := interpolateIV25(putWings)
	if call25 != nil && put25 != nil {
		rr := *call25 - *put25
		profile.RR25 = &rr
	}
	if len(gammaByStrike) > 0 {
		bestK := 0.0
		bestV := -1.0
		for k, v := range gammaByStrike {
			if v > bestV || (v == bestV && k < bestK) {
				bestK, bestV = k, v
			}
		}
		if bestV > 0 {
			profile.GammaPeakStrike = &bestK
		}
	}
	for _, k := range []string{"call_oi", "put_oi", "atm_iv", "rr25", "gamma_peak_strike", "pcr_oi"} {
		if optionFieldNil(profile, k) {
			profile.Missing = append(profile.Missing, k)
		}
	}
	return profile
}

func optionFieldNil(p OptionsProfile, key string) bool {
	switch key {
	case "call_oi":
		return p.CallOI == nil
	case "put_oi":
		return p.PutOI == nil
	case "atm_iv":
		return p.ATMIV == nil
	case "rr25":
		return p.RR25 == nil
	case "gamma_peak_strike":
		return p.GammaPeakStrike == nil
	case "pcr_oi":
		return p.PCR == nil
	}
	return true
}

func sumMap(m map[float64]float64) float64 {
	sum := 0.0
	for _, v := range m {
		sum += v
	}
	return sum
}

// computeMaxPain 到期总内在价值最小的行权价（平局取低）。
func computeMaxPain(callOI, putOI map[float64]float64) *float64 {
	if len(callOI) == 0 && len(putOI) == 0 {
		return nil
	}
	set := map[float64]bool{}
	for k := range callOI {
		set[k] = true
	}
	for k := range putOI {
		set[k] = true
	}
	strikes := make([]float64, 0, len(set))
	for k := range set {
		strikes = append(strikes, k)
	}
	sort.Float64s(strikes)
	if len(strikes) == 0 {
		return nil
	}
	slope := 0.0
	for _, v := range putOI {
		slope -= v
	}
	for _, k := range strikes {
		slope += callOI[k] + putOI[k]
		if slope >= 0 {
			v := k
			return &v
		}
	}
	v := strikes[len(strikes)-1]
	return &v
}

func interpolateIV25(points []wingPoint) *float64 {
	if len(points) == 0 {
		return nil
	}
	sort.Slice(points, func(i, j int) bool { return points[i].delta < points[j].delta })
	var prev *wingPoint
	for i := range points {
		p := &points[i]
		if math.Abs(p.delta-0.25) < 1e-9 {
			v := p.iv
			return &v
		}
		if p.delta > 0.25 {
			if prev != nil {
				v := prev.iv + (p.iv-prev.iv)*(0.25-prev.delta)/(p.delta-prev.delta)
				return &v
			}
			return nil
		}
		prev = p
	}
	return nil
}

func buildFlowText(res OrderflowResult) string {
	parts := make([]string, 0, 8)
	f := res.Futures
	if f.OIChangePct != nil {
		parts = append(parts, fmt.Sprintf("持仓量近%d个样本 %+.1f%%", len(f.OIHistory), *f.OIChangePct))
	}
	if f.TakerRatio != nil {
		ratios := make([]string, 0, len(f.TakerHistory))
		for _, p := range f.TakerHistory {
			ratios = append(ratios, fmt.Sprintf("%.2f", p.Value))
		}
		parts = append(parts, "主动买卖比 "+strings.Join(ratios, "→"))
	}
	if f.AccountRatio != nil {
		parts = append(parts, fmt.Sprintf("全市场账户多空比 %.2f", *f.AccountRatio))
	}
	if f.FundingRate != nil {
		parts = append(parts, fmt.Sprintf("最近资金费率 %+.4f%%", *f.FundingRate*100))
	}
	if len(parts) > 0 {
		parts = append([]string{fmt.Sprintf("币安永续 %s %s", f.Symbol, f.Period)}, parts...)
	}
	for _, term := range res.Options.Expiries {
		items := make([]string, 0, 6)
		add := func(label string, v *float64, format string) {
			if v != nil {
				items = append(items, label+" "+fmt.Sprintf(format, *v))
			}
		}
		add("看涨OI峰", term.CallWall, "%.6g")
		add("看跌OI峰", term.PutWall, "%.6g")
		add("MaxPain", term.MaxPain, "%.6g")
		add("持仓PCR", term.PCR, "%.2f")
		if term.ATMIV != nil {
			items = append(items, fmt.Sprintf("ATM IV %.1f%%", *term.ATMIV*100))
		}
		if term.RR25 != nil {
			items = append(items, fmt.Sprintf("RR25(看涨减看跌) %+.1f%%", *term.RR25*100))
		}
		add("无方向Gamma×OI峰", term.GammaPeakStrike, "%.6g")
		if len(items) > 0 {
			parts = append(parts, fmt.Sprintf("%s期权 %s到期(余%.1f小时) %s",
				res.Options.Underlying, term.Expiry, term.HoursToExpiry, strings.Join(items, "、")))
		}
	}
	return strings.Join(parts, "；")
}
