package jdfinance

import (
	"context"
	"sort"
	"time"
)

// 积存金价格历史（走势图接口）：用于量化分析的趋势拟合与相关性校验。
const pathPriceTrend = "/gw2/generic/hj/h5/m/cfGetPriceTrendChart"

// beijing 京东金融报价时区（北京时间，无夏令时）。
var beijing = time.FixedZone("CST", 8*3600)

// PricePoint 价格历史点位（秒级时间戳 + 元/克）。
type PricePoint struct {
	T     int64   `json:"t"`
	Price float64 `json:"price"`
}

// PriceHistory 拉取积存金历史报价，按时间升序返回（同一时间点去重，保留最后一条）。
//
//	days      回溯天数（1..365）
//	priceType buy=买入价 / sell=卖出价
//
// 该接口只返回报价点位，不含 OHLC 与成交量；聚合与清洗由量化分析侧完成，
// 以保持「接入数据」与既有分析数据集在同一套规范下处理。
func (c *Client) PriceHistory(ctx context.Context, cookie string, days int, priceType string) ([]PricePoint, error) {
	if days <= 0 {
		days = 180
	}
	if days > 365 {
		days = 365
	}
	if priceType != "sell" {
		priceType = "buy"
	}
	begin := time.Now().In(beijing).AddDate(0, 0, -days)

	raw, err := c.call(ctx, cookie, pathPriceTrend, map[string]any{
		"appChannel": "11",
		"beginTime":  begin.Format("2006-01-02 15:04:05"),
		"priceType":  priceType,
		"productSku": c.productSku,
	}, "价格历史")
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
		return nil, upstreamError("京东金融「价格历史」返回异常：" + msg)
	}
	data := obj(wrapper, "data")
	items := list(data, "dataList")
	if len(items) == 0 {
		return nil, upstreamError("京东金融「价格历史」未返回数据")
	}

	bucket := make(map[int64]float64, len(items))
	for _, it := range items {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		ts, err := time.ParseInLocation("2006-01-02 15:04:05", str(m, "goldPriceTime"), beijing)
		if err != nil {
			continue
		}
		price := num(m, "goldPrice")
		if price <= 0 {
			continue
		}
		bucket[ts.Unix()] = price
	}
	if len(bucket) == 0 {
		return nil, upstreamError("京东金融「价格历史」无有效点位")
	}

	out := make([]PricePoint, 0, len(bucket))
	for t, p := range bucket {
		out = append(out, PricePoint{T: t, Price: p})
	}
	sort.Slice(out, func(a, b int) bool { return out[a].T < out[b].T })
	return out, nil
}
