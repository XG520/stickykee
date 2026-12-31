package jdfinance

// 公开行情数据源：不依赖用户登录凭证，也不依赖外部设备状态。
//
// 覆盖两类数据：
//  1. 积存金实时报价（单值 + 昨收 + 涨跌）；
//  2. 公开行情快照：伦敦金、离岸人民币、美元指数与国内黄金 T+D，
//     用于计算结构性溢价与跨市场参考。
//
// 只做只读解析，不包含任何交易动作；字段解析对字符串/数字混用做容错。

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

const (
	// pathPublicLatestPrice 积存金公开实时报价接口（免登录）。
	pathPublicLatestPrice = "/gw/generic/hj/h5/m/latestPrice"
	// publicQuoteBase 公开行情快照网关。
	publicQuoteBase = "https://quoteapi.jd.com/appstock/app/q"
)

// PublicPrice 积存金公开实时报价。
type PublicPrice struct {
	Price        float64
	PrevClose    float64
	ChangeAmount float64
	ChangePct    float64
	TimeMs       int64
	ProductSku   string
}

// PublicMarketQuote 公开行情快照（只保留分析需要的字段）。
type PublicMarketQuote struct {
	Name      string
	Code      string
	Price     float64
	Change    float64
	ChangePct float64
	Open      float64
	PrevClose float64
	High      float64
	Low       float64
	Bid       float64
	Ask       float64
	TimeMs    int64
}

// PublicLatestPrice 拉取积存金公开实时报价（免登录、不依赖外部传感器）。
func (c *Client) PublicLatestPrice(ctx context.Context) (PublicPrice, error) {
	raw, err := c.do(ctx, "", pathPublicLatestPrice, nil, "实时金价")
	if err != nil {
		return PublicPrice{}, err
	}
	resultData, err := unwrap(raw, "实时金价")
	if err != nil {
		return PublicPrice{}, err
	}
	wrapper := decodeObject(resultData)
	datas := obj(wrapper, "datas")
	if datas == nil {
		return PublicPrice{}, upstreamError("平台「实时金价」响应格式异常")
	}
	out := PublicPrice{
		Price:        num(datas, "price"),
		PrevClose:    num(datas, "yesterdayPrice"),
		ChangeAmount: num(datas, "upAndDownAmt"),
		ChangePct:    parsePercent(str(datas, "upAndDownRate")),
		ProductSku:   str(datas, "productSku"),
	}
	if rawTime := str(datas, "time"); rawTime != "" {
		if v, perr := strconv.ParseInt(strings.TrimSpace(rawTime), 10, 64); perr == nil {
			out.TimeMs = v
			if out.TimeMs > 0 && out.TimeMs < 1e12 {
				out.TimeMs *= 1000
			}
		}
	}
	if out.Price <= 0 {
		return PublicPrice{}, upstreamError("平台「实时金价」未返回有效价格")
	}
	if out.ChangePct == 0 && out.PrevClose > 0 {
		out.ChangePct = (out.Price/out.PrevClose - 1) * 100
	}
	if out.ChangeAmount == 0 && out.PrevClose > 0 {
		out.ChangeAmount = out.Price - out.PrevClose
	}
	return out, nil
}

// QuoteXAUUSD 伦敦金（美元/盎司）实时快照。
func (c *Client) QuoteXAUUSD(ctx context.Context) (PublicMarketQuote, error) {
	return c.fetchQuote(ctx, c.buildKlineURL("WG-XAUUSD", "120", "", time.Now()))
}

// QuoteUSDCNH 离岸人民币实时快照。
func (c *Client) QuoteUSDCNH(ctx context.Context) (PublicMarketQuote, error) {
	return c.fetchQuote(ctx, c.buildKlineURL("FX-USDCNH", "1", "1", time.Now()))
}

// QuoteDXY 美元指数实时快照。
func (c *Client) QuoteDXY(ctx context.Context) (PublicMarketQuote, error) {
	return c.fetchQuote(ctx, c.buildKlineURL("FX-DXY", "1", "1", time.Now()))
}

// QuoteGoldTD 国内黄金 T+D 实时快照。
func (c *Client) QuoteGoldTD(ctx context.Context) (PublicMarketQuote, error) {
	return c.fetchQuote(ctx, c.buildMinuteURL("SGE-Au%28T%2BD%29", time.Now()))
}

func (c *Client) buildKlineURL(ucode, typ, fq string, now time.Time) string {
	ts := now.UnixMilli()
	dateTime := now.In(beijing).Format("20060102150405")
	var b strings.Builder
	b.WriteString(publicQuoteBase)
	b.WriteString("/kline/mk/query?uCode=")
	b.WriteString(ucode)
	if fq != "" {
		b.WriteString("&fq=")
		b.WriteString(url.QueryEscape(fq))
	}
	b.WriteString("&type=")
	b.WriteString(url.QueryEscape(typ))
	b.WriteString("&count=1&dateTime=")
	b.WriteString(url.QueryEscape(dateTime))
	b.WriteString("&appChannel=jingdonggupiao&packageName=com.jd.jrapp&outsideChannel=&partner=jr_app&jrappVersion=7.0.10&platCode=2&plateCode=2&channel=jr8157&clientType=android&timestamp=")
	b.WriteString(strconv.FormatInt(ts, 10))
	b.WriteString("&appVersion=6.0.0&clientVersion=6.0.0")
	return b.String()
}

func (c *Client) buildMinuteURL(ucode string, now time.Time) string {
	ts := now.UnixMilli()
	return publicQuoteBase + "/minute/query?uCode=" + ucode +
		"&appChannel=jingdonggupiao&packageName=com.jd.jrapp&outsideChannel=&partner=jr_app&jrappVersion=7.0.10&platCode=2&plateCode=2&channel=jr8157&clientType=android&timestamp=" +
		strconv.FormatInt(ts, 10) + "&appVersion=6.0.0&clientVersion=6.0.0"
}

func (c *Client) fetchQuote(ctx context.Context, endpoint string) (PublicMarketQuote, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return PublicMarketQuote{}, upstreamError("构造行情请求失败")
	}
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("User-Agent", mobileUA)
	resp, err := c.http.Do(req)
	if err != nil {
		return PublicMarketQuote{}, transportError(err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxBodyBytes))
	if err != nil {
		return PublicMarketQuote{}, transportError(err)
	}
	if resp.StatusCode != http.StatusOK {
		return PublicMarketQuote{}, upstreamError(fmt.Sprintf("公开行情接口请求失败（HTTP %d）", resp.StatusCode))
	}
	var root map[string]any
	if err := json.Unmarshal(body, &root); err != nil {
		return PublicMarketQuote{}, upstreamError("解析公开行情响应失败")
	}
	resultData := obj(root, "resultData")
	data := obj(resultData, "data")
	qt := obj(data, "qt")
	items := list(qt, "data")
	if len(items) < 10 {
		return PublicMarketQuote{}, upstreamError("公开行情接口未返回有效快照")
	}
	out := PublicMarketQuote{
		Name:      quoteText(items[0]),
		Code:      quoteText(items[1]),
		Price:     quoteFloat(items[3]),
		Change:    quoteFloat(items[4]),
		ChangePct: parsePercent(quoteText(items[5])),
		Open:      quoteFloat(items[6]),
		PrevClose: quoteFloat(items[7]),
		High:      quoteFloat(items[8]),
		Low:       quoteFloat(items[9]),
	}
	if out.Price <= 0 {
		return PublicMarketQuote{}, upstreamError("公开行情快照价格无效")
	}
	if len(items) >= 2 {
		out.Bid = quoteFloat(items[len(items)-2])
		out.Ask = quoteFloat(items[len(items)-1])
	}
	for _, idx := range []int{46, 48, 49} {
		if len(items) > idx {
			if ms := int64(quoteFloat(items[idx])); ms > 0 {
				if ms < 1e12 {
					ms *= 1000
				}
				out.TimeMs = ms
				break
			}
		}
	}
	if out.ChangePct == 0 && out.PrevClose > 0 {
		out.ChangePct = (out.Price/out.PrevClose - 1) * 100
	}
	if out.Change == 0 && out.PrevClose > 0 {
		out.Change = out.Price - out.PrevClose
	}
	return out, nil
}

func quoteText(v any) string {
	switch t := v.(type) {
	case string:
		return strings.TrimSpace(t)
	case float64:
		return strconv.FormatFloat(t, 'f', -1, 64)
	case json.Number:
		return t.String()
	}
	return ""
}

func quoteFloat(v any) float64 {
	switch t := v.(type) {
	case float64:
		return t
	case json.Number:
		f, _ := t.Float64()
		return f
	case string:
		s := strings.TrimSpace(t)
		s = strings.ReplaceAll(s, ",", "")
		s = strings.TrimSuffix(s, "%")
		s = strings.TrimPrefix(s, "+")
		f, err := strconv.ParseFloat(s, 64)
		if err != nil {
			return 0
		}
		return f
	}
	return 0
}
