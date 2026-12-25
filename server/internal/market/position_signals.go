package market

import (
	"fmt"
	"math"
	"time"
)

// 基于实盘持仓的止盈 / 止损信号（纯函数，可单测）。
//
// 与 gold_signals.go 里「按技术面关键价位」的通用节点提醒不同，这里完全以用户在
// 京东金融的真实持仓（持仓克重 / 可用克重 / 成本均价）为锚点，给出个性化价位：
//   - 止损：成本 − 2×ATR14，且把止损幅度限制在成本下方 2%–8%，避免 ATR 异常导致过窄/过宽；
//   - 止盈：R = 成本 − 止损，止盈① / ② / ③ 分别取 成本 + 1.5R / 2.5R / 4R；
//   - 触及止盈①后止损上移至成本价（保本止损）；触及止盈②后按 持仓峰值 − 2×ATR14 移动止盈。
// 所有阈值只用于分析和提醒，不包含任何自动下单能力；实际可卖克重以可用克重为准。

const (
	GoldAlertPositionTP1           = "position_tp1"
	GoldAlertPositionTP2           = "position_tp2"
	GoldAlertPositionTP3           = "position_tp3"
	GoldAlertPositionStopLoss      = "position_stop_loss"
	GoldAlertPositionBreakevenStop = "position_breakeven_stop"
	GoldAlertPositionTrailingStop  = "position_trailing_stop"

	goldPositionStopATR  = 2.0
	goldPositionTrailATR = 2.0
	goldPositionMinStop  = 0.02
	goldPositionMaxStop  = 0.08
	goldPositionMinATR   = 0.005
	goldPositionMaxATR   = 0.05

	GoldPositionStopKindHard      = "hard"
	GoldPositionStopKindBreakeven = "breakeven"
	GoldPositionStopKindTrailing  = "trailing"
)

// GoldPositionSellTier 单档止盈的建议卖出参考。
type GoldPositionSellTier struct {
	Level    string  `json:"level"`
	Price    float64 `json:"price"`
	GainPct  float64 `json:"gain_pct"`
	SellGram float64 `json:"sell_gram"`
}

// GoldPositionPlan 基于真实持仓计算出的个性化止盈止损计划。
type GoldPositionPlan struct {
	Available      bool    `json:"available"`
	HoldingsGram   float64 `json:"holdings_grams"`
	AvailableGram  float64 `json:"available_grams"`
	SellableGram   float64 `json:"sellable_grams"`
	CostPrice      float64 `json:"cost_price"`
	LivePrice      float64 `json:"live_price"`
	AsOfMs         int64   `json:"as_of_ms"`
	FloatingPnLCny float64 `json:"floating_pnl_cny"`
	FloatingPnLPct float64 `json:"floating_pnl_pct"`

	ATR         float64 `json:"atr"`
	RiskPerGram float64 `json:"risk_per_gram"`
	StopLoss    float64 `json:"stop_loss"`
	StopLossPct float64 `json:"stop_loss_pct"`

	TakeProfit1    float64 `json:"take_profit_1"`
	TakeProfit2    float64 `json:"take_profit_2"`
	TakeProfit3    float64 `json:"take_profit_3"`
	TakeProfit1Pct float64 `json:"take_profit_1_pct"`
	TakeProfit2Pct float64 `json:"take_profit_2_pct"`
	TakeProfit3Pct float64 `json:"take_profit_3_pct"`

	// 动态止损：止盈①后上移到成本（保本），止盈②后按峰值回撤移动止盈。
	EffectiveStop     float64 `json:"effective_stop"`
	EffectiveStopKind string  `json:"effective_stop_kind"`
	TrailingStop      float64 `json:"trailing_stop,omitempty"`

	SellPlan []GoldPositionSellTier `json:"sell_plan"`
	Rule     string                 `json:"rule"`
}

// GoldPositionSignalState 基于持仓的边沿触发与防重复状态（持久化到 prefs）。
// PositionKey 绑定持仓克重与成本价：真实成交导致持仓变化后自动重置状态。
type GoldPositionSignalState struct {
	PositionKey      string           `json:"position_key,omitempty"`
	Initialized      bool             `json:"initialized"`
	PeakPrice        float64          `json:"peak_price,omitempty"`
	TP1Hit           bool             `json:"tp1_hit"`
	TP2Hit           bool             `json:"tp2_hit"`
	TP3Hit           bool             `json:"tp3_hit"`
	StopHit          bool             `json:"stop_hit"`
	BreakevenStopHit bool             `json:"breakeven_stop_hit"`
	TrailingStopHit  bool             `json:"trailing_stop_hit"`
	LastAlertAt      map[string]int64 `json:"last_alert_at,omitempty"`
}

// Reset 清空状态机（切换实体/停用监控/清仓时调用）。
func (s *GoldPositionSignalState) Reset() {
	if s == nil {
		return
	}
	*s = GoldPositionSignalState{}
}

// GoldPositionKey 生成持仓签名（克重 0.001g、成本 0.01 元精度）。
func GoldPositionKey(holdingsGram, costPrice float64) string {
	return fmt.Sprintf("%.3f|%.2f", holdingsGram, costPrice)
}

// BuildGoldPositionPlan 根据实盘持仓（QuantJDInput）与量化结果（取 ATR14）计算个性化价位。
// 没有持仓、成本无效或现价无效时返回 nil。
func BuildGoldPositionPlan(jd *QuantJDInput, res *QuantResult, price float64, nowMs int64) *GoldPositionPlan {
	if jd == nil || jd.HoldingsGram <= 0 || jd.CostPrice <= 0 {
		return nil
	}
	if price <= 0 || math.IsNaN(price) || math.IsInf(price, 0) {
		return nil
	}
	cost := jd.CostPrice
	ref := cost
	atr := 0.0
	if res != nil {
		if res.GoldPrice > 0 && !math.IsNaN(res.GoldPrice) {
			ref = res.GoldPrice
		}
		atr = res.Indicators.ATR
	}
	if atr <= 0 || math.IsNaN(atr) || math.IsInf(atr, 0) {
		atr = ref * 0.015
	}
	// 把 ATR 限制在参考价的 0.5%–5%，避免极端行情/缺少日线时价位失真。
	atr = clampGoldFloat(atr, ref*goldPositionMinATR, ref*goldPositionMaxATR)

	stopPct := clampGoldFloat(goldPositionStopATR*atr/cost, goldPositionMinStop, goldPositionMaxStop)
	stop := roundTo(cost*(1-stopPct), 2)
	if stop >= cost {
		stop = roundTo(cost*(1-goldPositionMinStop), 2)
	}
	risk := cost - stop
	if risk <= 0 {
		return nil
	}
	tp1 := roundTo(cost+1.5*risk, 2)
	tp2 := roundTo(cost+2.5*risk, 2)
	tp3 := roundTo(cost+4.0*risk, 2)

	available := jd.AvailableGram
	if available < 0 || math.IsNaN(available) || math.IsInf(available, 0) {
		available = 0
	}
	sellable := available
	if sellable <= 0 {
		// 可用为 0（如 T+1 冻结）时仍按持仓克重给出参考分配，但标注可卖为 0。
		sellable = jd.HoldingsGram
	}
	tp1Gram := roundTo(sellable/3, 3)
	tp2Gram := roundTo(sellable/3, 3)
	tp3Gram := roundTo(sellable-tp1Gram-tp2Gram, 3)
	if tp3Gram < 0 {
		tp3Gram = 0
	}

	pnl := (price - cost) * jd.HoldingsGram
	pnlPct := (price/cost - 1) * 100
	plan := &GoldPositionPlan{
		Available:         true,
		HoldingsGram:      roundTo(jd.HoldingsGram, 3),
		AvailableGram:     roundTo(available, 3),
		SellableGram:      roundTo(sellable, 3),
		CostPrice:         roundTo(cost, 2),
		LivePrice:         roundTo(price, 2),
		AsOfMs:            nowMs,
		FloatingPnLCny:    roundTo(pnl, 2),
		FloatingPnLPct:    roundTo(pnlPct, 2),
		ATR:               roundTo(atr, 2),
		RiskPerGram:       roundTo(risk, 2),
		StopLoss:          stop,
		StopLossPct:       roundTo((cost-stop)/cost*100, 2),
		TakeProfit1:       tp1,
		TakeProfit2:       tp2,
		TakeProfit3:       tp3,
		TakeProfit1Pct:    roundTo((tp1/cost-1)*100, 2),
		TakeProfit2Pct:    roundTo((tp2/cost-1)*100, 2),
		TakeProfit3Pct:    roundTo((tp3/cost-1)*100, 2),
		EffectiveStop:     stop,
		EffectiveStopKind: GoldPositionStopKindHard,
		SellPlan: []GoldPositionSellTier{
			{Level: "止盈①", Price: tp1, GainPct: roundTo((tp1/cost-1)*100, 2), SellGram: tp1Gram},
			{Level: "止盈②", Price: tp2, GainPct: roundTo((tp2/cost-1)*100, 2), SellGram: tp2Gram},
			{Level: "止盈③", Price: tp3, GainPct: roundTo((tp3/cost-1)*100, 2), SellGram: tp3Gram},
		},
		Rule: fmt.Sprintf(
			"按实盘成本 %.2f 元/克计算：止损 = 成本 − 2×ATR14（约束在成本下方 2%%–8%%）；R = 成本 − 止损；止盈①/②/③ = 成本 + 1.5R / 2.5R / 4R。触及止盈①后止损上移至成本价保本，触及止盈②后按峰值 − 2×ATR14 移动止盈。仅供分析，不自动下单。",
			cost),
	}
	return plan
}

// EvaluateGoldPositionSignals 用实盘持仓计划与现价评估止盈/止损信号。
// 首次评估（或持仓变化后的首次评估）只建立基线不推送；之后按边沿触发，
// 每个价位在同一笔持仓存续期内只提醒一次，避免价格在阈值附近抖动重复通知。
func EvaluateGoldPositionSignals(st *GoldPositionSignalState, plan *GoldPositionPlan, price float64, nowMs int64) []GoldAlert {
	if st == nil || plan == nil || !plan.Available || price <= 0 || math.IsNaN(price) || math.IsInf(price, 0) {
		return nil
	}
	if st.LastAlertAt == nil {
		st.LastAlertAt = map[string]int64{}
	}
	key := GoldPositionKey(plan.HoldingsGram, plan.CostPrice)
	if st.PositionKey != key {
		*st = GoldPositionSignalState{
			PositionKey: key,
			PeakPrice:   price,
			LastAlertAt: map[string]int64{},
		}
	}
	if st.PeakPrice <= 0 || price > st.PeakPrice {
		st.PeakPrice = price
	}

	tp1 := plan.TakeProfit1 > 0 && price >= plan.TakeProfit1
	tp2 := plan.TakeProfit2 > 0 && price >= plan.TakeProfit2
	tp3 := plan.TakeProfit3 > 0 && price >= plan.TakeProfit3
	stop := plan.StopLoss > 0 && price <= plan.StopLoss
	// 动态止损：止盈①后保本（成本），止盈②后按峰值回撤 2×ATR 移动止盈。
	trail := 0.0
	if st.TP2Hit && plan.ATR > 0 && st.PeakPrice > plan.CostPrice {
		trail = roundTo(st.PeakPrice-goldPositionTrailATR*plan.ATR, 2)
	}
	effective := plan.StopLoss
	kind := GoldPositionStopKindHard
	if st.TP1Hit && plan.CostPrice > effective {
		effective, kind = plan.CostPrice, GoldPositionStopKindBreakeven
	}
	if trail > effective && trail > plan.CostPrice {
		effective, kind = trail, GoldPositionStopKindTrailing
	}
	plan.EffectiveStop = roundTo(effective, 2)
	plan.EffectiveStopKind = kind
	plan.TrailingStop = trail

	breakevenHit := st.TP1Hit && price <= plan.CostPrice
	trailingHit := st.TP2Hit && trail > plan.CostPrice && price <= trail

	if !st.Initialized {
		st.Initialized = true
		st.TP1Hit, st.TP2Hit, st.TP3Hit = tp1, tp2, tp3
		st.StopHit = stop
		st.BreakevenStopHit = breakevenHit
		st.TrailingStopHit = trailingHit
		return nil
	}

	cooldownMs := int64(GoldSignalCooldown / time.Millisecond)
	var alerts []GoldAlert
	push := func(alertKind, title, msg string, level float64) {
		if last, ok := st.LastAlertAt[alertKind]; ok && nowMs-last < cooldownMs {
			return
		}
		st.LastAlertAt[alertKind] = nowMs
		alerts = append(alerts, GoldAlert{
			Kind:    alertKind,
			Title:   title,
			Message: msg,
			Price:   price,
			Level:   level,
			AtMs:    nowMs,
			Tag:     "stickykee_gold_" + alertKind,
		})
	}
	pnlText := func(at float64) string {
		pnl := (at - plan.CostPrice) * plan.HoldingsGram
		pct := (at/plan.CostPrice - 1) * 100
		return fmt.Sprintf("浮盈 %.2f 元（%+.2f%%）", pnl, pct)
	}
	holdText := fmt.Sprintf("实盘持仓 %.3f 克，成本 %.2f 元/克", plan.HoldingsGram, plan.CostPrice)
	availNote := ""
	if plan.AvailableGram <= 0 {
		availNote = "；当前可用克重为 0（可能被 T+1 冻结），实际卖出以可用克重为准"
	}

	if tp1 && !st.TP1Hit {
		msg := fmt.Sprintf("%s 现价 %.2f 元/克，触及实盘止盈① %.2f 元/克（%+.2f%%），%s，%s。建议分批卖出约 %.3f 克（1/3），并把止损上移至成本价 %.2f 保本%s。仅供分析，不自动下单。",
			GoldMonitorName, price, plan.TakeProfit1, plan.TakeProfit1Pct, holdText, pnlText(price),
			plan.SellPlan[0].SellGram, plan.CostPrice, availNote)
		push(GoldAlertPositionTP1, GoldMonitorName+"实盘止盈①触发", msg, plan.TakeProfit1)
	}
	if tp2 && !st.TP2Hit {
		msg := fmt.Sprintf("%s 现价 %.2f 元/克，触及实盘止盈② %.2f 元/克（%+.2f%%），%s，%s。建议再卖出约 %.3f 克（1/3），止损上移至止盈① %.2f，并启用峰值回撤移动止盈%s。仅供分析，不自动下单。",
			GoldMonitorName, price, plan.TakeProfit2, plan.TakeProfit2Pct, holdText, pnlText(price),
			plan.SellPlan[1].SellGram, plan.TakeProfit1, availNote)
		push(GoldAlertPositionTP2, GoldMonitorName+"实盘止盈②触发", msg, plan.TakeProfit2)
	}
	if tp3 && !st.TP3Hit {
		msg := fmt.Sprintf("%s 现价 %.2f 元/克，触及实盘止盈③ %.2f 元/克（%+.2f%%），%s，%s。建议卖出剩余约 %.3f 克，落袋为安%s。仅供分析，不自动下单。",
			GoldMonitorName, price, plan.TakeProfit3, plan.TakeProfit3Pct, holdText, pnlText(price),
			plan.SellPlan[2].SellGram, availNote)
		push(GoldAlertPositionTP3, GoldMonitorName+"实盘止盈③触发", msg, plan.TakeProfit3)
	}
	if stop && !st.StopHit {
		msg := fmt.Sprintf("%s 现价 %.2f 元/克，跌破实盘止损 %.2f 元/克（成本下方 %.2f%%），%s，当前浮亏 %.2f 元（%+.2f%%）。请按纪律控制仓位，避免亏损扩大；系统不会自动下单。",
			GoldMonitorName, price, plan.StopLoss, plan.StopLossPct, holdText,
			(price-plan.CostPrice)*plan.HoldingsGram, (price/plan.CostPrice-1)*100)
		push(GoldAlertPositionStopLoss, GoldMonitorName+"实盘止损触发", msg, plan.StopLoss)
	}
	if breakevenHit && !st.BreakevenStopHit && !stop {
		msg := fmt.Sprintf("%s 现价 %.2f 元/克，触及实盘保本止损 %.2f 元/克（止盈①已触发后止损上移），%s。建议至少减至轻仓/保本离场，避免盈利回吐；系统不会自动下单。",
			GoldMonitorName, price, plan.CostPrice, holdText)
		push(GoldAlertPositionBreakevenStop, GoldMonitorName+"实盘保本止损触发", msg, plan.CostPrice)
	}
	if trailingHit && !st.TrailingStopHit && !stop {
		msg := fmt.Sprintf("%s 现价 %.2f 元/克，触及实盘移动止盈 %.2f 元/克（持仓峰值 %.2f 回撤 2×ATR14 %.2f），%s，%s。建议锁定剩余利润；系统不会自动下单。",
			GoldMonitorName, price, trail, st.PeakPrice, plan.ATR, holdText, pnlText(price))
		push(GoldAlertPositionTrailingStop, GoldMonitorName+"实盘移动止盈触发", msg, trail)
	}

	// 更新已触发标记（保本/移动止损一旦触发记录，避免反复提醒）。
	st.TP1Hit = st.TP1Hit || tp1
	st.TP2Hit = st.TP2Hit || tp2
	st.TP3Hit = st.TP3Hit || tp3
	st.StopHit = st.StopHit || stop
	st.BreakevenStopHit = st.BreakevenStopHit || breakevenHit
	st.TrailingStopHit = st.TrailingStopHit || trailingHit
	return alerts
}

func clampGoldFloat(v, lo, hi float64) float64 {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}
