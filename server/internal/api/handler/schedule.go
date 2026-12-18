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
	ID    string `json:"id"`
	Date  string `json:"date"`
	Start string `json:"start"`
	End   string `json:"end"`
	Title string `json:"title"`
	Note  string `json:"note"`
	Kind  string `json:"kind"`
}

type scheduleKind string

const (
	scheduleKindWork  scheduleKind = "work"
	scheduleKindOff   scheduleKind = "off"
	scheduleKindOther scheduleKind = "other"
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

// todaySchedules 返回北京时间当天匹配的日程；原始偏好为空或未配置日程时返回空切片。
func todaySchedules(raw string, now time.Time) []scheduleItem {
	day := now.In(time.FixedZone("CST", 8*60*60)).Format("2006-01-02")
	out := make([]scheduleItem, 0)
	for _, item := range readSchedules(raw) {
		if item.Date == day {
			out = append(out, item)
		}
	}
	return out
}

func normalizeScheduleKind(raw string) scheduleKind {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "work", "工作", "上班", "工作日", "出差":
		return scheduleKindWork
	case "off", "休假", "休息", "请假", "调休":
		return scheduleKindOff
	default:
		return scheduleKindOther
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
		out = append(out, map[string]string{
			"时间": when,
			"标题": item.Title,
			"备注": item.Note,
			"类型": string(normalizeScheduleKind(item.Kind)),
		})
	}
	return out
}
