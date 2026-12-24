package jdfinance

// 行情数据层：期市速览、交易/挂单时段、内外盘价差。
//
// 全部来自京东金融积存金 H5 的免登录接口（已实测，见下），不含任何交易动作：
//   - queryMarketTdPriceListNoPin ：期市品种报价（沪金/沪银/原油…）
//   - getTradeAndOrderPlaceTimeStatus ：当前是否可交易、可否挂单、距离收盘秒数
//   - getGoldQuoteAndSpreads ：同一时间轴上的伦敦金、上金所 AU9999 与内外价差

import (
	"context"
	"strconv"
	"strings"
)

const (
	pathMarketTD    = "/gw/generic/hj/h5/m/queryMarketTdPriceListNoPin"
	pathTradeWindow = "/gw/generic/hj/h5/m/getTradeAndOrderPlaceTimeStatus"
	pathGoldSpread  = "/gw2/generic/quotegate/h5/m/getGoldQuoteAndSpreads"
)

// MarketQuote 一个期市品种的实时报价。
type MarketQuote struct {
	Code      string  `json:"code"`
	Name      string  `json:"name"`
	Price     float64 `json:"price"`
	Change    float64 `json:"change"`
	ChangePct float64 `json:"changePct"`
	Up        bool    `json:"up"`
	Closed    bool    `json:"closed"`
}

// TradeWindow 交易与挂单窗口状态。
type TradeWindow struct {
	Trading        bool `json:"trading"`
	OrderPlacement bool `json:"orderPlacement"`
	// CloseInSeconds 距收盘秒数（上游 closeTradeTimes，已收盘时可能为 0）。
	CloseInSeconds int `json:"closeInSeconds"`
}

// GoldPoint 时间序列上的一个点：T 为 "2006-01-02 15:04" 或 "15:04"。
type GoldPoint struct {
	T string  `json:"t"`
	V float64 `json:"v"`
}

// GoldSpread 同轴的三条序列：伦敦金（折人民币）、上金所 AU9999、内外价差（AU9999 - 伦敦金）。
type GoldSpread struct {
	Start  string      `json:"start"`
	End    string      `json:"end"`
	Middle string      `json:"middle"`
	London []GoldPoint `json:"london"`
	Au9999 []GoldPoint `json:"au9999"`
	Spread []GoldPoint `json:"spread"`
}

// MarketQuotes 取期市速览（免登录）。
func (c *Client) MarketQuotes(ctx context.Context) ([]MarketQuote, error) {
	raw, err := c.callPublic(ctx, pathMarketTD, map[string]any{"productSku": c.productSku}, "期市行情")
	if err != nil {
		return nil, err
	}
	wrapper := decodeObject(raw)
	items := list(wrapper, "result")
	out := make([]MarketQuote, 0, len(items))
	for _, it := range items {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		q := MarketQuote{
			Code:  str(m, "code"),
			Name:  str(m, "title1"),
			Price: num(m, "title2"),
			// title3 是涨跌额、title4 是带百分号的涨跌幅（如 "+1.22%"）
			Change:    num(m, "title3"),
			ChangePct: parsePercent(str(m, "title4")),
			Up:        str(m, "growState") == "1",
			Closed:    str(m, "balanceState") != "0",
		}
		if q.Code == "" && q.Name == "" {
			continue
		}
		out = append(out, q)
	}
	if len(out) == 0 {
		return nil, upstreamError("京东金融「期市行情」返回为空")
	}
	return out, nil
}

// TradeWindows 取交易/挂单窗口状态（免登录）。
func (c *Client) TradeWindows(ctx context.Context) (TradeWindow, error) {
	raw, err := c.callPublic(ctx, pathTradeWindow, map[string]any{"productSku": c.productSku}, "交易时段")
	if err != nil {
		return TradeWindow{}, err
	}
	wrapper := decodeObject(raw)
	return TradeWindow{
		Trading:        boolOf(wrapper, "tradeTime"),
		OrderPlacement: boolOf(wrapper, "orderPlacementTime"),
		CloseInSeconds: intOf(wrapper, "closeTradeTimes"),
	}, nil
}

// GoldSpreadSeries 取当天（07:00→次日 06:00）伦敦金 / AU9999 / 内外价差序列（免登录）。
func (c *Client) GoldSpreadSeries(ctx context.Context) (GoldSpread, error) {
	raw, err := c.callPublic(ctx, pathGoldSpread, map[string]any{"productSku": c.productSku}, "黄金报价")
	if err != nil {
		return GoldSpread{}, err
	}
	data := obj(decodeObject(raw), "data")
	out := GoldSpread{
		Start:  str(data, "startTime"),
		End:    str(data, "endTime"),
		Middle: str(data, "middleTime"),
		London: pairSeries(list(data, "londonQuoteList")),
		Au9999: pairSeries(list(data, "au9999QuoteList")),
		Spread: pairSeries(list(data, "spreadList")),
	}
	if len(out.Spread) == 0 && len(out.Au9999) == 0 {
		return GoldSpread{}, upstreamError("京东金融「黄金报价」未返回序列")
	}
	return out, nil
}

// pairSeries 把 [[时间, 数值], ...] 的二维数组解析成点列。
//
// 上游数值是字符串（如 "-2.21"），个别点可能为空串，直接跳过而不是当成 0，
// 避免在价差曲线上画出假的零值。
func pairSeries(items []any) []GoldPoint {
	out := make([]GoldPoint, 0, len(items))
	for _, it := range items {
		pair, ok := it.([]any)
		if !ok || len(pair) < 2 {
			continue
		}
		t, _ := pair[0].(string)
		raw, _ := pair[1].(string)
		v, err := strconv.ParseFloat(strings.TrimSpace(raw), 64)
		if err != nil || t == "" {
			continue
		}
		out = append(out, GoldPoint{T: t, V: v})
	}
	return out
}

// parsePercent 解析 "+1.22%" / "-5.08%" 这类带符号百分数，返回百分数值（1.22 / -5.08）。
func parsePercent(s string) float64 {
	s = strings.TrimSpace(strings.TrimSuffix(strings.TrimSpace(s), "%"))
	s = strings.TrimPrefix(s, "+")
	v, err := strconv.ParseFloat(s, 64)
	if err != nil {
		return 0
	}
	return v
}

func boolOf(m map[string]any, key string) bool {
	v, ok := m[key].(bool)
	return ok && v
}
