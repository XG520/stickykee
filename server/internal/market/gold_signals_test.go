package market

import (
	"strings"
	"testing"
	"time"
)

func testGoldDecision() QuantDecision {
	return QuantDecision{
		Action:          "买入（分批建仓）",
		Score:           5,
		ScoreMax:        7,
		BuyZone:         [2]float64{90, 95},
		ConfirmRule:     "测试确认规则",
		AddTrigger:      100,
		BreakoutTrigger: 110,
		StopLoss:        80,
		TakeProfit1:     100,
		TakeProfit2:     115,
		TakeProfit3:     130,
	}
}

func alertKinds(alerts []GoldAlert) []string {
	out := make([]string, 0, len(alerts))
	for _, a := range alerts {
		out = append(out, a.Kind)
	}
	return out
}

func hasKind(alerts []GoldAlert, kind string) bool {
	for _, a := range alerts {
		if a.Kind == kind {
			return true
		}
	}
	return false
}

func TestEvaluateGoldSignalsBaselineSilent(t *testing.T) {
	dec := testGoldDecision()
	var st GoldSignalState
	now := int64(1_000_000)
	// 首次评估即使已处于买入区间也只建立基线，不刷历史提醒。
	if alerts := EvaluateGoldSignals(&st, dec, 92, now); len(alerts) != 0 {
		t.Fatalf("baseline should not alert, got %v", alertKinds(alerts))
	}
	if !st.Initialized || !st.InBuyZone || st.TP1Hit || st.StopHit || st.BreakoutHit {
		t.Fatalf("unexpected baseline state: %+v", st)
	}
	// 离开后再次进入 → 触发买入区间提醒。
	if alerts := EvaluateGoldSignals(&st, dec, 96, now+1000); len(alerts) != 0 {
		t.Fatalf("exit zone should not alert, got %v", alertKinds(alerts))
	}
	alerts := EvaluateGoldSignals(&st, dec, 92, now+2000)
	if len(alerts) != 1 || alerts[0].Kind != GoldAlertBuyZone {
		t.Fatalf("expected buy_zone alert, got %v", alertKinds(alerts))
	}
	if !strings.Contains(alerts[0].Message, "买入区间") || alerts[0].Tag != "stickykee_gold_buy_zone" {
		t.Fatalf("unexpected alert: %+v", alerts[0])
	}
}

func TestEvaluateGoldSignalsTakeProfitStopBreakout(t *testing.T) {
	dec := testGoldDecision()
	var st GoldSignalState
	now := int64(2_000_000)
	EvaluateGoldSignals(&st, dec, 85, now) // 基线：未触发任何节点

	// 到达止盈①（100）：102 同时未突破 110。
	alerts := EvaluateGoldSignals(&st, dec, 102, now+1000)
	if len(alerts) != 1 || alerts[0].Kind != GoldAlertTakeProfit1 {
		t.Fatalf("expected only tp1, got %v", alertKinds(alerts))
	}
	// 到达止盈②（115）并突破近10日高点（110）。
	alerts = EvaluateGoldSignals(&st, dec, 116, now+2000)
	if len(alerts) != 2 || !hasKind(alerts, GoldAlertTakeProfit2) || !hasKind(alerts, GoldAlertBreakout) {
		t.Fatalf("expected tp2+breakout, got %v", alertKinds(alerts))
	}
	// 到达止盈③（130）。
	alerts = EvaluateGoldSignals(&st, dec, 132, now+3000)
	if len(alerts) != 1 || alerts[0].Kind != GoldAlertTakeProfit3 {
		t.Fatalf("expected tp3, got %v", alertKinds(alerts))
	}
	// 触及止损（80）。
	alerts = EvaluateGoldSignals(&st, dec, 79, now+4000)
	if len(alerts) != 1 || alerts[0].Kind != GoldAlertStopLoss {
		t.Fatalf("expected stop_loss, got %v", alertKinds(alerts))
	}
	// 同一止损持续中不重复提醒。
	if alerts = EvaluateGoldSignals(&st, dec, 75, now+5000); len(alerts) != 0 {
		t.Fatalf("persistent stop should not repeat, got %v", alertKinds(alerts))
	}
	// 回到止损上方再跌破，但冷却期内仍不重复。
	EvaluateGoldSignals(&st, dec, 85, now+6000)
	if alerts = EvaluateGoldSignals(&st, dec, 79, now+7000); len(alerts) != 0 {
		t.Fatalf("cooldown should suppress stop repeat, got %v", alertKinds(alerts))
	}
	// 冷却结束后再次跌破 → 重新提醒。
	afterCooldown := now + int64(GoldSignalCooldown/time.Millisecond) + 10_000
	EvaluateGoldSignals(&st, dec, 85, afterCooldown-2000)
	alerts = EvaluateGoldSignals(&st, dec, 79, afterCooldown)
	if len(alerts) != 1 || alerts[0].Kind != GoldAlertStopLoss {
		t.Fatalf("expected re-armed stop alert, got %v", alertKinds(alerts))
	}
}

func TestEvaluateGoldSignalsScoreChange(t *testing.T) {
	dec := testGoldDecision()
	var st GoldSignalState
	now := int64(3_000_000)
	EvaluateGoldSignals(&st, dec, 120, now)

	// 决策未变：不提醒。
	if alerts := EvaluateGoldSignals(&st, dec, 120, now+1000); len(alerts) != 0 {
		t.Fatalf("unchanged decision should not alert, got %v", alertKinds(alerts))
	}
	next := dec
	next.Score = 3
	next.Action = "持有 / 轻仓试探"
	alerts := EvaluateGoldSignals(&st, next, 120, now+2000)
	if len(alerts) != 1 || alerts[0].Kind != GoldAlertScoreChange {
		t.Fatalf("expected score_change, got %v", alertKinds(alerts))
	}
	if !strings.Contains(alerts[0].Message, "5/7 → 3/7") || !strings.Contains(alerts[0].Message, "持有 / 轻仓试探") {
		t.Fatalf("unexpected score message: %s", alerts[0].Message)
	}
}

func TestEvaluateGoldSignalsIgnoresInvalid(t *testing.T) {
	dec := QuantDecision{Score: 1, ScoreMax: 7, Action: "观望"}
	var st GoldSignalState
	if alerts := EvaluateGoldSignals(&st, dec, 0, 1); len(alerts) != 0 {
		t.Fatalf("zero price should not alert")
	}
	if st.Initialized {
		t.Fatal("zero price should not initialize state")
	}
	if alerts := EvaluateGoldSignals(nil, dec, 100, 1); alerts != nil {
		t.Fatal("nil state should return nil")
	}
}
