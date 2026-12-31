package handler

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/creator"
	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/market"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

// 创作者中心文章发布。
//
// 使用「设置 → 接口与密钥 → 京东创作者中心」独立保存的 Cookie（creator.jr.jd.com /
// gcp.jr.jd.com 的登录态可能与京东金融 App 的 Cookie 不同，不能复用）：
//   - 凭据落库前用 AES-256-GCM 加密，保存时立即调创作者账号接口验证；
//   - 写操作（存草稿/发布）限流并写审计日志，凭据永不明文回传；
//   - 发布正文来自服务端量化报告（QuantReport.Markdown），
//     客户端只提供标题/话题/圈子等可选覆盖。
const creatorPrefKey = "creator_center"

type Creator struct {
	userPrefs *store.UserPrefs
	vault     *secure.Keyring
	monitor   *GoldMonitor
	client    *creator.Client
	ai        *AI

	mu       sync.Mutex
	writeLog map[string][]time.Time
	accCache map[string]*creatorAccountEntry
}

// creatorAccountTTL 创作者账号探针缓存（避免状态轮询打爆上游）。
const creatorAccountTTL = 10 * time.Minute

type creatorAccountEntry struct {
	at  time.Time
	acc *creator.Account
}

// NewCreator 构造创作者中心 handler。monitor 可为 nil（无最新报告时发布接口给出明确错误）；
// ai 用于文章/动态的润色与生成（沿用用户在「设置 → AI」中配置的模型）。
func NewCreator(userPrefs *store.UserPrefs, vault *secure.Keyring, monitor *GoldMonitor, ai *AI) *Creator {
	return &Creator{
		userPrefs: userPrefs,
		vault:     vault,
		monitor:   monitor,
		client:    creator.NewClient(),
		ai:        ai,
		writeLog:  make(map[string][]time.Time),
		accCache:  make(map[string]*creatorAccountEntry),
	}
}

// auditCreator 审计日志：只记账号/动作/结果，绝不记录 Cookie 或正文全文。
func auditCreator(action, username, outcome string, extra ...any) {
	args := []any{"action", action, "user", username, "outcome", outcome}
	args = append(args, extra...)
	slog.Info("[audit] creator_center", args...)
}

func (h *Creator) allowWrite(username string) bool {
	now := time.Now()
	h.mu.Lock()
	defer h.mu.Unlock()
	hist := h.writeLog[username]
	keep := hist[:0]
	for _, t := range hist {
		if now.Sub(t) < time.Minute {
			keep = append(keep, t)
		}
	}
	if len(keep) >= 4 {
		h.writeLog[username] = keep
		return false
	}
	h.writeLog[username] = append(keep, now)
	return true
}

// saveCredential 加密保存创作者中心 Cookie。
func (h *Creator) saveCredential(ctx context.Context, username, cookie string) error {
	if h.vault == nil || !h.vault.Ready() {
		return errors.New("服务端加密密钥未就绪，已拒绝明文存储")
	}
	sealed, err := h.vault.SealText(cookie)
	if err != nil {
		return err
	}
	raw, err := json.Marshal(jdCredential{V: 2, Cipher: sealed, SavedAt: time.Now().UnixMilli()})
	if err != nil {
		return err
	}
	if err := h.userPrefs.Set(ctx, username, creatorPrefKey, string(raw)); err != nil {
		return err
	}
	h.mu.Lock()
	delete(h.accCache, username)
	h.mu.Unlock()
	return nil
}

// loadCookie 读取并解密当前账号的创作者中心 Cookie（与京东金融凭据相互独立）。
func (h *Creator) loadCookie(ctx context.Context, username string) (string, bool) {
	if username == "" || h.userPrefs == nil {
		return "", false
	}
	raw := h.userPrefs.Get(ctx, username, creatorPrefKey)
	if strings.TrimSpace(raw) == "" {
		return "", false
	}
	var cred jdCredential
	if err := json.Unmarshal([]byte(raw), &cred); err != nil {
		return "", false
	}
	if strings.TrimSpace(cred.Cipher) != "" {
		if h.vault == nil {
			return "", false
		}
		cookie, err := h.vault.OpenText(cred.Cipher)
		if err != nil || strings.TrimSpace(cookie) == "" {
			return "", false
		}
		return cookie, true
	}
	// 兼容可能存在的旧明文结构
	cookie := strings.TrimSpace(cred.Cookie)
	return cookie, cookie != ""
}

// currentAccount 带 10 分钟缓存的创作者账号探针。
func (h *Creator) currentAccount(ctx context.Context, username, cookie string) (*creator.Account, error) {
	h.mu.Lock()
	if ent, ok := h.accCache[username]; ok && time.Now().Before(ent.at.Add(creatorAccountTTL)) {
		h.mu.Unlock()
		return ent.acc, nil
	}
	h.mu.Unlock()

	acc, err := h.client.Account(ctx, cookie)
	h.mu.Lock()
	if err == nil {
		cp := *acc
		h.accCache[username] = &creatorAccountEntry{at: time.Now(), acc: &cp}
		acc = h.accCache[username].acc
	} else {
		delete(h.accCache, username)
	}
	h.mu.Unlock()
	if err != nil {
		return nil, err
	}
	return acc, nil
}

type reportSource struct {
	title    string
	summary  string
	markdown string
	atMs     int64
}

// resolveReport 取要发布的报告内容：优先用请求体携带的 markdown（客户端编辑后的正文），
// 否则由监控器最近一次完整量化结果生成适合手机阅读的创作者中心文章（无表格、无外链、
// 不含第三方平台名称），而不是直接发布带大量数据表的完整内部报告。
func (h *Creator) resolveReport(bodyTitle, bodySummary, bodyMarkdown string, res *market.QuantResult) (*reportSource, error) {
	if bodyMarkdown == "" {
		if res == nil {
			return nil, errors.New("no_report")
		}
		md := creatorArticleMarkdown(res)
		if strings.TrimSpace(md) == "" {
			return nil, errors.New("no_report")
		}
		at := res.AsOfMs
		if res.Report != nil && res.Report.GeneratedAt > 0 {
			at = res.Report.GeneratedAt
		}
		if at == 0 {
			at = time.Now().UnixMilli()
		}
		return &reportSource{summary: creatorArticleSummary(res), markdown: md, atMs: at}, nil
	}
	return &reportSource{title: bodyTitle, summary: bodySummary, markdown: bodyMarkdown, atMs: time.Now().UnixMilli()}, nil
}

// defaultTitle 默认标题：积存金量化决策分析报告（MM-DD HH:MM）·操作建议
func defaultTitle(atMs int64, action string) string {
	t := time.UnixMilli(atMs).In(time.FixedZone("CST", 8*3600))
	title := "积存金量化决策分析报告（" + t.Format("01-02 15:04") + "）"
	if action != "" && len([]rune(action)) <= 12 {
		title += "·" + action
	}
	return creator.CleanTitle(title)
}

// SaveConfig PUT /creator/config 保存并即时校验创作者中心 Cookie。
//
// 创作者中心（creator.jr.jd.com / gcp.jr.jd.com）的登录态与京东金融 App 的
// Cookie 可能不同，因此单独保存、单独验证，不复用 jd_finance 凭据。
func (h *Creator) SaveConfig(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	if username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	if !h.allowWrite(username) {
		auditCreator("save_config", username, "rate_limited")
		WriteErr(w, 429, "too_many_requests", "操作过于频繁，请一分钟后再试")
		return
	}
	var body struct {
		Cookie string `json:"cookie"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求格式不正确")
		return
	}
	cookie := jdfinance.NormalizeCookie(body.Cookie)
	if err := validateCreatorCookie(cookie); err != nil {
		auditCreator("save_config", username, "fail", "reason", "validation")
		WriteErr(w, 400, "bad_cookie", err.Error())
		return
	}
	if h.vault == nil || !h.vault.Ready() {
		WriteErr(w, 503, "secure_unavailable", "服务端加密密钥未就绪，已拒绝保存凭据（不允许明文存储）")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 40*time.Second)
	defer cancel()
	acc, err := h.client.Account(ctx, cookie)
	if err != nil {
		auditCreator("save_config", username, "fail", "reason", "upstream_verify")
		slog.Warn("[creator_center] 验证登录态失败", "user", username, "err", err)
		var exp *creator.ErrCredentialExpired
		if errors.As(err, &exp) {
			WriteErr(w, 401, "credential_expired", "京东创作者中心登录态校验未通过：请确认粘贴的是已登录 creator.jr.jd.com 的请求 Cookie")
			return
		}
		var up *creator.ErrUpstream
		if errors.As(err, &up) {
			WriteErr(w, 400, "upstream_error", "创作者中心接口失败（code="+strconv.Itoa(up.Code)+"）："+up.Msg)
			return
		}
		var ne net.Error
		if errors.As(err, &ne) && ne.Timeout() {
			WriteErr(w, 504, "upstream_timeout", "连接京东创作者中心超时，请稍后重试；若持续失败请检查服务器到 gcp.jr.jd.com 的网络")
			return
		}
		WriteErr(w, 502, "upstream_unreachable", "连接京东创作者中心失败："+err.Error())
		return
	}
	if err := h.saveCredential(r.Context(), username, cookie); err != nil {
		auditCreator("save_config", username, "fail", "reason", err.Error())
		WriteErr(w, 500, "internal", "凭证保存失败")
		return
	}
	auditCreator("save_config", username, "ok", "encrypted", true)
	WriteJSON(w, 200, map[string]any{
		"configured": true,
		"saved_at":   time.Now().UnixMilli(),
		"creator_ok": true,
		"uid":        acc.UID,
		"user_name":  acc.UserName,
		"user_level": acc.UserLevel,
		"avatar":     acc.UserImage,
		"message":    "创作者中心登录态校验通过，已加密保存",
	})
}

// ClearConfig DELETE /creator/config 清除已保存的创作者中心 Cookie。
func (h *Creator) ClearConfig(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	if username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	if err := h.userPrefs.Set(r.Context(), username, creatorPrefKey, ""); err != nil {
		WriteErr(w, 500, "internal", "清除失败")
		return
	}
	h.mu.Lock()
	delete(h.accCache, username)
	h.mu.Unlock()
	auditCreator("clear_config", username, "ok")
	WriteJSON(w, 200, map[string]any{"ok": true})
}

func validateCreatorCookie(cookie string) error {
	s := strings.TrimSpace(cookie)
	if s == "" {
		return errors.New("请粘贴京东创作者中心 Cookie（creator.jr.jd.com 任意请求的 Cookie 请求头）")
	}
	if len(s) > jdfinance.MaxCookieLength {
		return errors.New("Cookie 过长，请确认粘贴的是单条 Cookie 而不是整段抓包内容")
	}
	if len(s) < 20 || !strings.Contains(s, "=") {
		return errors.New("Cookie 格式不正确，请粘贴完整的 Cookie 字符串")
	}
	for _, r := range s {
		if r < 0x20 || r == 0x7f {
			return errors.New("Cookie 含非法控制字符，请重新复制")
		}
	}
	return nil
}

// Status GET /creator/status 创作者中心接入状态（不返回任何凭据）。
func (h *Creator) Status(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	cookie, ok := h.loadCookie(r.Context(), username)
	if !ok {
		WriteJSON(w, 200, map[string]any{"configured": false})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	acc, aerr := h.currentAccount(ctx, username, cookie)
	if aerr != nil {
		var exp *creator.ErrCredentialExpired
		msg := "创作者中心接口暂时不可用：" + aerr.Error()
		if errors.As(aerr, &exp) {
			msg = "京东创作者中心登录态已失效（验证未通过），请在「设置 → 接口与密钥 → 京东创作者中心」重新保存 Cookie"
		}
		WriteJSON(w, 200, map[string]any{"configured": true, "creator_ok": false, "message": msg})
		return
	}
	WriteJSON(w, 200, map[string]any{
		"configured": true,
		"creator_ok": true,
		"uid":        acc.UID,
		"user_name":  acc.UserName,
		"user_level": acc.UserLevel,
		"avatar":     acc.UserImage,
	})
}

// Preview POST /creator/preview 预览将要发布的文章（不产生任何写操作）。
func (h *Creator) Preview(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Title    string `json:"title"`
		Summary  string `json:"summary"`
		Markdown string `json:"markdown"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	res := h.latestQuant()
	src, err := h.resolveReport(body.Title, body.Summary, body.Markdown, res)
	if err != nil {
		WriteErr(w, 409, "no_report", "暂无可发布的量化报告：请先在「积存金监控」触发一次分析，或等后台定时分析产出最新结论")
		return
	}
	title := body.Title
	if title == "" {
		title = defaultTitle(src.atMs, h.latestAction(res))
	}
	summary := body.Summary
	if summary == "" {
		summary = src.summary
	}
	if summary == "" {
		summary = firstSentence(src.markdown)
	}
	elementList, _ := creator.MarkdownToElements(src.markdown)
	WriteJSON(w, 200, map[string]any{
		"title":          title,
		"summary":        summary,
		"markdown":       src.markdown,
		"preview_text":   creator.PreviewText(src.markdown),
		"markdown_chars": len(src.markdown),
		"block_count":    blockCount(elementList),
		"report_at_ms":   src.atMs,
	})
}

// Publish POST /creator/publish 把量化报告发布为创作者中心文章。
func (h *Creator) Publish(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	var body struct {
		Title     string   `json:"title"`
		Summary   string   `json:"summary"`
		Markdown  string   `json:"markdown"`
		CircleIDs []int64  `json:"circle_ids"`
		Topics    []string `json:"topics"`
		AsDraft   bool     `json:"as_draft"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	if !h.allowWrite(username) {
		auditCreator("publish", username, "rate_limited")
		WriteErr(w, 429, "too_many_requests", "操作过于频繁，请一分钟后再试")
		return
	}
	cookie, ok := h.loadCookie(r.Context(), username)
	if !ok {
		WriteErr(w, 401, "not_configured", "尚未配置京东创作者中心凭据，请先在「设置 → 接口与密钥 → 京东创作者中心」保存 Cookie")
		return
	}
	res := h.latestQuant()
	src, err := h.resolveReport(body.Title, body.Summary, body.Markdown, res)
	if err != nil {
		WriteErr(w, 409, "no_report", "暂无可发布的量化报告：请先在「积存金监控」触发一次分析，或等后台定时分析产出最新结论")
		return
	}
	title := body.Title
	if title == "" {
		title = defaultTitle(src.atMs, h.latestAction(res))
	}
	title = creator.CleanTitle(title)
	if len([]rune(title)) > creator.TitleLenMax {
		WriteErr(w, 400, "title_too_long", "文章标题最多 "+strconv.Itoa(creator.TitleLenMax)+" 个字")
		return
	}
	if title == "" {
		WriteErr(w, 400, "bad_title", "标题清洗后为空，请提供有效标题")
		return
	}
	summary := body.Summary
	if summary == "" {
		summary = src.summary
	}
	if summary == "" {
		summary = firstSentence(src.markdown)
	}
	elementList, err := creator.MarkdownToElements(src.markdown)
	if err != nil {
		WriteErr(w, 500, "internal", "报告正文转换失败："+err.Error())
		return
	}
	params := creator.NewArticleParams(title, summary, elementList)
	for _, id := range body.CircleIDs {
		params.CircleList = append(params.CircleList, id)
	}
	for _, t := range body.Topics {
		if t = trimTopic(t); t != "" {
			params.TopicList = append(params.TopicList, t)
		}
	}

	ctx, cancel := context.WithTimeout(r.Context(), 60*time.Second)
	defer cancel()

	// 标题查重（存草稿同样走校验，避免重名堆积）
	chk, cerr := h.client.Check(ctx, cookie, params)
	if cerr != nil {
		h.writePublishError(w, username, cerr)
		return
	}
	if chk.Exist {
		auditCreator("publish", username, "title_exists", "title", title)
		WriteErr(w, 409, "title_exists", "已存在同名文章，请换一个标题或修改原文章")
		return
	}

	var data json.RawMessage
	if body.AsDraft {
		data, err = h.client.Save(ctx, cookie, params)
	} else {
		data, err = h.client.Publish(ctx, cookie, params)
	}
	if err != nil {
		h.writePublishError(w, username, err)
		return
	}
	auditCreator("publish", username, "ok", "mode", modeString(body.AsDraft), "title", title)
	id, url := articleIDAndURL(data)
	WriteJSON(w, 200, map[string]any{
		"ok":         true,
		"mode":       modeString(body.AsDraft),
		"title":      title,
		"article_id": id,
		"url":        url,
		"raw":        data,
	})
}

// Articles GET /creator/articles?page=&size= 当前账号最近文章（核对发布结果）。
func (h *Creator) Articles(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	cookie, ok := h.loadCookie(r.Context(), username)
	if !ok {
		WriteErr(w, 401, "not_configured", "尚未配置京东创作者中心凭据，请先在「设置 → 接口与密钥 → 京东创作者中心」保存 Cookie")
		return
	}
	page := 1
	size := 10
	if v := r.URL.Query().Get("page"); v != "" {
		if p, aerr := strconv.Atoi(v); aerr == nil && p >= 1 {
			page = p
		}
	}
	if v := r.URL.Query().Get("size"); v != "" {
		if s, aerr := strconv.Atoi(v); aerr == nil && s >= 1 && s <= 50 {
			size = s
		}
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	list, err := h.client.List(ctx, cookie, page, size)
	if err != nil {
		h.writePublishError(w, username, err)
		return
	}
	if list == nil {
		list = []creator.Article{}
	}
	WriteJSON(w, 200, map[string]any{"list": list, "page": page, "size": size})
}

// latestQuant 取监控器最近一次完整量化结果（含报告）；监控器未启用时为 nil。
func (h *Creator) latestQuant() *market.QuantResult {
	if h.monitor == nil {
		return nil
	}
	return h.monitor.LatestQuant()
}

func (h *Creator) latestAction(res *market.QuantResult) string {
	if res == nil {
		return ""
	}
	return res.Decision.Action
}

func (h *Creator) writePublishError(w http.ResponseWriter, username string, err error) {
	var exp *creator.ErrCredentialExpired
	var up *creator.ErrUpstream
	switch {
	case errors.As(err, &exp):
		auditCreator("publish", username, "credential_expired")
		WriteErr(w, 401, "credential_expired", "京东创作者中心登录态已失效（验证未通过），请在「设置 → 接口与密钥 → 京东创作者中心」重新保存 Cookie")
	case errors.As(err, &up):
		auditCreator("publish", username, "upstream_error", "code", up.Code)
		WriteErr(w, 400, "upstream_error", up.Msg)
	default:
		auditCreator("publish", username, "error", "reason", err.Error())
		WriteErr(w, 500, "internal", "发布失败："+err.Error())
	}
}

func modeString(asDraft bool) string {
	if asDraft {
		return "draft"
	}
	return "publish"
}

func trimTopic(t string) string {
	t = strings.TrimSpace(t)
	t = strings.TrimPrefix(t, "#")
	t = strings.TrimSuffix(t, "#")
	return strings.TrimSpace(t)
}

// firstSentence 取报告 Markdown 第一句非空非标题行，用于默认摘要。
func firstSentence(md string) string {
	for _, line := range strings.Split(md, "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		line = strings.TrimPrefix(line, "- ")
		line = strings.TrimPrefix(line, "> ")
		if strings.HasPrefix(line, "#") {
			continue
		}
		r := []rune(line)
		if len(r) > 80 {
			return string(r[:80]) + "…"
		}
		return line
	}
	return ""
}

func blockCount(elementsJSON string) int {
	var arr []struct {
		Type    int    `json:"type"`
		Content string `json:"content"`
	}
	if err := json.Unmarshal([]byte(elementsJSON), &arr); err != nil {
		return 0
	}
	return len(arr)
}

// articleIDAndURL 从发布/保存响应里尽力提取文章 id 与详情页地址。
func articleIDAndURL(data json.RawMessage) (int64, string) {
	var m map[string]any
	if len(data) == 0 || json.Unmarshal(data, &m) != nil {
		return 0, ""
	}
	for _, k := range []string{"pageId", "id", "contentId", "articleId"} {
		if v, ok := m[k]; ok {
			switch n := v.(type) {
			case float64:
				return int64(n), ""
			case string:
				if n != "" {
					return 0, creator.URL(n)
				}
			}
		}
	}
	return 0, ""
}
