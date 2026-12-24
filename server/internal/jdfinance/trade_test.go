package jdfinance

// 交易流水（cfQueryTradeList）解析的回归测试。
// 关键点：卖出流水只能从这里取（持仓接口不返回整笔卖完的订单），
// 因此必须保证买卖方向判定、金额/手续费/克重/时间字段映射正确。
// 所有样本均为脱敏后的 MOCK 结构，不含真实单号与账户信息。

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// tradeRow 生成一条脱敏的成交流水行。
func tradeRow(kind int, gram, price, amount, fee float64, ts int64, conditional bool) string {
	return fmt.Sprintf(`{"goldTradeType":%d,"subOrderType":"1","orderStatusNum":"1",
      "orderGram":%g,"orderStatusDesc":"MOCK 成交成功","totalAdvancefee":%g,
      "isConditional":%t,"bizTime":%d,"productName":"MOCK积存金","isTransDateOrder":false,
      "productSku":"21001001000001","jrid":"jd_mock","orderAmount":%g,
      "jdorderId":"MOCKORD%d","orderPrice":%g,"subTradeType":"GOLD_PAY","tradeType":"MOCK"}`,
		kind, gram, fee, conditional, ts, amount, ts, price)
}

// tradeListPage 包装一页流水响应，与线上 resultData{code,data{tradeOrderRes}} 结构一致。
func tradeListPage(rows []string, page, size int) string {
	return fmt.Sprintf(`{"success":true,"resultCode":0,"resultMsg":"ok","resultData":{
      "code":"00000000","message":"成功","data":{"tradeOrderRes":[%s],
      "pageSize":%d,"pageNo":%d,"strategyErrorMapping":{}}}}`,
		strings.Join(rows, ","), size, page)
}

// newTradeMock 按 pageIndex 返回不同页数据，并记录请求到的页码。
func newTradeMock(t *testing.T, pages map[string]string) (*Client, *[]string) {
	t.Helper()
	var seen []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.HasSuffix(r.URL.Path, "cfQueryTradeList") {
			t.Errorf("意外的上游路径：%s", r.URL.Path)
			w.WriteHeader(http.StatusNotFound)
			return
		}
		if err := r.ParseForm(); err != nil {
			t.Errorf("解析表单失败：%v", err)
		}
		req := r.Form.Get("reqData")
		if !strings.Contains(req, "productSku") || !strings.Contains(req, "pageIndex") {
			t.Errorf("reqData 缺关键参数：%q", req)
		}
		idx := "1"
		switch {
		case strings.Contains(req, `"pageIndex":2`):
			idx = "2"
		case strings.Contains(req, `"pageIndex":3`):
			idx = "3"
		}
		seen = append(seen, idx)
		body, ok := pages[idx]
		if !ok {
			t.Errorf("请求了未准备的页：%s", idx)
			body = tradeListPage(nil, 0, 0)
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(srv.Close)
	return NewClientWithBaseURL(srv.URL), &seen
}

func TestFetchTradesSplitsBuyAndSell(t *testing.T) {
	body := tradeListPage([]string{
		tradeRow(2, 2.0, 781.02, 1555.79, 6.25, 1798079216000, false), // 卖出
		tradeRow(1, 2.0, 774.43, 1548.86, 0, 1798070000000, true),     // 买入（限价）
		tradeRow(1, 0.5, 700.0, 350.0, 0, 1798060000000, false),        // 买入
	}, 1, 50)

	c, _ := newTradeMock(t, map[string]string{"1": body})
	trades, err := c.fetchTrades(context.Background(), testCookie, 2)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if len(trades) != 3 {
		t.Fatalf("流水条数 = %d，期望 3", len(trades))
	}

	sell := trades[0]
	if sell.Side != "sell" {
		t.Errorf("首笔应为卖出，实际 %q", sell.Side)
	}
	if sell.Gram != 2.0 || sell.Price != 781.02 || sell.Amount != 1555.79 || sell.Fee != 6.25 {
		t.Errorf("卖出字段解析错误：%+v", sell)
	}
	// 上游口径：到账金额 = 克重 × 成交价 − 手续费
	if diff := sell.Gram*sell.Price - sell.Fee - sell.Amount; diff > 0.005 || diff < -0.005 {
		t.Errorf("到账金额与克重×价−手续费不符，差 %v", diff)
	}
	if sell.Time != 1798079216000 {
		t.Errorf("时间戳解析错误：%d", sell.Time)
	}
	if sell.Conditional {
		t.Errorf("实时卖单不应标记为条件单")
	}

	if trades[1].Side != "buy" || !trades[1].Conditional {
		t.Errorf("第二笔应为限价买入：%+v", trades[1])
	}
	if trades[2].Gram != 0.5 || trades[2].Amount != 350 {
		t.Errorf("第三笔字段解析错误：%+v", trades[2])
	}
	if !sell.Success || !trades[1].Success {
		t.Errorf("成功单应标记 success=true")
	}
}

// 失败单（"实时卖金失败"）必须被识别出来：它有克重但不计入账户累计卖出。
func TestParseTradeMarksFailedOrder(t *testing.T) {
	failed := map[string]any{
		"goldTradeType": "2", "orderStatusNum": "REDEEM_FAIL", "orderGram": "88.5051",
		"orderStatusDesc": "实时卖金失败", "totalAdvancefee": "0", "orderAmount": "0",
		"orderPrice": "780.00", "bizTime": float64(1798000000000), "jdorderId": "MOCKFAIL",
		"tradeType": "SELL_GOLD", "subTradeType": "GOLD_PAY_SELL",
	}
	tr := parseTrade(failed)
	if tr.Side != "sell" {
		t.Errorf("方向判定错误：%+v", tr)
	}
	if tr.Success {
		t.Errorf("失败单不应标记为成功：%+v", tr)
	}
	if tr.Gram != 88.5051 {
		t.Errorf("克重解析错误：%v", tr.Gram)
	}
}

func TestFetchTradesPaginates(t *testing.T) {
	// 第 1 页满 50 条才会继续翻页
	rows := make([]string, 0, 50)
	for i := 0; i < 50; i++ {
		rows = append(rows, tradeRow(1, 1, 700, 700, 0, int64(1798000000000+i), false))
	}
	c, seen := newTradeMock(t, map[string]string{
		"1": tradeListPage(rows, 1, 50),
		"2": tradeListPage(rows[:10], 2, 50), // 第 2 页不足 50 条，应停止
	})

	trades, err := c.fetchTrades(context.Background(), testCookie, 5)
	if err != nil {
		t.Fatalf("翻页失败：%v", err)
	}
	if len(trades) != 60 {
		t.Errorf("流水条数 = %d，期望 60", len(trades))
	}
	if len(*seen) != 2 || (*seen)[0] != "1" || (*seen)[1] != "2" {
		t.Errorf("翻页序列异常：%v", *seen)
	}
}

func TestFetchTradesRespectsPageLimit(t *testing.T) {
	rows := make([]string, 0, 50)
	for i := 0; i < 50; i++ {
		rows = append(rows, tradeRow(2, 1, 700, 700, 0, int64(1798000000000+i), false))
	}
	c, seen := newTradeMock(t, map[string]string{
		"1": tradeListPage(rows, 1, 50),
		"2": tradeListPage(rows, 2, 50),
		"3": tradeListPage(rows, 3, 50),
	})

	trades, err := c.fetchTrades(context.Background(), testCookie, 2)
	if err != nil {
		t.Fatalf("翻页失败：%v", err)
	}
	if len(trades) != 100 {
		t.Errorf("流水条数 = %d，期望 100（2 页上限）", len(trades))
	}
	if len(*seen) != 2 {
		t.Errorf("请求页数 = %d，期望 2", len(*seen))
	}
}

func TestFetchTradesBusinessCodeError(t *testing.T) {
	body := `{"success":true,"resultCode":0,"resultData":{"code":"10000001","message":"登录态已失效"}}`
	c, _ := newTradeMock(t, map[string]string{"1": body})
	_, err := c.fetchTrades(context.Background(), testCookie, 1)
	if err == nil {
		t.Fatal("业务码非成功时应返回错误")
	}
	if !IsCredentialError(err) {
		t.Errorf("应判定为凭证失效，实际：%v", err)
	}
}

// 卖出一页必须是「只取卖出」：上游 tradeType 数组实测只有 SELL_GOLD / BUY_GOLD 生效。
func TestFetchTradesSendsSideFilter(t *testing.T) {
	var got string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		got = r.Form.Get("reqData")
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(tradeListPage(
			[]string{tradeRow(2, 2, 781.02, 1555.79, 6.25, 1798079216000, false)}, 1, 20)))
	}))
	defer srv.Close()

	c := NewClientWithBaseURL(srv.URL)
	res, err := c.FetchTrades(context.Background(), testCookie, 1, 20, SideSell)
	if err != nil {
		t.Fatalf("拉取卖出流水失败：%v", err)
	}
	if !strings.Contains(got, `"tradeType":["SELL_GOLD"]`) {
		t.Errorf("未按卖出方向筛选上游：%s", got)
	}
	if !strings.Contains(got, `"pageSize":20`) || !strings.Contains(got, `"pageIndex":1`) {
		t.Errorf("分页参数缺失：%s", got)
	}
	if len(res.Trades) != 1 || res.Trades[0].Side != "sell" {
		t.Fatalf("卖出解析异常：%+v", res.Trades)
	}
	if res.HasMore {
		t.Errorf("1 条 < 每页 20 条，不应判定还有下一页")
	}
	if res.Trades[0].Amount != 1555.79 || res.Trades[0].Fee != 6.25 {
		t.Errorf("到账金额/手续费解析错误：%+v", res.Trades[0])
	}
}

// 满页应判定还有下一页，供 App「加载更多」继续翻。
func TestFetchTradesHasMoreWhenFullPage(t *testing.T) {
	rows := make([]string, 0, 20)
	for i := 0; i < 20; i++ {
		rows = append(rows, tradeRow(2, 1, 700, 700, 0, int64(1798000000000+i), false))
	}
	c, _ := newTradeMock(t, map[string]string{"1": tradeListPage(rows, 1, 20)})
	res, err := c.FetchTrades(context.Background(), testCookie, 1, 20, SideSell)
	if err != nil {
		t.Fatalf("拉取失败：%v", err)
	}
	if !res.HasMore {
		t.Errorf("满页时应 HasMore=true")
	}
}
