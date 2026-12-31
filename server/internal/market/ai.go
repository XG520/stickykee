package market

import (
	"encoding/json"
	"fmt"
	"math"
	"sort"
	"strconv"
	"strings"
	"time"
)

// AIAnalysis 模型返回的结构化盘面分析（只做分析，不产生交易指令）。
type AIAnalysis struct {
	Cycle       string   `json:"cycle"`
	Bias        string   `json:"bias"`
	Action      string   `json:"action"`
	Summary     string   `json:"summary"`
	Support     *float64 `json:"support,omitempty"`
	Resistance  *float64 `json:"resistance,omitempty"`
	EntryZone   *float64 `json:"entry_zone,omitempty"`
	StopLoss    *float64 `json:"stop_loss,omitempty"`
	TakeProfit1 *float64 `json:"take_profit_1,omitempty"`
	TakeProfit2 *float64 `json:"take_profit_2,omitempty"`
	RiskReward  *float64 `json:"risk_reward,omitempty"`
	Scenarios   []string `json:"scenarios,omitempty"`
	Risks       []string `json:"risks,omitempty"`
	Raw         string   `json:"raw,omitempty"`
	Parsed      bool     `json:"parsed,omitempty"`
}

// AIJobState 盘面 AI 分析任务状态（按用户 + 品种 + 周期隔离）。
type AIJobState struct {
	Status       string      `json:"status"` // idle | running | done | error
	Symbol       string      `json:"symbol,omitempty"`
	Interval     string      `json:"interval,omitempty"`
	StartedAtMs  int64       `json:"started_at_ms,omitempty"`
	FinishedAtMs int64       `json:"finished_at_ms,omitempty"`
	Analysis     *AIAnalysis `json:"analysis,omitempty"`
	Error        string      `json:"error,omitempty"`
	ContextText  string      `json:"context_text,omitempty"`
	Disclaimer   string      `json:"disclaimer,omitempty"`
}

// AI disclaimer 文案，随结果一起返回前端展示。
const AIDisclaimer = "分析仅基于公开行情数据自动生成，仅供研究参考，不构成投资建议；系统不会自动下单或执行交易。"

// BuildMarketContext 把行情快照整理为给模型的中文上下文，控制长度并保留关键结构。
func BuildMarketContext(state *StateResult) string {
	if state == nil {
		return ""
	}
	var b strings.Builder
	fmt.Fprintf(&b, "标的：%s（%s）\n", state.Symbol, state.Name)
	fmt.Fprintf(&b, "主周期：%s，大周期：%s\n", state.Interval, state.BigInterval)
	fmt.Fprintf(&b, "最新价：%s", formatNum(state.Price))
	if state.Change24hPct != nil {
		fmt.Fprintf(&b, "，24h涨跌：%+.2f%%", *state.Change24hPct)
	}
	fmt.Fprintf(&b, "，本周期涨跌：%+.2f%%\n", state.ChangePct)
	ind := state.Indicators
	fmt.Fprintf(&b, "技术指标（已收盘K线）：ATR14=%s，EMA20=%s，MA5=%s，MA10=%s，市场周期=%s，支撑=%s，阻力=%s，ATR/价格=%.2f%%\n",
		formatNum(ind.ATR), formatNum(ind.EMA20), formatNum(ind.MA5), formatNum(ind.MA10),
		ind.MarketCycle, formatNum(ind.Support), formatNum(ind.Resistance), ind.VolatilityPct)

	bars := state.Bars
	if len(bars) > 30 {
		bars = bars[len(bars)-30:]
	}
	if len(bars) > 0 {
		fmt.Fprintf(&b, "\n最近 %d 根已收盘 K 线（t=UTC秒, open, high, low, close, volume）：\n", len(bars))
		for _, c := range bars {
			fmt.Fprintf(&b, "%d,%s,%s,%s,%s,%s\n", c.T, formatNum(c.Open), formatNum(c.High), formatNum(c.Low), formatNum(c.Close), formatNum(c.Volume))
		}
	}
	if state.BigIndicators != nil {
		bi := *state.BigIndicators
		fmt.Fprintf(&b, "\n大周期 %s：EMA20=%s，ATR14=%s，市场周期=%s，支撑=%s，阻力=%s\n",
			state.BigInterval, formatNum(bi.EMA20), formatNum(bi.ATR), bi.MarketCycle, formatNum(bi.Support), formatNum(bi.Resistance))
	}
	big := state.BigBars
	if len(big) > 12 {
		big = big[len(big)-12:]
	}
	if len(big) > 0 {
		closes := make([]string, 0, len(big))
		for _, c := range big {
			closes = append(closes, formatNum(c.Close))
		}
		fmt.Fprintf(&b, "大周期最近 %d 根收盘：%s\n", len(big), strings.Join(closes, ", "))
	}
	if state.Orderflow != nil {
		of := state.Orderflow
		if of.Text != "" {
			b.WriteString("\n衍生品结构（币安公开数据）：\n")
			b.WriteString(of.Text)
			b.WriteString("\n")
		}
		if len(of.Warnings) > 0 {
			fmt.Fprintf(&b, "衍生品数据缺失提示：%s\n", strings.Join(of.Warnings, "；"))
		}
	}
	if state.Heat != nil {
		if p := state.Heat.Profile; p != nil {
			loc := "价值区内"
			if state.Price > p.VAH {
				loc = "价值区上方"
			} else if state.Price < p.VAL {
				loc = "价值区下方"
			}
			fmt.Fprintf(&b, "\n成交量分布估算（%dh，量沿高低价均摊）：POC=%s，VAH=%s，VAL=%s，现价位置=%s\n",
				p.Hours, formatNum(p.POC), formatNum(p.VAH), formatNum(p.VAL), loc)
		}
		if walls := heatWallSummary(state.Heat, state.Price); walls != "" {
			fmt.Fprintf(&b, "挂单热力图重心（最近采样）：%s\n", walls)
		}
	}
	fmt.Fprintf(&b, "\n数据时间：%s（UTC）\n", time.UnixMilli(state.AsOfMs).UTC().Format("2006-01-02 15:04"))
	return b.String()
}

func heatWallSummary(h *HeatPayload, price float64) string {
	if h == nil || len(h.Columns) == 0 || h.Bin <= 0 {
		return ""
	}
	last := h.Columns[len(h.Columns)-1]
	type wall struct {
		price float64
		qty   float64
		side  string
	}
	walls := make([]wall, 0, len(last.Cells))
	for _, c := range last.Cells {
		if len(c) < 2 || c[1] == 0 {
			continue
		}
		p := (c[0] + 0.5) * h.Bin
		side := "买盘"
		if c[1] < 0 {
			side = "卖盘"
		}
		walls = append(walls, wall{price: p, qty: math.Abs(c[1]), side: side})
	}
	sort.Slice(walls, func(i, j int) bool { return walls[i].qty > walls[j].qty })
	if len(walls) > 5 {
		walls = walls[:5]
	}
	parts := make([]string, 0, len(walls))
	for _, w := range walls {
		dist := ""
		if price > 0 {
			dist = fmt.Sprintf("（距现价 %+.2f%%）", (w.price/price-1)*100)
		}
		parts = append(parts, fmt.Sprintf("%s %s 量=%.4g%s", formatNum(w.price), w.side, w.qty, dist))
	}
	return strings.Join(parts, "；")
}

func formatNum(v float64) string {
	if math.IsNaN(v) || math.IsInf(v, 0) {
		return "-"
	}
	abs := math.Abs(v)
	switch {
	case abs >= 1000:
		return fmt.Sprintf("%.2f", v)
	case abs >= 1:
		return fmt.Sprintf("%.4g", v)
	case abs >= 0.0001:
		return fmt.Sprintf("%.6g", v)
	default:
		return fmt.Sprintf("%.8g", v)
	}
}

// BuildAIMessages 构造 OpenAI 兼容 chat 消息。
func BuildAIMessages(state *StateResult) []map[string]any {
	system := "你是一名严谨的市场盘面分析助手。仅依据给定的公开行情数据做技术面与衍生品结构分析；" +
		"不承诺收益、不输出自动下单或交易执行指令，所有价位仅供观察参考，不构成投资建议。\n" +
		"请只输出一个 JSON 对象（不要 markdown 代码块），字段如下：\n" +
		"cycle：极速上涨/上涨通道/震荡区间/下跌通道/极速下跌 之一；\n" +
		"bias：偏多/偏空/震荡 之一；\n" +
		"action：观望等待/等待回踩/等待突破/区间高抛低吸 之一；\n" +
		"summary：80-160 字中文盘面总结；\n" +
		"support、resistance、entry_zone、stop_loss、take_profit_1、take_profit_2、risk_reward：数字或 null（entry_zone 若为区间请输出中值或 [下沿, 上沿]）；\n" +
		"scenarios：2-3 条中文情景推演字符串数组；\n" +
		"risks：2-3 条中文风险提示字符串数组（如数据缺失、波动放大、突发消息）。\n" +
		"不要输出仓位数量、杠杆倍数或任何下单指令。"
	user := "请分析以下盘面数据：\n\n" + BuildMarketContext(state) +
		"\n要求：只输出上述 JSON 对象；若数据缺失请在 risks 中说明，不要臆造数据。"
	return []map[string]any{
		{"role": "system", "content": system},
		{"role": "user", "content": user},
	}
}

// ParseAIResponse 从模型输出中提取 JSON；解析失败时保留原文作为 summary，避免整次分析丢失。
// 模型偶尔会把 entry_zone 输出成区间数组或把数字写成字符串，这里做容错归一，
// 区间取中值作为单值参考，避免整段 JSON 因类型不匹配而解析失败。
func ParseAIResponse(raw string) *AIAnalysis {
	text := strings.TrimSpace(raw)
	start := strings.Index(text, "{")
	end := strings.LastIndex(text, "}")
	if start >= 0 && end > start {
		var m map[string]any
		if err := json.Unmarshal([]byte(text[start:end+1]), &m); err == nil && m != nil {
			a := &AIAnalysis{
				Cycle:       asText(m["cycle"]),
				Bias:        asText(m["bias"]),
				Action:      asText(m["action"]),
				Summary:     asText(m["summary"]),
				Support:     asNumber(m["support"]),
				Resistance:  asNumber(m["resistance"]),
				EntryZone:   asNumber(m["entry_zone"]),
				StopLoss:    asNumber(m["stop_loss"]),
				TakeProfit1: asNumber(m["take_profit_1"]),
				TakeProfit2: asNumber(m["take_profit_2"]),
				RiskReward:  asNumber(m["risk_reward"]),
				Scenarios:   asTextList(m["scenarios"]),
				Risks:       asTextList(m["risks"]),
				Raw:         raw,
				Parsed:      true,
			}
			if a.Summary == "" && a.Cycle == "" && a.Bias == "" && a.Action == "" {
				a.Summary = text
			}
			normalizeAnalysis(a)
			return a
		}
	}
	return &AIAnalysis{Summary: text, Raw: raw, Parsed: false}
}

// asText 把模型字段转为字符串；数组以顿号拼接，数字保留基本文本。
func asText(v any) string {
	switch x := v.(type) {
	case string:
		return strings.TrimSpace(x)
	case []any:
		parts := make([]string, 0, len(x))
		for _, it := range x {
			if s := asText(it); s != "" {
				parts = append(parts, s)
			}
		}
		return strings.Join(parts, "、")
	case float64:
		return strings.TrimRight(strings.TrimRight(fmt.Sprintf("%.8f", x), "0"), ".")
	default:
		return ""
	}
}

// asTextList 兼容字符串数组、单个字符串与换行分隔文本。
func asTextList(v any) []string {
	switch x := v.(type) {
	case []any:
		out := make([]string, 0, len(x))
		for _, it := range x {
			if s := asText(it); s != "" {
				out = append(out, s)
			}
		}
		return out
	case string:
		raw := strings.TrimSpace(x)
		if raw == "" {
			return nil
		}
		lines := strings.Split(raw, "\n")
		out := make([]string, 0, len(lines))
		for _, ln := range lines {
			s := strings.TrimSpace(strings.TrimLeft(strings.TrimSpace(ln), "-•*0123456789.、 "))
			if s != "" {
				out = append(out, s)
			}
		}
		return out
	default:
		return nil
	}
}

// asNumber 兼容数字、数字字符串与区间数组；区间取中值。
func asNumber(v any) *float64 {
	switch x := v.(type) {
	case float64:
		if math.IsNaN(x) || math.IsInf(x, 0) {
			return nil
		}
		return &x
	case string:
		s := strings.TrimSpace(x)
		s = strings.NewReplacer(",", "", "，", "", "¥", "", "$", "", "%", "").Replace(s)
		f, err := strconv.ParseFloat(s, 64)
		if err != nil || math.IsNaN(f) || math.IsInf(f, 0) {
			return nil
		}
		return &f
	case []any:
		vals := make([]float64, 0, len(x))
		for _, it := range x {
			if p := asNumber(it); p != nil {
				vals = append(vals, *p)
			}
		}
		if len(vals) == 0 {
			return nil
		}
		lo, hi := vals[0], vals[0]
		sum := 0.0
		for _, n := range vals {
			if n < lo {
				lo = n
			}
			if n > hi {
				hi = n
			}
			sum += n
		}
		// 两元区间取中值；更多元素时同样取中值语义的均值。
		var mid float64
		if len(vals) == 2 {
			mid = (lo + hi) / 2
		} else {
			mid = sum / float64(len(vals))
		}
		return &mid
	default:
		return nil
	}
}

// HAGoldReference 黄金对比参考数据（由客户端从 HA 传感器与数字资产市场报价整理）。
type HAGoldReference struct {
	XAUUSDTPrice     *float64 `json:"xauusdt_price,omitempty"`
	XAUUSDTChangePct *float64 `json:"xauusdt_change_pct,omitempty"`
	ImpliedUSDCNY    *float64 `json:"implied_usd_cny,omitempty"`
	XAUCnyPerGram    *float64 `json:"xau_cny_per_gram,omitempty"`
	SpreadVsXauCny   *float64 `json:"spread_vs_xau_cny,omitempty"`
	SpreadVsXauPct   *float64 `json:"spread_vs_xau_pct,omitempty"`
	GoldTDPrice      *float64 `json:"gold_td_price,omitempty"`
	GoldTDChangePct  *float64 `json:"gold_td_change_pct,omitempty"`
	SpreadVsTd       *float64 `json:"spread_vs_td,omitempty"`
	SpreadVsTdPct    *float64 `json:"spread_vs_td_pct,omitempty"`
	DXYPrice         *float64 `json:"dxy_price,omitempty"`
	DXYChangePct     *float64 `json:"dxy_change_pct,omitempty"`
}

// HAGoldInput 客户端上报的 HA 积存金实盘快照；只用于 AI 分析与提醒，不含任何交易指令。
type HAGoldInput struct {
	EntityID      string           `json:"entity_id"`
	Name          string           `json:"name"`
	Unit          string           `json:"unit"`
	Price         float64          `json:"price"`
	PrevClose     *float64         `json:"prev_close,omitempty"`
	ChangePct     *float64         `json:"change_pct,omitempty"`
	ChangeAmount  *float64         `json:"change_amount,omitempty"`
	UpdatedAtMs   int64            `json:"updated_at_ms,omitempty"`
	Interval      string           `json:"interval"`
	Bars          []Candle         `json:"bars,omitempty"`
	BigInterval   string           `json:"big_interval,omitempty"`
	BigBars       []Candle         `json:"big_bars,omitempty"`
	HoldingsGrams *float64         `json:"holdings_grams,omitempty"`
	CostPrice     *float64         `json:"cost_price,omitempty"`
	Reference     *HAGoldReference `json:"reference,omitempty"`
}

const haGoldSymbol = "HAJDJCJ"

// ValidateHAGoldInput 校验并裁剪客户端上报的 HA 数据，避免异常数值或超长内容进入模型上下文。
func ValidateHAGoldInput(in *HAGoldInput) (*HAGoldInput, error) {
	if in == nil {
		return nil, badRequest("缺少积存金行情数据")
	}
	if math.IsNaN(in.Price) || math.IsInf(in.Price, 0) || in.Price <= 0 || in.Price > 1e9 {
		return nil, badRequest("积存金价格数据无效")
	}
	out := &HAGoldInput{
		EntityID:    clipRunes(strings.TrimSpace(in.EntityID), 120),
		Name:        clipRunes(strings.TrimSpace(in.Name), 60),
		Unit:        clipRunes(strings.TrimSpace(in.Unit), 20),
		Price:       in.Price,
		UpdatedAtMs: in.UpdatedAtMs,
		Interval:    in.Interval,
		BigInterval: clipRunes(strings.TrimSpace(in.BigInterval), 10),
	}
	iv, err := NormalizeInterval(in.Interval)
	if err != nil {
		return nil, err
	}
	out.Interval = iv
	if out.Name == "" {
		out.Name = "京东黄金·积存金"
	}
	if out.Unit == "" {
		out.Unit = "元/克"
	}
	out.PrevClose = validPositive(in.PrevClose)
	out.ChangeAmount = validFinite(in.ChangeAmount)
	out.ChangePct = validFinite(in.ChangePct)
	out.HoldingsGrams = validPositive(in.HoldingsGrams)
	out.CostPrice = validPositive(in.CostPrice)
	out.Bars = cleanCandles(in.Bars, 120)
	out.BigBars = cleanCandles(in.BigBars, 80)
	if in.Reference != nil {
		r := &HAGoldReference{
			XAUUSDTPrice:     validPositive(in.Reference.XAUUSDTPrice),
			XAUUSDTChangePct: validFinite(in.Reference.XAUUSDTChangePct),
			ImpliedUSDCNY:    validPositive(in.Reference.ImpliedUSDCNY),
			XAUCnyPerGram:    validPositive(in.Reference.XAUCnyPerGram),
			SpreadVsXauCny:   validFinite(in.Reference.SpreadVsXauCny),
			SpreadVsXauPct:   validFinite(in.Reference.SpreadVsXauPct),
			GoldTDPrice:      validPositive(in.Reference.GoldTDPrice),
			GoldTDChangePct:  validFinite(in.Reference.GoldTDChangePct),
			SpreadVsTd:       validFinite(in.Reference.SpreadVsTd),
			SpreadVsTdPct:    validFinite(in.Reference.SpreadVsTdPct),
			DXYPrice:         validPositive(in.Reference.DXYPrice),
			DXYChangePct:     validFinite(in.Reference.DXYChangePct),
		}
		out.Reference = r
	}
	return out, nil
}

// HAGoldSymbol 返回 HA 积存金分析任务使用的内部品种代码。
func HAGoldSymbol() string { return haGoldSymbol }

func clipRunes(s string, max int) string {
	r := []rune(s)
	if len(r) <= max {
		return s
	}
	return string(r[:max])
}

func validFinite(p *float64) *float64 {
	if p == nil || math.IsNaN(*p) || math.IsInf(*p, 0) {
		return nil
	}
	v := *p
	return &v
}

func validPositive(p *float64) *float64 {
	if p == nil || math.IsNaN(*p) || math.IsInf(*p, 0) || *p <= 0 {
		return nil
	}
	v := *p
	return &v
}

func cleanCandles(in []Candle, limit int) []Candle {
	if len(in) == 0 {
		return nil
	}
	out := make([]Candle, 0, len(in))
	for _, c := range in {
		if c.T <= 0 || math.IsNaN(c.Close) || c.Close <= 0 || math.IsInf(c.Close, 0) {
			continue
		}
		o, h, l := c.Open, c.High, c.Low
		if o <= 0 || math.IsNaN(o) || math.IsInf(o, 0) {
			o = c.Close
		}
		if h < math.Max(o, c.Close) || math.IsNaN(h) || math.IsInf(h, 0) {
			h = math.Max(o, c.Close)
		}
		if l <= 0 || l > math.Min(o, c.Close) || math.IsNaN(l) || math.IsInf(l, 0) {
			l = math.Min(o, c.Close)
		}
		vol := c.Volume
		if vol < 0 || math.IsNaN(vol) || math.IsInf(vol, 0) {
			vol = 0
		}
		out = append(out, Candle{T: c.T, Open: o, High: h, Low: l, Close: c.Close, Volume: vol})
	}
	if len(out) > limit {
		out = out[len(out)-limit:]
	}
	return out
}

// BuildHAGoldContext 构造积存金分析上下文（价格、聚合走势、持仓参考与黄金对比）。
// 可选传入量化决策结果：AI 的入场/止损/止盈参考将与确定性量化价位对齐，避免两套数字互相打架。
func BuildHAGoldContext(in *HAGoldInput, quant ...*QuantResult) string {
	var b strings.Builder
	fmt.Fprintf(&b, "数据来源：积存金公开实时报价与公开行情数据聚合（%s），不是交易所逐笔 K 线。\n", in.Name)
	fmt.Fprintf(&b, "最新价：%s %s", formatNum(in.Price), in.Unit)
	if in.PrevClose != nil {
		fmt.Fprintf(&b, "，昨收/前值：%s", formatNum(*in.PrevClose))
	}
	if in.ChangePct != nil {
		fmt.Fprintf(&b, "，涨跌幅：%+.2f%%", *in.ChangePct)
	}
	if in.ChangeAmount != nil {
		fmt.Fprintf(&b, "，涨跌额：%s", formatNum(*in.ChangeAmount))
	}
	b.WriteString("\n")
	if in.UpdatedAtMs > 0 {
		fmt.Fprintf(&b, "数据时间：%s（UTC）\n", time.UnixMilli(in.UpdatedAtMs).UTC().Format("2006-01-02 15:04"))
	}

	if len(in.Bars) >= 2 {
		ind := ComputeIndicators(in.Bars)
		fmt.Fprintf(&b, "\n本周期 %s 聚合走势：共 %d 根；EMA20=%s，MA5=%s，MA10=%s，ATR14=%s，市场周期=%s，支撑=%s，阻力=%s，波动率=%s，周期涨跌=%+.2f%%\n",
			in.Interval, len(in.Bars), formatNum(ind.EMA20), formatNum(ind.MA5), formatNum(ind.MA10), formatNum(ind.ATR),
			ind.MarketCycle, formatNum(ind.Support), formatNum(ind.Resistance), fmt.Sprintf("%.2f%%", ind.VolatilityPct), ind.ChangePct)
		recent := in.Bars
		if len(recent) > 24 {
			recent = recent[len(recent)-24:]
		}
		closes := make([]string, 0, len(recent))
		for _, c := range recent {
			closes = append(closes, formatNum(c.Close))
		}
		fmt.Fprintf(&b, "最近 %d 根收盘：%s\n", len(recent), strings.Join(closes, ", "))
	} else if len(in.Bars) == 1 {
		fmt.Fprintf(&b, "\n本周期 %s 仅有 1 根聚合数据，暂无法计算均线。\n", in.Interval)
	}

	if len(in.BigBars) >= 2 {
		bi := ComputeIndicators(in.BigBars)
		bigIv := in.BigInterval
		if bigIv == "" {
			bigIv = BigInterval(in.Interval)
		}
		fmt.Fprintf(&b, "\n大周期 %s：EMA20=%s，ATR14=%s，市场周期=%s，支撑=%s，阻力=%s\n",
			bigIv, formatNum(bi.EMA20), formatNum(bi.ATR), bi.MarketCycle, formatNum(bi.Support), formatNum(bi.Resistance))
	}

	if in.HoldingsGrams != nil || in.CostPrice != nil {
		b.WriteString("\n持仓参考（平台账户或用户录入，仅用于风险与盈亏描述，不构成交易指令）：\n")
		if in.HoldingsGrams != nil {
			fmt.Fprintf(&b, "持有克重：%s 克，当前市值约 %s %s\n", formatNum(*in.HoldingsGrams), formatNum(*in.HoldingsGrams*in.Price), in.Unit)
		}
		if in.CostPrice != nil {
			fmt.Fprintf(&b, "成本均价：%s %s/克", formatNum(*in.CostPrice), in.Unit)
			if in.HoldingsGrams != nil {
				pnl := (in.Price - *in.CostPrice) * *in.HoldingsGrams
				pnlPct := (in.Price / *in.CostPrice - 1) * 100
				fmt.Fprintf(&b, "，浮动盈亏：%s %s（%+.2f%%）", formatNum(pnl), in.Unit, pnlPct)
			} else {
				pnlPct := (in.Price / *in.CostPrice - 1) * 100
				fmt.Fprintf(&b, "，相对现价偏离：%+.2f%%", pnlPct)
			}
			b.WriteString("\n")
		}
	}

	if r := in.Reference; r != nil {
		var lines []string
		if r.XAUUSDTPrice != nil {
			line := fmt.Sprintf("XAUUSDT 最新价：%s 美元/盎司", formatNum(*r.XAUUSDTPrice))
			if r.XAUUSDTChangePct != nil {
				line += fmt.Sprintf("，涨跌幅 %+.2f%%", *r.XAUUSDTChangePct)
			}
			lines = append(lines, line)
		}
		if r.XAUCnyPerGram != nil {
			line := fmt.Sprintf("XAUUSDT 折算人民币金价：%s 元/克", formatNum(*r.XAUCnyPerGram))
			if r.ImpliedUSDCNY != nil {
				line += fmt.Sprintf("（隐含 USD/CNY 汇率 %.4f）", *r.ImpliedUSDCNY)
			}
			if r.SpreadVsXauCny != nil {
				line += fmt.Sprintf("，积存金相对折算价价差 %s 元/克", formatNum(*r.SpreadVsXauCny))
				if r.SpreadVsXauPct != nil {
					line += fmt.Sprintf("（%+.2f%%）", *r.SpreadVsXauPct)
				}
			}
			lines = append(lines, line)
		}
		if r.GoldTDPrice != nil {
			line := fmt.Sprintf("黄金T+D：%s 元/克", formatNum(*r.GoldTDPrice))
			if r.GoldTDChangePct != nil {
				line += fmt.Sprintf("（涨跌 %+.2f%%）", *r.GoldTDChangePct)
			}
			if r.SpreadVsTd != nil {
				line += fmt.Sprintf("，积存金相对价差 %s 元/克", formatNum(*r.SpreadVsTd))
				if r.SpreadVsTdPct != nil {
					line += fmt.Sprintf("（%+.2f%%）", *r.SpreadVsTdPct)
				}
			}
			lines = append(lines, line)
		}
		if r.DXYPrice != nil {
			line := fmt.Sprintf("美元指数：%s", formatNum(*r.DXYPrice))
			if r.DXYChangePct != nil {
				line += fmt.Sprintf("，涨跌幅 %+.2f%%", *r.DXYChangePct)
			}
			lines = append(lines, line)
		}
		if len(lines) > 0 {
			b.WriteString("\n黄金对比参考：\n")
			for _, ln := range lines {
				b.WriteString("- ")
				b.WriteString(ln)
				b.WriteString("\n")
			}
			if r.XAUCnyPerGram == nil && r.GoldTDPrice == nil {
				b.WriteString("（未提供相同单位或折算汇率，仅可参考走势强弱，不要自行编造价差。）\n")
			}
		}
	}
	if len(quant) > 0 && quant[0] != nil {
		q := quant[0]
		d := q.Decision
		b.WriteString("\n量化决策（服务端确定性计算，与 App 看盘页量化卡片同源；以下关键价位请直接采用，不要另行编造明显冲突的数值）：\n")
		fmt.Fprintf(&b, "- 评分 %d/%d，操作建议：%s\n", d.Score, d.ScoreMax, d.Action)
		fmt.Fprintf(&b, "- 40日支撑/阻力：%s / %s %s\n", formatNum(q.Indicators.Support), formatNum(q.Indicators.Resistance), in.Unit)
		fmt.Fprintf(&b, "- 买入区间：%s–%s %s；确认规则：%s\n", formatNum(d.BuyZone[0]), formatNum(d.BuyZone[1]), in.Unit, d.ConfirmRule)
		fmt.Fprintf(&b, "- 加仓触发(站上EMA20)：%s；突破触发(近10日高)：%s\n", formatNum(d.AddTrigger), formatNum(d.BreakoutTrigger))
		fmt.Fprintf(&b, "- 硬止损：%s；止盈①：%s；止盈②：%s；止盈③：%s %s\n",
			formatNum(d.StopLoss), formatNum(d.TakeProfit1), formatNum(d.TakeProfit2), formatNum(d.TakeProfit3), in.Unit)
		fmt.Fprintf(&b, "- 量化关键统计：EMA50=%s，EMA200=%s，RSI14=%.1f，MACD柱=%+.2f，20日年化波动=%.2f%%\n",
			formatNum(q.EMA50), formatNum(q.EMA200), q.RSI14, q.MACDHist, q.Vol20AnnPct)
		if q.PremiumSource != "" {
			fmt.Fprintf(&b, "- 合成溢价按%s锚定 %+.2f 元/克\n", q.PremiumSource, q.PremiumCnyG)
		}
	}
	return b.String()
}

// BuildHAGoldMessages 构造 HA 积存金分析的 OpenAI 兼容消息。
func BuildHAGoldMessages(in *HAGoldInput, quant ...*QuantResult) []map[string]any {
	system := "你是一名严谨的黄金积存金行情分析助手。仅依据给定的积存金公开实时报价、聚合走势、持仓参考与黄金对比数据分析；" +
		"不承诺收益、不预测必然涨跌，不输出加减仓数量、仓位比例、杠杆倍数或任何自动下单/交易执行指令，所有价位仅供观察参考，不构成投资建议。\n" +
		"请只输出一个 JSON 对象（不要 markdown 代码块），字段如下：\n" +
		"cycle：极速上涨/上涨通道/震荡区间/下跌通道/极速下跌 之一；\n" +
		"bias：偏多/偏空/震荡 之一；\n" +
		"action：观望等待/等待回踩/等待突破/区间高抛低吸 之一；\n" +
		"summary：80-160 字中文盘面总结（结合积存金价格、走势与黄金对比）；\n" +
		"support、resistance、entry_zone、stop_loss、take_profit_1、take_profit_2、risk_reward：数字或 null（entry_zone 若为区间请输出中值或 [下沿, 上沿]）；\n" +
		"scenarios：2-3 条中文情景推演字符串数组；\n" +
		"risks：2-3 条中文风险提示字符串数组（如行情采样缺失、价差波动、汇率换算误差、突发事件等）。\n" +
		"持仓信息仅用于风险提示，不要给出具体买卖克数或仓位操作指令。"
	hasQuant := len(quant) > 0 && quant[0] != nil
	if hasQuant {
		system += "\n已提供「量化决策」确定性价位：support/resistance 必须采用其中的40日支撑/阻力；" +
			"entry_zone 必须落在量化买入区间内或引用该区间；stop_loss 必须采用量化硬止损；" +
			"take_profit_1/take_profit_2 必须采用量化止盈①/止盈②，不得给出明显冲突的数值。"
	}
	user := "请分析以下京东黄金·积存金数据：\n\n" + BuildHAGoldContext(in, quant...) +
		"\n要求：只输出上述 JSON 对象；若提供了量化决策，数值价位必须按约束与之一致；若数据缺失请在 risks 中说明，不要臆造数据，不要输出交易执行指令。"
	return []map[string]any{
		{"role": "system", "content": system},
		{"role": "user", "content": user},
	}
}

func normalizeAnalysis(a *AIAnalysis) {
	a.Summary = strings.TrimSpace(a.Summary)
	cycles := map[string]bool{"极速上涨": true, "上涨通道": true, "震荡区间": true, "下跌通道": true, "极速下跌": true}
	if !cycles[a.Cycle] {
		a.Cycle = strings.TrimSpace(a.Cycle)
	}
	if strings.TrimSpace(a.Action) == "" {
		a.Action = "观望等待"
	}
}
