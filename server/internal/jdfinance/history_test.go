package jdfinance

// 每日历史价（historyPrices）解析回归测试。
//
// 背景：长周期走势曾全部退化成同一份当天分时曲线，原因是上游 cfGetPriceTrendChart
// 忽略一切日期参数。真正按天返回历史的是 historyPrices，参数名固定 period=w|m|q|h|y。
// 该接口的业务失败藏在 resultData 内（信封 success 仍为 true），因此这里覆盖：
// 正常解析 / 时间戳与价格字符串混排 / 去重排序 / 业务失败兜底 / 非法周期回落。

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func newHistoryMock(t *testing.T, body string, gotPeriod *string) *Client {
	t.Helper()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if err := r.ParseForm(); err != nil {
			t.Errorf("解析表单失败：%v", err)
		}
		if !strings.Contains(r.URL.Path, "historyPrices") {
			t.Errorf("应打到 historyPrices，实际 %s", r.URL.Path)
		}
		if gotPeriod != nil && !strings.Contains(r.Form.Get("reqData"), `"period":"`+*gotPeriod+`"`) {
			t.Errorf("reqData 应带 period=%s，实际 %q", *gotPeriod, r.Form.Get("reqData"))
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(srv.Close)
	return NewClientWithBaseURL(srv.URL)
}

// 北京时间零点对应的毫秒时间戳（2026-12-01 / 2026-12-02 / 2026-12-03）。
func bjDayMs(y int, m time.Month, d int) string {
	ts := time.Date(y, m, d, 0, 0, 0, 0, beijing).UnixMilli()
	return intToStr(ts)
}

func intToStr(v int64) string {
	if v == 0 {
		return "0"
	}
	neg := v < 0
	if neg {
		v = -v
	}
	var buf [24]byte
	i := len(buf)
	for v > 0 {
		i--
		buf[i] = byte('0' + v%10)
		v /= 10
	}
	if neg {
		i--
		buf[i] = '-'
	}
	return string(buf[i:])
}

const historyOK = `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"datas":[
  {"demode":false,"price":"783.3700","time":` + "TIME_D1" + `},
  {"demode":false,"price":"779.5100","time":` + "TIME_D3" + `},
  {"demode":false,"price":"778.8000","time":` + "TIME_D2" + `},
  {"demode":false,"price":"","time":` + "TIME_D2" + `}
]}}`

func TestDailyPricesParsesAndSorts(t *testing.T) {
	period := "m"
	body := strings.NewReplacer(
		"TIME_D1", bjDayMs(2026, 12, 1),
		"TIME_D2", bjDayMs(2026, 12, 2),
		"TIME_D3", bjDayMs(2026, 12, 3),
	).Replace(historyOK)
	c := newHistoryMock(t, body, &period)

	pts, err := c.DailyPrices(context.Background(), testCookie, "m", "buy")
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if len(pts) != 3 {
		t.Fatalf("点位数 = %d，期望 3（同日重复取一条，空价格丢弃）", len(pts))
	}
	if !(pts[0].T < pts[1].T && pts[1].T < pts[2].T) {
		t.Fatalf("应升序返回：%+v", pts)
	}
	if pts[0].Price != 783.37 || pts[1].Price != 778.8 || pts[2].Price != 779.51 {
		t.Fatalf("价格解析错误：%+v", pts)
	}
	// 时间戳必须落在北京时间零点，App 按自然日贴标签
	day := time.Unix(pts[0].T, 0).In(beijing)
	if day.Hour() != 0 || day.Minute() != 0 || day.Day() != 1 {
		t.Fatalf("时间戳未归一到北京时间零点：%v", day)
	}
}

func TestDailyPricesRejectsEmpty(t *testing.T) {
	// 业务失败：信封 success=true，失败信息在 resultData 里
	body := `{"success":true,"resultCode":0,"resultMsg":"成功","resultData":{"msg":"调用时间范围查询分时异常：Name is null","fail":true}}`
	c := newHistoryMock(t, body, nil)
	if _, err := c.DailyPrices(context.Background(), testCookie, "y", "buy"); err == nil {
		t.Fatal("空数据应报错，不能返回空序列让 App 画空白图")
	} else if !strings.Contains(err.Error(), "Name is null") {
		t.Fatalf("错误信息应带上上游 msg，实际 %v", err)
	}
}

func TestDailyPricesFallsBackToMonth(t *testing.T) {
	period := "m"
	c := newHistoryMock(t, `{"success":true,"resultCode":0,"resultData":{"datas":[{"price":"1.0","time":`+bjDayMs(2026, 12, 1)+`}]}}`, &period)
	if _, err := c.DailyPrices(context.Background(), testCookie, "bogus", "buy"); err != nil {
		t.Fatalf("非法周期应回落 m 并成功：%v", err)
	}
	// 周期表覆盖范围是硬约束：五个取值都要在表里
	for _, p := range []string{"w", "m", "q", "h", "y"} {
		if DailyPeriod(p) != p {
			t.Errorf("周期 %s 被错误归一化", p)
		}
	}
}
