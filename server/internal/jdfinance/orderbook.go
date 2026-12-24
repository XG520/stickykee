package jdfinance

// 挂单报告：全市场按价格档的买卖挂单分布（京东金融「挂单报告」卡的同源数据）。
//
// 抓包实证（2026-12-24，Reqable）：
//
//	POST https://ms.jr.jd.com/gw2/generic/opdataapi/h5/m/getData
//	Content-Type: application/json
//	{"index":"gold_order_book_new","pageVo":{"pageSize":1,"page":1},"sortVo":{"time":"desc"}}
//
// 该接口免登录（只带页面 Origin/Referer 即可），不复用积存金 H5 的 form 网关，
// 所以这里单独拼请求，不经过 call()/callPublic()。
//
// 响应是「信封套字符串套字符串」三层：
//
//	{"resultData":{"code":"0000","data":["{\"levels\":\"[{\\\"price\\\":…}]\",…}"]}}
//
// resultData.data[0] 是 JSON 字符串，其 levels 字段又是一段 JSON 字符串。
// levels 每项字段：price 价格档、ol/os 两根挂单量序列、pl/ps 上游另两列（本图不用）。
// 实测：ol 的分布压在现价下方（买单挂单价），os 压在现价上方（卖单挂单价），
// 因此映射为 Buy=ol、Sell=os；京东 App 上红柱向上取 ol、绿柱向下取 os，
// 与抓包截图逐柱比对一致（红柱与 ol 相关 0.64、绿柱与 os 相关 0.87），不另做加工。

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
)

const (
	// jrGateway 京东金融（财富 PC / App）网关，与积存金 H5 网关不同域名。
	jrGateway = "https://ms.jr.jd.com"
	// pathOrderBook 挂单报告数据入口（opdataapi 的通用取数接口）。
	pathOrderBook = "/gw2/generic/opdataapi/h5/m/getData"
	// orderBookIndex 挂单报告的索引名，路径固定、靠这个 index 分流。
	orderBookIndex = "gold_order_book_new"
	// desktopUA 该网关按 PC 页面服务，桌面 UA + btfront Referer 才稳定返回数据。
	desktopUA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
		"Chrome/152.0.0.0 Safari/537.36 Edg/152.0.0.0"
)

// OrderLevel 一个价格档上的挂单量（单位：克）。
type OrderLevel struct {
	Price float64 `json:"price"`
	// Buy 买单挂单量（上游 ol）。
	Buy float64 `json:"buy"`
	// Sell 卖单挂单量（上游 os）。
	Sell float64 `json:"sell"`
}

// OrderBook 一张挂单报告快照。
type OrderBook struct {
	Pair   string  `json:"pair"`
	Price  float64 `json:"price"`
	Floor  float64 `json:"floor"`
	Ceil   float64 `json:"ceil"`
	Step   float64 `json:"step"`
	Period int     `json:"period"`
	// At 快照时间（毫秒），对应京东图右上角的「更新 MM-dd HH:mm」。
	At     int64        `json:"at"`
	View   string       `json:"view"`
	Levels []OrderLevel `json:"levels"`
	// BuyTotal/SellTotal 全档合计，便于二次分析直接取用，不重复加总。
	BuyTotal  float64 `json:"buyTotal"`
	SellTotal float64 `json:"sellTotal"`
}

// orderBookPayload 请求体：取最新一条快照（按 time 倒序、只取 1 条）。
type orderBookPayload struct {
	Index  string            `json:"index"`
	PageVo orderBookPageVo   `json:"pageVo"`
	SortVo map[string]string `json:"sortVo"`
}

type orderBookPageVo struct {
	PageSize int `json:"pageSize"`
	Page     int `json:"page"`
}

// OrderBook 取最新一张挂单报告快照（免登录）。
func (c *Client) OrderBook(ctx context.Context) (*OrderBook, error) {
	body, err := json.Marshal(orderBookPayload{
		Index:  orderBookIndex,
		PageVo: orderBookPageVo{PageSize: 1, Page: 1},
		SortVo: map[string]string{"time": "desc"},
	})
	if err != nil {
		return nil, upstreamError("挂单报告请求参数序列化失败")
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.jrBaseURL+pathOrderBook, bytes.NewReader(body))
	if err != nil {
		return nil, upstreamError("构造挂单报告请求失败")
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("Origin", "https://btfront.jd.com")
	req.Header.Set("Referer", "https://btfront.jd.com/")
	req.Header.Set("User-Agent", desktopUA)

	resp, err := c.http.Do(req)
	if err != nil {
		return nil, transportError(err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxBodyBytes))
	if err != nil {
		return nil, upstreamError("读取挂单报告响应失败")
	}
	if resp.StatusCode != http.StatusOK {
		return nil, upstreamError(fmt.Sprintf("挂单报告接口返回 HTTP %d", resp.StatusCode))
	}
	return parseOrderBook(raw)
}

// parseOrderBook 解析三层信封，抽成独立函数便于单测直接用真实响应回放。
func parseOrderBook(raw []byte) (*OrderBook, error) {
	env, err := unwrap(raw, "挂单报告")
	if err != nil {
		return nil, err
	}
	rd := decodeObject(env)
	if rd == nil {
		return nil, upstreamError("挂单报告响应缺少 resultData")
	}
	if code := str(rd, "code"); code != "" && code != "0000" {
		msg := str(rd, "message")
		if msg == "" {
			msg = "未知原因"
		}
		return nil, upstreamError(fmt.Sprintf("挂单报告返回异常（code=%s）：%s", code, msg))
	}
	rows := list(rd, "data")
	if len(rows) == 0 {
		return nil, upstreamError("挂单报告暂无数据")
	}
	// data[0] 是 JSON 字符串，不是对象
	inner, ok := rows[0].(string)
	if !ok || strings.TrimSpace(inner) == "" {
		return nil, upstreamError("挂单报告数据格式异常")
	}
	var rec map[string]any
	if err := json.Unmarshal([]byte(inner), &rec); err != nil {
		return nil, upstreamError("挂单报告明细解析失败")
	}
	levelsRaw := str(rec, "levels")
	if strings.TrimSpace(levelsRaw) == "" {
		return nil, upstreamError("挂单报告缺少价格档明细")
	}
	var rows2 []struct {
		Price float64 `json:"price"`
		OL    float64 `json:"ol"`
		OS    float64 `json:"os"`
	}
	if err := json.Unmarshal([]byte(levelsRaw), &rows2); err != nil {
		return nil, upstreamError("挂单报告价格档解析失败")
	}

	book := &OrderBook{
		Pair:   str(rec, "pair"),
		Price:  num(rec, "price"),
		Floor:  num(rec, "min"),
		Ceil:   num(rec, "max"),
		Step:   num(rec, "step"),
		Period: int(num(rec, "period")),
		View:   str(rec, "view"),
		Levels: make([]OrderLevel, 0, len(rows2)),
	}
	// time 是秒级时间戳，统一换成毫秒给前端格式化
	if sec := num(rec, "time"); sec > 0 {
		book.At = int64(sec) * 1000
	}
	for _, it := range rows2 {
		// 价格或两侧挂单量都缺的行直接丢弃，不补 0 冒充「这一档没人挂单」
		if it.Price <= 0 || (it.OL <= 0 && it.OS <= 0) {
			continue
		}
		book.Levels = append(book.Levels, OrderLevel{Price: it.Price, Buy: it.OL, Sell: it.OS})
		book.BuyTotal += it.OL
		book.SellTotal += it.OS
	}
	if len(book.Levels) == 0 {
		return nil, upstreamError("挂单报告没有可用的价格档")
	}
	return book, nil
}
