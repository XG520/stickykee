package handler

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"

	"stickykee/server/internal/creator"
)

const (
	creatorDynamicMaxRunes = 3000
	creatorVideoTitleMin   = 5
	creatorVideoTitleMax   = 30
	creatorVideoMaxBytes   = 300 << 20
)

// PublishDynamic POST /creator/dynamic 发布纯文字动态（正文自动做第三方品牌/链接清理）。
func (h *Creator) PublishDynamic(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	if username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	var body struct {
		Content string `json:"content"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	content := creatorSafeMarkdownText(strings.TrimSpace(body.Content))
	if content == "" {
		WriteErr(w, 400, "empty_content", "动态内容不能为空")
		return
	}
	if len([]rune(content)) > creatorDynamicMaxRunes {
		WriteErr(w, 400, "content_too_long", "动态最多 "+strconv.Itoa(creatorDynamicMaxRunes)+" 个字")
		return
	}
	if !h.allowWrite(username) {
		auditCreator("dynamic_publish", username, "rate_limited")
		WriteErr(w, 429, "too_many_requests", "操作过于频繁，请一分钟后再试")
		return
	}
	cookie, ok := h.loadCookie(r.Context(), username)
	if !ok {
		WriteErr(w, 401, "not_configured", "尚未配置京东创作者中心凭据，请先在「设置 → 接口与密钥 → 京东创作者中心」保存 Cookie")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 60*time.Second)
	defer cancel()
	data, err := h.client.PublishDynamic(ctx, cookie, creator.NewDynamicParams(content))
	if err != nil {
		h.writePublishError(w, username, err)
		return
	}
	auditCreator("dynamic_publish", username, "ok", "chars", len([]rune(content)))
	WriteJSON(w, 200, map[string]any{"ok": true, "content": content, "raw": data})
}

// PublishVideo POST /creator/video/publish（multipart/form-data：title、duration 秒、file）。
// 服务端代理平台预签名/分片上传，上传完成后立即提交视频元数据。
func (h *Creator) PublishVideo(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	if username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, creatorVideoMaxBytes+8<<20)
	if err := r.ParseMultipartForm(8 << 20); err != nil {
		WriteErr(w, 400, "bad_request", "视频上传请求格式不正确或文件过大（最大 300MB）")
		return
	}
	if r.MultipartForm != nil {
		defer r.MultipartForm.RemoveAll()
	}
	title := creator.CleanTitle(strings.TrimSpace(r.FormValue("title")))
	titleLen := len([]rune(title))
	if titleLen < creatorVideoTitleMin || titleLen > creatorVideoTitleMax {
		WriteErr(w, 400, "bad_title", fmt.Sprintf("视频标题需 %d~%d 个字", creatorVideoTitleMin, creatorVideoTitleMax))
		return
	}
	duration, derr := strconv.Atoi(strings.TrimSpace(r.FormValue("duration")))
	if derr != nil || duration < 1 {
		WriteErr(w, 400, "bad_duration", "无法识别视频时长，请重新选择视频")
		return
	}
	file, hdr, err := r.FormFile("file")
	if err != nil {
		WriteErr(w, 400, "missing_file", "请选择要发布的视频文件")
		return
	}
	defer file.Close()
	if hdr.Size <= 0 {
		WriteErr(w, 400, "empty_file", "视频文件为空")
		return
	}
	if hdr.Size > creatorVideoMaxBytes {
		WriteErr(w, 400, "file_too_large", "视频文件不能超过 300MB")
		return
	}
	if !h.allowWrite(username) {
		auditCreator("video_publish", username, "rate_limited")
		WriteErr(w, 429, "too_many_requests", "操作过于频繁，请一分钟后再试")
		return
	}
	cookie, ok := h.loadCookie(r.Context(), username)
	if !ok {
		WriteErr(w, 401, "not_configured", "尚未配置京东创作者中心凭据，请先在「设置 → 接口与密钥 → 京东创作者中心」保存 Cookie")
		return
	}

	upCtx, upCancel := context.WithTimeout(r.Context(), 15*time.Minute)
	defer upCancel()
	videoURL, err := h.client.UploadVideo(upCtx, cookie, hdr.Filename, file, hdr.Size)
	if err != nil {
		h.writeVideoUploadError(w, username, err)
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), 60*time.Second)
	defer cancel()
	params := &creator.VideoParams{
		ContentTitle:    title,
		ContentCoverURL: "",
		ContentURL:      videoURL,
		ContentDuration: duration,
		EID:             "",
		PushFlag:        0,
	}
	data, err := h.client.PublishVideo(ctx, cookie, params)
	if err != nil {
		h.writePublishError(w, username, err)
		return
	}
	auditCreator("video_publish", username, "ok", "title", title, "duration", duration, "bytes", hdr.Size)
	WriteJSON(w, 200, map[string]any{"ok": true, "title": title, "duration": duration, "raw": data})
}

func (h *Creator) writeVideoUploadError(w http.ResponseWriter, username string, err error) {
	var exp *creator.ErrCredentialExpired
	var up *creator.ErrUpstream
	var ne net.Error
	switch {
	case errors.As(err, &exp):
		auditCreator("video_upload", username, "credential_expired")
		WriteErr(w, 401, "credential_expired", "京东创作者中心登录态已失效（验证未通过），请在「设置 → 接口与密钥 → 京东创作者中心」重新保存 Cookie")
	case errors.As(err, &up):
		auditCreator("video_upload", username, "upstream_error", "code", up.Code)
		WriteErr(w, 400, "upstream_error", up.Msg)
	case errors.Is(err, context.DeadlineExceeded) || (errors.As(err, &ne) && ne.Timeout()):
		auditCreator("video_upload", username, "timeout")
		WriteErr(w, 504, "upstream_timeout", "视频上传超时，请检查网络后重试")
	default:
		auditCreator("video_upload", username, "error", "reason", err.Error())
		WriteErr(w, 502, "upload_failed", "视频上传失败："+err.Error())
	}
}

// AICompose POST /creator/ai/compose 调用系统已配置的 AI 润色或生成文章/动态。
//
// 请求：{kind:"article"|"dynamic", action:"polish"|"generate", title, content, prompt}
// 返回：{title, content, summary, kind, action}
func (h *Creator) AICompose(w http.ResponseWriter, r *http.Request) {
	username := rUsername(r)
	if username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	if h.ai == nil {
		WriteErr(w, 503, "ai_unavailable", "服务端 AI 能力未初始化")
		return
	}
	var body struct {
		Kind    string `json:"kind"`
		Action  string `json:"action"`
		Title   string `json:"title"`
		Content string `json:"content"`
		Prompt  string `json:"prompt"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}
	kind := strings.ToLower(strings.TrimSpace(body.Kind))
	if kind == "" {
		kind = "article"
	}
	action := strings.ToLower(strings.TrimSpace(body.Action))
	if action == "" {
		if strings.TrimSpace(body.Content) == "" {
			action = "generate"
		} else {
			action = "polish"
		}
	}
	if kind != "article" && kind != "dynamic" {
		WriteErr(w, 400, "bad_kind", "不支持的内容类型")
		return
	}
	if action != "polish" && action != "generate" {
		WriteErr(w, 400, "bad_action", "不支持的操作类型")
		return
	}
	content := strings.TrimSpace(body.Content)
	prompt := strings.TrimSpace(body.Prompt)
	if action == "polish" && content == "" {
		WriteErr(w, 400, "empty_content", "请先填写需要润色的内容")
		return
	}
	if len([]rune(prompt)) > 600 {
		WriteErr(w, 400, "prompt_too_long", "生成要求最多 600 个字")
		return
	}
	maxInput := 8000
	if kind == "dynamic" {
		maxInput = creatorDynamicMaxRunes
	}
	if len([]rune(content)) > maxInput {
		WriteErr(w, 400, "content_too_long", fmt.Sprintf("待处理内容最多 %d 个字，请精简后重试", maxInput))
		return
	}

	messages := buildCreatorAIMessages(kind, action, strings.TrimSpace(body.Title), content, prompt, h.creatorAIContext())
	ctx, cancel := context.WithTimeout(r.Context(), 150*time.Second)
	defer cancel()
	raw, err := h.ai.CompleteByUser(ctx, username, messages, 0.6)
	if err != nil {
		msg := err.Error()
		if strings.Contains(msg, "尚未配置 AI") || strings.Contains(msg, "尚未配置 AI 模型") {
			WriteErr(w, 400, "ai_not_configured", "尚未配置 AI：请先在「设置 → AI」填写 API Key 和模型名称")
			return
		}
		auditCreator("ai_compose", username, "fail", "kind", kind, "action", action)
		WriteErr(w, 502, "ai_failed", msg)
		return
	}

	title, outContent := parseCreatorAIOutput(kind, action, strings.TrimSpace(body.Title), raw)
	outContent = creatorSafeMarkdownText(outContent)
	if kind == "dynamic" {
		title = ""
		if len([]rune(outContent)) > creatorDynamicMaxRunes {
			outContent = creatorArticleTruncate(outContent, creatorDynamicMaxRunes-1)
		}
	} else {
		title = creator.CleanTitle(title)
		rTitle := []rune(title)
		if len(rTitle) > creator.TitleLenMax {
			title = creator.CleanTitle(string(rTitle[:creator.TitleLenMax]))
		}
		if len([]rune(outContent)) > 12000 {
			outContent = creatorArticleTruncate(outContent, 12000)
		}
	}
	if strings.TrimSpace(outContent) == "" {
		WriteErr(w, 502, "ai_empty", "AI 未返回有效正文，请调整要求后重试")
		return
	}
	if kind == "article" && title == "" {
		WriteErr(w, 502, "ai_no_title", "AI 未返回标题，请重试或在标题栏手动填写")
		return
	}
	summary := ""
	if kind == "article" {
		summary = firstSentence(outContent)
		if len([]rune(summary)) > 120 {
			summary = creatorArticleTruncate(summary, 120)
		}
		summary = creatorArticleClean(summary)
	}
	auditCreator("ai_compose", username, "ok", "kind", kind, "action", action)
	WriteJSON(w, 200, map[string]any{
		"title":   title,
		"content": outContent,
		"summary": summary,
		"kind":    kind,
		"action":  action,
	})
}

// creatorAIContext 从最新量化结果生成一段精简参考材料（约千字以内），供 AI 生成文章时引用。
func (h *Creator) creatorAIContext() string {
	res := h.latestQuant()
	if res == nil {
		return ""
	}
	md := creatorArticleMarkdown(res)
	if strings.TrimSpace(md) == "" {
		return ""
	}
	return creatorArticleTruncate(md, 1500)
}

func buildCreatorAIMessages(kind, action, title, content, prompt, quantCtx string) []map[string]any {
	var system, user string
	if kind == "dynamic" {
		if action == "polish" {
			system = "你是黄金积存金领域的中文内容编辑。请润色用户提供的动态文案，使其更自然、精炼、适合手机阅读。\n" +
				"要求：只输出纯文字正文，不要标题、不要 Markdown 标记（不要 #、**、表格、链接）；\n" +
				"保留原意和数字，不夸大、不承诺收益、不使用绝对化用语；\n" +
				"不要出现任何第三方平台、资讯源、交易所、App 或基金代码；\n" +
				"控制在 300 字以内，最多 3 个短段落，结尾可保留一句简短风险提示。"
			user = content
		} else {
			system = "你是黄金积存金领域的中文社交内容作者。请围绕用户给出的主题写一段适合发布到内容平台的动态文案。\n" +
				"要求：只输出纯文字正文，不要标题、不要 Markdown 标记（不要 #、**、表格、链接）；\n" +
				"150~300 字，2~4 个短段落，观点清晰、口语自然；\n" +
				"不编造具体实时行情数字；不承诺收益、不使用绝对化用语；\n" +
				"不要出现任何第三方平台、资讯源、交易所、App 或基金代码；结尾写一句简短风险提示。"
			user = "主题/要求："
			if prompt == "" {
				user += "结合近期黄金积存金市场波动，写一段提醒投资者控制仓位、理性看待涨跌的短动态。"
			} else {
				user += prompt
			}
			if quantCtx != "" {
				user += "\n\n可参考的近期公开分析摘要（不要照抄，不要编造额外数据）：\n" + quantCtx
			}
		}
	} else {
		if action == "polish" {
			system = "你是中文财经内容编辑。请在不改变事实、数字与观点方向的前提下，润色用户文章，使其更精炼、条理清晰、适合手机阅读。\n" +
				"输出必须是 Markdown：第一行用 \"# 标题\" 给出优化后的标题（不超过 30 字，不含 emoji），随后是正文。\n" +
				"正文 400~900 字，使用 3~5 个 \"## 小标题\" 分节，短段落，适当使用 \"- \" 项目符号；\n" +
				"禁止使用表格、链接、代码块、图片语法；\n" +
				"禁止出现任何第三方平台、资讯源、交易所、App 名称或基金代码；\n" +
				"不承诺收益、不夸张宣传、不使用\"最\"\"第一\"\"稳赚\"等绝对化用语；正文末尾用一句话提示风险。"
			user = ""
			if title != "" {
				user += "原标题：" + title + "\n\n"
			}
			user += "原文：\n" + content
		} else {
			system = "你是黄金积存金领域的中文内容作者。请根据用户要求写一篇适合发布到内容平台的手机阅读文章。\n" +
				"输出必须是 Markdown：第一行用 \"# 标题\" 给出标题（10~30 字，不含 emoji），随后是正文。\n" +
				"正文 500~1000 字，使用 3~5 个 \"## 小标题\" 分节，短段落，适当使用 \"- \" 项目符号；\n" +
				"禁止使用表格、链接、代码块、图片语法；\n" +
				"禁止出现任何第三方平台、资讯源、交易所、App 名称或基金代码；\n" +
				"不编造实时价格等具体数据；不承诺收益、不夸张宣传、不使用绝对化用语；正文末尾用一句话提示风险。"
			user = "写作要求："
			if prompt == "" {
				user += "结合近期黄金积存金市场走势，写一篇帮助普通投资者理解当前市场状态与风险控制的文章。"
			} else {
				user += prompt
			}
			if quantCtx != "" {
				user += "\n\n可参考的近期公开分析摘要（只使用其中已有事实和数字，不要编造额外数据）：\n" + quantCtx
			}
		}
	}
	return []map[string]any{
		{"role": "system", "content": system},
		{"role": "user", "content": user},
	}
}

// parseCreatorAIOutput 从模型输出中提取标题与正文（兼容 Markdown 代码围栏与无标题输出）。
func parseCreatorAIOutput(kind, action, fallbackTitle, raw string) (string, string) {
	s := strings.TrimSpace(strings.ReplaceAll(raw, "\r\n", "\n"))
	if strings.HasPrefix(s, "```") {
		if idx := strings.Index(s, "\n"); idx >= 0 {
			s = s[idx+1:]
		} else {
			s = ""
		}
		s = strings.TrimSuffix(strings.TrimSpace(s), "```")
		s = strings.TrimSpace(s)
	}
	if kind != "article" {
		// 动态不需要标题：若模型仍给出 "# 标题"，去掉标题行保留正文。
		lines := strings.Split(s, "\n")
		if len(lines) > 0 && strings.HasPrefix(strings.TrimSpace(lines[0]), "# ") {
			s = strings.TrimSpace(strings.Join(lines[1:], "\n"))
		}
		return "", strings.TrimSpace(s)
	}
	lines := strings.Split(s, "\n")
	title := fallbackTitle
	bodyStart := 0
	for i, line := range lines {
		t := strings.TrimSpace(line)
		if t == "" {
			continue
		}
		if strings.HasPrefix(t, "# ") {
			title = strings.TrimSpace(strings.TrimPrefix(t, "# "))
			bodyStart = i + 1
		} else if strings.HasPrefix(t, "#") {
			// "## 小标题" 开头的正文没有主标题
			bodyStart = i
		}
		break
	}
	body := strings.TrimSpace(strings.Join(lines[bodyStart:], "\n"))
	if title == "" && action == "generate" {
		// 没返回标题时，用正文首句兜底
		title = creatorArticleTruncate(firstSentence(body), 24)
	}
	return strings.TrimSpace(title), body
}
