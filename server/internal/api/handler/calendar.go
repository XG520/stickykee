package handler

import (
	"encoding/json"
	"net/http"
	"sort"
	"strings"
	"time"

	"stickykee/server/internal/ha"
)

// Calendar 代理 Home Assistant 日历事件：客户端只访问本服务端，
// 由服务端使用当前账号已配置的 HA 个人 token 读取日历列表与事件。
// 该链路只读，不回写 HA 日历；本地日程仍由 /prefs 的 schedules 键保存。
type Calendar struct {
	manager *ha.Manager
}

// NewCalendar 构造日历 handler。
func NewCalendar(manager *ha.Manager) *Calendar {
	return &Calendar{manager: manager}
}

type calendarEntry struct {
	EntityID string `json:"entity_id"`
	Name     string `json:"name"`
}

type calendarEventOut struct {
	ID          string `json:"id"`
	CalendarID  string `json:"calendar_id"`
	Calendar    string `json:"calendar"`
	Title       string `json:"title"`
	Description string `json:"description"`
	Location    string `json:"location"`
	Start       string `json:"start"`
	End         string `json:"end"`
	AllDay      bool   `json:"all_day"`
	StartDate   string `json:"start_date"`
	StartTime   string `json:"start_time"`
	EndDate     string `json:"end_date"`
	EndTime     string `json:"end_time"`
	Source      string `json:"source"`
}

// List GET /instances/{id}/calendars
func (h *Calendar) List(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	rst, err := h.manager.Rest(r.Context(), id)
	if err != nil {
		haErr(w, err)
		return
	}
	calendars, err := rst.GetCalendars(r.Context())
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	out := make([]calendarEntry, 0, len(calendars))
	for _, c := range calendars {
		entityID := strings.TrimSpace(firstString(c["entity_id"], c["id"]))
		if entityID == "" {
			continue
		}
		out = append(out, calendarEntry{
			EntityID: entityID,
			Name:     firstString(c["name"], c["friendly_name"], entityID),
		})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, out, active)
}

// Events GET /instances/{id}/calendar/events?start=&end=&entity=
// 不传 entity 时聚合该实例所有日历实体；单个失败的日历跳过，不阻断其他日历。
func (h *Calendar) Events(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	rst, err := h.manager.Rest(r.Context(), id)
	if err != nil {
		haErr(w, err)
		return
	}
	start := parseTime(r.URL.Query().Get("start"))
	if start.IsZero() {
		start = time.Now().Add(-7 * 24 * time.Hour)
	}
	end := parseTime(r.URL.Query().Get("end"))
	if end.IsZero() {
		end = time.Now().Add(60 * 24 * time.Hour)
	}
	if end.Before(start) {
		end = start.Add(60 * 24 * time.Hour)
	}

	calendars, err := rst.GetCalendars(r.Context())
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	wantEntity := strings.TrimSpace(r.URL.Query().Get("entity"))
	events := make([]calendarEventOut, 0)
	seen := make(map[string]struct{})

	for _, c := range calendars {
		entityID := strings.TrimSpace(firstString(c["entity_id"], c["id"]))
		if entityID == "" || !strings.HasPrefix(entityID, "calendar.") {
			continue
		}
		if wantEntity != "" && entityID != wantEntity {
			continue
		}
		calName := firstString(c["name"], c["friendly_name"], entityID)
		list, err := rst.GetCalendarEvents(r.Context(), entityID, start, end)
		if err != nil || len(list) == 0 {
			continue
		}
		for _, ev := range list {
			item := normalizeCalendarEvent(entityID, calName, ev)
			if item.Title == "" || item.StartDate == "" {
				continue
			}
			key := item.CalendarID + "|" + item.ID + "|" + item.Start + "|" + item.Title
			if _, dup := seen[key]; dup {
				continue
			}
			seen[key] = struct{}{}
			events = append(events, item)
		}
	}
	sort.Slice(events, func(i, j int) bool {
		if events[i].Start != events[j].Start {
			return events[i].Start < events[j].Start
		}
		return events[i].Title < events[j].Title
	})
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, events, active)
}

func (h *Calendar) rest(w http.ResponseWriter, r *http.Request) (int64, bool) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 404, "not_found", "instance not found")
		return 0, false
	}
	if _, err := h.manager.Rest(r.Context(), id); err != nil {
		haErr(w, err)
		return 0, false
	}
	return id, true
}

func normalizeCalendarEvent(entityID, calendarName string, ev map[string]any) calendarEventOut {
	start, startAllDay := parseCalendarTime(ev["start"])
	end, _ := parseCalendarTime(ev["end"])
	if start == "" {
		return calendarEventOut{}
	}
	title := strings.TrimSpace(firstString(ev["summary"], ev["title"]))
	if title == "" {
		title = firstString(ev["name"], "日历事件")
	}
	desc := strings.TrimSpace(firstString(ev["description"], ev["description__plain"]))
	location := strings.TrimSpace(firstString(ev["location"]))
	rawID := firstString(ev["uid"], ev["id"], ev["event_id"], entityID+"|"+title+"|"+start)

	startDate, startTime := splitDateTime(start)
	endDate, endTime := splitDateTime(end)
	if endDate == "" {
		endDate = startDate
	}
	allDay := startAllDay && startTime == ""

	return calendarEventOut{
		ID:          rawID,
		CalendarID:  entityID,
		Calendar:    calendarName,
		Title:       title,
		Description: desc,
		Location:    location,
		Start:       start,
		End:         end,
		AllDay:      allDay,
		StartDate:   startDate,
		StartTime:   startTime,
		EndDate:     endDate,
		EndTime:     endTime,
		Source:      "ha",
	}
}

func parseCalendarTime(v any) (string, bool) {
	switch val := v.(type) {
	case string:
		text := strings.TrimSpace(val)
		if text == "" {
			return "", false
		}
		// HA 全天事件常见为 YYYY-MM-DD；带时间为 RFC3339 或 HH:mm。
		if len(text) == 10 {
			return text, true
		}
		if t, err := time.Parse(time.RFC3339, text); err == nil {
			return t.UTC().Format(time.RFC3339), false
		}
		if t, err := time.Parse("2006-01-02T15:04:05", text); err == nil {
			return t.Format(time.RFC3339), false
		}
		return text, false
	case map[string]any:
		if date := strings.TrimSpace(firstString(val["date"])); date != "" {
			return date, true
		}
		if dateTime := strings.TrimSpace(firstString(val["dateTime"])); dateTime != "" {
			return parseCalendarTime(dateTime)
		}
	}
	return "", false
}

func splitDateTime(value string) (string, string) {
	if value == "" {
		return "", ""
	}
	if len(value) >= 10 {
		return value[:10], strings.TrimSpace(value[11:])
	}
	return "", ""
}

func firstString(values ...any) string {
	for _, v := range values {
		switch val := v.(type) {
		case string:
			if s := strings.TrimSpace(val); s != "" {
				return s
			}
		case json.RawMessage:
			var s string
			if json.Unmarshal(val, &s) == nil && strings.TrimSpace(s) != "" {
				return strings.TrimSpace(s)
			}
		}
	}
	return ""
}
