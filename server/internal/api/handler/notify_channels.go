package handler

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/tls"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"mime"
	"net"
	"net/http"
	"net/smtp"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/diag"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

// NotifyService 统一通知渠道服务：
//   - 微信：复用微信测试号模板消息配置（wechat_push_config），这里只提供开关；
//   - 企业微信：群机器人 webhook（markdown 消息）；
//   - 钉钉：群机器人 webhook（markdown 消息，可选加签密钥）；
//   - QQ：官方 QQ 机器人（AppAccessToken + 群/频道主动消息）；
//   - 邮件：SMTP 直发（STARTTLS / SSL / 明文三种模式）。
//
// 另外承担 HA 通知转发：HA persistent_notification 新增时按开关转发到上述已启用渠道。
// 所有凭据（webhook / secret / 密码）落库前用 AES-256-GCM 加密，接口只回传「是否已配置」。
const (
	notifyChannelsConfigKey = "notify_channels_config"
	notifyClientTimeout     = 15 * time.Second
	notifyMaxTitleRunes     = 200
	notifyMaxContentRunes   = 4000
	// notifyForwardDedupTTL 同一 HA 通知在多个用户连接上重复到达时的去重窗口。
	notifyForwardDedupTTL = 10 * time.Minute
	notifyQQTokenURL      = "https://bots.qq.com/app/getAppAccessToken"
	notifyQQAPIBase       = "https://api.sgroup.qq.com"
)

// notifyChannelToggle 仅含开关的渠道（微信 / HA 转发）。
type notifyChannelToggle struct {
	Enabled bool `json:"enabled"`
}

type notifyWeComStored struct {
	Enabled bool   `json:"enabled"`
	Webhook string `json:"webhook,omitempty"` // 密文
}

type notifyDingTalkStored struct {
	Enabled bool   `json:"enabled"`
	Webhook string `json:"webhook,omitempty"` // 密文
	Secret  string `json:"secret,omitempty"`  // 加签密钥，密文
}

type notifyQQStored struct {
	Enabled    bool   `json:"enabled"`
	AppID      string `json:"app_id,omitempty"`
	AppSecret  string `json:"app_secret,omitempty"`  // 密文
	TargetType string `json:"target_type,omitempty"` // group / channel
	TargetID   string `json:"target_id,omitempty"`
}

type notifyEmailStored struct {
	Enabled  bool     `json:"enabled"`
	Host     string   `json:"host,omitempty"`
	Port     int      `json:"port,omitempty"`
	Username string   `json:"username,omitempty"`
	Password string   `json:"password,omitempty"` // 密文
	From     string   `json:"from,omitempty"`
	To       []string `json:"to,omitempty"`
	TLS      string   `json:"tls,omitempty"` // starttls / ssl / none
}

// notifyChannelsStored 落库结构：敏感字段是密文（v1: 前缀）或历史明文。
type notifyChannelsStored struct {
	WeChat    notifyChannelToggle  `json:"wechat"`
	WeCom     notifyWeComStored    `json:"wecom"`
	DingTalk  notifyDingTalkStored `json:"dingtalk"`
	QQ        notifyQQStored       `json:"qq"`
	Email     notifyEmailStored    `json:"email"`
	HAForward notifyChannelToggle  `json:"ha_forward"`
}

// notifyChannelsResolved 解密后的运行期配置，仅内存使用。
type notifyChannelsResolved struct {
	WeChat    bool
	HAForward bool
	WeCom     notifyWeComStored
	DingTalk  notifyDingTalkStored
	QQ        notifyQQStored
	Email     notifyEmailStored
}

// ---------------------------------------------------------------- 配置视图

type notifyWeChatView struct {
	Enabled    bool `json:"enabled"`
	Configured bool `json:"configured"`
}

type notifyWeComView struct {
	Enabled    bool `json:"enabled"`
	HasWebhook bool `json:"has_webhook"`
	Configured bool `json:"configured"`
}

type notifyDingTalkView struct {
	Enabled    bool `json:"enabled"`
	HasWebhook bool `json:"has_webhook"`
	HasSecret  bool `json:"has_secret"`
	Configured bool `json:"configured"`
}

type notifyQQView struct {
	Enabled    bool   `json:"enabled"`
	AppID      string `json:"app_id"`
	TargetType string `json:"target_type"`
	TargetID   string `json:"target_id"`
	HasSecret  bool   `json:"has_secret"`
	Configured bool   `json:"configured"`
}

type notifyEmailView struct {
	Enabled     bool     `json:"enabled"`
	Host        string   `json:"host"`
	Port        int      `json:"port"`
	Username    string   `json:"username"`
	From        string   `json:"from"`
	To          []string `json:"to"`
	TLS         string   `json:"tls"`
	HasPassword bool     `json:"has_password"`
	Configured  bool     `json:"configured"`
}

type notifyConfigView struct {
	WeChat          notifyWeChatView    `json:"wechat"`
	WeCom           notifyWeComView     `json:"wecom"`
	DingTalk        notifyDingTalkView  `json:"dingtalk"`
	QQ              notifyQQView        `json:"qq"`
	Email           notifyEmailView     `json:"email"`
	HAForward       notifyChannelToggle `json:"ha_forward"`
	EnabledChannels []string            `json:"enabled_channels"`
}

// NotifyChannelResult 单个渠道的发送结果。
type NotifyChannelResult struct {
	Channel string `json:"channel"`
	OK      bool   `json:"ok"`
	Skipped bool   `json:"skipped,omitempty"`
	Error   string `json:"error,omitempty"`
}

// NotifySendResult 一次聚合发送的结果。
type NotifySendResult struct {
	Channels []NotifyChannelResult `json:"channels"`
	Sent     []string              `json:"sent"`
	Failed   int                   `json:"failed"`
}

// NotifyService 统一通知服务。
type NotifyService struct {
	repo   *store.InstanceRepo
	vault  *secure.Keyring
	wechat *WeChatPush
	client *http.Client
	log    *slog.Logger

	tokMu sync.Mutex
	qqTok map[string]notifyQQToken

	fwdMu   sync.Mutex
	forward map[string]time.Time
}

type notifyQQToken struct {
	value     string
	expiresAt time.Time
}

// notifyFlexInt 兼容 QQ 接口把 expires_in 返回为数字或字符串两种形态。
type notifyFlexInt int64

func (n *notifyFlexInt) UnmarshalJSON(b []byte) error {
	s := strings.Trim(strings.TrimSpace(string(b)), `"`)
	if s == "" || s == "null" {
		*n = 0
		return nil
	}
	v, err := strconv.ParseInt(s, 10, 64)
	if err != nil {
		*n = 0 // 解析失败按 0 处理，由调用方退回默认 TTL
		return nil
	}
	*n = notifyFlexInt(v)
	return nil
}

// NewNotifyService 构造统一通知服务；wechat 可为 nil（此时微信通道不可用）。
func NewNotifyService(repo *store.InstanceRepo, vault *secure.Keyring, wechat *WeChatPush) *NotifyService {
	return &NotifyService{
		repo:    repo,
		vault:   vault,
		wechat:  wechat,
		client:  &http.Client{Timeout: notifyClientTimeout},
		log:     slog.Default(),
		qqTok:   map[string]notifyQQToken{},
		forward: map[string]time.Time{},
	}
}

// ---------------------------------------------------------------- 配置读写

func (s *NotifyService) readStoredConfig(ctx context.Context) (notifyChannelsStored, error) {
	raw, err := s.repo.GetPref(ctx, notifyChannelsConfigKey)
	if err != nil {
		return notifyChannelsStored{}, err
	}
	var cfg notifyChannelsStored
	if strings.TrimSpace(raw) != "" {
		if err := json.Unmarshal([]byte(raw), &cfg); err != nil {
			return notifyChannelsStored{}, errors.New("通知渠道配置已损坏，请重新保存")
		}
	}
	return cfg, nil
}

func (s *NotifyService) loadConfig(ctx context.Context) (notifyChannelsResolved, notifyChannelsStored, error) {
	stored, err := s.readStoredConfig(ctx)
	if err != nil {
		return notifyChannelsResolved{}, stored, err
	}
	res := notifyChannelsResolved{
		WeChat:    stored.WeChat.Enabled,
		HAForward: stored.HAForward.Enabled,
		WeCom: notifyWeComStored{
			Enabled: stored.WeCom.Enabled,
			Webhook: openSecret(s.vault, stored.WeCom.Webhook),
		},
		DingTalk: notifyDingTalkStored{
			Enabled: stored.DingTalk.Enabled,
			Webhook: openSecret(s.vault, stored.DingTalk.Webhook),
			Secret:  openSecret(s.vault, stored.DingTalk.Secret),
		},
		QQ: notifyQQStored{
			Enabled:    stored.QQ.Enabled,
			AppID:      strings.TrimSpace(stored.QQ.AppID),
			AppSecret:  openSecret(s.vault, stored.QQ.AppSecret),
			TargetType: normalizeQQTargetType(stored.QQ.TargetType),
			TargetID:   strings.TrimSpace(stored.QQ.TargetID),
		},
		Email: stored.Email,
	}
	res.Email.Password = openSecret(s.vault, stored.Email.Password)
	res.Email.To = normalizeNotifyReceivers(stored.Email.To)
	res.Email.TLS = normalizeEmailTLS(stored.Email.TLS)
	return res, stored, nil
}

// buildNotifyConfigView 组装管理接口返回的视图：凭据只回传「是否已配置」。
func (s *NotifyService) buildNotifyConfigView(ctx context.Context, stored notifyChannelsStored) notifyConfigView {
	wechatConfigured := false
	if s.wechat != nil {
		if wxStored, err := s.wechat.readStoredConfig(ctx); err == nil {
			wechatConfigured = buildWeChatConfigView(wxStored).Configured
		}
	}
	view := notifyConfigView{
		WeChat: notifyWeChatView{Enabled: stored.WeChat.Enabled, Configured: wechatConfigured},
		WeCom: notifyWeComView{
			Enabled:    stored.WeCom.Enabled,
			HasWebhook: strings.TrimSpace(stored.WeCom.Webhook) != "",
		},
		DingTalk: notifyDingTalkView{
			Enabled:    stored.DingTalk.Enabled,
			HasWebhook: strings.TrimSpace(stored.DingTalk.Webhook) != "",
			HasSecret:  strings.TrimSpace(stored.DingTalk.Secret) != "",
		},
		QQ: notifyQQView{
			Enabled:    stored.QQ.Enabled,
			AppID:      strings.TrimSpace(stored.QQ.AppID),
			TargetType: normalizeQQTargetType(stored.QQ.TargetType),
			TargetID:   strings.TrimSpace(stored.QQ.TargetID),
			HasSecret:  strings.TrimSpace(stored.QQ.AppSecret) != "",
		},
		Email: notifyEmailView{
			Enabled:     stored.Email.Enabled,
			Host:        strings.TrimSpace(stored.Email.Host),
			Port:        normalizeEmailPort(stored.Email.Port, stored.Email.TLS),
			Username:    strings.TrimSpace(stored.Email.Username),
			From:        strings.TrimSpace(stored.Email.From),
			To:          normalizeNotifyReceivers(stored.Email.To),
			TLS:         normalizeEmailTLS(stored.Email.TLS),
			HasPassword: strings.TrimSpace(stored.Email.Password) != "",
		},
		HAForward: stored.HAForward,
	}
	if view.Email.To == nil {
		view.Email.To = []string{}
	}
	view.WeCom.Configured = strings.TrimSpace(stored.WeCom.Webhook) != ""
	view.DingTalk.Configured = strings.TrimSpace(stored.DingTalk.Webhook) != ""
	view.QQ.Configured = strings.TrimSpace(stored.QQ.AppID) != "" &&
		strings.TrimSpace(stored.QQ.AppSecret) != "" && strings.TrimSpace(stored.QQ.TargetID) != ""
	view.Email.Configured = strings.TrimSpace(stored.Email.Host) != "" &&
		strings.TrimSpace(stored.Email.From) != "" && len(view.Email.To) > 0
	view.EnabledChannels = enabledNotifyChannelNames(notifyChannelsResolved{
		WeChat: stored.WeChat.Enabled, HAForward: stored.HAForward.Enabled,
		WeCom: stored.WeCom, DingTalk: stored.DingTalk, QQ: stored.QQ, Email: stored.Email,
	})
	return view
}

// enabledNotifyChannelNames 返回已启用的渠道标识（不判断凭据是否齐全）。
func enabledNotifyChannelNames(cfg notifyChannelsResolved) []string {
	out := make([]string, 0, 5)
	if cfg.WeChat {
		out = append(out, "wechat")
	}
	if cfg.WeCom.Enabled {
		out = append(out, "wecom")
	}
	if cfg.DingTalk.Enabled {
		out = append(out, "dingtalk")
	}
	if cfg.QQ.Enabled {
		out = append(out, "qq")
	}
	if cfg.Email.Enabled {
		out = append(out, "email")
	}
	return out
}

// notifyChannelLabel 渠道中文名（用于测试消息与错误提示）。
func notifyChannelLabel(channel string) string {
	switch channel {
	case "wechat":
		return "微信"
	case "wecom":
		return "企业微信"
	case "dingtalk":
		return "钉钉"
	case "qq":
		return "QQ"
	case "email":
		return "邮件"
	}
	return channel
}

// Config GET /api/v1/notify/config 管理员读取通知渠道配置。
func (s *NotifyService) Config(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可查看通知渠道配置")
		return
	}
	stored, err := s.readStoredConfig(r.Context())
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, s.buildNotifyConfigView(r.Context(), stored))
}

// UpdateConfig PUT /api/v1/notify/config 管理员保存配置。
// 凭据字段传空表示保留原值，clear_* 明确清除；非空凭据落库前加密。
func (s *NotifyService) UpdateConfig(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可修改通知渠道配置")
		return
	}
	var body struct {
		WeChatEnabled *bool `json:"wechat_enabled"`
		HAForward     *bool `json:"ha_forward_enabled"`

		WeComEnabled      *bool   `json:"wecom_enabled"`
		WeComWebhook      *string `json:"wecom_webhook"`
		ClearWeComWebhook bool    `json:"clear_wecom_webhook"`

		DingTalkEnabled      *bool   `json:"dingtalk_enabled"`
		DingTalkWebhook      *string `json:"dingtalk_webhook"`
		DingTalkSecret       *string `json:"dingtalk_secret"`
		ClearDingTalkWebhook bool    `json:"clear_dingtalk_webhook"`
		ClearDingTalkSecret  bool    `json:"clear_dingtalk_secret"`

		QQEnabled     *bool   `json:"qq_enabled"`
		QQAppID       *string `json:"qq_app_id"`
		QQAppSecret   *string `json:"qq_app_secret"`
		QQTargetType  *string `json:"qq_target_type"`
		QQTargetID    *string `json:"qq_target_id"`
		ClearQQSecret bool    `json:"clear_qq_secret"`

		EmailEnabled       *bool           `json:"email_enabled"`
		EmailHost          *string         `json:"email_host"`
		EmailPort          *int            `json:"email_port"`
		EmailUsername      *string         `json:"email_username"`
		EmailPassword      *string         `json:"email_password"`
		EmailFrom          *string         `json:"email_from"`
		EmailTo            json.RawMessage `json:"email_to"`
		EmailTLS           *string         `json:"email_tls"`
		ClearEmailPassword bool            `json:"clear_email_password"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	ctx := r.Context()
	stored, err := s.readStoredConfig(ctx)
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	if body.WeChatEnabled != nil {
		stored.WeChat.Enabled = *body.WeChatEnabled
	}
	if body.HAForward != nil {
		stored.HAForward.Enabled = *body.HAForward
	}
	if body.WeComEnabled != nil {
		stored.WeCom.Enabled = *body.WeComEnabled
	}
	if body.DingTalkEnabled != nil {
		stored.DingTalk.Enabled = *body.DingTalkEnabled
	}
	if body.QQEnabled != nil {
		stored.QQ.Enabled = *body.QQEnabled
	}
	if body.EmailEnabled != nil {
		stored.Email.Enabled = *body.EmailEnabled
	}

	// 企业微信 webhook
	switch {
	case body.ClearWeComWebhook:
		stored.WeCom.Webhook = ""
	case body.WeComWebhook != nil && strings.TrimSpace(*body.WeComWebhook) != "":
		if err := notifyWebhookError(*body.WeComWebhook); err != nil {
			WriteErr(w, 400, "bad_webhook", "企业微信机器人 Webhook 格式不正确："+err.Error())
			return
		}
		sealed, serr := sealSecret(s.vault, strings.TrimSpace(*body.WeComWebhook))
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.WeCom.Webhook = sealed
	case stored.WeCom.Webhook != "" && !isSealedValue(stored.WeCom.Webhook):
		sealed, serr := sealSecret(s.vault, stored.WeCom.Webhook)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.WeCom.Webhook = sealed
	}

	// 钉钉 webhook + 加签密钥
	switch {
	case body.ClearDingTalkWebhook:
		stored.DingTalk.Webhook = ""
	case body.DingTalkWebhook != nil && strings.TrimSpace(*body.DingTalkWebhook) != "":
		if err := notifyWebhookError(*body.DingTalkWebhook); err != nil {
			WriteErr(w, 400, "bad_webhook", "钉钉机器人 Webhook 格式不正确："+err.Error())
			return
		}
		sealed, serr := sealSecret(s.vault, strings.TrimSpace(*body.DingTalkWebhook))
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.DingTalk.Webhook = sealed
	case stored.DingTalk.Webhook != "" && !isSealedValue(stored.DingTalk.Webhook):
		sealed, serr := sealSecret(s.vault, stored.DingTalk.Webhook)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.DingTalk.Webhook = sealed
	}
	switch {
	case body.ClearDingTalkSecret:
		stored.DingTalk.Secret = ""
	case body.DingTalkSecret != nil && strings.TrimSpace(*body.DingTalkSecret) != "":
		sealed, serr := sealSecret(s.vault, strings.TrimSpace(*body.DingTalkSecret))
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.DingTalk.Secret = sealed
	case stored.DingTalk.Secret != "" && !isSealedValue(stored.DingTalk.Secret):
		sealed, serr := sealSecret(s.vault, stored.DingTalk.Secret)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.DingTalk.Secret = sealed
	}

	// QQ 机器人
	if body.QQAppID != nil {
		stored.QQ.AppID = strings.TrimSpace(*body.QQAppID)
	}
	if body.QQTargetType != nil {
		t := strings.ToLower(strings.TrimSpace(*body.QQTargetType))
		if t != "" && t != "group" && t != "channel" {
			WriteErr(w, 400, "bad_request", "QQ 目标类型只能是 group 或 channel")
			return
		}
		stored.QQ.TargetType = t
	}
	if body.QQTargetID != nil {
		stored.QQ.TargetID = strings.TrimSpace(*body.QQTargetID)
	}
	switch {
	case body.ClearQQSecret:
		stored.QQ.AppSecret = ""
	case body.QQAppSecret != nil && strings.TrimSpace(*body.QQAppSecret) != "":
		sealed, serr := sealSecret(s.vault, strings.TrimSpace(*body.QQAppSecret))
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.QQ.AppSecret = sealed
	case stored.QQ.AppSecret != "" && !isSealedValue(stored.QQ.AppSecret):
		sealed, serr := sealSecret(s.vault, stored.QQ.AppSecret)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.QQ.AppSecret = sealed
	}

	// 邮件 SMTP
	if body.EmailHost != nil {
		stored.Email.Host = strings.TrimSpace(*body.EmailHost)
	}
	if body.EmailPort != nil {
		stored.Email.Port = *body.EmailPort
	}
	if body.EmailUsername != nil {
		stored.Email.Username = strings.TrimSpace(*body.EmailUsername)
	}
	if body.EmailFrom != nil {
		stored.Email.From = strings.TrimSpace(*body.EmailFrom)
	}
	if body.EmailTLS != nil {
		mode := strings.ToLower(strings.TrimSpace(*body.EmailTLS))
		if mode != "" && mode != "starttls" && mode != "ssl" && mode != "none" {
			WriteErr(w, 400, "bad_request", "邮件加密方式只能是 starttls / ssl / none")
			return
		}
		stored.Email.TLS = mode
	}
	if len(body.EmailTo) > 0 && string(body.EmailTo) != "null" {
		to, perr := parseNotifyReceiversRaw(body.EmailTo)
		if perr != nil {
			WriteErr(w, 400, "bad_request", perr.Error())
			return
		}
		stored.Email.To = to
	}
	switch {
	case body.ClearEmailPassword:
		stored.Email.Password = ""
	case body.EmailPassword != nil && strings.TrimSpace(*body.EmailPassword) != "":
		sealed, serr := sealSecret(s.vault, strings.TrimSpace(*body.EmailPassword))
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.Email.Password = sealed
	case stored.Email.Password != "" && !isSealedValue(stored.Email.Password):
		sealed, serr := sealSecret(s.vault, stored.Email.Password)
		if serr != nil {
			WriteErr(w, 500, "secure_unavailable", serr.Error())
			return
		}
		stored.Email.Password = sealed
	}

	if err := validateNotifyStoredConfig(&stored); err != nil {
		WriteErr(w, 400, "bad_request", err.Error())
		return
	}
	raw, err := json.Marshal(stored)
	if err != nil {
		WriteErr(w, 500, "internal", "保存通知渠道配置失败")
		return
	}
	if err := s.repo.SetPref(ctx, notifyChannelsConfigKey, string(raw)); err != nil {
		WriteErr(w, 500, "internal", "保存通知渠道配置失败："+err.Error())
		return
	}
	WriteJSON(w, 200, s.buildNotifyConfigView(ctx, stored))
}

func validateNotifyStoredConfig(cfg *notifyChannelsStored) error {
	if len(cfg.WeCom.Webhook) > 4096 || len(cfg.DingTalk.Webhook) > 4096 || len(cfg.DingTalk.Secret) > 512 {
		return errors.New("Webhook / 密钥过长")
	}
	if len(cfg.QQ.AppID) > 128 || hasWeChatControlOrSpace(cfg.QQ.AppID) {
		return errors.New("QQ AppID 格式不正确")
	}
	if len(cfg.QQ.TargetID) > 256 || hasWeChatControlOrSpace(cfg.QQ.TargetID) {
		return errors.New("QQ 目标 ID 格式不正确")
	}
	if len(cfg.Email.Host) > 255 || strings.ContainsAny(cfg.Email.Host, " \t\r\n/") {
		return errors.New("邮件服务器地址格式不正确")
	}
	if cfg.Email.Port < 0 || cfg.Email.Port > 65535 {
		return errors.New("邮件端口不合法")
	}
	if len(cfg.Email.From) > 320 || len(cfg.Email.Username) > 320 {
		return errors.New("邮件发件人 / 用户名过长")
	}
	if len(cfg.Email.To) > wechatMaxReceivers {
		return fmt.Errorf("邮件收件人不能超过 %d 个", wechatMaxReceivers)
	}
	return nil
}

// notifyWebhookError 校验群机器人 webhook：必须是 http(s) 且带主机。
func notifyWebhookError(raw string) error {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || u.Host == "" {
		return errors.New("必须是 http:// 或 https:// 开头的完整地址")
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return errors.New("必须是 http:// 或 https:// 开头的完整地址")
	}
	return nil
}

// ---------------------------------------------------------------- 接收者 / 枚举归一

func normalizeNotifyReceivers(in []string) []string {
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

// parseNotifyReceiversRaw 解析收件人：支持字符串（逗号分隔）与字符串数组。
func parseNotifyReceiversRaw(raw json.RawMessage) ([]string, error) {
	s := strings.TrimSpace(string(raw))
	if s == "" || s == "null" {
		return nil, nil
	}
	if strings.HasPrefix(s, "[") {
		var arr []string
		if err := json.Unmarshal(raw, &arr); err != nil {
			return nil, errors.New("收件人列表格式错误（应为字符串数组）")
		}
		return normalizeNotifyReceivers(arr), nil
	}
	var str string
	if err := json.Unmarshal(raw, &str); err != nil {
		return nil, errors.New("收件人格式错误（应为字符串或字符串数组）")
	}
	return normalizeNotifyReceivers(parseWeChatReceiverString(str)), nil
}

func normalizeQQTargetType(v string) string {
	v = strings.ToLower(strings.TrimSpace(v))
	if v == "channel" {
		return "channel"
	}
	return "group"
}

func normalizeEmailTLS(v string) string {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "ssl":
		return "ssl"
	case "none":
		return "none"
	}
	return "starttls"
}

func normalizeEmailPort(port int, tlsMode string) int {
	if port > 0 && port <= 65535 {
		return port
	}
	if normalizeEmailTLS(tlsMode) == "ssl" {
		return 465
	}
	return 587
}

// ---------------------------------------------------------------- 聚合发送

// Send 向所有已启用（且凭据齐全）的渠道发送一条通知。
// skip 用于调用方按渠道排除（如积存金告警已先走独立 notify_monitor 模板消息时跳过 wechat 避免重复）。
func (s *NotifyService) Send(ctx context.Context, title, content string, skip map[string]bool) (NotifySendResult, error) {
	title = strings.TrimSpace(title)
	content = strings.TrimSpace(content)
	if title == "" {
		return NotifySendResult{}, errors.New("标题不能为空")
	}
	if content == "" {
		return NotifySendResult{}, errors.New("内容不能为空")
	}
	if len([]rune(title)) > notifyMaxTitleRunes {
		title = string([]rune(title)[:notifyMaxTitleRunes])
	}
	if len([]rune(content)) > notifyMaxContentRunes {
		content = string([]rune(content)[:notifyMaxContentRunes])
	}
	cfg, _, err := s.loadConfig(ctx)
	if err != nil {
		return NotifySendResult{}, err
	}
	result := NotifySendResult{Channels: []NotifyChannelResult{}, Sent: []string{}}
	enabled := 0 // 已启用的渠道总数
	for _, ch := range enabledNotifyChannelNames(cfg) {
		enabled++
		if skip != nil && skip[ch] {
			continue
		}
		res := NotifyChannelResult{Channel: ch}
		serr := s.sendChannel(ctx, cfg, ch, title, content)
		if serr != nil {
			res.Error = diag.SanitizeCredentials(serr.Error())
			result.Failed++
		} else {
			res.OK = true
			result.Sent = append(result.Sent, ch)
		}
		result.Channels = append(result.Channels, res)
	}
	if enabled == 0 {
		return result, errors.New("没有已启用且配置完整的通知渠道")
	}
	// skip 把已启用渠道全部排除时（如告警已单独走微信模板消息）返回空结果，不算错误。
	return result, nil
}

// sendChannel 按渠道标识分发到具体实现。
func (s *NotifyService) sendChannel(ctx context.Context, cfg notifyChannelsResolved, channel, title, content string) error {
	switch channel {
	case "wechat":
		if s.wechat == nil {
			return errors.New("微信推送服务不可用")
		}
		_, err := s.wechat.Send(ctx, WeChatSendRequest{Title: title, Content: content})
		return err
	case "wecom":
		if cfg.WeCom.Webhook == "" {
			return errors.New("企业微信机器人 Webhook 未配置")
		}
		return s.sendWeCom(ctx, cfg.WeCom.Webhook, title, content)
	case "dingtalk":
		if cfg.DingTalk.Webhook == "" {
			return errors.New("钉钉机器人 Webhook 未配置")
		}
		return s.sendDingTalk(ctx, cfg.DingTalk.Webhook, cfg.DingTalk.Secret, title, content)
	case "qq":
		if cfg.QQ.AppID == "" || cfg.QQ.AppSecret == "" || cfg.QQ.TargetID == "" {
			return errors.New("QQ 机器人凭据不完整")
		}
		return s.sendQQ(ctx, cfg.QQ, title, content)
	case "email":
		if cfg.Email.Host == "" || cfg.Email.From == "" || len(cfg.Email.To) == 0 {
			return errors.New("邮件服务器 / 发件人 / 收件人未配置")
		}
		return s.sendEmail(ctx, cfg.Email, title, content)
	}
	return fmt.Errorf("未知渠道：%s", channel)
}

// TestChannel 向指定渠道发一条测试消息；channel 为空时只测已启用渠道。
func (s *NotifyService) TestChannel(ctx context.Context, channel string) (NotifySendResult, error) {
	channel = strings.ToLower(strings.TrimSpace(channel))
	cfg, _, err := s.loadConfig(ctx)
	if err != nil {
		return NotifySendResult{}, err
	}
	title := "糯米通知测试"
	content := "这是一条来自糯米的测试通知，收到即表示渠道配置可用。"
	if channel == "" {
		return s.Send(ctx, title, content, nil)
	}
	switch channel {
	case "wechat", "wecom", "dingtalk", "qq", "email":
	default:
		return NotifySendResult{}, errors.New("未知通知渠道")
	}
	res := NotifyChannelResult{Channel: channel}
	if serr := s.sendChannel(ctx, cfg, channel, title, content); serr != nil {
		res.Error = diag.SanitizeCredentials(serr.Error())
		return NotifySendResult{Channels: []NotifyChannelResult{res}, Sent: []string{}, Failed: 1}, nil
	}
	res.OK = true
	return NotifySendResult{Channels: []NotifyChannelResult{res}, Sent: []string{channel}, Failed: 0}, nil
}

// ---------------------------------------------------------------- 企业微信 / 钉钉

func notifyMarkdown(title, content string) string {
	return "**" + title + "**\n\n" + content
}

func (s *NotifyService) postJSON(ctx context.Context, endpoint string, payload any, label string) error {
	body, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("%s 消息序列化失败", label)
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return fmt.Errorf("%s 请求构造失败", label)
	}
	req.Header.Set("Content-Type", "application/json; charset=utf-8")
	resp, err := s.client.Do(req)
	if err != nil {
		return fmt.Errorf("%s 请求失败：%s", label, notifyTransportErrText(err))
	}
	defer resp.Body.Close()
	data, rerr := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if rerr != nil {
		return fmt.Errorf("%s 响应读取失败", label)
	}
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("%s 返回 HTTP %d：%s", label, resp.StatusCode, notifyShortBody(data))
	}
	var out struct {
		ErrCode int    `json:"errcode"`
		ErrMsg  string `json:"errmsg"`
	}
	if err := json.Unmarshal(data, &out); err != nil {
		return fmt.Errorf("%s 返回格式异常：%s", label, notifyShortBody(data))
	}
	if out.ErrCode != 0 {
		return fmt.Errorf("%s 返回错误（errcode=%d）：%s", label, out.ErrCode, diag.SanitizeCredentials(out.ErrMsg))
	}
	return nil
}

func (s *NotifyService) sendWeCom(ctx context.Context, webhook, title, content string) error {
	return s.postJSON(ctx, webhook, map[string]any{
		"msgtype":  "markdown",
		"markdown": map[string]string{"content": notifyMarkdown(title, content)},
	}, "企业微信")
}

func (s *NotifyService) sendDingTalk(ctx context.Context, webhook, secret, title, content string) error {
	endpoint, err := dingTalkSignedURL(webhook, secret)
	if err != nil {
		return err
	}
	return s.postJSON(ctx, endpoint, map[string]any{
		"msgtype":  "markdown",
		"markdown": map[string]string{"title": title, "text": notifyMarkdown(title, content)},
	}, "钉钉")
}

// dingTalkSignedURL 按钉钉加签规则拼接 timestamp / sign 查询参数。
func dingTalkSignedURL(webhook, secret string) (string, error) {
	secret = strings.TrimSpace(secret)
	if secret == "" {
		return webhook, nil
	}
	ts := strconv.FormatInt(time.Now().UnixMilli(), 10)
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(ts + "\n" + secret))
	sign := url.QueryEscape(base64.StdEncoding.EncodeToString(mac.Sum(nil)))
	sep := "?"
	if strings.Contains(webhook, "?") {
		sep = "&"
	}
	return webhook + sep + "timestamp=" + ts + "&sign=" + sign, nil
}

// ---------------------------------------------------------------- QQ 官方机器人

func notifyQQTokenKey(appID, secret string) string {
	sum := sha256.Sum256([]byte(appID + "\x00" + secret))
	return hex.EncodeToString(sum[:])
}

// qqAccessToken 获取并缓存 QQ 机器人 AppAccessToken（提前 5 分钟刷新）。
func (s *NotifyService) qqAccessToken(ctx context.Context, appID, secret string, force bool) (string, error) {
	key := notifyQQTokenKey(appID, secret)
	s.tokMu.Lock()
	defer s.tokMu.Unlock()
	if !force {
		if t, ok := s.qqTok[key]; ok && time.Now().Before(t.expiresAt) {
			return t.value, nil
		}
	}
	body, _ := json.Marshal(map[string]string{"appId": appID, "clientSecret": secret})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, notifyQQTokenURL, bytes.NewReader(body))
	if err != nil {
		return "", errors.New("QQ 机器人取 token 请求构造失败")
	}
	req.Header.Set("Content-Type", "application/json; charset=utf-8")
	resp, err := s.client.Do(req)
	if err != nil {
		return "", fmt.Errorf("QQ 机器人取 token 失败：%s", notifyTransportErrText(err))
	}
	defer resp.Body.Close()
	data, rerr := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if rerr != nil {
		return "", errors.New("QQ 机器人取 token 响应读取失败")
	}
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("QQ 机器人取 token 返回 HTTP %d：%s", resp.StatusCode, notifyShortBody(data))
	}
	var out struct {
		AccessToken string        `json:"access_token"`
		ExpiresIn   notifyFlexInt `json:"expires_in"`
		Code        int           `json:"code"`
		Message     string        `json:"message"`
	}
	if err := json.Unmarshal(data, &out); err != nil {
		return "", fmt.Errorf("QQ 机器人取 token 返回格式异常：%s", notifyShortBody(data))
	}
	if strings.TrimSpace(out.AccessToken) == "" {
		return "", fmt.Errorf("QQ 机器人未返回 access_token（code=%d %s）", out.Code, diag.SanitizeCredentials(out.Message))
	}
	ttl := int64(7200)
	if out.ExpiresIn > 0 {
		ttl = int64(out.ExpiresIn)
	}
	refresh := time.Duration(ttl)*time.Second - 5*time.Minute
	if refresh <= 0 {
		refresh = time.Duration(ttl) * time.Second / 2
	}
	s.qqTok[key] = notifyQQToken{value: out.AccessToken, expiresAt: time.Now().Add(refresh)}
	return out.AccessToken, nil
}

func (s *NotifyService) sendQQ(ctx context.Context, cfg notifyQQStored, title, content string) error {
	text := title + "\n" + content
	send := func(token string) error {
		var endpoint string
		var payload map[string]any
		if normalizeQQTargetType(cfg.TargetType) == "channel" {
			endpoint = notifyQQAPIBase + "/channels/" + url.PathEscape(cfg.TargetID) + "/messages"
			payload = map[string]any{"content": text}
		} else {
			endpoint = notifyQQAPIBase + "/v2/groups/" + url.PathEscape(cfg.TargetID) + "/messages"
			// msg_type=0 纯文本；主动消息是否成功取决于官方配额与机器人权限（不带 msg_id 即主动推送）。
			payload = map[string]any{"content": text, "msg_type": 0}
		}
		body, _ := json.Marshal(payload)
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
		if err != nil {
			return errors.New("QQ 机器人请求构造失败")
		}
		req.Header.Set("Content-Type", "application/json; charset=utf-8")
		req.Header.Set("Authorization", "QQBot "+token)
		resp, err := s.client.Do(req)
		if err != nil {
			return fmt.Errorf("QQ 机器人请求失败：%s", notifyTransportErrText(err))
		}
		defer resp.Body.Close()
		data, rerr := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
		if rerr != nil {
			return errors.New("QQ 机器人响应读取失败")
		}
		if resp.StatusCode != http.StatusOK {
			return fmt.Errorf("QQ 机器人返回 HTTP %d：%s", resp.StatusCode, notifyShortBody(data))
		}
		var out struct {
			Code    int    `json:"code"`
			ErrCode int    `json:"err_code"`
			Message string `json:"message"`
			Msg     string `json:"msg"`
		}
		_ = json.Unmarshal(data, &out)
		if out.Code != 0 || out.ErrCode != 0 {
			msg := out.Message
			if strings.TrimSpace(msg) == "" {
				msg = out.Msg
			}
			return fmt.Errorf("QQ 机器人返回错误（code=%d / err_code=%d）：%s（主动消息可能受配额限制）",
				out.Code, out.ErrCode, diag.SanitizeCredentials(msg))
		}
		return nil
	}
	token, err := s.qqAccessToken(ctx, cfg.AppID, cfg.AppSecret, false)
	if err != nil {
		return err
	}
	err = send(token)
	if err != nil && strings.Contains(err.Error(), "HTTP 401") {
		// token 失效：清缓存重取后重试一次。
		s.tokMu.Lock()
		delete(s.qqTok, notifyQQTokenKey(cfg.AppID, cfg.AppSecret))
		s.tokMu.Unlock()
		if token, terr := s.qqAccessToken(ctx, cfg.AppID, cfg.AppSecret, true); terr == nil {
			return send(token)
		}
	}
	return err
}

// ---------------------------------------------------------------- 邮件 SMTP

func (s *NotifyService) sendEmail(ctx context.Context, cfg notifyEmailStored, title, content string) error {
	host := strings.TrimSpace(cfg.Host)
	port := normalizeEmailPort(cfg.Port, cfg.TLS)
	mode := normalizeEmailTLS(cfg.TLS)
	addr := net.JoinHostPort(host, strconv.Itoa(port))
	dialer := &net.Dialer{Timeout: notifyClientTimeout}
	tlsCfg := &tls.Config{ServerName: host}

	var conn net.Conn
	var err error
	if mode == "ssl" {
		conn, err = tls.DialWithDialer(dialer, "tcp", addr, tlsCfg)
	} else {
		conn, err = dialer.DialContext(ctx, "tcp", addr)
	}
	if err != nil {
		return fmt.Errorf("邮件服务器连接失败：%s", notifyTransportErrText(err))
	}
	c, err := smtp.NewClient(conn, host)
	if err != nil {
		_ = conn.Close()
		return fmt.Errorf("邮件会话建立失败：%s", notifyTransportErrText(err))
	}
	defer c.Close()
	if mode == "starttls" {
		ok, _ := c.Extension("STARTTLS")
		if !ok {
			return errors.New("邮件服务器不支持 STARTTLS，请改用 SSL 或明确选择「不加密」")
		}
		if err := c.StartTLS(tlsCfg); err != nil {
			return fmt.Errorf("邮件 STARTTLS 失败：%s", notifyTransportErrText(err))
		}
	}
	if strings.TrimSpace(cfg.Username) != "" {
		auth := smtp.PlainAuth("", strings.TrimSpace(cfg.Username), cfg.Password, host)
		if err := c.Auth(auth); err != nil {
			return fmt.Errorf("邮件认证失败：%s", notifyTransportErrText(err))
		}
	}
	from := strings.TrimSpace(cfg.From)
	if err := c.Mail(from); err != nil {
		return fmt.Errorf("邮件发件人被拒绝：%s", notifyTransportErrText(err))
	}
	for _, to := range normalizeNotifyReceivers(cfg.To) {
		if err := c.Rcpt(to); err != nil {
			return fmt.Errorf("邮件收件人 %s 被拒绝：%s", to, notifyTransportErrText(err))
		}
	}
	w, err := c.Data()
	if err != nil {
		return fmt.Errorf("邮件正文写入失败：%s", notifyTransportErrText(err))
	}
	if _, err := w.Write([]byte(notifyEmailMessage(from, cfg.To, title, content))); err != nil {
		return fmt.Errorf("邮件正文写入失败：%s", notifyTransportErrText(err))
	}
	if err := w.Close(); err != nil {
		return fmt.Errorf("邮件提交失败：%s", notifyTransportErrText(err))
	}
	_ = c.Quit()
	return nil
}

// notifyEmailMessage 组装 UTF-8 纯文本邮件（正文 base64，避免中文被截断）。
func notifyEmailMessage(from string, to []string, title, content string) string {
	var b strings.Builder
	b.WriteString("From: " + from + "\r\n")
	b.WriteString("To: " + strings.Join(normalizeNotifyReceivers(to), ", ") + "\r\n")
	b.WriteString("Subject: " + mime.BEncoding.Encode("UTF-8", title) + "\r\n")
	b.WriteString("MIME-Version: 1.0\r\n")
	b.WriteString("Content-Type: text/plain; charset=UTF-8\r\n")
	b.WriteString("Content-Transfer-Encoding: base64\r\n")
	b.WriteString("\r\n")
	encoded := base64.StdEncoding.EncodeToString([]byte(content))
	for len(encoded) > 76 {
		b.WriteString(encoded[:76] + "\r\n")
		encoded = encoded[76:]
	}
	b.WriteString(encoded + "\r\n")
	return b.String()
}

// ---------------------------------------------------------------- HA 通知转发

// ForwardHA 接收 HA persistent_notification 新增事件：开关开启时异步转发到已启用渠道。
// 平台自身写入的通知（notification_id 以 stickykee_ 开头）跳过，避免自我转发。
func (s *NotifyService) ForwardHA(n ha.HANotification) {
	id := strings.TrimSpace(n.NotificationID)
	if id == "" || strings.HasPrefix(id, "stickykee_") {
		return
	}
	cfg, _, err := s.loadConfig(context.Background())
	if err != nil || !cfg.HAForward || len(enabledNotifyChannelNames(cfg)) == 0 {
		return
	}
	if !s.markForwarded(fmt.Sprintf("%d:%s", n.InstanceID, id)) {
		return
	}
	title := strings.TrimSpace(n.Title)
	if title == "" {
		title = "Home Assistant 通知"
	}
	content := strings.TrimSpace(n.Message)
	if content == "" {
		content = title
	}
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
		defer cancel()
		res, err := s.Send(ctx, title, content, nil)
		if err != nil {
			s.log.Warn("ha notification forward failed", "instance", n.InstanceID, "notification", id, "err", err)
			return
		}
		for _, ch := range res.Channels {
			if !ch.OK {
				s.log.Warn("ha notification channel failed", "channel", ch.Channel, "err", ch.Error)
			}
		}
		s.log.Info("ha notification forwarded", "instance", n.InstanceID, "notification", id, "sent", res.Sent)
	}()
}

// markForwarded 去重：同一通知在窗口期内只转发一次；返回 false 表示重复。
func (s *NotifyService) markForwarded(key string) bool {
	now := time.Now()
	s.fwdMu.Lock()
	defer s.fwdMu.Unlock()
	for k, at := range s.forward {
		if now.Sub(at) > notifyForwardDedupTTL {
			delete(s.forward, k)
		}
	}
	if at, ok := s.forward[key]; ok && now.Sub(at) <= notifyForwardDedupTTL {
		return false
	}
	s.forward[key] = now
	return true
}

// ---------------------------------------------------------------- HTTP 接口

// SendAPI POST /api/v1/notify/send 管理员手动发送一条通知到全部已启用渠道。
func (s *NotifyService) SendAPI(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可发送通知")
		return
	}
	var body struct {
		Title   string `json:"title"`
		Content string `json:"content"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	res, err := s.Send(r.Context(), body.Title, body.Content, nil)
	if err != nil {
		WriteErr(w, 400, "notify_failed", err.Error())
		return
	}
	WriteJSON(w, 200, res)
}

// TestAPI POST /api/v1/notify/test 管理员测试渠道；channel 为空时测全部已启用渠道。
func (s *NotifyService) TestAPI(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, 403, "forbidden", "仅管理员可测试通知渠道")
		return
	}
	var body struct {
		Channel string `json:"channel"`
	}
	_ = DecodeBody(r, &body)
	res, err := s.TestChannel(r.Context(), body.Channel)
	if err != nil {
		WriteErr(w, 400, "notify_failed", err.Error())
		return
	}
	WriteJSON(w, 200, res)
}

// notifyTransportErrText 去掉 *url.Error 里可能含凭据的完整 URL。
func notifyTransportErrText(err error) string {
	var uerr *url.Error
	if errors.As(err, &uerr) && uerr.Err != nil {
		err = uerr.Err
	}
	return diag.SanitizeCredentials(err.Error())
}

// notifyShortBody 截断响应体，避免把整页 HTML 写进错误信息。
func notifyShortBody(data []byte) string {
	s := strings.TrimSpace(string(data))
	s = diag.SanitizeCredentials(s)
	if len([]rune(s)) > 200 {
		s = string([]rune(s)[:200]) + "…"
	}
	if s == "" {
		return "(空响应)"
	}
	return s
}
