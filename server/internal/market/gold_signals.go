package market

import (
	"fmt"
	"math"
	"time"
)

// 积存金后端监控的关键节点告警：只做分析提醒，不包含任何下单或交易执行。
// 状态机为纯函数逻辑，便于单元测试；所有价位直接复用 QuantGold 的量化决策结果，
// 与 App 看盘页展示的结论保持同一套口径。

const (
	GoldAlertBuyZone      = "buy_zone"
	GoldAlertTakeProfit1  = "take_profit_1"
	GoldAlertTakeProfit2  = "take_profit_2"
	GoldAlertTakeProfit3  = "take_profit_3"
	GoldAlertStopLoss     = "stop_loss"
	GoldAlertBreakout     = "breakout"
	GoldAlertScoreChange  = "score_change"
	GoldSignalCooldown    = 15 * time.Minute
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
	Initialized bool             `json:"initialized"`
	InBuyZone   bool             `json:"in_buy_zone"`
	TP1Hit      bool             `json:"tp1_hit"`
	TP2Hit      bool             `json:"tp2_hit"`
	TP3Hit      bool             `json:"tp3_hit"`
	StopHit     bool             `json:"stop_hit"`
	BreakoutHit bool             `json:"breakout_hit"`
	LastScore   int              `json:"last_score"`
	LastAction  string           `json:"last_action"`
	LastAlertAt map[string]int64 `json:"last_alert_at,omitempty"`
}

// Reset 清空状态机（切换产品/实体或重新启用监控时调用）。
func (s *GoldSignalState) Reset() {
	if s == nil {
		return
	}
	*s = GoldSignalState{}
}

// EvaluateGoldSignals 用最新量化决策与现价评估关键节点：
// 进入买入区间、到达止盈①②③、触及止损、突破加仓、评分/操作建议变化。
// 首次评估只建立基线不推送，避免服务重启或刚开启监控时把历史已成立条件刷成提醒；
// 之后按边沿触发，同一节点在冷却期内不重复提醒。
func EvaluateGoldSignals(st *GoldSignalState, dec QuantDecision, price float64, nowMs int64) []GoldAlert {
	if st == nil || price <= 0 || math.IsNaN(price) || math.IsInf(price, 0) {
		return nil
	}
	if st.LastAlertAt == nil {
		st.LastAlertAt = map[string]int64{}
	}

	buyLo, buyHi := dec.BuyZone[0], dec.BuyZone[1]
	buyValid := validGoldLevel(buyLo) && validGoldLevel(buyHi) && buyHi >= buyLo
	inBuy := buyValid && price >= buyLo && price <= buyHi
	tp1Valid, tp2Valid, tp3Valid := validGoldLevel(dec.TakeProfit1), validGoldLevel(dec.TakeProfit2), validGoldLevel(dec.TakeProfit3)
	tp1Hit := tp1Valid && price >= dec.TakeProfit1
	tp2Hit := tp2Valid && price >= dec.TakeProfit2
	tp3Hit := tp3Valid && price >= dec.TakeProfit3
	stopValid := validGoldLevel(dec.StopLoss)
	stopHit := stopValid && price <= dec.StopLoss
	breakoutValid := validGoldLevel(dec.BreakoutTrigger)
	breakoutHit := breakoutValid && price >= dec.BreakoutTrigger

	if !st.Initialized {
		st.Initialized = true
		st.InBuyZone = inBuy
		st.TP1Hit, st.TP2Hit, st.TP3Hit = tp1Hit, tp2Hit, tp3Hit
		st.StopHit = stopHit
		st.BreakoutHit = breakoutHit
		st.LastScore = dec.Score
		st.LastAction = dec.Action
		return nil
	}

	cooldownMs := int64(GoldSignalCooldown / time.Millisecond)
	var alerts []GoldAlert
	push := func(kind, title, msg string, level float64) {
		if last, ok := st.LastAlertAt[kind]; ok && nowMs-last < cooldownMs {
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

	// 趋势评分 / 操作建议变化（基准不推送）
	if dec.Score != st.LastScore || dec.Action != st.LastAction {
		msg := fmt.Sprintf("%s 量化评分 %d/%d → %d/%d，操作建议：%s（原：%s）。仅供分析，不自动下单。",
			GoldMonitorName, st.LastScore, dec.ScoreMax, dec.Score, dec.ScoreMax, dec.Action, st.LastAction)
		push(GoldAlertScoreChange, GoldMonitorName+"量化评分变化", msg, 0)
	}
	st.LastScore = dec.Score
	st.LastAction = dec.Action

	// 进入买入区间
	if inBuy && !st.InBuyZone {
		msg := fmt.Sprintf("%s 现价 %.2f %s，已进入买入区间 %.2f–%.2f %s（量化评分 %d/%d，建议：%s）。仅供分析，不自动下单。",
			GoldMonitorName, price, GoldMonitorUnit, buyLo, buyHi, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action)
		push(GoldAlertBuyZone, GoldMonitorName+"进入买入区间", msg, buyLo)
	}
	st.InBuyZone = inBuy

	// 止盈①②③
	if tp1Hit && !st.TP1Hit {
		push(GoldAlertTakeProfit1, GoldMonitorName+"到达止盈①",
			fmt.Sprintf("%s 现价 %.2f %s，已达到止盈① %.2f %s（评分 %d/%d）。可考虑分批止盈，系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.TakeProfit1, GoldMonitorUnit, dec.Score, dec.ScoreMax), dec.TakeProfit1)
	}
	st.TP1Hit = tp1Hit
	if tp2Hit && !st.TP2Hit {
		push(GoldAlertTakeProfit2, GoldMonitorName+"到达止盈②",
			fmt.Sprintf("%s 现价 %.2f %s，已达到止盈② %.2f %s（评分 %d/%d）。可考虑分批止盈，系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.TakeProfit2, GoldMonitorUnit, dec.Score, dec.ScoreMax), dec.TakeProfit2)
	}
	st.TP2Hit = tp2Hit
	if tp3Hit && !st.TP3Hit {
		push(GoldAlertTakeProfit3, GoldMonitorName+"到达止盈③",
			fmt.Sprintf("%s 现价 %.2f %s，已达到止盈③ %.2f %s（评分 %d/%d）。可考虑分批止盈，系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.TakeProfit3, GoldMonitorUnit, dec.Score, dec.ScoreMax), dec.TakeProfit3)
	}
	st.TP3Hit = tp3Hit

	// 触及止损
	if stopHit && !st.StopHit {
		push(GoldAlertStopLoss, GoldMonitorName+"触及止损",
			fmt.Sprintf("%s 现价 %.2f %s，已触及止损价 %.2f %s，请控制风险（评分 %d/%d）。系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.StopLoss, GoldMonitorUnit, dec.Score, dec.ScoreMax), dec.StopLoss)
	}
	st.StopHit = stopHit

	// 突破加仓触发
	if breakoutHit && !st.BreakoutHit {
		push(GoldAlertBreakout, GoldMonitorName+"突破加仓触发",
			fmt.Sprintf("%s 现价 %.2f %s，已突破近10日高点 %.2f %s，触发突破加仓条件（评分 %d/%d，建议：%s）。系统不会自动下单。",
				GoldMonitorName, price, GoldMonitorUnit, dec.BreakoutTrigger, GoldMonitorUnit, dec.Score, dec.ScoreMax, dec.Action), dec.BreakoutTrigger)
	}
	st.BreakoutHit = breakoutHit

	return alerts
}

func validGoldLevel(v float64) bool {
	return v > 0 && !math.IsNaN(v) && !math.IsInf(v, 0)
}
