package calendar

import (
	"testing"
	"time"
)

func mustDate(t *testing.T, s string) time.Time {
	t.Helper()
	d, err := time.ParseInLocation("2006-01-02", s, cst)
	if err != nil {
		t.Fatalf("bad date %s: %v", s, err)
	}
	return d
}

// 2026 年官方安排逐条核对（国办发明电〔2025〕7号）。
func TestLookup2026(t *testing.T) {
	cases := []struct {
		date    string
		holiday bool
		kind    string
		name    string
	}{
		{"2026-01-01", true, KindHoliday, "元旦"},
		{"2026-01-03", true, KindHoliday, "元旦"},
		{"2026-01-04", false, KindMakeup, "元旦"}, // 周日补班
		{"2026-01-05", false, KindWorkday, ""},  // 周一
		{"2026-02-14", false, KindMakeup, "春节"}, // 周六补班
		{"2026-02-15", true, KindHoliday, "春节"},
		{"2026-02-23", true, KindHoliday, "春节"},
		{"2026-02-24", false, KindWorkday, ""},
		{"2026-02-28", false, KindMakeup, "春节"},
		{"2026-04-04", true, KindHoliday, "清明节"},
		{"2026-04-07", false, KindWorkday, ""},
		{"2026-05-05", true, KindHoliday, "劳动节"},
		{"2026-05-09", false, KindMakeup, "劳动节"},
		{"2026-06-19", true, KindHoliday, "端午节"},
		{"2026-09-20", false, KindMakeup, "国庆节"},
		{"2026-09-25", true, KindHoliday, "中秋节"},
		{"2026-10-01", true, KindHoliday, "国庆节"},
		{"2026-10-10", false, KindMakeup, "国庆节"},
		{"2026-12-12", true, KindWeekend, ""}, // 周六
		{"2026-12-14", false, KindWorkday, ""},
	}
	for _, c := range cases {
		got := Lookup(mustDate(t, c.date))
		if got.Holiday != c.holiday || got.Kind != c.kind || got.Name != c.name {
			t.Errorf("%s: 得到 %+v 与预期 (%v,%s,%q) 不符", c.date, got, c.holiday, c.kind, c.name)
		}
		if !got.Covered {
			t.Errorf("%s: 2026 应为已覆盖年份", c.date)
		}
	}
}

// 2027 年官方安排（国办发明电〔2026〕10号）。
func TestLookup2027(t *testing.T) {
	cases := []struct {
		date    string
		holiday bool
		kind    string
		name    string
	}{
		{"2027-01-01", true, KindHoliday, "元旦"},
		{"2027-01-04", false, KindWorkday, ""}, // 元旦未调休，周一正常上班
		{"2027-01-31", false, KindMakeup, "春节"},
		{"2027-02-05", true, KindHoliday, "春节"},
		{"2027-02-13", true, KindHoliday, "春节"},
		{"2027-02-14", false, KindMakeup, "春节"},
		{"2027-04-03", true, KindHoliday, "清明节"},
		{"2027-05-08", false, KindMakeup, "劳动节"},
		{"2027-06-09", true, KindHoliday, "端午节"},
		{"2027-06-10", false, KindWorkday, ""},
		{"2027-09-15", true, KindHoliday, "中秋节"},
		{"2027-09-26", false, KindMakeup, "国庆节"},
		{"2027-10-09", false, KindMakeup, "国庆节"},
	}
	for _, c := range cases {
		got := Lookup(mustDate(t, c.date))
		if got.Holiday != c.holiday || got.Kind != c.kind || got.Name != c.name {
			t.Errorf("%s: 得到 %+v 与预期 (%v,%s,%q) 不符", c.date, got, c.holiday, c.kind, c.name)
		}
	}
}

// 跨年、假期天数与倒计时：2026-12-12 是周六，下个官方假期应为 2027 元旦（20 天后）。
func TestNextHolidayCountdown(t *testing.T) {
	got := Lookup(mustDate(t, "2026-12-12"))
	if got.NextName != "元旦" || got.NextDate != "2027-01-01" || got.NextInDays != 20 {
		t.Fatalf("倒计时错误: %+v", got)
	}
	if got.Weekday != "星期六" {
		t.Fatalf("星期错误: %s", got.Weekday)
	}

	// 假期第几天 / 共几天：春节 2026-02-15 起 9 天
	mid := Lookup(mustDate(t, "2026-02-17"))
	if mid.DayNo != 3 || mid.DayCount != 9 {
		t.Fatalf("假期天数错误: %+v", mid)
	}
	// 单日假期
	single := Lookup(mustDate(t, "2027-06-09"))
	if single.DayNo != 1 || single.DayCount != 1 {
		t.Fatalf("单日假期错误: %+v", single)
	}
}

// 未录入年份退回周末规则，且 Covered=false 便于上层提示。
func TestFallbackYear(t *testing.T) {
	got := Lookup(mustDate(t, "2030-03-06")) // 周三
	if got.Covered || got.Holiday || got.Kind != KindWorkday {
		t.Fatalf("未覆盖年份判定错误: %+v", got)
	}
	sat := Lookup(mustDate(t, "2030-03-09"))
	if sat.Covered || !sat.Holiday || sat.Kind != KindWeekend {
		t.Fatalf("未覆盖年份周末判定错误: %+v", sat)
	}
}

// 时区：UTC 时间戳换算到北京时间后按北京时间判日。
func TestLookupUsesBeijingDate(t *testing.T) {
	// 2026-02-14T16:30Z = 北京时间 2026-02-15 00:30 → 应判为春节假期第 1 天
	utc := time.Date(2026, 2, 14, 16, 30, 0, 0, time.UTC)
	got := Lookup(utc)
	if !got.Holiday || got.Date != "2026-02-15" || got.DayNo != 1 {
		t.Fatalf("时区换算错误: %+v", got)
	}
}
