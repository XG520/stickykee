package jdfinance

import (
	"context"
	"strings"
)

// pathTradeList 交易流水（逐笔买入/卖出），对应 M 站「交易记录」页。
// 持仓接口只返回当前仍持有的订单，整笔卖完的订单会消失，因此卖出流水只能从这里取。
const pathTradeList = "/gw2/generic/CfGoldWeb/h5/m/cfQueryTradeList"

// tradeFetchPages 「账户快照」里内联的流水页数（每页 50 笔）。
// 请求 account 时只带最近 2 页供概览，全量逐笔走 FetchTrades 分页接口。
const tradeFetchPages = 2

// 成交方向。side 为空表示买入+卖出混合。
const (
	SideAll  = ""
	SideBuy  = "buy"
	SideSell = "sell"
)

// tradeTypeFilter 上游 tradeType 数组取值（实测："SELL_GOLD" 只返回卖出，"BUY_GOLD" 只返回买入）。
var tradeTypeFilter = map[string][]string{
	SideSell: {"SELL_GOLD"},
	SideBuy:  {"BUY_GOLD"},
}

// Trade 单笔成交。
type Trade struct {
	OrderID string `json:"order_id"`
	// Side 归一后的方向：buy / sell（上游用 goldTradeType 1/2、tradeType BUY_GOLD/SELL_GOLD 表达）。
	Side        string  `json:"side"`
	TradeType   string  `json:"trade_type,omitempty"`
	SubType     string  `json:"sub_type,omitempty"`
	Gram        float64 `json:"gram"`
	Price       float64 `json:"price"`
	Amount      float64 `json:"amount"` // 买入为支付金额，卖出为到账金额（上游已扣手续费）
	Fee         float64 `json:"fee,omitempty"`
	Time        int64   `json:"time"` // 业务时间（毫秒）
	StatusDesc  string  `json:"status_desc,omitempty"`
	Conditional bool    `json:"conditional,omitempty"`
	// Success 是否成交成功。上游会保留失败单（"实时卖金失败"等），
	// 失败单同样有克重但不计入账户累计卖出，展示时必须与之区分，否则对账不上。
	Success bool `json:"success"`
}

// TradePage 一页成交流水。
type TradePage struct {
	Trades  []Trade `json:"trades"`
	Page    int     `json:"page"`
	Size    int     `json:"size"`
	HasMore bool    `json:"has_more"`
}

// FetchTrades 拉取一页成交流水。side 为空取买入+卖出混合，上游按时间倒序返回。
// 用于 App「交易流水」的逐笔查看与「只看卖出」筛选，可翻页覆盖全部历史。
func (c *Client) FetchTrades(ctx context.Context, cookie string, page, size int, side string) (*TradePage, error) {
	if page <= 0 {
		page = 1
	}
	if size <= 0 {
		size = 20
	}
	if size > 50 {
		size = 50 // 与上游「交易记录」页保持一致，过大容易被限流
	}
	types := []string{}
	if v, ok := tradeTypeFilter[side]; ok {
		types = v
	}

	raw, err := c.call(ctx, cookie, pathTradeList, map[string]any{
		"productSku": c.productSku,
		"pageIndex":  page,
		"pageSize":   size,
		"tradeType":  types,
		"queryTime":  "",
	}, "交易流水")
	if err != nil {
		return nil, err
	}
	wrapper := decodeObject(raw)
	if code := str(wrapper, "code"); code != "" && code != "00000000" {
		msg := str(wrapper, "message")
		if msg == "" {
			msg = code
		}
		if looksLikeAuthFailure(msg) {
			return nil, credentialError("京东金融凭证已失效：" + msg)
		}
		return nil, upstreamError("京东金融「交易流水」返回异常：" + msg)
	}

	out := &TradePage{Trades: []Trade{}, Page: page, Size: size}
	data := obj(wrapper, "data")
	if data == nil {
		return out, nil
	}
	rows := list(data, "tradeOrderRes")
	for _, it := range rows {
		if m, ok := it.(map[string]any); ok {
			out.Trades = append(out.Trades, parseTrade(m))
		}
	}
	// 满页即认为还有下一页；最后一页恰好满页时最多多一次空请求，不影响正确性。
	out.HasMore = len(rows) >= size
	return out, nil
}

// fetchTrades 抓取账户快照内联的最近几页流水。
func (c *Client) fetchTrades(ctx context.Context, cookie string, pages int) ([]Trade, error) {
	if pages <= 0 {
		return nil, nil
	}
	out := make([]Trade, 0, 50*pages)
	for page := 1; page <= pages; page++ {
		res, err := c.FetchTrades(ctx, cookie, page, 50, SideAll)
		if err != nil {
			return nil, err
		}
		out = append(out, res.Trades...)
		if !res.HasMore {
			break
		}
	}
	return out, nil
}

// parseTrade 把上游一行成交（金额/克重均为字符串，isConditional 为 0/1）映射为 Trade。
// 方向优先看 goldTradeType（1 买 / 2 卖），缺失时回退 tradeType 枚举。
func parseTrade(m map[string]any) Trade {
	side := "buy"
	if str(m, "goldTradeType") == "2" || strings.EqualFold(str(m, "tradeType"), "SELL_GOLD") {
		side = "sell"
	}
	desc := str(m, "orderStatusDesc")
	return Trade{
		OrderID:     str(m, "jdorderId"),
		Side:        side,
		TradeType:   str(m, "tradeType"),
		SubType:     str(m, "subTradeType"),
		Gram:        num(m, "orderGram"),
		Price:       num(m, "orderPrice"),
		Amount:      num(m, "orderAmount"),
		Fee:         num(m, "totalAdvancefee"),
		Time:        int64(num(m, "bizTime")),
		StatusDesc:  desc,
		Conditional: truthy(m["isConditional"]),
		Success:     tradeSucceeded(desc, str(m, "orderStatusNum")),
	}
}

// tradeSucceeded 判定成交结果。上游状态文案形如「实时卖金成功 / 限价卖金失败」，
// 状态码成功值为 COMPLETE（买入）与 REDEEM_SUCC（卖出）。
// 判定默认放行：只有明确失败才剔除，避免因文案改版把真实成交隐藏掉。
func tradeSucceeded(desc, statusNum string) bool {
	if strings.Contains(desc, "失败") {
		return false
	}
	if desc == "" && statusNum != "" && statusNum != "COMPLETE" && statusNum != "REDEEM_SUCC" {
		return false
	}
	return true
}

// truthy 兼容上游布尔字段的多种写法（0/1、true、"1"）。
func truthy(v any) bool {
	switch t := v.(type) {
	case bool:
		return t
	case float64:
		return t != 0
	case string:
		s := strings.TrimSpace(strings.ToLower(t))
		return s == "true" || s == "1" || s == "y"
	}
	return false
}
