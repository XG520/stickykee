package jdfinance

// 资产汇总解析的回归测试：上游 resultData 是 {code, message, data} 包裹层，
// 曾经直接在顶层取 jrid，导致永远报「未返回账户标识」。这里用 httptest 模拟网关，
// 覆盖「标准包裹 / resultData 直接是资产对象 / 缺 jrid / 业务码失败」四种响应。

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
)

// 全为占位值：不含任何真实 pt_key / pt_pin，且带 MOCK 标记以便脱敏自检放行。
const testCookie = "pt_key=MOCKJDTESTKEY0001; pt_pin=mock_user;"

func newJDMock(t *testing.T, body string) *Client {
	t.Helper()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			t.Errorf("上游应收到 POST，实际 %s", r.Method)
		}
		if err := r.ParseForm(); err != nil {
			t.Errorf("解析表单失败：%v", err)
		}
		// 资产汇总必须带 productSku；indexData 兜底通道按抓包约定传空 reqData。
		if strings.Contains(r.URL.Path, "getHoldingStat") && !strings.Contains(r.Form.Get("reqData"), "productSku") {
			t.Errorf("reqData 应带 productSku，实际 %q", r.Form.Get("reqData"))
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(srv.Close)
	return NewClientWithBaseURL(srv.URL)
}

// 标准响应：resultData 里再包一层 data。
const wrappedStat = `{"success":true,"resultCode":0,"resultMsg":"ok","resultData":{
  "code":"00000000","message":"success","data":{
    "jrid":"jd_testuser","goldAccount":"G0001","productSku":"21001001000001",
    "totalGram":3.5,"availableGram":3.5,"avgCostPrice":620.5,
    "totalBuyGram":15,"totalBuyAmount":9100,"totalSellGram":12,"totalSellAmount":7800,
    "totalIncome":12.34,"createTime":1700000000000,"lastUpdate":1766000000000}}}`

func TestFetchStatWrappedResultData(t *testing.T) {
	c := newJDMock(t, wrappedStat)
	snap, err := c.Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if snap.Jrid != "jd_testuser" {
		t.Fatalf("jrid = %q，期望 jd_testuser", snap.Jrid)
	}
	if snap.GoldAccount != "G0001" || snap.ProductSku != "21001001000001" {
		t.Errorf("账户信息解析错误：%+v", snap.Profile)
	}
	if snap.Assets.TotalGram != 3.5 || snap.Assets.AvgCostPrice != 620.5 {
		t.Errorf("资产数值解析错误：%+v", snap.Assets)
	}
	if snap.Assets.TotalBuyAmount != 9100 || snap.Assets.TotalIncome != 12.34 {
		t.Errorf("累计金额解析错误：%+v", snap.Assets)
	}
	if snap.Assets.LastUpdate != 1766000000000 {
		t.Errorf("时间戳解析错误：%d", snap.Assets.LastUpdate)
	}
}

// 兼容格式：resultData 直接就是资产对象（没有 code / data 包裹）。
func TestFetchStatFlatResultData(t *testing.T) {
	flat := `{"success":true,"resultCode":0,"resultData":{"jrid":"jd_flat","totalGram":1.234,"avgCostPrice":600}}`
	snap, err := newJDMock(t, flat).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if snap.Jrid != "jd_flat" || snap.Assets.TotalGram != 1.234 {
		t.Fatalf("扁平格式解析错误：jrid=%q gram=%v", snap.Jrid, snap.Assets.TotalGram)
	}
}

// 字段改名时用候选键兜底。
func TestFetchStatAlternateJridKey(t *testing.T) {
	alt := `{"success":true,"resultCode":0,"resultData":{"code":"00000000","data":{"jrId":"jd_alt","totalGram":2}}}`
	snap, err := newJDMock(t, alt).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if snap.Jrid != "jd_alt" {
		t.Fatalf("jrId 兜底失败：%q", snap.Jrid)
	}
}

// 账号信息不在 data 顶层，而是再嵌一层（data.account.userInfo）：需要摊平后取。
func TestFetchStatNestedAccountObject(t *testing.T) {
	nested := `{"success":true,"resultCode":0,"resultData":{"code":"00000000","data":{
	  "totalGram":1.5,"avgCostPrice":610,
	  "account":{"userInfo":{"jrid":"jd_deep"},"goldAccount":"G0002"}}}}`
	snap, err := newJDMock(t, nested).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("嵌套结构解析失败：%v", err)
	}
	if snap.Jrid != "jd_deep" {
		t.Fatalf("jrid = %q，期望 jd_deep", snap.Jrid)
	}
	if snap.Assets.TotalGram != 1.5 || snap.Assets.AvgCostPrice != 610 {
		t.Errorf("外层资产字段丢失：%+v", snap.Assets)
	}
	if snap.GoldAccount != "G0002" {
		t.Errorf("内层账户号丢失：%q", snap.GoldAccount)
	}
}

// 账号信息在数组元素里（data.list[0]）。
func TestFetchStatArrayWrapped(t *testing.T) {
	arr := `{"success":true,"resultCode":0,"resultData":{"code":"00000000","data":{
	  "list":[{"jrid":"jd_list","totalGram":2.25,"productSku":"21001001000001"}]}}}`
	snap, err := newJDMock(t, arr).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("数组结构解析失败：%v", err)
	}
	if snap.Jrid != "jd_list" || snap.Assets.TotalGram != 2.25 {
		t.Fatalf("数组内字段解析错误：jrid=%q gram=%v", snap.Jrid, snap.Assets.TotalGram)
	}
}

// 外层同名字段是空串时，应被内层真实值补位。
func TestFetchStatEmptyOuterFieldFilledByInner(t *testing.T) {
	body := `{"success":true,"resultCode":0,"resultData":{"code":"00000000","data":{
	  "jrid":"","extra":{"jrid":"jd_inner","totalGram":1}}}}`
	snap, err := newJDMock(t, body).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("空值补位失败：%v", err)
	}
	if snap.Jrid != "jd_inner" {
		t.Fatalf("jrid = %q，期望 jd_inner", snap.Jrid)
	}
}

// data 被序列化成字符串返回（"data":"{\"jrid\":...}"）时也要能解出来。
func TestFetchStatStringifiedData(t *testing.T) {
	body := `{"success":true,"resultCode":0,"resultData":{"code":"00000000","data":"{\"jrid\":\"jd_str\",\"totalGram\":1.75}"}}`
	snap, err := newJDMock(t, body).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("字符串化 data 解析失败：%v", err)
	}
	if snap.Jrid != "jd_str" || snap.Assets.TotalGram != 1.75 {
		t.Fatalf("字符串化结构解析错误：jrid=%q gram=%v", snap.Jrid, snap.Assets.TotalGram)
	}
}

// 抓包实证的真实形态（jd/ 下 getHoldingStat 样本）：resultData = {datas:{...}, requestSucc, status}，
// 既没有 code/message/data 包裹，账号字段也在 datas 下。这是「永远取不到 jrid」的直接原因。
// 键名与抓包逐一对齐（30 个 datas 字段），值全部为 MOCK 假值。
const capturedStatBody = `{"success":true,"resultCode":0,"resultMsg":"成功","channelEncrypt":0,"resultData":{
  "datas":{
    "totalInterestGram":0.02,"totalSellIncome":120.5,"totalSellGram":2,"totalSingleSellAmountWithPending":0,
    "avgCostPrice":615.5,"totalSingleAvgPrice":615.5,"buyUnConfirmGram":0,"goldAccount":"MOCKGOLDACCOUNT01",
    "jrid":"MOCKJRID000000001","productSku":"21001001000001","buyUnConfirmAmount":0,
    "totalSingleSellGramWithPending":0,"availableGram":3,"totalSingleSellGram":0,"totalSellAmount":1230,
    "totalGiftGram":0,"totalBuyAmount":1846.5,"totalGram":3,"totalSellAmountNoFee":1230,"newAvgPrice":615.5,
    "totalSingleSellIncome":0,"totalIncome":12.34,"totalSingleSellIncomeWithPending":0,"totalBuyGram":5,
    "totalOfflineGoldGram":0,"createTime":1700000000000,"frozenGram":0,"lastUpdate":1766000000000,
    "redemptionUnConfirmAmount":0,"redemptionUnConfirmGram":0},
  "requestSucc":true,"status":"SUCCESS"}}`

func TestFetchStatCapturedDatasShape(t *testing.T) {
	snap, err := newJDMock(t, capturedStatBody).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("真实形态解析失败：%v", err)
	}
	if snap.Jrid != "MOCKJRID000000001" {
		t.Fatalf("jrid = %q，期望 MOCKJRID000000001", snap.Jrid)
	}
	if snap.GoldAccount != "MOCKGOLDACCOUNT01" {
		t.Fatalf("goldAccount = %q", snap.GoldAccount)
	}
	// datas 里的资产字段全部要落到 Assets 上
	if snap.Assets.TotalGram != 3 || snap.Assets.AvailableGram != 3 {
		t.Errorf("克重解析错误：%+v", snap.Assets)
	}
	if snap.Assets.AvgCostPrice != 615.5 || snap.Assets.TotalBuyAmount != 1846.5 {
		t.Errorf("成本/买入金额解析错误：%+v", snap.Assets)
	}
	if snap.Assets.TotalSellAmount != 1230 || snap.Assets.TotalSellGram != 2 {
		t.Errorf("卖出解析错误：%+v", snap.Assets)
	}
	if snap.Assets.CreateTime != 1700000000000 || snap.Assets.LastUpdate != 1766000000000 {
		t.Errorf("时间戳解析错误：%+v", snap.Assets)
	}
}

// requestSucc=false：业务未成功，不能当成凭证问题误报。
func TestFetchStatRequestSuccFalse(t *testing.T) {
	body := `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"requestSucc":false,"status":"SYSTEM_BUSY"}}`
	_, err := newJDMock(t, body).Summary(context.Background(), testCookie)
	if err == nil {
		t.Fatal("requestSucc=false 应报错")
	}
	if IsCredentialError(err) {
		t.Fatalf("不应判定为凭证失效：%v", err)
	}
	if !strings.Contains(err.Error(), "SYSTEM_BUSY") {
		t.Errorf("应透出上游 status，实际 %v", err)
	}
}

// 持仓克重必须取 totalGram（当前剩余），不是 orderGram（原始买入）：
// 部分赎回后两者不等，用 orderGram 会把已卖出的克重重复计入。
func TestFetchHoldingsUsesRemainingGram(t *testing.T) {
	statBody := `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"datas":{"jrid":"jd_h","totalGram":2.0141},"requestSucc":true,"status":"SUCCESS"}}`
	holdBody := `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"code":"00000000","message":"成功","data":{
	  "totalCount":2,"queryTime":"2026-12-23 23:46:10","holdingList":[
	    {"orderId":"MOCK-1","orderType":"1","buyPrice":973.79,"orderGram":5.0,"totalGram":2.0,"availableGram":2.0,"holdDays":"211","createTime":"2026-05-27 19:12:11","cumulativePAndL":95.52},
	    {"orderId":"MOCK-2","orderType":"5","buyPrice":0.0,"orderGram":0.0141,"totalGram":0.0141,"availableGram":0.0141,"holdDays":"279","createTime":"2026-03-20 17:06:56","cumulativePAndL":0.0}]}}}`
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json;charset=UTF-8")
		if strings.Contains(r.URL.Path, "cfQuerySingleAssetList") {
			_, _ = w.Write([]byte(holdBody))
			return
		}
		if strings.Contains(r.URL.Path, "indexData") {
			_, _ = w.Write([]byte(`{"resultData":{"datas":{}},"success":true,"resultCode":0}`))
			return
		}
		_, _ = w.Write([]byte(statBody))
	}))
	t.Cleanup(srv.Close)

	snap, err := NewClientWithBaseURL(srv.URL).Summary(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("账户汇总失败：%v", err)
	}
	if snap.Assets.TotalGram != 2.0141 {
		t.Fatalf("账户总克重 = %v", snap.Assets.TotalGram)
	}

	holdings, err := NewClientWithBaseURL(srv.URL).fetchHoldings(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("持仓明细失败：%v", err)
	}
	if len(holdings) != 2 {
		t.Fatalf("持仓笔数 = %d，期望 2", len(holdings))
	}
	if holdings[0].Gram != 2.0 {
		t.Errorf("第 1 笔剩余克重 = %v，期望 2（totalGram，而非 orderGram=5）", holdings[0].Gram)
	}
	if holdings[0].OrderGram != 5.0 {
		t.Errorf("原始买入克重 = %v，期望 5", holdings[0].OrderGram)
	}
	if holdings[0].OrderType != "1" || holdings[1].OrderType != "5" {
		t.Errorf("订单类型解析错误：%q / %q", holdings[0].OrderType, holdings[1].OrderType)
	}
	sum := 0.0
	for _, h := range holdings {
		sum += h.Gram
	}
	if diff := sum - snap.Assets.TotalGram; diff > 1e-9 || diff < -1e-9 {
		t.Errorf("明细合计 %v 与账户总克重 %v 不一致", sum, snap.Assets.TotalGram)
	}
}

// 持仓超过一页时按 totalCount 自动翻页，不能只取第一页。
func TestFetchHoldingsPaginates(t *testing.T) {
	page := func(start, end, total int) string {
		items := make([]string, 0, end-start)
		for i := start; i < end; i++ {
			items = append(items, `{"orderId":"MOCK-`+strconv.Itoa(i)+`","orderGram":1.0,"totalGram":1.0,"availableGram":1.0}`)
		}
		return `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"code":"00000000","message":"成功","data":{"totalCount":` +
			strconv.Itoa(total) + `,"holdingList":[` + strings.Join(items, ",") + `]}}}`
	}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		idx := 1
		if v := r.Form.Get("reqData"); v != "" {
			if i := strings.Index(v, `"pageIndex":`); i >= 0 {
				tail := v[i+len(`"pageIndex":`):]
				if j := strings.IndexAny(tail, ",}"); j > 0 {
					if n, err := strconv.Atoi(tail[:j]); err == nil {
						idx = n
					}
				}
			}
		}
		w.Header().Set("Content-Type", "application/json;charset=UTF-8")
		switch idx {
		case 1:
			_, _ = w.Write([]byte(page(0, 50, 52)))
		case 2:
			_, _ = w.Write([]byte(page(50, 52, 52)))
		default:
			_, _ = w.Write([]byte(page(0, 0, 52)))
		}
	}))
	t.Cleanup(srv.Close)

	holdings, err := NewClientWithBaseURL(srv.URL).fetchHoldings(context.Background(), testCookie)
	if err != nil {
		t.Fatalf("分页拉取失败：%v", err)
	}
	if len(holdings) != 52 {
		t.Fatalf("持仓笔数 = %d，期望 52（应翻第 2 页）", len(holdings))
	}
}

// 真的没有账户标识时：报凭证类错误，并把嵌套键路径带出来（不泄露值）。
func TestFetchStatMissingJrid(t *testing.T) {
	missing := `{"success":true,"resultCode":0,"resultData":{"code":"00000000","data":{"totalGram":0,"bizStatus":"CLOSED"}}}`
	_, err := newJDMock(t, missing).Summary(context.Background(), testCookie)
	if err == nil {
		t.Fatal("缺 jrid 应报错")
	}
	if !IsCredentialError(err) {
		t.Fatalf("应为凭证类错误，实际 %v", err)
	}
	for _, want := range []string{"未返回账户标识", "totalGram", "bizStatus"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("错误信息应包含 %q，实际 %q", want, err.Error())
		}
	}
	if strings.Contains(err.Error(), "CLOSED") {
		t.Error("错误信息不应回显字段值")
	}
}

// 业务码失败且文案是鉴权类 → 凭证失效。
func TestFetchStatAuthFailureCode(t *testing.T) {
	body := `{"success":true,"resultCode":0,"resultData":{"code":"10001","message":"用户未登录，请重新登录"}}`
	_, err := newJDMock(t, body).Summary(context.Background(), testCookie)
	if err == nil || !IsCredentialError(err) {
		t.Fatalf("应判定为凭证失效，实际 %v", err)
	}
}

// 非鉴权类业务码 → 上游异常，不误导用户去重抓 Cookie。
func TestFetchStatUpstreamCode(t *testing.T) {
	body := `{"success":true,"resultCode":0,"resultData":{"code":"99999","message":"系统繁忙"}}`
	_, err := newJDMock(t, body).Summary(context.Background(), testCookie)
	if err == nil {
		t.Fatal("业务码失败应报错")
	}
	if IsCredentialError(err) {
		t.Fatalf("不应判定为凭证失效：%v", err)
	}
	if !strings.Contains(err.Error(), "系统繁忙") {
		t.Errorf("应透出上游文案，实际 %v", err)
	}
}
