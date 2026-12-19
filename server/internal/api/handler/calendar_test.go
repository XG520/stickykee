package handler

import (
	"fmt"
	"testing"
)

func TestSplitCalendarDisplayConvertsUTCTimeToChinaZone(t *testing.T) {
	date, clock := splitCalendarDisplay("2026-12-19T17:30:00+00:00")
	if date != "2026-12-20" || clock != "01:30" {
		t.Fatalf("unexpected local display: %s %s", date, clock)
	}
}

func TestSplitCalendarDisplayKeepsNaiveAndAllDayValues(t *testing.T) {
	if date, clock := splitCalendarDisplay("2026-12-19T09:30:00"); date != "2026-12-19" || clock != "09:30" {
		t.Fatalf("naive datetime shifted: %s %s", date, clock)
	}
	if date, clock := splitCalendarDisplay("2026-12-19"); date != "2026-12-19" || clock != "" {
		t.Fatalf("all-day date changed: %s %s", date, clock)
	}
}

func TestCalendarEventMatchesDeleteTarget(t *testing.T) {
	item := calendarEventOut{ID: "uid-1", LocalRef: "ref-1"}
	if !calendarEventMatchesTarget(item, "uid-1", "") {
		t.Fatal("UID 匹配失败")
	}
	if !calendarEventMatchesTarget(item, "", "ref-1") {
		t.Fatal("本地引用匹配失败")
	}
	if calendarEventMatchesTarget(item, "uid-2", "ref-2") {
		t.Fatal("不应匹配旧 UID 或错误引用")
	}
}

func TestCalendarMissingDeleteErrorIsIdempotent(t *testing.T) {
	missing := fmt.Errorf("ha ws failed: event not found")
	if !isCalendarMissingError(missing) {
		t.Fatal("HA 已不存在事件应按幂等成功处理")
	}
	real := fmt.Errorf("ha ws failed: An error occurred while deleting the event")
	if isCalendarMissingError(real) {
		t.Fatal("普通删除失败不应被误判为已删除")
	}
}

func TestExtractStickyEventRef(t *testing.T) {
	desc := "备注\n[stickykee:sched:abc_123-XYZ]"
	if got := extractStickyEventRef(desc); got != "abc_123-XYZ" {
		t.Fatalf("unexpected ref: %q", got)
	}
}

func TestClassifyCalendarKeepsBirthdayBeforeLunarAlmanac(t *testing.T) {
	cases := []struct {
		id   string
		name string
		want string
	}{
		{"calendar.tianyuan_nong_li_birthday_reminder", "TianYuan 农历 生日提醒", calendarCategoryBirthday},
		{"calendar.tianyuan_nong_li_tianyuan_calendar", "TianYuan 农历 天元历法", calendarCategoryAlmanac},
		{"calendar.zhong_guo", "中国", calendarCategoryHoliday},
		{"calendar.zhong_guo_ri_li", "中国日历", calendarCategoryUser},
		{"calendar.personal", "个人日历", calendarCategoryUser},
	}
	for _, tc := range cases {
		if got := classifyCalendar(tc.id, tc.name); got != tc.want {
			t.Fatalf("%s/%s => %s, want %s", tc.id, tc.name, got, tc.want)
		}
	}

	if got := classifyCalendarWithFeatures(
		"calendar.zhong_guo_ri_li",
		"中国日历",
		calendarFeatureCreate|calendarFeatureDelete|calendarFeatureUpdate,
	); got != calendarCategoryUser {
		t.Fatalf("writable holiday-looking calendar => %s, want %s", got, calendarCategoryUser)
	}
}
