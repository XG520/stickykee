package market

import (
	"fmt"
	"math"
	"strings"
	"time"
)

// 积存金后端监控的关键节点告警：只做分析提醒，不包含任何下单或交易执行。
// 状态机为纯函数逻辑，便于单元测试；所有价位直接复用 QuantGold 的量化决策结果，
// 与 App 看盘页展示的结论保持同一套口径。

const (
	GoldAlertBuyZone      = "buy_zone"
	GoldAlertBuyZoneLow   = "buy_zone_low"
	GoldAlertSellZoneHigh = "sell_zone_high"
	GoldAlertTakeProfit1  = "take_profit_1"
	GoldAlertTakeProfit2  = "take_profit_2"
	GoldAlertTakeProfit3  = "take_profit_3"
	GoldAlertStopLoss     = "stop_loss"
	GoldAlertBreakout     = "breakout"
	GoldAlertScoreChange  = "score_change"
	GoldSignalCooldown    = 15 * time.Minute
	// 买入区低点提醒单独用较短冷却：下跌途中 775 → 772.4 这类更低价位不应被 15 分钟冷却吞掉。
	GoldBuyLowCooldown = 2 * time.Minute
	// 高位/卖出区新高提醒同理：上涨途中逐级刷新日内高点不能被 15 分钟冷却吞掉。
	GoldSellHighCooldown  = 2 * time.Minute
	GoldMonitorName       = "京东黄金·积存金"
	GoldMonitorUnit       = "元/克"
	GoldMonitorProduct    = "HAJDJCJ"
	GoldMonitorDefaultEnt = "sensor.jing_dong_huang_jin_ji_cun_jin"
)

// GoldAlert 一条待推送的关键节点提醒。
type GoldAlert struct {
	Kind    string  `json:"kind"`
	Title   string  `json:"title"`
	Message string  `json:"message"`
	Price   float64 `json:"price"`
	Level   float64 `json:"level,omitempty"`
	AtMs    int64   `json:"at_ms"`
	Tag     string  `json:"tag"`
}

// GoldSignalState 记录上一次评估时的价格/评分状态，用于边沿触发与防重复提醒。
type GoldSignalState struct {
	Initialized   bool             `json:"initialized"`
	InBuyZone     bool             `json:"in_buy_zone"`
	BuyLowHit     bool             `json:"buy_low_hit"` // 已提醒触及买入区下沿；价格反弹后重新武装
	InSellZone    bool             `json:"in_sell_zone,omitempty"`
	SellHighHit   bool             `json:"sell_high_hit,omitempty"` // 已提醒触及高位卖出位上沿；价格回落后重新武装
	Day           string           `json:"day,omitempty"`
	DayLow        float64          `json:"day_low,omitempty"`         // 上一次评估看到的当日最低价
	DipAlertLow   float64          `json:"dip_alert_low,omitempty"`   // 买入区内刷新低点已提醒到的价位
	DayHigh       float64          `json:"day_high,omitempty"`        // 上一次评估看到的当日最高价
	PeakAlertHigh float64          `json:"peak_alert_high,omitempty"` // 高位/卖出区内刷新高点已提醒到的价位
	TP1Hit        bool             `json:"tp1_hit"`
	TP2Hit        bool             `json:"tp2_hit"`
	TP3Hit        bool             `json:"tp3_hit"`
	StopHit       bool             `json:"stop_hit"`
	BreakoutHit   bool             `json:"breakout_hit"`
	LastScore     int              `json:"last_score"`
	LastAction    string           `json:"last_action"`
	LastAlertAt   map[string]int64 `json:"last_alert_at,omitempty"`
}

// Reset 清空状态机（切换产品/实体或重新启用监控时调用）。
func (s *GoldSignalState) Reset() {
	if s == nil {
		return
	}
	*s = GoldSignalState{}
}

// EvaluateGoldSignals 兼容旧调用：没有当日分时低点时按现价评估。
func EvaluateGoldSignals(st *GoldSignalState, dec QuantDecision, price float64, nowMs int64) []GoldAlert {
	return EvaluateGoldSignalsWithLow(st, dec, price, price, nowMs)
}

// EvaluateGoldSignalsWithLow 用最新量化决策、现价与当日最低价评估关键节点：
// 进入买入区间、触及买入区下沿/买入区内刷新日内低点、进入高位/卖出区、触及高位卖出位上沿/高位区内刷新日内高点、
// 到达止盈①②③、触及止损、突破加仓、评分/操作建议变化。
// 首次评估只建立基线不推送，避免服务重启或刚开启监控时把历史已成立条件刷成提醒；
// 之后按边沿触发，同一节点在冷却期内不重复提醒。
func EvaluateGoldSignalsWithLow(st *GoldSignalState, dec QuantDecision, price, dayLow float64, nowMs int64) []GoldAlert {
	return EvaluateGoldSignalsWithRange(st, dec, price, dayLow, price, nowMs, "")
}

// EvaluateGoldSignalsWithContext 在 EvaluateGoldSignalsWithLow 基础上附带趋势分析摘要。
// 为兼容旧调用，不传入当日最高价（按现价评估高位）。
func EvaluateGoldSignalsWithContext(st *GoldSignalState, dec QuantDecision, price, dayLow float64, nowMs int64, trendBrief string) []GoldAlert {
	return EvaluateGoldSignalsWithRange(st, dec, price, dayLow, price, nowMs, trendBrief)
}

// EvaluateGoldSignalsWithRange 同时使用当日分时高低点评估买卖两侧关键节点。
// 低位与高位/卖出位提醒都会附带趋势分析摘要，低位刷新低点与高位刷新高点使用【重点】标题强化提示。
func EvaluateGoldSignalsWithRange(st *GoldSignalState, dec QuantDecision, price, dayLow, dayHigh float64, nowMs int64, trendBrief string) []GoldAlert {
	if st == nil || price <= 0 || math.IsNaN(price) || math.IsInf(price, 0) {
		return nil
	}
	trendSuffix := ""
	if s := strings.TrimSpace(trendBrief); s != "" {
		trendSuffix = "\n趋势分析：" + s
	}
	if dayLow <= 0 || math.IsNaN(dayLow) || math.IsInf(dayLow, 0) || dayLow > price {
		dayLow = price
	}
	if dayHigh <= 0 || math.IsNaN(dayHigh) || math.IsInf(dayHigh, 0) || dayHigh < price {
		dayHigh = price
	}
	if st.LastAlertAt == nil {
		st.LastAlertAt = map[string]int64{}
	}
	dayKey := goldSignalDayKey(nowMs)

	buyLo, buyHi := dec.BuyZone[0], dec.BuyZone[1]
	buyValid := validGoldLevel(buyLo) && validGoldLevel(buyHi) && buyHi >= buyLo
	inBuy := buyValid && price >= buyLo && price <= buyHi
	// 买入区下沿附近：买入区内且贴近下沿（最多高出 0.1% 或 0.05 元）。
	lowTouchBand := math.Max(0.05, buyLo*0.001)
	nearBuyLow := buyValid && price >= buyLo-0.05 && price <= buyLo+lowTouchBand
	dayLowNear := buyValid && dayLow >= buyLo-0.05 && dayLow <= buyLo+lowTouchBand

	tp1Valid, tp2Valid, tp3Valid := validGoldLevel(dec.TakeProfit1), validGoldLevel(dec.TakeProfit2), validGoldLevel(dec.TakeProfit3)
	tp1Hit := tp1Valid && price >= dec.TakeProfit1
	tp2Hit := tp2Valid && price >= dec.TakeProfit2
	tp3Hit := tp3Valid && price >= dec.TakeProfit3

	// 高位/卖出区间：以有效止盈位中的最低价为下沿（通常为止盈①）、最高价为上沿（通常为止盈③）。
	// 价格站上止盈①即视为进入高位/卖出区；上沿之外仍继续跟踪新高，避免急涨阶段漏报。
	sellLo, sellHi := 0.0, 0.0
	for _, v := range []float64{dec.TakeProfit1, dec.TakeProfit2, dec.TakeProfit3} {
		if !validGoldLevel(v) {
			continue
		}
		if sellLo <= 0 || v < sellLo {
			sellLo = v
		}
		if v > sellHi {
			sellHi = v
		}
	}
	sellValid := sellLo > 0 && sellHi >= sellLo
	inSell := sellValid && price >= sellLo
	highTouchBand := math.Max(0.05, sellHi*0.001)
	nearSellHigh := sellValid && price >= sellHi-highTouchBand && price <= sellHi+0.05

	stopValid := validGoldLevel(dec.StopLoss)
	stopHit := stopValid && price <= dec.StopLoss
	breakoutValid := validGoldLevel(dec.BreakoutTrigger)
	breakoutHit := breakoutValid && price >= dec.BreakoutTrigger

	dayChanged := st.Day != dayKey
	if dayChanged {
		// 跨日或旧版本状态缺少新字段时，用当前分时高低点播种，避免把历史极值当成本轮新高/新低推送。
		st.Day = dayKey
		st.DayLow = dayLow
		st.DipAlertLow = dayLow
		st.BuyLowHit = nearBuyLow || dayLowNear
		st.DayHigh = dayHigh
		st.PeakAlertHigh = dayHigh
		st.SellHighHit = nearSellHigh
	}

	if !st.Initialized {
		st.Initialized = true
		st.InBuyZone = inBuy
		st.BuyLowHit = nearBuyLow || dayLowNear
		st.InSellZone = inSell
		st.SellHighHit = nearSellHigh
		st.DayLow = dayLow
		st.DipAlertLow = dayLow
		st.DayHigh = dayHigh
		st.PeakAlertHigh = dayHigh
		st.TP1Hit, st.TP2Hit, st.TP3Hit = tp1Hit, tp2Hit, tp3Hit
		st.StopHit = stopHit
		st.BreakoutHit = breakoutHit
		st.LastScore = dec.Score
		st.LastAction = dec.Action
		return nil
	}

	cooldownMs := GoldSignalCooldown.Milliseconds()
	buyLowCooldownMs := GoldBuyLowCooldown.Milliseconds()
	sellHighCooldownMs := GoldSellHighCooldown.Milliseconds()
	var alerts []GoldAlert
	pushWith := func(cdMs int64, kind, title, msg string, level float64) {
		if last, ok := st.LastAlertAt[kind]; ok && nowMs-last < cdMs {
			return
		}
		st.LastAlertAt[kind] = nowMs
		alerts = append(alerts, GoldAlert{
			Kind:    kind,
			Title:   title,
			Message: msg,
			Price:   price,
			Level:   level,
			AtMs:    nowMs,
			Tag:     "stickykee_gold_" + kind,
		})
	}
	push := func(kind, title, msg string, level float64) {
		pushWith(cooldownMs, kind, title, msg, level)
	}

	// 趋势评分 / 操作建议变化（基准不推送）
	if dec.Score != st.LastScore || dec.Action != st.LastAction {
		title := GoldMonitorName + "量化评分变化"
		if strings.Contains(dec.Action, "减仓") {
			title = "【重点】" + GoldMonitorName + "出现减仓提示"
		}
		msg := fmt.Sprintf("%s 量化评分 %d/%d → %d/%d，操作建议：%s（原：%s）。仅供分析，不自动下单。",
			GoldMonitorName, st.LastScore, dec.ScoreMax, dec.Score, dec.ScoreMax, dec.Action, st.LastAction) + trendSuffix
		push(GoldAlertScoreChange, title, msg, 0)
	}
	st.LastScore = dec.Score
	st.LastAction = dec.Action

	// 记录当日最低价/最高价是否刷新：京东分时接口给出的极值可捕捉两次轮询之间的瞬时下探/冲高。
	newDayLow := dayLow < st.DayLow-0.05
	if newDayLow || st.DayLow <= 0 {
		st.DayLow = dayLow
	}
	newDayHigh := dayHigh > st.DayHigh+0.05
	if newDayHigh || st.DayHigh <= 0 {
		st.DayHigh = dayHigh
	}

	// 进入买入区间
	entered := inBuy && !st.InBuyZone
	if entered {
		msg := fmt.Sprintf("%s 现价 %.2f %s，已进入量化买入区间 %.2f–%.2f %s（量化评分 %d/%d，建议：%s）。仅供分析，不自动下单。",
			GoldMonitorName, price, GoldMonitorUnit, buyLo, buyHi, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action) + trendSuffix
		push(GoldAlertBuyZone, GoldMonitorName+"进入买入区间", msg, buyLo)
		// 刚进入区间时同步播种当日低点，避免同一轮又重复触发「刷新日内低点」。
		st.DipAlertLow = dayLow
		st.DayLow = dayLow
	}
	st.InBuyZone = inBuy

	// 买入区下沿 / 买入区内刷新日内低点：即使价格早已在买入区，只要继续下探到新的低点也要提醒。
	if buyValid {
		rearmGap := math.Max(0.15, buyLo*0.002)
		if price >= buyLo+rearmGap {
			st.BuyLowHit = false
		}
		edgeTouch := nearBuyLow || (newDayLow && dayLowNear)
		dipLow := dayLow <= buyHi && dayLow >= buyLo
		dipStep := math.Max(0.15, dayLow*0.0003)
		newDip := dipLow && (st.DipAlertLow <= 0 || dayLow < st.DipAlertLow-dipStep)
		fired := false
		if edgeTouch && !st.BuyLowHit && !entered {
			ref := price
			if dayLowNear && dayLow < ref {
				ref = dayLow
			}
			msg := fmt.Sprintf("%s【重点低位提醒】现价 %.2f %s，盘中最低 %.2f %s，已触及量化买入区间下沿 %.2f %s（买入区间 %.2f–%.2f，量化评分 %d/%d，建议：%s）。已到关键低吸位，建议结合趋势确认后分批；若跌破下沿且未企稳，不盲目加仓。仅供分析，不自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, ref, GoldMonitorUnit, buyLo, GoldMonitorUnit, buyLo, buyHi, dec.Score, dec.ScoreMax, dec.Action) + trendSuffix
			pushWith(buyLowCooldownMs, GoldAlertBuyZoneLow, "【重点】"+GoldMonitorName+"触及买入区下沿", msg, buyLo)
			st.BuyLowHit = true
			st.DipAlertLow = dayLow
			fired = true
		}
		if newDip && !fired && !st.BuyLowHit && !entered {
			msg := fmt.Sprintf("%s【重点低位提醒】盘中最低 %.2f %s，在量化买入区间 %.2f–%.2f 内刷新日内低点（量化评分 %d/%d，建议：%s）。已到日内更低位置，建议重点留意分批机会并等待企稳确认。仅供分析，不自动下单。",
				GoldMonitorName, dayLow, GoldMonitorUnit, buyLo, buyHi, dec.Score, dec.ScoreMax, dec.Action) + trendSuffix
			pushWith(buyLowCooldownMs, GoldAlertBuyZoneLow, "【重点】"+GoldMonitorName+"买入区内刷新日内低点", msg, dayLow)
			st.DipAlertLow = dayLow
		} else if newDip && !fired && st.DipAlertLow > 0 && dayLow < st.DipAlertLow {
			// 已处于下沿提醒状态或刚进入区间：只推进低点基准，不重复推送。
			st.DipAlertLow = dayLow
		}
	}

	// 进入高位/卖出区（止盈①）与高位区刷新日内高点：
	// 价格站上有效止盈下沿（通常为止盈①）即进入高位/卖出区；触及上沿或继续刷新日内高点时用【重点】提醒，
	// 与低位刷新低点对称，避免上涨途中只提醒一次、后续更高卖点被冷却吞掉。
	enteredHigh := inSell && !st.InSellZone
	tpCrossed := (tp1Hit && !st.TP1Hit) || (tp2Hit && !st.TP2Hit) || (tp3Hit && !st.TP3Hit)
	if sellValid {
		rearmGap := math.Max(0.15, sellLo*0.002)
		if price <= sellLo-rearmGap {
			st.SellHighHit = false
		}
		dayHighNear := dayHigh >= sellHi-0.05 && dayHigh <= sellHi+highTouchBand
		edgeTouch := nearSellHigh || (newDayHigh && dayHighNear)
		peakStep := math.Max(0.15, dayHigh*0.0003)
		newPeak := inSell && (st.PeakAlertHigh <= 0 || dayHigh > st.PeakAlertHigh+peakStep)
		firedHigh := false
		if edgeTouch && !st.SellHighHit && !enteredHigh && !tpCrossed && !entered {
			msg := fmt.Sprintf("%s【重点高位提醒】现价 %.2f %s，盘中最高 %.2f %s，已触及量化高位/卖出位上沿 %.2f %s（卖出区间 %.2f–%.2f，量化评分 %d/%d，建议：%s）。已到关键止盈/减仓观察位，建议结合趋势确认后分批止盈；若放量突破上沿可保留部分仓位跟随趋势，不追高。仅供分析，不自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dayHigh, GoldMonitorUnit, sellHi, GoldMonitorUnit, sellLo, sellHi, dec.Score, dec.ScoreMax, dec.Action) + trendSuffix
			pushWith(sellHighCooldownMs, GoldAlertSellZoneHigh, "【重点】"+GoldMonitorName+"触及高位卖出位上沿", msg, sellHi)
			st.SellHighHit = true
			st.PeakAlertHigh = dayHigh
			firedHigh = true
		}
		if newPeak && !firedHigh && !st.SellHighHit && !enteredHigh && !tpCrossed && !entered {
			msg := fmt.Sprintf("%s【重点高位提醒】盘中最高 %.2f %s，在量化高位/卖出区间 %.2f–%.2f 内刷新日内高点（量化评分 %d/%d，建议：%s）。已到日内更高位置，建议重点留意分批止盈/减仓机会，不追高。仅供分析，不自动下单。",
				GoldMonitorName, dayHigh, GoldMonitorUnit, sellLo, sellHi, dec.Score, dec.ScoreMax, dec.Action) + trendSuffix
			pushWith(sellHighCooldownMs, GoldAlertSellZoneHigh, "【重点】"+GoldMonitorName+"高位区内刷新日内高点", msg, dayHigh)
			st.PeakAlertHigh = dayHigh
		} else if newPeak && !firedHigh && st.PeakAlertHigh > 0 && dayHigh > st.PeakAlertHigh {
			// 已处于上沿提醒状态或刚进入卖出区：只推进高点基准，不重复推送。
			st.PeakAlertHigh = dayHigh
		}
	}
	st.InSellZone = inSell

	// 止盈①②③（高位/卖出位）
	if tp1Hit && !st.TP1Hit {
		push(GoldAlertTakeProfit1, "【高位】"+GoldMonitorName+"进入卖出区（止盈①）",
			fmt.Sprintf("%s【高位/卖出提醒】现价 %.2f %s，已到达止盈① %.2f %s，进入量化高位/卖出区间下沿（评分 %d/%d，建议：%s）。可考虑分批止盈或减仓，系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.TakeProfit1, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action)+trendSuffix, dec.TakeProfit1)
	}
	st.TP1Hit = tp1Hit
	if tp2Hit && !st.TP2Hit {
		push(GoldAlertTakeProfit2, GoldMonitorName+"到达高位卖出位（止盈②）",
			fmt.Sprintf("%s【高位/卖出提醒】现价 %.2f %s，已达到止盈② %.2f %s（评分 %d/%d，建议：%s）。可考虑分批止盈，系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.TakeProfit2, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action)+trendSuffix, dec.TakeProfit2)
	}
	st.TP2Hit = tp2Hit
	if tp3Hit && !st.TP3Hit {
		push(GoldAlertTakeProfit3, GoldMonitorName+"到达高位卖出位上沿（止盈③）",
			fmt.Sprintf("%s【高位/卖出提醒】现价 %.2f %s，已达到止盈③ %.2f %s（评分 %d/%d，建议：%s）。已到高位卖出区上沿，可考虑分批止盈并保留部分仓位跟随趋势，系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.TakeProfit3, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action)+trendSuffix, dec.TakeProfit3)
	}
	st.TP3Hit = tp3Hit

	// 触及止损
	if stopHit && !st.StopHit {
		push(GoldAlertStopLoss, GoldMonitorName+"触及止损",
			fmt.Sprintf("%s 现价 %.2f %s，已触及止损价 %.2f %s，请控制风险（评分 %d/%d）。系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.StopLoss, GoldMonitorUnit, dec.Score, dec.ScoreMax)+trendSuffix, dec.StopLoss)
	}
	st.StopHit = stopHit

	// 突破加仓触发
	if breakoutHit && !st.BreakoutHit {
		push(GoldAlertBreakout, GoldMonitorName+"突破加仓触发",
			fmt.Sprintf("%s 现价 %.2f %s，已突破近10日高点 %.2f %s，触发突破加仓条件（评分 %d/%d，建议：%s）。系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.BreakoutTrigger, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action)+trendSuffix, dec.BreakoutTrigger)
	}
	st.BreakoutHit = breakoutHit

	return alerts
}

func validGoldLevel(v float64) bool {
	return v > 0 && !math.IsNaN(v) && !math.IsInf(v, 0)
}

// goldSignalDayKey 返回北京时间自然日，用于按日重置日内低点状态。
func goldSignalDayKey(nowMs int64) string {
	t := time.UnixMilli(nowMs)
	if nowMs <= 0 {
		t = time.Now()
	}
	return t.In(time.FixedZone("CST", 8*3600)).Format("2006-01-02")
}
