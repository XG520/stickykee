package handler

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"strings"

	"golang.org/x/crypto/bcrypt"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/hub"
	"stickykee/server/internal/store"

	"github.com/go-chi/chi/v5"
)

// 用户头像与地图关联实体均存于用户级偏好（user_prefs），无需改表结构。
//   avatar            自定义头像 data URL（空串=未设置，前端回退默认图标）
//   avatar_entities   地图关联的人/设备实体 ID 数组（标记优先展示该用户头像）
const (
	avatarPrefKey     = "avatar"
	avatarEntitiesKey = "avatar_entities"
	// maxAvatarBytes 头像 data URL 最大长度（前端已压缩到 256px，正常远小于该值）。
	maxAvatarBytes = 512 * 1024
)

// userProfile 对外暴露的用户资料（不含任何凭据），供消息头像、地图标记与个人资料卡使用。
type userProfile struct {
	Username string   `json:"username"`
	IsAdmin  bool     `json:"is_admin"`
	Avatar   string   `json:"avatar"`
	Entities []string `json:"entities"`
}

// validAvatarEntity 校验关联实体：仅允许 person / device_tracker 域。
func validAvatarEntity(id string) bool {
	domain, obj, ok := strings.Cut(id, ".")
	return ok && obj != "" && (domain == "person" || domain == "device_tracker")
}

// readUserProfile 读取某用户的头像与关联实体（不存在时返回空值，不报错）。
func readUserProfile(ctx context.Context, prefs *store.UserPrefs, username string, isAdmin bool) userProfile {
	p := userProfile{Username: username, IsAdmin: isAdmin, Avatar: prefs.Get(ctx, username, avatarPrefKey), Entities: []string{}}
	if v := prefs.Get(ctx, username, avatarEntitiesKey); v != "" {
		var list []string
		if json.Unmarshal([]byte(v), &list) == nil {
			for _, id := range list {
				if validAvatarEntity(id) {
					p.Entities = append(p.Entities, id)
				}
			}
		}
	}
	return p
}

// Users 处理用户管理（仅管理员可用）。
type Users struct {
	repo      *store.UserRepo
	userPrefs *store.UserPrefs
	manager   *ha.Manager
	hb        *hub.Hub
}

// NewUsers 构造 handler。
func NewUsers(repo *store.UserRepo, userPrefs *store.UserPrefs, manager *ha.Manager, hb *hub.Hub) *Users {
	return &Users{repo: repo, userPrefs: userPrefs, manager: manager, hb: hb}
}

func (h *Users) requireAdmin(w http.ResponseWriter, r *http.Request) bool {
	return requireAdmin(w, r)
}

// List GET /users —— 列出全部用户（含各自地图 Key 使用策略）。
func (h *Users) List(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	list, err := h.repo.List(r.Context())
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	type view struct {
		ID             int64  `json:"id"`
		Username       string `json:"username"`
		IsAdmin        bool   `json:"is_admin"`
		CreatedAt      string `json:"created_at"`
		MapUseAdmin    bool   `json:"map_use_admin"`
		HasHAToken     bool   `json:"has_ha_token"`
		FinanceView    bool   `json:"finance_view"`
		FinanceOperate bool   `json:"finance_operate"`
	}
	out := make([]view, 0, len(list))
	for _, u := range list {
		mc := parseMapConfig(h.userPrefs.Get(r.Context(), u.Username, "map_config"))
		perm := ReadStoredFinancePerm(r.Context(), h.userPrefs, u.Username)
		out = append(out, view{
			ID:             u.ID,
			Username:       u.Username,
			IsAdmin:        u.IsAdmin,
			CreatedAt:      u.CreatedAt,
			MapUseAdmin:    boolVal(mc["use_admin"]),
			HasHAToken:     h.userPrefs.Get(r.Context(), u.Username, "ha_token") != "",
			FinanceView:    perm.Allows(false),
			FinanceOperate: perm.Operate,
		})
	}
	WriteJSON(w, 200, out)
}

// Profiles GET /users/profiles —— 全部登录用户可读的公开资料（头像 + 地图关联实体）。
// 消息头像、地图人员标记与个人资料卡都依赖这份数据；不返回邮箱、Token 等敏感字段。
func (h *Users) Profiles(w http.ResponseWriter, r *http.Request) {
	list, err := h.repo.List(r.Context())
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	out := make([]userProfile, 0, len(list))
	for _, u := range list {
		out = append(out, readUserProfile(r.Context(), h.userPrefs, u.Username, u.IsAdmin))
	}
	WriteJSON(w, 200, out)
}

// UpdateSelf PUT /users/me —— 当前登录用户修改自己的头像。
// 设备关联（avatar_entities）由自动关联流程维护，不再接受客户端手动指定实体。
// avatar 传空串表示清除头像。
func (h *Users) UpdateSelf(w http.ResponseWriter, r *http.Request) {
	username, ok := auth.User(r.Context())
	if !ok {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	var p struct {
		Avatar *string `json:"avatar"`
	}
	if err := DecodeBody(r, &p); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	if p.Avatar != nil {
		avatar := strings.TrimSpace(*p.Avatar)
		if avatar != "" && (!strings.HasPrefix(avatar, "data:image/") || len(avatar) > maxAvatarBytes) {
			WriteErr(w, 400, "bad_request", "avatar must be an image data URL no larger than 512KB")
			return
		}
		if err := h.userPrefs.Set(r.Context(), username, avatarPrefKey, avatar); err != nil {
			WriteErr(w, 500, "internal", err.Error())
			return
		}
	}
	isAdmin := false
	if u, err := h.repo.GetByUsername(r.Context(), username); err == nil {
		isAdmin = u.IsAdmin
	}
	profile := readUserProfile(r.Context(), h.userPrefs, username, isAdmin)
	// 头像可能影响其他用户看到的地图标记与消息头像：广播全部在线端刷新资料。
	if h.hb != nil {
		if b, err := json.Marshal(map[string]any{"type": "reload", "reason": "avatar"}); err == nil {
			h.hb.BroadcastAll(b)
		}
	}
	WriteJSON(w, 200, profile)
}

// AssociateDevice POST /users/me/associate-device —— 自动关联当前账号生成的 device_tracker。
// 登录后前端会调用；传感器上报也会在服务端补偿触发。关联成功后广播资料刷新，
// 让地图人员标记与人员信息卡立即使用该账号头像。
func (h *Users) AssociateDevice(w http.ResponseWriter, r *http.Request) {
	username, ok := auth.User(r.Context())
	if !ok {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	var body struct {
		InstanceID int64 `json:"instance_id"`
	}
	_ = DecodeBody(r, &body) // body 可省略；指定实例时按该实例解析，避免多实例下关联到错误的 HA
	rep := associateUserDevices(r.Context(), h.userPrefs, h.manager, username, body.InstanceID)
	if len(rep.EntityIDs) > 0 && h.hb != nil {
		if b, err := json.Marshal(map[string]any{"type": "reload", "reason": "avatar"}); err == nil {
			h.hb.BroadcastAll(b)
		}
	}
	WriteJSON(w, 200, rep)
}

// Create POST /users —— 创建用户，仅管理员。
func (h *Users) Create(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	var p struct {
		Username string `json:"username"`
		Password string `json:"password"`
		IsAdmin  bool   `json:"is_admin"`
	}
	if err := DecodeBody(r, &p); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	if p.Username == "" || len(p.Password) < minPasswordLen {
		WriteErr(w, 400, "bad_request", "username and password (>=6 chars) required")
		return
	}
	if strings.EqualFold(p.Username, AssistantUser) {
		WriteErr(w, 400, "reserved", "该用户名为系统保留（智家助手）")
		return
	}
	if p.Username == serverDeviceBackendUser {
		WriteErr(w, 400, "reserved", "该用户名为系统保留（服务端虚拟设备）")
		return
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(p.Password), bcrypt.DefaultCost)
	if err != nil {
		WriteErr(w, 500, "internal", "hash failed")
		return
	}
	u, err := h.repo.Create(r.Context(), p.Username, string(hash), p.IsAdmin)
	if err != nil {
		if err == store.ErrUserExists {
			WriteErr(w, 409, "user_exists", "username already exists")
			return
		}
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 201, u)
}

// Update PUT /users/{username} —— 重置密码 / 改组角色，仅管理员。
func (h *Users) Update(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	username := chi.URLParam(r, "username")
	var p struct {
		Password *string `json:"password"`
		IsAdmin  *bool   `json:"is_admin"`
	}
	if err := DecodeBody(r, &p); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	if p.Password != nil {
		if len(*p.Password) < minPasswordLen {
			WriteErr(w, 400, "bad_request", "password too short (>=6 chars)")
			return
		}
		hash, err := bcrypt.GenerateFromPassword([]byte(*p.Password), bcrypt.DefaultCost)
		if err != nil {
			WriteErr(w, 500, "internal", "hash failed")
			return
		}
		if err := h.repo.SetPassword(r.Context(), username, string(hash)); err != nil {
			WriteErr(w, 500, "internal", err.Error())
			return
		}
		// 改密后使该用户旧会话失效
		_ = h.repo.DeleteUserSessions(r.Context(), username)
	}
	if p.IsAdmin != nil {
		if err := h.protectLastAdmin(r, username, *p.IsAdmin); err != nil {
			WriteErr(w, 403, "forbidden", err.Error())
			return
		}
		if err := h.repo.SetIsAdmin(r.Context(), username, *p.IsAdmin); err != nil {
			WriteErr(w, 500, "internal", err.Error())
			return
		}
	}
	u, err := h.repo.GetByUsername(r.Context(), username)
	if err != nil {
		WriteErr(w, 404, "not_found", "user not found")
		return
	}
	WriteJSON(w, 200, u)
}

// SetMapPolicy PUT /users/{username}/map —— 管理员决定该用户高德 key 用谁的。
func (h *Users) SetMapPolicy(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	username := chi.URLParam(r, "username")
	var p struct {
		UseAdmin *bool `json:"use_admin"`
	}
	if err := DecodeBody(r, &p); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	if p.UseAdmin == nil {
		WriteErr(w, 400, "bad_request", "use_admin required")
		return
	}
	cur := map[string]any{}
	if v := h.userPrefs.Get(r.Context(), username, "map_config"); v != "" {
		_ = json.Unmarshal([]byte(v), &cur)
	}
	cur["use_admin"] = *p.UseAdmin
	b, _ := json.Marshal(cur)
	if err := h.userPrefs.Set(r.Context(), username, "map_config", string(b)); err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, map[string]any{"username": username, "use_admin": *p.UseAdmin})
}

// SetFinancePerm PUT /users/{username}/finance —— 管理员为该用户分配记账查看/操作权限。
// 操作权限隐含查看权限；管理员自身恒为全权限，不落库。
func (h *Users) SetFinancePerm(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	username := chi.URLParam(r, "username")
	if _, err := h.repo.GetByUsername(r.Context(), username); err != nil {
		WriteErr(w, 404, "not_found", "user not found")
		return
	}
	var p struct {
		View    *bool `json:"view"`
		Operate *bool `json:"operate"`
	}
	if err := DecodeBody(r, &p); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	cur := ReadStoredFinancePerm(r.Context(), h.userPrefs, username)
	if p.View != nil {
		cur.View = *p.View
	}
	if p.Operate != nil {
		cur.Operate = *p.Operate
	}
	if cur.Operate {
		cur.View = true
	}
	if err := WriteFinancePerm(r.Context(), h.userPrefs, username, cur); err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	// 权限变化即时生效：通知该用户在线端重新拉取登录态（前端据此隐藏/显示记账入口）。
	if h.hb != nil {
		if b, err := json.Marshal(map[string]any{"type": "reload", "reason": "finance_perm"}); err == nil {
			h.hb.BroadcastUser(username, b)
		}
	}
	slog.Info("admin set finance permission", "user", username, "view", cur.View, "operate", cur.Operate)
	WriteJSON(w, 200, map[string]any{
		"username": username,
		"view":     cur.View,
		"operate":  cur.Operate,
	})
}

// SetHAToken PUT /users/{username}/ha —— 管理员代配（或清除）该用户的 HA 个人 token。
// 修改后立即重建该用户的 HA 连接，无需重启服务器。
func (h *Users) SetHAToken(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	username := chi.URLParam(r, "username")
	if _, err := h.repo.GetByUsername(r.Context(), username); err != nil {
		WriteErr(w, 404, "not_found", "user not found")
		return
	}
	var p struct {
		Token string `json:"token"`
	}
	if err := DecodeBody(r, &p); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	// 粘贴板常带入首尾空格/换行：统一清理，避免 HA 401 难排查
	p.Token = strings.TrimSpace(p.Token)
	if err := h.userPrefs.Set(r.Context(), username, "ha_token", p.Token); err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	h.manager.InvalidateActive(r.Context(), username)
	// 通知该用户全部在线端（含降级连接的 APK）立即重连重建数据通道
	if h.hb != nil {
		if b, err := json.Marshal(map[string]any{"type": "reload", "reason": "ha_token"}); err == nil {
			h.hb.BroadcastUser(username, b)
		}
	}
	slog.Info("admin set ha token", "user", username, "configured", p.Token != "")
	WriteJSON(w, 200, map[string]any{
		"username":     username,
		"has_ha_token": p.Token != "",
	})
}

// Delete DELETE /users/{username} —— 删除用户，仅管理员；禁止删除最后一个管理员与自身。
func (h *Users) Delete(w http.ResponseWriter, r *http.Request) {
	if !h.requireAdmin(w, r) {
		return
	}
	username := chi.URLParam(r, "username")
	me, ok := auth.User(r.Context())
	if ok && me == username {
		WriteErr(w, 403, "forbidden", "cannot delete self")
		return
	}
	u, err := h.repo.GetByUsername(r.Context(), username)
	if err != nil {
		WriteErr(w, 404, "not_found", "user not found")
		return
	}
	if u.IsAdmin {
		n, err := h.repo.CountAdmins(r.Context())
		if err != nil {
			WriteErr(w, 500, "internal", err.Error())
			return
		}
		if n <= 1 {
			WriteErr(w, 403, "forbidden", "cannot delete the last admin")
			return
		}
	}
	if err := h.repo.Delete(r.Context(), username); err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	_ = h.repo.DeleteUserSessions(r.Context(), username)
	_ = h.userPrefs.DeleteUser(r.Context(), username)
	WriteJSON(w, 200, map[string]any{"ok": true})
}

// protectLastAdmin 在降级管理员前保护最后一个管理员。返回 error 表示应拒绝。
func (h *Users) protectLastAdmin(r *http.Request, username string, targetAdmin bool) error {
	if targetAdmin {
		return nil // 设为管理员无需保护
	}
	u, err := h.repo.GetByUsername(r.Context(), username)
	if err != nil || !u.IsAdmin {
		return nil // 该用户本就不是管理员
	}
	n, err := h.repo.CountAdmins(r.Context())
	if err != nil {
		return err
	}
	if n <= 1 {
		return errLastAdmin
	}
	return nil
}

var errLastAdmin = &errUnavailable{msg: "cannot demote the last admin"}

type errUnavailable struct{ msg string }

func (e *errUnavailable) Error() string { return e.msg }
