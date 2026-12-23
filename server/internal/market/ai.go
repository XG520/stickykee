package market

import (
	"encoding/json"
	"fmt"
	"math"
	"sort"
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
		"support、resistance、entry_zone、stop_loss、take_profit_1、take_profit_2、risk_reward：数字或 null；\n" +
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
func ParseAIResponse(raw string) *AIAnalysis {
	text := strings.TrimSpace(raw)
	start := strings.Index(text, "{")
	end := strings.LastIndex(text, "}")
	if start >= 0 && end > start {
		var a AIAnalysis
		if err := json.Unmarshal([]byte(text[start:end+1]), &a); err == nil {
			a.Parsed = true
			a.Raw = raw
			normalizeAnalysis(&a)
			return &a
		}
	}
	return &AIAnalysis{Summary: text, Raw: raw, Parsed: false}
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
