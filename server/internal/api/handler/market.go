package handler

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/market"
)

// MarketHandler 实盘看盘：代理数字资产公开行情 + 复用现有 AI 配置做盘面分析。
// 只提供分析与数据接口，不提供下单、仓位或自动交易能力。
type MarketHandler struct {
	svc        *market.Service
	ai         *AI
	jd         *JDFinance          // 平台实盘数据源（可为 nil：不接入该维度）
	monitor    *GoldMonitor        // 全局积存金监控（可为 nil）：量化请求会把输入回灌给它做定时分析
	goldPublic *goldPublicProvider // 积存金独立公开行情（不依赖外部实体）
	mu         sync.Mutex
	jobs       map[string]*market.AIJobState
	quantCache map[string]quantCacheEntry
}

func NewMarketHandler(svc *market.Service, ai *AI) *MarketHandler {
	return &MarketHandler{
		svc:        svc,
		ai:         ai,
		goldPublic: newGoldPublicProvider(),
		jobs:       make(map[string]*market.AIJobState),
	}
}

// SetMonitor 注入全局积存金监控器（路由组装阶段调用一次）。
// 作用是让「App 上报的量化输入（含持仓/成本）」也能被后台定时分析复用。
func (h *MarketHandler) SetMonitor(m *GoldMonitor) { h.monitor = m }

// SetJDSource 注入平台数据源（路由组装阶段调用一次；nil 表示不接入）。
func (h *MarketHandler) SetJDSource(jd *JDFinance) { h.jd = jd }

// jdQuantSource 取当前账号的平台实盘数据；未配置/失败时返回 nil 并记录日志，
// 量化分析按「无该维度」继续，不影响原有结论。
func (h *MarketHandler) jdQuantSource(ctx context.Context, username string) *market.QuantJDInput {
	if h.jd == nil || strings.TrimSpace(username) == "" {
		return nil
	}
	sctx, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	src, warn := h.jd.QuantSource(sctx, username)
	if warn != "" {
		slog.Warn("market quant: jd source unavailable", "user", username, "reason", warn)
	}
	return src
}

func marketJobKey(user, symbol, interval string) string {
	return user + "|" + symbol + "|" + interval
}

func cloneAIJob(src *market.AIJobState) *market.AIJobState {
	if src == nil {
		return nil
	}
	cp := *src
	if src.Analysis != nil {
		a := *src.Analysis
		if src.Analysis.Scenarios != nil {
			a.Scenarios = append([]string(nil), src.Analysis.Scenarios...)
		}
		if src.Analysis.Risks != nil {
			a.Risks = append([]string(nil), src.Analysis.Risks...)
		}
		cp.Analysis = &a
	}
	return &cp
}

func writeMarketError(w http.ResponseWriter, err error) {
	var me *market.Error
	if errors.As(err, &me) {
		WriteErr(w, me.Status, me.Code, me.Message)
		return
	}
	if errors.Is(err, context.DeadlineExceeded) {
		WriteErr(w, 504, "market_timeout", "行情请求超时，请稍后重试")
		return
	}
	WriteErr(w, 502, "market_upstream", "行情服务请求失败："+err.Error())
}

// Symbols GET /market/symbols 返回预置品种、周期与说明。
func (h *MarketHandler) Symbols(w http.ResponseWriter, r *http.Request) {
	WriteJSON(w, 200, map[string]any{
		"presets":    market.Presets,
		"intervals":  market.Intervals,
		"source":     "binance",
		"disclaimer": market.AIDisclaimer,
	})
}

// Bars GET /market/bars?symbol=&interval=&limit=
func (h *MarketHandler) Bars(w http.ResponseWriter, r *http.Request) {
	symbol := r.URL.Query().Get("symbol")
	interval := r.URL.Query().Get("interval")
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	res, err := h.svc.GetBars(r.Context(), symbol, interval, limit)
	if err != nil {
		writeMarketError(w, err)
		return
	}
	WriteJSON(w, 200, res)
}

// State GET /market/state?symbol=&interval=&flow=1&heat=0 看盘聚合快照（含当前用户的 AI 分析状态）。
func (h *MarketHandler) State(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	includeFlow := q.Get("flow") != "0"
	includeHeat := q.Get("heat") == "1"
	res, err := h.svc.GetState(r.Context(), q.Get("symbol"), q.Get("interval"), includeFlow, includeHeat)
	if err != nil {
		writeMarketError(w, err)
		return
	}
	res.AI = h.currentJob(rUsername(r), res.Symbol, res.Interval)
	WriteJSON(w, 200, res)
}

// Price GET /market/price?symbol= 轻量最新价与 24h 涨跌（用于黄金对比等场景）。
func (h *MarketHandler) Price(w http.ResponseWriter, r *http.Request) {
	sym, err := market.NormalizeSymbol(r.URL.Query().Get("symbol"))
	if err != nil {
		writeMarketError(w, err)
		return
	}
	price, change, err := h.svc.GetQuote(r.Context(), sym)
	if err != nil {
		writeMarketError(w, err)
		return
	}
	WriteJSON(w, 200, map[string]any{
		"symbol":         sym,
		"price":          price,
		"change_24h_pct": change,
		"as_of_ms":       time.Now().UnixMilli(),
	})
}

// Heat GET /market/heat?symbol=&col_sec=60&minutes=120 挂单热力图 + 成交量分布。
func (h *MarketHandler) Heat(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	colSec, _ := strconv.Atoi(q.Get("col_sec"))
	minutes, _ := strconv.Atoi(q.Get("minutes"))
	res, err := h.svc.GetHeat(r.Context(), q.Get("symbol"), colSec, minutes)
	if err != nil {
		writeMarketError(w, err)
		return
	}
	WriteJSON(w, 200, res)
}

// standaloneGold 组装独立于外部实体的积存金输入：服务端自行拉取公开报价/分时/日线与对比参考，
// 平台账户凭证仅用于补充持仓与成交，不配置也不影响分析。
func (h *MarketHandler) standaloneGold(ctx context.Context, user, interval string, manualHoldings, manualCost *float64, now time.Time) (*goldStandaloneData, *market.QuantJDInput, error) {
	data, err := h.goldPublic.load(ctx, interval, now)
	if err != nil {
		return nil, nil, err
	}
	account := h.jdQuantSource(ctx, user)
	jd := mergeGoldJDSource(account, data.PublicJD, data.Input.Price, manualHoldings, manualCost)
	applyGoldPositionToInput(data.Input, jd, manualHoldings, manualCost)
	validated, err := market.ValidateHAGoldInput(data.Input)
	if err != nil {
		return nil, nil, err
	}
	data.Input = validated
	return data, jd, nil
}

// GoldQuote GET /market/gold/quote?interval= 返回积存金独立行情与聚合 K 线（不依赖外部实体）。
func (h *MarketHandler) GoldQuote(w http.ResponseWriter, r *http.Request) {
	interval, err := market.NormalizeInterval(r.URL.Query().Get("interval"))
	if err != nil {
		writeMarketError(w, err)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 18*time.Second)
	defer cancel()
	data, err := h.goldPublic.load(ctx, interval, time.Now())
	if err != nil {
		if errors.Is(err, context.DeadlineExceeded) {
			WriteErr(w, 504, "market_timeout", "积存金行情请求超时，请稍后重试")
			return
		}
		WriteErr(w, 502, "market_upstream", "积存金公开行情暂不可用："+err.Error())
		return
	}
	WriteJSON(w, 200, data.Response)
}

// AIAnalyze POST /market/ai/analyze {symbol, interval} 或 {source:"ha", interval, holdings_grams, cost_price} 启动异步盘面分析任务。
// 积存金来源由服务端自行拉取公开行情，不再依赖客户端上报的外部实体快照。
// 模型耗时较长，因此立即返回 running 状态，客户端轮询 /market/ai/status。
func (h *MarketHandler) AIAnalyze(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Symbol        string              `json:"symbol"`
		Interval      string              `json:"interval"`
		Source        string              `json:"source"`
		HoldingsGrams *float64            `json:"holdings_grams"`
		CostPrice     *float64            `json:"cost_price"`
		HA            *market.HAGoldInput `json:"ha"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	isHA := strings.EqualFold(strings.TrimSpace(body.Source), "ha")
	var (
		sym     string
		iv      string
		haIn    *market.HAGoldInput
		jdIn    *market.QuantJDInput
		manualH *float64
		manualC *float64
		err     error
	)
	if isHA {
		iv = strings.TrimSpace(body.Interval)
		if iv == "" && body.HA != nil {
			iv = body.HA.Interval
		}
		iv, err = market.NormalizeInterval(iv)
		if err != nil {
			writeMarketError(w, err)
			return
		}
		manualH = positiveOrNil(body.HoldingsGrams)
		manualC = positiveOrNil(body.CostPrice)
		if manualH == nil && body.HA != nil {
			manualH = positiveOrNil(body.HA.HoldingsGrams)
		}
		if manualC == nil && body.HA != nil {
			manualC = positiveOrNil(body.HA.CostPrice)
		}
		sym = market.HAGoldSymbol()
	} else {
		sym, err = market.NormalizeSymbol(body.Symbol)
		if err != nil {
			writeMarketError(w, err)
			return
		}
		iv, err = market.NormalizeInterval(body.Interval)
		if err != nil {
			writeMarketError(w, err)
			return
		}
	}
	user := rUsername(r)
	ctx := r.Context()
	cfg, _ := h.ai.resolveConfigFor(ctx, user)
	if strings.TrimSpace(cfg.APIKey) == "" {
		WriteErr(w, 400, "ai_not_configured", "请先在「设置 → AI」配置 API Key（或由管理员配置全局 AI）")
		return
	}
	if strings.TrimSpace(cfg.Model) == "" {
		WriteErr(w, 400, "ai_not_configured", "请先在「设置 → AI」配置模型名称")
		return
	}
	if isHA {
		gctx, cancel := context.WithTimeout(ctx, 18*time.Second)
		data, jd, gerr := h.standaloneGold(gctx, user, iv, manualH, manualC, time.Now())
		cancel()
		if gerr != nil {
			if errors.Is(gerr, context.DeadlineExceeded) {
				WriteErr(w, 504, "market_timeout", "积存金行情请求超时，请稍后重试")
				return
			}
			WriteErr(w, 502, "market_upstream", "积存金公开行情暂不可用："+gerr.Error())
			return
		}
		haIn, jdIn = data.Input, jd
	}

	key := marketJobKey(user, sym, iv)
	now := time.Now().UnixMilli()
	h.mu.Lock()
	if existing, ok := h.jobs[key]; ok && existing.Status == "running" {
		cp := cloneAIJob(existing)
		h.mu.Unlock()
		WriteJSON(w, 200, cp)
		return
	}
	job := &market.AIJobState{
		Status:      "running",
		Symbol:      sym,
		Interval:    iv,
		StartedAtMs: now,
		Disclaimer:  market.AIDisclaimer,
	}
	h.jobs[key] = job
	// 清理已完成超过 2 小时的任务，防止内存长期增长。
	for k, v := range h.jobs {
		if v.Status != "running" && v.FinishedAtMs > 0 && now-v.FinishedAtMs > 2*3600*1000 {
			delete(h.jobs, k)
		}
	}
	h.mu.Unlock()

	if isHA {
		go h.runAnalysisHA(context.Background(), user, key, haIn, jdIn)
	} else {
		go h.runAnalysis(context.Background(), user, key, sym, iv)
	}
	WriteJSON(w, 200, cloneAIJob(job))
}

func (h *MarketHandler) runAnalysisHA(parent context.Context, user, key string, in *market.HAGoldInput, jd *market.QuantJDInput) {
	ctx, cancel := context.WithTimeout(parent, 150*time.Second)
	defer cancel()

	fail := func(msg string) {
		h.mu.Lock()
		if job := h.jobs[key]; job != nil {
			job.Status = "error"
			job.Error = msg
			job.FinishedAtMs = time.Now().UnixMilli()
			job.Disclaimer = market.AIDisclaimer
		}
		h.mu.Unlock()
	}

	// 先算确定性量化决策并注入上下文，让 AI 的入场/止损/止盈参考与量化卡片同源。
	var quant *market.QuantResult
	qctx, qcancel := context.WithTimeout(ctx, 30*time.Second)
	if res, qerr := h.svc.QuantGold(qctx, in, jd); qerr == nil {
		quant = res
	} else {
		slog.Warn("market ai: quant decision for HA context unavailable", "err", qerr.Error())
	}
	qcancel()
	contextText := market.BuildHAGoldContext(in, quant)
	messages := market.BuildHAGoldMessages(in, quant)
	raw, err := h.ai.CompleteByUser(ctx, user, messages, 0.25)
	if err != nil {
		fail(err.Error())
		return
	}
	analysis := market.ParseAIResponse(raw)

	h.mu.Lock()
	if job := h.jobs[key]; job != nil {
		job.Status = "done"
		job.Analysis = analysis
		job.ContextText = contextText
		job.FinishedAtMs = time.Now().UnixMilli()
		job.Disclaimer = market.AIDisclaimer
	}
	h.mu.Unlock()
}

func (h *MarketHandler) runAnalysis(parent context.Context, user, key, symbol, interval string) {
	ctx, cancel := context.WithTimeout(parent, 150*time.Second)
	defer cancel()

	fail := func(msg string) {
		h.mu.Lock()
		if job := h.jobs[key]; job != nil {
			job.Status = "error"
			job.Error = msg
			job.FinishedAtMs = time.Now().UnixMilli()
			job.Disclaimer = market.AIDisclaimer
		}
		h.mu.Unlock()
	}

	state, err := h.svc.GetState(ctx, symbol, interval, true, true)
	if err != nil {
		fail("获取盘面数据失败：" + err.Error())
		return
	}
	contextText := market.BuildMarketContext(state)
	messages := market.BuildAIMessages(state)
	raw, err := h.ai.CompleteByUser(ctx, user, messages, 0.25)
	if err != nil {
		fail(err.Error())
		return
	}
	analysis := market.ParseAIResponse(raw)

	h.mu.Lock()
	if job := h.jobs[key]; job != nil {
		job.Status = "done"
		job.Analysis = analysis
		job.ContextText = contextText
		job.FinishedAtMs = time.Now().UnixMilli()
		job.Disclaimer = market.AIDisclaimer
	}
	h.mu.Unlock()
}

// AIStatus GET /market/ai/status?symbol=&interval= 查询当前用户的盘面分析任务状态。
func (h *MarketHandler) AIStatus(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	sym, err := market.NormalizeSymbol(q.Get("symbol"))
	if err != nil {
		writeMarketError(w, err)
		return
	}
	iv, err := market.NormalizeInterval(q.Get("interval"))
	if err != nil {
		writeMarketError(w, err)
		return
	}
	job := h.currentJob(rUsername(r), sym, iv)
	if job == nil {
		job = &market.AIJobState{Status: "idle", Symbol: sym, Interval: iv, Disclaimer: market.AIDisclaimer}
	}
	WriteJSON(w, 200, job)
}

func (h *MarketHandler) currentJob(user, symbol, interval string) *market.AIJobState {
	h.mu.Lock()
	defer h.mu.Unlock()
	job := h.jobs[marketJobKey(user, symbol, interval)]
	if job == nil {
		return nil
	}
	cp := cloneAIJob(job)
	if job.Status == "running" {
		cp.Analysis = nil
		cp.ContextText = ""
	}
	if cp.Disclaimer == "" {
		cp.Disclaimer = market.AIDisclaimer
	}
	return cp
}

// QuantGold POST /market/quant/gold {interval, holdings_grams?, cost_price?, refresh:bool}
// 积存金量化决策（确定性计算，无 AI）。行情由服务端公开接口独立获取，不依赖外部实体；
// 请求中的持仓/成本仅作为账户未配置时的可选补充。
// 同步返回：指标/相关性/数字资产资金流/打分/回测/买卖价位，全部中间量可追溯。
func (h *MarketHandler) QuantGold(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Interval      string              `json:"interval"`
		HoldingsGrams *float64            `json:"holdings_grams"`
		CostPrice     *float64            `json:"cost_price"`
		Refresh       bool                `json:"refresh"`
		HA            *market.HAGoldInput `json:"ha"` // 兼容旧客户端，仅读取周期与手动持仓
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	interval := strings.TrimSpace(body.Interval)
	if interval == "" && body.HA != nil {
		interval = body.HA.Interval
	}
	interval, err := market.NormalizeInterval(interval)
	if err != nil {
		writeMarketError(w, err)
		return
	}
	manualH := positiveOrNil(body.HoldingsGrams)
	manualC := positiveOrNil(body.CostPrice)
	if manualH == nil && body.HA != nil {
		manualH = positiveOrNil(body.HA.HoldingsGrams)
	}
	if manualC == nil && body.HA != nil {
		manualC = positiveOrNil(body.HA.CostPrice)
	}
	user := rUsername(r)
	cacheKey := user + "|" + interval
	h.mu.Lock()
	if h.quantCache == nil {
		h.quantCache = make(map[string]quantCacheEntry)
	}
	if !body.Refresh {
		if ent, ok := h.quantCache[cacheKey]; ok && time.Now().Before(ent.expires) {
			h.mu.Unlock()
			WriteJSON(w, 200, ent.result)
			return
		}
	}
	h.mu.Unlock()
	ctx, cancel := context.WithTimeout(r.Context(), 40*time.Second)
	defer cancel()
	data, jd, err := h.standaloneGold(ctx, user, interval, manualH, manualC, time.Now())
	if err != nil {
		if errors.Is(err, context.DeadlineExceeded) {
			WriteErr(w, 504, "market_timeout", "积存金行情请求超时，请稍后重试")
			return
		}
		WriteErr(w, 502, "market_upstream", "积存金公开行情暂不可用："+err.Error())
		return
	}
	if h.monitor != nil {
		// 回灌输入：后台定时分析复用其持仓/成本口径，行情本身仍由后台独立获取。
		h.monitor.SetLastInput(data.Input)
	}
	res, err := h.svc.QuantGold(ctx, data.Input, jd)
	if err != nil {
		writeMarketError(w, err)
		return
	}
	h.mu.Lock()
	h.quantCache[cacheKey] = quantCacheEntry{expires: time.Now().Add(5 * time.Minute), result: res}
	h.mu.Unlock()
	WriteJSON(w, 200, res)
}

type quantCacheEntry struct {
	expires time.Time
	result  *market.QuantResult
}
