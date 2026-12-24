package quotes

// 黄金 ETF 行情（东方财富公开接口，免注册）。
//
// 为什么不用京东：积存金 H5 里没有可直接取 ETF 行情的免登录接口
// （getHistoryETFSpreads 需未知参数、通用行情接口要内部 uniqueCode），
// 而东方财富的 push2 / push2his 公开接口稳定、字段确定，且能给到日 K，
// 正好补上量化里「积存金 vs 场内黄金 ETF」的对比维度。
//
// 口径说明：推送价格为整数放大值，放大倍数由 f59（小数位）决定，
// 不能写死 100（ETF 是 3 位小数，写死会把 7.471 读成 74.71）。

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	defaultQuoteBase = "https://push2.eastmoney.com"
	defaultKlineBase = "https://push2his.eastmoney.com"
	// 备用源：新浪财经。东财 push2 在国内部分线路/机房会被整段掐断（connect/recv EOF，
	// 连 curl 都不通），此时必须能换源，否则 ETF 维度会 100% 降级。
	// 新浪快照是 GBK 文本，但字段都是数字，跳着取即可；日 K 是 UTF-8 JSON。
	defaultSinaQuoteBase = "https://hq.sinajs.cn/list="
	defaultSinaKlineBase = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
)

// sinaETFNames 新浪源拿不到可读中文名（GBK），常用黄金 ETF 直接映射。
var sinaETFNames = map[string]string{
	"518880": "黄金ETF华安",
	"518800": "黄金ETF国泰",
	"159934": "黄金ETF易方达",
	"159937": "黄金ETF博时",
}

// ETFQuote 场内黄金 ETF 的实时快照。
type ETFQuote struct {
	Code      string  `json:"code"`
	Name      string  `json:"name"`
	Price     float64 `json:"price"`
	Change    float64 `json:"change"`
	ChangePct float64 `json:"changePct"`
	Open      float64 `json:"open"`
	High      float64 `json:"high"`
	Low       float64 `json:"low"`
	PrevClose float64 `json:"prevClose"`
	Volume    float64 `json:"volume"`
	Amount    float64 `json:"amount"`
}

// ETFCandle 一根日 K。
type ETFCandle struct {
	Date   string  `json:"date"`
	Open   float64 `json:"open"`
	Close  float64 `json:"close"`
	High   float64 `json:"high"`
	Low    float64 `json:"low"`
	Volume float64 `json:"volume"`
}

type cacheEntry struct {
	body    []byte
	expires time.Time
}

// Client 东方财富行情客户端（进程内缓存，避免每次进页面都打上游）。
type Client struct {
	http  *http.Client
	qBase string
	kBase string
	// 备用源基址，与东财分开存，便于测试把两边都指向假上游。
	sinaQBase string
	sinaKBase string

	mu    sync.Mutex
	cache map[string]cacheEntry
}

func NewClient() *Client {
	return &Client{
		http:      &http.Client{Timeout: 8 * time.Second},
		qBase:     defaultQuoteBase,
		kBase:     defaultKlineBase,
		sinaQBase: defaultSinaQuoteBase,
		sinaKBase: defaultSinaKlineBase,
		cache:     make(map[string]cacheEntry),
	}
}

// NewClientWithBaseURL 测试用：把两个基址都指向同一个假上游。
func NewClientWithBaseURL(base string) *Client {
	c := NewClient()
	c.qBase = base
	c.kBase = base
	return c
}

// Quote 取实时报价（缓存 15 秒）；东财不可用时自动切新浪。
func (c *Client) Quote(ctx context.Context, code string) (ETFQuote, error) {
	q, emErr := c.quoteEastmoney(ctx, code)
	if emErr == nil {
		return q, nil
	}
	q2, sinaErr := c.quoteSina(ctx, code)
	if sinaErr == nil {
		return q2, nil
	}
	return ETFQuote{}, fmt.Errorf("东财：%v；新浪：%v", emErr, sinaErr)
}

// DailyBars 取最近 days 根日 K（前复权，缓存 5 分钟）；东财不可用时自动切新浪。
func (c *Client) DailyBars(ctx context.Context, code string, days int) ([]ETFCandle, error) {
	bars, emErr := c.dailyBarsEastmoney(ctx, code, days)
	if emErr == nil {
		return bars, nil
	}
	bars2, sinaErr := c.dailyBarsSina(ctx, code, days)
	if sinaErr == nil {
		return bars2, nil
	}
	return nil, fmt.Errorf("东财：%v；新浪：%v", emErr, sinaErr)
}

func (c *Client) quoteEastmoney(ctx context.Context, code string) (ETFQuote, error) {
	secid, err := SecID(code)
	if err != nil {
		return ETFQuote{}, err
	}
	q := url.Values{}
	q.Set("secid", secid)
	// f43 现价 f44 最高 f45 最低 f46 今开 f47 成交量 f48 成交额 f57 代码 f58 名称 f59 小数位
	// f60 昨收 f169 涨跌额 f170 涨跌幅
	q.Set("fields", "f43,f44,f45,f46,f47,f48,f57,f58,f59,f60,f169,f170")
	body, err := c.get(ctx, c.qBase+"/api/qt/stock/get?"+q.Encode(), 15*time.Second)
	if err != nil {
		return ETFQuote{}, err
	}
	return ParseQuote(body)
}

func (c *Client) dailyBarsEastmoney(ctx context.Context, code string, days int) ([]ETFCandle, error) {
	secid, err := SecID(code)
	if err != nil {
		return nil, err
	}
	if days <= 0 {
		days = 120
	}
	if days > 1000 {
		days = 1000
	}
	q := url.Values{}
	q.Set("secid", secid)
	q.Set("klt", "101") // 101=日K
	q.Set("fqt", "1")   // 前复权
	q.Set("end", "20500101")
	q.Set("lmt", strconv.Itoa(days))
	q.Set("fields1", "f1,f2,f3,f4,f5,f6")
	q.Set("fields2", "f51,f52,f53,f54,f55,f56,f57")
	body, err := c.get(ctx, c.kBase+"/api/qt/stock/kline/get?"+q.Encode(), 5*time.Minute)
	if err != nil {
		return nil, err
	}
	return ParseBars(body)
}

func (c *Client) quoteSina(ctx context.Context, code string) (ETFQuote, error) {
	sym, err := SinaSymbol(code)
	if err != nil {
		return ETFQuote{}, err
	}
	body, err := c.get(ctx, c.sinaQBase+sym, 15*time.Second)
	if err != nil {
		return ETFQuote{}, err
	}
	return ParseSinaQuote(code, body)
}

func (c *Client) dailyBarsSina(ctx context.Context, code string, days int) ([]ETFCandle, error) {
	sym, err := SinaSymbol(code)
	if err != nil {
		return nil, err
	}
	if days <= 0 {
		days = 120
	}
	if days > 1000 {
		days = 1000
	}
	q := url.Values{}
	q.Set("symbol", sym)
	q.Set("scale", "240") // 240 分钟 = 日线
	q.Set("ma", "no")
	q.Set("datalen", strconv.Itoa(days))
	body, err := c.get(ctx, c.sinaKBase+"?"+q.Encode(), 5*time.Minute)
	if err != nil {
		return nil, err
	}
	return ParseSinaBars(body)
}

func (c *Client) get(ctx context.Context, fullURL string, ttl time.Duration) ([]byte, error) {
	c.mu.Lock()
	if e, ok := c.cache[fullURL]; ok && time.Now().Before(e.expires) {
		c.mu.Unlock()
		return e.body, nil
	}
	c.mu.Unlock()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, fullURL, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0 Safari/537.36")
	// 新浪 hq.sinajs.cn 必须带新浪自家 Referer，否则 403；东财用自家 Referer。
	if strings.Contains(fullURL, "sina") {
		req.Header.Set("Referer", "https://finance.sina.com.cn/")
	} else {
		req.Header.Set("Referer", "https://quote.eastmoney.com/")
	}
	resp, err := c.http.Do(req)
	if err != nil {
		return nil, fmt.Errorf("ETF 行情请求失败：%w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("ETF 行情返回 HTTP %d", resp.StatusCode)
	}
	buf := make([]byte, 0, 32<<10)
	tmp := make([]byte, 8<<10)
	for {
		n, rerr := resp.Body.Read(tmp)
		if n > 0 {
			buf = append(buf, tmp[:n]...)
		}
		if rerr != nil {
			break
		}
		if len(buf) > 4<<20 {
			return nil, errors.New("ETF 行情响应过大")
		}
	}
	c.mu.Lock()
	c.cache[fullURL] = cacheEntry{body: buf, expires: time.Now().Add(ttl)}
	if len(c.cache) > 256 { // 简单防涨：清掉过期项
		for k, e := range c.cache {
			if time.Now().After(e.expires) {
				delete(c.cache, k)
			}
		}
	}
	c.mu.Unlock()
	return buf, nil
}

// SecID 把 6 位代码映射成东方财富的 secid（沪市 1.，深市 0.）。
func SecID(code string) (string, error) {
	code = strings.TrimSpace(code)
	if len(code) != 6 {
		return "", fmt.Errorf("ETF 代码应为 6 位，收到 %q", code)
	}
	for _, r := range code {
		if r < '0' || r > '9' {
			return "", fmt.Errorf("ETF 代码应为数字，收到 %q", code)
		}
	}
	switch {
	case strings.HasPrefix(code, "5"), strings.HasPrefix(code, "6"):
		return "1." + code, nil
	default: // 15xxxx / 16xxxx 等深市
		return "0." + code, nil
	}
}

// ParseQuote 解析 push2 快照。
func ParseQuote(body []byte) (ETFQuote, error) {
	var env struct {
		Data *struct {
			Code  string          `json:"f57"`
			Name  string          `json:"f58"`
			Digit json.RawMessage `json:"f59"`
			Price json.RawMessage `json:"f43"`
			High  json.RawMessage `json:"f44"`
			Low   json.RawMessage `json:"f45"`
			Open  json.RawMessage `json:"f46"`
			Vol   json.RawMessage `json:"f47"`
			Amt   json.RawMessage `json:"f48"`
			Prev  json.RawMessage `json:"f60"`
			Chg   json.RawMessage `json:"f169"`
			Pct   json.RawMessage `json:"f170"`
		} `json:"data"`
	}
	if err := json.Unmarshal(body, &env); err != nil {
		return ETFQuote{}, fmt.Errorf("ETF 行情解析失败：%w", err)
	}
	if env.Data == nil || env.Data.Code == "" {
		return ETFQuote{}, errors.New("ETF 行情无数据（代码可能不存在或已退市）")
	}
	digits := 3
	if v, ok := rawFloat(env.Data.Digit); ok && v >= 0 && v <= 6 {
		digits = int(v)
	}
	scale := math.Pow10(digits)
	price, _ := rawFloat(env.Data.Price)
	if price <= 0 {
		return ETFQuote{}, errors.New("ETF 行情当前无有效价格")
	}
	q := ETFQuote{
		Code:      env.Data.Code,
		Name:      env.Data.Name,
		Price:     price / scale,
		Open:      scaled(env.Data.Open, scale),
		High:      scaled(env.Data.High, scale),
		Low:       scaled(env.Data.Low, scale),
		PrevClose: scaled(env.Data.Prev, scale),
		Volume:    scaled(env.Data.Vol, 1),
		Amount:    scaled(env.Data.Amt, 1),
		Change:    scaled(env.Data.Chg, scale),
	}
	if pct, ok := rawFloat(env.Data.Pct); ok {
		q.ChangePct = pct / 100
	}
	return q, nil
}

// ParseBars 解析日 K：klines 每行 "日期,开,收,高,低,量,额"。
func ParseBars(body []byte) ([]ETFCandle, error) {
	var env struct {
		Data *struct {
			Code   string   `json:"code"`
			Name   string   `json:"name"`
			Klines []string `json:"klines"`
		} `json:"data"`
	}
	if err := json.Unmarshal(body, &env); err != nil {
		return nil, fmt.Errorf("ETF 日K解析失败：%w", err)
	}
	if env.Data == nil || len(env.Data.Klines) == 0 {
		return nil, errors.New("ETF 日K无数据")
	}
	out := make([]ETFCandle, 0, len(env.Data.Klines))
	for _, line := range env.Data.Klines {
		parts := strings.Split(line, ",")
		if len(parts) < 6 {
			continue
		}
		bar := ETFCandle{Date: parts[0]}
		bar.Open, _ = strconv.ParseFloat(parts[1], 64)
		bar.Close, _ = strconv.ParseFloat(parts[2], 64)
		bar.High, _ = strconv.ParseFloat(parts[3], 64)
		bar.Low, _ = strconv.ParseFloat(parts[4], 64)
		bar.Volume, _ = strconv.ParseFloat(parts[5], 64)
		if bar.Close <= 0 {
			continue
		}
		out = append(out, bar)
	}
	if len(out) == 0 {
		return nil, errors.New("ETF 日K无有效数据")
	}
	return out, nil
}

// SpotQuote 贵金属现货快照（新浪 gds_ 系，如上金所 AU9999）。
type SpotQuote struct {
	Symbol    string  `json:"symbol"`
	Name      string  `json:"name"`
	Price     float64 `json:"price"`
	PrevClose float64 `json:"prevClose"`
	ChangePct float64 `json:"changePct"`
	Time      string  `json:"time"`
	Date      string  `json:"date"`
}

// 新浪贵金属现货字段顺序（实测 gds_AU9999）：
// 现价, 0, 现价, 最高, 最高2, 最低, 时间, 昨收, 开盘, 买量, 卖量, 持仓, 日期, 名称。
// 名称是 GBK，不解析；只用价格相关的数字位。
const (
	sinaAU9999Symbol = "gds_AU9999"
	sinaAU9999Name   = "上金所 AU9999"
)

// SpotAU9999 取上金所 AU9999 现货（缓存 15 秒）。
func (c *Client) SpotAU9999(ctx context.Context) (SpotQuote, error) {
	body, err := c.get(ctx, c.sinaQBase+sinaAU9999Symbol, 15*time.Second)
	if err != nil {
		return SpotQuote{}, err
	}
	return ParseSinaSpot(sinaAU9999Symbol, sinaAU9999Name, body)
}

// ParseSinaSpot 解析新浪 gds_ 现货快照。
func ParseSinaSpot(symbol, name string, body []byte) (SpotQuote, error) {
	s := string(body)
	i := strings.Index(s, `"`)
	j := strings.LastIndex(s, `"`)
	if i < 0 || j <= i {
		return SpotQuote{}, errors.New("新浪现货格式异常")
	}
	parts := strings.Split(s[i+1:j], ",")
	if len(parts) < 9 {
		return SpotQuote{}, errors.New("新浪现货字段不足")
	}
	num := func(idx int) float64 {
		if idx >= len(parts) {
			return 0
		}
		v, _ := strconv.ParseFloat(strings.TrimSpace(parts[idx]), 64)
		return v
	}
	out := SpotQuote{
		Symbol:    symbol,
		Name:      name,
		Price:     num(0),
		Time:      strings.TrimSpace(parts[6]),
		PrevClose: num(7),
	}
	if len(parts) > 12 {
		out.Date = strings.TrimSpace(parts[12])
	}
	if out.Price <= 0 {
		return SpotQuote{}, errors.New("新浪现货当前无有效价格")
	}
	if out.PrevClose > 0 {
		out.ChangePct = (out.Price - out.PrevClose) / out.PrevClose
	}
	return out, nil
}

// SinaSymbol 把 6 位代码映射成新浪 symbol（沪市 sh，深市 sz）。
func SinaSymbol(code string) (string, error) {
	secid, err := SecID(code)
	if err != nil {
		return "", err
	}
	if strings.HasPrefix(secid, "1.") {
		return "sh" + strings.TrimPrefix(secid, "1."), nil
	}
	return "sz" + strings.TrimPrefix(secid, "0."), nil
}

// ParseSinaQuote 解析新浪快照：
// var hq_str_sh518880="名称,今开,昨收,现价,最高,最低,买一,卖一,成交量(股),成交额(元),...,日期,时间,...";
// 名称是 GBK，这里只取数字字段，中文名用 sinaETFNames 映射。
func ParseSinaQuote(code string, body []byte) (ETFQuote, error) {
	s := string(body)
	i := strings.Index(s, `"`)
	j := strings.LastIndex(s, `"`)
	if i < 0 || j <= i {
		return ETFQuote{}, errors.New("新浪行情格式异常")
	}
	parts := strings.Split(s[i+1:j], ",")
	if len(parts) < 10 {
		return ETFQuote{}, errors.New("新浪行情字段不足")
	}
	num := func(idx int) float64 {
		if idx >= len(parts) {
			return 0
		}
		v, _ := strconv.ParseFloat(strings.TrimSpace(parts[idx]), 64)
		return v
	}
	q := ETFQuote{
		Code:      code,
		Name:      sinaName(code),
		Open:      num(1),
		PrevClose: num(2),
		Price:     num(3),
		High:      num(4),
		Low:       num(5),
		Volume:    num(8),
		Amount:    num(9),
	}
	if q.Price <= 0 {
		return ETFQuote{}, errors.New("新浪行情当前无有效价格")
	}
	if q.PrevClose > 0 {
		q.Change = q.Price - q.PrevClose
		q.ChangePct = q.Change / q.PrevClose
	}
	return q, nil
}

func sinaName(code string) string {
	if n, ok := sinaETFNames[code]; ok {
		return n
	}
	return "黄金ETF" + code
}

// ParseSinaBars 解析新浪日 K：[{"day":"2026-12-24","open":"7.402","close":"7.471",...}]
func ParseSinaBars(body []byte) ([]ETFCandle, error) {
	var rows []struct {
		Day    string `json:"day"`
		Open   string `json:"open"`
		High   string `json:"high"`
		Low    string `json:"low"`
		Close  string `json:"close"`
		Volume string `json:"volume"`
	}
	if err := json.Unmarshal(body, &rows); err != nil {
		return nil, fmt.Errorf("新浪日K解析失败：%w", err)
	}
	out := make([]ETFCandle, 0, len(rows))
	for _, r := range rows {
		bar := ETFCandle{Date: strings.TrimSpace(r.Day)}
		bar.Open, _ = strconv.ParseFloat(r.Open, 64)
		bar.Close, _ = strconv.ParseFloat(r.Close, 64)
		bar.High, _ = strconv.ParseFloat(r.High, 64)
		bar.Low, _ = strconv.ParseFloat(r.Low, 64)
		bar.Volume, _ = strconv.ParseFloat(r.Volume, 64)
		if bar.Close <= 0 || bar.Date == "" {
			continue
		}
		out = append(out, bar)
	}
	if len(out) == 0 {
		return nil, errors.New("新浪日K无有效数据")
	}
	return out, nil
}

func scaled(raw json.RawMessage, scale float64) float64 {
	v, ok := rawFloat(raw)
	if !ok {
		return 0
	}
	return v / scale
}

func rawFloat(raw json.RawMessage) (float64, bool) {
	if len(raw) == 0 {
		return 0, false
	}
	s := strings.TrimSpace(string(raw))
	if s == "" || s == "null" || s == `"-"` {
		return 0, false
	}
	s = strings.Trim(s, `"`)
	if s == "" || s == "-" {
		return 0, false
	}
	v, err := strconv.ParseFloat(s, 64)
	if err != nil {
		return 0, false
	}
	return v, true
}
