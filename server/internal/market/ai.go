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
