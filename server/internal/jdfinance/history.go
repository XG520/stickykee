package jdfinance

import (
	"context"
	"encoding/json"
	"sort"
	"strings"
	"time"
)

// 积存金价格历史（走势图接口）：用于量化分析的趋势拟合与相关性校验。
//
// cfGetPriceTrendChart 只吐当天分时（上游忽略一切日期参数，实测十余个候选参数名全部无效），
// 因此它只承担「实时」周期；更长周期走下面的 historyPrices。
const pathPriceTrend = "/gw2/generic/hj/h5/m/cfGetPriceTrendChart"

// 积存金每日历史价：近一月/近半年/近一年/日K 的数据源。
// 上游按周期返回「每天一个价」，免登录，参数名固定为 period。
const pathHistoryPrices = "/gw/generic/hj/h5/m/historyPrices"

// dailyPeriodDays 上游 period 取值与实测覆盖的自然日数（交易日口径，遇周末不补点）。
var dailyPeriodDays = map[string]int{"w": 7, "m": 30, "q": 92, "h": 183, "y": 365}

// beijing 平台报价时区（北京时间，无夏令时）。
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
	now := time.Now().In(beijing)

	// 注意：上游对该接口的日期参数完全不生效（实测 beginTime/endTime 及十余个候选参数名均被忽略），
	// 它恒定返回当天分时点位。因此本方法只用于「实时」周期；长周期请用 DailyPrices。
	reqData := map[string]any{
		"appChannel": "11",
		"beginTime":  begin.Format("2006-01-02 15:04:05"),
		"endTime":    now.Format("2006-01-02 15:04:05"),
		"priceType":  priceType,
		"productSku": c.productSku,
	}
	var raw json.RawMessage
	var err error
	if strings.TrimSpace(cookie) == "" {
		raw, err = c.callPublic(ctx, pathPriceTrend, reqData, "价格历史")
	} else {
		raw, err = c.call(ctx, cookie, pathPriceTrend, reqData, "价格历史")
	}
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

// DailyPeriod 校验并归一化每日历史价的周期标识。
//
//	period 取值：w=近一周 / m=近一月 / q=近三月 / h=近半年 / y=近一年；非法值回落 m。
func DailyPeriod(period string) string {
	period = strings.ToLower(strings.TrimSpace(period))
	if _, ok := dailyPeriodDays[period]; ok {
		return period
	}
	return "m"
}

// DailyPrices 拉取积存金每日历史价，按时间升序返回（每天一个点，北京时间零点）。
//
//	period    w|m|q|h|y，覆盖 7/30/92/183/365 个自然日
//	priceType buy / sell（上游该接口对两者返回同一序列，仅保持一致传参）
//
// 与 PriceHistory 的区别：这里拿到的是「每日一个价」，没有日内高低，
// 因此只能画日收盘价曲线；需要 OHLC 的日K柱由上层按收盘价序列显式标注口径后合成。
func (c *Client) DailyPrices(ctx context.Context, cookie string, period string, priceType string) ([]PricePoint, error) {
	period = DailyPeriod(period)
	if priceType != "sell" {
		priceType = "buy"
	}

	reqData := map[string]any{
		"appChannel": "11",
		"period":     period,
		"priceType":  priceType,
		"productSku": c.productSku,
	}
	var raw json.RawMessage
	var err error
	if strings.TrimSpace(cookie) == "" {
		raw, err = c.callPublic(ctx, pathHistoryPrices, reqData, "每日历史价")
	} else {
		raw, err = c.call(ctx, cookie, pathHistoryPrices, reqData, "每日历史价")
	}
	if err != nil {
		return nil, err
	}

	// 该接口的业务失败藏在 resultData 内（信封 success 仍为 true），必须单独判。
	wrapper := decodeObject(raw)
	items := list(wrapper, "datas")
	if len(items) == 0 {
		msg := str(wrapper, "msg")
		switch {
		case msg == "":
			return nil, upstreamError("京东金融「每日历史价」未返回数据")
		case looksLikeAuthFailure(msg):
			return nil, credentialError("京东金融凭证已失效：" + msg)
		default:
			return nil, upstreamError("京东金融「每日历史价」返回异常：" + msg)
		}
	}

	bucket := make(map[int64]float64, len(items))
	for _, it := range items {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		// time 是毫秒时间戳，落在北京时间零点
		ms := num(m, "time")
		price := num(m, "price")
		if ms <= 0 || price <= 0 {
			continue
		}
		sec := int64(ms) / 1000
		day := time.Unix(sec, 0).In(beijing)
		start := time.Date(day.Year(), day.Month(), day.Day(), 0, 0, 0, 0, beijing).Unix()
		bucket[start] = price
	}
	if len(bucket) == 0 {
		return nil, upstreamError("京东金融「每日历史价」无有效点位")
	}

	out := make([]PricePoint, 0, len(bucket))
	for t, p := range bucket {
		out = append(out, PricePoint{T: t, Price: p})
	}
	sort.Slice(out, func(a, b int) bool { return out[a].T < out[b].T })
	return out, nil
}
