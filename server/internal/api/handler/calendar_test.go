package handler

import "testing"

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
