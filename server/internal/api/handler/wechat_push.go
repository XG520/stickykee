package handler

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"html/template"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/diag"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

// WeChatPush 微信测试号模板消息推送：
//   - 用 appid + secret 换取并缓存 access_token（提前 5 分钟刷新，token 失效自动重取一次）；
//   - 向一个或多个 OpenID 发送模板消息，模板变量固定为 title / content；
//   - 可选 base_url：消息附带详情页链接（/detail?id=...），完整标题与正文保存在内存环形队列中；
//   - 配置（appid / secret / template_id / 接收者 / base_url / 推送密钥）保存在全局 prefs，
//     secret 与推送密钥落库前用 AES-256-GCM 加密，接口只回传「是否已配置」；
//   - 兼容 GET/POST /wxsend 直接调用，同时提供管理员接口 /api/v1/wechat/*；
//   - 可在积存金监控告警时同步推送（配置项 notify_monitor 开启后生效）。

const (
	wechatPushConfigKey       = "wechat_push_config"
	wechatAPIBase             = "https://api.weixin.qq.com"
	wechatTokenRefreshMargin  = 300 * time.Second
	wechatHTTPTimeout         = 15 * time.Second
	wechatMessageHistoryLimit = 200
	wechatDefaultTZ           = "Asia/Shanghai"
	wechatMaxTitleRunes       = 200
	wechatMaxContentRunes     = 4000
	wechatMaxReceivers        = 100
)

// wechatStoredConfig 落库配置。Secret / PushKey 字段存密文（v1: 前缀）或历史明文。
type wechatStoredConfig struct {
	AppID         string   `json:"appid"`
	Secret        string   `json:"secret,omitempty"`
	TemplateID    string   `json:"template_id"`
	Receivers     []string `json:"receivers,omitempty"`
	BaseURL       string   `json:"base_url,omitempty"`
	PushKey       string   `json:"push_key,omitempty"`
	NotifyMonitor bool     `json:"notify_monitor,omitempty"`
}

// wechatResolvedConfig 解密后的运行期配置（只在内存中使用，不回传）。
type wechatResolvedConfig struct {
	AppID         string
	Secret        string
	TemplateID    string
	Receivers     []string
	BaseURL       string
	PushKey       string
	NotifyMonitor bool
}

// wechatConfigView 管理接口返回的配置视图：凭据只回传是否已配置。
type wechatConfigView struct {
	AppID         string   `json:"appid"`
	TemplateID    string   `json:"template_id"`
	Receivers     []string `json:"receivers"`
	BaseURL       string   `json:"base_url"`
	NotifyMonitor bool     `json:"notify_monitor"`
	HasSecret     bool     `json:"has_secret"`
	HasPushKey    bool     `json:"has_push_key"`
	Configured    bool     `json:"configured"`
}

type wechatToken struct {
	value     string
	expiresAt time.Time
}

type wechatMessage struct {
	ID        string
	Title     string
	Content   string
	CreatedAt time.Time
	TZ        string
}

type wechatAPIResp struct {
	ErrCode     int    `json:"errcode"`
	ErrMsg      string `json:"errmsg"`
	AccessToken string `json:"access_token"`
	ExpiresIn   int    `json:"expires_in"`
}

// WeChatPush 微信模板消息推送服务。
type WeChatPush struct {
	repo   *store.InstanceRepo
	vault  *secure.Keyring
	auth   auth.Option
	client *http.Client
	log    *slog.Logger

	tokMu  sync.Mutex
	tokens map[string]wechatToken

	msgMu    sync.Mutex
	messages map[string]*wechatMessage
	msgOrder []string
}

// NewWeChatPush 构造推送服务。auth 用于 /wxsend 使用服务端已存配置时校验管理员令牌。
func NewWeChatPush(repo *store.InstanceRepo, vault *secure.Keyring, authOpt auth.Option) *WeChatPush {
	return &WeChatPush{
		repo:     repo,
		vault:    vault,
		auth:     authOpt,
		client:   &http.Client{Timeout: wechatHTTPTimeout},
		log:      slog.Default(),
		tokens:   map[string]wechatToken{},
		messages: map[string]*wechatMessage{},
	}
}

// wechatPushError 带 HTTP 状态与业务码的推送错误。
type wechatPushError struct {
	Status int
	Code   string
	Msg    string
	WxCode int
}

func (e *wechatPushError) Error() string { return e.Msg }

func newWeChatErr(status int, code, msg string) *wechatPushError {
	return &wechatPushError{Status: status, Code: code, Msg: msg}
}

func writeWeChatAPIErr(w http.ResponseWriter, err error) {
	var pe *wechatPushError
	if errors.As(err, &pe) {
		WriteErr(w, pe.Status, pe.Code, pe.Msg)
		return
	}
	WriteErr(w, 500, "internal", err.Error())
}

// ---------------------------------------------------------------- 配置读写

func (p *WeChatPush) readStoredConfig(ctx context.Context) (wechatStoredConfig, error) {
	raw, err := p.repo.GetPref(ctx, wechatPushConfigKey)
	if err != nil {
		return wechatStoredConfig{}, err
	}
	var cfg wechatStoredConfig
	if strings.TrimSpace(raw) != "" {
		if err := json.Unmarshal([]byte(raw), &cfg); err != nil {
			return wechatStoredConfig{}, errors.New("微信推送配置已损坏，请重新保存")
		}
	}
	return cfg, nil
}

// loadConfig 读取并解密配置，同时返回原始落库值（用于判断密文/历史明文与已配置状态）。
func (p *WeChatPush) loadConfig(ctx context.Context) (wechatResolvedConfig, wechatStoredConfig, error) {
	stored, err := p.readStoredConfig(ctx)
	if err != nil {
		return wechatResolvedConfig{}, stored, err
	}
	res := wechatResolvedConfig{
		AppID:         strings.TrimSpace(stored.AppID),
		Secret:        openSecret(p.vault, stored.Secret),
		TemplateID:    strings.TrimSpace(stored.TemplateID),
		Receivers:     normalizeWeChatReceivers(stored.Receivers),
		BaseURL:       strings.TrimRight(strings.TrimSpace(stored.BaseURL), "/"),
		PushKey:       openSecret(p.vault, stored.PushKey),
		NotifyMonitor: stored.NotifyMonitor,
	}
	return res, stored, nil
}

func buildWeChatConfigView(stored wechatStoredConfig) wechatConfigView {
	receivers := normalizeWeChatReceivers(stored.Receivers)
	if receivers == nil {
		receivers = []string{}
	}
	hasSecret := strings.TrimSpace(stored.Secret) != ""
	hasPushKey := strings.TrimSpace(stored.PushKey) != ""
	return wechatConfigView{
		AppID:         strings.TrimSpace(stored.AppID),
		TemplateID:    strings.TrimSpace(stored.TemplateID),
		Receivers:     receivers,
		BaseURL:       strings.TrimRight(strings.TrimSpace(stored.BaseURL), "/"),
		NotifyMonitor: stored.NotifyMonitor,
		HasSecret:     hasSecret,
		HasPushKey:    hasPushKey,
		Configured: strings.TrimSpace(stored.AppID) != "" && hasSecret &&
			strings.TrimSpace(stored.TemplateID) != "" && len(receivers) > 0,
	}
}

// Config GET /api/v1/wechat/config 管理员读取配置（凭据只回传是否已配置）。
func (p *WeChatPush) Config(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可查看微信推送配置")
		return
	}
	stored, err := p.readStoredConfig(r.Context())
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, buildWeChatConfigView(stored))
}

// UpdateConfig PUT /api/v1/wechat/config 管理员保存配置。
// secret / push_key 传空表示保留原值，clear_secret / clear_push_key 明确清除；
// 非空凭据落库前加密，密钥环不可用时拒绝保存，绝不退化为明文。
func (p *WeChatPush) UpdateConfig(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可修改微信推送配置")
		return
	}
	var body struct {
		AppID         *string         `json:"appid"`
		Secret        *string         `json:"secret"`
		TemplateID    *string         `json:"template_id"`
		Receivers     json.RawMessage `json:"receivers"`
		BaseURL       *string         `json:"base_url"`
		NotifyMonitor *bool           `json:"notify_monitor"`
		PushKey       *string         `json:"push_key"`
		ClearSecret   bool            `json:"clear_secret"`
		ClearPushKey  bool            `json:"clear_push_key"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	ctx := r.Context()
	stored, err := p.readStoredConfig(ctx)
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	if body.AppID != nil {
		stored.AppID = strings.TrimSpace(*body.AppID)
	}
	if body.TemplateID != nil {
		stored.TemplateID = strings.TrimSpace(*body.TemplateID)
	}
	if len(body.Receivers) > 0 && string(body.Receivers) != "null" {
		receivers, perr := parseWeChatReceiversRaw(body.Receivers)
		if perr != nil {
			WriteErr(w, 400, "bad_request", perr.Error())
			return
		}
		stored.Receivers = receivers
	}
	if body.BaseURL != nil {
		base := strings.TrimRight(strings.TrimSpace(*body.BaseURL), "/")
		if err := wechatBaseURLError(base); err != nil {
			WriteErr(w, 400, "bad_base_url", err.Error())
			return
		}
		stored.BaseURL = base
	}
	if body.NotifyMonitor != nil {
		stored.NotifyMonitor = *body.NotifyMonitor
	}
	// secret：clear 优先；新值非空则加密；否则保留原值并把历史明文迁移为密文。
	switch {
	case body.ClearSecret:
		stored.Secret = ""
	case body.Secret != nil && strings.TrimSpace(*body.Secret) != "":
		sealed, serr := sealSecret(p.vault, strings.TrimSpace(*body.Secret))
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.Secret = sealed
	case stored.Secret != "" && !isSealedValue(stored.Secret):
		sealed, serr := sealSecret(p.vault, stored.Secret)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.Secret = sealed
	}
	// push_key：同样加密保存；为空保留，clear 清除。
	switch {
	case body.ClearPushKey:
		stored.PushKey = ""
	case body.PushKey != nil && strings.TrimSpace(*body.PushKey) != "":
		key := strings.TrimSpace(*body.PushKey)
		if err := wechatPushKeyError(key); err != nil {
			WriteErr(w, 400, "bad_request", err.Error())
			return
		}
		sealed, serr := sealSecret(p.vault, key)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.PushKey = sealed
	case stored.PushKey != "" && !isSealedValue(stored.PushKey):
		sealed, serr := sealSecret(p.vault, stored.PushKey)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.PushKey = sealed
	}
	if err := validateWeChatStoredConfig(&stored); err != nil {
		WriteErr(w, 400, "bad_request", err.Error())
		return
	}
	raw, err := json.Marshal(stored)
	if err != nil {
		WriteErr(w, 500, "internal", "保存微信推送配置失败")
		return
	}
	if err := p.repo.SetPref(ctx, wechatPushConfigKey, string(raw)); err != nil {
		WriteErr(w, 500, "internal", "保存微信推送配置失败："+err.Error())
		return
	}
	WriteJSON(w, 200, buildWeChatConfigView(stored))
}

func validateWeChatStoredConfig(cfg *wechatStoredConfig) error {
	if len(cfg.AppID) > 64 || hasWeChatControlOrSpace(cfg.AppID) {
		return errors.New("appid 格式不正确")
	}
	if len(cfg.TemplateID) > 128 || hasWeChatControlOrSpace(cfg.TemplateID) {
		return errors.New("template_id 格式不正确")
	}
	if strings.TrimSpace(cfg.Secret) != "" && len(cfg.Secret) > 512 {
		return errors.New("secret 长度超出限制")
	}
	cfg.Receivers = normalizeWeChatReceivers(cfg.Receivers)
	if len(cfg.Receivers) > wechatMaxReceivers {
		return fmt.Errorf("接收者数量不能超过 %d 个", wechatMaxReceivers)
	}
	for _, id := range cfg.Receivers {
		if len(id) > 128 || hasWeChatControlOrSpace(id) {
			return errors.New("接收者 OpenID 格式不正确")
		}
	}
	if strings.TrimSpace(cfg.BaseURL) != "" {
		if err := wechatBaseURLError(cfg.BaseURL); err != nil {
			return err
		}
	}
	if cfg.PushKey != "" {
		// 历史明文或已加密值都只按长度做上限校验，明文强度在保存时校验。
		if len(cfg.PushKey) > 4096 {
			return errors.New("推送密钥长度超出限制")
		}
	}
	return nil
}

func wechatPushKeyError(key string) error {
	if utf8.RuneCountInString(key) < 8 {
		return errors.New("推送密钥至少 8 个字符")
	}
	if utf8.RuneCountInString(key) > 128 {
		return errors.New("推送密钥最多 128 个字符")
	}
	if hasWeChatControlOrSpace(key) {
		return errors.New("推送密钥不能包含空白字符")
	}
	return nil
}

func hasWeChatControlOrSpace(s string) bool {
	for _, r := range s {
		if unicode.IsSpace(r) || unicode.IsControl(r) {
			return true
		}
	}
	return false
}

// wechatBaseURLError 校验详情页 Base URL：公网必须 https，内网/本地允许 http。
func wechatBaseURLError(raw string) error {
	s := strings.TrimSpace(raw)
	if s == "" {
		return nil
	}
	u, err := url.Parse(s)
	if err != nil || u.Host == "" {
		return errors.New("Base URL 格式不正确")
	}
	if u.User != nil {
		return errors.New("Base URL 不能内嵌账号密码")
	}
	switch u.Scheme {
	case "https":
	case "http":
		if !isPrivateHost(u.Hostname()) {
			return errors.New("公网 Base URL 必须使用 https")
		}
	default:
		return errors.New("Base URL 必须以 http:// 或 https:// 开头")
	}
	if u.RawQuery != "" || u.Fragment != "" {
		return errors.New("Base URL 不能包含查询参数或锚点")
	}
	return nil
}

// ---------------------------------------------------------------- 接收者解析

func normalizeWeChatReceivers(in []string) []string {
	seen := make(map[string]bool, len(in))
	out := make([]string, 0, len(in))
	for _, raw := range in {
		v := strings.TrimSpace(raw)
		if v == "" || seen[v] {
			continue
		}
		seen[v] = true
		out = append(out, v)
	}
	return out
}

// parseWeChatReceiverString 按逗号 / 分号 / 空白拆分多个 OpenID。
func parseWeChatReceiverString(s string) []string {
	fields := strings.FieldsFunc(s, func(r rune) bool {
		return r == ',' || r == '，' || r == ';' || r == '；' || unicode.IsSpace(r)
	})
	return normalizeWeChatReceivers(fields)
}

// parseWeChatReceiversRaw 解析 JSON 中的接收者：支持字符串（逗号分隔）与字符串数组。
func parseWeChatReceiversRaw(raw json.RawMessage) ([]string, error) {
	s := strings.TrimSpace(string(raw))
	if s == "" || s == "null" {
		return nil, nil
	}
	if strings.HasPrefix(s, "[") {
		var arr []string
		if err := json.Unmarshal(raw, &arr); err != nil {
			return nil, errors.New("接收者列表格式错误（应为字符串数组）")
		}
		return normalizeWeChatReceivers(arr), nil
	}
	var str string
	if err := json.Unmarshal(raw, &str); err != nil {
		return nil, errors.New("接收者格式错误（应为字符串或字符串数组）")
	}
	return parseWeChatReceiverString(str), nil
}

// ---------------------------------------------------------------- access_token 缓存

func wechatTokenCacheKey(appid, secret string) string {
	sum := sha256.Sum256([]byte(appid + "\x00" + secret))
	return hex.EncodeToString(sum[:])
}

// wechatTransportErrText 去掉 *url.Error 里带 query 的 URL（可能含 secret / access_token）。
func wechatTransportErrText(err error) string {
	var uerr *url.Error
	if errors.As(err, &uerr) && uerr.Err != nil {
		err = uerr.Err
	}
	return diag.SanitizeCredentials(err.Error())
}

// accessToken 取缓存的 access_token；force=true 时忽略缓存重新获取。
// 缓存 key 用 appid+secret 的哈希，避免在内存索引里保留明文 secret。
func (p *WeChatPush) accessToken(ctx context.Context, appid, secret string, force bool) (string, error) {
	key := wechatTokenCacheKey(appid, secret)
	p.tokMu.Lock()
	defer p.tokMu.Unlock()
	if !force {
		if t, ok := p.tokens[key]; ok && time.Now().Before(t.expiresAt) {
			return t.value, nil
		}
	}
	q := url.Values{}
	q.Set("grant_type", "client_credential")
	q.Set("appid", appid)
	q.Set("secret", secret)
	u := wechatAPIBase + "/cgi-bin/token?" + q.Encode()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return "", newWeChatErr(502, "wechat_error", "构造微信接口请求失败")
	}
	resp, err := p.client.Do(req)
	if err != nil {
		return "", newWeChatErr(502, "wechat_unreachable", "请求微信接口失败："+wechatTransportErrText(err))
	}
	defer resp.Body.Close()
	data, rerr := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if rerr != nil {
		return "", newWeChatErr(502, "wechat_error", "读取微信接口响应失败")
	}
	if resp.StatusCode != http.StatusOK {
		return "", newWeChatErr(502, "wechat_http", fmt.Sprintf("微信接口返回 HTTP %d", resp.StatusCode))
	}
	var out wechatAPIResp
	if err := json.Unmarshal(data, &out); err != nil {
		return "", newWeChatErr(502, "wechat_bad_response", "微信接口返回格式异常")
	}
	if out.ErrCode != 0 {
		msg := diag.SanitizeCredentials(out.ErrMsg)
		return "", &wechatPushError{
			Status: 502,
			Code:   "wechat_error",
			Msg:    fmt.Sprintf("获取 access_token 失败（errcode=%d）：%s", out.ErrCode, msg),
			WxCode: out.ErrCode,
		}
	}
	if strings.TrimSpace(out.AccessToken) == "" {
		return "", newWeChatErr(502, "wechat_bad_response", "微信接口未返回 access_token")
	}
	ttl := time.Duration(out.ExpiresIn) * time.Second
	if ttl <= 0 {
		ttl = 7200 * time.Second
	}
	refresh := ttl - wechatTokenRefreshMargin
	if refresh < ttl/2 {
		refresh = ttl / 2
	}
	p.tokens[key] = wechatToken{value: out.AccessToken, expiresAt: time.Now().Add(refresh)}
	return out.AccessToken, nil
}

func (p *WeChatPush) invalidateToken(appid, secret string) {
	p.tokMu.Lock()
	delete(p.tokens, wechatTokenCacheKey(appid, secret))
	p.tokMu.Unlock()
}

// isWeChatTokenInvalidCode 判断微信返回码是否属于 access_token 失效，需要重取后重试一次。
func isWeChatTokenInvalidCode(code int) bool {
	return code == 40001 || code == 40014 || code == 42001
}

// ---------------------------------------------------------------- 发送

// WeChatSendRequest 一次发送的输入。AppID/Secret 为空时使用服务端已保存配置。
type WeChatSendRequest struct {
	Title      string
	Content    string
	AppID      string
	Secret     string
	TemplateID string
	Receivers  []string
	BaseURL    string
	TZ         string
}

// WeChatSendFailure 单个接收者的失败信息。
type WeChatSendFailure struct {
	OpenID  string `json:"openid"`
	ErrCode int    `json:"errcode"`
	ErrMsg  string `json:"errmsg"`
}

// WeChatSendResult 发送结果（全部接收者均失败时返回错误，不返回本结构）。
type WeChatSendResult struct {
	Sent      int                 `json:"sent"`
	Total     int                 `json:"total"`
	MessageID string              `json:"message_id,omitempty"`
	DetailURL string              `json:"detail_url,omitempty"`
	Failed    []WeChatSendFailure `json:"failed,omitempty"`
}

// Send 发送一条模板消息到全部接收者。
// 请求未带 appid/secret 时使用服务端配置；带了则按请求内凭据直连微信（此时 template_id 与接收者必填）。
func (p *WeChatPush) Send(ctx context.Context, in WeChatSendRequest) (*WeChatSendResult, error) {
	title := strings.TrimSpace(in.Title)
	content := strings.TrimSpace(in.Content)
	if title == "" {
		return nil, newWeChatErr(400, "bad_request", "title 不能为空")
	}
	if content == "" {
		return nil, newWeChatErr(400, "bad_request", "content 不能为空")
	}
	if utf8.RuneCountInString(title) > wechatMaxTitleRunes {
		return nil, newWeChatErr(400, "bad_request", fmt.Sprintf("title 最多 %d 个字符", wechatMaxTitleRunes))
	}
	if utf8.RuneCountInString(content) > wechatMaxContentRunes {
		return nil, newWeChatErr(400, "bad_request", fmt.Sprintf("content 最多 %d 个字符", wechatMaxContentRunes))
	}

	appid := strings.TrimSpace(in.AppID)
	secret := strings.TrimSpace(in.Secret)
	templateID := strings.TrimSpace(in.TemplateID)
	receivers := normalizeWeChatReceivers(in.Receivers)
	baseURL := strings.TrimRight(strings.TrimSpace(in.BaseURL), "/")
	tz := strings.TrimSpace(in.TZ)

	direct := appid != "" || secret != ""
	if direct {
		if appid == "" || secret == "" {
			return nil, newWeChatErr(400, "bad_request", "appid 与 secret 必须同时提供")
		}
		if templateID == "" {
			return nil, newWeChatErr(400, "bad_request", "template_id 不能为空")
		}
		if len(receivers) == 0 {
			return nil, newWeChatErr(400, "bad_request", "userid（接收者 OpenID）不能为空")
		}
		if err := wechatBaseURLError(baseURL); err != nil {
			return nil, newWeChatErr(400, "bad_base_url", err.Error())
		}
	} else {
		cfg, stored, err := p.loadConfig(ctx)
		if err != nil {
			return nil, newWeChatErr(500, "internal", err.Error())
		}
		if strings.TrimSpace(stored.Secret) != "" && cfg.Secret == "" {
			return nil, newWeChatErr(500, "secure_unavailable", "微信推送 Secret 无法解密（服务端加密密钥不可用），请重新保存")
		}
		if strings.TrimSpace(stored.PushKey) != "" && cfg.PushKey == "" {
			return nil, newWeChatErr(500, "secure_unavailable", "微信推送密钥无法解密（服务端加密密钥不可用），请重新保存")
		}
		appid = cfg.AppID
		secret = cfg.Secret
		if templateID == "" {
			templateID = cfg.TemplateID
		}
		if len(receivers) == 0 {
			receivers = cfg.Receivers
		}
		if baseURL == "" {
			baseURL = cfg.BaseURL
		}
		if appid == "" || secret == "" || templateID == "" || len(receivers) == 0 {
			return nil, newWeChatErr(400, "not_configured", "微信推送尚未配置（需要 appid、secret、template_id 与接收者）")
		}
	}
	if err := wechatBaseURLError(baseURL); err != nil {
		return nil, newWeChatErr(400, "bad_base_url", err.Error())
	}
	if len(receivers) > wechatMaxReceivers {
		return nil, newWeChatErr(400, "bad_request", fmt.Sprintf("接收者数量不能超过 %d 个", wechatMaxReceivers))
	}
	for _, id := range receivers {
		if len(id) > 128 || hasWeChatControlOrSpace(id) {
			return nil, newWeChatErr(400, "bad_request", "接收者 OpenID 格式不正确")
		}
	}
	if tz == "" || len(tz) > 64 {
		tz = wechatDefaultTZ
	}

	msgID := newWeChatMessageID()
	detailURL := ""
	if baseURL != "" {
		detailURL = baseURL + "/detail?id=" + url.QueryEscape(msgID)
	}

	token, err := p.accessToken(ctx, appid, secret, false)
	if err != nil {
		return nil, err
	}
	result := &WeChatSendResult{Total: len(receivers)}
	var lastErr error
	for _, openid := range receivers {
		code, errmsg, serr := p.sendTemplate(ctx, token, openid, templateID, title, content, detailURL)
		if serr == nil && isWeChatTokenInvalidCode(code) {
			// access_token 失效：清缓存重取后重试一次（每个接收者最多重试一次）。
			p.invalidateToken(appid, secret)
			if token, serr = p.accessToken(ctx, appid, secret, true); serr == nil {
				code, errmsg, serr = p.sendTemplate(ctx, token, openid, templateID, title, content, detailURL)
			}
		}
		if serr != nil {
			msg := diag.SanitizeCredentials(serr.Error())
			result.Failed = append(result.Failed, WeChatSendFailure{OpenID: openid, ErrCode: -1, ErrMsg: msg})
			lastErr = serr
			continue
		}
		if code != 0 {
			msg := diag.SanitizeCredentials(errmsg)
			result.Failed = append(result.Failed, WeChatSendFailure{OpenID: openid, ErrCode: code, ErrMsg: msg})
			lastErr = &wechatPushError{
				Status: 502,
				Code:   "wechat_error",
				Msg:    fmt.Sprintf("微信接口返回错误（errcode=%d）：%s", code, msg),
				WxCode: code,
			}
			continue
		}
		result.Sent++
	}
	if result.Sent == 0 {
		if lastErr != nil {
			return nil, lastErr
		}
		return nil, newWeChatErr(502, "wechat_error", "微信消息发送失败")
	}
	result.MessageID = msgID
	result.DetailURL = detailURL
	p.storeMessage(&wechatMessage{ID: msgID, Title: title, Content: content, CreatedAt: time.Now(), TZ: tz})
	return result, nil
}

// sendTemplate 向单个 OpenID 调用模板消息接口。返回 (errcode, errmsg, 传输/解析错误)。
func (p *WeChatPush) sendTemplate(ctx context.Context, token, openid, templateID, title, content, jumpURL string) (int, string, error) {
	payload := map[string]any{
		"touser":      openid,
		"template_id": templateID,
		"data": map[string]any{
			"title":   map[string]string{"value": title},
			"content": map[string]string{"value": content},
		},
	}
	if jumpURL != "" {
		payload["url"] = jumpURL
	}
	body, err := json.Marshal(payload)
	if err != nil {
		return 0, "", errors.New("构造消息内容失败")
	}
	u := wechatAPIBase + "/cgi-bin/message/template/send?access_token=" + url.QueryEscape(token)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, u, bytes.NewReader(body))
	if err != nil {
		return 0, "", errors.New("构造微信接口请求失败")
	}
	req.Header.Set("Content-Type", "application/json; charset=utf-8")
	resp, err := p.client.Do(req)
	if err != nil {
		return 0, "", errors.New("请求微信接口失败：" + wechatTransportErrText(err))
	}
	defer resp.Body.Close()
	data, rerr := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if rerr != nil {
		return 0, "", errors.New("读取微信接口响应失败")
	}
	if resp.StatusCode != http.StatusOK {
		return 0, "", fmt.Errorf("微信接口返回 HTTP %d", resp.StatusCode)
	}
	var out wechatAPIResp
	if err := json.Unmarshal(data, &out); err != nil {
		return 0, "", errors.New("微信接口返回格式异常")
	}
	return out.ErrCode, out.ErrMsg, nil
}

// PushAlert 供监控告警等后台链路调用：仅当配置启用 notify_monitor 且凭据齐全时推送。
func (p *WeChatPush) PushAlert(ctx context.Context, title, content string) (bool, error) {
	cfg, _, err := p.loadConfig(ctx)
	if err != nil {
		return false, err
	}
	if !cfg.NotifyMonitor || cfg.AppID == "" || cfg.Secret == "" || cfg.TemplateID == "" || len(cfg.Receivers) == 0 {
		return false, nil
	}
	if _, err := p.Send(ctx, WeChatSendRequest{Title: title, Content: content}); err != nil {
		return false, err
	}
	return true, nil
}

// ---------------------------------------------------------------- 消息详情

func newWeChatMessageID() string {
	b := make([]byte, 12)
	if _, err := rand.Read(b); err != nil {
		return strconv.FormatInt(time.Now().UnixNano(), 36)
	}
	return hex.EncodeToString(b)
}

func (p *WeChatPush) storeMessage(msg *wechatMessage) {
	p.msgMu.Lock()
	defer p.msgMu.Unlock()
	if p.messages == nil {
		p.messages = map[string]*wechatMessage{}
	}
	p.messages[msg.ID] = msg
	p.msgOrder = append(p.msgOrder, msg.ID)
	for len(p.msgOrder) > wechatMessageHistoryLimit {
		oldest := p.msgOrder[0]
		p.msgOrder = p.msgOrder[1:]
		delete(p.messages, oldest)
	}
}

func (p *WeChatPush) getMessage(id string) (wechatMessage, bool) {
	p.msgMu.Lock()
	defer p.msgMu.Unlock()
	m, ok := p.messages[id]
	if !ok {
		return wechatMessage{}, false
	}
	return *m, true
}

var wechatDetailTmpl = template.Must(template.New("wechat_detail").Parse(`<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>{{if .Found}}{{.Title}}{{else}}消息不存在{{end}}</title>
<style>
:root{color-scheme:light dark}
*{box-sizing:border-box}
body{margin:0;padding:24px 16px;background:#f5f6f8;color:#1f2329;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;line-height:1.7}
.card{max-width:640px;margin:0 auto;background:#fff;border-radius:16px;box-shadow:0 6px 24px rgba(0,0,0,.06);padding:24px}
.title{margin:0 0 8px;font-size:20px;font-weight:600;word-break:break-word}
.time{margin:0 0 18px;font-size:13px;color:#8a919f}
.content{white-space:pre-wrap;word-break:break-word;font-size:15px}
.empty{text-align:center;color:#8a919f;padding:32px 0}
@media (prefers-color-scheme:dark){body{background:#111318;color:#e6e8eb}.card{background:#1c1f26;box-shadow:none}}
</style>
</head>
<body>
<main class="card">
{{if .Found}}
<h1 class="title">{{.Title}}</h1>
<p class="time">{{.Time}}</p>
<div class="content">{{.Content}}</div>
{{else}}
<div class="empty">消息不存在或已过期</div>
{{end}}
</main>
</body>
</html>`))

// Detail GET /detail?id=... 消息详情页（公开：微信内打开链接时不带登录态；ID 为随机 96-bit，不可枚举）。
func (p *WeChatPush) Detail(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	data := struct {
		Found   bool
		Title   string
		Content string
		Time    string
	}{}
	if id != "" {
		if msg, ok := p.getMessage(id); ok {
			data.Found = true
			data.Title = msg.Title
			data.Content = msg.Content
			loc := wechatLocation(msg.TZ)
			data.Time = msg.CreatedAt.In(loc).Format("2006-01-02 15:04:05 MST")
		}
	}
	if !data.Found {
		w.WriteHeader(http.StatusNotFound)
	}
	_ = wechatDetailTmpl.Execute(w, data)
}

// wechatLocation 解析时区名；失败时兼容 UTC+8 / +8 形式，最终回退东八区。
func wechatLocation(tz string) *time.Location {
	s := strings.TrimSpace(tz)
	if s == "" {
		s = wechatDefaultTZ
	}
	if loc, err := time.LoadLocation(s); err == nil {
		return loc
	}
	upper := strings.ToUpper(s)
	rest := strings.TrimPrefix(strings.TrimPrefix(upper, "UTC"), "GMT")
	rest = strings.TrimSpace(rest)
	if rest != "" {
		sign := 1
		switch {
		case strings.HasPrefix(rest, "-"):
			sign = -1
			rest = rest[1:]
		case strings.HasPrefix(rest, "+"):
			rest = rest[1:]
		}
		hours, mins := 0, 0
		var perr error
		if strings.Contains(rest, ":") {
			parts := strings.SplitN(rest, ":", 2)
			hours, perr = strconv.Atoi(parts[0])
			if perr == nil {
				mins, perr = strconv.Atoi(parts[1])
			}
		} else {
			hours, perr = strconv.Atoi(rest)
		}
		if perr == nil && hours >= 0 && hours <= 14 && mins >= 0 && mins <= 59 {
			offset := sign * (hours*3600 + mins*60)
			return time.FixedZone("UTC"+rest, offset)
		}
	}
	return time.FixedZone("UTC+8", 8*3600)
}

// ---------------------------------------------------------------- /wxsend 兼容入口

type wxSendParams struct {
	Title      string
	Content    string
	AppID      string
	Secret     string
	TemplateID string
	BaseURL    string
	TZ         string
	Key        string
	Receivers  []string
}

func bearerFromAuthorization(h string) string {
	const prefix = "Bearer "
	if strings.HasPrefix(h, prefix) {
		return strings.TrimSpace(h[len(prefix):])
	}
	return ""
}

// parseWXSendParams 解析 GET query / POST form / POST JSON。
func parseWXSendParams(r *http.Request) (*wxSendParams, error) {
	out := &wxSendParams{}
	ct := strings.ToLower(r.Header.Get("Content-Type"))
	if r.Method == http.MethodPost && strings.Contains(ct, "application/json") {
		var body struct {
			Title      string          `json:"title"`
			Content    string          `json:"content"`
			AppID      string          `json:"appid"`
			Secret     string          `json:"secret"`
			TemplateID string          `json:"template_id"`
			UserID     json.RawMessage `json:"userid"`
			Receivers  json.RawMessage `json:"receivers"`
			BaseURL    string          `json:"base_url"`
			TZ         string          `json:"tz"`
			Key        string          `json:"key"`
			PushKey    string          `json:"push_key"`
		}
		if err := DecodeBody(r, &body); err != nil {
			return nil, errors.New("请求体格式错误")
		}
		out.Title = body.Title
		out.Content = body.Content
		out.AppID = body.AppID
		out.Secret = body.Secret
		out.TemplateID = body.TemplateID
		out.BaseURL = body.BaseURL
		out.TZ = body.TZ
		out.Key = body.Key
		if out.Key == "" {
			out.Key = body.PushKey
		}
		recs := []string{}
		if len(body.UserID) > 0 {
			list, err := parseWeChatReceiversRaw(body.UserID)
			if err != nil {
				return nil, errors.New("userid 格式错误")
			}
			recs = append(recs, list...)
		}
		if len(body.Receivers) > 0 {
			list, err := parseWeChatReceiversRaw(body.Receivers)
			if err != nil {
				return nil, errors.New("receivers 格式错误")
			}
			recs = append(recs, list...)
		}
		out.Receivers = normalizeWeChatReceivers(recs)
		return out, nil
	}
	if err := r.ParseForm(); err != nil {
		return nil, errors.New("请求参数格式错误")
	}
	out.Title = r.FormValue("title")
	out.Content = r.FormValue("content")
	out.AppID = r.FormValue("appid")
	out.Secret = r.FormValue("secret")
	out.TemplateID = r.FormValue("template_id")
	out.BaseURL = r.FormValue("base_url")
	out.TZ = r.FormValue("tz")
	out.Key = r.FormValue("key")
	if out.Key == "" {
		out.Key = r.FormValue("push_key")
	}
	recs := []string{}
	for _, v := range r.Form["userid"] {
		recs = append(recs, parseWeChatReceiverString(v)...)
	}
	for _, v := range r.Form["receivers"] {
		recs = append(recs, parseWeChatReceiverString(v)...)
	}
	out.Receivers = normalizeWeChatReceivers(recs)
	return out, nil
}

// authorizeStoredSend 校验使用服务端已保存配置发送时的调用方身份：
// 管理员登录令牌（Authorization: Bearer）或已配置的推送密钥（X-Push-Key / key 参数）。
func (p *WeChatPush) authorizeStoredSend(r *http.Request, key string, cfg wechatResolvedConfig) bool {
	if tok := bearerFromAuthorization(r.Header.Get("Authorization")); tok != "" && p.auth.Authenticate != nil {
		if id, ok := p.auth.Authenticate(tok); ok && id.IsAdmin {
			return true
		}
	}
	if cfg.PushKey != "" {
		k := strings.TrimSpace(r.Header.Get("X-Push-Key"))
		if k == "" {
			k = strings.TrimSpace(key)
		}
		if k != "" && subtle.ConstantTimeCompare([]byte(k), []byte(cfg.PushKey)) == 1 {
			return true
		}
	}
	return false
}

func writeWXSendJSON(w http.ResponseWriter, status int, payload map[string]any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeWXSendErr(w http.ResponseWriter, err error) {
	var pe *wechatPushError
	if errors.As(err, &pe) {
		code := pe.WxCode
		if code == 0 {
			code = pe.Status
		}
		writeWXSendJSON(w, pe.Status, map[string]any{
			"errcode": code,
			"errmsg":  diag.SanitizeCredentials(pe.Msg),
		})
		return
	}
	writeWXSendJSON(w, 500, map[string]any{
		"errcode": 500,
		"errmsg":  diag.SanitizeCredentials(err.Error()),
	})
}

// WXSend GET/POST /wxsend 模板消息发送入口。
//
// 请求参数：title、content（必填）；appid、secret、userid（OpenID，逗号/数组/重复参数）、
// template_id、base_url、tz（默认 Asia/Shanghai）；使用服务端配置时另需管理员令牌或 key。
// 请求直接携带 appid + secret 时按请求内凭据发送，不依赖服务端配置。
// 响应：成功 {"errcode":0,"errmsg":"ok",...}；失败 {"errcode":<非0>,"errmsg":"..."}。
func (p *WeChatPush) WXSend(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodPost {
		w.Header().Set("Allow", "GET, POST")
		writeWXSendErr(w, newWeChatErr(405, "method_not_allowed", "仅支持 GET / POST"))
		return
	}
	params, err := parseWXSendParams(r)
	if err != nil {
		writeWXSendErr(w, newWeChatErr(400, "bad_request", err.Error()))
		return
	}
	direct := strings.TrimSpace(params.AppID) != "" || strings.TrimSpace(params.Secret) != ""
	if !direct {
		cfg, _, cerr := p.loadConfig(r.Context())
		if cerr != nil {
			writeWXSendErr(w, newWeChatErr(500, "internal", cerr.Error()))
			return
		}
		if !p.authorizeStoredSend(r, params.Key, cfg) {
			writeWXSendErr(w, newWeChatErr(401, "unauthorized", "缺少有效凭据：请提供管理员登录令牌、推送密钥，或在请求中携带 appid 与 secret"))
			return
		}
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	res, err := p.Send(ctx, WeChatSendRequest{
		Title:      params.Title,
		Content:    params.Content,
		AppID:      params.AppID,
		Secret:     params.Secret,
		TemplateID: params.TemplateID,
		Receivers:  params.Receivers,
		BaseURL:    params.BaseURL,
		TZ:         params.TZ,
	})
	if err != nil {
		writeWXSendErr(w, err)
		return
	}
	out := map[string]any{
		"errcode": 0,
		"errmsg":  "ok",
		"sent":    res.Sent,
		"total":   res.Total,
	}
	if res.MessageID != "" {
		out["message_id"] = res.MessageID
	}
	if res.DetailURL != "" {
		out["detail_url"] = res.DetailURL
	}
	if len(res.Failed) > 0 {
		out["failed"] = res.Failed
	}
	writeWXSendJSON(w, http.StatusOK, out)
}

// ---------------------------------------------------------------- 管理员发送接口

// SendAPI POST /api/v1/wechat/send 管理员用服务端配置发送一条消息。
func (p *WeChatPush) SendAPI(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可发送微信推送")
		return
	}
	var body struct {
		Title     string   `json:"title"`
		Content   string   `json:"content"`
		Receivers []string `json:"receivers"`
		BaseURL   string   `json:"base_url"`
		TZ        string   `json:"tz"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	res, err := p.Send(ctx, WeChatSendRequest{
		Title:     body.Title,
		Content:   body.Content,
		Receivers: body.Receivers,
		BaseURL:   body.BaseURL,
		TZ:        body.TZ,
	})
	if err != nil {
		writeWeChatAPIErr(w, err)
		return
	}
	WriteJSON(w, 200, res)
}

// TestAPI POST /api/v1/wechat/test 管理员发送一条测试消息（验证配置是否可用）。
func (p *WeChatPush) TestAPI(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可测试微信推送")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	now := time.Now().In(wechatLocation(wechatDefaultTZ)).Format("2006-01-02 15:04:05")
	res, err := p.Send(ctx, WeChatSendRequest{
		Title:   "微信推送测试",
		Content: "这是一条测试消息：如果你在微信里收到它，说明模板消息推送通道已配置成功。发送时间：" + now,
	})
	if err != nil {
		writeWeChatAPIErr(w, err)
		return
	}
	WriteJSON(w, 200, res)
}
