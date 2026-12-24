package handler

// 积存金走势周期与日K口径的回归测试。
//
// 背景：近一月/近半年/近一年/日K 四个周期曾经全部退化成同一份当天分时曲线
// （上游 cfGetPriceTrendChart 忽略日期参数）。修复后的硬约束：
//  1. 除「实时」外，四个周期都必须挂上 historyPrices 的 period；
//  2. 日K 由每日收盘价派生，开=前收，绝不出现开=收=高=低 的一字柱（除首根）；
//  3. 日K 柱数按屏宽截断。

import (
	"testing"

	"stickykee/server/internal/jdfinance"
)

func TestJdTrendRangesBindDailyPeriods(t *testing.T) {
	if spec := jdTrendRanges["realtime"]; spec.Period != "" {
		t.Errorf("实时走当天分时，不应挂 period，实际 %q", spec.Period)
	}
	want := map[string]string{"1m": "m", "6m": "h", "1y": "y", "dayk": "h"}
	for key, period := range want {
		spec, ok := jdTrendRanges[key]
		if !ok {
			t.Fatalf("缺少周期 %s", key)
		}
		if spec.Period != period {
			t.Errorf("周期 %s 应使用 period=%s，实际 %q", key, period, spec.Period)
		}
	}
	if !jdTrendRanges["dayk"].DayK {
		t.Error("dayk 必须是日K口径")
	}
	if jdTrendRanges["dayk"].Bars <= 0 || jdTrendRanges["dayk"].Bars > 200 {
		t.Errorf("日K柱数上限不合理：%d", jdTrendRanges["dayk"].Bars)
	}
}

func TestDailyCloseBarsUsesPrevClose(t *testing.T) {
	const day = int64(86400)
	// 用北京时间自然日零点做点位，避免同日合并把不同天并成一根
	base := int64(1795449600) // 2026-11-24 00:00 CST
	pts := []jdfinance.PricePoint{
		{T: base, Price: 783.37},
		{T: base + day, Price: 778.80},
		{T: base + day, Price: 779.00}, // 同日重复：取最后一笔
		{T: base + 2*day, Price: 781.20},
	}
	bars := dailyCloseBars(pts)
	if len(bars) != 3 {
		t.Fatalf("柱数 = %d，期望 3（同日合并）", len(bars))
	}
	// 首根没有前收，开=收
	if bars[0].Open != 783.37 || bars[0].Close != 783.37 {
		t.Errorf("首根开收应等于收盘价：%+v", bars[0])
	}
	// 第二根：开=首根收，收=当日收盘
	if bars[1].Open != 783.37 || bars[1].Close != 779.00 {
		t.Errorf("第二根开收错误：%+v", bars[1])
	}
	if bars[1].High != 783.37 || bars[1].Low != 779.00 {
		t.Errorf("高低应取开收极值：%+v", bars[1])
	}
	if bars[2].Open != 779.00 || bars[2].Close != 781.20 {
		t.Errorf("第三根应接前收：%+v", bars[2])
	}
	if bars[2].High != 781.20 || bars[2].Low != 779.00 {
		t.Errorf("上涨K线高=收、低=开：%+v", bars[2])
	}
	if bars[0].T >= bars[1].T || bars[1].T >= bars[2].T {
		t.Error("日K必须按时间升序")
	}
}

func TestDailyCloseBarsSkipsBadPrices(t *testing.T) {
	bars := dailyCloseBars([]jdfinance.PricePoint{{T: 100, Price: 0}, {T: 200, Price: -1}})
	if len(bars) != 0 {
		t.Fatalf("无效价格应被丢弃，实际 %+v", bars)
	}
}
