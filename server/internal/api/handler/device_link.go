package handler

import (
	"context"
	"encoding/json"
	"fmt"
	"log/slog"
	"sort"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/ha"
	"stickykee/server/internal/store"
)

// 设备自动关联：登录后由当前账号激活传感器/定位上报，HA 依据 mobile_app 注册信息
// 生成 device_tracker 实体；服务端按「本账号已注册设备」自动解析出实体 ID，写入
// avatar_entities（地图人员标记 / 首页人员信息卡头像的数据来源），不再提供手动选择。
//
// device_tracker_map 保存「服务端设备 DevID → HA device_tracker 实体 ID」映射，
// 用于判断某设备是否已关联、设备删除时清理，以及关联结果回读校验。
const (
	deviceTrackerMapKey = "device_tracker_map"
	trackerAssocTTL     = 2 * time.Minute
)

type deviceLink struct {
	DeviceID string `json:"device_id"`
	DevID    string `json:"dev_id"`
	EntityID string `json:"entity_id"`
	OK       bool   `json:"ok"`
	Error    string `json:"error"`
}

type deviceLinkReport struct {
	OK        bool         `json:"ok"`
	Message   string       `json:"message"`
	EntityIDs []string     `json:"entity_ids"`
	Devices   []deviceLink `json:"devices"`
}

// readTrackerMap 读取用户的 DevID → device_tracker 映射（损坏/为空时返回空 map）。
func readTrackerMap(ctx context.Context, prefs *store.UserPrefs, username string) map[string]string {
	out := map[string]string{}
	if v := prefs.Get(ctx, username, deviceTrackerMapKey); v != "" {
		_ = json.Unmarshal([]byte(v), &out)
	}
	if out == nil {
		out = map[string]string{}
	}
	return out
}

func saveTrackerMap(ctx context.Context, prefs *store.UserPrefs, username string, m map[string]string) error {
	if m == nil {
		m = map[string]string{}
	}
	b, _ := json.Marshal(m)
	return prefs.Set(ctx, username, deviceTrackerMapKey, string(b))
}

// haErrorHint 仅在底层错误确属权限问题时提示管理员 Token，避免误导。
func haErrorHint(err error) string {
	s := strings.ToLower(err.Error())
	if strings.Contains(s, "unauthorized") || strings.Contains(s, "forbidden") || strings.Contains(s, "admin") {
		return "（个人 Token 需要管理员权限）"
	}
	return ""
}

// resolveHATrackers 通过 HA 注册表解析「本服务端 DevID → device_tracker 实体 ID」。
// 只认 identifiers 为 ["mobile_app","stickykee_<devid>"] 的设备，确保不会命中其他集成/用户的设备。
func resolveHATrackers(ctx context.Context, manager *ha.Manager, instanceID int64) (map[string]string, error) {
	rawDev, err := manager.CallCommand(ctx, instanceID, "config/device_registry/list", nil)
	if err != nil {
		return nil, fmt.Errorf("读取 HA 设备注册表失败：%w%s", err, haErrorHint(err))
	}
	var devs []struct {
		ID          string     `json:"id"`
		Identifiers [][]string `json:"identifiers"`
	}
	if err := json.Unmarshal(rawDev, &devs); err != nil {
		return nil, fmt.Errorf("HA 设备注册表返回格式异常")
	}
	devIDByHA := map[string]string{} // HA 设备 ID → 服务端 DevID
	for _, d := range devs {
		for _, ident := range d.Identifiers {
			if len(ident) == 2 && ident[0] == "mobile_app" && strings.HasPrefix(ident[1], "stickykee_") {
				devIDByHA[d.ID] = strings.TrimPrefix(ident[1], "stickykee_")
			}
		}
	}
	if len(devIDByHA) == 0 {
		return map[string]string{}, nil
	}

	rawEnt, err := manager.CallCommand(ctx, instanceID, "config/entity_registry/list", nil)
	if err != nil {
		return nil, fmt.Errorf("读取 HA 实体注册表失败：%w%s", err, haErrorHint(err))
	}
	var ents []struct {
		EntityID   string `json:"entity_id"`
		DeviceID   string `json:"device_id"`
		Platform   string `json:"platform"`
		DisabledBy string `json:"disabled_by"`
	}
	if err := json.Unmarshal(rawEnt, &ents); err != nil {
		return nil, fmt.Errorf("HA 实体注册表返回格式异常")
	}
	out := map[string]string{}
	for _, e := range ents {
		if !strings.HasPrefix(e.EntityID, "device_tracker.") || e.DeviceID == "" {
			continue
		}
		// 仅移动应用集成产生的跟踪实体（避免同名/同类实体误关联）
		if e.Platform != "" && e.Platform != "mobile_app" {
			continue
		}
		// 被禁用的实体不会出现在状态里，关联了也无法展示
		if e.DisabledBy != "" {
			continue
		}
		devID, ok := devIDByHA[e.DeviceID]
		if !ok {
			continue
		}
		out[devID] = e.EntityID
	}
	return out, nil
}

// associateUserDevices 全量重算当前账号的设备关联：
//  1. 取该账号已注册设备（不读取其他账号的设备）
//  2. 在 HA 注册表中解析各自的 device_tracker 实体
//  3. 保存 DevID→实体映射，并重算 avatar_entities（自动清理旧的/手动遗留的关联）
//  4. 回读校验，确认写入结果与解析结果一致
func associateUserDevices(ctx context.Context, prefs *store.UserPrefs, manager *ha.Manager, username string, instanceID int64) deviceLinkReport {
	rep := deviceLinkReport{EntityIDs: []string{}, Devices: []deviceLink{}}
	devices := (&Devices{userPrefs: prefs}).list(ctx, username)
	if len(devices) == 0 {
		rep.Message = "当前账号还没有注册设备"
		return rep
	}

	resolved, err := resolveHATrackers(ctx, manager, instanceID)
	if err != nil {
		rep.Message = err.Error()
		return rep
	}

	merged := map[string]string{}
	pending := 0
	for _, d := range devices {
		link := deviceLink{DeviceID: d.DeviceID, DevID: d.DevID}
		if ent, ok := resolved[d.DevID]; ok && ent != "" {
			link.OK = true
			link.EntityID = ent
			merged[d.DevID] = ent
		} else {
			pending++
			link.Error = "HA 中尚未生成该设备的 device_tracker，后续上报会自动重试"
		}
		rep.Devices = append(rep.Devices, link)
	}

	// 保存映射后再推导实体列表：只保留本账号设备的实体，确保不会误关联其他设备。
	if err := saveTrackerMap(ctx, prefs, username, merged); err != nil {
		rep.Message = "保存设备关联失败：" + err.Error()
		return rep
	}
	entities := make([]string, 0, len(merged))
	seen := map[string]bool{}
	for _, id := range merged {
		if id != "" && !seen[id] {
			seen[id] = true
			entities = append(entities, id)
		}
	}
	sort.Strings(entities)
	b, _ := json.Marshal(entities)
	if err := prefs.Set(ctx, username, avatarEntitiesKey, string(b)); err != nil {
		rep.Message = "保存设备关联失败：" + err.Error()
		return rep
	}

	// 关联结果校验：回读映射与头像实体列表，确认与本次解析一致。
	if !verifyTrackerLink(ctx, prefs, username, merged, entities) {
		rep.Message = "设备关联校验失败，请重试"
		return rep
	}

	rep.EntityIDs = entities
	rep.OK = pending == 0 && len(entities) > 0
	switch {
	case len(entities) == 0:
		rep.Message = "暂未生成 device_tracker"
	case pending > 0:
		rep.Message = fmt.Sprintf("已关联 %d 个，%d 个等待生成", len(entities), pending)
	default:
		rep.Message = "已自动关联"
	}
	return rep
}

// verifyTrackerLink 回读写入结果，校验映射与头像实体列表完全一致。
func verifyTrackerLink(ctx context.Context, prefs *store.UserPrefs, username string, want map[string]string, wantEntities []string) bool {
	got := readTrackerMap(ctx, prefs, username)
	if len(got) != len(want) {
		return false
	}
	for k, v := range want {
		if got[k] != v {
			return false
		}
	}
	var saved []string
	if err := json.Unmarshal([]byte(prefs.Get(ctx, username, avatarEntitiesKey)), &saved); err != nil {
		return false
	}
	if len(saved) != len(wantEntities) {
		return false
	}
	for i := range wantEntities {
		if saved[i] != wantEntities[i] {
			return false
		}
	}
	return true
}

// clearDeviceTrackerLink 设备删除时移除其映射并重算头像实体列表。
func clearDeviceTrackerLink(ctx context.Context, prefs *store.UserPrefs, username, devID string) {
	m := readTrackerMap(ctx, prefs, username)
	if _, ok := m[devID]; !ok {
		return
	}
	delete(m, devID)
	if err := saveTrackerMap(ctx, prefs, username, m); err != nil {
		return
	}
	entities := make([]string, 0, len(m))
	seen := map[string]bool{}
	for _, id := range m {
		if id != "" && !seen[id] {
			seen[id] = true
			entities = append(entities, id)
		}
	}
	sort.Strings(entities)
	if b, err := json.Marshal(entities); err == nil {
		_ = prefs.Set(ctx, username, avatarEntitiesKey, string(b))
	}
}

// ---- 传感器上报后的自动关联（每个设备仅尝试一次，失败按冷却时间重试）----
var (
	trackerAssocMu sync.Mutex
	trackerAssocAt = map[string]time.Time{}
)

func (h *Sensors) maybeAssociateTracker(ctx context.Context, username, devID string, instanceID int64) {
	if username == "" || devID == "" {
		return
	}
	// 已有关联直接跳过，避免每次心跳都读注册表。
	if readTrackerMap(ctx, h.userPrefs, username)[devID] != "" {
		return
	}
	key := username + "|" + devID
	trackerAssocMu.Lock()
	if at, ok := trackerAssocAt[key]; ok && time.Since(at) < trackerAssocTTL {
		trackerAssocMu.Unlock()
		return
	}
	trackerAssocAt[key] = time.Now()
	trackerAssocMu.Unlock()

	rep := associateUserDevices(ctx, h.userPrefs, h.manager, username, instanceID)
	slog.Info("device tracker auto-associate", "user", username, "device", devID,
		"ok", rep.OK, "entities", rep.EntityIDs, "message", rep.Message)
}
