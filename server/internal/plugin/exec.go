package plugin

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// ActionResult 动作执行结果。非 2xx 也按结果返回，由前端决定如何展示。
type ActionResult struct {
	Status    int    `json:"status"`
	JSON      any    `json:"json,omitempty"`
	Text      string `json:"text,omitempty"`
	ElapsedMS int64  `json:"elapsedMs"`
}

// Notifier 通知能力（由服务端通知中心实现）。
type Notifier interface {
	Send(ctx context.Context, title, content string) error
}

// AICompleter AI 能力（由服务端 AI 转发实现，按用户名计费）。
type AICompleter interface {
	Complete(ctx context.Context, username string, messages []map[string]any, temperature float64) (string, error)
}

// DataReader 服务端只读数据（实体状态 / 实例列表），供 server 动作与 read 注入使用。
type DataReader interface {
	Entities(ctx context.Context) ([]map[string]any, error)
	Entity(ctx context.Context, entityID string) (map[string]any, error)
	Instances(ctx context.Context) ([]map[string]any, error)
}

// SensorPublisher 把定时任务结果发布为 HA 传感器状态。
type SensorPublisher interface {
	Publish(ctx context.Context, entityID, state string, attributes map[string]any) error
}

// Services 插件执行时可用的服务端能力；未注入的能力在插件申请对应权限时明确报不可用，
// 绝不静默降级（避免插件以为动作成功而实际什么也没发生）。
type Services struct {
	Notify  Notifier
	AI      AICompleter
	Data    DataReader
	Publish SensorPublisher
	// User 调用者用户名：AI 走该用户的配置，HA 操作用该用户的 token。
	User string
}

// Executor 功能插件动作执行器。
// http 动作代插件发起 HTTPS 请求，只允许清单 httpHosts 声明过的域名；
// 重定向目标同样二次校验，避免借跳转绕过白名单。
type Executor struct {
	client *http.Client
}

// NewExecutor 构造执行器（30s 连接/请求硬上限，实际按动作 timeout 收紧）。
func NewExecutor() *Executor {
	return &Executor{client: &http.Client{Timeout: 30 * time.Second}}
}

var (
	tplRe = regexp.MustCompile(`\{\{\s*(config|input|read)\.([A-Za-z0-9_.-]+)\s*\}\}`)
	// wholeRe 匹配「整个字符串就是一个占位」的情形，用于保留原始类型（数字/布尔/数组）。
	wholeRe = regexp.MustCompile(`^\s*\{\{\s*(config|input|read)\.([A-Za-z0-9_.-]+)\s*\}\}\s*$`)
)

// Run 执行插件声明的动作。source 决定动作类型（http / notify / ai / server）。
func (e *Executor) Run(ctx context.Context, m Manifest, cfg map[string]string, name string, input map[string]any, svc Services) (*ActionResult, error) {
	a, ok := m.Actions[name]
	if !ok {
		return nil, perr("action_not_found", "插件没有声明动作：%s", name)
	}
	if input == nil {
		input = map[string]any{}
	}
	typed := typedConfig(m, cfg)
	read, err := resolveRead(ctx, m, a, svc, typed)
	if err != nil {
		return nil, err
	}
	switch a.Source {
	case "notify":
		if !hasPerm(m, "notify") {
			return nil, perr("permission_denied", "插件未获得 notify 权限")
		}
		return runNotify(ctx, a, typed, input, read, svc)
	case "ai":
		if !hasPerm(m, "ai") {
			return nil, perr("permission_denied", "插件未获得 ai 权限")
		}
		return runAI(ctx, a, typed, input, read, svc)
	case "server":
		if !hasPerm(m, "data.read") {
			return nil, perr("permission_denied", "插件未获得 data.read 权限")
		}
		return runServer(ctx, a, typed, input, read, svc)
	}
	return e.runHTTP(ctx, m, a, name, typed, input, read)
}

// runHTTP 代发 HTTPS 请求（原有 v1 行为）。
func (e *Executor) runHTTP(ctx context.Context, m Manifest, a Action, name string, typed, input, read map[string]any) (*ActionResult, error) {
	if !hasPerm(m, "http") {
		return nil, perr("permission_denied", "插件未获得 http 权限")
	}
	rawURL := renderTemplate(a.URL, typed, input, read)
	u, err := url.Parse(strings.TrimSpace(rawURL))
	if err != nil || u.Scheme != "https" || u.Host == "" {
		return nil, perr("invalid_url", "动作 %s 的最终地址不是合法 https 地址", name)
	}
	if !hostAllowed(u.Host, m.HTTPHosts) {
		return nil, perr("host_not_allowed", "域名 %s 未在 httpHosts 声明", u.Host)
	}

	body, err := renderBody(a.Body, typed, input, read)
	if err != nil {
		return nil, perr("invalid_body", "动作 %s 的请求体渲染失败：%v", name, err)
	}
	var reader io.Reader
	if len(body) > 0 {
		reader = bytes.NewReader(body)
	}
	req, err := http.NewRequestWithContext(ctx, a.Method, u.String(), reader)
	if err != nil {
		return nil, perr("invalid_request", "构造请求失败：%v", err)
	}
	for k, v := range a.Headers {
		req.Header.Set(k, renderTemplate(v, typed, input, read))
	}
	if len(body) > 0 && req.Header.Get("Content-Type") == "" {
		req.Header.Set("Content-Type", "application/json")
	}
	req.Header.Set("User-Agent", "StickyKee-Plugin/1")

	timeout := time.Duration(a.Timeout) * time.Second
	if timeout <= 0 {
		timeout = 15 * time.Second
	}
	if timeout > 60*time.Second {
		timeout = 60 * time.Second
	}
	ctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	req = req.WithContext(ctx)

	slim := &http.Client{
		Timeout: timeout,
		CheckRedirect: func(r *http.Request, via []*http.Request) error {
			if len(via) >= 3 {
				return fmt.Errorf("重定向次数过多")
			}
			if r.URL.Scheme != "https" || !hostAllowed(r.URL.Host, m.HTTPHosts) {
				return fmt.Errorf("重定向目标 %s 未在 httpHosts 声明", r.URL.Host)
			}
			return nil
		},
	}
	start := time.Now()
	resp, err := slim.Do(req)
	if err != nil {
		return nil, perr("request_failed", "请求失败：%v", err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if err != nil {
		return nil, perr("read_failed", "读取响应失败：%v", err)
	}
	out := &ActionResult{Status: resp.StatusCode, ElapsedMS: time.Since(start).Milliseconds()}
	trimmed := bytes.TrimSpace(raw)
	if len(trimmed) > 0 && (trimmed[0] == '{' || trimmed[0] == '[') {
		var parsed any
		if json.Unmarshal(trimmed, &parsed) == nil {
			out.JSON = parsed
			return out, nil
		}
	}
	out.Text = string(raw)
	return out, nil
}

// runNotify 按 title / message 模板发通知（走服务端已启用的通知渠道）。
func runNotify(ctx context.Context, a Action, cfg, input, read map[string]any, svc Services) (*ActionResult, error) {
	if svc.Notify == nil {
		return nil, perr("service_unavailable", "服务端通知能力不可用")
	}
	title := strings.TrimSpace(renderTemplate(a.Title, cfg, input, read))
	if title == "" {
		title = "插件通知"
	}
	message := renderTemplate(a.Message, cfg, input, read)
	// 通知中心要求正文非空：只写了标题时用标题兜底。
	if strings.TrimSpace(message) == "" {
		message = title
	}
	if err := svc.Notify.Send(ctx, title, message); err != nil {
		return nil, perr("notify_failed", "发送通知失败：%v", err)
	}
	return &ActionResult{
		Status:    200,
		JSON:      map[string]any{"title": title, "message": message},
		Text:      strings.TrimSpace(title + "\n" + message),
		ElapsedMS: 0,
	}, nil
}

// runAI 用服务端已配置的 AI 模型执行提示词，结果按文本返回。
func runAI(ctx context.Context, a Action, cfg, input, read map[string]any, svc Services) (*ActionResult, error) {
	if svc.AI == nil {
		return nil, perr("service_unavailable", "服务端 AI 能力不可用")
	}
	messages := make([]map[string]any, 0, 2)
	if sys := strings.TrimSpace(renderTemplate(a.System, cfg, input, read)); sys != "" {
		messages = append(messages, map[string]any{"role": "system", "content": sys})
	}
	prompt := strings.TrimSpace(renderTemplate(a.Prompt, cfg, input, read))
	if prompt == "" {
		return nil, perr("invalid_input", "AI 动作的 prompt 渲染结果为空")
	}
	messages = append(messages, map[string]any{"role": "user", "content": prompt})
	start := time.Now()
	text, err := svc.AI.Complete(ctx, svc.User, messages, 0.3)
	if err != nil {
		return nil, perr("ai_failed", "调用 AI 失败：%v", err)
	}
	return &ActionResult{
		Status:    200,
		JSON:      map[string]any{"text": text, "content": text},
		Text:      text,
		ElapsedMS: time.Since(start).Milliseconds(),
	}, nil
}

// runServer 读取服务端内置的只读数据（实体状态 / 单个实体 / 实例列表）。
func runServer(ctx context.Context, a Action, cfg, input, read map[string]any, svc Services) (*ActionResult, error) {
	if svc.Data == nil {
		return nil, perr("service_unavailable", "服务端只读数据能力不可用")
	}
	start := time.Now()
	switch a.Query {
	case "entities":
		list, err := svc.Data.Entities(ctx)
		if err != nil {
			return nil, perr("read_failed", "读取实体失败：%v", err)
		}
		return &ActionResult{Status: 200, JSON: map[string]any{"items": list, "total": len(list)}, ElapsedMS: time.Since(start).Milliseconds()}, nil
	case "entity":
		id := strings.TrimSpace(renderTemplate(a.Entity, cfg, input, read))
		if id == "" {
			return nil, perr("invalid_input", "读取实体需要 entity 参数")
		}
		v, err := svc.Data.Entity(ctx, id)
		if err != nil {
			return nil, perr("read_failed", "读取实体 %s 失败：%v", id, err)
		}
		return &ActionResult{Status: 200, JSON: v, ElapsedMS: time.Since(start).Milliseconds()}, nil
	case "instances":
		list, err := svc.Data.Instances(ctx)
		if err != nil {
			return nil, perr("read_failed", "读取实例列表失败：%v", err)
		}
		return &ActionResult{Status: 200, JSON: map[string]any{"items": list, "total": len(list)}, ElapsedMS: time.Since(start).Milliseconds()}, nil
	}
	return nil, perr("invalid_query", "不支持的只读数据查询：%s", a.Query)
}

// resolveRead 把动作声明的 read 映射解析为 {{read.键}} 变量。
func resolveRead(ctx context.Context, m Manifest, a Action, svc Services, cfg map[string]any) (map[string]any, error) {
	if len(a.Read) == 0 {
		return nil, nil
	}
	if !hasPerm(m, "data.read") {
		return nil, perr("permission_denied", "插件未获得 data.read 权限")
	}
	if svc.Data == nil {
		return nil, perr("service_unavailable", "服务端只读数据能力不可用")
	}
	out := make(map[string]any, len(a.Read))
	for key, ref := range a.Read {
		ref = strings.TrimSpace(ref)
		switch {
		case ref == "entities":
			list, err := svc.Data.Entities(ctx)
			if err != nil {
				return nil, perr("read_failed", "读取实体列表失败：%v", err)
			}
			out[key] = list
		case ref == "instances":
			list, err := svc.Data.Instances(ctx)
			if err != nil {
				return nil, perr("read_failed", "读取实例列表失败：%v", err)
			}
			out[key] = list
		case strings.HasPrefix(ref, "entity:"):
			id := strings.TrimSpace(strings.TrimPrefix(ref, "entity:"))
			v, err := svc.Data.Entity(ctx, id)
			if err != nil {
				return nil, perr("read_failed", "读取实体 %s 失败：%v", id, err)
			}
			out[key] = v
		case strings.HasPrefix(ref, "config."):
			k := strings.TrimSpace(strings.TrimPrefix(ref, "config."))
			if v, ok := cfg[k]; ok {
				out[key] = v
			} else {
				out[key] = ""
			}
		default:
			return nil, perr("invalid_read", "read.%s 的来源不支持：%s", key, ref)
		}
	}
	return out, nil
}

// RenderResult 按页面 ResultSpec 把动作结果转成展示文本（供 /action 的可选 prevew 使用）。
func RenderResult(res *ActionResult, spec ResultSpec) string {
	if res == nil {
		return spec.Empty
	}
	if spec.Path != "" && res.JSON != nil {
		if v, ok := lookupPath(res.JSON, spec.Path); ok {
			if s, ok := v.(string); ok {
				return s
			}
			if b, err := json.MarshalIndent(v, "", "  "); err == nil {
				return string(b)
			}
		}
	}
	if res.JSON != nil {
		if b, err := json.MarshalIndent(res.JSON, "", "  "); err == nil {
			return string(b)
		}
	}
	if res.Text != "" {
		return res.Text
	}
	return spec.Empty
}

func hasPerm(m Manifest, p string) bool {
	for _, x := range m.Permissions {
		if x == p {
			return true
		}
	}
	return false
}

// typedConfig 按清单字段类型转换配置值，使数字/开关能直接进入 JSON 请求体。
func typedConfig(m Manifest, cfg map[string]string) map[string]any {
	out := make(map[string]any, len(cfg))
	for k, v := range cfg {
		out[k] = v
	}
	for _, f := range m.Config {
		v, ok := cfg[f.Key]
		if !ok {
			continue
		}
		switch f.Type {
		case "number":
			if n, err := strconv.ParseFloat(strings.TrimSpace(v), 64); err == nil {
				out[f.Key] = n
			}
		case "switch":
			out[f.Key] = v == "true" || v == "1" || v == "on"
		}
	}
	return out
}

func renderTemplate(s string, cfg map[string]any, input map[string]any, read map[string]any) string {
	return tplRe.ReplaceAllStringFunc(s, func(tok string) string {
		sub := tplRe.FindStringSubmatch(tok)
		if len(sub) != 3 {
			return ""
		}
		v, ok := lookup(sources(cfg, input, read), sub[1], sub[2])
		if !ok || v == nil {
			return ""
		}
		switch t := v.(type) {
		case string:
			return t
		case float64:
			return strconv.FormatFloat(t, 'f', -1, 64)
		case bool:
			if t {
				return "true"
			}
			return "false"
		default:
			if b, err := json.Marshal(v); err == nil {
				return string(b)
			}
			return fmt.Sprint(v)
		}
	})
}

func renderBody(raw json.RawMessage, cfg, input, read map[string]any) ([]byte, error) {
	if len(bytes.TrimSpace(raw)) == 0 {
		return nil, nil
	}
	var v any
	if err := json.Unmarshal(raw, &v); err != nil {
		return nil, err
	}
	return json.Marshal(renderValue(v, cfg, input, read))
}

func renderValue(v any, cfg, input, read map[string]any) any {
	switch t := v.(type) {
	case string:
		if m := wholeRe.FindStringSubmatch(t); len(m) == 3 {
			if val, ok := lookup(sources(cfg, input, read), m[1], m[2]); ok {
				return val
			}
			return ""
		}
		return renderTemplate(t, cfg, input, read)
	case map[string]any:
		for k, child := range t {
			t[k] = renderValue(child, cfg, input, read)
		}
		return t
	case []any:
		for i := range t {
			t[i] = renderValue(t[i], cfg, input, read)
		}
		return t
	default:
		return v
	}
}

func sources(cfg, input, read map[string]any) map[string]map[string]any {
	return map[string]map[string]any{"config": cfg, "input": input, "read": read}
}

func lookup(src map[string]map[string]any, group, path string) (any, bool) {
	root, ok := src[group]
	if !ok {
		return nil, false
	}
	var cur any = root
	for _, seg := range strings.Split(path, ".") {
		switch node := cur.(type) {
		case map[string]any:
			next, ok := node[seg]
			if !ok {
				return nil, false
			}
			cur = next
		case []any:
			idx, err := strconv.Atoi(seg)
			if err != nil || idx < 0 || idx >= len(node) {
				return nil, false
			}
			cur = node[idx]
		default:
			return nil, false
		}
	}
	return cur, true
}

// lookupPath 在已解析 JSON 上按 a.b.0.c 取值。
func lookupPath(v any, path string) (any, bool) {
	var cur any = v
	for _, seg := range strings.Split(strings.TrimSpace(path), ".") {
		if seg == "" {
			continue
		}
		switch node := cur.(type) {
		case map[string]any:
			next, ok := node[seg]
			if !ok {
				return nil, false
			}
			cur = next
		case []any:
			idx, err := strconv.Atoi(seg)
			if err != nil || idx < 0 || idx >= len(node) {
				return nil, false
			}
			cur = node[idx]
		default:
			return nil, false
		}
	}
	return cur, true
}
