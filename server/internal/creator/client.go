package creator

// 京东金融创作者服务平台（creator.jr.jd.com）文章发布客户端。
//
// 接口契约（2026-12-31 基于已登录浏览器 + 前端 JS 反编译实证）：
//   - 基址 https://gcp.jr.jd.com/creatorservice/，JSON 请求，鉴权为京东 passport
//     会话 Cookie（与京东金融凭据同一套 pt_key/pt_pin 会话，.jd.com 域）；
//   - 响应包裹 {code, msg, data}，code=200 成功；code=10600000 表示登录态失效；
//   - 发布链路：article/check（标题查重）→ article/publish（发布）或
//     article/save（存草稿）；正文为 elementList（JSON 字符串，元素 {type,content}，
//     type 2 = HTML 文本块）。

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"
)

// BaseURL 创作者中心 API 基址。
const BaseURL = "https://gcp.jr.jd.com/creatorservice"

// ErrCredentialExpired 京东登录态（Cookie）失效，需要用户重新保存京东金融凭据。
type ErrCredentialExpired struct{ Detail string }

func (e *ErrCredentialExpired) Error() string {
	if e.Detail != "" {
		return "京东创作者中心登录态已失效：" + e.Detail
	}
	return "京东创作者中心登录态已失效"
}

// ErrUpstream 上游业务失败（携带 code 与 msg）。
type ErrUpstream struct {
	Code int    `json:"code"`
	Msg  string `json:"msg"`
}

func (e *ErrUpstream) Error() string {
	return fmt.Sprintf("创作者中心接口失败（code=%d）：%s", e.Code, e.Msg)
}

// Client 创作者中心 API 客户端。
type Client struct {
	base   string
	client *http.Client
	// upload 用于预签名直传/分片上传等可能持续数分钟的大文件请求（不设整体超时，由调用方 ctx 控制）。
	upload *http.Client
}

// NewClient 构造客户端。
func NewClient() *Client {
	dialer := &net.Dialer{Timeout: 8 * time.Second, KeepAlive: 30 * time.Second}
	tr := &http.Transport{
		Proxy: http.ProxyFromEnvironment,
		// 优先走 IPv4：部分服务器 IPv6 出口不可用时，Go 默认双栈拨号会在 TLS 握手前长时间卡住。
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			if strings.HasPrefix(network, "tcp") {
				if conn, err := dialer.DialContext(ctx, "tcp4", addr); err == nil {
					return conn, nil
				}
			}
			return dialer.DialContext(ctx, network, addr)
		},
		MaxIdleConns:    10,
		IdleConnTimeout: 90 * time.Second,
		// 明确使用 TLS 1.2+ 与经典椭圆曲线，避免 Go 默认附带 ML-KEM 后
		// ClientHello 过大，在部分网络中间设备上被丢包导致 TLS handshake timeout。
		TLSClientConfig: &tls.Config{
			MinVersion:       tls.VersionTLS12,
			CurvePreferences: []tls.CurveID{tls.X25519, tls.CurveP256, tls.CurveP384},
		},
		TLSHandshakeTimeout:   15 * time.Second,
		ExpectContinueTimeout: 1 * time.Second,
	}
	return &Client{
		base:   BaseURL,
		client: &http.Client{Timeout: 30 * time.Second, Transport: tr},
		upload: &http.Client{Transport: tr},
	}
}

// envelope 统一响应包裹。
type envelope struct {
	Code int             `json:"code"`
	Msg  string          `json:"msg"`
	Data json.RawMessage `json:"data"`
}

func (c *Client) do(ctx context.Context, cookie, path string, body any, out any) error {
	return c.doMethod(ctx, http.MethodPost, cookie, path, body, out)
}

func (c *Client) doMethod(ctx context.Context, method, cookie, path string, body any, out any) error {
	var rd io.Reader
	if body != nil {
		// 与官方前端 JSON.stringify 一致：不转义 < > &（两者解析等价，保持字节同源便于比对）
		var buf bytes.Buffer
		enc := json.NewEncoder(&buf)
		enc.SetEscapeHTML(false)
		if err := enc.Encode(body); err != nil {
			return err
		}
		rd = bytes.NewReader(bytes.TrimSuffix(buf.Bytes(), []byte("\n")))
	}
	req, err := http.NewRequestWithContext(ctx, method, c.base+path, rd)
	if err != nil {
		return err
	}
	req.Header.Set("Cookie", cookie)
	req.Header.Set("Content-Type", "application/json;charset=utf-8")
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
	req.Header.Set("Referer", "https://creator.jr.jd.com/")
	req.Header.Set("Origin", "https://creator.jr.jd.com")

	resp, err := c.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 5<<20))
	if err != nil {
		return err
	}
	if resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden {
		return &ErrCredentialExpired{Detail: fmt.Sprintf("HTTP %d", resp.StatusCode)}
	}
	var env envelope
	if err := json.Unmarshal(raw, &env); err != nil {
		return fmt.Errorf("创作者中心响应格式异常（HTTP %d）：%s", resp.StatusCode, truncate(string(raw), 200))
	}
	switch {
	case env.Code == 200:
		if out != nil && len(env.Data) > 0 {
			return json.Unmarshal(env.Data, out)
		}
		return nil
	case env.Code == 10600000:
		return &ErrCredentialExpired{Detail: env.Msg}
	default:
		return &ErrUpstream{Code: env.Code, Msg: env.Msg}
	}
}

// Account 当前创作者账号（只读探针，同时取 uid）。
type Account struct {
	ID        int64  `json:"id"`
	UID       string `json:"uid"`
	UserPin   string `json:"userPin"`
	UserName  string `json:"userName"`
	UserImage string `json:"userImageUrl"`
	UserLevel int    `json:"userLevel"`
}

// Account 读取当前登录态的创作者账号（只读探针；网络类失败自动重试一次）。
// 官方发布页前端调用方式为 GET /creatorservice/account/current/account；
// 若误用 POST，京东网关会返回 code=10300000「系统错误」，看起来像 Cookie 校验失败。
func (c *Client) Account(ctx context.Context, cookie string) (*Account, error) {
	var out Account
	var err error
	for attempt := 0; attempt < 2; attempt++ {
		out = Account{}
		err = c.doMethod(ctx, http.MethodGet, cookie, "/account/current/account", nil, &out)
		if err == nil {
			return &out, nil
		}
		var exp *ErrCredentialExpired
		var up *ErrUpstream
		if errors.As(err, &exp) || errors.As(err, &up) {
			return nil, err
		}
		if attempt == 0 {
			select {
			case <-ctx.Done():
				return nil, err
			case <-time.After(600 * time.Millisecond):
			}
		}
	}
	return nil, err
}

// ArticleParams 文章发布/保存请求体。
//
// 字段与官方「发布文章」页（creator.jr.jd.com/#/publish/article）createParams 输出
// 逐字段对齐（2026-12-31 反编译 publishArticle chunk 实证）：type=1 图文、
// 无圈子/话题/券/活动/保险挂件时，官方发送的正是下面这套固定字段组合；
// article/save（存草稿）与 article/publish 使用同一请求体形态。
type ArticleParams struct {
	PageID          string `json:"pageId"`
	Name            string `json:"name"`
	ElementList     string `json:"elementList"` // JSON 字符串：[{type,content}]
	LongImageURL    string `json:"longImageUrl"`
	ShareImageURL   string `json:"shareImageUrl"`
	CircleList      []any  `json:"circleList,omitempty"`
	TopicList       []any  `json:"topicList,omitempty"`
	Commentable     bool   `json:"commentable"`
	Type            int    `json:"type"`
	ScheduleEndTime string `json:"scheduleEndTime"`
	HideHead        bool   `json:"hideHead"`
	HidePublisher   bool   `json:"hidePublisher"`
	BeginTimestamp  string `json:"beginTimestamp"`
	EndTimestamp    string `json:"endTimestamp"`
	Copyright       string `json:"copyright"`
	SKU             any    `json:"sku"`
	ContentType     any    `json:"contentType"`
	RedirectParam   any    `json:"redirectParam"`
	PushFlag        int    `json:"pushFlag"`
	Summary         string `json:"summary"`
	RelationList    []any  `json:"relationList"`
	EID             string `json:"eid"`
}

// NewArticleParams 构造普通图文文章（type=1）参数。
// 无封面图时 longImageUrl/shareImageUrl 为空串（官方形态），
// 无跳转配置时 redirectParam 为空对象（type=1 官方不发 redirectUrl 键）。
func NewArticleParams(title, summary, elementList string) *ArticleParams {
	return &ArticleParams{
		PageID:          "",
		Name:            title,
		ElementList:     elementList,
		Commentable:     true,
		Type:            1,
		ScheduleEndTime: "",
		HideHead:        false,
		HidePublisher:   false,
		Copyright:       "1",
		SKU:             nil,
		ContentType:     nil,
		RedirectParam:   map[string]string{},
		PushFlag:        0,
		Summary:         summary,
		RelationList:    []any{},
		EID:             "",
	}
}

// Article 单篇文章（列表/详情返回结构，按上游字段做宽松解析）。
type Article struct {
	ID           int64  `json:"id"`
	PageID       string `json:"pageId"`
	Name         string `json:"name"`
	Summary      string `json:"summary"`
	Cover        string `json:"coverImageUrl"`
	ShareURL     string `json:"shareUrl"`
	Status       any    `json:"status"`
	ModifiedTime any    `json:"modifiedTime"`
	ReadNum      int64  `json:"readNum"`
	LikeNum      int64  `json:"likeNum"`
	CommentNum   int64  `json:"commentNum"`
}

// CheckResult 标题查重结果。
type CheckResult struct {
	Exist bool `json:"exist"`
}

// Check 发布前校验（标题查重等）。
func (c *Client) Check(ctx context.Context, cookie string, p *ArticleParams) (*CheckResult, error) {
	var out CheckResult
	if err := c.do(ctx, cookie, "/article/check", p, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Save 保存/更新文章（存草稿；pageId 非空时为更新已有文章）。
func (c *Client) Save(ctx context.Context, cookie string, p *ArticleParams) (json.RawMessage, error) {
	return c.doCapture(ctx, cookie, "/article/save", p)
}

// Publish 发布文章。
func (c *Client) Publish(ctx context.Context, cookie string, p *ArticleParams) (json.RawMessage, error) {
	return c.doCapture(ctx, cookie, "/article/publish", p)
}

// List 文章列表（按页）。
func (c *Client) List(ctx context.Context, cookie string, page, size int) ([]Article, error) {
	body := map[string]any{"page": page, "pageSize": size}
	var out struct {
		List     []Article `json:"list"`
		Total    int       `json:"total"`
		TotalNum int       `json:"totalNum"`
	}
	if err := c.do(ctx, cookie, "/article/list", body, &out); err != nil {
		return nil, err
	}
	if out.List == nil {
		// 兼容 data 直接是数组的响应形态。
		var arr []Article
		if err := c.do(ctx, cookie, "/article/list", body, &arr); err != nil {
			return nil, err
		}
		return arr, nil
	}
	return out.List, nil
}

// doCapture 与 do 相同，但成功时返回原始 data（发布/保存的返回结构不确定，留原样）。
func (c *Client) doCapture(ctx context.Context, cookie, path string, body any) (json.RawMessage, error) {
	var captured json.RawMessage
	err := c.doWithCapture(ctx, cookie, path, body, &captured)
	if err != nil {
		return nil, err
	}
	return captured, nil
}

func (c *Client) doWithCapture(ctx context.Context, cookie, path string, body any, out *json.RawMessage) error {
	var rd io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return err
		}
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.base+path, rd)
	if err != nil {
		return err
	}
	req.Header.Set("Cookie", cookie)
	req.Header.Set("Content-Type", "application/json;charset=utf-8")
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
	req.Header.Set("Referer", "https://creator.jr.jd.com/")
	req.Header.Set("Origin", "https://creator.jr.jd.com")

	resp, err := c.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 5<<20))
	if err != nil {
		return err
	}
	if resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden {
		return &ErrCredentialExpired{Detail: fmt.Sprintf("HTTP %d", resp.StatusCode)}
	}
	var env envelope
	if err := json.Unmarshal(raw, &env); err != nil {
		return fmt.Errorf("创作者中心响应格式异常（HTTP %d）：%s", resp.StatusCode, truncate(string(raw), 200))
	}
	switch {
	case env.Code == 200:
		if out != nil {
			*out = env.Data
		}
		return nil
	case env.Code == 10600000:
		return &ErrCredentialExpired{Detail: env.Msg}
	default:
		return &ErrUpstream{Code: env.Code, Msg: env.Msg}
	}
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "…"
}

// URL 文章详情页地址（供发布结果展示跳转）。
func URL(pageID string) string {
	return "https://content.jr.jd.com/article/index.html?pageId=" + url.QueryEscape(pageID)
}

// TitleLenMax 标题最大长度（官方发布页 validator：文章标题最多输入 48 个字）。
const TitleLenMax = 48

// reEmoji 标题里的表情符号与修饰符。官方发布页在提交前用正则剥离同类字符，
// 这里覆盖主要 emoji 区段 + 变体选择符/连接符，保证清洗后的标题能通过上游校验。
var reEmoji = regexp.MustCompile(`[\x{200D}\x{20E3}\x{2122}\x{2139}\x{231A}-\x{231B}\x{2328}\x{23CF}\x{23E9}-\x{23FA}\x{24C2}\x{25AA}-\x{25FE}\x{2600}-\x{27BF}\x{2934}-\x{2935}\x{2B05}-\x{2B07}\x{2B1B}-\x{2B1C}\x{2B50}\x{2B55}\x{1F000}-\x{1FAFF}\x{3030}\x{303D}\x{FE00}-\x{FE0F}]`)

// CleanTitle 去掉标题里的 emoji（上游不允许 emoji 标题）。
// 全角括号一并转半角（上游标题对全角括号容忍度未知，半角最稳）。
func CleanTitle(title string) string {
	title = strings.ReplaceAll(title, "（", "(")
	title = strings.ReplaceAll(title, "）", ")")
	title = reEmoji.ReplaceAllString(title, "")
	return strings.TrimSpace(title)
}
