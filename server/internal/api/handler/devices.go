package handler

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/store"
)

// Device 设备注册项。DeviceID 是前端生成的持久唯一标识；DevID 是对应 Home Assistant 的 device_tracker 标识（稳定，避免重复添加）。
type Device struct {
	DeviceID  string `json:"device_id"`
	Name      string `json:"name"` // 别名
	DevID     string `json:"dev_id"`
	CreatedAt string `json:"created_at"`
	UpdatedAt string `json:"updated_at"`
	// EntityCount 该设备在 HA 中的实体数（-1 = 未知/不可达），读取时填充，不落库。
	EntityCount int `json:"entity_count"`
}

// Devices 设备注册表（按 device_id 去重，可设置别名）。
// 设备数据按登录用户隔离，存于 user_prefs（每个用户只看到和管理自己的设备）。
type Devices struct {
	repo      *store.InstanceRepo
	userPrefs *store.UserPrefs
	manager   *ha.Manager // HA 连接管理器：删除设备时同步移除 HA 中的 mobile_app 设备
}

// NewDevices 构造 handler。
func NewDevices(repo *store.InstanceRepo, userPrefs *store.UserPrefs, manager *ha.Manager) *Devices {
	return &Devices{repo: repo, userPrefs: userPrefs, manager: manager}
}

var devSlugRe = regexp.MustCompile(`[^a-z0-9]+`)

func slugify(s string) string {
	s = strings.ToLower(strings.TrimSpace(s))
	return strings.Trim(devSlugRe.ReplaceAllString(s, "_"), "_")
}

// username 返回当前登录用户；未登录（正常不会发生，路由已鉴权）返回空串。
func (h *Devices) username(r *http.Request) string {
	id, _ := auth.From(r.Context())
	return id.Username
}

func (h *Devices) list(ctx context.Context, username string) []Device {
	v := h.userPrefs.Get(ctx, username, "devices")
	if v == "" {
		return []Device{}
	}
	var out []Device
	if json.Unmarshal([]byte(v), &out) != nil {
		return []Device{}
	}
	if out == nil {
		out = []Device{}
	}
	return out
}

func (h *Devices) save(ctx context.Context, username string, list []Device) error {
	if list == nil {
		list = []Device{}
	}
	// entity_count 是读取时填充的展示字段，不参与持久化
	for i := range list {
		list[i].EntityCount = 0
	}
	b, _ := json.Marshal(list)
	return h.userPrefs.Set(ctx, username, "devices", string(b))
}

// deviceUpsert 注册或更新设备（按 device_id 去重，不重复添加）。
func (h *Devices) upsert(ctx context.Context, username, deviceID, name string) (Device, error) {
	now := time.Now().Format(time.RFC3339)
	list := h.list(ctx, username)
	// 同一 device_id 已存在 → 更新别名与时间戳，保持 dev_id 不变。
	for i := range list {
		if list[i].DeviceID == deviceID {
			if name != "" {
				list[i].Name = name
			}
			if list[i].DevID == "" {
				list[i].DevID = slugify(deviceID)
			}
			list[i].UpdatedAt = now
			if err := h.save(ctx, username, list); err != nil {
				return Device{}, err
			}
			return list[i], nil
		}
	}
	// 新增：生成稳定 dev_id 并保证唯一。
	base := slugify(name)
	if base == "" {
		base = slugify(deviceID)
	}
	devID := base
	used := map[string]bool{}
	for _, d := range list {
		used[d.DevID] = true
	}
	for i := 2; used[devID]; i++ {
		devID = base + "_" + strconv.Itoa(i)
	}
	d := Device{DeviceID: deviceID, Name: name, DevID: devID, CreatedAt: now, UpdatedAt: now}
	if d.Name == "" {
		d.Name = devID
	}
	list = append(list, d)
	if err := h.save(ctx, username, list); err != nil {
		return Device{}, err
	}
	return d, nil
}

// List GET /devices  返回当前用户全部已注册设备（附带 HA 实体数）。
func (h *Devices) List(w http.ResponseWriter, r *http.Request) {
	list := h.list(r.Context(), h.username(r))
	counts := h.entityCounts(r.Context())
	for i := range list {
		if c, ok := counts[list[i].DevID]; ok {
			list[i].EntityCount = c
		} else {
			list[i].EntityCount = -1
		}
	}
	WriteJSON(w, 200, list)
}

// entityCounts 统计每台设备在 HA 中的实体数（跳过被禁用的实体）。
// 只认 identifiers 为 ["mobile_app","stickykee_<dev_id>"] 的设备，按 dev_id 返回；
// HA 不可达或无管理员权限时返回空表，调用方按「未知」处理。
func (h *Devices) entityCounts(ctx context.Context) map[string]int {
	if h.manager == nil {
		return map[string]int{}
	}
	rawDev, err := h.manager.CallCommand(ctx, 0, "config/device_registry/list", nil)
	if err != nil {
		return map[string]int{}
	}
	var devs []struct {
		ID          string     `json:"id"`
		Identifiers [][]string `json:"identifiers"`
	}
	if json.Unmarshal(rawDev, &devs) != nil {
		return map[string]int{}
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
		return map[string]int{}
	}
	rawEnt, err := h.manager.CallCommand(ctx, 0, "config/entity_registry/list", nil)
	if err != nil {
		return map[string]int{}
	}
	var ents []struct {
		DeviceID   string `json:"device_id"`
		DisabledBy string `json:"disabled_by"`
	}
	if json.Unmarshal(rawEnt, &ents) != nil {
		return map[string]int{}
	}
	out := map[string]int{}
	for _, e := range ents {
		if e.DeviceID == "" || e.DisabledBy != "" {
			continue
		}
		if devID, ok := devIDByHA[e.DeviceID]; ok {
			out[devID]++
		}
	}
	return out
}

// Register POST /devices  {device_id, name?}  注册/更新当前设备（去重）。
// 客户端可自带设备名注册（如「小米15-3-原生」），便于同一部手机上不同客户端
// （网页/套壳、原生）在 HA 里各自拥有可区分的设备；带 name 时尽力同步 HA 设备名。
func (h *Devices) Register(w http.ResponseWriter, r *http.Request) {
	var body struct {
		DeviceID string `json:"device_id"`
		Name     string `json:"name"`
	}
	if err := DecodeBody(r, &body); err != nil || strings.TrimSpace(body.DeviceID) == "" {
		WriteErr(w, 400, "bad_request", "device_id required")
		return
	}
	d, err := h.upsert(r.Context(), h.username(r), strings.TrimSpace(body.DeviceID), strings.TrimSpace(body.Name))
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	// 注册即带名：同步 HA 设备显示名（尽力而为，失败不影响注册结果）。
	haRenamed, haMsg := false, ""
	if strings.TrimSpace(body.Name) != "" && h.manager != nil {
		haRenamed, haMsg = h.syncHAName(r.Context(), d, d.Name)
	}
	WriteJSON(w, 200, struct {
		Device
		HARenamed bool   `json:"ha_renamed"`
		HAMsg     string `json:"ha_message"`
	}{d, haRenamed, haMsg})
}

// Rename PUT /devices/{device_id}  {name}  修改设备别名（dev_id 保持不变），
// 并尽力把新名字同步到 HA 设备注册表（name_by_user，仅改显示名，不影响实体 ID）。
func (h *Devices) Rename(w http.ResponseWriter, r *http.Request) {
	id := chi.URLParam(r, "device_id")
	if id == "" {
		WriteErr(w, 400, "bad_request", "device_id required")
		return
	}
	var body struct {
		Name string `json:"name"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	username := h.username(r)
	list := h.list(r.Context(), username)
	for i := range list {
		if list[i].DeviceID == id {
			list[i].Name = strings.TrimSpace(body.Name)
			if list[i].Name == "" {
				list[i].Name = list[i].DevID
			}
			list[i].UpdatedAt = time.Now().Format(time.RFC3339)
			if err := h.save(r.Context(), username, list); err != nil {
				WriteErr(w, 500, "internal", err.Error())
				return
			}
			// 同步 HA 设备名（尽力而为）：失败不影响本地别名，结果回传前端提示。
			haRenamed, haMsg := h.syncHAName(r.Context(), list[i], list[i].Name)
			slog.Info("device renamed", "user", username, "device", id, "name", list[i].Name, "ha_renamed", haRenamed, "ha", haMsg)
			WriteJSON(w, 200, struct {
				Device
				HARenamed bool   `json:"ha_renamed"`
				HAMsg     string `json:"ha_message"`
			}{list[i], haRenamed, haMsg})
			return
		}
	}
	WriteErr(w, 404, "not_found", "device not found")
}

// syncHAName 把别名写入 HA 设备注册表的 name_by_user（尽力而为）。
// 流程：WS config/device_registry/list 按 identifiers=["mobile_app","stickykee_<dev_id>"]
// 定位 HA 设备 → config/device_registry/update 写入 name_by_user。未配置实例/token、
// HA 不可达或 token 无管理员权限时返回 false 与中文原因。
func (h *Devices) syncHAName(ctx context.Context, dev Device, name string) (bool, string) {
	if h.manager == nil {
		return false, "服务未连接 HA"
	}
	// CallCommand 内部按当前用户个人 token 建连（id=0 取 active 实例）。
	raw, err := h.manager.CallCommand(ctx, 0, "config/device_registry/list", nil)
	if err != nil {
		return false, "无法连接 Home Assistant：" + err.Error()
	}
	var devs []struct {
		ID          string     `json:"id"`
		Identifiers [][]string `json:"identifiers"`
	}
	if json.Unmarshal(raw, &devs) != nil {
		return false, "HA 返回的设备注册表无法解析"
	}
	want := "stickykee_" + dev.DevID
	for _, d := range devs {
		for _, ident := range d.Identifiers {
			if len(ident) == 2 && ident[0] == "mobile_app" && ident[1] == want {
				if _, err := h.manager.CallCommand(ctx, 0, "config/device_registry/update", map[string]any{
					"device_id":    d.ID,
					"name_by_user": name,
				}); err != nil {
					if strings.Contains(err.Error(), "unauthorized") || strings.Contains(err.Error(), "only_admin") || strings.Contains(err.Error(), "not_admin") {
						return false, "HA 个人 token 需要管理员权限才能修改设备名"
					}
					return false, "HA 拒绝修改设备名：" + err.Error()
				}
				return true, ""
			}
		}
	}
	// HA 中不存在（尚未上报过位置或传感器，设备还没在 HA 注册）。
	return false, "HA 中暂无该设备（先在地图上更新一次位置或开启传感器上报后再改名即可同步）"
}

// Delete DELETE /devices/{device_id}  删除设备并同步移除 HA 中的对应设备。
// 本地注册记录始终删除；HA 侧经设备注册表移除 mobile_app 设备（与 HA UI 删除设备
// 同一 WS 命令），结果经 ha_removed/ha_message 回传供前端提示。
func (h *Devices) Delete(w http.ResponseWriter, r *http.Request) {
	id := chi.URLParam(r, "device_id")
	if id == "" {
		WriteErr(w, 400, "bad_request", "device_id required")
		return
	}
	username := h.username(r)
	list := h.list(r.Context(), username)
	out := list[:0]
	var found Device
	existed := false
	for _, d := range list {
		if d.DeviceID == id {
			found = d
			existed = true
			continue
		}
		out = append(out, d)
	}
	if !existed {
		WriteErr(w, 404, "not_found", "device not found")
		return
	}
	if err := h.save(r.Context(), username, out); err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	// 同步清理该设备的传感器配置与 mobile_app 注册信息，避免残留。
	h.clearDeviceSensors(r.Context(), username, id)
	// 设备删除后其 device_tracker 不再属于当前账号，清理自动关联，避免地图继续挂头像。
	clearDeviceTrackerLink(r.Context(), h.userPrefs, username, found.DevID)
	// 尽力移除 HA 中的 mobile_app 设备（device_tracker/传感器实体随设备一并消失）；
	// 失败不影响本地删除，结果回传前端提示。
	haRemoved, haMsg := h.removeHADevice(r.Context(), username, found)
	slog.Info("device deleted", "user", username, "device", id, "ha_removed", haRemoved, "ha", haMsg)
	WriteJSON(w, 200, map[string]any{
		"deleted":    true,
		"ha_removed": haRemoved,
		"ha_message": haMsg,
	})
}

// removeHADevice 从 HA 设备注册表移除本设备的 mobile_app 设备（尽力而为）。
// 流程：WS config/device_registry/list 按 identifiers=["mobile_app","stickykee_<dev_id>"]
// 定位 HA 设备 → 逐个 config/device_registry/remove_config_entry 摘除配置项
// （最后一个摘除后 HA 即删除该设备及其实体）。未配置实例/token、HA 不可达或
// token 无管理员权限时返回 false 与中文原因。
func (h *Devices) removeHADevice(ctx context.Context, username string, dev Device) (bool, string) {
	if h.manager == nil {
		return false, "服务未连接 HA"
	}
	// CallCommand 内部按当前用户个人 token 建连（id=0 取 active 实例）。
	raw, err := h.manager.CallCommand(ctx, 0, "config/device_registry/list", nil)
	if err != nil {
		return false, "无法连接 Home Assistant：" + err.Error()
	}
	var devs []struct {
		ID            string     `json:"id"`
		Name          string     `json:"name"`
		Identifiers   [][]string `json:"identifiers"`
		ConfigEntries []string   `json:"config_entries"`
	}
	if json.Unmarshal(raw, &devs) != nil {
		return false, "HA 返回的设备注册表无法解析"
	}
	want := "stickykee_" + dev.DevID
	haIdx := -1
	for i, d := range devs {
		for _, ident := range d.Identifiers {
			if len(ident) == 2 && ident[0] == "mobile_app" && ident[1] == want {
				haIdx = i
				break
			}
		}
		if haIdx >= 0 {
			break
		}
	}
	if haIdx < 0 {
		// HA 中不存在（此前已被删除或从未注册成功）——视为已移除。
		return true, ""
	}
	// 逐个摘除配置项；mobile_app 设备通常只挂一个（mobile_app 集成条目）。
	for _, entryID := range devs[haIdx].ConfigEntries {
		if _, err := h.manager.CallCommand(ctx, 0, "config/device_registry/remove_config_entry", map[string]any{
			"device_id":       devs[haIdx].ID,
			"config_entry_id": entryID,
		}); err != nil {
			if strings.Contains(err.Error(), "unauthorized") || strings.Contains(err.Error(), "only_admin") || strings.Contains(err.Error(), "not_admin") {
				return false, "HA 个人 token 需要管理员权限才能删除设备"
			}
			return false, "HA 拒绝删除设备：" + err.Error()
		}
	}
	return true, ""
}

// clearDeviceSensors 删除设备的 sensor_config 与 mobile_app_reg 项（按用户隔离）。
func (h *Devices) clearDeviceSensors(ctx context.Context, username, deviceID string) {
	if v := h.userPrefs.Get(ctx, username, "sensor_config"); v != "" {
		// 值类型混用（开关为布尔、_interval 为数字），按原始 JSON 解析才能安全删键
		var cfg map[string]map[string]json.RawMessage
		if json.Unmarshal([]byte(v), &cfg) == nil {
			if _, ok := cfg[deviceID]; ok {
				delete(cfg, deviceID)
				if b, err := json.Marshal(cfg); err == nil {
					_ = h.userPrefs.Set(ctx, username, "sensor_config", string(b))
				}
			}
		}
	}
	if v := h.userPrefs.Get(ctx, username, "mobile_app_reg"); v != "" {
		var regs map[string]mobileReg
		if json.Unmarshal([]byte(v), &regs) == nil {
			if _, ok := regs[deviceID]; ok {
				delete(regs, deviceID)
				if b, err := json.Marshal(regs); err == nil {
					_ = h.userPrefs.Set(ctx, username, "mobile_app_reg", string(b))
				}
			}
		}
	}
}
