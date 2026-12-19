package handler

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"sort"
	"strings"
	"time"

	"stickykee/server/internal/ha"
	"stickykee/server/internal/ha/client"
)

// Calendar 代理 Home Assistant 日历事件：客户端只访问本服务端，
// 由服务端使用当前账号已配置的 HA 个人 token 读取、创建和删除日历事件。
// 本地日程仍由 /prefs 的 schedules 键保存，HA 事件通过描述中的稳定引用去重。
type Calendar struct {
	manager *ha.Manager
}

var (
	errNoCalendar       = errors.New("HA 中没有可用的日历实体")
	errCalendarNotFound = errors.New("指定的日历实体不存在")
)

// NewCalendar 构造日历 handler。
func NewCalendar(manager *ha.Manager) *Calendar {
	return &Calendar{manager: manager}
}

type calendarEntry struct {
	EntityID  string `json:"entity_id"`
	Name      string `json:"name"`
	Category  string `json:"category"`
	CanCreate bool   `json:"can_create"`
	CanDelete bool   `json:"can_delete"`
	CanUpdate bool   `json:"can_update"`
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
	LocalRef    string `json:"local_ref"`
	Category    string `json:"category"`
	CanDelete   bool   `json:"can_delete"`
	Source      string `json:"source"`
}

type calendarEventInput struct {
	CalendarID  string `json:"calendar_id"`
	ClientRef   string `json:"client_ref"`
	Title       string `json:"title"`
	Description string `json:"description"`
	Location    string `json:"location"`
	StartDate   string `json:"start_date"`
	StartTime   string `json:"start_time"`
	EndDate     string `json:"end_date"`
	EndTime     string `json:"end_time"`
	AllDay      bool   `json:"all_day"`
}

var (
	stickyEventRefRe = regexp.MustCompile(`\[stickykee:sched:([A-Za-z0-9_-]+)\]`)
	calendarLocation = time.FixedZone("Asia/Shanghai", 8*60*60)
)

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
	features := calendarSupportedFeatures(r.Context(), rst)
	out := make([]calendarEntry, 0, len(calendars))
	for _, c := range calendars {
		entityID := strings.TrimSpace(firstString(c["entity_id"], c["id"]))
		if entityID == "" {
			continue
		}
		name := firstString(c["name"], c["friendly_name"], entityID)
		feature := features[entityID]
		out = append(out, calendarEntry{
			EntityID:  entityID,
			Name:      name,
			Category:  classifyCalendarWithFeatures(entityID, name, feature),
			CanCreate: feature&calendarFeatureCreate == calendarFeatureCreate,
			CanDelete: feature&calendarFeatureDelete == calendarFeatureDelete,
			CanUpdate: feature&calendarFeatureUpdate == calendarFeatureUpdate,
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
	start, end := calendarRange(r.URL.Query().Get("start"), r.URL.Query().Get("end"))

	calendars, err := rst.GetCalendars(r.Context())
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	wantEntity := strings.TrimSpace(r.URL.Query().Get("entity"))
	features := calendarSupportedFeatures(r.Context(), rst)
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
			item.Category = classifyCalendarWithFeatures(entityID, calName, features[entityID])
			item.CanDelete = features[entityID]&calendarFeatureDelete == calendarFeatureDelete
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

// Create POST /instances/{id}/calendar/events
// 使用 HA 官方 calendar.create_event 动作；创建后回查事件 UID，供后续删除/更新使用。
func (h *Calendar) Create(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	rst, err := h.manager.Rest(r.Context(), id)
	if err != nil {
		haErr(w, err)
		return
	}

	var in calendarEventInput
	if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
		WriteErr(w, 400, "bad_request", "请求体不是有效的 JSON")
		return
	}
	in.Title = strings.TrimSpace(in.Title)
	in.StartDate = strings.TrimSpace(in.StartDate)
	in.StartTime = strings.TrimSpace(in.StartTime)
	in.EndDate = strings.TrimSpace(in.EndDate)
	in.EndTime = strings.TrimSpace(in.EndTime)
	in.ClientRef = strings.TrimSpace(in.ClientRef)
	if in.Title == "" || !isDateOnly(in.StartDate) {
		WriteErr(w, 400, "invalid_event", "标题和有效开始日期必填")
		return
	}
	if in.ClientRef == "" {
		in.ClientRef = "sched-" + time.Now().Format("20060102150405")
	}

	calendarID, calName, err := h.resolveWritableCalendar(r, rst, in.CalendarID)
	if err != nil {
		WriteErr(w, 400, "no_writable_calendar", err.Error())
		return
	}

	description := strings.TrimSpace(in.Description)
	marker := "[stickykee:sched:" + in.ClientRef + "]"
	if !strings.Contains(description, marker) {
		if description != "" {
			description += "\n" + marker
		} else {
			description = marker
		}
	}

	data := map[string]any{
		"summary":     in.Title,
		"description": description,
	}
	if loc := strings.TrimSpace(in.Location); loc != "" {
		data["location"] = loc
	}

	allDay := in.AllDay || in.StartTime == ""
	if allDay {
		data["start_date"] = in.StartDate
		endDate := in.EndDate
		if !isDateOnly(endDate) || endDate <= in.StartDate {
			endDate = addDate(in.StartDate, 1)
		}
		data["end_date"] = endDate
	} else {
		startDT, err := combineLocalDateTime(in.StartDate, in.StartTime)
		if err != nil {
			WriteErr(w, 400, "invalid_event", "开始时间格式应为 HH:mm")
			return
		}
		endDate := in.EndDate
		if !isDateOnly(endDate) {
			endDate = in.StartDate
		}
		endTime := in.EndTime
		if !isHHMM(endTime) {
			endTime = ""
		}
		var endDT string
		if endTime != "" {
			endDT, err = combineLocalDateTime(endDate, endTime)
			if err != nil || endDT <= startDT {
				endDT = addLocalDuration(startDT, time.Hour)
			}
		} else {
			endDT = addLocalDuration(startDT, time.Hour)
		}
		data["start_date_time"] = startDT
		data["end_date_time"] = endDT
	}

	if err := rst.CallService(r.Context(), "calendar", "create_event", calendarID, data); err != nil {
		WriteErr(w, 502, "ha_create_failed", err.Error())
		return
	}

	// HA 个别日历集成写入后有短暂同步延迟，回查最多 3 次。
	dayStart, _ := time.ParseInLocation("2006-01-02", in.StartDate, calendarLocation)
	dayEnd := dayStart.Add(24 * time.Hour)
	var created *calendarEventOut
	for attempt := 0; attempt < 3; attempt++ {
		if attempt > 0 {
			time.Sleep(350 * time.Millisecond)
		}
		list, err := rst.GetCalendarEvents(r.Context(), calendarID, dayStart, dayEnd)
		if err != nil {
			continue
		}
		for _, ev := range list {
			item := normalizeCalendarEvent(calendarID, calName, ev)
			if item.Title == in.Title && (item.LocalRef == in.ClientRef || strings.Contains(firstString(ev["description"]), marker)) {
				created = &item
				break
			}
		}
		if created != nil {
			break
		}
	}
	if created == nil {
		created = &calendarEventOut{
			CalendarID: calendarID,
			Calendar:   calName,
			Title:      in.Title,
			StartDate:  in.StartDate,
			StartTime:  in.StartTime,
			EndDate:    in.EndDate,
			EndTime:    in.EndTime,
			AllDay:     allDay,
			LocalRef:   in.ClientRef,
			Source:     "ha",
		}
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 201, created, active)
}

// Delete DELETE /instances/{id}/calendar/events?entity=&uid=&local_ref=&date=
// HA 没有稳定的 REST 删除动作，使用与 HA 日历面板一致的 WebSocket 命令。
func (h *Calendar) Delete(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	rst, err := h.manager.Rest(r.Context(), id)
	if err != nil {
		haErr(w, err)
		return
	}
	q := r.URL.Query()
	calendarID := strings.TrimSpace(q.Get("entity"))
	uid := strings.TrimSpace(q.Get("uid"))
	if strings.HasPrefix(uid, "stickykee:") {
		uid = ""
	}
	localRef := strings.TrimSpace(q.Get("local_ref"))
	date := strings.TrimSpace(q.Get("date"))

	if calendarID == "" {
		WriteErr(w, 400, "invalid_event", "缺少日历实体 ID")
		return
	}
	if !strings.HasPrefix(calendarID, "calendar.") {
		WriteErr(w, 400, "invalid_event", "日历实体 ID 格式不正确")
		return
	}

	// 删除前先回查当天事件：HA 端已经手动删除时，本地残留的旧 UID 不能再触发 WS 删除失败。
	if isDateOnly(date) {
		start, end := calendarRange(date, date)
		list, lookupErr := rst.GetCalendarEvents(r.Context(), calendarID, start, end)
		if lookupErr == nil {
			found := false
			for _, ev := range list {
				item := normalizeCalendarEvent(calendarID, calendarID, ev)
				if calendarEventMatchesTarget(item, uid, localRef) {
					uid = item.ID
					found = true
					break
				}
			}
			if !found {
				active, _ := h.manager.ActiveID(r.Context())
				WriteMeta(w, 200, map[string]any{"deleted": false, "reason": "event_not_found"}, active)
				return
			}
		}
	}

	// 找不到 HA 事件通常意味着它已被删除；按幂等成功处理，避免本地日程无法清理。
	if uid == "" && localRef == "" {
		active, _ := h.manager.ActiveID(r.Context())
		WriteMeta(w, 200, map[string]any{"deleted": false, "reason": "event_not_found"}, active)
		return
	}

	_, err = rst.CallWebSocketCommand(r.Context(), "calendar/event/delete", map[string]any{
		"entity_id": calendarID,
		"uid":       uid,
	})
	if err != nil {
		if isCalendarMissingError(err) {
			active, _ := h.manager.ActiveID(r.Context())
			WriteMeta(w, 200, map[string]any{"deleted": false, "reason": "already_deleted"}, active)
			return
		}
		WriteErr(w, 502, "ha_delete_failed", err.Error())
		return
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, map[string]any{"deleted": true, "id": uid}, active)
}

func calendarEventMatchesTarget(item calendarEventOut, uid, localRef string) bool {
	if uid != "" && item.ID == uid {
		return true
	}
	return localRef != "" && item.LocalRef == localRef
}

func isCalendarMissingError(err error) bool {
	if err == nil {
		return false
	}
	msg := strings.ToLower(err.Error())
	for _, needle := range []string{
		"not found", "no event", "event does not exist", "missing event",
		"already deleted", "already removed", "cannot find event",
	} {
		if strings.Contains(msg, needle) {
			return true
		}
	}
	return false
}

func (h *Calendar) resolveWritableCalendar(r *http.Request, rst *client.Rest, requested string) (string, string, error) {
	calendars, err := rst.GetCalendars(r.Context())
	if err != nil {
		return "", "", err
	}
	type candidate struct {
		id       string
		name     string
		score    int
		createOK bool
	}
	features := calendarSupportedFeatures(r.Context(), rst)
	items := make([]candidate, 0, len(calendars))
	for _, c := range calendars {
		entityID := strings.TrimSpace(firstString(c["entity_id"], c["id"]))
		if !strings.HasPrefix(entityID, "calendar.") {
			continue
		}
		name := firstString(c["name"], c["friendly_name"], entityID)
		score := 0
		if strings.Contains(entityID, "calendar.local") || strings.Contains(entityID, "local") {
			score += 10
		}
		if strings.Contains(name, "本地") || strings.Contains(strings.ToLower(name), "local") {
			score += 5
		}
		switch classifyCalendarWithFeatures(entityID, name, features[entityID]) {
		case calendarCategoryBirthday:
			score += 8
		case calendarCategoryHoliday, calendarCategoryAlmanac:
			// 订阅型节假日/黄历通常不应作为新建个人日程的默认落点。
			score -= 20
		default:
			score += 15
		}
		if features[entityID]&calendarFeatureCreate == calendarFeatureCreate {
			score += 100
		}
		items = append(items, candidate{
			id:       entityID,
			name:     name,
			score:    score,
			createOK: features[entityID]&calendarFeatureCreate == calendarFeatureCreate,
		})
	}
	if len(items) == 0 {
		return "", "", errNoCalendar
	}

	if requested = strings.TrimSpace(requested); requested != "" {
		for _, c := range items {
			if c.id == requested {
				return c.id, c.name, nil
			}
		}
		return "", "", errCalendarNotFound
	}

	sort.Slice(items, func(i, j int) bool { return items[i].score > items[j].score })
	best := items[0]
	// 拿不到 supported_features 时不阻塞，交给 HA create_event 返回明确错误。
	return best.id, best.name, nil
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

const (
	calendarCategoryUser     = "user"
	calendarCategoryBirthday = "birthday"
	calendarCategoryHoliday  = "holiday"
	calendarCategoryAlmanac  = "almanac"

	calendarFeatureCreate int64 = 1
	calendarFeatureDelete int64 = 2
	calendarFeatureUpdate int64 = 4
)

func classifyCalendarWithFeatures(entityID, name string, features int64) string {
	category := classifyCalendar(entityID, name)
	mutable := features&(calendarFeatureCreate|calendarFeatureDelete|calendarFeatureUpdate) != 0
	if mutable && category != calendarCategoryBirthday {
		return calendarCategoryUser
	}
	return category
}

func classifyCalendar(entityID, name string) string {
	text := strings.ToLower(entityID + " " + name)
	containsAny := func(keys ...string) bool {
		for _, key := range keys {
			if strings.Contains(text, strings.ToLower(key)) {
				return true
			}
		}
		return false
	}

	// 生日提醒也可能由农历集成生成，必须先于“农历/黄历”判断。
	if containsAny("birthday", "anniversary", "生日", "纪念", "周年") {
		return calendarCategoryBirthday
	}
	entitySuffix := strings.TrimPrefix(strings.ToLower(entityID), "calendar.")
	if containsAny("holiday", "festivals", "festival", "jiejiari", "中国节假日", "节假日", "法定假日", "放假安排") ||
		entitySuffix == "zhong_guo" || strings.TrimSpace(name) == "中国" {
		return calendarCategoryHoliday
	}
	if containsAny("almanac", "huangli", "laohuangli", "nong_li", "nongli", "农历", "黄历", "老黄历", "历法", "干支") {
		return calendarCategoryAlmanac
	}
	return calendarCategoryUser
}

func calendarSupportedFeatures(ctx context.Context, rst *client.Rest) map[string]int64 {
	features := make(map[string]int64)
	states, err := rst.GetStates(ctx)
	if err != nil {
		return features
	}
	for _, st := range states {
		var attrs map[string]any
		if len(st.Attributes) == 0 || json.Unmarshal(st.Attributes, &attrs) != nil {
			continue
		}
		switch n := attrs["supported_features"].(type) {
		case float64:
			features[st.EntityID] = int64(n)
		case int:
			features[st.EntityID] = int64(n)
		case int64:
			features[st.EntityID] = n
		}
	}
	return features
}

func normalizeCalendarEvent(entityID, calendarName string, ev map[string]any) calendarEventOut {
	startRaw, startAllDay := parseCalendarTime(ev["start"])
	endRaw, _ := parseCalendarTime(ev["end"])
	if startRaw == "" {
		return calendarEventOut{}
	}
	title := strings.TrimSpace(firstString(ev["summary"], ev["title"]))
	if title == "" {
		title = firstString(ev["name"], "日历事件")
	}
	rawDesc := strings.TrimSpace(firstString(ev["description"], ev["description__plain"]))
	localRef := extractStickyEventRef(rawDesc)
	desc := stickyEventRefRe.ReplaceAllString(rawDesc, "")
	desc = strings.TrimSpace(strings.Trim(desc, "\n\r\t "))
	location := strings.TrimSpace(firstString(ev["location"]))
	rawID := firstString(ev["uid"], ev["id"], ev["event_id"], entityID+"|"+title+"|"+startRaw)

	startDate, startTime := splitCalendarDisplay(startRaw)
	endDate, endTime := splitCalendarDisplay(endRaw)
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
		Start:       startRaw,
		End:         endRaw,
		AllDay:      allDay,
		StartDate:   startDate,
		StartTime:   startTime,
		EndDate:     endDate,
		EndTime:     endTime,
		LocalRef:    localRef,
		Source:      "ha",
	}
}

func extractStickyEventRef(desc string) string {
	m := stickyEventRefRe.FindStringSubmatch(desc)
	if len(m) >= 2 {
		return m[1]
	}
	return ""
}

func parseCalendarTime(v any) (string, bool) {
	switch val := v.(type) {
	case string:
		text := strings.TrimSpace(val)
		if text == "" {
			return "", false
		}
		// HA 全天事件常见为 YYYY-MM-DD；带时间为 RFC3339 或无时区本地时间。
		if len(text) == 10 {
			return text, true
		}
		if t, err := time.Parse(time.RFC3339, text); err == nil {
			return t.UTC().Format(time.RFC3339), false
		}
		if t, err := time.Parse("2006-01-02T15:04:05", text); err == nil {
			return t.Format("2006-01-02T15:04:05"), false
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

// splitCalendarDisplay 把 HA 时间转成手机本地日历展示字段。
// 带偏移的 RFC3339 必须转本地时区；HA 无时区字符串本身就是 HA 本地墙钟时间，不再按 UTC 二次转换。
func splitCalendarDisplay(value string) (string, string) {
	value = strings.TrimSpace(value)
	if value == "" {
		return "", ""
	}
	if len(value) == 10 && isDateOnly(value) {
		return value, ""
	}
	if t, err := time.Parse(time.RFC3339, value); err == nil {
		local := t.In(calendarLocation)
		return local.Format("2006-01-02"), local.Format("15:04")
	}
	if len(value) >= 16 {
		date := value[:10]
		timePart := value[11:16]
		if isDateOnly(date) && isHHMM(timePart) {
			return date, timePart
		}
	}
	if len(value) >= 10 && isDateOnly(value[:10]) {
		return value[:10], ""
	}
	return "", ""
}

func calendarRange(startText, endText string) (time.Time, time.Time) {
	start := parseCalendarDate(startText)
	if start.IsZero() {
		start = time.Now().Add(-7 * 24 * time.Hour)
	}
	endDateOnly := isDateOnly(strings.TrimSpace(endText))
	end := parseCalendarDate(endText)
	if end.IsZero() {
		end = time.Now().Add(60 * 24 * time.Hour)
	} else if endDateOnly {
		end = end.Add(24 * time.Hour)
	}
	if !end.After(start) {
		end = start.Add(60 * 24 * time.Hour)
	}
	return start, end
}

func parseCalendarDate(s string) time.Time {
	s = strings.TrimSpace(s)
	if isDateOnly(s) {
		t, err := time.ParseInLocation("2006-01-02", s, calendarLocation)
		if err == nil {
			return t
		}
	}
	return parseTime(s)
}

func combineLocalDateTime(date, hhmm string) (string, error) {
	t, err := time.ParseInLocation("2006-01-02 15:04", date+" "+hhmm, calendarLocation)
	if err != nil {
		return "", err
	}
	return t.Format("2006-01-02 15:04:05"), nil
}

func addLocalDuration(dateTime string, d time.Duration) string {
	t, err := time.ParseInLocation("2006-01-02 15:04:05", dateTime, calendarLocation)
	if err != nil {
		return dateTime
	}
	return t.Add(d).Format("2006-01-02 15:04:05")
}

func addDate(date string, days int) string {
	t, err := time.ParseInLocation("2006-01-02", date, calendarLocation)
	if err != nil {
		return date
	}
	return t.AddDate(0, 0, days).Format("2006-01-02")
}

func isDateOnly(s string) bool {
	if len(s) != 10 || s[4] != '-' || s[7] != '-' {
		return false
	}
	_, err := time.Parse("2006-01-02", s)
	return err == nil
}

func isHHMM(s string) bool {
	if len(s) != 5 || s[2] != ':' {
		return false
	}
	_, err := time.Parse("15:04", s)
	return err == nil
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
