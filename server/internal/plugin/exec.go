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

// Executor 功能插件动作执行器：代插件发起 HTTPS 请求。
// 只允许清单 httpHosts 声明过的域名；重定向目标同样二次校验，避免借跳转绕过白名单。
type Executor struct {
	client *http.Client
}

// NewExecutor 构造执行器（30s 连接/请求硬上限，实际按动作 timeout 收紧）。
func NewExecutor() *Executor {
	return &Executor{client: &http.Client{Timeout: 30 * time.Second}}
}

var (
	tplRe = regexp.MustCompile(`\{\{\s*(config|input)\.([A-Za-z0-9_.-]+)\s*\}\}`)
	// wholeRe 匹配「整个字符串就是一个占位」的情形，用于保留原始类型（数字/布尔/数组）。
	wholeRe = regexp.MustCompile(`^\s*\{\{\s*(config|input)\.([A-Za-z0-9_.-]+)\s*\}\}\s*$`)
)

// Run 执行插件声明的动作。
func (e *Executor) Run(ctx context.Context, m Manifest, cfg map[string]string, name string, input map[string]any) (*ActionResult, error) {
	a, ok := m.Actions[name]
	if !ok {
		return nil, perr("action_not_found", "插件没有声明动作：%s", name)
	}
	if !hasPerm(m, "http") {
		return nil, perr("permission_denied", "插件未获得 http 权限")
	}
	if input == nil {
		input = map[string]any{}
	}
	typed := typedConfig(m, cfg)

	rawURL := renderTemplate(a.URL, typed, input)
	u, err := url.Parse(strings.TrimSpace(rawURL))
	if err != nil || u.Scheme != "https" || u.Host == "" {
		return nil, perr("invalid_url", "动作 %s 的最终地址不是合法 https 地址", name)
	}
	if !hostAllowed(u.Host, m.HTTPHosts) {
		return nil, perr("host_not_allowed", "域名 %s 未在 httpHosts 声明", u.Host)
	}

	body, err := renderBody(a.Body, typed, input)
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
		req.Header.Set(k, renderTemplate(v, typed, input))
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

func renderTemplate(s string, cfg map[string]any, input map[string]any) string {
	return tplRe.ReplaceAllStringFunc(s, func(tok string) string {
		sub := tplRe.FindStringSubmatch(tok)
		if len(sub) != 3 {
			return ""
		}
		v, ok := lookup(sources(cfg, input), sub[1], sub[2])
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

func renderBody(raw json.RawMessage, cfg, input map[string]any) ([]byte, error) {
	if len(bytes.TrimSpace(raw)) == 0 {
		return nil, nil
	}
	var v any
	if err := json.Unmarshal(raw, &v); err != nil {
		return nil, err
	}
	return json.Marshal(renderValue(v, cfg, input))
}

func renderValue(v any, cfg, input map[string]any) any {
	switch t := v.(type) {
	case string:
		if m := wholeRe.FindStringSubmatch(t); len(m) == 3 {
			if val, ok := lookup(sources(cfg, input), m[1], m[2]); ok {
				return val
			}
			return ""
		}
		return renderTemplate(t, cfg, input)
	case map[string]any:
		for k, child := range t {
			t[k] = renderValue(child, cfg, input)
		}
		return t
	case []any:
		for i := range t {
			t[i] = renderValue(t[i], cfg, input)
		}
		return t
	default:
		return v
	}
}

func sources(cfg, input map[string]any) map[string]map[string]any {
	return map[string]map[string]any{"config": cfg, "input": input}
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
