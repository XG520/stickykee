package jdfinance

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// 真实响应结构（2026-12-24 抓包裁到 3 档）：信封 → data 是字符串数组 → levels 又是字符串。
const orderBookSample = `{"resultData":{"traceId":"t1","code":"0000","data":["{\"levels\":\"[{\\\"ol\\\":0.527,\\\"os\\\":0.358,\\\"pl\\\":0.029,\\\"ps\\\":0.005,\\\"price\\\":794.25},{\\\"ol\\\":0.006,\\\"os\\\":0.053,\\\"pl\\\":0.007,\\\"ps\\\":0.0,\\\"price\\\":850.06},{\\\"ol\\\":0.0,\\\"os\\\":0.006,\\\"pl\\\":0.006,\\\"ps\\\":0.004,\\\"price\\\":849.2}]\",\"max\":850.12,\"min\":721.61,\"pair\":\"XAUUSD\",\"period\":1200,\"price\":786.01,\"requestId\":\"r1\",\"source\":\"poster\",\"step\":2,\"time\":1798107600,\"view\":\"all\"}"],"message":null},"success":true,"resultCode":0,"resultMsg":"success"}`

func TestParseOrderBook(t *testing.T) {
	book, err := parseOrderBook([]byte(orderBookSample))
	if err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	if book.Pair != "XAUUSD" || book.Price != 786.01 || book.Ceil != 850.12 || book.Floor != 721.61 {
		t.Fatalf("快照字段不对: %+v", book)
	}
	if book.Period != 1200 || book.Step != 2 || book.View != "all" {
		t.Fatalf("周期/步长不对: %+v", book)
	}
	// 秒级时间戳要换成毫秒，前端直接格式化
	if book.At != 1798107600_000 {
		t.Fatalf("时间换算错误: %d", book.At)
	}
	if len(book.Levels) != 3 {
		t.Fatalf("档位数量应为 3，实际 %d", len(book.Levels))
	}
	first := book.Levels[0]
	if first.Price != 794.25 || first.Buy != 0.527 || first.Sell != 0.358 {
		t.Fatalf("ol/os 应映射到 Buy/Sell: %+v", first)
	}
	if got := book.BuyTotal; got < 0.532 || got > 0.534 {
		t.Fatalf("买单合计错误: %v", got)
	}
	if got := book.SellTotal; got < 0.416 || got > 0.418 {
		t.Fatalf("卖单合计错误: %v", got)
	}
}

func TestParseOrderBookDropsEmptyLevels(t *testing.T) {
	raw := `{"resultData":{"code":"0000","data":["{\"levels\":\"[{\\\"ol\\\":0,\\\"os\\\":0,\\\"price\\\":800.0},{\\\"ol\\\":0.2,\\\"os\\\":0,\\\"price\\\":790.0}]\",\"price\":786.01,\"time\":1798107600}"]},"success":true}`
	book, err := parseOrderBook([]byte(raw))
	if err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	// 两侧都为 0 的档位没有任何挂单信息，丢弃而不是补 0 画一根空柱
	if len(book.Levels) != 1 || book.Levels[0].Price != 790.0 || book.Levels[0].Buy != 0.2 {
		t.Fatalf("空档位未被丢弃: %+v", book.Levels)
	}
}

func TestParseOrderBookUpstreamCode(t *testing.T) {
	raw := `{"resultData":{"code":"1100","data":[],"message":"服务开小差"},"success":true}`
	_, err := parseOrderBook([]byte(raw))
	if err == nil {
		t.Fatal("上游业务失败应返回错误")
	}
	if je, ok := err.(*Error); !ok || je.Status != 502 {
		t.Fatalf("应为 502 上游错误: %#v", err)
	}
}

func TestParseOrderBookEmpty(t *testing.T) {
	raw := `{"resultData":{"code":"0000","data":[]},"success":true}`
	if _, err := parseOrderBook([]byte(raw)); err == nil {
		t.Fatal("没有快照时应返回错误而不是空图")
	}
}

func TestOrderBookRequest(t *testing.T) {
	var gotBody, gotReferer, gotIndex string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost || r.URL.Path != pathOrderBook {
			t.Errorf("请求方法/路径不对: %s %s", r.Method, r.URL.Path)
		}
		if ct := r.Header.Get("Content-Type"); ct != "application/json" {
			t.Errorf("Content-Type 应为 application/json，实际 %q", ct)
		}
		gotReferer = r.Header.Get("Referer")
		buf := make([]byte, r.ContentLength)
		_, _ = r.Body.Read(buf)
		gotBody = string(buf)
		gotIndex = gotBody
		_, _ = w.Write([]byte(orderBookSample))
	}))
	defer srv.Close()

	c := NewClient()
	c.jrBaseURL = srv.URL
	book, err := c.OrderBook(context.Background())
	if err != nil {
		t.Fatalf("请求失败: %v", err)
	}
	if len(book.Levels) != 3 {
		t.Fatalf("档位数量不对: %d", len(book.Levels))
	}
	if gotReferer != "https://btfront.jd.com/" {
		t.Fatalf("Referer 不对: %q", gotReferer)
	}
	if !strings.Contains(gotIndex, `"index":"gold_order_book_new"`) {
		t.Fatalf("请求体缺少 index: %s", gotBody)
	}
	if !strings.Contains(gotIndex, `"time":"desc"`) || !strings.Contains(gotIndex, `"pageSize":1`) {
		t.Fatalf("请求体缺少排序/分页: %s", gotBody)
	}
}
