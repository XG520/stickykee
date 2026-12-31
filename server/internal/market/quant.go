package market

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"math"
	"math/rand"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/quotes"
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
	// Action 是融合「技术面评分 + 跨市场/盘口/因子修正」后的最终结论；
	// BaseAction 保留纯技术面（6 项打分）的原始结论，便于核对加分是否改变了方向。
	Action           string     `json:"action"`
	BaseAction       string     `json:"base_action,omitempty"`
	Score            int        `json:"score"`
	ScoreMax         int        `json:"score_max"`
	ContextBias      int        `json:"context_bias,omitempty"`
	FactorBias       int        `json:"factor_bias,omitempty"`
	ContextCapFactor float64    `json:"context_cap_factor,omitempty"`
	FuseNote         string     `json:"fuse_note,omitempty"`
	PositionCapPct   float64    `json:"position_cap_pct"`
	NewPositionPct   float64    `json:"new_position_pct"`
	BuyZone          [2]float64 `json:"buy_zone"`
	ConfirmRule      string     `json:"confirm_rule"`
	AddTrigger       float64    `json:"add_trigger"`
	BreakoutTrigger  float64    `json:"breakout_trigger"`
	StopLoss         float64    `json:"stop_loss"`
	TakeProfit1      float64    `json:"take_profit_1"`
	TakeProfit2      float64    `json:"take_profit_2"`
	TakeProfit3      float64    `json:"take_profit_3"`
	HolderRule       string     `json:"holder_rule"`
	PositionFormula  string     `json:"position_formula"`
	StopFormula      string     `json:"stop_formula"`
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

// QuantWalkForward 滚动 walk-forward 样本外验证结果（参数先验固定，不滚动寻优）。
type QuantWalkForward struct {
	Note             string          `json:"note"`
	TestBars         int             `json:"test_bars"`
	WarmupBars       int             `json:"warmup_bars"`
	FoldCount        int             `json:"fold_count"`
	FoldBarsMin      int             `json:"fold_bars_min"`
	FoldBarsMax      int             `json:"fold_bars_max"`
	PositiveFolds    int             `json:"positive_folds"`
	BeatBuyHoldFolds int             `json:"beat_buyhold_folds"`
	Folds            []QuantBacktest `json:"folds"`
	TotalRetPct      float64         `json:"total_ret_pct"`
	MaxDDPct         float64         `json:"max_dd_pct"`
	Sharpe           float64         `json:"sharpe"`
	Trades           int             `json:"trades"`
	WinRatePct       float64         `json:"win_rate_pct"`
	BuyHoldRetPct    float64         `json:"buyhold_ret_pct"`
	BuyHoldDDPct     float64         `json:"buyhold_dd_pct"`
	SignTestP        float64         `json:"sign_test_p"`
	BootMeanPct      float64         `json:"bootstrap_mean_pct"`
	BootP10Pct       float64         `json:"bootstrap_p10_pct"`
	BootP90Pct       float64         `json:"bootstrap_p90_pct"`
	Summary          string          `json:"summary"`
}

// QuantParamRow 单组参数扰动回测结果。
type QuantParamRow struct {
	Group         string  `json:"group"`
	Value         string  `json:"value"`
	IsBase        bool    `json:"is_base,omitempty"`
	TotalRetPct   float64 `json:"total_ret_pct"`
	CAGRPct       float64 `json:"cagr_pct"`
	MaxDDPct      float64 `json:"max_dd_pct"`
	Sharpe        float64 `json:"sharpe"`
	Trades        int     `json:"trades"`
	WinRatePct    float64 `json:"win_rate_pct"`
	PositiveFolds int     `json:"positive_folds,omitempty"`
}

// QuantSensitivity 单参数邻域敏感性分析。
type QuantSensitivity struct {
	Rows             []QuantParamRow `json:"rows"`
	TotalCount       int             `json:"total_count"`
	PositiveCount    int             `json:"positive_count"`
	TotalRetMinPct   float64         `json:"total_ret_min_pct"`
	TotalRetMaxPct   float64         `json:"total_ret_max_pct"`
	SharpeMin        float64         `json:"sharpe_min"`
	SharpeMax        float64         `json:"sharpe_max"`
	BaseRetPct       float64         `json:"base_ret_pct"`
	BaseSharpe       float64         `json:"base_sharpe"`
	BuyHoldRetPct    float64         `json:"buyhold_ret_pct"`
	FoldCount        int             `json:"fold_count"`
	BaseFoldWins     int             `json:"base_positive_folds"`
	MinFoldWins      int             `json:"min_positive_folds"`
	BreakEvenCostPct float64         `json:"breakeven_cost_pct"`
	BreakEvenNote    string          `json:"breakeven_note"`
	Summary          string          `json:"summary"`
}

// QuantCorrWindow 一个窗口的相关性。
type QuantCorrWindow struct {
	Window   int     `json:"window"`
	N        int     `json:"n"`
	Pearson  float64 `json:"pearson"`
	Spearman float64 `json:"spearman"`
}

// QuantBTC 数字资产风险偏好快照。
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

// QuantTreasury 美债收益率快照（名义利率，公开市场数据中心）。
type QuantTreasury struct {
	Available bool    `json:"available"`
	AsOf      string  `json:"as_of"`
	US2Y      float64 `json:"us_2y"`
	US5Y      float64 `json:"us_5y"`
	US10Y     float64 `json:"us_10y"`
	US30Y     float64 `json:"us_30y"`
	Chg20dBp  float64 `json:"chg_20d_bp"`
	Chg60dBp  float64 `json:"chg_60d_bp"`
	Note      string  `json:"note"`
}

// QuantResult 量化决策完整输出。
type QuantResult struct {
	AsOfMs              int64                  `json:"as_of_ms"`
	Symbol              string                 `json:"symbol"`
	GoldPrice           float64                `json:"gold_price"`
	GoldSeriesSrc       string                 `json:"gold_series_source"`
	GoldBars            int                    `json:"gold_bars"`
	SeriesDegraded      bool                   `json:"series_degraded,omitempty"`
	PremiumCnyG         float64                `json:"premium_cny_per_g"`
	PremiumSource       string                 `json:"premium_source,omitempty"`
	USDCNY              float64                `json:"usd_cny"`
	Indicators          Indicators             `json:"indicators"`
	EMA50               float64                `json:"ema50"`
	EMA200              float64                `json:"ema200"`
	RSI14               float64                `json:"rsi14"`
	MACDHist            float64                `json:"macd_hist"`
	BollUpper           float64                `json:"boll_upper"`
	BollMid             float64                `json:"boll_mid"`
	BollLower           float64                `json:"boll_lower"`
	Vol20AnnPct         float64                `json:"vol_20_ann_pct"`
	Vol60AnnPct         float64                `json:"vol_60_ann_pct"`
	Vol20Pctile1y       float64                `json:"vol_20_percentile_1y"`
	BTC                 QuantBTC               `json:"btc"`
	Treasury            *QuantTreasury         `json:"treasury,omitempty"`
	FactorCorrection    *QuantFactorCorrection `json:"factor_correction,omitempty"`
	Correlations        []QuantCorrWindow      `json:"correlations"`
	Roll30Last          float64                `json:"roll30_last"`
	Roll30Min180        float64                `json:"roll30_min_180d"`
	Roll30Max180        float64                `json:"roll30_max_180d"`
	Beta90              float64                `json:"beta_gold_on_btc_90d"`
	Score               []QuantScoreItem       `json:"score_items"`
	Decision            QuantDecision          `json:"decision"`
	BacktestFull        QuantBacktest          `json:"backtest_full"`
	BacktestTrain       QuantBacktest          `json:"backtest_train70"`
	BacktestTest        QuantBacktest          `json:"backtest_test30"`
	BacktestScoreRule   QuantBacktest          `json:"backtest_score_rule,omitempty"`
	BacktestWalkForward QuantWalkForward       `json:"backtest_walkforward"`
	ParamSensitivity    QuantSensitivity       `json:"param_sensitivity"`
	// JD 平台实盘维度（趋势拟合 / 相关性校验 / 风险因子 / 影响权重）；
	// 未接入该数据源时为 nil，其余字段与原有输出完全一致。
	JD *QuantJDDimension `json:"jd_dimension,omitempty"`
	// Context 跨市场与盘口结构维度（挂单报告 / 期货基差 / 场内 ETF / 交易窗口）；
	// 四个源全部失败时为 nil（或 available=false），不影响技术面结论。
	Context *QuantMarketContext `json:"market_context,omitempty"`
	// Report 全量数据分析报告：覆盖清单、清洗、因子有效性检验、相关性、风险、预期收益与完整性校验。
	Report         *QuantReport      `json:"report,omitempty"`
	BacktestParams map[string]string `json:"backtest_params"`
	Assumptions    []string          `json:"assumptions"`
	Risks          []string          `json:"risks"`
	Warnings       []string          `json:"warnings,omitempty"`
	Disclaimer     string            `json:"disclaimer"`
}

// ---------------- 黄金/汇率日线（公开行情接口，6 小时缓存） ----------------

type goldDailyCache struct {
	mu      sync.Mutex
	expires time.Time
	xau     []Candle // T 为北京时间当日 0 点的 Unix 毫秒
	fx      []Candle
}

var goldCache goldDailyCache

// candleCache 带锁日线缓存：命中时在锁内快速返回，未命中时不持锁发起请求，
// 避免缓存过期后的首个请求阻塞所有并发调用者；写入采用最后写赢（幂等）。
type candleCache struct {
	mu      sync.Mutex
	expires time.Time
	bars    []Candle
}

func (c *candleCache) get(now time.Time) ([]Candle, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if now.Before(c.expires) && len(c.bars) > 0 {
		return c.bars, true
	}
	return nil, false
}

func (c *candleCache) store(bars []Candle, expires time.Time) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.bars = bars
	c.expires = expires
}

func (c *goldDailyCache) get(now time.Time) (xau, fx []Candle, ok bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if now.Before(c.expires) && len(c.xau) > 0 {
		return c.xau, c.fx, true
	}
	return nil, nil, false
}

func (c *goldDailyCache) store(xau, fx []Candle, expires time.Time) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.xau, c.fx = xau, fx
	c.expires = expires
}

// getRaw 通用 HTTP GET（公开行情源接口需要 Referer），失败重试一次。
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

// quantBTCDaily 数字资产现货日线（公开数字资产行情接口，含主动买盘额），10 分钟缓存。
// 不走 fapi：部分网络环境下合约接口不可达，现货公开数据接口更稳。
func (s *Service) quantBTCDaily(ctx context.Context) ([]Candle, error) {
	if bars, ok := btcDailyCache.get(time.Now()); ok {
		return bars, nil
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
	bars = normalizeCandlesAsc(bars)
	if len(bars) < 60 {
		return nil, fmt.Errorf("币安 BTC 日线不足（%d 根）", len(bars))
	}
	btcDailyCache.store(bars, time.Now().Add(10*time.Minute))
	return bars, nil
}

var btcDailyCache candleCache

// quantPAXGDaily 数字资产市场 PAXGUSDT（1:1 实物黄金背书代币）日线，作为伦敦金代理序列。
// 公开行情源黄金接口不可达时的回退源；与 XAU 存在 <1% 基差，水平差由实时溢价校准吸收。
func (s *Service) quantPAXGDaily(ctx context.Context) ([]Candle, error) {
	if bars, ok := paxgDailyCache.get(time.Now()); ok {
		return bars, nil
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
	bars = normalizeCandlesAsc(bars)
	if len(bars) < 120 {
		return nil, fmt.Errorf("PAXG 日线不足（%d 根）", len(bars))
	}
	paxgDailyCache.store(bars, time.Now().Add(10*time.Minute))
	return bars, nil
}

var paxgDailyCache candleCache

// fetchSinaDaily 拉取公开外盘行情接口 日线（伦敦金 XAU）。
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
	// 公开行情源 JSONP 可能降序返回：升序归一化 + 去非法/重复时间戳，
	// 否则指标与回测在倒序数据上计算会系统性出错（且无任何报错）。
	out = normalizeCandlesAsc(out)
	if len(out) < 60 {
		return nil, fmt.Errorf("新浪伦敦金历史不足（%d 根）", len(out))
	}
	return out, nil
}

// normalizeCandlesAsc 按时间升序归一化 K 线并去掉非法（T<=0）/重复时间戳。
func normalizeCandlesAsc(bars []Candle) []Candle {
	sort.SliceStable(bars, func(i, j int) bool { return bars[i].T < bars[j].T })
	out := bars[:0]
	for _, c := range bars {
		if c.T <= 0 {
			continue
		}
		if len(out) > 0 && out[len(out)-1].T == c.T {
			continue
		}
		out = append(out, c)
	}
	return out
}

// fetchSinaFX 拉取公开汇率源 USDCNY 日线（JSONP 内为竖线分隔文本）。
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
	if cachedXau, cachedFx, ok := goldCache.get(time.Now()); ok {
		return cachedXau, cachedFx, nil
	}
	xau, err = s.fetchSinaXAU(ctx)
	if err != nil {
		return nil, nil, err
	}
	fx, err = s.fetchSinaFX(ctx)
	if err != nil {
		return nil, nil, err
	}
	goldCache.store(xau, fx, time.Now().Add(quantGoldCacheT))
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

// ---------------- 回测（参数化，T+1 执行，无未来函数） ----------------

// quantParams 策略参数；默认值即页面展示与主决策使用的参数。
type quantParams struct {
	emaFast   int
	emaSlow   int
	stopATR   float64 // 趋势止损：快线 EMA − stopATR × ATR
	trailATR  float64 // 移动止损：持仓峰值 − trailATR × ATR
	volTarget float64
	costRT    float64
}

func defaultQuantParams() quantParams {
	return quantParams{
		emaFast:   20,
		emaSlow:   50,
		stopATR:   0.5,
		trailATR:  3.0,
		volTarget: quantVolTarget,
		costRT:    quantCostRT,
	}
}

type quantBacktestRun struct {
	QuantBacktest
	equityCurve []float64
	bhCurve     []float64
	wins        int // 胜场整数计数（供 walk-forward 直接累加，避免从百分比反算取整的误差）
}

// quantRunBacktestWindow 在 bars 上计算指标，从 evalStart 开始独立空仓回测（evalStart 之前仅作指标暖机）。
// 用于滚动 walk-forward：每个窗口只使用窗口开始前的历史计算指标，交易与净值只统计窗口内。
// 口径统一：策略与买入持有都从 evalStart 这根收盘起算（策略按前一日信号在 evalStart 收盘建仓，该根不产生收益）；
// 窗口最后一根只结算、不再开仓，仍持仓视为窗口末强制平仓，计入笔数、胜负与平仓成本。
func quantRunBacktestWindow(bars []Candle, p quantParams, evalStart int) quantBacktestRun {
	if p.emaFast <= 1 {
		p.emaFast = 20
	}
	if p.emaSlow <= p.emaFast {
		p.emaSlow = 50
	}
	if p.stopATR <= 0 {
		p.stopATR = 0.5
	}
	if p.trailATR <= 0 {
		p.trailATR = 3
	}
	if p.volTarget <= 0 {
		p.volTarget = quantVolTarget
	}
	if p.costRT < 0 {
		p.costRT = quantCostRT
	}
	if len(bars) < 80 || evalStart < 1 || evalStart >= len(bars) {
		return quantBacktestRun{QuantBacktest: QuantBacktest{}}
	}
	closes := make([]float64, len(bars))
	for i, b := range bars {
		closes[i] = b.Close
	}
	eFast := emaSeries(closes, p.emaFast)
	eSlow := emaSeries(closes, p.emaSlow)
	atr := atrSeries(bars, 14)
	rets := logReturns(bars)
	vol20 := make([]float64, len(bars))
	vol60 := make([]float64, len(bars))
	for i := 21; i < len(bars); i++ {
		seg := rets[i-21 : i-1] // 截至前一日收盘的 20 个收益
		vol20[i] = stdSample(seg) * math.Sqrt(252)
	}
	for i := 61; i < len(bars); i++ {
		seg := rets[i-61 : i-1] // 截至前一日收盘的 60 个收益
		vol60[i] = stdSample(seg) * math.Sqrt(252)
	}
	sig := func(i int) bool { return bars[i-1].Close > eFast[i-1] && eFast[i-1] > eSlow[i-1] }
	vol := func(i int) float64 {
		v := 0.5 * (vol20[i] + vol60[i])
		if v <= 0 {
			v = vol20[i]
		}
		return v
	}
	return quantSimulate(bars, p, evalStart, atr, eFast, sig, sig, vol)
}

// quantSimulate 通用 T+1 日线模拟：enterFn/holdFn 为截至前一日收盘的入场/离场判定
// （无未来函数），止损按日内最低价触碰判定；volFn 给出第 i 根的波动估计（入场时锁定仓位）。
func quantSimulate(bars []Candle, p quantParams, evalStart int, atr, stopBase []float64, enterFn, holdFn func(int) bool, volFn func(int) float64) quantBacktestRun {
	res := QuantBacktest{}
	if len(bars) < 80 || evalStart < 1 || evalStart >= len(bars) || len(atr) < len(bars) || len(stopBase) < len(bars) {
		return quantBacktestRun{QuantBacktest: res}
	}
	cst := time.FixedZone("CST", 8*3600)
	lastIdx := len(bars) - 1
	baseIdx := evalStart // 策略与买入持有一点起算，避免买入持有比策略多赚一根
	res.Start = time.Unix(bars[baseIdx].T, 0).In(cst).Format("2006-01-02")
	res.End = time.Unix(bars[lastIdx].T, 0).In(cst).Format("2006-01-02")
	res.Bars = len(bars) - evalStart

	pos := false
	var entry, peak, weight float64
	equity := 1.0
	var eqCurve, bhCurve []float64
	trades, wins := 0, 0
	for i := evalStart; i < len(bars); i++ {
		prev := bars[i-1]
		row := bars[i]
		sigLong := holdFn(i)
		if pos {
			// 止损用截至前一日的峰值与指标计算（日内路径未知，不得用当日收盘回填峰值）。
			stop := math.Min(stopBase[i-1]-p.stopATR*atr[i-1], peak-p.trailATR*atr[i-1])
			// 日内止损：最低价触及止损线即离场，按止损价与当日收盘孰劣成交（跳空劣化）；
			// 只看收盘会把盘中打掉又收回的单子漏掉，回测会系统性偏乐观。
			stopTouched := row.Low < stop
			exitNow := i == lastIdx || !sigLong || stopTouched
			if exitNow {
				exitPx := row.Close
				if stopTouched {
					exitPx = math.Min(stop, row.Close)
				}
				equity *= 1 + weight*(exitPx/prev.Close-1)
				equity *= 1 - weight*p.costRT/2
				trades++
				if exitPx > entry {
					wins++
				}
				pos = false
			} else {
				equity *= 1 + weight*(row.Close/prev.Close-1)
				if row.Close > peak {
					peak = row.Close
				}
			}
		}
		if !pos && i < lastIdx && enterFn(i) && volFn(i) > 0 {
			pos = true
			entry = row.Close
			peak = row.Close
			weight = math.Min(1.0, p.volTarget/volFn(i))
			equity *= 1 - weight*p.costRT/2
		}
		eqCurve = append(eqCurve, equity)
		bhCurve = append(bhCurve, row.Close/bars[baseIdx].Close)
	}
	years := float64(bars[len(bars)-1].T-bars[baseIdx].T) / (365.25 * 86400)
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
	res.BuyHoldRetPct = (bars[len(bars)-1].Close/bars[baseIdx].Close - 1) * 100
	peakBH, ddBH := 0.0, 0.0
	for _, v := range bhCurve {
		if v > peakBH {
			peakBH = v
		}
		if dd := v/peakBH - 1; dd < ddBH {
			ddBH = dd
		}
	}
	res.BuyHoldDDPct = ddBH * 100
	return quantBacktestRun{QuantBacktest: res, equityCurve: eqCurve, bhCurve: bhCurve, wins: wins}
}

func quantRunBacktestWithParams(bars []Candle, p quantParams) QuantBacktest {
	return quantRunBacktestWindow(bars, p, 1).QuantBacktest
}

func quantRunBacktest(bars []Candle) QuantBacktest {
	return quantRunBacktestWithParams(bars, defaultQuantParams())
}

// rsi14Series Wilder RSI14 完整序列（与 rsi14 同口径，供逐日回测使用）。
func rsi14Series(closes []float64) []float64 {
	out := make([]float64, len(closes))
	period := 14
	if len(closes) <= period {
		for i := range out {
			out[i] = 50
		}
		return out
	}
	val := func(au, ad float64) float64 {
		if ad <= 0 {
			return 100
		}
		return 100 - 100/(1+au/ad)
	}
	var au, ad float64
	for i := 1; i <= period; i++ {
		d := closes[i] - closes[i-1]
		if d > 0 {
			au += d
		} else {
			ad -= d
		}
	}
	au /= float64(period)
	ad /= float64(period)
	out[period] = val(au, ad)
	for i := period + 1; i < len(closes); i++ {
		d := closes[i] - closes[i-1]
		var up, dn float64
		if d > 0 {
			up = d
		} else {
			dn = -d
		}
		au = (au*float64(period-1) + up) / float64(period)
		ad = (ad*float64(period-1) + dn) / float64(period)
		out[i] = val(au, ad)
	}
	return out
}

const quantScoreRuleWarmup = 210 // 评分规则回测暖机：EMA200 需要 200 根历史

// quantRunScoreRuleBacktest 对「实盘实际使用的 6 项评分规则」做 T+1 全样本回测。
// 均线交叉回测只验证趋势内核，不能证明评分规则本身有效；这条补上「验证的就是你交易的」。
// 规则镜像实盘决策：≥5 分入场、<3 分离场（3–4 分持有），6 项全部用截至前一日的已收盘数据计算，
// 不含 BTC 旁证项；止损口径与趋势回测一致（日内最低价触碰，EMA20−0.5×ATR / 峰值−3×ATR）。
func quantRunScoreRuleBacktest(bars []Candle) QuantBacktest {
	if len(bars) < quantScoreRuleWarmup+80 {
		return QuantBacktest{}
	}
	closes := make([]float64, len(bars))
	for i, b := range bars {
		closes[i] = b.Close
	}
	e20 := emaSeries(closes, 20)
	e50 := emaSeries(closes, 50)
	e200 := emaSeries(closes, 200)
	e12 := emaSeries(closes, 12)
	e26 := emaSeries(closes, 26)
	dif := make([]float64, len(closes))
	for i := range closes {
		dif[i] = e12[i] - e26[i]
	}
	dea := emaSeries(dif, 9)
	rs := rsi14Series(closes)
	atr := atrSeries(bars, 14)
	rets := logReturns(bars)
	vol20 := make([]float64, len(bars))
	vol60 := make([]float64, len(bars))
	for i := 21; i < len(bars); i++ {
		vol20[i] = stdSample(rets[i-21:i-1]) * math.Sqrt(252)
	}
	for i := 61; i < len(bars); i++ {
		vol60[i] = stdSample(rets[i-61:i-1]) * math.Sqrt(252)
	}
	scoreAt := func(i int) int {
		j := i - 1
		if j < quantScoreRuleWarmup {
			return 0
		}
		lo := j - 29
		if lo < 0 {
			lo = 0
		}
		cyc := ClassifyCycle(bars[lo:j+1], atr[j], e20[j])
		s := 0
		if bars[j].Close > e20[j] {
			s++
		}
		if e20[j] > e50[j] {
			s++
		}
		if bars[j].Close > e200[j] {
			s++
		}
		if cyc == "上涨通道" || cyc == "极速上涨" {
			s++
		}
		if rs[j] > 50 {
			s++
		}
		if (dif[j]-dea[j])*2 > 0 {
			s++
		}
		return s
	}
	enter := func(i int) bool { return scoreAt(i) >= 5 }
	hold := func(i int) bool { return scoreAt(i) >= 3 }
	vol := func(i int) float64 {
		v := 0.5 * (vol20[i] + vol60[i])
		if v <= 0 {
			v = vol20[i]
		}
		return v
	}
	run := quantSimulate(bars, defaultQuantParams(), quantScoreRuleWarmup, atr, e20, enter, hold, vol)
	return run.QuantBacktest
}

func curveMaxDDPct(curve []float64) float64 {
	peak, maxDD := 0.0, 0.0
	for _, v := range curve {
		if v > peak {
			peak = v
		}
		if peak > 0 {
			if dd := v/peak - 1; dd < maxDD {
				maxDD = dd
			}
		}
	}
	return maxDD * 100
}

func curveSharpe(curve []float64) float64 {
	var rets []float64
	for i := 1; i < len(curve); i++ {
		if curve[i-1] > 0 {
			rets = append(rets, curve[i]/curve[i-1]-1)
		}
	}
	if len(rets) < 2 {
		return 0
	}
	mean := 0.0
	for _, r := range rets {
		mean += r
	}
	mean /= float64(len(rets))
	sd := stdSample(rets) * math.Sqrt(252)
	if sd <= 0 {
		return 0
	}
	return (mean*252 - quantRF) / sd
}

// quantFoldRange 一个滚动样本外窗口：[start, end)，start 之前只用于指标暖机。
type quantFoldRange struct {
	start int
	end   int
}

// quantFoldRanges 按时间顺序切分不重叠窗口；不足 20 根的尾窗丢弃，避免单个极短窗口主导结论。
func quantFoldRanges(n int) []quantFoldRange {
	var folds []quantFoldRange
	for start := quantWFWarmupBars; start+10 < n; {
		end := start + quantWFTestBars
		if end > n {
			end = n
		}
		if end-start < 20 {
			break
		}
		folds = append(folds, quantFoldRange{start: start, end: end})
		start = end
	}
	return folds
}

const (
	quantBootSeed  = 20261223 // 固定种子：同一输入得到同一置信区间，便于复现与单测
	quantBootIters = 2000
)

// binomTwoSidedP 精确二项双侧 p 值（H0：窗口正负收益等概率），判断正收益窗口数是否只是随机水平。
func binomTwoSidedP(n, k int) float64 {
	if n <= 0 {
		return 1
	}
	pmf := math.Pow(0.5, float64(n))
	geq, leq := 0.0, 0.0
	for i := 0; i <= n; i++ {
		if i >= k {
			geq += pmf
		}
		if i <= k {
			leq += pmf
		}
		pmf = pmf * float64(n-i) / float64(i+1)
	}
	p := 2 * math.Min(geq, leq)
	if p > 1 {
		return 1
	}
	return p
}

// bootstrapMeanPercentiles 对窗口收益做有放回重采样，取均值分布的 10% / 90% 分位（窗口数少时仅供参考）。
func bootstrapMeanPercentiles(vals []float64, iterations int, rng *rand.Rand) (float64, float64) {
	n := len(vals)
	if n < 2 || iterations < 10 {
		return 0, 0
	}
	means := make([]float64, iterations)
	for b := 0; b < iterations; b++ {
		sum := 0.0
		for j := 0; j < n; j++ {
			sum += vals[rng.Intn(n)]
		}
		means[b] = sum / float64(n)
	}
	sort.Float64s(means)
	return means[iterations/10], means[iterations-1-iterations/10]
}

// quantParamsWithCost 复制参数并替换往返成本（其余条件不变，保证成本敏感性可比）。
func quantParamsWithCost(p quantParams, cost float64) quantParams {
	q := p
	q.costRT = cost
	return q
}

// quantBreakEvenCostPct 盈亏平衡往返成本（%）：全样本收益降为 0 时的成本。
// 入场/出场条件与成本无关，交易集合固定，收益对成本单调不增，可直接二分求解。
func quantBreakEvenCostPct(bars []Candle) (float64, string) {
	if len(bars) < 80 {
		return 0, "样本不足，无法估算盈亏平衡成本"
	}
	p := defaultQuantParams()
	if quantRunBacktestWithParams(bars, quantParamsWithCost(p, 0)).TotalRetPct <= 0 {
		return 0, "零成本下已无正收益：盈亏平衡成本为 0，参数在样本内没有成本前的优势"
	}
	if quantRunBacktestWithParams(bars, quantParamsWithCost(p, 0.05)).TotalRetPct > 0 {
		return 5, fmt.Sprintf("盈亏平衡成本高于 5%% 往返上限，对成本假设不敏感（基准 %.2f%%）", quantCostRT*100)
	}
	lo, hi := 0.0, 0.05
	for i := 0; i < 60; i++ {
		mid := (lo + hi) / 2
		if quantRunBacktestWithParams(bars, quantParamsWithCost(p, mid)).TotalRetPct > 0 {
			lo = mid
		} else {
			hi = mid
		}
	}
	cost := (lo + hi) / 2 * 100
	return cost, fmt.Sprintf("盈亏平衡往返成本约 %.2f%%：超过该成本全样本收益转负（基准假设 %.2f%%，积存金实际买卖点差常在 0.4%%–1%%）", cost, quantCostRT*100)
}

const (
	quantWFWarmupBars = 90 // 每窗开始前用于计算 EMA/ATR/波动的历史暖机根数
	quantWFTestBars   = 60 // 每个滚动样本外窗口的目标交易日数
)

// quantWalkForward 滚动 walk-forward 样本外验证（参数先验固定，不做滚动寻优）：
// 按时间顺序把样本切成不重叠的窗口，每个窗口只用窗口前历史做指标暖机，窗口内独立空仓起步并统计净值，
// 最后把各窗口净值首尾相接得到样本外累计曲线。避免单次 70/30 切分对切分点敏感。
// 结论附带精确符号检验 p 值与窗口收益自助法置信区间——窗口数少时只能作为参考，不能当作显著性证明。
func quantWalkForward(bars []Candle) QuantWalkForward {
	p := defaultQuantParams()
	wf := QuantWalkForward{
		TestBars:   quantWFTestBars,
		WarmupBars: quantWFWarmupBars,
		Note:       "参数先验固定，不滚动寻优；按时间顺序切分不重叠样本外窗口；每窗指标仅用窗口前历史暖机，窗口内独立空仓起步、窗口末强制平仓，窗口净值首尾相接。",
	}
	folds := quantFoldRanges(len(bars))
	if len(folds) == 0 {
		wf.Summary = "历史日线不足（需至少 110 根），未生成滚动 walk-forward 窗口"
		return wf
	}
	chain := []float64{1}
	bhChain := []float64{1}
	wins := 0
	foldRets := make([]float64, 0, len(folds))
	for _, f := range folds {
		run := quantRunBacktestWindow(bars[:f.end], p, f.start)
		if run.Bars == 0 || len(run.equityCurve) == 0 {
			continue
		}
		wf.Folds = append(wf.Folds, run.QuantBacktest)
		foldRets = append(foldRets, run.TotalRetPct)
		if wf.FoldBarsMin == 0 || run.Bars < wf.FoldBarsMin {
			wf.FoldBarsMin = run.Bars
		}
		if run.Bars > wf.FoldBarsMax {
			wf.FoldBarsMax = run.Bars
		}
		if run.TotalRetPct > 0 {
			wf.PositiveFolds++
		}
		if run.TotalRetPct > run.BuyHoldRetPct {
			wf.BeatBuyHoldFolds++
		}
		wf.Trades += run.Trades
		wins += run.wins
		// equityCurve/bhCurve 是窗口内累计净值，拼接时必须用逐日变化率（e/prevE），
		// 直接把累计值当收益率连乘会把窗口内既有涨幅重复放大（曾致累计收益与买入持有数值爆炸）。
		prevEq, prevBH := 1.0, 1.0
		for _, e := range run.equityCurve {
			if prevEq == 0 {
				prevEq = 1
			}
			chain = append(chain, chain[len(chain)-1]*(e/prevEq))
			prevEq = e
		}
		for _, e := range run.bhCurve {
			if prevBH == 0 {
				prevBH = 1
			}
			bhChain = append(bhChain, bhChain[len(bhChain)-1]*(e/prevBH))
			prevBH = e
		}
	}
	wf.FoldCount = len(wf.Folds)
	if wf.FoldCount == 0 {
		wf.Summary = "历史日线不足，未生成滚动 walk-forward 窗口"
		return wf
	}
	wf.TotalRetPct = (chain[len(chain)-1] - 1) * 100
	wf.BuyHoldRetPct = (bhChain[len(bhChain)-1] - 1) * 100
	wf.MaxDDPct = curveMaxDDPct(chain)
	wf.BuyHoldDDPct = curveMaxDDPct(bhChain)
	wf.Sharpe = curveSharpe(chain)
	if wf.Trades > 0 {
		wf.WinRatePct = float64(wins) / float64(wf.Trades) * 100
	}
	wf.SignTestP = binomTwoSidedP(wf.FoldCount, wf.PositiveFolds)
	for _, r := range foldRets {
		wf.BootMeanPct += r
	}
	if len(foldRets) > 0 {
		wf.BootMeanPct /= float64(len(foldRets))
	}
	wf.BootP10Pct, wf.BootP90Pct = bootstrapMeanPercentiles(foldRets, quantBootIters, rand.New(rand.NewSource(quantBootSeed)))

	verdict := "样本外结果不稳定，需谨慎参考"
	if wf.PositiveFolds == wf.FoldCount && wf.TotalRetPct > 0 {
		verdict = "各滚动窗口均为正收益，样本外表现较稳定"
	} else if wf.PositiveFolds*2 >= wf.FoldCount && wf.TotalRetPct > 0 {
		verdict = "多数滚动窗口为正收益，样本外表现中等"
	}
	wf.Summary = fmt.Sprintf("共 %d 个滚动样本外窗口（每窗 %d–%d 个交易日）：%d 个窗口正收益、%d 个窗跑赢买入持有；累计 %+.1f%%（买入持有 %+.1f%%），最大回撤 %.1f%%，Sharpe %.2f。"+
		"随机涨跌下达到 %d/%d 正收益窗口的双侧 p≈%.4f，窗口收益均值 %.2f%% 的自助法 10%%–90%% 置信区间 %+.2f%% ~ %+.2f%%（窗口数偏少，置信区间仅供参考）。%s",
		wf.FoldCount, wf.FoldBarsMin, wf.FoldBarsMax, wf.PositiveFolds, wf.BeatBuyHoldFolds,
		wf.TotalRetPct, wf.BuyHoldRetPct, wf.MaxDDPct, wf.Sharpe,
		wf.PositiveFolds, wf.FoldCount, wf.SignTestP, wf.BootMeanPct, wf.BootP10Pct, wf.BootP90Pct, verdict)
	return wf
}

// quantPositiveFolds 同一窗口划分下，该参数组有多少个窗口为正收益。
func quantPositiveFolds(bars []Candle, folds []quantFoldRange, p quantParams) int {
	n := 0
	for _, f := range folds {
		if quantRunBacktestWindow(bars[:f.end], p, f.start).TotalRetPct > 0 {
			n++
		}
	}
	return n
}

// quantParamSensitivity 单参数邻域敏感性分析：围绕默认参数逐项扰动，检查结论是否依赖某个特定取值。
// 除全样本指标外，还统计每个扰动组在滚动窗口上的正收益窗口数（同一样本、同一窗口划分，保证可比），
// 并给出盈亏平衡往返成本。单样本、未做多重检验校正，只能作为稳健性的弱证据。
func quantParamSensitivity(bars []Candle) QuantSensitivity {
	base := defaultQuantParams()
	baseRes := quantRunBacktestWithParams(bars, base)
	sen := QuantSensitivity{
		BaseRetPct:    baseRes.TotalRetPct,
		BaseSharpe:    baseRes.Sharpe,
		BuyHoldRetPct: baseRes.BuyHoldRetPct,
	}
	folds := quantFoldRanges(len(bars))
	sen.FoldCount = len(folds)
	if sen.FoldCount > 0 {
		sen.MinFoldWins = -1
	}
	type variant struct {
		group string
		value string
		p     quantParams
		base  bool
	}
	variants := []variant{{"基准", "默认参数", base, true}}
	add := func(group, value string, mutate func(*quantParams)) {
		p := base
		mutate(&p)
		variants = append(variants, variant{group, value, p, false})
	}
	add("快线EMA", "15（基准 20）", func(p *quantParams) { p.emaFast = 15 })
	add("快线EMA", "25（基准 20）", func(p *quantParams) { p.emaFast = 25 })
	add("慢线EMA", "40（基准 50）", func(p *quantParams) { p.emaSlow = 40 })
	add("慢线EMA", "60（基准 50）", func(p *quantParams) { p.emaSlow = 60 })
	add("止损ATR倍数", "0.25（基准 0.5）", func(p *quantParams) { p.stopATR = 0.25 })
	add("止损ATR倍数", "0.75（基准 0.5）", func(p *quantParams) { p.stopATR = 0.75 })
	add("移动止损ATR倍数", "2（基准 3）", func(p *quantParams) { p.trailATR = 2 })
	add("移动止损ATR倍数", "4（基准 3）", func(p *quantParams) { p.trailATR = 4 })
	add("波动目标", "8%（基准 10%）", func(p *quantParams) { p.volTarget = 0.08 })
	add("波动目标", "12%（基准 10%）", func(p *quantParams) { p.volTarget = 0.12 })
	add("往返成本", "0.10%（基准 0.15%）", func(p *quantParams) { p.costRT = 0.001 })
	add("往返成本", "0.30%（基准 0.15%）", func(p *quantParams) { p.costRT = 0.003 })

	for i, v := range variants {
		res := quantRunBacktestWithParams(bars, v.p)
		row := QuantParamRow{
			Group:         v.group,
			Value:         v.value,
			IsBase:        v.base,
			TotalRetPct:   res.TotalRetPct,
			CAGRPct:       res.CAGRPct,
			MaxDDPct:      res.MaxDDPct,
			Sharpe:        res.Sharpe,
			Trades:        res.Trades,
			WinRatePct:    res.WinRatePct,
			PositiveFolds: quantPositiveFolds(bars, folds, v.p),
		}
		if sen.FoldCount > 0 {
			if v.base {
				sen.BaseFoldWins = row.PositiveFolds
			}
			if sen.MinFoldWins < 0 || row.PositiveFolds < sen.MinFoldWins {
				sen.MinFoldWins = row.PositiveFolds
			}
		}
		if i == 0 {
			sen.TotalRetMinPct, sen.TotalRetMaxPct = row.TotalRetPct, row.TotalRetPct
			sen.SharpeMin, sen.SharpeMax = row.Sharpe, row.Sharpe
		} else {
			if row.TotalRetPct < sen.TotalRetMinPct {
				sen.TotalRetMinPct = row.TotalRetPct
			}
			if row.TotalRetPct > sen.TotalRetMaxPct {
				sen.TotalRetMaxPct = row.TotalRetPct
			}
			if row.Sharpe < sen.SharpeMin {
				sen.SharpeMin = row.Sharpe
			}
			if row.Sharpe > sen.SharpeMax {
				sen.SharpeMax = row.Sharpe
			}
		}
		if row.TotalRetPct > 0 {
			sen.PositiveCount++
		}
		sen.Rows = append(sen.Rows, row)
	}
	sen.TotalCount = len(sen.Rows)
	cost, note := quantBreakEvenCostPct(bars)
	sen.BreakEvenCostPct = cost
	sen.BreakEvenNote = note
	robustFold := sen.FoldCount > 0 && sen.MinFoldWins*2 >= sen.FoldCount
	verdict := "参数结果对取值较敏感，结论需谨慎参考"
	if sen.PositiveCount*2 >= sen.TotalCount && sen.SharpeMin > -0.5 && robustFold {
		verdict = "多数参数扰动仍为正收益且逐窗多数为正，稳健性中等（单样本、未做多重检验校正）"
	}
	if sen.PositiveCount == sen.TotalCount && robustFold {
		verdict = "全部参数扰动均为正收益且逐窗多数为正，参数邻域稳健性较好（单样本、未做多重检验校正）"
	}
	foldPart := ""
	if sen.FoldCount > 0 {
		foldPart = fmt.Sprintf("逐窗看基准 %d/%d 窗为正、最差扰动组 %d/%d 窗为正；", sen.BaseFoldWins, sen.FoldCount, sen.MinFoldWins, sen.FoldCount)
	}
	bePart := ""
	if note != "" {
		bePart = "；" + note
	}
	sen.Summary = fmt.Sprintf("共 %d 组参数（含基准）：%d 组正收益；全样本收益 %.1f%% ~ %+.1f%%（跨度 %.1f 个百分点），Sharpe %.2f ~ %.2f；基准 %+.1f%% / Sharpe %.2f，买入持有 %+.1f%%。%s%s%s",
		sen.TotalCount, sen.PositiveCount, sen.TotalRetMinPct, sen.TotalRetMaxPct,
		sen.TotalRetMaxPct-sen.TotalRetMinPct, sen.SharpeMin, sen.SharpeMax,
		sen.BaseRetPct, sen.BaseSharpe, sen.BuyHoldRetPct, foldPart, verdict, bePart)
	return sen
}

// ---------------- 主入口 ----------------

// resolveGoldPremium 用慢变量锚定「合成人民币金」与「银行积存金报价」之间的溢价（元/克）。
// 关键：不能用实时价直接平移历史序列，否则现价涨跌会被溢价全额吸收，买入区/止损/止盈/均线
// 会随现价等量平移，价格永远到不了关键价位、评分也不会随盘中价格变化。
// 优先级：
//  1. 银行昨收 vs 合成黄金昨收（首选，日内固定）；
//  2. 积存金现价 vs 实时黄金折算人民币金价（XAUUSDT / 对比折算价，结构性溢价）；
//  3. 兜底用现价 vs 合成昨收（会随重算时点平移，结果中给出明确告警）。
func resolveGoldPremium(in *HAGoldInput, synLastClose, fx float64) (premium float64, source string) {
	if in != nil {
		if in.PrevClose != nil && *in.PrevClose > 0 && synLastClose > 0 {
			return *in.PrevClose - synLastClose, "昨收"
		}
		if in.Reference != nil {
			if in.Reference.XAUCnyPerGram != nil && *in.Reference.XAUCnyPerGram > 0 {
				return in.Price - *in.Reference.XAUCnyPerGram, "实时黄金对比"
			}
			if in.Reference.XAUUSDTPrice != nil && *in.Reference.XAUUSDTPrice > 0 && fx > 0 {
				liveSyn := *in.Reference.XAUUSDTPrice * fx / quantOzToGram
				if liveSyn > 0 {
					return in.Price - liveSyn, "实时黄金对比"
				}
			}
		}
	}
	return in.Price - synLastClose, "现价兜底"
}

// QuantGold 计算积存金量化决策。gold 序列优先用公开行情源伦敦金×USDCNY 合成（长历史），
// 并以昨收（缺失时用实时黄金对比）锚定溢价；实时价不参与历史序列平移；HA 日线充足时作为交叉校验。
// jd 为平台实盘数据源（可为 nil）：接入后作为核心维度参与趋势拟合、相关性校验与风险测算，
// 并按影响权重与质量门槛对置信度/仓位上限做有界修正。
func (s *Service) QuantGold(ctx context.Context, in *HAGoldInput, jd *QuantJDInput) (*QuantResult, error) {
	if in == nil || in.Price <= 0 {
		return nil, badRequest("缺少积存金价格数据")
	}
	warnings := []string{}

	btc, err := s.quantBTCDaily(ctx)
	btcOK := err == nil && len(btc) >= 60
	if !btcOK {
		reason := "币安 BTC 日线不足"
		if err != nil {
			reason = err.Error()
		} else {
			reason = fmt.Sprintf("币安 BTC 日线不足（%d 根）", len(btc))
		}
		warnings = append(warnings, "币安风险偏好维度降级为无（"+reason+"），不影响黄金方向结论")
		btc = nil
	}

	var gold []Candle
	src := "sina_xau_usdcny_synthetic"
	var premium, fxLast float64
	var premiumSource string
	var xau, fx, fxForAlign []Candle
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
		fxForAlign = fxSorted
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
			synLast := last.candle.Close * last.fx / quantOzToGram
			premium, premiumSource = resolveGoldPremium(in, synLast, fxLast)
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
		// 回退一：数字资产市场 PAXG（实物黄金背书代币，≈伦敦金）× 汇率。
		// 汇率优先公开汇率源，其次客户端上报的 HA 隐含汇率（伦敦金 vs 黄金T+D 推算）。
		paxg, perr := s.quantPAXGDaily(ctx)
		if perr == nil {
			fxv := 0.0
			fxSrc := ""
			if fxs, ferr := s.fetchSinaFX(ctx); ferr == nil && len(fxs) > 0 {
				fxv = fxs[len(fxs)-1].Close
				fxForAlign = fxs
				fxSrc = "新浪外汇"
			} else if in.Reference != nil && in.Reference.ImpliedUSDCNY != nil &&
				*in.Reference.ImpliedUSDCNY > 4 && *in.Reference.ImpliedUSDCNY < 10 {
				fxv = *in.Reference.ImpliedUSDCNY
				fxSrc = "HA 隐含汇率"
			}
			if fxv > 0 {
				last := paxg[len(paxg)-1]
				fxLast = fxv
				synLast := last.Close * fxv / quantOzToGram
				premium, premiumSource = resolveGoldPremium(in, synLast, fxv)
				k := fxv / quantOzToGram
				for _, b := range paxg {
					gold = append(gold, Candle{
						T: b.T, Open: b.Open*k + premium, High: b.High*k + premium,
						Low: b.Low*k + premium, Close: b.Close*k + premium,
					})
				}
				src = "binance_paxg_fx_synthetic"
				warnings = append(warnings, fmt.Sprintf(
					"新浪黄金历史不可用（%v），改用 PAXG×%s（%.4f）合成；PAXG 与伦敦金存在小幅基差，水平差按%s锚定，回测窗口约 %d 天",
					gerr, fxSrc, fxv, premiumSource, len(paxg)))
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
	if premiumSource == "" {
		premiumSource = "HA 聚合日线"
	}
	if premiumSource == "现价兜底" {
		warnings = append(warnings, "缺少昨收与实时黄金对比参考，溢价暂按现价兜底锚定；关键价位会随重算时点现价平移，建议上报 HA 昨收属性或 XAUUSDT 对比数据")
	}
	// 全量历史：取消原来的 760 根截断（那会让长周期指标/回测/因子检验只看到最近 3 年）。
	// 仅当上游异常返回超过 quantFullHistoryMax 根时才截断，并在报告里如实披露。
	rawGoldBars := len(gold)
	if len(gold) > quantFullHistoryMax {
		gold = gold[len(gold)-quantFullHistoryMax:]
	}
	gold, goldClean := cleanCandleSeries(gold, cstDay)
	if len(gold) < 60 {
		return nil, fmt.Errorf("黄金历史清洗后样本不足（%d 根）", len(gold))
	}

	// 宏观/商品（外盘期货日线 + 实时快照）与舆情（财经标题词典情绪）并行拉取，单源失败不影响主流程。
	var macroData *QuantMacroData
	var newsData QuantNewsSentiment
	{
		var wg sync.WaitGroup
		wg.Add(2)
		go func() { defer wg.Done(); macroData = s.quantMacro(ctx) }()
		go func() { defer wg.Done(); newsData = s.quantNewsSentiment(ctx) }()
		wg.Wait()
	}
	if macroData != nil {
		for _, sym := range []string{"GC", "CL", "SI", "HG"} {
			if st := macroData.Status[sym]; strings.HasPrefix(st, "unavailable") {
				warnings = append(warnings, fmt.Sprintf("外盘%s日线不可用（%s），对应宏观因子未参与检验", quantMacroNames[sym], st))
			}
		}
	}

	// 全量数据管线：跨资产日线按黄金交易日对齐 → 特征工程（因子库）→ 因子有效性检验 → 相关性 → 风险画像。
	others := map[string][]Candle{}
	dayFns := map[string]func(int64) string{}
	if len(btc) > 0 {
		others["btc"] = btc
		dayFns["btc"] = utcDay // 数字资产 K 线按 UTC 日，与既有相关性口径一致
	}
	if len(fxForAlign) > 0 {
		others["usdcny"] = fxForAlign
		dayFns["usdcny"] = cstDay
	}
	if macroData != nil {
		for key, sym := range map[string]string{"comex": "GC", "crude": "CL", "silver": "SI", "copper": "HG"} {
			if v := macroData.Series[sym]; len(v) > 0 {
				others[key] = v
				dayFns[key] = cstDay
			}
		}
	}
	// 美债收益率（名义，公开市场数据中心）：黄金定价的第一性宏观驱动。
	// 单源失败只降级本维度（因子检验会因有效样本不足自动跳过），不阻断主流程。
	var treasuryPts []quotes.TreasuryPoint
	if pts, terr := quantETFClient.USTreasury(ctx); terr == nil && len(pts) >= 60 {
		treasuryPts = pts
	} else if terr != nil {
		warnings = append(warnings, "美债收益率维度降级为无（"+terr.Error()+"），宏观利率因子未参与检验")
	}
	if len(treasuryPts) > 0 {
		us10yBars := make([]Candle, 0, len(treasuryPts))
		for _, tp := range treasuryPts {
			if tp.US10Y <= 0 {
				continue
			}
			us10yBars = append(us10yBars, Candle{T: dateSec(tp.Date), Close: tp.US10Y})
		}
		if len(us10yBars) >= 60 {
			others["us10y"] = us10yBars
			dayFns["us10y"] = cstDay
		}
	}
	aligned := alignDailySeries(gold, others, dayFns, quantMaxFillBars)
	addGoldSilverRatio(&aligned, gold)
	factorSet := buildQuantFactors(gold, aligned)
	factorTests, corrMatrix := analyzeQuantFactors(gold, factorSet, aligned)
	riskProfile := computeQuantRisk(gold, aligned)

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

	// BTC 快照、资金流与相关性：数字资产市场不可用时整块降级为空值，不影响黄金方向结论。
	var qbtc QuantBTC
	var corrs []QuantCorrWindow
	var rollLast, rollMin, rollMax, beta float64
	var ret7, taker7, taker30 float64
	if btcOK {
		btcInd := ComputeIndicators(btc)
		btcCloses := make([]float64, len(btc))
		for i, b := range btc {
			btcCloses[i] = b.Close
		}
		vol7, vol30 := 0.0, 0.0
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
		ret7 = (btcCloses[len(btcCloses)-1]/btcCloses[len(btcCloses)-8] - 1) * 100
		ret30 := (btcCloses[len(btcCloses)-1]/btcCloses[len(btcCloses)-31] - 1) * 100
		hi := 0.0
		for _, c := range btcCloses {
			if c > hi {
				hi = c
			}
		}
		qbtc = QuantBTC{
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

		// 相关性：按共同日历日期对齐 BTC（UTC 日）与人民币金（北京时间日）日对数收益。
		// 依赖「数字资产 K 线 T 为 UTC 0 点、公开行情源/合成 T 为北京 0 点」的时间戳语义契约；
		// 若任一源语义变化，按日对齐会整体错位一天，需同步调整。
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
		for _, w := range []int{30, 60, 90, 180} {
			if len(bx) < w {
				continue
			}
			xs, ys := bx[len(bx)-w:], gy[len(gy)-w:]
			corrs = append(corrs, QuantCorrWindow{Window: w, N: w, Pearson: pearson(xs, ys), Spearman: spearman(xs, ys)})
		}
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
	}

	// 平台实盘维度：与合成序列同一套日线口径，参与趋势拟合/相关性校验/风险测算，
	// 输出影响权重与结论修正；数据源缺失或质量不足时自动降级，不影响原有结论。
	jdDim := computeJDDimension(gold, btc, jd, in.Price)
	jdCapFactor := 1.0
	if jdDim != nil {
		if jdDim.Weight.Applied && jdDim.Weight.PositionCapFactor > 0 {
			jdCapFactor = jdDim.Weight.PositionCapFactor
		}
		if !jdDim.Weight.Applied {
			warnings = append(warnings, "京东金融实盘维度已接入但未达结论修正门槛："+jdDim.Weight.Gate)
		}
	}

	// 跨市场与盘口结构维度：挂单报告 / 期货基差 / 场内 ETF / 交易窗口。
	// 四个源全部失败时返回 nil 或 available=false，只降级本维度，不影响技术面与 JD 维度。
	mctx := computeQuantMarketContext(ctx, in.Price, gold)
	ctxBias, ctxCap := 0, 1.0
	if mctx != nil {
		ctxBias = mctx.Bias
		if mctx.Available {
			ctxCap = mctx.CapFactor
		} else {
			ctxBias = 0
			if len(mctx.Warnings) > 0 {
				warnings = append(warnings, "跨市场与盘口维度不可用（"+strings.Join(mctx.Warnings, "；")+"），仅按技术面与实盘维度出结论")
			}
		}
	}

	// 透明打分（6 项）：均线/支撑阻力来自已收盘日线，现价只参与「现价 vs 均线」比较，
	// 不再通过溢价平移历史序列，盘中价格波动才能真实反映到评分与关键价位距离。
	// 数字资产市场 BTC 不参与计分：金-BTC 相关为状态依赖、不稳定，作为风险偏好旁证展示
	// （结果 BTC 快照），不允许单独改变操作建议档位，与假设清单口径一致。
	refClose := closes[len(closes)-1]
	live := in.Price
	items := []QuantScoreItem{
		{"现价>EMA20", live > ind.EMA20, fmt.Sprintf("%.2f vs %.2f", live, ind.EMA20)},
		{"EMA20>EMA50", ind.EMA20 > ema50, fmt.Sprintf("%.2f vs %.2f", ind.EMA20, ema50)},
		{"现价>EMA200(长期趋势)", live > ema200, fmt.Sprintf("%.2f vs %.2f", live, ema200)},
		{"周期为上涨通道/极速上涨", ind.MarketCycle == "上涨通道" || ind.MarketCycle == "极速上涨", ind.MarketCycle},
		{"RSI14>50", rsi > 50, fmt.Sprintf("%.1f", rsi)},
		{"MACD柱>0", macdHist > 0, fmt.Sprintf("%+.2f", macdHist)},
	}
	score := 0
	for _, it := range items {
		if it.Pass {
			score++
		}
	}
	// 技术面结论按 6 项打分给基线，再用跨市场修正（±1 分/条，见 quant_context.go）得到最终结论。
	// 6 项制下 ≥5 分才进买入档（约 83% 通过率），比原 7 项制的 5/7 更严格，
	// 跨市场修正最多 ±2 分，修正后同样受该阈值约束。
	actionFor := func(s int) string {
		switch {
		case s >= 5:
			return "买入（分批建仓）"
		case s >= 3:
			return "持有 / 轻仓试探"
		default:
			return "观望 / 减仓（等待企稳信号）"
		}
	}
	action := actionFor(score)
	// 美债收益率快照（展示与假设披露用）
	var treasurySnap *QuantTreasury
	if n := len(treasuryPts); n > 0 {
		last := treasuryPts[n-1]
		tn := &QuantTreasury{
			Available: true, AsOf: last.Date,
			US2Y: last.US2Y, US5Y: last.US5Y, US10Y: last.US10Y, US30Y: last.US30Y,
			Note: "名义利率（东财数据中心）；实际利率需扣通胀预期（TIPS），暂无稳定免登录源",
		}
		if n > 20 {
			tn.Chg20dBp = (last.US10Y - treasuryPts[n-21].US10Y) * 100
		}
		if n > 60 {
			tn.Chg60dBp = (last.US10Y - treasuryPts[n-61].US10Y) * 100
		}
		treasurySnap = tn
	} // 因子修正层：通过 FDR 检验的非趋势因子按当前分位投票（见 factor_correction.go）；
	// 与跨市场/盘口修正合并后仍封顶 ±2，修正层没有凭修正翻盘的能力。
	factorCorr := computeFactorCorrection(factorSet, factorTests)
	factorBias := factorCorr.Bias
	var factorCorrPtr *QuantFactorCorrection
	if len(factorCorr.Items) > 0 {
		factorCorrPtr = &factorCorr
	}
	totalBias := ctxBias + factorBias
	if totalBias > quantCtxBiasCap {
		totalBias = quantCtxBiasCap
	}
	if totalBias < -quantCtxBiasCap {
		totalBias = -quantCtxBiasCap
	}
	fusedScore := score + totalBias
	fusedAction := actionFor(fusedScore)
	newPos := 0.0
	// 仓位波动估计用 20/60 日双窗均值：单窗已实现波动噪声大，双窗均值兼顾响应性与持续性，
	// 与回测入场锁定仓位的口径保持一致。
	volBlend := 0.5 * (vol20 + vol60)
	cap := math.Min(1.0, quantVolTarget/math.Max(volBlend, 1e-6))
	// 实盘维度修正：仅在通过质量门槛时生效，且只做有界收缩/轻微放宽
	cap = math.Min(1.0, cap*jdCapFactor)
	// 跨市场修正：盘口卖压、渠道偏贵、非交易时段都会收缩仓位，下限 0.70
	cap = math.Min(1.0, cap*ctxCap)
	if fusedScore >= 5 {
		newPos = cap
	} else if fusedScore >= 3 {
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
	if ema50 > refClose && ema50 < R {
		tp1 = ema50
	}
	stop := math.Min(S-atrV, refClose-2.5*atrV)
	dec := QuantDecision{
		Action:           fusedAction,
		BaseAction:       action,
		Score:            score,
		ScoreMax:         len(items),
		ContextBias:      ctxBias,
		FactorBias:       factorBias,
		ContextCapFactor: ctxCap,
		FuseNote:         fuseNoteText(score, len(items), totalBias, fusedAction),
		PositionCapPct:   cap * 100,
		NewPositionPct:   newPos * 100,
		BuyZone:          [2]float64{S, S + 0.25*(R-S)},
		ConfirmRule:      "价格进入买入区且当日收盘高于前一日最高价（企稳确认）后再建仓",
		AddTrigger:       ind.EMA20,
		BreakoutTrigger:  breakout,
		StopLoss:         stop,
		TakeProfit1:      tp1,
		TakeProfit2:      R,
		TakeProfit3:      R + atrV,
		HolderRule:       fmt.Sprintf("反弹至 %.0f–%.0f 区间把仓位降到上限内；日收盘跌破 %.1f 无条件降仓，跌破 %.1f 清仓", ind.EMA20, tp1, S, stop),
		PositionFormula:  fmt.Sprintf("min(1, %.0f%%波动目标 ÷ 20/60日年化波动均值 %.1f%%)", quantVolTarget*100, volBlend*100),
		StopFormula:      "min(40日支撑 − 1×ATR14, 参考收盘 − 2.5×ATR14)",
	}

	// 回测：全样本 + 前 70% 训练 / 后 30% 样本外（带 60 根暖机）+ 评分规则回测
	full := quantRunBacktest(gold)
	split := int(float64(len(gold)) * 0.7)
	train := quantRunBacktest(gold[:split])
	testStart := split - 60
	if testStart < 0 {
		testStart = 0
	}
	test := quantRunBacktest(gold[testStart:])
	scoreRuleBT := quantRunScoreRuleBacktest(gold)
	wf := quantWalkForward(gold)
	sensitivity := quantParamSensitivity(gold)

	if src == "sina_xau_usdcny_synthetic" || src == "binance_paxg_fx_synthetic" {
		warnings = append(warnings, "长历史为合成序列且溢价按慢变量锚定（不以实时价平移），与上金所实盘存在收盘时点差；关键价位以实盘口径为准")
	}
	assumptions := []string{
		"积存金报价≈上金所 AU9999 + 银行点差，买卖价位以银行实际报价为准",
		fmt.Sprintf("合成溢价按%s锚定为 %+.2f 元/克（不以实时价平移历史序列）；USDCNY 取 %.4f", premiumSource, premium, fxLast),
		"币安 BTC 只作为风险偏好/流动性旁证展示（见 BTC 快照），不参与 6 项评分与方向结论：金-BTC 相关为状态依赖、不稳定，不允许单项旁证改变操作档位",
		"回测成本 0.15% 往返为假设值，实际以银行公示为准",
	}
	if jdDim != nil {
		assumptions = append(assumptions, fmt.Sprintf(
			"京东金融实盘维度：%d 根日线（质量分 %.0f%%、覆盖率 %.0f%%）影响权重 %.0f%%，参与趋势拟合/相关性校验/风险测算；置信度修正 %+.1f 个百分点，仓位系数 %.2f",
			jdDim.Quality.DailyBars, jdDim.Quality.Score*100, jdDim.Quality.CoveragePct,
			jdDim.Weight.TotalPct, jdDim.Weight.ConfidenceAdjustPct, jdDim.Weight.PositionCapFactor))
	}
	if mctx != nil && mctx.Available {
		assumptions = append(assumptions,
			"跨市场与盘口维度：挂单报告取现价 ±2 元近档做订单簿失衡 OBI=(买−卖)/(买+卖)（Cont-Kukanov-Stoikov 2014），|OBI|≥0.20 各修正 ±1 分，且仅在快照 30 分钟内且处于交易时段时计分（休市或陈旧快照只展示）；微价格=(买价×卖量+卖价×买量)/(买量+卖量)（Stoikov 2018）",
			"渠道成本：用近 20 个共同交易日「积存金收盘 ÷ ETF 收盘」中位数把 ETF 份额换算成克，避免写死 100；渠道价差 ≤−1.5 元/克 加 1 分（积存金更便宜）、≥+1.5 元/克 减 1 分（积存金更贵）",
			"仓位系数：盘口卖压 OBI≤−0.20 或渠道价差≥3 元时各乘 0.90，非交易时段乘 0.85，下限 0.70；与实盘维度系数连乘后仍封顶 100%",
			fmt.Sprintf("本次融合：技术面 %d/%d + 跨市场/因子 %+d = %d 分（仓位系数 %.2f）", score, len(items), totalBias, fusedScore, ctxCap))
	}
	if treasurySnap != nil {
		assumptions = append(assumptions,
			fmt.Sprintf("美债收益率：东财数据中心名义利率（截至 %s，10Y %.2f%%，20 日变动 %+.0f bp、60 日变动 %+.0f bp）；为名义利率，未扣通胀预期", treasurySnap.AsOf, treasurySnap.US10Y, treasurySnap.Chg20dBp, treasurySnap.Chg60dBp),
			"因子修正层：仅收录通过 BH-FDR 检验且非趋势/动量类的因子，按因子最新值的全样本分位（≥70% 顺向、≤30% 反向）投票，单因子 ±1、合计封顶 ±2，与跨市场修正合并后仍封顶 ±2；修正不会单独改变操作档位")
	}
	// 报告：覆盖清单 / 完整性校验 / 因子检验 / 相关性 / 风险 / 预期收益 / 决策依据。
	// 始终基于本轮全量样本生成，不随账户是否绑定平台而变化。
	report := buildQuantReport(quantReportInputs{
		now: time.Now(), gold: gold, goldClean: goldClean, goldSrc: src, goldRawBars: rawGoldBars,
		aligned: aligned, alignedOrder: []string{"usdcny", "btc", "comex", "crude", "silver", "copper", "us10y"},
		tests: factorTests, corr: corrMatrix, risk: riskProfile,
		macro: macroData, news: newsData, in: in, jd: jd, jdDim: jdDim, ctx: mctx,
		livePrice: in.Price, premium: premium, premiumSrc: premiumSource, usdCny: fxLast,
		btcOK: btcOK, btcBars: len(btc),
		decision: dec, scoreItems: items, btFull: full, btTest: test, wf: wf, sensitivity: sensitivity,
		warnings: warnings, fxBars: len(fxForAlign),
	})
	if len(report.DataGaps) > 0 {
		assumptions = append(assumptions, fmt.Sprintf("数据覆盖：可用源 %d/%d 已全部使用；未接入/缺失 %d 项已在报告「数据缺口」中披露", report.Integrity.UsedCount, report.Integrity.AvailableCount, report.Integrity.Unavailable))
	}
	assumptions = append(assumptions,
		"全量样本：取消 760 根截断，黄金日线清洗后全部进入指标/回测/因子检验/风险计算；因子检验使用全样本 Spearman IC + 20 日分块 ICIR + BH-FDR 校正",
		"因子标签为 t+1..t+5 收益（t 日收盘取因子值），分组多空为最高/最低 30% 组合的未来 5 日平均收益差",
		"预期收益为移动块自助法（块长 20 日、2000 次、固定种子）的经验分布，不是收益预测",
	)
	risks := []string{
		"合成序列与实盘存在收盘时点差，精确挂单以实盘口径为准",
		"挂单报告是整点/半点的全市场挂单快照（20 分钟一档），只代表当时供需意向，不是成交也不含你的账户挂单；盘口变化快，不可当趋势信号用",
		"回测止损按日内最低价触及判定、跳空按止损价与当日收盘孰劣成交，比纯收盘口径更接近实盘；仍未计滑点与排队损耗，实际成交价通常仍劣于模型",
		"成本用固定往返值近似点差，实际点差逐笔差异与买卖两侧不对称；参数敏感性给出的盈亏平衡成本是结论对成本假设的敏感度上限",
		"趋势策略在震荡市会反复小亏，靠盈亏比与回撤控制取胜；历史表现不代表未来",
		"相关性状态会切换（滚动相关每日重算），不假设当前联动/脱钩永久成立",
		"宏观事件（议息、地缘、汇率波动）可能使技术位失效；USDCNY 每波动 1% 人民币金价约同向波动 1%",
		"跌破 40 日支撑后下方支撑参考更早历史平台，止损纪律优先",
		"样本量小：walk-forward 窗口数有限，符号检验 p 值与自助法置信区间只说明样本内一致性，不能证明策略显著；参数扰动基于同一样本且未做多重检验校正",
		"因子检验基于单资产时间序列且存在多重检验问题，已做 BH-FDR 校正，但历史显著不等于未来有效；舆情为标题词典情绪，不理解语义，仅作旁证不进入打分",
		"美债维度接入的是名义 10 年收益率（东财数据中心，未扣通胀预期的非实际利率）；央行购金流量暂无稳定免登录公开接口未接入，已在数据覆盖清单如实披露",
		"因子修正层存在样本内选择偏差：仅在通过 FDR 检验的因子中投票，其历史有效不保证未来有效；任何单一修正项都不应单独作为操作依据",
	}
	return &QuantResult{
		AsOfMs:              time.Now().UnixMilli(),
		Symbol:              haGoldSymbol,
		GoldPrice:           in.Price,
		GoldSeriesSrc:       src,
		GoldBars:            len(gold),
		SeriesDegraded:      src == "ha_daily_aggregated",
		PremiumCnyG:         premium,
		PremiumSource:       premiumSource,
		USDCNY:              fxLast,
		Indicators:          ind,
		EMA50:               ema50,
		EMA200:              ema200,
		RSI14:               rsi,
		MACDHist:            macdHist,
		BollUpper:           bollMid + 2*bollSD,
		BollMid:             bollMid,
		BollLower:           bollMid - 2*bollSD,
		Vol20AnnPct:         vol20 * 100,
		Vol60AnnPct:         vol60 * 100,
		Vol20Pctile1y:       pctile,
		BTC:                 qbtc,
		Treasury:            treasurySnap,
		FactorCorrection:    factorCorrPtr,
		Correlations:        corrs,
		Roll30Last:          rollLast,
		Roll30Min180:        rollMin,
		Roll30Max180:        rollMax,
		Beta90:              beta,
		Score:               items,
		Decision:            dec,
		BacktestFull:        full,
		BacktestTrain:       train,
		BacktestTest:        test,
		BacktestScoreRule:   scoreRuleBT,
		BacktestWalkForward: wf,
		ParamSensitivity:    sensitivity,
		BacktestParams: map[string]string{
			"entry":         "前一日收盘>EMA20 且 EMA20>EMA50，当日收盘执行（T+1，无未来函数）；页面展示的 EMA20 为含最新收盘的值，回测入场用的均线为前一日值（差一天，属 T+1 口径）",
			"exit":          "日内最低价触及 min(EMA20−0.5×ATR14, 持仓峰值−3×ATR14) 即离场，按止损价与当日收盘孰劣成交（跳空劣化），或趋势条件失效按收盘离场",
			"sizing":        fmt.Sprintf("min(1, %.2f/20与60日年化波动均值)，入场时锁定", quantVolTarget),
			"cost":          fmt.Sprintf("往返 %.2f%%（积存金点差+摩擦假设）", quantCostRT*100),
			"fill":          "入场/趋势离场按收盘价成交；止损离场按日内止损价（跳空按当日收盘孰劣），均未计滑点",
			"rf":            fmt.Sprintf("%.1f%%", quantRF*100),
			"params_note":   "参数先验固定，不做寻优；训练/样本外分段仅用于稳健性检验",
			"walkforward":   fmt.Sprintf("滚动样本外窗口：暖机 %d 根、每窗 %d 个交易日、窗口不重叠；参数固定不寻优；窗口独立空仓起步，策略与买入持有同点起算，窗口末强制平仓并计入统计", quantWFWarmupBars, quantWFTestBars),
			"sensitivity":   "单参数邻域扰动（EMA 快慢线、止损/移损 ATR 倍数、波动目标、往返成本），全样本同口径回测 + 逐窗正收益数 + 盈亏平衡成本",
			"score_rule_bt": "评分规则回测：对实盘实际使用的 6 项评分规则（≥5 入场、<3 离场、3–4 持有，不含 BTC 旁证）做 T+1 全样本回测，暖机 210 根（EMA200），止损与趋势回测同口径；用于核对「被交易的规则」本身的样本表现，与均线交叉回测互为印证",
		},
		JD:          jdDim,
		Context:     mctx,
		Report:      report,
		Assumptions: assumptions,
		Risks:       risks,
		Warnings:    warnings,
		Disclaimer:  AIDisclaimer,
	}, nil
}
