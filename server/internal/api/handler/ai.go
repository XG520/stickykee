package handler

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"stickykee/server/internal/diag"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

const (
	// 交互式请求（卡片生成 / 连通测试）超时。
	aiInteractiveTimeout = 90 * time.Second
	// 后台任务的 HTTP 超时必须大于其调用方 context（诊断 / 日志分析均为 3 分钟），
	// 否则长上下文推理会在 context 到期之前被 client 提前打断。
	aiBackgroundTimeout = 5 * time.Minute
)

// AI OpenAI 兼容接口转发：前端卡片工作室的「AI 生成」功能经本端点请求模型。
// 配置解析顺序：当前用户自己的 ai_config（必须含 key）→ 管理员全局 ai_config。
// key 永不回传明文，也不允许前端直接持有——转发时由后端注入；
// 落库时与京东凭据共用同一把静态加密密钥环（AES-256-GCM），数据库里不出现明文 key。
type AI struct {
	userPrefs *store.UserPrefs
	repo      *store.InstanceRepo
	vault     *secure.Keyring
	client    *http.Client
	bgClient  *http.Client
}

func NewAI(userPrefs *store.UserPrefs, repo *store.InstanceRepo, vault *secure.Keyring) *AI {
	return &AI{
		userPrefs: userPrefs,
		repo:      repo,
		vault:     vault,
		client:    &http.Client{Timeout: aiInteractiveTimeout},
		bgClient:  &http.Client{Timeout: aiBackgroundTimeout},
	}
}

// sealedPrefix 与 secure.Keyring.SealText 的密文前缀保持一致，用于区分历史明文。
const sealedPrefix = "v1:"

func isSealedAIKey(v string) bool { return strings.HasPrefix(strings.TrimSpace(v), sealedPrefix) }

// sealAIKey 加密 api_key。密钥环不可用时返回错误，由调用方拒绝保存——绝不退化为明文存储。
func sealAIKey(vault *secure.Keyring, plain string) (string, error) {
	if strings.TrimSpace(plain) == "" {
		return "", nil
	}
	if vault == nil || !vault.Ready() {
		return "", errors.New("服务端加密密钥未就绪，已拒绝明文存储 API Key")
	}
	return vault.SealText(plain)
}

// openAIKey 解密 api_key。历史明文（无 v1: 前缀）原样返回以兼容旧配置；
// 有密文但密钥环不可用或校验失败时返回空串，视为未配置，不静默降级。
func openAIKey(vault *secure.Keyring, stored string) string {
	s := strings.TrimSpace(stored)
	if s == "" {
		return ""
	}
	if !isSealedAIKey(s) {
		return s
	}
	if vault == nil || !vault.Ready() {
		return ""
	}
	plain, err := vault.OpenText(s)
	if err != nil {
		return ""
	}
	return plain
}

type aiConfig struct {
	BaseURL string `json:"base_url"`
	APIKey  string `json:"api_key"`
	Model   string `json:"model"`
}

func parseAIConfig(raw string) aiConfig {
	var cfg aiConfig
	if raw != "" {
		_ = json.Unmarshal([]byte(raw), &cfg)
	}
	return cfg
}

// loadAIConfig 解析配置并解密 api_key。
func loadAIConfig(vault *secure.Keyring, raw string) aiConfig {
	cfg := parseAIConfig(raw)
	cfg.APIKey = openAIKey(vault, cfg.APIKey)
	return cfg
}

// resolveConfig 返回当前请求实际生效的 AI 配置及来源（user / global / none）。
// 用户自配的 key 优先；没有则回退管理员全局配置。
func (h *AI) resolveConfig(r *http.Request) (aiConfig, string) {
	return h.resolveConfigFor(r.Context(), rUsername(r))
}

// resolveConfigFor 按用户名解析生效配置（诊断等后台任务没有 http.Request 时使用）。
func (h *AI) resolveConfigFor(ctx context.Context, username string) (aiConfig, string) {
	if username != "" {
		own := loadAIConfig(h.vault, h.userPrefs.Get(ctx, username, "ai_config"))
		if strings.TrimSpace(own.APIKey) != "" && aiBaseURLError(own.BaseURL) == nil {
			return own, "user"
		}
	}
	globalRaw, _ := h.repo.GetPref(ctx, "ai_config")
	global := loadAIConfig(h.vault, globalRaw)
	if strings.TrimSpace(global.APIKey) != "" && aiBaseURLError(global.BaseURL) == nil {
		return global, "global"
	}
	return aiConfig{}, "none"
}

// normalizeBase 补默认地址并去掉尾部斜杠。
func normalizeBase(base string) string {
	base = strings.TrimSpace(base)
	if base == "" {
		return "https://api.openai.com/v1"
	}
	return strings.TrimRight(base, "/")
}

// aiBaseURLError 校验自定义 Base URL：必须是 http(s)，禁止内嵌账号密码与 query/fragment。
// 明文 http 仅允许回环与内网地址（本地 Ollama / 局域网网关），公网必须 https，
// 否则 API Key 会以明文经网络传输。
func aiBaseURLError(raw string) error {
	s := strings.TrimSpace(raw)
	if s == "" {
		return nil // 走默认 https://api.openai.com/v1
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
			return errors.New("公网 Base URL 必须使用 https（http 会让 API Key 明文传输）")
		}
	default:
		return errors.New("Base URL 必须以 http:// 或 https:// 开头")
	}
	if u.RawQuery != "" || u.Fragment != "" {
		return errors.New("Base URL 不能包含查询参数或锚点")
	}
	return nil
}

// isPrivateHost 判断是否回环 / 内网 / 本地域名（用于放行明文 http 的本地模型服务）。
func isPrivateHost(host string) bool {
	h := strings.ToLower(strings.Trim(host, "[]"))
	if h == "" {
		return false
	}
	if h == "localhost" || strings.HasSuffix(h, ".local") || strings.HasSuffix(h, ".lan") {
		return true
	}
	ip := net.ParseIP(h)
	if ip == nil {
		return false
	}
	return ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast()
}

// upstream 以 OpenAI chat/completions 协议请求模型，返回原始 JSON 与耗时。
func (h *AI) upstream(ctx context.Context, cfg aiConfig, payload map[string]any) ([]byte, int, time.Duration, error) {
	return h.do(h.client, ctx, cfg, payload)
}

// do 使用指定 client 发起请求：交互式请求与后台长任务使用不同的超时。
func (h *AI) do(client *http.Client, ctx context.Context, cfg aiConfig, payload map[string]any) ([]byte, int, time.Duration, error) {
	// 写入时已校验，这里再兜一次：历史配置可能早于校验逻辑落库，
	// 不能把 API Key 明文发到公网 http 地址。
	if err := aiBaseURLError(cfg.BaseURL); err != nil {
		return nil, 0, 0, err
	}
	upBody, _ := json.Marshal(payload)
	start := time.Now()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, normalizeBase(cfg.BaseURL)+"/chat/completions", bytes.NewReader(upBody))
	if err != nil {
		return nil, 0, 0, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+cfg.APIKey)

	resp, err := client.Do(req)
	if err != nil {
		return nil, 0, time.Since(start), err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	return raw, resp.StatusCode, time.Since(start), err
}

// 单次转发允许的消息数与总字符数上限（前端卡片/主题生成的常见用量远低于此）。
const (
	aiMaxMessages    = 40
	aiMaxTotalChars  = 160000
	aiUpstreamErrCap = 300
)

// aiAllowedRole 允许转发给上游的角色。system 由前端注入技能文档，需保留；
// tool/function 等不在本端点支持范围内，直接拒绝。
func aiAllowedRole(role string) bool {
	switch strings.ToLower(strings.TrimSpace(role)) {
	case "system", "user", "assistant":
		return true
	default:
		return false
	}
}

// upstreamErrorText 截断上游错误体，并在回传前端前做一次脱敏：
// 部分网关会把请求内容（含 Authorization）回显在错误里。
func upstreamErrorText(raw []byte) string {
	s := string(raw[:min(len(raw), aiUpstreamErrCap)])
	return diag.RedactForAI(s, nil)
}

// redactAIMessages 对外发的用户消息逐条脱敏，返回处理后的消息与命中条数。
// 只改写 content 文本，保留 role/name 等其余字段与顺序。
func redactAIMessages(in []map[string]string) ([]map[string]string, int) {
	out := make([]map[string]string, 0, len(in))
	hits := 0
	for _, m := range in {
		cp := make(map[string]string, len(m))
		for k, v := range m {
			cp[k] = v
		}
		if content, ok := cp["content"]; ok {
			if fixed := diag.RedactForAI(content, nil); fixed != content {
				cp["content"] = fixed
				hits++
			}
		}
		out = append(out, cp)
	}
	return out, hits
}

// Chat POST /ai/chat 请求体：{ messages: [{role, content}, ...] }（OpenAI chat 格式）。
// 非流式转发 {base_url}/chat/completions，按统一响应包返回模型 JSON。
func (h *AI) Chat(w http.ResponseWriter, r *http.Request) {
	cfg, _ := h.resolveConfig(r)
	if cfg.APIKey == "" {
		WriteErr(w, 400, "ai_not_configured", "请先在「设置 → AI」配置 API Key（或由管理员配置全局 AI）")
		return
	}
	if strings.TrimSpace(cfg.Model) == "" {
		WriteErr(w, 400, "ai_not_configured", "请先在「设置 → AI」配置模型名称")
		return
	}

	var body struct {
		Messages []map[string]string `json:"messages"`
	}
	if err := DecodeBody(r, &body); err != nil || len(body.Messages) == 0 {
		WriteErr(w, 400, "bad_request", "messages 不能为空")
		return
	}
	// 限制上下文规模与角色白名单，防止异常大请求打满上游配额，
	// 也避免前端透传 tool/function 等本端点不支持的 role 造成协议歧义。
	total := 0
	for _, m := range body.Messages {
		if !aiAllowedRole(m["role"]) {
			WriteErr(w, 400, "bad_request", "不支持的消息角色："+m["role"])
			return
		}
		c := m["content"]
		if len(c) > 48000 {
			WriteErr(w, 400, "bad_request", "单条消息过长")
			return
		}
		total += len(c)
	}
	if len(body.Messages) > aiMaxMessages || total > aiMaxTotalChars {
		WriteErr(w, 400, "bad_request", "上下文规模超出上限，请精简后重试")
		return
	}
	// 用户可能在输入里主动粘贴凭据（API Key / 密码 / Cookie）。
	// 与日志、诊断链路共用同一套脱敏规则，绝不把用户主动输入的敏感信息原样送到上游。
	messages, redacted := redactAIMessages(body.Messages)
	if redacted > 0 {
		// 响应头告知前端已脱敏；不改动上游 JSON 结构，避免破坏 OpenAI 兼容解析。
		w.Header().Set("X-AI-Redacted-Messages", strconv.Itoa(redacted))
		slog.Info("ai chat: redacted credentials in user input", "messages", redacted, "user", rUsername(r))
	}

	raw, status, _, err := h.upstream(r.Context(), cfg, map[string]any{
		"model":       cfg.Model,
		"messages":    messages,
		"temperature": 0.3,
	})
	if err != nil {
		WriteErr(w, 502, "ai_upstream", "请求模型服务失败："+err.Error())
		return
	}
	if status != http.StatusOK {
		WriteErr(w, 502, "ai_upstream", "模型服务返回 "+http.StatusText(status)+"："+upstreamErrorText(raw))
		return
	}

	// 上游 JSON 原样作为 data 返回，前端按 OpenAI 响应结构取 choices[0].message.content。
	var out any
	if err := json.Unmarshal(raw, &out); err != nil {
		WriteErr(w, 502, "ai_upstream", "模型返回内容不是合法 JSON")
		return
	}
	WriteJSON(w, 200, out)
}

// Test POST /ai/test 用已保存的有效配置发一条最小请求，验证 URL / Key / 模型是否可用。
func (h *AI) Test(w http.ResponseWriter, r *http.Request) {
	cfg, source := h.resolveConfig(r)
	if cfg.APIKey == "" {
		WriteErr(w, 400, "ai_not_configured", "尚未配置 API Key")
		return
	}
	if strings.TrimSpace(cfg.Model) == "" {
		WriteErr(w, 400, "ai_not_configured", "尚未配置模型名称")
		return
	}

	raw, status, elapsed, err := h.upstream(r.Context(), cfg, map[string]any{
		"model":      cfg.Model,
		"messages":   []map[string]string{{"role": "user", "content": "ping"}},
		"max_tokens": 1,
	})
	if err != nil {
		WriteErr(w, 502, "ai_upstream", "连接失败："+err.Error())
		return
	}
	if status != http.StatusOK {
		WriteErr(w, 502, "ai_upstream", "模型服务返回 "+http.StatusText(status)+"："+upstreamErrorText(raw))
		return
	}
	WriteJSON(w, 200, map[string]any{
		"ok":         true,
		"model":      cfg.Model,
		"base_url":   normalizeBase(cfg.BaseURL),
		"source":     source,
		"latency_ms": elapsed.Milliseconds(),
	})
}

// CompleteByUser 供后台任务（如诊断报告）按用户名调用模型，直接返回文本内容。
func (h *AI) CompleteByUser(ctx context.Context, username string, messages []map[string]any, temperature float64) (string, error) {
	cfg, _ := h.resolveConfigFor(ctx, username)
	if strings.TrimSpace(cfg.APIKey) == "" {
		return "", fmt.Errorf("尚未配置 AI：请在「设置 → AI」填写 API Key")
	}
	if strings.TrimSpace(cfg.Model) == "" {
		return "", fmt.Errorf("尚未配置 AI 模型名称")
	}
	raw, status, elapsed, err := h.do(h.bgClient, ctx, cfg, map[string]any{
		"model":       cfg.Model,
		"messages":    messages,
		"temperature": temperature,
	})
	if err != nil {
		// 长日志 + 长上下文推理可能超过 90 秒；这里用后台专用超时，并在超时报错时给出排查方向。
		if errors.Is(err, context.DeadlineExceeded) || elapsed >= aiBackgroundTimeout {
			return "", fmt.Errorf("请求模型服务超时（已等待 %d 秒）：请检查「设置 → AI」的 Base URL 是否以 /v1 结尾、模型是否可用，或缩小筛选的日志范围后重试", int(elapsed.Seconds()))
		}
		return "", fmt.Errorf("请求模型服务失败：%w", err)
	}
	if status != http.StatusOK {
		return "", fmt.Errorf("模型服务返回 %s：%s", http.StatusText(status), upstreamErrorText(raw))
	}
	var out struct {
		Choices []struct {
			Message struct {
				Content string `json:"content"`
			} `json:"message"`
		} `json:"choices"`
	}
	if err := json.Unmarshal(raw, &out); err != nil {
		return "", fmt.Errorf("模型返回内容无法解析")
	}
	if len(out.Choices) == 0 || strings.TrimSpace(out.Choices[0].Message.Content) == "" {
		return "", fmt.Errorf("模型返回为空")
	}
	return out.Choices[0].Message.Content, nil
}
