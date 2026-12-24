// Package jdfinance 对接京东金融（积存金）用户账户接口。
//
// 设计约束：
//   - 只读取当前用户自己的账户数据（基础信息 / 资产汇总 / 持仓明细 / 实时金价）；
//   - 认证凭据（Cookie）完全由用户在系统设置中自行填写并保存在服务端数据库，
//     本包不含任何硬编码的 Cookie、Token、设备指纹，也不把凭据写回浏览器；
//   - 与主业务解耦：本包只依赖标准库，任何模块可直接复用，便于后续扩展
//     （如定时同步、账单核对）。字段解析对上游类型漂移（数字/字符串混用）做了容错。
package jdfinance

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"time"
)

const (
	// defaultBaseURL 京东金融 H5 网关（抓包样本中的实际域名）。
	defaultBaseURL = "https://api.jdjygold.com"
	// DefaultProductSku 民生积存金；抓包样本中的唯一在售标的。
	DefaultProductSku = "21001001000001"
	// requestTimeout 单次上游请求超时。
	requestTimeout = 12 * time.Second
	// maxBodyBytes 上游响应体上限，防止异常大包占满内存。
	maxBodyBytes = 4 << 20
	// mobileUA 与抓包一致的移动端 UA；不含任何账号信息。
	mobileUA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
		"Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36/application=JDJR-App&clientType=android&src=jr8157"
)

// 错误码：handler 层据此映射 HTTP 状态与前端提示。
const (
	CodeNotConfigured     = "jd_not_configured"
	CodeBadCookie         = "jd_bad_cookie"
	CodeCredentialInvalid = "jd_credential_invalid"
	// CodeAccountNotOpened 登录态有效，但该京东账号没有开通积存金（上游 errorCode=100000）。
	CodeAccountNotOpened = "jd_account_not_opened"
	CodeUpstream         = "jd_upstream"
	CodeNetwork          = "jd_network"
	CodeTimeout          = "jd_timeout"
)

// Error 统一业务错误，供上层映射为 HTTP 响应。
type Error struct {
	Status  int
	Code    string
	Message string
}

func (e *Error) Error() string { return e.Message }

func notConfigured() error {
	return &Error{Status: 400, Code: CodeNotConfigured, Message: "尚未配置京东金融凭证，请先在设置页填写 Cookie"}
}

func credentialError(msg string) error {
	return &Error{Status: 400, Code: CodeCredentialInvalid, Message: msg}
}

func upstreamError(msg string) error {
	return &Error{Status: 502, Code: CodeUpstream, Message: msg}
}

// IsCredentialError 判断错误是否为「凭证失效」，调用方可据此决定是否降级。
func IsCredentialError(err error) bool {
	var je *Error
	return errors.As(err, &je) && je.Code == CodeCredentialInvalid
}

// Client 京东金融接口客户端。零状态共享，可并发调用。
type Client struct {
	baseURL    string
	productSku string
	// jrBaseURL 京东金融财富网关（挂单报告等 opdataapi 接口），与积存金 H5 网关分开。
	jrBaseURL string
	http      *http.Client
}

// NewClient 构造默认客户端。
func NewClient() *Client {
	return &Client{
		baseURL:    defaultBaseURL,
		productSku: DefaultProductSku,
		jrBaseURL:  jrGateway,
		http: &http.Client{
			Timeout: requestTimeout,
			Transport: &http.Transport{
				Proxy:                 http.ProxyFromEnvironment,
				MaxIdleConns:          8,
				MaxIdleConnsPerHost:   4,
				IdleConnTimeout:       60 * time.Second,
				TLSHandshakeTimeout:   8 * time.Second,
				ResponseHeaderTimeout: 10 * time.Second,
			},
		},
	}
}

// NewClientWithBaseURL 构造指向自定义网关地址的客户端（单元测试 / 私有网关用）。
func NewClientWithBaseURL(baseURL string) *Client {
	c := NewClient()
	c.baseURL = strings.TrimRight(baseURL, "/")
	return c
}

// ProductSku 当前使用的标的代码。
func (c *Client) ProductSku() string { return c.productSku }

// Credentials 用户自行填写的登录凭据（Cookie 字符串）。
type Credentials struct {
	Cookie string `json:"cookie"`
}

// NormalizeCookie 归一化用户粘贴的 Cookie：允许整段请求头、多行、多余分号与空格。
func NormalizeCookie(raw string) string {
	s := strings.TrimSpace(raw)
	if s == "" {
		return ""
	}
	if lower := strings.ToLower(s); strings.HasPrefix(lower, "cookie:") {
		s = s[len("cookie:"):]
	}
	lines := strings.FieldsFunc(s, func(r rune) bool { return r == '\n' || r == '\r' })
	parts := make([]string, 0, len(lines))
	for _, ln := range lines {
		ln = strings.TrimSpace(ln)
		ln = strings.TrimSuffix(ln, ";")
		if ln == "" {
			continue
		}
		parts = append(parts, ln)
	}
	out := strings.Join(parts, "; ")
	for strings.Contains(out, ";;") {
		out = strings.ReplaceAll(out, ";;", ";")
	}
	return strings.TrimSpace(out)
}

// MaxCookieLength Cookie 字符串长度上限，防止超长输入撑爆存储与请求头。
const MaxCookieLength = 8192

// ValidateCookie 本地格式校验（真正的有效性由上游接口验证）：
// 非空、长度受限、含键值对、不含控制字符（换行已在归一化阶段处理）。
func ValidateCookie(cookie string) error {
	s := strings.TrimSpace(cookie)
	if s == "" {
		return &Error{Status: 400, Code: CodeBadCookie, Message: "请填写京东金融 Cookie（至少包含 pt_key 与 pt_pin）"}
	}
	if len(s) > MaxCookieLength {
		return &Error{Status: 400, Code: CodeBadCookie, Message: "Cookie 过长，请确认粘贴的是单条 Cookie 而不是整段抓包内容"}
	}
	if len(s) < 20 || !strings.Contains(s, "=") {
		return &Error{Status: 400, Code: CodeBadCookie, Message: "Cookie 格式不正确，请粘贴完整的 Cookie 字符串（形如 pt_key=...; pt_pin=...）"}
	}
	for _, r := range s {
		if r < 0x20 || r == 0x7f {
			return &Error{Status: 400, Code: CodeBadCookie, Message: "Cookie 含非法控制字符，请重新复制"}
		}
	}
	return nil
}

// cookieValue 从 Cookie 串中取某个键的值。
func cookieValue(cookie, key string) string {
	for _, part := range strings.Split(cookie, ";") {
		k, v, ok := strings.Cut(strings.TrimSpace(part), "=")
		if !ok {
			continue
		}
		if strings.EqualFold(strings.TrimSpace(k), key) {
			return strings.TrimSpace(v)
		}
	}
	return ""
}

// call 发起一次上游请求并校验信封，返回 resultData 原始 JSON。
func (c *Client) call(ctx context.Context, cookie string, path string, reqData any, what string) (json.RawMessage, error) {
	if strings.TrimSpace(cookie) == "" {
		return nil, notConfigured()
	}
	raw, err := c.do(ctx, cookie, path, reqData, what)
	if err != nil {
		return nil, err
	}
	return unwrap(raw, what)
}

// callPublic 调免登录接口：不校验凭证、请求不带 Cookie 头。
//
// 行情类接口（期市速览、交易时段、内外盘价差）本来就无需登录，
// 走 call() 会被「尚未配置凭证」直接拦下，所以单独开一条。
func (c *Client) callPublic(ctx context.Context, path string, reqData any, what string) (json.RawMessage, error) {
	raw, err := c.do(ctx, "", path, reqData, what)
	if err != nil {
		return nil, err
	}
	return unwrap(raw, what)
}

func (c *Client) do(ctx context.Context, cookie, path string, reqData any, what string) ([]byte, error) {
	form := url.Values{}
	if reqData != nil {
		b, err := json.Marshal(reqData)
		if err != nil {
			return nil, upstreamError("请求参数序列化失败")
		}
		form.Set("reqData", string(b))
	} else {
		// 上游约定：即便无参数也要带空 reqData 字段
		form.Set("reqData", "")
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+path, strings.NewReader(form.Encode()))
	if err != nil {
		return nil, upstreamError("构造请求失败")
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("Origin", "https://m.jdjygold.com")
	req.Header.Set("Referer", "https://m.jdjygold.com/")
	req.Header.Set("X-Requested-With", "com.jd.jrapp")
	req.Header.Set("User-Agent", mobileUA)
	// 免登录接口不带 Cookie 头：空值写进去会被上游当成「空凭证」
	if strings.TrimSpace(cookie) != "" {
		req.Header.Set("Cookie", cookie)
	}
	// 不要手动设置 Accept-Encoding，交给 Transport 自动协商并解压

	resp, err := c.http.Do(req)
	if err != nil {
		return nil, transportError(err)
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, maxBodyBytes))
	if err != nil {
		return nil, transportError(err)
	}

	switch {
	case resp.StatusCode == http.StatusUnauthorized, resp.StatusCode == http.StatusForbidden:
		return nil, credentialError(fmt.Sprintf("京东金融拒绝了当前凭证（HTTP %d），Cookie 可能已过期，请重新抓取后更新", resp.StatusCode))
	case resp.StatusCode >= 500:
		return nil, upstreamError(fmt.Sprintf("京东金融「%s」服务异常（HTTP %d），请稍后重试", what, resp.StatusCode))
	case resp.StatusCode != http.StatusOK:
		return nil, upstreamError(fmt.Sprintf("京东金融「%s」请求失败（HTTP %d）", what, resp.StatusCode))
	}

	trimmed := bytes.TrimSpace(body)
	if len(trimmed) == 0 {
		return nil, upstreamError(fmt.Sprintf("京东金融「%s」返回空响应", what))
	}
	if trimmed[0] != '{' {
		// 失效 Cookie 常被重定向到登录页，返回 HTML
		low := bytes.ToLower(trimmed)
		if bytes.Contains(low, []byte("登录")) || bytes.Contains(low, []byte("login")) || bytes.Contains(low, []byte("<html")) {
			return nil, credentialError("京东金融凭证已失效，返回了登录页；请在京东金融 App 重新抓取 Cookie 后更新")
		}
		return nil, upstreamError(fmt.Sprintf("京东金融「%s」返回了非预期内容（可能触发风控），请稍后重试", what))
	}
	return trimmed, nil
}

// transportError 把底层网络错误转成友好提示。
func transportError(err error) error {
	if errors.Is(err, context.DeadlineExceeded) {
		return &Error{Status: 504, Code: CodeTimeout, Message: "请求京东金融超时，请检查服务器网络后重试"}
	}
	var ne net.Error
	if errors.As(err, &ne) && ne.Timeout() {
		return &Error{Status: 504, Code: CodeTimeout, Message: "请求京东金融超时，请检查服务器网络后重试"}
	}
	return &Error{Status: 502, Code: CodeNetwork, Message: "无法连接京东金融接口（api.jdjygold.com），请检查服务器网络或代理设置后重试"}
}

// envelope 京东金融统一响应信封。
type envelope struct {
	Success    *bool           `json:"success"`
	ResultCode *int            `json:"resultCode"`
	ResultMsg  string          `json:"resultMsg"`
	ResultData json.RawMessage `json:"resultData"`
}

// unwrap 校验响应是否成功，返回 resultData。
// 凭证类失败与上游故障分开报错，便于前端给出「更新凭证」或「稍后重试」的提示。
func unwrap(raw []byte, what string) (json.RawMessage, error) {
	var env envelope
	if err := json.Unmarshal(raw, &env); err != nil {
		return nil, upstreamError(fmt.Sprintf("解析京东金融「%s」响应失败", what))
	}
	ok := (env.ResultCode == nil || *env.ResultCode == 0) && (env.Success == nil || *env.Success)
	if ok {
		return env.ResultData, nil
	}
	msg := strings.TrimSpace(env.ResultMsg)
	if msg == "" {
		msg = "未知错误"
	}
	if looksLikeAuthFailure(msg) {
		return nil, credentialError("京东金融凭证已失效：" + msg + "。请在京东金融 App 重新抓取 Cookie 后更新")
	}
	return nil, upstreamError(fmt.Sprintf("京东金融「%s」返回异常：%s", what, msg))
}

// looksLikeAuthFailure 依据上游文案判断是否为登录态失效。
func looksLikeAuthFailure(msg string) bool {
	for _, kw := range []string{"登录", "未登陆", "token", "TOKEN", "Token", "cookie", "Cookie", "鉴权", "认证", "失效", "过期", "重新登陆", "无权限", "未授权"} {
		if strings.Contains(msg, kw) {
			return true
		}
	}
	return false
}

// ---- 上游字段容错取值（数字/字符串混用） ----

func num(m map[string]any, key string) float64 {
	if m == nil {
		return 0
	}
	switch v := m[key].(type) {
	case float64:
		return v
	case json.Number:
		f, _ := v.Float64()
		return f
	case string:
		f, err := strconv.ParseFloat(strings.TrimSpace(v), 64)
		if err != nil {
			return 0
		}
		return f
	case bool:
		if v {
			return 1
		}
	}
	return 0
}

func str(m map[string]any, key string) string {
	if m == nil {
		return ""
	}
	switch v := m[key].(type) {
	case string:
		return strings.TrimSpace(v)
	case float64:
		return strconv.FormatFloat(v, 'f', -1, 64)
	case json.Number:
		return v.String()
	}
	return ""
}

func uptime(m map[string]any, key string) int64 {
	if m == nil {
		return 0
	}
	switch v := m[key].(type) {
	case float64:
		return int64(v)
	case json.Number:
		n, _ := v.Int64()
		return n
	case string:
		n, err := strconv.ParseInt(strings.TrimSpace(v), 10, 64)
		if err != nil {
			return 0
		}
		return n
	}
	return 0
}

// intOf 取整型字段（兼容数字/字符串），用于 totalCount 这类计数。
func intOf(m map[string]any, key string) int {
	if m == nil {
		return 0
	}
	switch v := m[key].(type) {
	case float64:
		return int(v)
	case json.Number:
		n, _ := v.Int64()
		return int(n)
	case string:
		n, err := strconv.Atoi(strings.TrimSpace(v))
		if err != nil {
			return 0
		}
		return n
	}
	return 0
}

// firstStr 按候选键顺序取第一个非空字符串，兼容上游字段改名（如 jrid / jrId）。
func firstStr(m map[string]any, keys ...string) string {
	for _, k := range keys {
		if v := str(m, k); v != "" {
			return v
		}
	}
	return ""
}

// keysOf 返回对象的键名列表（只看键、不取值），最多 12 个，用于在错误信息里暴露字段漂移而不泄露数据。
func keysOf(m map[string]any) string {
	if len(m) == 0 {
		return "空对象"
	}
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	if len(keys) > 12 {
		keys = append(keys[:12], "…")
	}
	return strings.Join(keys, ",")
}

// mergeObjects 把嵌套对象/数组中的标量字段摊平成单层 map，供字段读取使用。
//
// 上游不同接口把账号与资产信息放在不同深度（resultData.data 直接带、
// data.account.userInfo 里、data.list[0] 里都有出现过），只按固定层级取会漏字段。
// 合并规则：外层优先；外层是 null / 空串时用内层的值补位；最多下探 6 层。
func mergeObjects(root any) map[string]any {
	out := make(map[string]any)
	var walk func(node any, depth int)
	walk = func(node any, depth int) {
		if depth > 6 {
			return
		}
		switch t := node.(type) {
		case map[string]any:
			keys := make([]string, 0, len(t))
			for k := range t {
				keys = append(keys, k)
			}
			sort.Strings(keys)
			for _, k := range keys {
				switch v := t[k].(type) {
				case map[string]any, []any:
					walk(v, depth+1)
				case string:
					// 上游偶尔把子对象序列化成字符串返回（如 "data":"{\"jrid\":...}"）。
					if inner, ok := parseEmbeddedJSON(v); ok {
						walk(inner, depth+1)
						continue
					}
					if cur, exists := out[k]; !exists || isEmptyScalar(cur) {
						out[k] = v
					}
				default:
					if cur, exists := out[k]; !exists || isEmptyScalar(cur) {
						out[k] = t[k]
					}
				}
			}
		case []any:
			for _, item := range t {
				walk(item, depth+1)
			}
		}
	}
	walk(root, 0)
	return out
}

// parseEmbeddedJSON 尝试把「序列化成字符串的子对象」还原为结构，非 JSON 时返回 false。
func parseEmbeddedJSON(s string) (any, bool) {
	t := strings.TrimSpace(s)
	if len(t) < 2 || (t[0] != '{' && t[0] != '[') {
		return nil, false
	}
	var v any
	if err := json.Unmarshal([]byte(t), &v); err != nil {
		return nil, false
	}
	switch v.(type) {
	case map[string]any, []any:
		return v, true
	}
	return nil, false
}

// isEmptyScalar 判断标量是否为空位（nil 或空字符串），空位允许被内层值覆盖。
func isEmptyScalar(v any) bool {
	switch s := v.(type) {
	case nil:
		return true
	case string:
		return strings.TrimSpace(s) == ""
	}
	return false
}

// deepPaths 返回对象内部的键路径列表（形如 data.totalGram、list[0].jrid），只列键不列值，
// 用于在错误信息里暴露字段漂移，同时不泄露任何数据。
func deepPaths(v any, maxDepth int) string {
	paths := make([]string, 0, 16)
	const limit = 16
	var walk func(prefix string, node any, depth int)
	walk = func(prefix string, node any, depth int) {
		if len(paths) >= limit || depth > maxDepth {
			return
		}
		switch t := node.(type) {
		case map[string]any:
			keys := make([]string, 0, len(t))
			for k := range t {
				keys = append(keys, k)
			}
			sort.Strings(keys)
			for _, k := range keys {
				if len(paths) >= limit {
					return
				}
				p := k
				if prefix != "" {
					p = prefix + "." + k
				}
				paths = append(paths, p)
				walk(p, t[k], depth+1)
			}
		case []any:
			for i, item := range t {
				if len(paths) >= limit {
					return
				}
				p := fmt.Sprintf("%s[%d]", prefix, i)
				paths = append(paths, p)
				walk(p, item, depth+1)
			}
		}
	}
	walk("", v, 0)
	if len(paths) == 0 {
		return "空对象"
	}
	if len(paths) > 12 {
		paths = append(paths[:12], "…")
	}
	return strings.Join(paths, ",")
}

func obj(m map[string]any, key string) map[string]any {
	if m == nil {
		return nil
	}
	if v, ok := m[key].(map[string]any); ok {
		return v
	}
	return nil
}

func list(m map[string]any, key string) []any {
	if m == nil {
		return nil
	}
	if v, ok := m[key].([]any); ok {
		return v
	}
	return nil
}
