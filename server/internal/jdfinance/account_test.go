package jdfinance

// 资产汇总解析的回归测试：上游 resultData 是 {code, message, data} 包裹层，
// 曾经直接在顶层取 jrid，导致永远报「未返回账户标识」。这里用 httptest 模拟网关，
// 覆盖「标准包裹 / resultData 直接是资产对象 / 缺 jrid / 业务码失败」四种响应。

import (
	"context"
	"net/http"
	"net/http/httptest"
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
		if !strings.Contains(r.Form.Get("reqData"), "productSku") {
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

// 真的没有账户标识时：报凭证类错误，并把顶层键名带出来（不泄露值）。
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
