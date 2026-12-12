package handler

import (
	"encoding/json"
	"net/http/httptest"
	"testing"
	"time"
)

var cst8 = time.FixedZone("CST", 8*60*60)

// 虚拟传感器取值：周六判休假、周一判工作，倒计时按官方年历给天数。
func TestVirtualSensorValues(t *testing.T) {
	sat := time.Date(2026, 12, 12, 10, 0, 0, 0, cst8)
	vals := virtualSensorValues(sat)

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
	if got := virtualSensorValues(mon)["holiday"].State; got != "工作" {
		t.Fatalf("周一应为工作，实际 %v", got)
	}

	// 调休补班的周日必须判上班，且带出调换的节日
	makeup := time.Date(2026, 12, 20, 9, 0, 0, 0, cst8) // 周日，普通周末
	if got := virtualSensorValues(makeup)["holiday"].State; got != "休假" {
		t.Fatalf("普通周日应为休假，实际 %v", got)
	}
	makeupDay := time.Date(2026, 10, 10, 9, 0, 0, 0, cst8) // 周六调休上班（国庆）
	v := virtualSensorValues(makeupDay)["holiday"]
	if v.State != "工作" || v.Attributes["类型"] != "调休上班" || v.Attributes["节日"] != "国庆节" {
		t.Fatalf("调休上班判定错误: %+v", v)
	}
}

// 只注入已启用的虚拟传感器；设备自报同名 key 时以设备值为准。
func TestInjectVirtualSensors(t *testing.T) {
	now := time.Date(2026, 12, 12, 10, 0, 0, 0, cst8)

	// 未启用：不注入
	body := sensorReport{}
	injectVirtualSensors(&body, map[string]bool{"battery_level": true}, now)
	if _, ok := body.Sensors["holiday"]; ok {
		t.Fatal("未启用时不应注入 holiday")
	}

	// 启用：注入
	body = sensorReport{}
	injectVirtualSensors(&body, map[string]bool{"holiday": true, "holiday_next": true}, now)
	if body.Sensors["holiday"].State != "休假" || body.Sensors["holiday_next"].State != 20 {
		t.Fatalf("注入结果错误: %+v", body.Sensors)
	}

	// 设备自报优先
	body = sensorReport{Sensors: map[string]sensorValue{"holiday": {State: "设备值"}}}
	injectVirtualSensors(&body, map[string]bool{"holiday": true}, now)
	if body.Sensors["holiday"].State != "设备值" {
		t.Fatalf("设备值应优先，实际 %v", body.Sensors["holiday"].State)
	}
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
