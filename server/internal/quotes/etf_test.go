package quotes

// 黄金 ETF 解析口径回归。
//
// 最容易踩的坑：东方财富推送价格是「整数放大值」，放大倍数由 f59 决定。
// 518880 是 3 位小数（f43=7471 → 7.471 元），若按 100 放大就会读成 74.71 元。
// 这里同时锁定 secid 的市场前缀与日 K 行解析。

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestParseQuoteUsesDigitScale(t *testing.T) {
	body := []byte(`{"rc":0,"data":{"f43":7471,"f44":7488,"f45":7391,"f46":7402,
      "f47":4613441,"f48":3433084915.0,"f57":"518880","f58":"黄金ETF华安",
      "f59":3,"f60":7375,"f169":96,"f170":130}}`)
	q, err := ParseQuote(body)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if q.Price != 7.471 || q.PrevClose != 7.375 || q.Change != 0.096 {
		t.Fatalf("价格放大倍数不对：price=%v prev=%v change=%v", q.Price, q.PrevClose, q.Change)
	}
	if q.ChangePct != 1.30 {
		t.Errorf("涨跌幅 = %v，期望 1.30", q.ChangePct)
	}
	if q.High != 7.488 || q.Low != 7.391 || q.Open != 7.402 {
		t.Errorf("高低开不对：%+v", q)
	}
	if q.Name != "黄金ETF华安" {
		t.Errorf("名称 = %q", q.Name)
	}
}

func TestParseQuoteNoData(t *testing.T) {
	if _, err := ParseQuote([]byte(`{"rc":0,"data":null}`)); err == nil {
		t.Fatal("无 data 应报错，不能返回零值当成有效报价")
	}
	// 停牌/无成交时 f43 可能是 "-"，必须报错而不是给 0 元
	if _, err := ParseQuote([]byte(`{"rc":0,"data":{"f57":"518880","f58":"x","f59":3,"f43":"-"}}`)); err == nil {
		t.Fatal("无有效价格应报错")
	}
}

func TestParseBars(t *testing.T) {
	body := []byte(`{"rc":0,"data":{"code":"518880","name":"黄金ETF华安","klines":[
      "2026-12-18,7.594,7.523,7.615,7.522,3790810,2865897445.000",
      "2026-12-21,7.530,7.493,7.542,7.476,3287780,2467760221.000",
      "2026-12-22,7.407,0,7.446,7.373,0,0"
    ]}}`)
	bars, err := ParseBars(body)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	// 第三行收盘价 0 是坏行，必须丢弃而不是画成 0
	if len(bars) != 2 {
		t.Fatalf("K 线数 = %d，期望 2", len(bars))
	}
	first := bars[0]
	if first.Date != "2026-12-18" || first.Open != 7.594 || first.Close != 7.523 ||
		first.High != 7.615 || first.Low != 7.522 {
		t.Errorf("首根 K 线字段不对：%+v", first)
	}
	if first.Volume != 3790810 {
		t.Errorf("成交量 = %v", first.Volume)
	}
}

func TestSecID(t *testing.T) {
	cases := map[string]string{
		"518880": "1.518880", // 沪市黄金 ETF
		"159934": "0.159934", // 深市黄金 ETF
		"561800": "1.561800",
	}
	for code, want := range cases {
		got, err := SecID(code)
		if err != nil || got != want {
			t.Errorf("SecID(%s) = %q, %v；期望 %q", code, got, err, want)
		}
	}
	for _, bad := range []string{"", "51888", "51888a", "  "} {
		if _, err := SecID(bad); err == nil {
			t.Errorf("SecID(%q) 应报错", bad)
		}
	}
}

func TestClientQuoteCachesAndDecodes(t *testing.T) {
	hits := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/q=") {
			// 腾讯主源不可用，走东财备用源
			w.WriteHeader(http.StatusNotFound)
			return
		}
		hits++
		if r.URL.Path != "/api/qt/stock/get" {
			t.Errorf("路径不对：%s", r.URL.Path)
		}
		if got := r.URL.Query().Get("secid"); got != "1.518880" {
			t.Errorf("secid = %q", got)
		}
		_, _ = w.Write([]byte(`{"rc":0,"data":{"f43":7471,"f57":"518880","f58":"黄金ETF华安","f59":3,"f60":7375,"f169":96,"f170":130}}`))
	}))
	defer srv.Close()

	c := NewClientWithBaseURL(srv.URL)
	q1, err := c.Quote(context.Background(), "518880")
	if err != nil {
		t.Fatalf("首次取价失败：%v", err)
	}
	q2, err := c.Quote(context.Background(), "518880")
	if err != nil {
		t.Fatalf("二次取价失败：%v", err)
	}
	if q1.Price != q2.Price || q1.Price != 7.471 {
		t.Errorf("两次结果不一致：%v / %v", q1.Price, q2.Price)
	}
	if hits != 1 {
		t.Errorf("缓存未生效：上游被调用 %d 次", hits)
	}
}

func TestParseSinaQuote(t *testing.T) {
	// 真实响应片段（名称字段是 GBK，这里换成可读中文，其余字段原样）
	body := []byte("var hq_str_sh518880=\"黄金ETF华安,7.402,7.375,7.471,7.488,7.391,7.470,7.471,461344083,3433084915.000,475700,7.470,2026-12-24,15:34:58,00\";")
	q, err := ParseSinaQuote("518880", body)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if q.Price != 7.471 || q.PrevClose != 7.375 || q.Open != 7.402 || q.High != 7.488 || q.Low != 7.391 {
		t.Fatalf("字段位置不对：%+v", q)
	}
	if q.Volume != 461344083 || q.Amount != 3433084915 {
		t.Errorf("量额不对：vol=%v amt=%v", q.Volume, q.Amount)
	}
	if q.Change < 0.0959 || q.Change > 0.0961 || q.ChangePct < 0.0130 || q.ChangePct > 0.0131 {
		t.Errorf("涨跌不对：chg=%v pct=%v", q.Change, q.ChangePct)
	}
	if q.Name != "黄金ETF华安" {
		t.Errorf("名称 = %q", q.Name)
	}
}

func TestParseSinaQuoteInvalid(t *testing.T) {
	for _, body := range []string{
		"",
		"var hq_str_sh999999=\"\";",
		"var hq_str_sh518880=\"x,0,0,0,0,0\";",
	} {
		if _, err := ParseSinaQuote("518880", []byte(body)); err == nil {
			t.Errorf("应报错：%q", body)
		}
	}
}

func TestParseSinaBars(t *testing.T) {
	body := []byte(`[{"day":"2026-12-22","open":"7.407","high":"7.446","low":"7.373","close":"7.380","volume":"445715903"},
	 {"day":"2026-12-24","open":"7.402","high":"7.488","low":"7.391","close":"7.471","volume":"461344083"},
	 {"day":"2026-12-25","open":"0","high":"0","low":"0","close":"0","volume":"0"}]`)
	bars, err := ParseSinaBars(body)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if len(bars) != 2 {
		t.Fatalf("K 线数 = %d，期望 2（收盘 0 的坏行必须丢弃）", len(bars))
	}
	if bars[1].Date != "2026-12-24" || bars[1].Close != 7.471 || bars[1].Open != 7.402 {
		t.Errorf("末根 K 线不对：%+v", bars[1])
	}
	if _, err := ParseSinaBars([]byte(`[]`)); err == nil {
		t.Error("空数组应报错")
	}
}

func TestSinaSymbol(t *testing.T) {
	cases := map[string]string{"518880": "sh518880", "159934": "sz159934"}
	for code, want := range cases {
		got, err := SinaSymbol(code)
		if err != nil || got != want {
			t.Errorf("SinaSymbol(%s) = %q, %v；期望 %q", code, got, err, want)
		}
	}
}

func TestQuoteFallsBackToSina(t *testing.T) {
	srvs := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// 东财路径一律 500，模拟整段不可达
		if strings.HasPrefix(r.URL.Path, "/api/qt/stock/get") {
			w.WriteHeader(http.StatusInternalServerError)
			return
		}
		if strings.HasPrefix(r.URL.Path, "/list/sh518880") {
			if got := r.Header.Get("Referer"); got == "" {
				t.Errorf("新浪源缺少 Referer，会被 403")
			}
			_, _ = w.Write([]byte("var hq_str_sh518880=\"黄金ETF华安,7.402,7.375,7.471,7.488,7.391,7.470,7.471,461344083,3433084915.000,2026-12-24\";"))
			return
		}
		if strings.HasPrefix(r.URL.Path, "/cn/api/json_v2") {
			_, _ = w.Write([]byte(`[{"day":"2026-12-24","open":"7.402","high":"7.488","low":"7.391","close":"7.471","volume":"461344083"}]`))
			return
		}
		w.WriteHeader(http.StatusNotFound)
	}))
	defer srvs.Close()

	c := NewClientWithBaseURL(srvs.URL)
	c.sinaQBase = srvs.URL + "/list/"
	c.sinaKBase = srvs.URL + "/cn/api/json_v2.php/CN_MarketDataService.getKLineData"

	q, err := c.Quote(context.Background(), "518880")
	if err != nil {
		t.Fatalf("东财不可用时未切新浪：%v", err)
	}
	if q.Price != 7.471 {
		t.Errorf("价格 = %v，期望 7.471", q.Price)
	}
	bars, err := c.DailyBars(context.Background(), "518880", 40)
	if err != nil {
		t.Fatalf("日K 未切新浪：%v", err)
	}
	if len(bars) != 1 || bars[0].Close != 7.471 {
		t.Errorf("日K 结果不对：%+v", bars)
	}
}

// 腾讯快照：1 名称 2 代码 3 现价 4 昨收 5 今开 6 成交量(手) ... 31 涨跌额 32 涨跌幅% 33 最高 34 最低 37 成交额(万)
func TestParseTencentQuote(t *testing.T) {
	body := []byte("v_sh518880=\"1~\xbb\xc6\xbd\xf0ETF\xbb\xaa\xb0\xb2~518880~7.471~7.375~7.402~4613441~2402963~2210478~7.470~4757~7.469~939~7.468~3591~7.467~1261~7.466~657~7.471~727~7.472~6599~7.473~1937~7.474~1918~7.475~1218~~20261224161443~0.096~1.30~7.488~7.391~7.471/4613441/3433084915~4613441~343308~4.11~\"")
	q, err := ParseTencentQuote("518880", body)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if q.Price != 7.471 || q.PrevClose != 7.375 || q.Open != 7.402 || q.High != 7.488 || q.Low != 7.391 {
		t.Errorf("价格字段不对：%+v", q)
	}
	if q.ChangePct < 0.0129 || q.ChangePct > 0.0131 {
		t.Errorf("涨跌幅应换算为小数 0.013，实际 %v", q.ChangePct)
	}
	if q.Volume != 461344100 || q.Amount != 3433080000 {
		t.Errorf("量额单位换算不对：vol=%v amt=%v", q.Volume, q.Amount)
	}
	if q.Name != "黄金ETF华安" {
		t.Errorf("名称映射不对：%q", q.Name)
	}
	if _, err := ParseTencentQuote("518880", []byte(`v_sh518880="1~x~518880~0.000~0~0"`)); err == nil {
		t.Error("现价为 0 应报错")
	}
	if _, err := ParseTencentQuote("518880", []byte(`v_sz159934="1~x~159934~7.471~7.375"`)); err == nil {
		t.Error("代码不匹配应报错")
	}
}

func TestParseTencentBars(t *testing.T) {
	body := []byte(`{"code":0,"msg":"","data":{"sh518880":{"qfqday":[["2026-12-23","7.407","7.380","7.446","7.373","4457159.000"],["2026-12-24","7.402","7.471","7.488","7.391","4613441.000"],["2026-12-25","0","0","0","0","0"]],"qt":{}}}}`)
	bars, err := ParseTencentBars(body)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if len(bars) != 2 {
		t.Fatalf("K 线数 = %d，期望 2（收盘 0 的坏行丢弃）", len(bars))
	}
	b := bars[1]
	if b.Date != "2026-12-24" || b.Open != 7.402 || b.Close != 7.471 || b.High != 7.488 || b.Low != 7.391 {
		t.Errorf("末根 K 线不对：%+v", b)
	}
	if b.Volume != 461344100 {
		t.Errorf("成交量应换算为股（手×100），实际 %v", b.Volume)
	}
	// 无复权数据时腾讯返回 day 键
	bars2, err := ParseTencentBars([]byte(`{"code":0,"data":{"sh518880":{"day":[["2026-12-24","7.402","7.471","7.488","7.391","4613441"]]}}}`))
	if err != nil || len(bars2) != 1 || bars2[0].Close != 7.471 {
		t.Errorf("day 键兼容失败：%v %+v", err, bars2)
	}
	if _, err := ParseTencentBars([]byte(`{"code":0,"data":{}}`)); err == nil {
		t.Error("空数据应报错")
	}
}

// 腾讯可用时直接返回，不应再打东财（东财在部分网络会挂住）。
func TestQuotePrefersTencentAndSkipsEastmoney(t *testing.T) {
	var emHits int32
	srvs := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/q=sh518880") {
			_, _ = w.Write([]byte("v_sh518880=\"1~x~518880~7.471~7.375~7.402~4613441~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~20261224161443~0.096~1.30~7.488~7.391~7.471/4613441/3433084915~4613441~343308~4.11\";"))
			return
		}
		if strings.HasPrefix(r.URL.Path, "/appstock/app/fqkline/get") {
			if !strings.Contains(r.URL.RawQuery, "param=sh518880,day,,,40,qfq") {
				t.Errorf("腾讯日K param 不应被 URL 编码：%s", r.URL.RawQuery)
			}
			_, _ = w.Write([]byte(`{"code":0,"data":{"sh518880":{"qfqday":[["2026-12-24","7.402","7.471","7.488","7.391","4613441"]]}}}`))
			return
		}
		if strings.HasPrefix(r.URL.Path, "/api/") {
			atomic.AddInt32(&emHits, 1)
		}
		w.WriteHeader(http.StatusNotFound)
	}))
	defer srvs.Close()

	c := NewClientWithBaseURL(srvs.URL)
	q, err := c.Quote(context.Background(), "518880")
	if err != nil || q.Price != 7.471 {
		t.Fatalf("腾讯报价失败：%v %+v", err, q)
	}
	bars, err := c.DailyBars(context.Background(), "518880", 40)
	if err != nil || len(bars) != 1 || bars[0].Close != 7.471 {
		t.Fatalf("腾讯日K失败：%v %+v", err, bars)
	}
	if n := atomic.LoadInt32(&emHits); n != 0 {
		t.Errorf("腾讯成功时不应请求东财，实际请求 %d 次", n)
	}
}

// 东财「连上但不回」时：必须在 2.5 秒内切新浪，且随后熔断不再重复打东财（否则整体 8 秒预算会被耗光导致新浪也失败）。
func TestQuoteEastmoneyHangFallsBackToSinaAndBreakers(t *testing.T) {
	var emHits int32
	srvs := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/api/qt/stock/get") {
			atomic.AddInt32(&emHits, 1)
			select {
			case <-time.After(5 * time.Second):
			case <-r.Context().Done():
			}
			return
		}
		if strings.HasPrefix(r.URL.Path, "/list/sh518880") {
			_, _ = w.Write([]byte("var hq_str_sh518880=\"黄金ETF华安,7.402,7.375,7.471,7.488,7.391,7.470,7.471,461344083,3433084915.000,2026-12-24\";"))
			return
		}
		w.WriteHeader(http.StatusNotFound)
	}))
	defer srvs.Close()

	c := NewClientWithBaseURL(srvs.URL)
	c.sinaQBase = srvs.URL + "/list/"

	// 模拟上游整体 8 秒预算：东财必须给新浪留出时间
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	start := time.Now()
	q, err := c.Quote(ctx, "518880")
	if err != nil {
		t.Fatalf("东财超时后应切新浪成功：%v", err)
	}
	if q.Price != 7.471 {
		t.Fatalf("价格 = %v，期望 7.471", q.Price)
	}
	if d := time.Since(start); d > 5*time.Second {
		t.Fatalf("切换耗时 %v，超过 5 秒（东财未限时）", d)
	}
	if n := atomic.LoadInt32(&emHits); n != 1 {
		t.Fatalf("首次应只打一次东财，实际 %d", n)
	}

	// 第二次：熔断生效，不再请求东财
	if _, err := c.Quote(ctx, "518880"); err != nil {
		t.Fatalf("第二次报价失败：%v", err)
	}
	if n := atomic.LoadInt32(&emHits); n != 1 {
		t.Fatalf("熔断期内不应再请求东财，实际次数 %d", n)
	}
}
