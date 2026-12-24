package jdfinance

// 行情解析口径回归：期市速览 / 交易时段 / 内外盘价差。
//
// 锁定三条实际踩过坑的规则：
//  1. 涨跌幅是带 % 和正号的字符串（"+1.22%"），必须解析成 1.22，不能当 0；
//  2. 价差序列的元素是字符串，空串必须跳过，不能当成 0 画出假点；
//  3. 三条序列（伦敦金/AU9999/价差）长度与时间戳要对得上，否则量化算价差会错位。

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestMarketQuotesParsing(t *testing.T) {
	body := `{"resultData":{"msg":"成功","result":[
      {"itemId":"SHFE-au2702","code":"au2702","growState":"1","title1":"沪金2702","title2":"788.42","balanceState":"0","title3":"9.52","title4":"+1.22%"},
      {"itemId":"INE-sc2702","code":"sc2702","growState":"-1","title1":"原油2702","title2":"568.0","balanceState":"1","title3":"-30.4","title4":"-5.08%"}
    ]}}`
	c := newJDPathMock(t, map[string]string{pathMarketTD: body})
	items, err := c.MarketQuotes(context.Background())
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if len(items) != 2 {
		t.Fatalf("品种数 = %d，期望 2", len(items))
	}
	au := items[0]
	if au.Name != "沪金2702" || au.Price != 788.42 || au.Change != 9.52 || au.ChangePct != 1.22 {
		t.Errorf("沪金字段不对：%+v", au)
	}
	if !au.Up || au.Closed {
		t.Errorf("沪金应判为上涨、非休市：%+v", au)
	}
	sc := items[1]
	if sc.Up || sc.ChangePct != -5.08 {
		t.Errorf("原油应判为下跌、-5.08%%：%+v", sc)
	}
	if !sc.Closed {
		t.Errorf("balanceState=1 应判为休市/停牌：%+v", sc)
	}
}

func TestTradeWindows(t *testing.T) {
	body := `{"resultData":{"tradeTime":true,"orderPlacementTime":false,"closeTradeTimes":21151},"success":true,"resultCode":0}`
	c := newJDPathMock(t, map[string]string{pathTradeWindow: body})
	win, err := c.TradeWindows(context.Background())
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if !win.Trading || win.OrderPlacement || win.CloseInSeconds != 21151 {
		t.Errorf("时段字段不对：%+v", win)
	}
}

func TestGoldSpreadSeriesSkipsEmpty(t *testing.T) {
	body := `{"resultData":{"code":200,"msg":"成功","data":{
      "startTime":"07:00","endTime":"06:00","middleTime":"18:30",
      "londonQuoteList":[["2026-12-24 07:02","781.21"],["2026-12-24 07:03",""],["2026-12-24 07:04","780.90"]],
      "au9999QuoteList":[["2026-12-24 07:02","779.00"],["2026-12-24 07:04","778.60"]],
      "spreadList":[["2026-12-24 07:02","-2.21"],["2026-12-24 07:03","-2.04"]]
    }}}`
	c := newJDPathMock(t, map[string]string{pathGoldSpread: body})
	s, err := c.GoldSpreadSeries(context.Background())
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if s.Start != "07:00" || s.End != "06:00" || s.Middle != "18:30" {
		t.Errorf("交易时段字段不对：%+v", s)
	}
	// 空串那条必须被丢掉，剩下的点保持原顺序
	if len(s.London) != 2 {
		t.Fatalf("伦敦金点数 = %d，期望 2（空值应跳过）", len(s.London))
	}
	if s.London[0].V != 781.21 || s.London[1].V != 780.90 {
		t.Errorf("伦敦金点位不对：%+v", s.London)
	}
	if len(s.Au9999) != 2 || len(s.Spread) != 2 {
		t.Errorf("AU9999/价差点数不对：%d/%d", len(s.Au9999), len(s.Spread))
	}
	if s.Spread[0].V != -2.21 {
		t.Errorf("价差首点 = %v，期望 -2.21", s.Spread[0].V)
	}
}

func TestGoldSpreadSeriesEmptyIsError(t *testing.T) {
	body := `{"resultData":{"code":200,"data":{}}}`
	c := newJDPathMock(t, map[string]string{pathGoldSpread: body})
	if _, err := c.GoldSpreadSeries(context.Background()); err == nil {
		t.Fatal("没有序列时应报错，不能返回空结构冒充成功")
	}
}

func TestMarketQuotesUpstreamHTTPError(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusBadGateway)
		_, _ = w.Write([]byte("bad gateway"))
	}))
	defer srv.Close()
	c := NewClientWithBaseURL(srv.URL)
	if _, err := c.MarketQuotes(context.Background()); err == nil {
		t.Fatal("上游 502 应报错")
	}
}
