package market

// 交易记录维度：把逐笔成交纳入量化决策，分析执行质量与真实成本。
//
// 算法全部为公开标准，不含拟合与寻优：
//   - FIFO（先进先出）配对计算已实现盈亏：会计通用口径，适合无杠杆、可分批申赎的积存金；
//   - 到账单价 = 到账金额 ÷ 克重（卖出已扣手续费），与买入成本价同口径可比；
//   - 择时质量 = 卖出加权均价相对当前价的机会成本 (现价 − 卖出均价) × 卖出克重；
//   - 交易成本率 = 手续费合计 ÷ 成交金额合计；
//   - 换手率 = 累计成交克重 ÷ 当前持仓克重；
//   - 持有天数按 FIFO 批次克重加权。
//
// 只统计成交成功的记录：上游会保留「实时卖金失败」等失败单，它们有克重但不计入资产，
// 混入会同时污染成本与胜率。

import (
	"fmt"
	"math"
	"sort"
	"strings"
)

// JDTrade 一笔成交（与京东「交易记录」字段一一对应，失败单由 Success 标记）。
type JDTrade struct {
	Side    string  `json:"side"`
	Gram    float64 `json:"gram"`
	Price   float64 `json:"price"`
	Amount  float64 `json:"amount"`
	Fee     float64 `json:"fee"`
	Time    int64   `json:"time"`
	Success bool    `json:"success"`
}

// QuantJDTradeFlow 交易记录维度的分析输出。
type QuantJDTradeFlow struct {
	Available    bool `json:"available"`
	TotalTrades  int  `json:"total_trades"`
	FailedTrades int  `json:"failed_trades"`
	Buys         int  `json:"buys"`
	Sells        int  `json:"sells"`

	BuyGram       float64 `json:"buy_gram"`
	SellGram      float64 `json:"sell_gram"`
	NetInflowGram float64 `json:"net_inflow_gram"`
	BuyAmount     float64 `json:"buy_amount"`
	SellAmount    float64 `json:"sell_amount"`
	BuyAvgPrice   float64 `json:"buy_avg_price"`
	SellAvgPrice  float64 `json:"sell_avg_price"`
	FeeTotal      float64 `json:"fee_total"`
	FeePct        float64 `json:"fee_pct_of_amount"`

	// FIFO 已实现盈亏（只覆盖能与买入配对的卖出部分）
	RealizedPnL    float64 `json:"realized_pnl"`
	RealizedPnLPct float64 `json:"realized_pnl_pct"`
	ClosedGram     float64 `json:"closed_gram"`
	ClosedLots     int     `json:"closed_lots"`
	WinLots        int     `json:"win_lots"`
	WinRatePct     float64 `json:"win_rate_pct"`
	AvgHoldDays    float64 `json:"avg_hold_days"`

	// 择时质量：卖出均价 vs 当前价
	SellVsLivePct      float64 `json:"sell_vs_live_pct"`
	SellOpportunityCny float64 `json:"sell_opportunity_cny"`

	TurnoverRatio   float64 `json:"turnover_ratio"`
	Recent30dTrades int     `json:"recent_30d_trades"`
	Recent90dTrades int     `json:"recent_90d_trades"`
	LastTradeAtMs   int64   `json:"last_trade_at_ms"`

	Notes []string `json:"notes"`
}

type jdLot struct {
	gram  float64
	price float64 // 元/克（买入支付金额 ÷ 克重）
	time  int64
}

// AnalyzeJDTrades 对成交记录做 FIFO 配对与执行质量分析。
// livePrice 为当前参考价（元/克），holdingsGram 为当前持仓克重，nowMs 为当前时间。
func AnalyzeJDTrades(trades []JDTrade, livePrice, holdingsGram float64, nowMs int64) *QuantJDTradeFlow {
	ok := make([]JDTrade, 0, len(trades))
	failed := 0
	for _, t := range trades {
		if !t.Success {
			failed++
			continue
		}
		if t.Gram <= 0 {
			continue
		}
		ok = append(ok, t)
	}
	if len(ok) < 2 {
		return nil
	}
	// 上游按时间倒序返回，FIFO 配对必须按时间正序
	sort.SliceStable(ok, func(i, j int) bool { return ok[i].Time < ok[j].Time })

	flow := &QuantJDTradeFlow{
		Available:    true,
		TotalTrades:  len(ok) + failed,
		FailedTrades: failed,
	}
	queue := make([]jdLot, 0, len(ok))
	var realized, closedGram, holdDaysWeighted, closedCost float64

	for _, t := range ok {
		if strings.EqualFold(t.Side, "buy") {
			flow.Buys++
			flow.BuyGram += t.Gram
			flow.BuyAmount += t.Amount
			if t.Amount <= 0 { // 兜底：上游金额缺失时用价格×克重
				queue = append(queue, jdLot{gram: t.Gram, price: t.Price, time: t.Time})
			} else {
				queue = append(queue, jdLot{gram: t.Gram, price: t.Amount / t.Gram, time: t.Time})
			}
			if t.Time > flow.LastTradeAtMs {
				flow.LastTradeAtMs = t.Time
			}
			if nowMs-t.Time <= 30*86400000 {
				flow.Recent30dTrades++
			}
			if nowMs-t.Time <= 90*86400000 {
				flow.Recent90dTrades++
			}
			continue
		}

		flow.Sells++
		flow.SellGram += t.Gram
		flow.SellAmount += t.Amount
		flow.FeeTotal += t.Fee
		if t.Time > flow.LastTradeAtMs {
			flow.LastTradeAtMs = t.Time
		}
		if nowMs-t.Time <= 30*86400000 {
			flow.Recent30dTrades++
		}
		if nowMs-t.Time <= 90*86400000 {
			flow.Recent90dTrades++
		}

		// 到账单价（已扣手续费），与买入成本同口径
		netUnit := t.Amount / t.Gram
		remaining := t.Gram
		for remaining > 1e-9 && len(queue) > 0 {
			l := &queue[0]
			take := math.Min(remaining, l.gram)
			pnl := (netUnit - l.price) * take
			realized += pnl
			closedGram += take
			closedCost += l.price * take
			flow.ClosedLots++
			if pnl > 0 {
				flow.WinLots++
			}
			if t.Time > l.time {
				holdDaysWeighted += float64(t.Time-l.time) / 86400000.0 * take
			}
			l.gram -= take
			remaining -= take
			if l.gram <= 1e-9 {
				queue = queue[1:]
			}
		}
		// remaining > 0 表示卖出了本页历史之外的早期买入，无法配对，不计入已实现盈亏
	}

	flow.NetInflowGram = flow.BuyGram - flow.SellGram
	if flow.BuyGram > 0 {
		flow.BuyAvgPrice = flow.BuyAmount / flow.BuyGram
	}
	if flow.SellGram > 0 {
		// 成交单价 = (到账 + 手续费) ÷ 克重，便于与现价、买入成本横向比较
		flow.SellAvgPrice = (flow.SellAmount + flow.FeeTotal) / flow.SellGram
		if flow.BuyAmount+flow.SellAmount+flow.FeeTotal > 0 {
			flow.FeePct = flow.FeeTotal / (flow.BuyAmount + flow.SellAmount + flow.FeeTotal) * 100
		}
	}
	if closedCost > 0 {
		flow.RealizedPnL = realized
		flow.RealizedPnLPct = realized / closedCost * 100
	}
	flow.ClosedGram = closedGram
	if flow.ClosedLots > 0 {
		flow.WinRatePct = float64(flow.WinLots) / float64(flow.ClosedLots) * 100
	}
	if closedGram > 0 {
		flow.AvgHoldDays = holdDaysWeighted / closedGram
	}
	if livePrice > 0 && flow.SellAvgPrice > 0 {
		flow.SellVsLivePct = (flow.SellAvgPrice/livePrice - 1) * 100
		flow.SellOpportunityCny = (livePrice - flow.SellAvgPrice) * flow.SellGram
	}
	if holdingsGram > 0 {
		flow.TurnoverRatio = (flow.BuyGram + flow.SellGram) / holdingsGram
	}

	flow.Notes = jdTradeNotes(flow)
	return flow
}

// jdTradeNotes 把数字翻译成可执行的观察结论（只陈述事实与口径，不构成交易建议）。
func jdTradeNotes(f *QuantJDTradeFlow) []string {
	out := make([]string, 0, 4)
	if f.ClosedLots > 0 {
		out = append(out, fmt.Sprintf(
			"FIFO 已实现盈亏 %+.2f 元（%.2f%%，覆盖已配对卖出 %.4f 克、%d 批次，胜率 %.0f%%）",
			f.RealizedPnL, f.RealizedPnLPct, f.ClosedGram, f.ClosedLots, f.WinRatePct))
	}
	if f.SellAvgPrice > 0 && math.Abs(f.SellVsLivePct) >= 0.01 {
		if f.SellOpportunityCny > 0 {
			out = append(out, fmt.Sprintf(
				"卖出加权均价低于现价 %.2f%%，按已卖克重折算的机会成本约 %.2f 元（卖早了，但锁定的是确定性收益）",
				-math.Abs(f.SellVsLivePct), f.SellOpportunityCny))
		} else {
			out = append(out, fmt.Sprintf(
				"卖出加权均价高于现价 %.2f%%，已卖部分相对现价多锁定约 %.2f 元",
				math.Abs(f.SellVsLivePct), -f.SellOpportunityCny))
		}
	}
	if f.TurnoverRatio > 0 {
		out = append(out, fmt.Sprintf(
			"换手率 %.2f 倍（累计成交 %.4f 克 ÷ 当前持仓），近 30 天 %d 笔、近 90 天 %d 笔",
			f.TurnoverRatio, f.BuyGram+f.SellGram, f.Recent30dTrades, f.Recent90dTrades))
	}
	if f.AvgHoldDays > 0 {
		out = append(out, fmt.Sprintf("FIFO 加权平均持有 %.0f 天，卖出侧手续费合计 %.2f 元（占成交额 %.3f%%）",
			f.AvgHoldDays, f.FeeTotal, f.FeePct))
	}
	return out
}
