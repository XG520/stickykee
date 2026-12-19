package handler

import (
	"context"
	"encoding/json"
	"net/http/httptest"
	"testing"
	"time"
)

var cst8 = time.FixedZone("CST", 8*60*60)

// 虚拟传感器取值：周六判休假、周一判工作，倒计时按官方年历给天数。
func TestVirtualSensorValues(t *testing.T) {
	sat := time.Date(2026, 12, 12, 10, 0, 0, 0, cst8)
	vals := virtualSensorValues(context.Background(), nil, "", sat)

	h, ok := vals["holiday"]
	if !ok {
		t.Fatal("缺少 holiday 虚拟传感器")
	}
	if h.State != "休假" {
		t.Fatalf("周六应为休假，实际 %v", h.State)
	}
	if got := h.Attributes["类型"]; got != "周末" {
		t.Fatalf("类型应为周末，实际 %v", got)
	}
	if got := h.Attributes["星期"]; got != "星期六" {
		t.Fatalf("星期应为星期六，实际 %v", got)
	}

	next := vals["holiday_next"]
	if next.State != 20 {
		t.Fatalf("距 2027 元旦应为 20 天，实际 %v", next.State)
	}
	if got := next.Attributes["节日"]; got != "元旦" {
		t.Fatalf("下个节假日应为元旦，实际 %v", got)
	}

	mon := time.Date(2026, 12, 14, 9, 0, 0, 0, cst8)
	if got := virtualSensorValues(context.Background(), nil, "", mon)["holiday"].State; got != "工作" {
		t.Fatalf("周一应为工作，实际 %v", got)
	}

	// 调休补班的周日必须判上班，且带出调换的节日
	makeup := time.Date(2026, 12, 20, 9, 0, 0, 0, cst8) // 周日，普通周末
	if got := virtualSensorValues(context.Background(), nil, "", makeup)["holiday"].State; got != "休假" {
		t.Fatalf("普通周日应为休假，实际 %v", got)
	}
	makeupDay := time.Date(2026, 10, 10, 9, 0, 0, 0, cst8) // 周六调休上班（国庆）
	v := virtualSensorValues(context.Background(), nil, "", makeupDay)["holiday"]
	if v.State != "工作" || v.Attributes["类型"] != "调休上班" || v.Attributes["节日"] != "国庆节" {
		t.Fatalf("调休上班判定错误: %+v", v)
	}
}

// 只注入已启用的虚拟传感器；设备自报同名 key 时以设备值为准。
func TestInjectVirtualSensors(t *testing.T) {
	now := time.Date(2026, 12, 12, 10, 0, 0, 0, cst8)

	// 未启用：不注入
	body := sensorReport{}
	injectVirtualSensors(context.Background(), nil, "", &body, map[string]bool{"battery_level": true}, now)
	if _, ok := body.Sensors["holiday"]; ok {
		t.Fatal("未启用时不应注入 holiday")
	}

	// 启用：注入
	body = sensorReport{}
	injectVirtualSensors(context.Background(), nil, "", &body, map[string]bool{"holiday": true, "holiday_next": true}, now)
	if body.Sensors["holiday"].State != "休假" || body.Sensors["holiday_next"].State != 20 {
		t.Fatalf("注入结果错误: %+v", body.Sensors)
	}

	// 设备自报优先
	body = sensorReport{Sensors: map[string]sensorValue{"holiday": {State: "设备值"}}}
	injectVirtualSensors(context.Background(), nil, "", &body, map[string]bool{"holiday": true}, now)
	if body.Sensors["holiday"].State != "设备值" {
		t.Fatalf("设备值应优先，实际 %v", body.Sensors["holiday"].State)
	}
}

// 日程解析与状态映射：工作/休假映射为既有节假日状态，其他日程用标题作为状态。
func TestScheduleParsingAndState(t *testing.T) {
	raw := `[
		{"id":"1","date":"2026-12-14","start":"09:00","title":"项目评审","kind":"work","note":"评审方案"},
		{"id":"2","date":"2026-12-14","start":"14:00","title":"朋友聚会","kind":"其他"},
		{"id":"3","date":"2025-10-01","title":"结婚纪念日","kind":"anniversary","repeat":"yearly"},
		{"id":"4","date":"2026-02-30","title":"无效日期"},
		{"date":"2026-12-16"}
	]`
	items := readSchedules(raw)
	if len(items) != 3 {
		t.Fatalf("应保留三条有效日程，实际 %d", len(items))
	}
	work := findSchedule(items, "项目评审")
	if work.Title != "项目评审" || scheduleState(work) != "工作" {
		t.Fatalf("工作日程映射错误: %+v", work)
	}
	other := findSchedule(items, "朋友聚会")
	if other.Title != "朋友聚会" || scheduleState(other) != "朋友聚会" {
		t.Fatalf("其他日程状态映射错误: %+v", other)
	}
	anniversary := findSchedule(items, "结婚纪念日")
	if anniversary.Title != "结婚纪念日" || anniversary.Kind != "anniversary" || anniversary.Repeat != "yearly" {
		t.Fatalf("纪念日重复日程解析错误: %+v", anniversary)
	}
	if scheduleState(anniversary) != "结婚纪念日" {
		t.Fatalf("纪念日状态应使用标题: %+v", anniversary)
	}

	off := scheduleItem{Title: "年假", Kind: "休假"}
	if scheduleState(off) != "休假" {
		t.Fatalf("休假日程状态错误: %+v", off)
	}
}

// 当天日程按北京时间过滤；非法 JSON 不污染节假日兜底。
func TestTodaySchedulesFilter(t *testing.T) {
	now := time.Date(2026, 12, 14, 23, 0, 0, 0, cst8)
	raw := `[
		{"date":"2026-12-14","start":"09:00","title":"项目评审","kind":"work"},
		{"date":"2025-12-14","title":"结婚纪念日","kind":"anniversary","repeat":"yearly"},
		{"date":"2025-12-14","title":"过往单次日程","kind":"other"},
		{"date":"2026-12-14","title":"中国日历节假日","source":"ha","category":"holiday"},
		{"date":"2026-12-15","start":"10:00","title":"明天会议","kind":"other"}
	]`
	out := todaySchedules(raw, now)
	if len(out) != 2 || findSchedule(out, "项目评审").Title != "项目评审" || findSchedule(out, "结婚纪念日").Title != "结婚纪念日" {
		t.Fatalf("当天/周年日程过滤错误: %+v", out)
	}
	if findSchedule(out, "中国日历节假日").Title != "" {
		t.Fatalf("HA 订阅日历事件不应进入用户日程: %+v", out)
	}
	if len(todaySchedules("not-json", now)) != 0 {
		t.Fatal("非法日程 JSON 应按空列表处理")
	}
}

// 特殊日子属性需带类型名称与周年重复信息，供 HA 日程属性展示。
func TestScheduleAttributeSpecialDay(t *testing.T) {
	items := readSchedules(`[
		{"date":"2025-10-01","title":"结婚纪念日","kind":"anniversary","repeat":"yearly","note":"两周年"}
	]`)
	if len(items) != 1 {
		t.Fatalf("纪念日日程解析错误: %+v", items)
	}
	attrs := scheduleAttributeList(items)
	if attrs[0]["类型名称"] != "纪念日" || attrs[0]["重复"] != "每年" || attrs[0]["日期"] != "2025-10-01" {
		t.Fatalf("纪念日属性错误: %+v", attrs[0])
	}
}

func findSchedule(items []scheduleItem, title string) scheduleItem {
	for _, item := range items {
		if item.Title == title {
			return item
		}
	}
	return scheduleItem{}
}

// 定义接口要能带出 virtual 标记，前端据此免硬件能力置灰。
func TestDefinitionsExposeVirtual(t *testing.T) {
	rec := httptest.NewRecorder()
	(&Sensors{}).Definitions(rec, httptest.NewRequest("GET", "/sensors/definitions", nil))
	if rec.Code != 200 {
		t.Fatalf("状态码 %d", rec.Code)
	}
	var env struct {
		Data []map[string]any `json:"data"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	list := env.Data
	found := 0
	for _, d := range list {
		if d["key"] == "holiday" || d["key"] == "holiday_next" {
			found++
			if d["virtual"] != true {
				t.Fatalf("%v 缺少 virtual 标记: %+v", d["key"], d)
			}
			if d["label"] == "" || d["desc"] == "" {
				t.Fatalf("%v 缺少 label/desc: %+v", d["key"], d)
			}
		}
	}
	if found != 2 {
		t.Fatalf("未找到两个节假日传感器，实际 %d", found)
	}
}
