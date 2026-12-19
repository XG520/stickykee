package handler

import (
	"context"
	"encoding/json"
	"errors"
	"math"
	"net/http"
	"sort"
	"strconv"
	"time"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/ha/client"
	"stickykee/server/internal/ha/model"
	"stickykee/server/internal/store"
)

// Aggregate 提供场景/自动化/能耗/历史/日志等聚合接口。
type Aggregate struct {
	manager   *ha.Manager
	userPrefs *store.UserPrefs
}

// NewAggregate 构造 handler。
func NewAggregate(manager *ha.Manager, userPrefs *store.UserPrefs) *Aggregate {
	return &Aggregate{manager: manager, userPrefs: userPrefs}
}

// rest 解析实例 id 并确保可访问；失败返回 ok=false 且已写错误。
func (h *Aggregate) rest(w http.ResponseWriter, r *http.Request) (int64, bool) {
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

// Scenes GET /instances/{id}/scenes
func (h *Aggregate) Scenes(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	rst, _ := h.manager.Rest(r.Context(), id)
	scenes, err := rst.GetScenes(r.Context())
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, model.ParseDisplays(scenes), active)
}

// Automations GET /instances/{id}/automations
func (h *Aggregate) Automations(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	rst, _ := h.manager.Rest(r.Context(), id)
	autos, err := rst.GetAutomations(r.Context())
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, model.ParseDisplays(autos), active)
}

// AutomationTurn POST /instances/{id}/automations/{entityID}/turn_on|off
func (h *Aggregate) AutomationTurn(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	entityID := r.PathValue("entityID")
	action := r.PathValue("action")
	if entityID == "" || (action != "turn_on" && action != "turn_off") {
		WriteErr(w, 400, "bad_request", "invalid automation action")
		return
	}
	rst, _ := h.manager.Rest(r.Context(), id)
	if err := rst.CallService(r.Context(), "automation", action, entityID, nil); err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, map[string]any{"action": action, "entity_id": entityID}, active)
}

// History GET /instances/{id}/history?start=&end=&entity=
func (h *Aggregate) History(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	start := parseTime(r.URL.Query().Get("start"))
	if start.IsZero() {
		start = time.Now().Add(-24 * time.Hour)
	}
	end := parseTime(r.URL.Query().Get("end"))
	var entities []string
	if e := r.URL.Query().Get("entity"); e != "" {
		entities = []string{e}
	}
	rst, _ := h.manager.Rest(r.Context(), id)
	// 记账相关实体的历史属于账本数据：无查看权限时直接拒绝，未指定实体则事后过滤。
	blocked := h.financeBlockedIDs(r.Context(), id)
	if len(entities) > 0 {
		if _, hit := blocked[entities[0]]; hit {
			WriteErr(w, 403, "forbidden", "未获得记账模块授权，请联系管理员")
			return
		}
	}
	hist, err := rst.GetHistory(r.Context(), entities, start, end)
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	if len(entities) == 0 && len(blocked) > 0 {
		hist = filterBlockedHistory(hist, blocked)
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, hist, active)
}

// trackPoint 轨迹定位点：t 为毫秒时间戳，lat/lng 为 WGS-84 坐标（前端转 GCJ-02 渲染）。
type trackPoint struct {
	T   int64   `json:"t"`
	Lat float64 `json:"lat"`
	Lng float64 `json:"lng"`
}

// Track GET /instances/{id}/history/track?entity=&start=&end=&max_points=
// 提取指定人员/device_tracker 实体在时间范围内的历史定位点序列（服务端抽稀），
// 供地图「移动轨迹回放」使用。大区间高频点先按 max_points 等间隔抽样，控制传输体积与前端渲染量。
func (h *Aggregate) Track(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	entity := r.URL.Query().Get("entity")
	if entity == "" {
		WriteErr(w, 400, "bad_request", "entity required")
		return
	}
	start := parseTime(r.URL.Query().Get("start"))
	if start.IsZero() {
		start = time.Now().Add(-24 * time.Hour)
	}
	end := parseTime(r.URL.Query().Get("end"))
	if end.IsZero() {
		end = time.Now()
	}
	maxPoints := 1500
	if s := r.URL.Query().Get("max_points"); s != "" {
		if n, err := strconv.Atoi(s); err == nil && n > 0 {
			if n > 5000 {
				n = 5000
			}
			if n < 10 {
				n = 10
			}
			maxPoints = n
		}
	}
	rst, _ := h.manager.Rest(r.Context(), id)
	hist, err := rst.GetTrackHistory(r.Context(), entity, start, end)
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	pts := extractTrackPoints(hist, entity)
	// 兜底：HA 某些版本/配置下，长区间历史只有「起点状态」这一条记录带完整 attributes，
	// 于是整段轨迹只剩 1 个点（前端表现为「0 米、1 个定位点」）。
	// 这时把区间切段，每段单独查一次（include_start_time_state 保证每段至少一个带坐标的点），
	// 合并成可用的轨迹：24h 内约 40 个采样点，够画出移动方向。
	if len(pts) < 2 {
		if sampled := sampleTrackByChunks(r.Context(), rst, entity, start, end, 40); len(sampled) > len(pts) {
			pts = sampled
		}
	}
	sort.Slice(pts, func(i, j int) bool { return pts[i].T < pts[j].T })
	pts = dedupeTrackPoints(pts)
	pts = decimateTrackPoints(pts, maxPoints)
	var from, to int64
	if len(pts) > 0 {
		from = pts[0].T
		to = pts[len(pts)-1].T
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, map[string]any{
		"entity_id": entity,
		"from":      from,
		"to":        to,
		"count":     len(pts),
		"points":    pts,
	}, active)
}

// Statistics GET /instances/{id}/statistics?start=&end=
// 走 HA WebSocket recorder/statistics_during_period（REST 无此端点）。
func (h *Aggregate) Statistics(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 404, "not_found", "instance not found")
		return
	}
	start := parseTime(r.URL.Query().Get("start"))
	if start.IsZero() {
		start = time.Now().Add(-24 * time.Hour)
	}
	end := parseTime(r.URL.Query().Get("end"))
	if end.IsZero() {
		end = time.Now()
	}
	meta := r.URL.Query().Get("statistic_ids")
	if meta != "" {
		if _, hit := h.financeBlockedIDs(r.Context(), id)[meta]; hit {
			WriteErr(w, 403, "forbidden", "未获得记账模块授权，请联系管理员")
			return
		}
	}
	payload := map[string]any{
		"statistic_ids": []string{},
		"start_time":    start.Format(time.RFC3339),
		"end_time":      end.Format(time.RFC3339),
		"period":        r.URL.Query().Get("period"),
	}
	if meta != "" {
		payload["statistic_ids"] = []string{meta}
	}
	if payload["period"] == "" {
		payload["period"] = "hour"
	}
	raw, err := h.manager.CallCommand(r.Context(), id, "recorder/statistics_during_period", payload)
	if err != nil {
		if errors.Is(err, ha.ErrNoHAToken) {
			haErr(w, err)
			return
		}
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, raw, active)
}

// SumStatistics GET /instances/{id}/statistics/sum 拉取能耗总和（按 period 聚合）。
func (h *Aggregate) SumStatistics(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 404, "not_found", "instance not found")
		return
	}
	start := parseTime(r.URL.Query().Get("start"))
	if start.IsZero() {
		start = time.Now().Add(-24 * time.Hour)
	}
	end := parseTime(r.URL.Query().Get("end"))
	if end.IsZero() {
		end = time.Now()
	}
	var ids []string
	if s := r.URL.Query().Get("statistic_ids"); s != "" {
		if _, hit := h.financeBlockedIDs(r.Context(), id)[s]; hit {
			WriteErr(w, 403, "forbidden", "未获得记账模块授权，请联系管理员")
			return
		}
		ids = []string{s}
	}
	raw, err := h.manager.CallCommand(r.Context(), id, "recorder/statistics_during_period", map[string]any{
		"statistic_ids": ids,
		"start_time":    start.Format(time.RFC3339),
		"end_time":      end.Format(time.RFC3339),
		"period":        "day",
	})
	if err != nil {
		if errors.Is(err, ha.ErrNoHAToken) {
			haErr(w, err)
			return
		}
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, raw, active)
}

// Logs GET /instances/{id}/logs?start=&limit=  拉取 logbook 日志（limit 默认 50，避免全量传输）。
func (h *Aggregate) Logs(w http.ResponseWriter, r *http.Request) {
	id, ok := h.rest(w, r)
	if !ok {
		return
	}
	start := parseTime(r.URL.Query().Get("start"))
	if start.IsZero() {
		start = time.Now().Add(-24 * time.Hour)
	}
	limit := 50
	if l := r.URL.Query().Get("limit"); l != "" {
		if n, err := strconv.Atoi(l); err == nil && n > 0 && n <= 500 {
			limit = n
		}
	}
	rst, _ := h.manager.Rest(r.Context(), id)
	logs, err := rst.GetLogbook(r.Context(), start)
	if err != nil {
		WriteErr(w, 502, "ha_unreachable", err.Error())
		return
	}
	if len(logs) > limit {
		logs = logs[:limit]
	}
	active, _ := h.manager.ActiveID(r.Context())
	WriteMeta(w, 200, logs, active)
}

func parseTime(s string) time.Time {
	if s == "" {
		return time.Time{}
	}
	if unix, err := strconv.ParseInt(s, 10, 64); err == nil {
		return time.Unix(unix, 0)
	}
	if t, err := time.Parse(time.RFC3339, s); err == nil {
		return t
	}
	return time.Time{}
}

// financeBlockedIDs 返回当前用户无权访问的记账相关实体 ID 集合；
// 有查看权限（含管理员）时返回空集合。按实例实时快照中的实体 ID 前缀判定。
func (h *Aggregate) financeBlockedIDs(ctx context.Context, instanceID int64) map[string]struct{} {
	out := map[string]struct{}{}
	username, ok := auth.User(ctx)
	if !ok || ReadFinancePerm(ctx, h.userPrefs, username).Allows(false) {
		return out
	}
	states, err := h.manager.Snapshot(ctx, instanceID)
	if err != nil {
		return out
	}
	for _, s := range states {
		if IsFinanceEntityID(s.EntityID) {
			out[s.EntityID] = struct{}{}
		}
	}
	return out
}

// filterBlockedHistory 从 HA 历史响应中剔除被屏蔽实体的分组（未指定 entity 时的全量拉取）。
func filterBlockedHistory(raw []json.RawMessage, blocked map[string]struct{}) []json.RawMessage {
	out := make([]json.RawMessage, 0, len(raw))
	for _, item := range raw {
		var rows []struct {
			EntityID string `json:"entity_id"`
		}
		if err := json.Unmarshal(item, &rows); err == nil && len(rows) > 0 {
			if _, hit := blocked[rows[0].EntityID]; hit {
				continue
			}
		}
		out = append(out, item)
	}
	return out
}

// extractTrackPoints 解析 HA /api/history/period 返回的「按实体分组」历史结构，
// 提取带有效经纬度的定位点（按记录顺序）。HA 结构：[]分组[]记录{ entity_id, state, attributes, last_changed }。
// 指定 entityID 时仅取该实体的记录；attributes 缺经纬度（如未上报 GPS 的状态）的记录被跳过。
// 坐标键兼容两套上报口径：Web 端 / HA 官方 device_tracker 用 latitude/longitude，
// 原生端「所在位置」等传感器（geocoded_location）用短名 lat/lng。
func extractTrackPoints(raw []json.RawMessage, entityID string) []trackPoint {
	var pts []trackPoint
	for _, groupRaw := range raw {
		var records []struct {
			EntityID    string         `json:"entity_id"`
			State       string         `json:"state"`
			Attributes  map[string]any `json:"attributes"`
			LastChanged string         `json:"last_changed"`
			LastUpdated string         `json:"last_updated"`
		}
		if err := json.Unmarshal(groupRaw, &records); err != nil {
			continue
		}
		for _, rec := range records {
			if entityID != "" && rec.EntityID != entityID {
				continue
			}
			lat, okLat := toFloat(rec.Attributes["latitude"])
			lng, okLng := toFloat(rec.Attributes["longitude"])
			if !okLat || !okLng {
				// 原生端位置传感器（sensor.*_suo_zai_wei_zhi / geocoded_location）用短名上报
				lat, okLat = toFloat(rec.Attributes["lat"])
				lng, okLng = toFloat(rec.Attributes["lng"])
			}
			if !okLat || !okLng || (lat == 0 && lng == 0) {
				continue
			}
			// GPS 经纬度可能只改变 attributes，而位置文本 state 不变；此时 last_changed
			// 不变、last_updated 才是本次定位更新时间。轨迹时间必须优先取 last_updated，
			// 否则多个定位点会拥有完全相同的时间戳，回放引擎无法按时间展开路径。
			timeValue := rec.LastUpdated
			if timeValue == "" {
				timeValue = rec.LastChanged
			}
			pts = append(pts, trackPoint{T: parseTimeMs(timeValue), Lat: lat, Lng: lng})
		}
	}
	return pts
}

// sampleTrackByChunks 分段采样轨迹：把 [start,end] 切成 chunkN 段，逐段查 HA 历史。
//
// 为什么需要它：HA 的 history/period 在部分版本里，即使显式传 minimal_response=false，
// 也只有「区间起点状态」那条记录带完整 attributes，后续记录只剩 state/last_changed。
// 结果就是长区间轨迹永远只有 1 个坐标点（前端显示 0 米 / 1 个定位点）。
// 分段查询后，每段都能拿到「该段起点的完整状态」（含 lat/lng），把 n 个分段拼起来即得到
// 一条按 chunkN 个采样点近似的轨迹。chunkN 上限固定，保证单次请求对 HA 的负载可控。
func sampleTrackByChunks(ctx context.Context, rst *client.Rest, entity string, start, end time.Time, chunkN int) []trackPoint {
	if rst == nil || chunkN < 2 || !end.After(start) {
		return nil
	}
	step := end.Sub(start) / time.Duration(chunkN)
	if step < time.Minute {
		step = time.Minute
	}
	out := make([]trackPoint, 0, chunkN)
	var lastT int64 = -1
	for s := start; s.Before(end); s = s.Add(step) {
		e := s.Add(step)
		if e.After(end) {
			e = end
		}
		hist, err := rst.GetTrackHistory(ctx, entity, s, e)
		if err != nil {
			continue
		}
		for _, p := range extractTrackPoints(hist, entity) {
			if p.T == lastT {
				continue
			}
			lastT = p.T
			out = append(out, p)
		}
	}
	return out
}

// dedupeTrackPoints 去除分段查询或 HA 初始状态重复返回造成的完全相同点。
// 只按“时间+经纬度”精确去重；同一位置在不同时间的停留点必须保留，不能按坐标去重。
func dedupeTrackPoints(pts []trackPoint) []trackPoint {
	if len(pts) < 2 {
		return pts
	}
	out := make([]trackPoint, 0, len(pts))
	seen := make(map[trackPoint]struct{}, len(pts))
	for _, p := range pts {
		if _, ok := seen[p]; ok {
			continue
		}
		seen[p] = struct{}{}
		out = append(out, p)
	}
	return out
}

// decimateTrackPoints 对点序列按索引等间隔抽样，把长度压到 max（保留首尾点）。// n<=max 时原样拷贝返回；max<=0 返回空切片（保证 JSON 序列化为 [] 而非 null）。
func decimateTrackPoints(pts []trackPoint, max int) []trackPoint {
	n := len(pts)
	if n == 0 || max <= 0 {
		return []trackPoint{}
	}
	if n <= max {
		out := make([]trackPoint, n)
		copy(out, pts)
		return out
	}
	out := make([]trackPoint, max)
	out[0] = pts[0]
	out[max-1] = pts[n-1]
	for i := 1; i < max-1; i++ {
		idx := int(math.Round(float64(i) * float64(n-1) / float64(max-1)))
		out[i] = pts[idx]
	}
	return out
}

// toFloat 把 JSON 解码出的任意数值（float64/int/string）归一为 float64。
func toFloat(v any) (float64, bool) {
	switch x := v.(type) {
	case float64:
		return x, true
	case int:
		return float64(x), true
	case int64:
		return float64(x), true
	case string:
		if f, err := strconv.ParseFloat(x, 64); err == nil {
			return f, true
		}
	}
	return 0, false
}

// parseTimeMs 把 HA 的 last_changed（RFC3339）解析为毫秒时间戳；解析失败返回 0。
func parseTimeMs(s string) int64 {
	if s == "" {
		return 0
	}
	if t, err := time.Parse(time.RFC3339, s); err == nil {
		return t.UnixMilli()
	}
	return 0
}
