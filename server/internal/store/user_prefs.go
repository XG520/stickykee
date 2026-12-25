package store

import (
	"context"
	"database/sql"
	"errors"
	"strings"

	"stickykee/server/internal/secure"
)

// secretPrefKeys 需要静态加密落库的偏好键（长生命周期凭据）。
// 加密/解密在 Get/Set 内部透明完成，调用方（HA 管理器、各 handler）无需感知。
var secretPrefKeys = map[string]bool{
	"ha_token": true,
}

// sealedValuePrefix 与 secure.Keyring.SealText 的密文前缀保持一致，用于兼容历史明文。
const sealedValuePrefix = "v1:"

// UserPrefs 提供按用户隔离的个性化配置存取（theme/dashboard/map_config 等）。
// 数据存于 user_prefs 表，以 (username, key) 唯一。
type UserPrefs struct {
	db    *sql.DB
	vault *secure.Keyring
}

// NewUserPrefs 构造仓储。
func NewUserPrefs(db *sql.DB) *UserPrefs { return &UserPrefs{db: db} }

// SetVault 注入静态加密密钥环（路由组装阶段调用一次），此后 secretPrefKeys 中的
// 键在 Get/Set 时自动加解密。
func (r *UserPrefs) SetVault(v *secure.Keyring) { r.vault = v }

// openSecret 解开密文；历史明文原样返回以兼容旧数据；
// 有密文但密钥环不可用或校验失败时返回空串（视为未配置），不静默降级。
func (r *UserPrefs) openSecret(v string) string {
	if v == "" {
		return ""
	}
	if !strings.HasPrefix(strings.TrimSpace(v), sealedValuePrefix) {
		return v
	}
	if r.vault == nil || !r.vault.Ready() {
		return ""
	}
	plain, err := r.vault.OpenText(v)
	if err != nil {
		return ""
	}
	return plain
}

// Get 读取某用户某键的配置；不存在返回空串。
func (r *UserPrefs) Get(ctx context.Context, username, key string) string {
	var v string
	err := r.db.QueryRowContext(ctx,
		`SELECT value FROM user_prefs WHERE username=? AND key=?`, username, key).Scan(&v)
	if err != nil {
		return "" // sql.ErrNoRows 视为无配置
	}
	if secretPrefKeys[key] {
		return r.openSecret(v)
	}
	return v
}

// Set 写入/覆盖某用户某键的配置。凭据类键在落库前加密；
// 密钥环不可用时拒绝保存，绝不退化为明文存储。
func (r *UserPrefs) Set(ctx context.Context, username, key, value string) error {
	if secretPrefKeys[key] && strings.TrimSpace(value) != "" {
		if r.vault == nil || !r.vault.Ready() {
			return errors.New("服务端加密密钥未就绪，已拒绝明文保存凭据")
		}
		sealed, err := r.vault.SealText(value)
		if err != nil {
			return err
		}
		value = sealed
	}
	_, err := r.db.ExecContext(ctx,
		`INSERT INTO user_prefs(username, key, value) VALUES(?,?,?)
		 ON CONFLICT(username, key) DO UPDATE SET value=excluded.value`,
		username, key, value)
	return err
}

// DeleteUser 删除某用户的全部个性化配置（用户删除时调用）。
func (r *UserPrefs) DeleteUser(ctx context.Context, username string) error {
	_, err := r.db.ExecContext(ctx, `DELETE FROM user_prefs WHERE username=?`, username)
	return err
}

// AllForUser 列出某用户的全部个性化键值对。
// 用于扫描键名随设备 ID 动态变化的按设备隔离键（dashboard_apk_<deviceId> 布局 /
// dashboard_apk_cols_<deviceId> 列数）：这些键无法列入固定白名单，GET 时全量取出
// 后按前缀过滤返回前端。用户级偏好量级很小（数十键），全量扫描代价可忽略。
func (r *UserPrefs) AllForUser(ctx context.Context, username string) (map[string]string, error) {
	rows, err := r.db.QueryContext(ctx,
		`SELECT key, value FROM user_prefs WHERE username=?`, username)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var k, v string
		if err := rows.Scan(&k, &v); err != nil {
			return nil, err
		}
		out[k] = v
	}
	return out, nil
}
