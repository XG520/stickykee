package handler

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/market"
	"stickykee/server/internal/store"
)

// 京东金融账户对接。
//
// 凭据完全由用户在「设置 → 接口与密钥 → 京东金融」中自行填写：
//   - 保存在 user_prefs（按登录账号隔离），代码中不含任何 Cookie / Token；
//   - 保存时立即调用上游接口验证，校验通过才落库，用完即生效，无需改代码或重启；
//   - 凭据永不明文回传前端，GET 只返回「是否已配置」与保存时间。
const jdPrefKey = "jd_finance"

// jdRequestTimeout 凭证校验 / 拉取账户的单次总超时（略大于上游单请求超时）。
const jdRequestTimeout = 25 * time.Second

// jdCredential 持久化结构。
type jdCredential struct {
	Cookie  string `json:"cookie"`
	SavedAt int64  `json:"saved_at"`
}

// JDFinance 京东金融账户 handler。
type JDFinance struct {
	userPrefs *store.UserPrefs
	client    *jdfinance.Client

	mu         sync.Mutex
	quantCache map[string]jdQuantCacheEntry
}

// jdQuantCacheTTL 量化数据源缓存时长：与量化结果缓存（5 分钟）同量级，避免重复打上游。
const jdQuantCacheTTL = 5 * time.Minute

type jdQuantCacheEntry struct {
	at  time.Time
	src *market.QuantJDInput
}

// NewJDFinance 构造 handler。
func NewJDFinance(userPrefs *store.UserPrefs) *JDFinance {
	return &JDFinance{
		userPrefs:  userPrefs,
		client:     jdfinance.NewClient(),
		quantCache: make(map[string]jdQuantCacheEntry),
	}
}

// loadCredential 读取当前账号保存的凭证。
func (h *JDFinance) loadCredential(ctx context.Context, username string) (jdCredential, bool) {
	if username == "" {
		return jdCredential{}, false
	}
	raw := h.userPrefs.Get(ctx, username, jdPrefKey)
	if strings.TrimSpace(raw) == "" {
		return jdCredential{}, false
	}
	var cred jdCredential
	if err := json.Unmarshal([]byte(raw), &cred); err != nil {
		return jdCredential{}, false
	}
	if strings.TrimSpace(cred.Cookie) == "" {
		return jdCredential{}, false
	}
	return cred, true
}

// Status GET /jd/status 返回是否已配置（不含凭据明文）。
func (h *JDFinance) Status(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	cred, ok := h.loadCredential(r.Context(), ident.Username)
	WriteJSON(w, 200, map[string]any{
		"configured": ok,
		"saved_at":   cred.SavedAt,
		"product":    "积存金",
	})
}

// Save PUT /jd/config 保存并即时校验凭证。
// 校验不通过（凭证失效 / 网络异常）一律不落库，避免把坏凭据持久化后难以排查。
func (h *JDFinance) Save(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	if ident.Username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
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
	if err := jdfinance.ValidateCookie(cookie); err != nil {
		writeJdError(w, err)
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), jdRequestTimeout)
	defer cancel()
	snap, err := h.client.Verify(ctx, cookie)
	if err != nil {
		writeJdError(w, err)
		return
	}

	cred := jdCredential{Cookie: cookie, SavedAt: time.Now().UnixMilli()}
	raw, err := json.Marshal(cred)
	if err != nil {
		WriteErr(w, 500, "internal", "凭证保存失败")
		return
	}
	if err := h.userPrefs.Set(r.Context(), ident.Username, jdPrefKey, string(raw)); err != nil {
		WriteErr(w, 500, "internal", "凭证保存失败："+err.Error())
		return
	}
	WriteJSON(w, 200, map[string]any{
		"configured": true,
		"saved_at":   cred.SavedAt,
		"message":    "凭证校验通过，已保存",
		"snapshot":   snap,
	})
}

// Verify POST /jd/verify 用已保存的凭证重新检测有效性并返回最新账户数据。
func (h *JDFinance) Verify(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	cred, ok := h.loadCredential(r.Context(), ident.Username)
	if !ok {
		writeJdError(w, &jdfinance.Error{
			Status:  400,
			Code:    jdfinance.CodeNotConfigured,
			Message: "尚未配置京东金融凭证，请先填写 Cookie 并保存",
		})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), jdRequestTimeout)
	defer cancel()
	snap, err := h.client.Verify(ctx, cred.Cookie)
	if err != nil {
		writeJdError(w, err)
		return
	}
	WriteJSON(w, 200, map[string]any{"configured": true, "saved_at": cred.SavedAt, "snapshot": snap})
}

// Account GET /jd/account 拉取账户全量数据（基础信息 / 资产 / 持仓 / 金价）。
func (h *JDFinance) Account(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	cred, ok := h.loadCredential(r.Context(), ident.Username)
	if !ok {
		writeJdError(w, &jdfinance.Error{
			Status:  400,
			Code:    jdfinance.CodeNotConfigured,
			Message: "尚未配置京东金融凭证，请先填写 Cookie 并保存",
		})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), jdRequestTimeout)
	defer cancel()
	snap, err := h.client.Fetch(ctx, cred.Cookie)
	if err != nil {
		writeJdError(w, err)
		return
	}
	WriteJSON(w, 200, map[string]any{"configured": true, "saved_at": cred.SavedAt, "snapshot": snap})
}

// Clear DELETE /jd/config 清除已保存的凭证。
func (h *JDFinance) Clear(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	if ident.Username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	if err := h.userPrefs.Set(r.Context(), ident.Username, jdPrefKey, ""); err != nil {
		WriteErr(w, 500, "internal", "清除失败："+err.Error())
		return
	}
	WriteJSON(w, 200, map[string]any{"configured": false})
}

// QuantSource 用指定账号的凭证拉取京东金融实盘数据，转换为量化分析输入。
//
// 返回的 warn 仅在「已配置但拉取失败」时非空；未配置凭证时返回 (nil, "")，
// 表示该维度不参与分析但不算异常。调用方按降级处理，不得因此阻塞原有分析链路。
func (h *JDFinance) QuantSource(ctx context.Context, username string) (*market.QuantJDInput, string) {
	if h == nil || strings.TrimSpace(username) == "" {
		return nil, ""
	}
	cred, ok := h.loadCredential(ctx, username)
	if !ok {
		return nil, ""
	}
	if src := h.cachedQuant(username); src != nil {
		return src, ""
	}
	points, err := h.client.PriceHistory(ctx, cred.Cookie, 180, "buy")
	if err != nil {
		return nil, "价格历史拉取失败：" + err.Error()
	}
	snap, err := h.client.Summary(ctx, cred.Cookie)
	if err != nil {
		return nil, "账户汇总拉取失败：" + err.Error()
	}
	src := &market.QuantJDInput{
		Source:        "京东金融积存金实盘",
		Points:        make([]market.JDPricePoint, 0, len(points)),
		HoldingsGram:  snap.Assets.TotalGram,
		AvailableGram: snap.Assets.AvailableGram,
		CostPrice:     snap.Assets.AvgCostPrice,
		TotalIncome:   snap.Assets.TotalIncome,
	}
	for _, p := range points {
		src.Points = append(src.Points, market.JDPricePoint{T: p.T, Price: p.Price})
	}
	h.storeQuant(username, src)
	return src, ""
}

func (h *JDFinance) cachedQuant(username string) *market.QuantJDInput {
	h.mu.Lock()
	defer h.mu.Unlock()
	ent, ok := h.quantCache[username]
	if !ok || time.Since(ent.at) > jdQuantCacheTTL {
		return nil
	}
	return ent.src
}

func (h *JDFinance) storeQuant(username string, src *market.QuantJDInput) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.quantCache == nil {
		h.quantCache = make(map[string]jdQuantCacheEntry)
	}
	h.quantCache[username] = jdQuantCacheEntry{at: time.Now(), src: src}
}

// writeJdError 把 jdfinance 错误映射为统一的 HTTP 错误响应。
func writeJdError(w http.ResponseWriter, err error) {
	var je *jdfinance.Error
	if errors.As(err, &je) {
		WriteErr(w, je.Status, je.Code, je.Message)
		return
	}
	if errors.Is(err, context.DeadlineExceeded) {
		WriteErr(w, 504, jdfinance.CodeTimeout, "请求京东金融超时，请检查服务器网络后重试")
		return
	}
	WriteErr(w, 502, jdfinance.CodeUpstream, "京东金融接口暂时不可用："+err.Error())
}
