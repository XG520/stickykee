package handler

import (
	"encoding/json"
	"sort"
	"strings"
	"time"
	"unicode/utf8"
)

const schedulePrefKey = "schedules"

// scheduleItem 为用户在偏好配置里保存的单条日程。
// 存储值为 JSON 数组（/prefs 通道只收字符串）；字段缺失或格式异常时整条忽略，不影响节假日传感器兜底。
type scheduleItem struct {
	ID     string `json:"id"`
	Date   string `json:"date"`
	Start  string `json:"start"`
	End    string `json:"end"`
	Title  string `json:"title"`
	Note   string `json:"note"`
	Kind   string `json:"kind"`
	Repeat string `json:"repeat"`
	Source string `json:"source"`
}

type scheduleKind string

const (
	scheduleKindWork        scheduleKind = "work"
	scheduleKindOff         scheduleKind = "off"
	scheduleKindAnniversary scheduleKind = "anniversary"
	scheduleKindBirthday    scheduleKind = "birthday"
	scheduleKindFestival    scheduleKind = "festival"
	scheduleKindSpecial     scheduleKind = "special"
	scheduleKindOther       scheduleKind = "other"
)

// readSchedules 从用户偏好读取日程列表；非法 JSON 返回空列表，保证旧传感器链路不受影响。
func readSchedules(raw string) []scheduleItem {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil
	}
	var list []scheduleItem
	if err := json.Unmarshal([]byte(raw), &list); err != nil {
		return nil
	}
	out := make([]scheduleItem, 0, len(list))
	for _, item := range list {
		// HA 订阅日历事件不是用户日程；即使旧版本曾写入 schedules，也不参与节假日传感器覆盖。
		if strings.EqualFold(strings.TrimSpace(item.Source), "ha") {
			continue
		}
		item.Date = strings.TrimSpace(item.Date)
		item.Title = strings.TrimSpace(item.Title)
		if item.Date == "" || item.Title == "" {
			continue
		}
		if _, err := time.Parse("2006-01-02", item.Date); err != nil {
			continue
		}
		item.ID = cleanScheduleText(item.ID, 40)
		item.Start = normalizeScheduleTime(item.Start)
		item.End = normalizeScheduleTime(item.End)
		item.Note = cleanScheduleText(item.Note, 120)
		item.Title = cleanScheduleText(item.Title, 80)
		item.Kind = string(normalizeScheduleKind(item.Kind))
		item.Repeat = normalizeScheduleRepeat(item.Repeat)
		out = append(out, item)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Start != out[j].Start {
			return out[i].Start < out[j].Start
		}
		return out[i].Title < out[j].Title
	})
	return out
}

// todaySchedules 返回北京时间当天匹配的日程；周年重复项按月日匹配。原始偏好为空或未配置日程时返回空切片。
func todaySchedules(raw string, now time.Time) []scheduleItem {
	day := now.In(time.FixedZone("CST", 8*60*60)).Format("2006-01-02")
	out := make([]scheduleItem, 0)
	for _, item := range readSchedules(raw) {
		if item.matchesDay(day) {
			out = append(out, item)
		}
	}
	return out
}

func (it scheduleItem) matchesDay(day string) bool {
	if it.Date == day {
		return true
	}
	return it.Repeat == "yearly" && len(it.Date) >= 10 && len(day) >= 10 && it.Date[5:] == day[5:]
}

func normalizeScheduleKind(raw string) scheduleKind {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "work", "工作", "上班", "工作日", "出差":
		return scheduleKindWork
	case "off", "休假", "休息", "请假", "调休":
		return scheduleKindOff
	case "anniversary", "纪念日", "周年", "结婚纪念日":
		return scheduleKindAnniversary
	case "birthday", "生日", "诞辰":
		return scheduleKindBirthday
	case "festival", "节日", "假日":
		return scheduleKindFestival
	case "special", "特殊", "特殊日子":
		return scheduleKindSpecial
	default:
		return scheduleKindOther
	}
}

func normalizeScheduleRepeat(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "yearly", "annual", "每年", "年", "周年":
		return "yearly"
	default:
		return "once"
	}
}

func normalizeScheduleTime(raw string) string {
	v := strings.TrimSpace(raw)
	if v == "" {
		return ""
	}
	if _, err := time.Parse("15:04", v); err != nil {
		return ""
	}
	return v
}

func cleanScheduleText(raw string, max int) string {
	raw = strings.TrimSpace(strings.Map(func(r rune) rune {
		if r < 32 && r != '\t' && r != '\n' && r != '\r' {
			return -1
		}
		return r
	}, raw))
	if utf8.RuneCountInString(raw) <= max {
		return raw
	}
	runes := []rune(raw)
	return string(runes[:max])
}

// scheduleKindText 给出日程类型的中文展示名。
func scheduleKindText(kind string) string {
	switch normalizeScheduleKind(kind) {
	case scheduleKindWork:
		return "工作"
	case scheduleKindOff:
		return "休假"
	case scheduleKindAnniversary:
		return "纪念日"
	case scheduleKindBirthday:
		return "生日"
	case scheduleKindFestival:
		return "节日"
	case scheduleKindSpecial:
		return "特殊"
	default:
		return "其他"
	}
}

func scheduleRepeatText(repeat string) string {
	if normalizeScheduleRepeat(repeat) == "yearly" {
		return "每年"
	}
	return "一次"
}

// scheduleState 按日程类型给出传感器主状态：工作/休假优先；其他日程用标题作为状态。
func scheduleState(item scheduleItem) string {
	switch normalizeScheduleKind(item.Kind) {
	case scheduleKindWork:
		return "工作"
	case scheduleKindOff:
		return "休假"
	default:
		return item.Title
	}
}

// scheduleAttributeList 转换为 HA 安全可读的属性数组。
func scheduleAttributeList(items []scheduleItem) []map[string]string {
	out := make([]map[string]string, 0, len(items))
	for _, item := range items {
		when := strings.TrimSpace(item.Start)
		if item.End != "" {
			when = strings.TrimSpace(when + "-" + item.End)
		}
		repeatText := "一次"
		if item.Repeat == "yearly" {
			repeatText = "每年"
		}
		out = append(out, map[string]string{
			"时间":   when,
			"标题":   item.Title,
			"备注":   item.Note,
			"类型":   string(normalizeScheduleKind(item.Kind)),
			"类型名称": scheduleKindText(item.Kind),
			"重复":   repeatText,
			"日期":   item.Date,
		})
	}
	return out
}
