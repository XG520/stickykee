package market

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"sync"
	"time"
)

// 积存金量化决策引擎：确定性计算，无 AI 参与，全部中间量随结果返回，可追溯可复现。
// 指标口径与 indicators.go 完全一致（Wilder ATR14、SMA 种子 EMA、30 根回归周期、40 根支撑阻力）。
// 方法论参考公开「自进化交易」框架的通用做法：多目标回测评估（Sharpe/回撤/胜率/交易数）、
// ATR 移动止损、波动率目标仓位、固定参数不做寻优、样本外验证；不引入任何自动下单能力。

const (
	quantOzToGram   = 31.1034768
	quantRF         = 0.015  // 无风险利率假设
	quantCostRT     = 0.0015 // 积存金往返摩擦（点差+申赎成本）假设
	quantVolTarget  = 0.10   // 年化波动目标
	quantGoldCacheT = 6 * time.Hour
)

// QuantScoreItem 透明打分项。
type QuantScoreItem struct {
	Name   string `json:"name"`
	Pass   bool   `json:"pass"`
	Detail string `json:"detail"`
}

// QuantDecision 可执行决策（价位单位：元/克）。
type QuantDecision struct {
	Action          string     `json:"action"`
	Score           int        `json:"score"`
	ScoreMax        int        `json:"score_max"`
	PositionCapPct  float64    `json:"position_cap_pct"`
	NewPositionPct  float64    `json:"new_position_pct"`
	BuyZone         [2]float64 `json:"buy_zone"`
	ConfirmRule     string     `json:"confirm_rule"`
	AddTrigger      float64    `json:"add_trigger"`
	BreakoutTrigger float64    `json:"breakout_trigger"`
	StopLoss        float64    `json:"stop_loss"`
	TakeProfit1     float64    `json:"take_profit_1"`
	TakeProfit2     float64    `json:"take_profit_2"`
	TakeProfit3     float64    `json:"take_profit_3"`
	HolderRule      string     `json:"holder_rule"`
	PositionFormula string     `json:"position_formula"`
	StopFormula     string     `json:"stop_formula"`
}

// QuantBacktest 单段回测结果。
type QuantBacktest struct {
	Start         string  `json:"start"`
	End           string  `json:"end"`
	Bars          int     `json:"bars"`
	TotalRetPct   float64 `json:"total_ret_pct"`
	CAGRPct       float64 `json:"cagr_pct"`
	MaxDDPct      float64 `json:"max_dd_pct"`
	Sharpe        float64 `json:"sharpe"`
	Trades        int     `json:"trades"`
	WinRatePct    float64 `json:"win_rate_pct"`
	BuyHoldRetPct float64 `json:"buyhold_ret_pct"`
	BuyHoldDDPct  float64 `json:"buyhold_dd_pct"`
}

// QuantCorrWindow 一个窗口的相关性。
type QuantCorrWindow struct {
	Window   int     `json:"window"`
	N        int     `json:"n"`
	Pearson  float64 `json:"pearson"`
	Spearman float64 `json:"spearman"`
}

// QuantBTC 币安风险偏好快照。
type QuantBTC struct {
	LastClose     float64 `json:"last_close"`
	Cycle         string  `json:"cycle"`
	RSI14         float64 `json:"rsi14"`
	Ret7dPct      float64 `json:"ret_7d_pct"`
	Ret30dPct     float64 `json:"ret_30d_pct"`
	DDFromHighPct float64 `json:"dd_from_high_pct"`
	TakerBuy7d    float64 `json:"taker_buy_ratio_7d"`
	TakerBuy30d   float64 `json:"taker_buy_ratio_30d"`
	Vol7dVs30d    float64 `json:"vol_7d_vs_30d"`
	Vol20AnnPct   float64 `json:"vol_20_ann_pct"`
}

// QuantResult 量化决策完整输出。
type QuantResult struct {
	AsOfMs         int64             `json:"as_of_ms"`
	Symbol         string            `json:"symbol"`
	GoldPrice      float64           `json:"gold_price"`
	GoldSeriesSrc  string            `json:"gold_series_source"`
	GoldBars       int               `json:"gold_bars"`
	PremiumCnyG    float64           `json:"premium_cny_per_g"`
	USDCNY         float64           `json:"usd_cny"`
	Indicators     Indicators        `json:"indicators"`
	EMA50          float64           `json:"ema50"`
	EMA200         float64           `json:"ema200"`
	RSI14          float64           `json:"rsi14"`
	MACDHist       float64           `json:"macd_hist"`
	BollUpper      float64           `json:"boll_upper"`
	BollMid        float64           `json:"boll_mid"`
	BollLower      float64           `json:"boll_lower"`
	Vol20AnnPct    float64           `json:"vol_20_ann_pct"`
	Vol60AnnPct    float64           `json:"vol_60_ann_pct"`
	Vol20Pctile1y  float64           `json:"vol_20_percentile_1y"`
	BTC            QuantBTC          `json:"btc"`
	Correlations   []QuantCorrWindow `json:"correlations"`
	Roll30Last     float64           `json:"roll30_last"`
	Roll30Min180   float64           `json:"roll30_min_180d"`
	Roll30Max180   float64           `json:"roll30_max_180d"`
	Beta90         float64           `json:"beta_gold_on_btc_90d"`
	Score          []QuantScoreItem  `json:"score_items"`
	Decision       QuantDecision     `json:"decision"`
	BacktestFull   QuantBacktest     `json:"backtest_full"`
	BacktestTrain  QuantBacktest     `json:"backtest_train70"`
	BacktestTest   QuantBacktest     `json:"backtest_test30"`
	BacktestParams map[string]string `json:"backtest_params"`
	Assumptions    []string          `json:"assumptions"`
	Risks          []string          `json:"risks"`
	Warnings       []string          `json:"warnings,omitempty"`
	Disclaimer     string            `json:"disclaimer"`
}

// ---------------- 黄金/汇率日线（新浪公开接口，6 小时缓存） ----------------

type goldDailyCache struct {
	mu      sync.Mutex
	expires time.Time
	xau     []Candle // T 为北京时间当日 0 点的 Unix 毫秒
	fx      []Candle
	fxLast  float64
}

var goldCache goldDailyCache

// getRaw 通用 HTTP GET（新浪接口需要 Referer），失败重试一次。
func (s *Service) getRaw(ctx context.Context, url string) (string, error) {
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		if err := ctx.Err(); err != nil {
			return "", err
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return "", err
		}
		req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
		req.Header.Set("Referer", "https://finance.sina.com.cn")
		resp, err := s.client.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		body, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
		resp.Body.Close()
		if err != nil {
			lastErr = err
			continue
		}
		if resp.StatusCode != http.StatusOK {
			lastErr = fmt.Errorf("上游返回 HTTP %d", resp.StatusCode)
			continue
		}
		return string(body), nil
	}
	return "", lastErr
}

func beijingToday() string {
	return time.Now().In(time.FixedZone("CST", 8*3600)).Format("2006-01-02")
}

func dateSec(date string) int64 {
	t, err := time.ParseInLocation("2006-01-02", date, time.FixedZone("CST", 8*3600))
	if err != nil {
		return 0
	}
	return t.Unix()
}

// quantBTCDaily 币安现货日线（data-api.binance.vision，含主动买盘额），10 分钟缓存。
// 不走 fapi：部分网络环境下合约接口不可达，现货公开数据接口更稳。
func (s *Service) quantBTCDaily(ctx context.Context) ([]Candle, error) {
	btcDailyCache.mu.Lock()
	defer btcDailyCache.mu.Unlock()
	if time.Now().Before(btcDailyCache.expires) && len(btcDailyCache.bars) > 0 {
		return btcDailyCache.bars, nil
	}
	base := envOr("SN_MARKET_SPOT_BASE", "https://data-api.binance.vision")
	params := url.Values{}
	params.Set("symbol", "BTCUSDT")
	params.Set("interval", "1d")
	params.Set("limit", "400")
	v, err := s.getJSONAny(ctx, base, "/api/v3/klines", params)
	if err != nil {
		return nil, err
	}
	arr := arrVal(v)
	raw := make([][]any, 0, len(arr))
	for _, row := range arr {
		if r := arrVal(row); len(r) >= 11 {
			raw = append(raw, r)
		}
	}
	bars, _ := decodeKlines(raw, 400, time.Now().UnixMilli())
	if len(bars) < 60 {
		return nil, fmt.Errorf("币安 BTC 日线不足（%d 根）", len(bars))
	}
	btcDailyCache.bars = bars
	btcDailyCache.expires = time.Now().Add(10 * time.Minute)
	return bars, nil
}

var btcDailyCache struct {
	mu      sync.Mutex
	expires time.Time
	bars    []Candle
}

// quantPAXGDaily 币安 PAXGUSDT（1:1 实物黄金背书代币）日线，作为伦敦金代理序列。
// 新浪黄金接口不可达时的回退源；与 XAU 存在 <1% 基差，水平差由实时溢价校准吸收。
func (s *Service) quantPAXGDaily(ctx context.Context) ([]Candle, error) {
	paxgDailyCache.mu.Lock()
	defer paxgDailyCache.mu.Unlock()
	if time.Now().Before(paxgDailyCache.expires) && len(paxgDailyCache.bars) > 0 {
		return paxgDailyCache.bars, nil
	}
	base := envOr("SN_MARKET_SPOT_BASE", "https://data-api.binance.vision")
	params := url.Values{}
	params.Set("symbol", "PAXGUSDT")
	params.Set("interval", "1d")
	params.Set("limit", "400")
	v, err := s.getJSONAny(ctx, base, "/api/v3/klines", params)
	if err != nil {
		return nil, err
	}
	arr := arrVal(v)
	raw := make([][]any, 0, len(arr))
	for _, row := range arr {
		if r := arrVal(row); len(r) >= 11 {
			raw = append(raw, r)
		}
	}
	bars, _ := decodeKlines(raw, 400, time.Now().UnixMilli())
	if len(bars) < 120 {
		return nil, fmt.Errorf("PAXG 日线不足（%d 根）", len(bars))
	}
	paxgDailyCache.bars = bars
	paxgDailyCache.expires = time.Now().Add(10 * time.Minute)
	return bars, nil
}

var paxgDailyCache struct {
	mu      sync.Mutex
	expires time.Time
	bars    []Candle
}

// fetchSinaDaily 拉取新浪 GlobalFuturesService 日线（伦敦金 XAU）。
func (s *Service) fetchSinaXAU(ctx context.Context) ([]Candle, error) {
	url := "https://stock2.finance.sina.com.cn/futures/api/jsonp.php/var%20_=/GlobalFuturesService.getGlobalFuturesDailyKLine?symbol=XAU"
	body, err := s.getRaw(ctx, url)
	if err != nil {
		return nil, err
	}
	s1 := strings.Index(body, "(")
	s2 := strings.LastIndex(body, ")")
	if s1 < 0 || s2 <= s1 {
		return nil, fmt.Errorf("新浪伦敦金响应格式异常")
	}
	var rows []map[string]any
	if err := json.Unmarshal([]byte(body[s1+1:s2]), &rows); err != nil {
		return nil, err
	}
	out := make([]Candle, 0, len(rows))
	for _, r := range rows {
		d := strVal(r["date"])
		o, _ := floatVal(r["open"])
		h, _ := floatVal(r["high"])
		l, _ := floatVal(r["low"])
		c, _ := floatVal(r["close"])
		if d == "" || c <= 0 {
			continue
		}
		out = append(out, Candle{T: dateSec(d), Open: o, High: h, Low: l, Close: c})
	}
	if len(out) < 60 {
		return nil, fmt.Errorf("新浪伦敦金历史不足（%d 根）", len(out))
	}
	return out, nil
}

// fetchSinaFX 拉取新浪外汇 USDCNY 日线（JSONP 内为竖线分隔文本）。
func (s *Service) fetchSinaFX(ctx context.Context) ([]Candle, error) {
	url := "https://vip.stock.finance.sina.com.cn/forex/api/jsonp.php/var%20_=/NewForexService.getDayKLine?symbol=USDCNY"
	body, err := s.getRaw(ctx, url)
	if err != nil {
		return nil, err
	}
	s1 := strings.Index(body, "(\"")
	s2 := strings.LastIndex(body, "\")")
	if s1 < 0 || s2 <= s1 {
		return nil, fmt.Errorf("新浪汇率响应格式异常")
	}
	seg := body[s1+2 : s2]
	out := make([]Candle, 0, 4000)
	for _, line := range strings.Split(seg, "|") {
		parts := strings.Split(strings.TrimSpace(line), ",")
		if len(parts) < 5 {
			continue
		}
		c := floatOr0(parts[4])
		if parts[0] == "" || c <= 0 {
			continue
		}
		out = append(out, Candle{T: dateSec(parts[0]), Close: c})
	}
	if len(out) < 60 {
		return nil, fmt.Errorf("新浪汇率历史不足（%d 根）", len(out))
	}
	return out, nil
}

func (s *Service) goldDaily(ctx context.Context) (xau, fx []Candle, err error) {
	goldCache.mu.Lock()
	defer goldCache.mu.Unlock()
	if time.Now().Before(goldCache.expires) && len(goldCache.xau) > 0 {
		return goldCache.xau, goldCache.fx, nil
	}
	xau, err = s.fetchSinaXAU(ctx)
	if err != nil {
		return nil, nil, err
	}
	fx, err = s.fetchSinaFX(ctx)
	if err != nil {
		return nil, nil, err
	}
	goldCache.xau, goldCache.fx = xau, fx
	goldCache.expires = time.Now().Add(quantGoldCacheT)
	return xau, fx, nil
}

// ---------------- 统计工具 ----------------

func logReturns(bars []Candle) []float64 {
	out := make([]float64, 0, len(bars))
	for i := 1; i < len(bars); i++ {
		if bars[i-1].Close > 0 && bars[i].Close > 0 {
			out = append(out, math.Log(bars[i].Close/bars[i-1].Close))
		}
	}
	return out
}

func stdSample(v []float64) float64 {
	n := len(v)
	if n < 2 {
		return 0
	}
	mean := 0.0
	for _, x := range v {
		mean += x
	}
	mean /= float64(n)
	ss := 0.0
	for _, x := range v {
		ss += (x - mean) * (x - mean)
	}
	return math.Sqrt(ss / float64(n-1))
}

func realizedVolAnn(bars []Candle, win int, ann float64) float64 {
	r := logReturns(bars)
	if len(r) > win {
		r = r[len(r)-win:]
	}
	return stdSample(r) * math.Sqrt(ann)
}

func pearson(x, y []float64) float64 {
	n := len(x)
	if n < 3 || n != len(y) {
		return 0
	}
	mx, my := 0.0, 0.0
	for i := range x {
		mx += x[i]
		my += y[i]
	}
	mx /= float64(n)
	my /= float64(n)
	var sxy, sxx, syy float64
	for i := range x {
		dx, dy := x[i]-mx, y[i]-my
		sxy += dx * dy
		sxx += dx * dx
		syy += dy * dy
	}
	if sxx <= 0 || syy <= 0 {
		return 0
	}
	return sxy / math.Sqrt(sxx*syy)
}

func ranks(v []float64) []float64 {
	idx := make([]int, len(v))
	for i := range idx {
		idx[i] = i
	}
	sort.SliceStable(idx, func(a, b int) bool { return v[idx[a]] < v[idx[b]] })
	out := make([]float64, len(v))
	for rank, i := range idx {
		out[i] = float64(rank + 1)
	}
	return out
}

func spearman(x, y []float64) float64 { return pearson(ranks(x), ranks(y)) }

// emaSeries 与 indicators.go EMA 同口径的完整序列（前 n 个 SMA 种子）。
func emaSeries(values []float64, n int) []float64 {
	out := make([]float64, len(values))
	if len(values) == 0 {
		return out
	}
	k := 2.0 / float64(n+1)
	seed, cnt := 0.0, 0
	var ema float64
	for i, v := range values {
		if i < n {
			seed += v
			cnt++
			ema = seed / float64(cnt)
		} else {
			ema = v*k + ema*(1-k)
		}
		out[i] = ema
	}
	return out
}

func rsi14(closes []float64) float64 {
	if len(closes) < 16 {
		return 50
	}
	period := 14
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
	for i := period + 1; i < len(closes); i++ {
		d := closes[i] - closes[i-1]
		up, dn := 0.0, 0.0
		if d > 0 {
			up = d
		} else {
			dn = -d
		}
		au = (au*(pf-1) + up) / pf
		ad = (ad*(pf-1) + dn) / pf
	}
	if ad == 0 {
		return 100
	}
	return 100 - 100/(1+au/ad)
}

func atrSeries(bars []Candle, period int) []float64 {
	out := make([]float64, len(bars))
	if len(bars) < 2 {
		return out
	}
	var atr float64
	var sum float64
	cnt := 0
	for i := 1; i < len(bars); i++ {
		pc := bars[i-1].Close
		tr := math.Max(bars[i].High-bars[i].Low,
			math.Max(math.Abs(bars[i].High-pc), math.Abs(bars[i].Low-pc)))
		if cnt < period {
			sum += tr
			cnt++
			atr = sum / float64(cnt)
		} else {
			atr = (atr*float64(period-1) + tr) / float64(period)
		}
		out[i] = atr
	}
	return out
}

// ---------------- 回测（固定参数，T+1 执行，无未来函数） ----------------

func quantRunBacktest(bars []Candle) QuantBacktest {
	res := QuantBacktest{Bars: len(bars)}
	if len(bars) < 80 {
		return res
	}
	closes := make([]float64, len(bars))
	for i, b := range bars {
		closes[i] = b.Close
	}
	e20 := emaSeries(closes, 20)
	e50 := emaSeries(closes, 50)
	atr := atrSeries(bars, 14)
	rets := logReturns(bars)
	vol20 := make([]float64, len(bars))
	for i := 21; i < len(bars); i++ {
		seg := rets[i-21 : i-1] // 截至前一日收盘的 20 个收益
		vol20[i] = stdSample(seg) * math.Sqrt(252)
	}
	res.Start = time.Unix(bars[0].T, 0).In(time.FixedZone("CST", 8*3600)).Format("2006-01-02")
	res.End = time.Unix(bars[len(bars)-1].T, 0).In(time.FixedZone("CST", 8*3600)).Format("2006-01-02")

	pos := false
	var entry, peak, weight float64
	equity := 1.0
	var eqCurve []float64
	trades, wins := 0, 0
	for i := 1; i < len(bars); i++ {
		prev := bars[i-1]
		row := bars[i]
		sigLong := prev.Close > e20[i-1] && e20[i-1] > e50[i-1]
		ret := row.Close/prev.Close - 1
		if pos {
			equity *= 1 + weight*ret
			if row.Close > peak {
				peak = row.Close
			}
			stop := math.Min(e20[i-1]-0.5*atr[i-1], peak-3*atr[i-1])
			if row.Close < stop || !sigLong {
				equity *= 1 - weight*quantCostRT/2
				trades++
				if row.Close > entry {
					wins++
				}
				pos = false
			}
		}
		if !pos && sigLong && vol20[i] > 0 {
			pos = true
			entry = row.Close
			peak = row.Close
			weight = math.Min(1.0, quantVolTarget/vol20[i])
			equity *= 1 - weight*quantCostRT/2
		}
		eqCurve = append(eqCurve, equity)
	}
	years := float64(bars[len(bars)-1].T-bars[0].T) / (365.25 * 86400)
	if years <= 0 {
		years = 1
	}
	res.TotalRetPct = (equity - 1) * 100
	res.CAGRPct = (math.Pow(equity, 1/years) - 1) * 100
	peakEq, maxDD := 0.0, 0.0
	for _, e := range eqCurve {
		if e > peakEq {
			peakEq = e
		}
		if dd := e/peakEq - 1; dd < maxDD {
			maxDD = dd
		}
	}
	res.MaxDDPct = maxDD * 100
	var eqRets []float64
	for i := 1; i < len(eqCurve); i++ {
		eqRets = append(eqRets, eqCurve[i]/eqCurve[i-1]-1)
	}
	mean := 0.0
	for _, r := range eqRets {
		mean += r
	}
	if len(eqRets) > 1 {
		mean /= float64(len(eqRets))
		sd := stdSample(eqRets) * math.Sqrt(252)
		if sd > 0 {
			res.Sharpe = (mean*252 - quantRF) / sd
		}
	}
	res.Trades = trades
	if trades > 0 {
		res.WinRatePct = float64(wins) / float64(trades) * 100
	}
	res.BuyHoldRetPct = (bars[len(bars)-1].Close/bars[0].Close - 1) * 100
	peakBH, ddBH := 0.0, 0.0
	for _, b := range bars {
		if b.Close > peakBH {
			peakBH = b.Close
		}
		if dd := b.Close/peakBH - 1; dd < ddBH {
			ddBH = dd
		}
	}
	res.BuyHoldDDPct = ddBH * 100
	return res
}

// ---------------- 主入口 ----------------

// QuantGold 计算积存金量化决策。gold 序列优先用新浪伦敦金×USDCNY 合成（长历史），
// 并以上报的积存金实时价校准溢价；HA 日线充足时作为交叉校验。
func (s *Service) QuantGold(ctx context.Context, in *HAGoldInput) (*QuantResult, error) {
	if in == nil || in.Price <= 0 {
		return nil, badRequest("缺少积存金价格数据")
	}
	warnings := []string{}

	btc, err := s.quantBTCDaily(ctx)
	if err != nil {
		return nil, fmt.Errorf("获取币安 BTC 日线失败：%w", err)
	}
	if len(btc) < 60 {
		return nil, fmt.Errorf("币安 BTC 日线不足（%d 根）", len(btc))
	}

	var gold []Candle
	src := "sina_xau_usdcny_synthetic"
	var premium, fxLast float64
	var xau, fx []Candle
	var gerr error
	if envOr("SN_QUANT_GOLD_SOURCE", "") == "paxg" {
		gerr = fmt.Errorf("已配置强制使用 PAXG 回退源")
	} else {
		xau, fx, gerr = s.goldDaily(ctx)
	}
	if gerr == nil {
		today := beijingToday()
		fxSorted := make([]Candle, len(fx))
		copy(fxSorted, fx)
		sort.Slice(fxSorted, func(a, b int) bool { return fxSorted[a].T < fxSorted[b].T })
		fxAt := func(ms int64) float64 {
			i := sort.Search(len(fxSorted), func(i int) bool { return fxSorted[i].T > ms }) - 1
			if i >= 0 {
				return fxSorted[i].Close
			}
			return 0
		}
		type imp struct {
			candle Candle
			fx     float64
		}
		var imps []imp
		for _, b := range xau {
			d := time.Unix(b.T, 0).In(time.FixedZone("CST", 8*3600)).Format("2006-01-02")
			if d >= today {
				continue // 去掉当日未收盘柱
			}
			f := fxAt(b.T)
			if f <= 0 {
				continue
			}
			imps = append(imps, imp{b, f})
		}
		if len(imps) < 120 {
			gerr = fmt.Errorf("合成黄金历史不足（%d 根）", len(imps))
		} else {
			last := imps[len(imps)-1]
			fxLast = last.fx
			premium = in.Price - last.candle.Close*last.fx/quantOzToGram
			for _, it := range imps {
				k := it.fx / quantOzToGram
				gold = append(gold, Candle{
					T:     it.candle.T,
					Open:  it.candle.Open*k + premium,
					High:  it.candle.High*k + premium,
					Low:   it.candle.Low*k + premium,
					Close: it.candle.Close*k + premium,
				})
			}
		}
	}
	if gerr != nil {
		// 回退一：币安 PAXG（实物黄金背书代币，≈伦敦金）× 汇率。
		// 汇率优先新浪外汇，其次客户端上报的 HA 隐含汇率（伦敦金 vs 黄金T+D 推算）。
		paxg, perr := s.quantPAXGDaily(ctx)
		if perr == nil {
			fxv := 0.0
			fxSrc := ""
			if fxs, ferr := s.fetchSinaFX(ctx); ferr == nil && len(fxs) > 0 {
				fxv = fxs[len(fxs)-1].Close
				fxSrc = "新浪外汇"
			} else if in.Reference != nil && in.Reference.ImpliedUSDCNY != nil &&
				*in.Reference.ImpliedUSDCNY > 4 && *in.Reference.ImpliedUSDCNY < 10 {
				fxv = *in.Reference.ImpliedUSDCNY
				fxSrc = "HA 隐含汇率"
			}
			if fxv > 0 {
				last := paxg[len(paxg)-1]
				fxLast = fxv
				premium = in.Price - last.Close*fxv/quantOzToGram
				k := fxv / quantOzToGram
				for _, b := range paxg {
					gold = append(gold, Candle{
						T: b.T, Open: b.Open*k + premium, High: b.High*k + premium,
						Low: b.Low*k + premium, Close: b.Close*k + premium,
					})
				}
				src = "binance_paxg_fx_synthetic"
				warnings = append(warnings, fmt.Sprintf(
					"新浪黄金历史不可用（%v），改用 PAXG×%s（%.4f）合成；PAXG 与伦敦金存在小幅基差，水平差已按实时价校准，回测窗口约 %d 天",
					gerr, fxSrc, fxv, len(paxg)))
				gerr = nil
			}
		}
	}
	if gerr != nil {
		// 回退二：HA 聚合日线（样本短，结论降级并警告）
		if in.Interval == "1d" && len(in.Bars) >= 20 {
			gold = in.Bars
			src = "ha_daily_aggregated"
			warnings = append(warnings, "黄金/汇率历史不可用："+gerr.Error()+"；改用 HA 聚合日线，样本较短，长周期指标与回测仅供参考")
		} else {
			return nil, fmt.Errorf("黄金历史数据不可用：%w", gerr)
		}
	}
	if len(gold) > 760 {
		gold = gold[len(gold)-760:]
	}

	ind := ComputeIndicators(gold)
	closes := make([]float64, len(gold))
	for i, b := range gold {
		closes[i] = b.Close
	}
	ema50 := EMA(closes, 50)
	ema200 := EMA(closes, 200)
	rsi := rsi14(closes)
	e12 := emaSeries(closes, 12)
	e26 := emaSeries(closes, 26)
	dif := make([]float64, len(closes))
	for i := range closes {
		dif[i] = e12[i] - e26[i]
	}
	dea := emaSeries(dif, 9)
	macdHist := (dif[len(dif)-1] - dea[len(dea)-1]) * 2
	bollMid, bollSD := 0.0, 0.0
	{
		n := 20
		if len(closes) < n {
			n = len(closes)
		}
		seg := closes[len(closes)-n:]
		for _, v := range seg {
			bollMid += v
		}
		bollMid /= float64(n)
		for _, v := range seg {
			bollSD += (v - bollMid) * (v - bollMid)
		}
		bollSD = math.Sqrt(bollSD / float64(n))
	}
	vol20 := realizedVolAnn(gold, 20, 252)
	vol60 := realizedVolAnn(gold, 60, 252)
	// 20 日波动在过去一年中的分位
	rets := logReturns(gold)
	var volSeries []float64
	for i := 20; i <= len(rets); i++ {
		volSeries = append(volSeries, stdSample(rets[i-20:i])*math.Sqrt(252))
	}
	pctile := 0.0
	if len(volSeries) > 0 {
		seg := volSeries
		if len(seg) > 252 {
			seg = seg[len(seg)-252:]
		}
		cnt := 0
		for _, v := range seg {
			if v <= vol20 {
				cnt++
			}
		}
		pctile = float64(cnt) / float64(len(seg)) * 100
	}

	// BTC 快照与资金流
	btcInd := ComputeIndicators(btc)
	btcCloses := make([]float64, len(btc))
	for i, b := range btc {
		btcCloses[i] = b.Close
	}
	taker7, taker30, vol7, vol30 := 0.0, 0.0, 0.0, 0.0
	{
		n7, n30 := 0, 0
		for i := len(btc) - 1; i >= 0 && i >= len(btc)-30; i-- {
			b := btc[i]
			if b.QuoteVolume > 0 {
				r := b.TakerBuyQuoteVolume / b.QuoteVolume
				taker30 += r
				n30++
				if i >= len(btc)-7 {
					taker7 += r
					n7++
				}
			}
			vol30 += b.QuoteVolume
			if i >= len(btc)-7 {
				vol7 += b.QuoteVolume
			}
		}
		if n7 > 0 {
			taker7 /= float64(n7)
		}
		if n30 > 0 {
			taker30 /= float64(n30)
		}
		if vol30 > 0 {
			vol7 = vol7 / 7 / (vol30 / 30)
		}
	}
	ret7 := (btcCloses[len(btcCloses)-1]/btcCloses[len(btcCloses)-8] - 1) * 100
	ret30 := (btcCloses[len(btcCloses)-1]/btcCloses[len(btcCloses)-31] - 1) * 100
	hi := 0.0
	for _, c := range btcCloses {
		if c > hi {
			hi = c
		}
	}
	qbtc := QuantBTC{
		LastClose:     btcCloses[len(btcCloses)-1],
		Cycle:         btcInd.MarketCycle,
		RSI14:         rsi14(btcCloses),
		Ret7dPct:      ret7,
		Ret30dPct:     ret30,
		DDFromHighPct: (btcCloses[len(btcCloses)-1]/hi - 1) * 100,
		TakerBuy7d:    taker7,
		TakerBuy30d:   taker30,
		Vol7dVs30d:    vol7,
		Vol20AnnPct:   realizedVolAnn(btc, 20, 365) * 100,
	}

	// 相关性：按共同日历日期对齐 BTC（UTC 日）与人民币金（北京时间日）日对数收益
	cst := time.FixedZone("CST", 8*3600)
	btcRet := map[string]float64{}
	for i := 1; i < len(btc); i++ {
		d := time.Unix(btc[i].T, 0).UTC().Format("2006-01-02")
		btcRet[d] = math.Log(btc[i].Close / btc[i-1].Close)
	}
	var dates []string
	goldRet := map[string]float64{}
	for i := 1; i < len(gold); i++ {
		d := time.Unix(gold[i].T, 0).In(cst).Format("2006-01-02")
		goldRet[d] = math.Log(gold[i].Close / gold[i-1].Close)
		if _, ok := btcRet[d]; ok {
			dates = append(dates, d)
		}
	}
	sort.Strings(dates)
	var bx, gy []float64
	for _, d := range dates {
		bx = append(bx, btcRet[d])
		gy = append(gy, goldRet[d])
	}
	var corrs []QuantCorrWindow
	for _, w := range []int{30, 60, 90, 180} {
		if len(bx) < w {
			continue
		}
		xs, ys := bx[len(bx)-w:], gy[len(gy)-w:]
		corrs = append(corrs, QuantCorrWindow{Window: w, N: w, Pearson: pearson(xs, ys), Spearman: spearman(xs, ys)})
	}
	rollLast, rollMin, rollMax := 0.0, 0.0, 0.0
	if len(bx) >= 30 {
		var rolls []float64
		for i := 30; i <= len(bx); i++ {
			rolls = append(rolls, pearson(bx[i-30:i], gy[i-30:i]))
		}
		rollLast = rolls[len(rolls)-1]
		seg := rolls
		if len(seg) > 180 {
			seg = seg[len(seg)-180:]
		}
		rollMin, rollMax = seg[0], seg[0]
		for _, v := range seg {
			if v < rollMin {
				rollMin = v
			}
			if v > rollMax {
				rollMax = v
			}
		}
	}
	beta := 0.0
	if len(bx) >= 90 {
		xs, ys := bx[len(bx)-90:], gy[len(gy)-90:]
		mx, my := 0.0, 0.0
		for i := range xs {
			mx += xs[i]
			my += ys[i]
		}
		mx /= float64(len(xs))
		my /= float64(len(ys))
		var cov, varx float64
		for i := range xs {
			cov += (xs[i] - mx) * (ys[i] - my)
			varx += (xs[i] - mx) * (xs[i] - mx)
		}
		if varx > 0 {
			beta = cov / varx
		}
	}

	// 透明打分（7 项）
	last := closes[len(closes)-1]
	items := []QuantScoreItem{
		{"收盘>EMA20", last > ind.EMA20, fmt.Sprintf("%.2f vs %.2f", last, ind.EMA20)},
		{"EMA20>EMA50", ind.EMA20 > ema50, fmt.Sprintf("%.2f vs %.2f", ind.EMA20, ema50)},
		{"收盘>EMA200(长期趋势)", last > ema200, fmt.Sprintf("%.2f vs %.2f", last, ema200)},
		{"周期为上涨通道/极速上涨", ind.MarketCycle == "上涨通道" || ind.MarketCycle == "极速上涨", ind.MarketCycle},
		{"RSI14>50", rsi > 50, fmt.Sprintf("%.1f", rsi)},
		{"MACD柱>0", macdHist > 0, fmt.Sprintf("%+.2f", macdHist)},
		{"币安风险偏好回暖(BTC 7日>0 且 7日主动买盘>30日)", ret7 > 0 && taker7 > taker30, fmt.Sprintf("7日%+.1f%%，买盘%.1f%% vs %.1f%%", ret7, taker7*100, taker30*100)},
	}
	score := 0
	for _, it := range items {
		if it.Pass {
			score++
		}
	}
	action := "观望 / 减仓（等待企稳信号）"
	newPos := 0.0
	cap := math.Min(1.0, quantVolTarget/math.Max(vol20, 1e-6))
	if score >= 5 {
		action = "买入（分批建仓）"
		newPos = cap
	} else if score >= 3 {
		action = "持有 / 轻仓试探"
		newPos = cap * 0.5
	}
	S, R, atrV := ind.Support, ind.Resistance, ind.ATR
	breakout := 0.0
	for _, b := range gold[len(gold)-10:] {
		if b.High > breakout {
			breakout = b.High
		}
	}
	tp1 := R
	if ema50 > last && ema50 < R {
		tp1 = ema50
	}
	dec := QuantDecision{
		Action:          action,
		Score:           score,
		ScoreMax:        len(items),
		PositionCapPct:  cap * 100,
		NewPositionPct:  newPos * 100,
		BuyZone:         [2]float64{S, S + 0.25*(R-S)},
		ConfirmRule:     "价格进入买入区且当日收盘高于前一日最高价（企稳确认）后再建仓",
		AddTrigger:      ind.EMA20,
		BreakoutTrigger: breakout,
		StopLoss:        math.Min(S-atrV, in.Price-2.5*atrV),
		TakeProfit1:     tp1,
		TakeProfit2:     R,
		TakeProfit3:     R + atrV,
		HolderRule:      fmt.Sprintf("反弹至 %.0f–%.0f 区间把仓位降到上限内；日收盘跌破 %.1f 无条件降仓，跌破 %.1f 清仓", ind.EMA20, tp1, S, math.Min(S-atrV, in.Price-2.5*atrV)),
		PositionFormula: fmt.Sprintf("min(1, %.0f%%波动目标 ÷ %.1f%%实际20日年化波动)", quantVolTarget*100, vol20*100),
		StopFormula:     "min(40日支撑 − 1×ATR14, 现价 − 2.5×ATR14)",
	}

	// 回测：全样本 + 前 70% 训练 / 后 30% 样本外（带 60 根暖机）
	full := quantRunBacktest(gold)
	split := int(float64(len(gold)) * 0.7)
	train := quantRunBacktest(gold[:split])
	testStart := split - 60
	if testStart < 0 {
		testStart = 0
	}
	test := quantRunBacktest(gold[testStart:])

	if src == "sina_xau_usdcny_synthetic" || src == "binance_paxg_fx_synthetic" {
		warnings = append(warnings, "长历史为合成序列并按积存金实时价校准溢价，与上金所实盘存在收盘时点差；关键价位以实盘口径为准")
	}
	return &QuantResult{
		AsOfMs:        time.Now().UnixMilli(),
		Symbol:        haGoldSymbol,
		GoldPrice:     in.Price,
		GoldSeriesSrc: src,
		GoldBars:      len(gold),
		PremiumCnyG:   premium,
		USDCNY:        fxLast,
		Indicators:    ind,
		EMA50:         ema50,
		EMA200:        ema200,
		RSI14:         rsi,
		MACDHist:      macdHist,
		BollUpper:     bollMid + 2*bollSD,
		BollMid:       bollMid,
		BollLower:     bollMid - 2*bollSD,
		Vol20AnnPct:   vol20 * 100,
		Vol60AnnPct:   vol60 * 100,
		Vol20Pctile1y: pctile,
		BTC:           qbtc,
		Correlations:  corrs,
		Roll30Last:    rollLast,
		Roll30Min180:  rollMin,
		Roll30Max180:  rollMax,
		Beta90:        beta,
		Score:         items,
		Decision:      dec,
		BacktestFull:  full,
		BacktestTrain: train,
		BacktestTest:  test,
		BacktestParams: map[string]string{
			"entry":       "前一日收盘>EMA20 且 EMA20>EMA50，当日收盘执行（T+1，无未来函数）",
			"exit":        "收盘 < min(EMA20−0.5×ATR14, 持仓峰值−3×ATR14) 或趋势条件失效",
			"sizing":      fmt.Sprintf("min(1, %.2f/20日已实现波动)，入场时锁定", quantVolTarget),
			"cost":        fmt.Sprintf("往返 %.2f%%（积存金点差+摩擦假设）", quantCostRT*100),
			"rf":          fmt.Sprintf("%.1f%%", quantRF*100),
			"params_note": "参数先验固定，不做寻优；训练/样本外分段仅用于稳健性检验",
		},
		Assumptions: []string{
			"积存金报价≈上金所 AU9999 + 银行点差，买卖价位以银行实际报价为准",
			fmt.Sprintf("合成溢价按实时价校准为 %+.2f 元/克；USDCNY 取 %.4f", premium, fxLast),
			"币安维度只作为风险偏好/流动性旁证，不作为金价方向信号",
			"回测成本 0.15% 往返为假设值，实际以银行公示为准",
		},
		Risks: []string{
			"合成序列与实盘存在收盘时点差，精确挂单以实盘口径为准",
			"趋势策略在震荡市会反复小亏，靠盈亏比与回撤控制取胜；历史表现不代表未来",
			"相关性状态会切换（滚动相关每日重算），不假设当前联动/脱钩永久成立",
			"宏观事件（议息、地缘、汇率波动）可能使技术位失效；USDCNY 每波动 1% 人民币金价约同向波动 1%",
			"跌破 40 日支撑后下方支撑参考更早历史平台，止损纪律优先",
		},
		Warnings:   warnings,
		Disclaimer: AIDisclaimer,
	}, nil
}
