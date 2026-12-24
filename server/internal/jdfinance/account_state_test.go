package jdfinance

// 「登录态有效但账号没开通积存金」的回归测试。
//
// 现场：短信登录成功、上游能读回手机号，但 getHoldingStat 返回
// {"errorCode":"100000","errorMessage":"账户信息不存在或未开户找不到记录","status":"FAIL"}。
// 旧实现只读 status，报错退化成「（requestSucc=false）：FAIL」，用户完全无法判断是
// 登错账号、凭证失效还是上游故障。这里锁定三条口径：
//  1. 该失败归到 CodeAccountNotOpened（400），不冒充凭证失效（400 credential），也不是 502；
//  2. 报错里带上当前登录账号的脱敏手机号，便于用户确认登了哪个账号；
//  3. 上游没给 errorMessage 时也要把 errorCode 带出来，不能只报 FAIL。

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func newJDPathMock(t *testing.T, bodies map[string]string) *Client {
	t.Helper()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, ok := bodies[r.URL.Path]
		if !ok {
			t.Errorf("未预期的上游路径：%s", r.URL.Path)
			body = `{"success":true,"resultCode":0,"resultData":{}}`
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(srv.Close)
	return NewClientWithBaseURL(srv.URL)
}

const holdingNotOpened = `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{
  "errorMessage":"账户信息不存在或未开户找不到记录","errorCode":"100000","requestSucc":false,"status":"FAIL"}}`

const mobileOK = `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"datas":"132****7758","status":"SUCCESS"}}`

func TestFetchAccountNotOpenedMentionsMobile(t *testing.T) {
	c := newJDPathMock(t, map[string]string{
		pathHoldingStat: holdingNotOpened,
		pathUserMobile:  mobileOK,
	})
	_, err := c.Fetch(context.Background(), testCookie)
	if err == nil {
		t.Fatal("未开户应返回错误")
	}
	var je *Error
	if !errors.As(err, &je) {
		t.Fatalf("错误类型应为 *Error，实际 %T", err)
	}
	if je.Code != CodeAccountNotOpened {
		t.Fatalf("错误码 = %q，期望 %q", je.Code, CodeAccountNotOpened)
	}
	if je.Status != 400 {
		t.Fatalf("HTTP 状态 = %d，期望 400（账号问题不是上游故障）", je.Status)
	}
	if !strings.Contains(je.Message, "132****7758") {
		t.Errorf("报错应带上当前登录账号，实际 %q", je.Message)
	}
	if !strings.Contains(je.Message, "未开通积存金") {
		t.Errorf("报错应说明未开通积存金，实际 %q", je.Message)
	}
	// 不能把「未开户」误报成凭证失效，否则前端会引导用户反复重新登录
	if IsCredentialError(err) {
		t.Error("未开户不应归类为凭证失效")
	}
}

func TestFetchAccountNotOpenedWithoutMobile(t *testing.T) {
	// 手机号接口不可用时仍要给出可读原因，不能退化成 FAIL
	c := newJDPathMock(t, map[string]string{
		pathHoldingStat: `{"success":false,"resultCode":3,"resultMsg":"请先登录您的京东账号","resultData":{}}`,
	})
	if _, err := c.Fetch(context.Background(), testCookie); err == nil {
		t.Fatal("应返回错误")
	} else if !IsCredentialError(err) {
		t.Errorf("真·登录失效仍要归类为凭证问题，实际 %v", err)
	}

	c2 := newJDPathMock(t, map[string]string{
		pathHoldingStat: `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{
          "errorMessage":"账户信息不存在或未开户找不到记录","errorCode":"100000","requestSucc":false,"status":"FAIL"}}`,
		// 手机号接口挂掉：返回空
		pathUserMobile: `{"success":false,"resultCode":500,"resultMsg":"boom","resultData":{}}`,
	})
	_, err := c2.Fetch(context.Background(), testCookie)
	var je *Error
	if !errors.As(err, &je) || je.Code != CodeAccountNotOpened {
		t.Fatalf("手机号取不到时仍应归类为未开户，实际 %v", err)
	}
	if strings.Contains(je.Message, "132****7758") {
		t.Error("手机号取不到时不能编造号码")
	}
	if !strings.Contains(je.Message, "账户信息不存在或未开户找不到记录") {
		t.Errorf("应透出上游原文，实际 %q", je.Message)
	}
}

func TestFetchUpstreamFailureKeepsErrorCode(t *testing.T) {
	c := newJDPathMock(t, map[string]string{
		pathHoldingStat: `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{
          "errorMessage":"系统繁忙","errorCode":"999999","requestSucc":false,"status":"FAIL"}}`,
	})
	_, err := c.Fetch(context.Background(), testCookie)
	var je *Error
	if !errors.As(err, &je) {
		t.Fatalf("错误类型应为 *Error，实际 %T", err)
	}
	if je.Code != CodeUpstream || je.Status != 502 {
		t.Fatalf("普通上游失败应保持 502/upstream，实际 %d/%s", je.Status, je.Code)
	}
	if !strings.Contains(je.Message, "系统繁忙") || !strings.Contains(je.Message, "999999") {
		t.Errorf("应带出上游原因与错误码，实际 %q", je.Message)
	}
}
