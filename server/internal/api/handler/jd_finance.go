package handler

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"math"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/jdfinance"
	"stickykee/server/internal/market"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

// 京东金融账户对接。
//
// 凭据完全由用户在「设置 → 接口与密钥 → 京东金融」中自行填写，服务端侧安全策略：
//   - 落库前用 AES-256-GCM（secure.Keyring）加密，数据库里不出现明文 Cookie；
//   - 旧版本明文数据在读取时自动迁移为密文，无需用户重新填写；
//   - 保存时立即调用上游接口验证，校验通过才落库，用完即生效，无需改代码或重启；
//   - 凭据永不明文回传前端，接口只返回「是否已配置」、保存时间与账户数据；
//   - 所有读写动作都写审计日志（只记账号、动作、结果与指纹，不记凭据原文）。
const jdPrefKey = "jd_finance"

// jdRequestTimeout 凭证校验 / 拉取账户的单次总超时（略大于上游单请求超时）。
const jdRequestTimeout = 25 * time.Second

// 凭据写入频率限制：防止脚本化暴力重试上游接口。
const (
	jdWriteWindow = time.Minute
	jdWriteLimit  = 8
)

// jdCredential 持久化结构。
//
// v2 起只保存密文：Cipher 为 "v1:" + base64(nonce||ciphertext||tag)；
// Cookie 字段仅用于兼容读取旧版本明文数据，落库时永远为空。
type jdCredential struct {
	V       int    `json:"v"`
	Cipher  string `json:"ct,omitempty"`
	Cookie  string `json:"cookie,omitempty"` // legacy: 仅读取，写入不再使用
	SavedAt int64  `json:"saved_at"`
}

// JDFinance 京东金融账户 handler。
type JDFinance struct {
	userPrefs *store.UserPrefs
	client    *jdfinance.Client
	vault     *secure.Keyring
	vaultErr  error

	mu            sync.Mutex
	quantCache    map[string]jdQuantCacheEntry
	intradayCache map[string]jdIntradayCacheEntry
	writeLog      map[string][]time.Time

	// trendMu / trendCache 缓存走势接口（/jd/history）的降采样结果，
	// 键为「账号|周期|价格口径」，一分钟内重复进入看盘页直接命中。
	trendMu    sync.Mutex
	trendCache map[string]jdTrendCacheEntry
}

// jdQuantCacheTTL 量化数据源缓存时长：与量化结果缓存（5 分钟）同量级，避免重复打上游。
const jdQuantCacheTTL = 5 * time.Minute

type jdQuantCacheEntry struct {
	at  time.Time
	src *market.QuantJDInput
}

// jdIntradayCacheTTL 当日分时缓存：实时监控轮询 10 秒，但分时接口每 30 秒取一次即可，
// 避免高频请求同一份分时数据；实时价仍由 LatestPrice 每轮单独拉取。
const jdIntradayCacheTTL = 30 * time.Second

type jdIntradayCacheEntry struct {
	at     time.Time
	points []jdfinance.PricePoint
}

// NewJDFinance 构造 handler。vault 为 nil 时拒绝保存凭据（避免退化为明文存储）。
func NewJDFinance(userPrefs *store.UserPrefs, vault *secure.Keyring) *JDFinance {
	return &JDFinance{
		userPrefs:     userPrefs,
		client:        jdfinance.NewClient(),
		vault:         vault,
		quantCache:    make(map[string]jdQuantCacheEntry),
		intradayCache: make(map[string]jdIntradayCacheEntry),
		writeLog:      make(map[string][]time.Time),
		trendCache:    make(map[string]jdTrendCacheEntry),
	}
}

// SetVaultError 记录密钥环装载失败原因，便于在接口错误里给出可定位的提示（不含密钥内容）。
func (h *JDFinance) SetVaultError(err error) { h.vaultErr = err }

// auditJD 审计日志：只记录账号、动作、结果与凭据指纹，绝不记录凭据原文。
func auditJD(action, username, outcome string, extra ...any) {
	args := []any{"action", action, "user", username, "outcome", outcome}
	args = append(args, extra...)
	slog.Info("[audit] jd_finance", args...)
}

// allowWrite 简单的滑动窗口限流（按账号）。
func (h *JDFinance) allowWrite(username string) bool {
	now := time.Now()
	h.mu.Lock()
	defer h.mu.Unlock()
	hist := h.writeLog[username]
	keep := hist[:0]
	for _, t := range hist {
		if now.Sub(t) < jdWriteWindow {
			keep = append(keep, t)
		}
	}
	if len(keep) >= jdWriteLimit {
		h.writeLog[username] = keep
		return false
	}
	h.writeLog[username] = append(keep, now)
	return true
}

// saveCredential 加密后落库。
func (h *JDFinance) saveCredential(ctx context.Context, username, cookie string) error {
	if !h.vault.Ready() {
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
	if err := h.userPrefs.Set(ctx, username, jdPrefKey, string(raw)); err != nil {
		return err
	}
	h.dropQuant(username)
	return nil
}

// dropQuant 凭据变化时立即失效量化数据源缓存，避免继续用旧凭据的数据。
func (h *JDFinance) dropQuant(username string) {
	h.mu.Lock()
	delete(h.quantCache, username)
	delete(h.intradayCache, username)
	h.mu.Unlock()
}

// loadCredential 读取并解密当前账号保存的凭证；旧明文数据会自动迁移为密文。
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
		auditJD("load", username, "fail", "reason", "decode_error")
		return jdCredential{}, false
	}

	if strings.TrimSpace(cred.Cipher) != "" {
		cookie, err := h.vault.OpenText(cred.Cipher)
		if err != nil {
			auditJD("load", username, "fail", "reason", "decrypt_error")
			return jdCredential{}, false
		}
		cred.Cookie = cookie
		return cred, cookie != ""
	}

	// 兼容旧版本明文：立即就地迁移，迁移失败也不影响本次使用
	if cookie := strings.TrimSpace(cred.Cookie); cookie != "" {
		auditJD("migrate", username, "start", "fingerprint", secure.SecretFingerprint(cookie))
		if err := h.saveCredential(ctx, username, cookie); err != nil {
			auditJD("migrate", username, "fail", "reason", err.Error())
		} else {
			auditJD("migrate", username, "ok")
		}
		return cred, true
	}
	return jdCredential{}, false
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

// LoadCookie 读取并解密当前账号保存的京东会话凭据。
//
// 供创作者中心等「复用同一京东 passport 会话」的模块使用：
// 创作者中心 gcp.jr.jd.com 与京东金融共用 .jd.com 域的登录态，
// 因此同一份 Cookie 既能读京东金融账户，也能操作创作者中心。
func (h *JDFinance) LoadCookie(ctx context.Context, username string) (string, bool) {
	cred, ok := h.loadCredential(ctx, username)
	if !ok || strings.TrimSpace(cred.Cookie) == "" {
		return "", false
	}
	return cred.Cookie, true
}

// Save PUT /jd/config 保存并即时校验凭证。
// 校验不通过（凭证失效 / 网络异常）一律不落库，避免把坏凭据持久化后难以排查。
func (h *JDFinance) Save(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	if ident.Username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	if !h.allowWrite(ident.Username) {
		auditJD("save", ident.Username, "rate_limited")
		WriteErr(w, 429, "too_many_requests", "操作过于频繁，请稍后再试")
		return
	}
	var body struct {
		Cookie string `json:"cookie"`
	}
	if err := DecodeBody(r, &body); err != nil {
		auditJD("save", ident.Username, "fail", "reason", "bad_request")
		WriteErr(w, 400, "bad_request", "请求格式不正确")
		return
	}
	cookie := jdfinance.NormalizeCookie(body.Cookie)
	if err := jdfinance.ValidateCookie(cookie); err != nil {
		auditJD("save", ident.Username, "fail", "reason", "validation")
		writeJdError(w, err)
		return
	}
	if !h.vault.Ready() {
		reason := "密钥未初始化"
		if h.vaultErr != nil {
			reason = h.vaultErr.Error()
		}
		auditJD("save", ident.Username, "fail", "reason", "keyring_unavailable")
		WriteErr(w, 503, "secure_unavailable", "服务端加密密钥未就绪，已拒绝保存凭据（不允许明文存储）："+reason)
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), jdRequestTimeout)
	defer cancel()
	snap, err := h.client.Verify(ctx, cookie)
	if err != nil {
		auditJD("save", ident.Username, "fail", "reason", "upstream_verify")
		writeJdError(w, err)
		return
	}

	if err := h.saveCredential(r.Context(), ident.Username, cookie); err != nil {
		auditJD("save", ident.Username, "fail", "reason", err.Error())
		WriteErr(w, 500, "internal", "凭证保存失败")
		return
	}
	auditJD("save", ident.Username, "ok", "fingerprint", secure.SecretFingerprint(cookie), "encrypted", true)
	WriteJSON(w, 200, map[string]any{
		"configured": true,
		"saved_at":   time.Now().UnixMilli(),
		"message":    "凭证校验通过，已加密保存",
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
		auditJD("verify", ident.Username, "fail", "reason", "upstream")
		writeJdError(w, err)
		return
	}
	auditJD("verify", ident.Username, "ok")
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
		auditJD("account", ident.Username, "fail", "reason", "upstream")
		writeJdError(w, err)
		return
	}
	auditJD("account", ident.Username, "ok")
	WriteJSON(w, 200, map[string]any{"configured": true, "saved_at": cred.SavedAt, "snapshot": snap})
}

// Trades GET /jd/trades?side=&page=&size= 逐笔成交流水。
//
// 持仓接口不返回整笔卖光的订单，卖出流水只能取「交易记录」；这里按上游 tradeType
// 直接按方向取（side=sell 只返回卖出），因此可以翻页覆盖全部卖出历史，
// 不需要把买卖混合流整页拉回再本地过滤。
func (h *JDFinance) Trades(w http.ResponseWriter, r *http.Request) {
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
	q := r.URL.Query()
	page, _ := strconv.Atoi(q.Get("page"))
	size, _ := strconv.Atoi(q.Get("size"))
	side := strings.ToLower(strings.TrimSpace(q.Get("side")))
	if side != jdfinance.SideSell && side != jdfinance.SideBuy {
		side = jdfinance.SideAll
	}

	ctx, cancel := context.WithTimeout(r.Context(), jdRequestTimeout)
	defer cancel()
	res, err := h.client.FetchTrades(ctx, cred.Cookie, page, size, side)
	if err != nil {
		auditJD("trades", ident.Username, "fail", "reason", "upstream")
		writeJdError(w, err)
		return
	}
	auditJD("trades", ident.Username, "ok", "side", side, "page", res.Page, "rows", len(res.Trades))
	WriteJSON(w, 200, res)
}

// Clear DELETE /jd/config 清除已保存的凭证。
func (h *JDFinance) Clear(w http.ResponseWriter, r *http.Request) {
	ident, _ := auth.From(r.Context())
	if ident.Username == "" {
		WriteErr(w, 401, "unauthorized", "missing token")
		return
	}
	if err := h.userPrefs.Set(r.Context(), ident.Username, jdPrefKey, ""); err != nil {
		auditJD("clear", ident.Username, "fail", "reason", err.Error())
		WriteErr(w, 500, "internal", "清除失败："+err.Error())
		return
	}
	h.dropQuant(ident.Username)
	auditJD("clear", ident.Username, "ok")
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

	// 逐笔成交：FIFO 已实现盈亏与执行质量需要完整买卖序列。
	// 取最近 3 页（最多 150 笔）覆盖近半年；取不到时该子维度缺席，不影响其余分析。
	if page, err := h.client.FetchTrades(ctx, cred.Cookie, 1, 50, jdfinance.SideAll); err == nil {
		all := make([]market.JDTrade, 0, 150)
		collect := func(p *jdfinance.TradePage) {
			for _, t := range p.Trades {
				all = append(all, market.JDTrade{
					Side: t.Side, Gram: t.Gram, Price: t.Price, Amount: t.Amount,
					Fee: t.Fee, Time: t.Time, Success: t.Success,
				})
			}
		}
		collect(page)
		for n := 2; n <= 3 && page.HasMore; n++ {
			next, err := h.client.FetchTrades(ctx, cred.Cookie, n, 50, jdfinance.SideAll)
			if err != nil {
				break
			}
			collect(next)
			page = next
		}
		src.Trades = all
	}
	h.storeQuant(username, src)
	return src, ""
}

// JDMonitorQuote 后台监控用的京东积存金实时报价与当日分时统计。
type JDMonitorQuote struct {
	Price          float64
	PrevClose      float64
	AtMs           int64
	TodayLow       float64
	TodayLowAtMs   int64
	TodayHigh      float64
	TodayFirst     float64
	TodayPoints    int
	RecentChgPct   float64 // 现价相对约 30 分钟前分时价的变化百分比
	RecentWindowMn int     // 实际回溯分钟数（开盘不足 30 分钟时按可得区间算）
}

func (h *JDFinance) cachedIntraday(username string) ([]jdfinance.PricePoint, bool) {
	h.mu.Lock()
	defer h.mu.Unlock()
	ent, ok := h.intradayCache[username]
	if !ok || time.Since(ent.at) > jdIntradayCacheTTL {
		return nil, false
	}
	return ent.points, true
}

func (h *JDFinance) storeIntraday(username string, points []jdfinance.PricePoint) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.intradayCache == nil {
		h.intradayCache = make(map[string]jdIntradayCacheEntry)
	}
	h.intradayCache[username] = jdIntradayCacheEntry{at: time.Now(), points: points}
}

// MonitorQuote 拉取京东实时买入价 + 当日分时高低点/近 30 分钟走势，供积存金后台监控使用。
// 实时价失败时返回 warn；分时失败仅降级为「无当日低点」，仍保留实时价可用。
func (h *JDFinance) MonitorQuote(ctx context.Context, username string) (*JDMonitorQuote, string) {
	if h == nil || strings.TrimSpace(username) == "" {
		return nil, ""
	}
	cred, ok := h.loadCredential(ctx, username)
	if !ok {
		return nil, ""
	}
	p, err := h.client.LatestPrice(ctx, cred.Cookie)
	if err != nil {
		return nil, "实时金价拉取失败：" + err.Error()
	}
	price := p.BuyPrice
	if price <= 0 {
		price = p.SellPrice
	}
	if price <= 0 || math.IsNaN(price) || math.IsInf(price, 0) {
		return nil, "京东金融实时金价为空"
	}
	atMs := p.Time
	if atMs > 0 && atMs < 1e12 {
		atMs *= 1000
	}
	q := &JDMonitorQuote{Price: price, PrevClose: p.YesterdayPrice, AtMs: atMs}
	points, cached := h.cachedIntraday(username)
	if !cached {
		var herr error
		points, herr = h.client.PriceHistory(ctx, cred.Cookie, 1, "buy")
		if herr != nil {
			return q, "当日分时拉取失败：" + herr.Error()
		}
		h.storeIntraday(username, points)
	}
	loc := time.FixedZone("CST", 8*3600)
	now := time.Now().In(loc)
	dayStart := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, loc).Unix()
	var lastT int64
	for _, pt := range points {
		if pt.T < dayStart || pt.Price <= 0 || math.IsNaN(pt.Price) {
			continue
		}
		q.TodayPoints++
		if q.TodayFirst <= 0 {
			q.TodayFirst = pt.Price
		}
		if q.TodayHigh <= 0 || pt.Price > q.TodayHigh {
			q.TodayHigh = pt.Price
		}
		if q.TodayLow <= 0 || pt.Price < q.TodayLow {
			q.TodayLow = pt.Price
			q.TodayLowAtMs = pt.T * 1000
		}
		if pt.T > lastT {
			lastT = pt.T
		}
	}
	if q.TodayPoints >= 2 && lastT > 0 {
		// 取约 30 分钟前最近的一个分时点；开盘不足 30 分钟时退回当日首个点。
		target := lastT - 30*60
		baseT := int64(0)
		base := 0.0
		for _, pt := range points {
			if pt.T < dayStart || pt.Price <= 0 || pt.T >= lastT {
				continue
			}
			if pt.T <= target {
				baseT, base = pt.T, pt.Price
			}
		}
		if base <= 0 {
			base = q.TodayFirst
			for _, pt := range points {
				if pt.T >= dayStart && pt.Price > 0 {
					baseT = pt.T
					break
				}
			}
		}
		if base > 0 && baseT > 0 && lastT > baseT {
			q.RecentWindowMn = int((lastT - baseT) / 60)
			if q.RecentWindowMn < 1 {
				q.RecentWindowMn = 1
			}
			q.RecentChgPct = (price/base - 1) * 100
		}
	}
	return q, ""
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
