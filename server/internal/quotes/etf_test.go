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
	"testing"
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
