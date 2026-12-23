package handler

import (
	"context"
	"encoding/json"
	"fmt"
	"log/slog"
	"math"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"stickykee/server/internal/ha"
	"stickykee/server/internal/ha/client"
	"stickykee/server/internal/ha/model"
	"stickykee/server/internal/market"
	"stickykee/server/internal/store"
)

// GoldMonitor 后端积存金智能监控：
//   - 轮询 HA 积存金实体价格，复用 market.Service.QuantGold（与 App 看盘页同一套量化逻辑）计算关键价位；
//   - 在进入买入区间、到达止盈①②③、触及止损、突破加仓、评分/操作建议变化时实时提醒；
//   - 通知统一走 HA：自动发现 notify.mobile_app_* 推送到手机/手表，并写一条 persistent_notification 记录；
//   - 状态全局唯一，不按账号隔离；边沿触发状态持久化到 prefs（重启后不会把已提醒过的节点重刷一遍）；
//   - 只做分析与提醒，不包含任何下单/自动交易能力。

const (
	goldMonitorConfigKey               = "gold_monitor_config"
	goldMonitorSignalsKey              = "gold_monitor_signals"
	goldMonitorDefaultPriceIntervalSec = 30
	goldMonitorDefaultDecisionRefresh  = 15 // 分钟
	goldMonitorNotifyCacheTTL          = time.Hour
	goldMonitorMaxAlerts               = 30
)

// GoldMonitorConfig 监控配置（全局持久化到 prefs 表）。
type GoldMonitorConfig struct {
	Enabled            bool   `json:"enabled"`
	Product            string `json:"product"`
	EntityID           string `json:"entity_id"`
	InstanceID         int64  `json:"instance_id,omitempty"`
	PriceIntervalSec   int    `json:"price_interval_sec"`
	DecisionRefreshMin int    `json:"decision_refresh_min"`
	Interval           string `json:"interval"`
}

func normalizeGoldMonitorConfig(c GoldMonitorConfig) GoldMonitorConfig {
	if strings.TrimSpace(c.Product) == "" {
		c.Product = market.GoldMonitorProduct
	}
	c.Product = strings.ToUpper(strings.TrimSpace(c.Product))
	if strings.TrimSpace(c.EntityID) == "" {
		c.EntityID = market.GoldMonitorDefaultEnt
	}
	c.EntityID = strings.TrimSpace(c.EntityID)
	if c.InstanceID < 0 {
		c.InstanceID = 0
	}
	if c.PriceIntervalSec <= 0 {
		c.PriceIntervalSec = goldMonitorDefaultPriceIntervalSec
	}
	if c.DecisionRefreshMin <= 0 {
		c.DecisionRefreshMin = goldMonitorDefaultDecisionRefresh
	}
	if strings.TrimSpace(c.Interval) == "" {
		c.Interval = "15m"
	}
	c.Interval = strings.ToLower(strings.TrimSpace(c.Interval))
	return c
}

// GoldMonitorDecision 监控使用的量化决策摘要（与看盘页展示同源）。
type GoldMonitorDecision struct {
	AsOfMs          int64                   `json:"as_of_ms"`
	Product         string                  `json:"product"`
	Price           float64                 `json:"price"`
	Score           int                     `json:"score"`
	ScoreMax        int                     `json:"score_max"`
	Action          string                  `json:"action"`
	BuyZone         [2]float64              `json:"buy_zone"`
	ConfirmRule     string                  `json:"confirm_rule"`
	AddTrigger      float64                 `json:"add_trigger"`
	BreakoutTrigger float64                 `json:"breakout_trigger"`
	StopLoss        float64                 `json:"stop_loss"`
	TakeProfit1     float64                 `json:"take_profit_1"`
	TakeProfit2     float64                 `json:"take_profit_2"`
	TakeProfit3     float64                 `json:"take_profit_3"`
	PositionCapPct  float64                 `json:"position_cap_pct"`
	NewPositionPct  float64                 `json:"new_position_pct"`
	ScoreItems      []market.QuantScoreItem `json:"score_items,omitempty"`
	Warnings        []string                `json:"warnings,omitempty"`
	Disclaimer      string                  `json:"disclaimer"`
}

// GoldMonitorAlert 已触发并记录的提醒。
type GoldMonitorAlert struct {
	ID          string   `json:"id"`
	Kind        string   `json:"kind"`
	Title       string   `json:"title"`
	Message     string   `json:"message"`
	Price       float64  `json:"price"`
	Level       float64  `json:"level,omitempty"`
	AtMs        int64    `json:"at_ms"`
	Tag         string   `json:"tag"`
	Channels    []string `json:"channels,omitempty"`
	Delivered   bool     `json:"delivered"`
	NotifyError string   `json:"notify_error,omitempty"`
}

// goldMonitorSignalSnapshot 持久化到 prefs 的边沿触发状态：
// 服务重启后如果状态只在内存里，已提醒过的节点会被重新判定为“首次触发”，
// 于是启动瞬间把历史已成立条件刷成一整批通知。状态与实体绑定，换实体不能沿用旧状态位。
type goldMonitorSignalSnapshot struct {
	EntityID string                 `json:"entity_id"`
	Signals  market.GoldSignalState `json:"signals"`
	SavedAt  int64                  `json:"saved_at_ms"`
}

// GoldMonitorStatus GET /market/monitor 返回的全局状态快照。
type GoldMonitorStatus struct {
	Config             GoldMonitorConfig      `json:"config"`
	SupportedProducts  []string               `json:"supported_products"`
	Running            bool                   `json:"running"`
	Price              float64                `json:"price,omitempty"`
	PriceAtMs          int64                  `json:"price_at_ms,omitempty"`
	LastCheckAtMs      int64                  `json:"last_check_at_ms,omitempty"`
	LastCheckError     string                 `json:"last_check_error,omitempty"`
	DecisionAtMs       int64                  `json:"decision_at_ms,omitempty"`
	DecisionError      string                 `json:"decision_error,omitempty"`
	Decision           *GoldMonitorDecision   `json:"decision,omitempty"`
	NotifyTargets      []string               `json:"notify_targets"`
	Signals            market.GoldSignalState `json:"signals"`
	SignalStateSavedAt int64                  `json:"signal_state_saved_at_ms,omitempty"`
	LastAlerts         []GoldMonitorAlert     `json:"last_alerts"`
	Disclaimer         string                 `json:"disclaimer"`
}

// GoldMonitor 全局监控器。
type GoldMonitor struct {
	svc       *market.Service
	manager   *ha.Manager
	repo      *store.InstanceRepo
	users     *store.UserRepo
	userPrefs *store.UserPrefs
	log       *slog.Logger
	jd        *JDFinance // 京东金融实盘数据源（可为 nil：不接入该维度）

	wake chan struct{}
	mu   sync.Mutex

	started bool
	running bool

	cfg          GoldMonitorConfig
	decision     *market.QuantResult
	decisionAt   time.Time
	forceRefresh bool
	signals      market.GoldSignalState
	signalsSaved int64 // 状态最后一次写入 prefs 的时间（毫秒）

	price          float64
	priceAtMs      int64
	lastCheckAtMs  int64
	lastCheckError string
	decisionError  string

	notifyServices []string // notify.mobile_app_* 服务名
	notifyInstance int64
	notifyAt       time.Time
	notifyTargets  []string

	alertSeq int64
	alerts   []GoldMonitorAlert
}

// NewGoldMonitor 构造全局积存金监控器，并读取已持久化的全局配置。
func NewGoldMonitor(svc *market.Service, manager *ha.Manager, repo *store.InstanceRepo, users *store.UserRepo, userPrefs *store.UserPrefs) *GoldMonitor {
	m := &GoldMonitor{
		svc:           svc,
		manager:       manager,
		repo:          repo,
		users:         users,
		userPrefs:     userPrefs,
		log:           slog.Default(),
		wake:          make(chan struct{}, 1),
		cfg:           normalizeGoldMonitorConfig(GoldMonitorConfig{}),
		notifyTargets: []string{"persistent_notification"},
	}
	m.loadConfig(context.Background())
	m.loadSignals(context.Background())
	return m
}

func (m *GoldMonitor) loadConfig(ctx context.Context) {
	raw, err := m.repo.GetPref(ctx, goldMonitorConfigKey)
	if err != nil || strings.TrimSpace(raw) == "" {
		return
	}
	var cfg GoldMonitorConfig
	if json.Unmarshal([]byte(raw), &cfg) == nil {
		m.cfg = normalizeGoldMonitorConfig(cfg)
	}
}

// loadSignals 恢复上次运行的边沿触发状态（仅当实体与保存时一致）。
func (m *GoldMonitor) loadSignals(ctx context.Context) {
	raw, err := m.repo.GetPref(ctx, goldMonitorSignalsKey)
	if err != nil || strings.TrimSpace(raw) == "" {
		return
	}
	var snap goldMonitorSignalSnapshot
	if json.Unmarshal([]byte(raw), &snap) != nil {
		return
	}
	if snap.EntityID != m.cfg.EntityID {
		return
	}
	m.signals = copyGoldSignalState(snap.Signals)
	m.signalsSaved = snap.SavedAt
}

// persistSignalsLocked 写入状态快照，调用方必须持有 m.mu。
// 只在状态真正变化时由调用方写入（首次建立基线、产生提醒或显式重置），避免每轮轮询都写库。
func (m *GoldMonitor) persistSignalsLocked(ctx context.Context) {
	snap := goldMonitorSignalSnapshot{
		EntityID: m.cfg.EntityID,
		Signals:  copyGoldSignalState(m.signals),
		SavedAt:  time.Now().UnixMilli(),
	}
	raw, err := json.Marshal(snap)
	if err != nil {
		return
	}
	if err := m.repo.SetPref(ctx, goldMonitorSignalsKey, string(raw)); err != nil {
		m.log.Warn("gold monitor: persist signal state failed", "err", err.Error())
		return
	}
	m.signalsSaved = snap.SavedAt
}

func (m *GoldMonitor) currentConfig() GoldMonitorConfig {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.cfg
}

func (m *GoldMonitor) wakeLoop() {
	select {
	case m.wake <- struct{}{}:
	default:
	}
}

// Start 启动全局监控轮询循环；应在 Router 组装完成后以独立 goroutine 运行。
func (m *GoldMonitor) Start(ctx context.Context) {
	m.mu.Lock()
	if m.started {
		m.mu.Unlock()
		return
	}
	m.started = true
	m.running = true
	m.mu.Unlock()

	for {
		cfg := m.currentConfig()
		if cfg.Enabled {
			m.runOnce(ctx)
		}
		wait := 30 * time.Second
		if cfg.Enabled {
			wait = time.Duration(cfg.PriceIntervalSec) * time.Second
			if wait < 5*time.Second {
				wait = 5 * time.Second
			}
		}
		timer := time.NewTimer(wait)
		select {
		case <-ctx.Done():
			timer.Stop()
			m.mu.Lock()
			m.running = false
			m.mu.Unlock()
			return
		case <-m.wake:
			timer.Stop()
		case <-timer.C:
		}
	}
}

// Status GET /api/v1/market/monitor
func (m *GoldMonitor) Status(w http.ResponseWriter, r *http.Request) {
	WriteJSON(w, 200, m.snapshot())
}

// Update PUT /api/v1/market/monitor 更新全局监控配置（无需账号隔离）。
func (m *GoldMonitor) Update(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enabled            *bool   `json:"enabled"`
		Product            *string `json:"product"`
		EntityID           *string `json:"entity_id"`
		InstanceID         *int64  `json:"instance_id"`
		PriceIntervalSec   *int    `json:"price_interval_sec"`
		DecisionRefreshMin *int    `json:"decision_refresh_min"`
		Interval           *string `json:"interval"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "请求体格式错误")
		return
	}

	m.mu.Lock()
	defer m.mu.Unlock()
	next := m.cfg
	if body.Enabled != nil {
		next.Enabled = *body.Enabled
	}
	if body.Product != nil {
		next.Product = *body.Product
	}
	if body.EntityID != nil {
		next.EntityID = *body.EntityID
	}
	if body.InstanceID != nil {
		next.InstanceID = *body.InstanceID
	}
	if body.PriceIntervalSec != nil {
		next.PriceIntervalSec = *body.PriceIntervalSec
	}
	if body.DecisionRefreshMin != nil {
		next.DecisionRefreshMin = *body.DecisionRefreshMin
	}
	if body.Interval != nil {
		iv, err := market.NormalizeInterval(*body.Interval)
		if err != nil {
			WriteErr(w, 400, "bad_request", "不支持的周期")
			return
		}
		next.Interval = iv
	}
	next = normalizeGoldMonitorConfig(next)
	if next.Product != market.GoldMonitorProduct {
		WriteErr(w, 400, "unsupported_product", "当前仅支持监控 HAJDJCJ（京东黄金·积存金）")
		return
	}
	if len([]rune(next.EntityID)) > 120 || strings.ContainsAny(next.EntityID, " \t\r\n") {
		WriteErr(w, 400, "bad_request", "实体 ID 格式不正确")
		return
	}
	if next.PriceIntervalSec < 10 || next.PriceIntervalSec > 300 {
		WriteErr(w, 400, "bad_request", "行情轮询间隔需在 10–300 秒之间")
		return
	}
	if next.DecisionRefreshMin < 1 || next.DecisionRefreshMin > 1440 {
		WriteErr(w, 400, "bad_request", "量化分析刷新间隔需在 1–1440 分钟之间")
		return
	}
	if next.InstanceID < 0 {
		WriteErr(w, 400, "bad_request", "实例 ID 不正确")
		return
	}

	old := m.cfg
	stateChanged := false
	if next.Product != old.Product || next.EntityID != old.EntityID {
		m.decision = nil
		m.decisionAt = time.Time{}
		m.signals.Reset()
		stateChanged = true
		m.alerts = nil
		m.notifyServices = nil
		m.notifyAt = time.Time{}
	}
	if next.Enabled && !old.Enabled {
		m.forceRefresh = true
		m.signals.Reset()
		stateChanged = true
		// 清掉停用前的旧决策，避免启用瞬间用过期价位评估；
		// 本次轮询会立即重算，失败时因 decision==nil 会在下一轮继续重试。
		m.decision = nil
		m.decisionAt = time.Time{}
	}
	if next.DecisionRefreshMin != old.DecisionRefreshMin || next.Interval != old.Interval {
		m.forceRefresh = true
	}

	raw, err := json.Marshal(next)
	if err != nil {
		WriteErr(w, 500, "internal_error", "保存监控配置失败")
		return
	}
	if err := m.repo.SetPref(r.Context(), goldMonitorConfigKey, string(raw)); err != nil {
		WriteErr(w, 500, "internal_error", "保存监控配置失败："+err.Error())
		return
	}
	m.cfg = next
	if stateChanged {
		// 重置后的空状态也要写回，否则重启会恢复重置前的状态位
		m.persistSignalsLocked(r.Context())
	}
	WriteJSON(w, 200, m.snapshotLocked())
	go m.wakeLoop()
}

// Refresh POST /api/v1/market/monitor/refresh 立即重算量化决策并检查关键节点。
func (m *GoldMonitor) Refresh(w http.ResponseWriter, r *http.Request) {
	m.mu.Lock()
	if !m.cfg.Enabled {
		m.mu.Unlock()
		WriteErr(w, 400, "monitor_disabled", "请先启用积存金后端监控")
		return
	}
	m.forceRefresh = true
	m.mu.Unlock()
	m.wakeLoop()
	WriteJSON(w, 200, m.snapshot())
}

// TestNotify POST /api/v1/market/monitor/test 发送一条 HA 测试通知（验证手机/手表通道）。
func (m *GoldMonitor) TestNotify(w http.ResponseWriter, r *http.Request) {
	cfg := m.currentConfig()
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	rest, instanceID, err := m.resolveRest(ctx, cfg)
	if err != nil {
		WriteErr(w, 502, "ha_unavailable", err.Error())
		return
	}
	title := market.GoldMonitorName + "监控测试通知"
	message := fmt.Sprintf("%s 后端监控通道测试成功：进入买入区间、到达止盈①②③、触及止损、突破加仓与评分变化将通过 HA 通知推送到手机/手表。仅供分析，不自动下单。", market.GoldMonitorName)
	channels, errs := m.sendHANotify(ctx, rest, instanceID, title, message, "test")
	WriteJSON(w, 200, map[string]any{
		"ok":       len(channels) > 0,
		"channels": channels,
		"errors":   errs,
		"targets":  m.targetsCopy(),
	})
}

func (m *GoldMonitor) snapshot() GoldMonitorStatus {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.snapshotLocked()
}

func (m *GoldMonitor) snapshotLocked() GoldMonitorStatus {
	st := GoldMonitorStatus{
		Config:             m.cfg,
		SupportedProducts:  []string{market.GoldMonitorProduct},
		Running:            m.running,
		Price:              m.price,
		PriceAtMs:          m.priceAtMs,
		LastCheckAtMs:      m.lastCheckAtMs,
		LastCheckError:     m.lastCheckError,
		DecisionError:      m.decisionError,
		NotifyTargets:      m.notifyTargetsCopyLocked(),
		Signals:            copyGoldSignalState(m.signals),
		SignalStateSavedAt: m.signalsSaved,
		LastAlerts:         append([]GoldMonitorAlert{}, m.alerts...),
		Disclaimer:         market.AIDisclaimer,
	}
	if !m.decisionAt.IsZero() {
		st.DecisionAtMs = m.decisionAt.UnixMilli()
	}
	if m.decision != nil {
		d := toGoldMonitorDecision(m.decision)
		st.Decision = &d
	}
	return st
}

func (m *GoldMonitor) targetsCopy() []string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.notifyTargetsCopyLocked()
}

func (m *GoldMonitor) notifyTargetsCopyLocked() []string {
	if len(m.notifyTargets) == 0 {
		return []string{"persistent_notification"}
	}
	return append([]string{}, m.notifyTargets...)
}

func copyGoldSignalState(s market.GoldSignalState) market.GoldSignalState {
	cp := s
	if s.LastAlertAt != nil {
		cp.LastAlertAt = make(map[string]int64, len(s.LastAlertAt))
		for k, v := range s.LastAlertAt {
			cp.LastAlertAt[k] = v
		}
	}
	return cp
}

func toGoldMonitorDecision(res *market.QuantResult) GoldMonitorDecision {
	d := res.Decision
	return GoldMonitorDecision{
		AsOfMs:          res.AsOfMs,
		Product:         res.Symbol,
		Price:           res.GoldPrice,
		Score:           d.Score,
		ScoreMax:        d.ScoreMax,
		Action:          d.Action,
		BuyZone:         d.BuyZone,
		ConfirmRule:     d.ConfirmRule,
		AddTrigger:      d.AddTrigger,
		BreakoutTrigger: d.BreakoutTrigger,
		StopLoss:        d.StopLoss,
		TakeProfit1:     d.TakeProfit1,
		TakeProfit2:     d.TakeProfit2,
		TakeProfit3:     d.TakeProfit3,
		PositionCapPct:  d.PositionCapPct,
		NewPositionPct:  d.NewPositionPct,
		ScoreItems:      append([]market.QuantScoreItem(nil), res.Score...),
		Warnings:        append([]string(nil), res.Warnings...),
		Disclaimer:      res.Disclaimer,
	}
}

// runOnce 执行一轮：读取 HA 实体 → 必要时重算量化决策 → 评估关键节点 → 发送 HA 通知。
func (m *GoldMonitor) runOnce(parent context.Context) {
	cfg := m.currentConfig()
	if !cfg.Enabled {
		return
	}
	ctx, cancel := context.WithTimeout(parent, 90*time.Second)
	defer cancel()

	now := time.Now()
	rest, instanceID, err := m.resolveRest(ctx, cfg)
	if err != nil {
		m.setCheckError(now, "HA 连接不可用："+err.Error())
		return
	}
	entity, err := rest.GetState(ctx, cfg.EntityID)
	if err != nil {
		m.setCheckError(now, "读取 HA 积存金实体失败："+err.Error())
		return
	}
	refs := map[string]model.EntityState{}
	for _, id := range []string{"sensor.huang_jin_t_d", "sensor.lun_dun_jin"} {
		if st, err := rest.GetState(ctx, id); err == nil {
			refs[id] = st
		}
	}
	in, err := buildHAGoldInput(entity, refs, cfg.Interval)
	if err != nil {
		m.setCheckError(now, err.Error())
		return
	}

	m.mu.Lock()
	needDecision := m.decision == nil || m.forceRefresh ||
		m.decisionAt.IsZero() || now.Sub(m.decisionAt) >= time.Duration(cfg.DecisionRefreshMin)*time.Minute
	m.mu.Unlock()

	if needDecision {
		if bars, bigIv, bigBars := m.fetchHAGoldBars(ctx, rest, cfg.EntityID, cfg.Interval, in.Price, now); len(bars) > 0 {
			in.Bars = bars
			in.BigInterval = bigIv
			in.BigBars = bigBars
		}
		m.enrichGoldReference(ctx, in)
		vin, verr := market.ValidateHAGoldInput(in)
		if verr != nil {
			m.mu.Lock()
			m.decisionError = verr.Error()
			m.forceRefresh = false
			m.mu.Unlock()
		} else {
			res, qerr := m.svc.QuantGold(ctx, vin, m.jdQuantSource(ctx))
			m.mu.Lock()
			m.forceRefresh = false
			if qerr != nil {
				m.decisionError = qerr.Error()
				m.log.Warn("gold monitor: quant failed", "err", qerr.Error())
			} else {
				m.decision = res
				m.decisionAt = time.Now()
				m.decisionError = ""
			}
			m.mu.Unlock()
		}
		// 顺便刷新 HA 通知服务发现缓存（失败不影响监控）。
		m.discoverNotifyServices(ctx, rest, instanceID)
	}

	nowMs := now.UnixMilli()
	priceAt := in.UpdatedAtMs
	if priceAt <= 0 {
		priceAt = nowMs
	}
	m.mu.Lock()
	m.price = in.Price
	m.priceAtMs = priceAt
	m.lastCheckAtMs = nowMs
	m.lastCheckError = ""
	decRes := m.decision
	if decRes == nil {
		m.mu.Unlock()
		return
	}
	wasInit := m.signals.Initialized
	alerts := market.EvaluateGoldSignals(&m.signals, decRes.Decision, in.Price, nowMs)
	if len(alerts) > 0 || !wasInit {
		// 基线与边沿状态落盘：重启后不会把已提醒过的节点重新触发
		m.persistSignalsLocked(ctx)
	}
	m.mu.Unlock()

	for _, a := range alerts {
		channels, errs := m.sendHANotify(ctx, rest, instanceID, a.Title, a.Message, a.Kind)
		rec := GoldMonitorAlert{
			Kind:        a.Kind,
			Title:       a.Title,
			Message:     a.Message,
			Price:       a.Price,
			Level:       a.Level,
			AtMs:        a.AtMs,
			Tag:         a.Tag,
			Channels:    channels,
			Delivered:   len(channels) > 0,
			NotifyError: strings.Join(errs, "；"),
		}
		m.recordAlert(rec)
	}
}

func (m *GoldMonitor) setCheckError(now time.Time, msg string) {
	m.mu.Lock()
	m.lastCheckAtMs = now.UnixMilli()
	m.lastCheckError = msg
	m.mu.Unlock()
	m.log.Warn("gold monitor: check failed", "err", msg)
}

func (m *GoldMonitor) recordAlert(rec GoldMonitorAlert) {
	m.mu.Lock()
	m.alertSeq++
	rec.ID = strconv.FormatInt(m.alertSeq, 10)
	m.alerts = append([]GoldMonitorAlert{rec}, m.alerts...)
	if len(m.alerts) > goldMonitorMaxAlerts {
		m.alerts = m.alerts[:goldMonitorMaxAlerts]
	}
	m.mu.Unlock()
	m.log.Info("gold monitor: alert", "kind", rec.Kind, "title", rec.Title, "channels", rec.Channels, "error", rec.NotifyError)
}

// SetJDSource 注入京东金融数据源（路由组装阶段调用一次；nil 表示不接入）。
func (m *GoldMonitor) SetJDSource(jd *JDFinance) { m.jd = jd }

// jdQuantSource 解析全局京东金融实盘数据源：取首个已配置凭证的管理员账号。
// 全局监控不区分账号，与 resolveRest 取管理员 HA Token 的口径一致。
// 未配置 / 拉取失败时返回 nil，量化分析按「无该维度」继续。
func (m *GoldMonitor) jdQuantSource(ctx context.Context) *market.QuantJDInput {
	if m.jd == nil {
		return nil
	}
	users, err := m.users.List(ctx)
	if err != nil {
		return nil
	}
	for _, u := range users {
		if !u.IsAdmin || m.userPrefs.Get(ctx, u.Username, jdPrefKey) == "" {
			continue
		}
		sctx, cancel := context.WithTimeout(ctx, 15*time.Second)
		src, warn := m.jd.QuantSource(sctx, u.Username)
		cancel()
		if warn != "" {
			m.log.Warn("gold monitor: jd source unavailable", "user", u.Username, "reason", warn)
		}
		if src != nil {
			return src
		}
	}
	return nil
}

// resolveRest 解析全局 HA REST 连接：实例取配置值或当前 active 实例，Token 取首个配置了 ha_token 的管理员。
func (m *GoldMonitor) resolveRest(ctx context.Context, cfg GoldMonitorConfig) (*client.Rest, int64, error) {
	instanceID := cfg.InstanceID
	if instanceID <= 0 {
		id, err := m.manager.ActiveID(ctx)
		if err != nil || id <= 0 {
			inst, ierr := m.repo.GetActiveInstance(ctx)
			if ierr != nil || inst.ID <= 0 {
				return nil, 0, fmt.Errorf("未配置 Home Assistant 实例")
			}
			id = inst.ID
		}
		instanceID = id
	} else if _, err := m.repo.Get(ctx, instanceID); err != nil {
		return nil, instanceID, fmt.Errorf("指定的 Home Assistant 实例不存在")
	}
	users, err := m.users.List(ctx)
	if err != nil {
		return nil, instanceID, fmt.Errorf("读取用户列表失败：%w", err)
	}
	for _, u := range users {
		if !u.IsAdmin || m.userPrefs.Get(ctx, u.Username, "ha_token") == "" {
			continue
		}
		if rest, err := m.manager.RestForUser(ctx, instanceID, u.Username); err == nil {
			return rest, instanceID, nil
		}
	}
	return nil, instanceID, fmt.Errorf("未找到配置了 Home Assistant Token 的管理员账号")
}

// discoverNotifyServices 发现 HA 的 notify.mobile_app_* 服务（缓存 1 小时）。
func (m *GoldMonitor) discoverNotifyServices(ctx context.Context, rest *client.Rest, instanceID int64) {
	now := time.Now()
	m.mu.Lock()
	fresh := !m.notifyAt.IsZero() && m.notifyInstance == instanceID && now.Sub(m.notifyAt) < goldMonitorNotifyCacheTTL
	m.mu.Unlock()
	if fresh {
		return
	}
	services, err := rest.GetServices(ctx)
	if err != nil {
		m.log.Warn("gold monitor: discover notify services failed", "err", err.Error())
		return
	}
	mobile := parseHANotifyServices(services)
	targets := make([]string, 0, len(mobile)+1)
	for _, svc := range mobile {
		targets = append(targets, "notify."+svc)
	}
	targets = append(targets, "persistent_notification")
	m.mu.Lock()
	m.notifyServices = mobile
	m.notifyInstance = instanceID
	m.notifyAt = now
	m.notifyTargets = targets
	m.mu.Unlock()
}

// parseHANotifyServices 从 /api/services 解析 notify.mobile_app_* 服务名。
func parseHANotifyServices(list []map[string]any) []string {
	var out []string
	for _, item := range list {
		domain, _ := item["domain"].(string)
		if domain != "notify" {
			continue
		}
		services, ok := item["services"].(map[string]any)
		if !ok {
			continue
		}
		for name := range services {
			if strings.HasPrefix(name, "mobile_app_") {
				out = append(out, name)
			}
		}
	}
	sort.Strings(out)
	return out
}

// sendHANotify 统一通过 HA 发送通知：优先所有 mobile_app_*（手机/手表），并写持久通知记录。
func (m *GoldMonitor) sendHANotify(ctx context.Context, rest *client.Rest, instanceID int64, title, message, kind string) (channels []string, errs []string) {
	m.discoverNotifyServices(ctx, rest, instanceID)
	m.mu.Lock()
	mobile := append([]string(nil), m.notifyServices...)
	m.mu.Unlock()

	tag := "stickykee_gold_" + kind
	data := map[string]any{
		"tag":               tag,
		"group":             "stickykee_gold_monitor",
		"channel":           "积存金监控",
		"importance":        "high",
		"priority":          "high",
		"ttl":               0,
		"notification_icon": "mdi:gold",
	}
	for _, svc := range mobile {
		err := rest.CallService(ctx, "notify", svc, "", map[string]any{
			"title":   title,
			"message": message,
			"data":    data,
		})
		if err != nil {
			errs = append(errs, fmt.Sprintf("%s: %v", svc, err))
			continue
		}
		channels = append(channels, "notify."+svc)
	}
	if err := rest.CallService(ctx, "persistent_notification", "create", "", map[string]any{
		"title":           title,
		"message":         message,
		"notification_id": tag,
	}); err != nil {
		errs = append(errs, "persistent_notification: "+err.Error())
	} else {
		channels = append(channels, "persistent_notification")
	}
	return channels, errs
}

// enrichGoldReference 补充 XAUUSDT 实时对比参考（与 App 上报的黄金对比口径一致），
// 供量化引擎在缺少昨收时仍能稳定锚定溢价，避免关键价位随现价漂移。
func (m *GoldMonitor) enrichGoldReference(ctx context.Context, in *market.HAGoldInput) {
	if in == nil {
		return
	}
	price, chg, err := m.svc.GetQuote(ctx, "XAUUSDT")
	if err != nil || price <= 0 {
		return
	}
	if in.Reference == nil {
		in.Reference = &market.HAGoldReference{}
	}
	r := in.Reference
	r.XAUUSDTPrice = &price
	if chg != nil {
		r.XAUUSDTChangePct = chg
	}
	fx := 0.0
	if r.ImpliedUSDCNY != nil && *r.ImpliedUSDCNY > 0 {
		fx = *r.ImpliedUSDCNY
	}
	if fx > 0 {
		cny := price * fx / 31.1034768
		if cny > 0 {
			r.XAUCnyPerGram = &cny
			spread := in.Price - cny
			spreadPct := spread / cny * 100
			r.SpreadVsXauCny = &spread
			r.SpreadVsXauPct = &spreadPct
		}
	}
	if r.GoldTDPrice != nil && *r.GoldTDPrice > 0 {
		spread := in.Price - *r.GoldTDPrice
		spreadPct := spread / (*r.GoldTDPrice) * 100
		r.SpreadVsTd = &spread
		r.SpreadVsTdPct = &spreadPct
	}
}

// ---------------- HA 实体 → HAGoldInput（与 App 上报字段口径一致） ----------------

func buildHAGoldInput(entity model.EntityState, refs map[string]model.EntityState, interval string) (*market.HAGoldInput, error) {
	price, ok := parseLooseFloat(entity.State)
	if !ok || price <= 0 || math.IsNaN(price) || math.IsInf(price, 0) {
		return nil, fmt.Errorf("积存金实体 %s 当前状态不是有效价格：%q", entity.EntityID, entity.State)
	}
	attrs := decodeHAAttrs(entity.Attributes)
	name := attrTextValue(attrs, "friendly_name")
	if name == "" {
		name = market.GoldMonitorName
	}
	unit := attrTextValue(attrs, "unit_of_measurement")
	if unit == "" {
		unit = market.GoldMonitorUnit
	}
	in := &market.HAGoldInput{
		EntityID: entity.EntityID,
		Name:     name,
		Unit:     unit,
		Price:    price,
		Interval: interval,
	}
	if v, ok := attrNumberValue(attrs, "昨日价格", "昨收"); ok && v > 0 {
		in.PrevClose = &v
	}
	if v, ok := attrNumberValue(attrs, "涨跌额"); ok {
		in.ChangeAmount = &v
	} else if in.PrevClose != nil {
		d := price - *in.PrevClose
		in.ChangeAmount = &d
	}
	if v, ok := attrNumberValue(attrs, "涨跌幅"); ok {
		in.ChangePct = &v
	} else if in.PrevClose != nil && *in.PrevClose > 0 {
		p := (price/(*in.PrevClose) - 1) * 100
		in.ChangePct = &p
	}
	if raw := attrTextValue(attrs, "时间"); raw != "" {
		if ms := parseHATimeMs(raw); ms > 0 {
			in.UpdatedAtMs = ms
		}
	}
	if in.UpdatedAtMs == 0 && !entity.LastUpdated.IsZero() {
		in.UpdatedAtMs = entity.LastUpdated.UnixMilli()
	}

	ref := &market.HAGoldReference{}
	hasRef := false
	var tdPrice, london float64
	if td, ok := refs["sensor.huang_jin_t_d"]; ok {
		if p, ok := parseLooseFloat(td.State); ok && p > 0 {
			tdPrice = p
			ref.GoldTDPrice = &tdPrice
			hasRef = true
		}
		tdAttrs := decodeHAAttrs(td.Attributes)
		if v, ok := attrNumberValue(tdAttrs, "涨跌幅"); ok {
			ref.GoldTDChangePct = &v
			hasRef = true
		}
	}
	if lon, ok := refs["sensor.lun_dun_jin"]; ok {
		if p, ok := parseLooseFloat(lon.State); ok && p > 0 {
			london = p
		}
	}
	if tdPrice > 0 && london > 0 {
		if fx := tdPrice * 31.1034768 / london; fx >= 4 && fx <= 10 {
			ref.ImpliedUSDCNY = &fx
			hasRef = true
		}
	}
	if hasRef {
		in.Reference = ref
	}
	return in, nil
}

func decodeHAAttrs(raw json.RawMessage) map[string]any {
	attrs := map[string]any{}
	if len(raw) == 0 {
		return attrs
	}
	_ = json.Unmarshal(raw, &attrs)
	return attrs
}

func attrTextValue(attrs map[string]any, keys ...string) string {
	for _, key := range keys {
		v, ok := attrs[key]
		if !ok || v == nil {
			continue
		}
		switch t := v.(type) {
		case string:
			if s := strings.TrimSpace(t); s != "" {
				return s
			}
		default:
			if s := strings.TrimSpace(fmt.Sprint(t)); s != "" && s != "<nil>" {
				return s
			}
		}
	}
	return ""
}

func attrNumberValue(attrs map[string]any, keys ...string) (float64, bool) {
	for _, key := range keys {
		v, ok := attrs[key]
		if !ok || v == nil {
			continue
		}
		if f, ok := parseLooseAny(v); ok {
			return f, true
		}
	}
	return 0, false
}

func parseLooseFloat(raw string) (float64, bool) {
	return parseLooseAny(raw)
}

func parseLooseAny(v any) (float64, bool) {
	var f float64
	switch t := v.(type) {
	case float64:
		f = t
	case float32:
		f = float64(t)
	case int:
		f = float64(t)
	case int64:
		f = float64(t)
	case json.Number:
		n, err := t.Float64()
		if err != nil {
			return 0, false
		}
		f = n
	case string:
		s := strings.TrimSpace(t)
		s = strings.ReplaceAll(s, ",", "")
		s = strings.TrimSuffix(s, "%")
		s = strings.TrimPrefix(s, "¥")
		s = strings.TrimSpace(s)
		if s == "" {
			return 0, false
		}
		n, err := strconv.ParseFloat(s, 64)
		if err != nil {
			return 0, false
		}
		f = n
	default:
		return 0, false
	}
	if math.IsNaN(f) || math.IsInf(f, 0) {
		return 0, false
	}
	return f, true
}

func parseHATimeMs(raw string) int64 {
	s := strings.TrimSpace(raw)
	if s == "" {
		return 0
	}
	if f, err := strconv.ParseFloat(s, 64); err == nil {
		if f < 1e12 {
			return int64(f * 1000)
		}
		return int64(f)
	}
	cst := time.FixedZone("CST", 8*3600)
	layouts := []string{
		time.RFC3339Nano,
		time.RFC3339,
		"2006-01-02 15:04:05",
		"2006-01-02T15:04:05",
		"2006/01/02 15:04:05",
		"2006-01-02 15:04",
	}
	for _, layout := range layouts {
		if t, err := time.ParseInLocation(layout, s, cst); err == nil {
			return t.UnixMilli()
		}
	}
	return 0
}

// ---------------- HA 历史状态聚合为 K 线（与 App buildHaCandles 同口径） ----------------

type haChartPoint struct {
	t int64
	v float64
}

type haHistoryRecord struct {
	State       string `json:"state"`
	LastChanged string `json:"last_changed"`
	LastUpdated string `json:"last_updated"`
}

func haHistoryRangeSec(interval string) int64 {
	switch interval {
	case "5m":
		return 18 * 3600
	case "15m":
		return 2 * 86400
	case "30m":
		return 4 * 86400
	case "1h":
		return 8 * 86400
	case "4h":
		return 30 * 86400
	case "1d":
		return 180 * 86400
	default:
		return 2 * 86400
	}
}

// fetchHAGoldBars 拉取 HA 历史状态并聚合为当前周期与大周期 K 线；失败时返回空，不阻塞主流程。
func (m *GoldMonitor) fetchHAGoldBars(ctx context.Context, rest *client.Rest, entityID, interval string, livePrice float64, now time.Time) ([]market.Candle, string, []market.Candle) {
	start := now.Add(-time.Duration(haHistoryRangeSec(interval)) * time.Second)
	hist, err := rest.GetHistory(ctx, []string{entityID}, start, now)
	if err != nil || len(hist) == 0 {
		return nil, "", nil
	}
	points := parseHAHistoryPoints(hist)
	if len(points) == 0 {
		return nil, "", nil
	}
	if livePrice <= 0 {
		livePrice = points[len(points)-1].v
	}
	ivSec := market.IntervalSeconds(interval)
	bars := buildHACandles(points, ivSec, livePrice, now.UnixMilli(), 90)
	if len(bars) == 0 {
		return nil, "", nil
	}
	bigIv := market.BigInterval(interval)
	bigBars := buildHACandles(points, market.IntervalSeconds(bigIv), livePrice, now.UnixMilli(), 60)
	return bars, bigIv, bigBars
}

func parseHAHistoryPoints(raw []json.RawMessage) []haChartPoint {
	records := make([]haHistoryRecord, 0, len(raw)*8)
	for _, group := range raw {
		var arr []haHistoryRecord
		if err := json.Unmarshal(group, &arr); err == nil {
			records = append(records, arr...)
			continue
		}
		var one haHistoryRecord
		if err := json.Unmarshal(group, &one); err == nil {
			records = append(records, one)
		}
	}
	points := make([]haChartPoint, 0, len(records))
	for _, r := range records {
		v, ok := parseLooseFloat(r.State)
		if !ok || v <= 0 {
			continue
		}
		ts := r.LastChanged
		if ts == "" {
			ts = r.LastUpdated
		}
		ms := parseHATimeMs(ts)
		if ms <= 0 {
			continue
		}
		points = append(points, haChartPoint{t: ms, v: v})
	}
	sort.Slice(points, func(i, j int) bool { return points[i].t < points[j].t })
	if len(points) > 240 {
		step := float64(len(points)-1) / 239.0
		sampled := make([]haChartPoint, 0, 240)
		for i := 0; i < 240; i++ {
			idx := int(float64(i) * step)
			if idx >= len(points) {
				idx = len(points) - 1
			}
			sampled = append(sampled, points[idx])
		}
		points = sampled
	}
	return points
}

func buildHACandles(points []haChartPoint, bucketSec int64, livePrice float64, nowMs int64, maxBars int) []market.Candle {
	if bucketSec < 60 {
		bucketSec = 60
	}
	bucketMs := bucketSec * 1000
	grouped := map[int64][]float64{}
	for _, p := range points {
		if p.t > nowMs+bucketMs || p.v <= 0 || math.IsNaN(p.v) || math.IsInf(p.v, 0) {
			continue
		}
		key := p.t / bucketMs
		grouped[key] = append(grouped[key], p.v)
	}
	keys := make([]int64, 0, len(grouped))
	for k := range grouped {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool { return keys[i] < keys[j] })
	out := make([]market.Candle, 0, len(keys)+1)
	for _, key := range keys {
		vals := grouped[key]
		if len(vals) == 0 {
			continue
		}
		open, close := vals[0], vals[len(vals)-1]
		high, low := vals[0], vals[0]
		vol := 0.0
		for i, v := range vals {
			if v > high {
				high = v
			}
			if v < low {
				low = v
			}
			if i > 0 {
				vol += math.Abs(v - vals[i-1])
			}
		}
		out = append(out, market.Candle{
			T:      key * bucketSec,
			Open:   open,
			High:   high,
			Low:    low,
			Close:  close,
			Volume: vol * 1000.0,
		})
	}
	liveBucket := (nowMs / bucketMs) * bucketSec
	prevClose := livePrice
	if len(out) > 0 {
		prevClose = out[len(out)-1].Close
	}
	liveIdx := -1
	for i := len(out) - 1; i >= 0; i-- {
		if out[i].T == liveBucket {
			liveIdx = i
			break
		}
	}
	if liveIdx >= 0 {
		c := out[liveIdx]
		if livePrice > c.High {
			c.High = livePrice
		}
		if livePrice < c.Low {
			c.Low = livePrice
		}
		c.Close = livePrice
		if v := math.Abs(livePrice-prevClose) * 1000.0; v > c.Volume {
			c.Volume = v
		}
		out[liveIdx] = c
	} else {
		high, low := math.Max(prevClose, livePrice), math.Min(prevClose, livePrice)
		out = append(out, market.Candle{
			T:      liveBucket,
			Open:   prevClose,
			High:   high,
			Low:    low,
			Close:  livePrice,
			Volume: math.Abs(livePrice-prevClose) * 1000.0,
		})
	}
	if len(out) > maxBars {
		out = out[len(out)-maxBars:]
	}
	return out
}
