package market

// 宏观/商品/舆情数据源（全部为公开、免登录的新浪数据）。
//
//   - 外盘期货日线：COMEX 黄金（GC）、WTI 原油（CL）、COMEX 白银（SI）、COMEX 铜（HG），
//     用于宏观/商品因子与跨资产相关性；新浪 GlobalFuturesService 与伦敦金（XAU）同一接口口径；
//   - 实时外盘快照：新浪 hq.sinajs.cn 的 hf_GC / hf_CL / hf_SI / hf_HG（只取数字字段）；
//   - 舆情：新浪财经滚动资讯标题（lid=2518），先按黄金/宏观关键词过滤，再用词典法打分
//     （词典情绪是粗粒度代理指标，只能作为旁证，不单独参与打分）。
//
// 说明：美债实际利率、央行购金流量等基本面数据没有稳定的免登录公开接口，这里不伪造，
// 在数据覆盖清单里如实标记为 unavailable，并由完整性校验披露。

import (
	"context"
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	quantMacroTTL       = 6 * time.Hour
	quantMacroLiveTTL   = 45 * time.Second
	quantNewsTTL        = 10 * time.Minute
	quantNewsPages      = 3
	quantNewsPageSize   = 50
	quantNewsMaxDisplay = 6
)

// QuantMacroQuote 单个外盘商品的实时快照。
type QuantMacroQuote struct {
	Symbol string  `json:"symbol"`
	Name   string  `json:"name"`
	Price  float64 `json:"price"`
	Prev   float64 `json:"prev_close"`
	High   float64 `json:"high"`
	Low    float64 `json:"low"`
	Pct    float64 `json:"change_pct"`
	At     string  `json:"at"`
	Date   string  `json:"date"`
}

// QuantMacroData 宏观/商品数据集合。
type QuantMacroData struct {
	Series          map[string][]Candle        `json:"-"`
	Live            map[string]QuantMacroQuote `json:"live,omitempty"`
	Status          map[string]string          `json:"status"` // ok / 错误信息
	GoldSilverRatio float64                    `json:"gold_silver_ratio"`
	Note            string                     `json:"note"`
}

var quantMacroNames = map[string]string{
	"GC": "COMEX 黄金",
	"CL": "WTI 原油",
	"SI": "COMEX 白银",
	"HG": "COMEX 铜",
}

var (
	quantMacroSeriesCache struct {
		mu      sync.Mutex
		expires map[string]time.Time
		data    map[string][]Candle
	}
	quantMacroLiveCache struct {
		mu      sync.Mutex
		expires time.Time
		quotes  map[string]QuantMacroQuote
	}
	quantNewsCache struct {
		mu      sync.Mutex
		expires time.Time
		data    QuantNewsSentiment
	}
)

func init() {
	quantMacroSeriesCache.expires = map[string]time.Time{}
	quantMacroSeriesCache.data = map[string][]Candle{}
}

// parseSinaGlobalFuturesDaily 解析新浪 GlobalFuturesService 日线 JSONP（与 XAU 同格式）。
func parseSinaGlobalFuturesDaily(body string) ([]Candle, error) {
	s1 := strings.Index(body, "(")
	s2 := strings.LastIndex(body, ")")
	if s1 < 0 || s2 <= s1 {
		return nil, fmt.Errorf("新浪外盘期货响应格式异常")
	}
	var rows []map[string]any
	if err := json.Unmarshal([]byte(body[s1+1:s2]), &rows); err != nil {
		return nil, err
	}
	out := make([]Candle, 0, len(rows))
	for _, r := range rows {
		d := strVal(r["date"])
		o, _ := floatVal(r["open"])
		h, _ := floatVal(r["high"])
		l, _ := floatVal(r["low"])
		c, _ := floatVal(r["close"])
		if d == "" || c <= 0 {
			continue
		}
		out = append(out, Candle{T: dateSec(d), Open: o, High: h, Low: l, Close: c})
	}
	out = normalizeCandlesAsc(out)
	if len(out) < 60 {
		return nil, fmt.Errorf("新浪外盘期货 %d 根，样本不足", len(out))
	}
	return out, nil
}

func (s *Service) fetchSinaGlobalFutures(ctx context.Context, symbol string) ([]Candle, error) {
	quantMacroSeriesCache.mu.Lock()
	if exp, ok := quantMacroSeriesCache.expires[symbol]; ok && time.Now().Before(exp) {
		bars := quantMacroSeriesCache.data[symbol]
		quantMacroSeriesCache.mu.Unlock()
		return bars, nil
	}
	quantMacroSeriesCache.mu.Unlock()
	u := "https://stock2.finance.sina.com.cn/futures/api/jsonp.php/var%20_=/GlobalFuturesService.getGlobalFuturesDailyKLine?symbol=" + symbol
	body, err := s.getRaw(ctx, u)
	if err != nil {
		return nil, err
	}
	bars, err := parseSinaGlobalFuturesDaily(body)
	if err != nil {
		return nil, err
	}
	quantMacroSeriesCache.mu.Lock()
	quantMacroSeriesCache.data[symbol] = bars
	quantMacroSeriesCache.expires[symbol] = time.Now().Add(quantMacroTTL)
	quantMacroSeriesCache.mu.Unlock()
	return bars, nil
}

// parseSinaHFQuotes 解析 hq.sinajs.cn 的 hf_ 外盘快照（字段：[0]现价 [4]高 [5]低 [6]时间 [7]昨收 [8]开盘 [12]日期）。
func parseSinaHFQuotes(body string) map[string]QuantMacroQuote {
	out := map[string]QuantMacroQuote{}
	for _, line := range strings.Split(body, "\n") {
		line = strings.TrimSpace(line)
		key := ""
		for sym := range quantMacroNames {
			if strings.Contains(line, "hq_str_hf_"+sym+"=") {
				key = sym
				break
			}
		}
		if key == "" {
			continue
		}
		i1 := strings.Index(line, "\"")
		i2 := strings.LastIndex(line, "\"")
		if i1 < 0 || i2 <= i1 {
			continue
		}
		f := strings.Split(line[i1+1:i2], ",")
		if len(f) < 13 {
			continue
		}
		price := floatOr0(f[0])
		prev := floatOr0(f[7])
		if price <= 0 {
			continue
		}
		q := QuantMacroQuote{
			Symbol: key, Name: quantMacroNames[key], Price: price, Prev: prev,
			High: floatOr0(f[4]), Low: floatOr0(f[5]), At: f[6], Date: f[12],
		}
		if prev > 0 {
			q.Pct = (price/prev - 1) * 100
		}
		out[key] = q
	}
	return out
}

func (s *Service) fetchSinaMacroLive(ctx context.Context) (map[string]QuantMacroQuote, error) {
	quantMacroLiveCache.mu.Lock()
	if time.Now().Before(quantMacroLiveCache.expires) && len(quantMacroLiveCache.quotes) > 0 {
		q := quantMacroLiveCache.quotes
		quantMacroLiveCache.mu.Unlock()
		return q, nil
	}
	quantMacroLiveCache.mu.Unlock()
	body, err := s.getRaw(ctx, "https://hq.sinajs.cn/list=hf_GC,hf_CL,hf_SI,hf_HG")
	if err != nil {
		return nil, err
	}
	quotes := parseSinaHFQuotes(body)
	if len(quotes) == 0 {
		return nil, fmt.Errorf("新浪外盘快照未返回有效报价")
	}
	quantMacroLiveCache.mu.Lock()
	quantMacroLiveCache.quotes = quotes
	quantMacroLiveCache.expires = time.Now().Add(quantMacroLiveTTL)
	quantMacroLiveCache.mu.Unlock()
	return quotes, nil
}

// quantMacro 拉取宏观/商品数据（日线按 6 小时缓存、实时快照按 45 秒缓存），单源失败不影响其他源。
func (s *Service) quantMacro(ctx context.Context) *QuantMacroData {
	d := &QuantMacroData{
		Series: map[string][]Candle{},
		Live:   map[string]QuantMacroQuote{},
		Status: map[string]string{},
		Note:   "外盘期货日线与实时快照来自新浪财经公开接口；不含美债实际利率与央行购金流量",
	}
	for _, sym := range []string{"GC", "CL", "SI", "HG"} {
		bars, err := s.fetchSinaGlobalFutures(ctx, sym)
		if err != nil {
			d.Status[sym] = "unavailable：" + err.Error()
			continue
		}
		d.Series[sym] = bars
		d.Status[sym] = "ok"
	}
	if live, err := s.fetchSinaMacroLive(ctx); err == nil {
		d.Live = live
	} else {
		d.Status["live"] = "unavailable：" + err.Error()
	}
	if bars := d.Series["SI"]; len(bars) > 0 {
		// 取金价（对齐阶段后面再算），这里先用外盘比价做一个实时参考
		if gc, ok := d.Live["GC"]; ok && d.Live["SI"].Price > 0 {
			d.GoldSilverRatio = gc.Price / d.Live["SI"].Price
		}
	}
	return d
}

// ---------------- 舆情：新浪财经快讯标题词典情绪 ----------------

// QuantNewsHeadline 一条与黄金/宏观相关的资讯标题及其词典极性（+1 偏多 / -1 偏空 / 0 中性）。
type QuantNewsHeadline struct {
	Title    string `json:"title"`
	URL      string `json:"url"`
	AtMs     int64  `json:"at_ms"`
	Polarity int    `json:"polarity"`
}

// QuantNewsSentiment 资讯标题情绪快照。
type QuantNewsSentiment struct {
	Available   bool                `json:"available"`
	Channel     string              `json:"channel"`
	Scanned     int                 `json:"scanned"`
	Relevant    int                 `json:"relevant"`
	Positive    int                 `json:"positive"`
	Negative    int                 `json:"negative"`
	Neutral     int                 `json:"neutral"`
	Score       float64             `json:"score"` // (正面 − 负面) / 相关条数，[-1, 1]
	Label       string              `json:"label"`
	Headlines   []QuantNewsHeadline `json:"headlines"`
	FetchedAtMs int64               `json:"fetched_at_ms"`
	Note        string              `json:"note"`
}

var quantNewsKeywords = []string{
	"黄金", "金价", "金饰", "白银", "贵金属", "美联储", "降息", "加息", "通胀", "美债",
	"美元指数", "避险", "购金", "非农", "CPI", "PCE", "金矿", "金条",
}

var quantNewsBull = []string{
	"上涨", "走高", "拉升", "飙升", "大涨", "创新高", "反弹", "走强", "看多", "看涨",
	"避险", "降息", "宽松", "鸽派", "通胀升温", "美元走弱", "收益率走低", "购金", "增持",
}

var quantNewsBear = []string{
	"下跌", "走低", "大跌", "暴跌", "跳水", "回落", "走弱", "看空", "看跌",
	"加息", "鹰派", "收紧", "美元走强", "收益率走高", "减持", "抛售", "避险降温",
}

func newsRelevant(title string) bool {
	for _, k := range quantNewsKeywords {
		if strings.Contains(title, k) {
			return true
		}
	}
	return false
}

// scoreNewsTitle 词典法：同时命中多空词时取净极性。
func scoreNewsTitle(title string) int {
	pos, neg := 0, 0
	for _, w := range quantNewsBull {
		if strings.Contains(title, w) {
			pos++
		}
	}
	for _, w := range quantNewsBear {
		if strings.Contains(title, w) {
			neg++
		}
	}
	switch {
	case pos > neg:
		return 1
	case neg > pos:
		return -1
	default:
		return 0
	}
}

type sinaRollResponse struct {
	Result struct {
		Status struct {
			Code int `json:"code"`
		} `json:"status"`
		Data []struct {
			Title string `json:"title"`
			URL   string `json:"url"`
			Ctime any    `json:"ctime"`
		} `json:"data"`
	} `json:"result"`
}

// analyzeNewsHeadlines 对一批标题做相关性过滤与词典打分（纯函数，便于测试）。
func analyzeNewsHeadlines(titles []string) QuantNewsSentiment {
	out := QuantNewsSentiment{
		Channel: "新浪财经滚动资讯(lid=2518)",
		Note:    "标题词典情绪是粗粒度代理指标：只统计关键词命中，不理解语义与反讽，仅作旁证不单独打分",
	}
	out.Scanned = len(titles)
	for _, t := range titles {
		if !newsRelevant(t) {
			continue
		}
		out.Relevant++
		p := scoreNewsTitle(t)
		switch p {
		case 1:
			out.Positive++
		case -1:
			out.Negative++
		default:
			out.Neutral++
		}
	}
	if out.Relevant > 0 {
		out.Available = true
		out.Score = float64(out.Positive-out.Negative) / float64(out.Relevant)
		switch {
		case out.Score >= 0.2:
			out.Label = "偏多"
		case out.Score <= -0.2:
			out.Label = "偏空"
		default:
			out.Label = "中性"
		}
	} else {
		out.Label = "无相关资讯"
	}
	return out
}

func (s *Service) quantNewsSentiment(ctx context.Context) QuantNewsSentiment {
	quantNewsCache.mu.Lock()
	if time.Now().Before(quantNewsCache.expires) && quantNewsCache.data.Scanned > 0 {
		d := quantNewsCache.data
		quantNewsCache.mu.Unlock()
		return d
	}
	quantNewsCache.mu.Unlock()

	var titles []string
	type rawItem struct {
		title string
		url   string
		atMs  int64
	}
	var raw []rawItem
	for page := 1; page <= quantNewsPages; page++ {
		u := fmt.Sprintf("https://feed.mix.sina.com.cn/api/roll/get?pageid=153&lid=2518&num=%d&page=%d", quantNewsPageSize, page)
		body, err := s.getRaw(ctx, u)
		if err != nil {
			break
		}
		var resp sinaRollResponse
		if err := json.Unmarshal([]byte(body), &resp); err != nil {
			break
		}
		for _, it := range resp.Result.Data {
			t := strings.TrimSpace(it.Title)
			if t == "" {
				continue
			}
			titles = append(titles, t)
			at := int64(0)
			switch v := it.Ctime.(type) {
			case float64:
				at = int64(v) * 1000
			case string:
				if n, e := strconv.ParseInt(v, 10, 64); e == nil {
					at = n * 1000
				}
			}
			raw = append(raw, rawItem{title: t, url: it.URL, atMs: at})
		}
	}
	res := analyzeNewsHeadlines(titles)
	res.FetchedAtMs = time.Now().UnixMilli()
	// 逐条标注极性，最多保留 6 条相关标题展示
	for _, it := range raw {
		if !newsRelevant(it.title) {
			continue
		}
		res.Headlines = append(res.Headlines, QuantNewsHeadline{
			Title: it.title, URL: it.url, AtMs: it.atMs, Polarity: scoreNewsTitle(it.title),
		})
		if len(res.Headlines) >= quantNewsMaxDisplay {
			break
		}
	}
	if res.Scanned > 0 {
		quantNewsCache.mu.Lock()
		quantNewsCache.data = res
		quantNewsCache.expires = time.Now().Add(quantNewsTTL)
		quantNewsCache.mu.Unlock()
	}
	return res
}
