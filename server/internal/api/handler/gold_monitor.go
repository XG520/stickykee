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
	"stickykee/server/internal/hub"
	"stickykee/server/internal/market"
	"stickykee/server/internal/store"
)

// GoldMonitor 后端积存金智能监控：
//   - 每 10 秒轮询一次：优先取平台 Go 后端实时买入价与当日分时高低点，HA 实体仅作兜底；
//     到达量化买入区间、触及买入区下沿/日内新低、进入高位/卖出区、触及卖出位上沿/日内新高、止盈止损等关键节点时实时提醒，并附带趋势分析；
//   - 复用 market.Service.QuantGold（与 App 看盘页同一套量化逻辑）计算关键价位，价格异动时即时重算；
//   - 通知统一走 HA：自动发现 notify.mobile_app_* 推送到手机/手表，并写一条 persistent_notification 记录；
//   - 状态全局唯一，不按账号隔离；边沿触发状态持久化到 prefs（重启后不会把已提醒过的节点重刷一遍）；
//   - 只做分析与提醒，不包含任何下单/自动交易能力。

const (
	goldMonitorConfigKey               = "gold_monitor_config"
	goldMonitorSignalsKey              = "gold_monitor_signals"
	goldMonitorDefaultPriceIntervalSec = 10
	// goldMonitorLegacyPriceIntervalSec 旧版本默认轮询间隔；读取旧配置时自动升级为 10 秒实时监控。
	goldMonitorLegacyPriceIntervalSec = 30
	goldMonitorDefaultDecisionRefresh = 15 // 分钟
	goldMonitorNotifyCacheTTL         = time.Hour
	goldMonitorMaxAlerts              = 30

	// goldMonitorPriceMoveTrigger 价格异动触发的重算阈值：涨跌超过 0.25% 不等周期到点就重算，
	// 避免急拉急跌时 App 拿到的是 15 分钟前的老结论。
	goldMonitorPriceMoveTrigger = 0.0025
	// goldMonitorDecisionMinGap 两次定时重算的最短间隔，防止价格在阈值附近抖动把上游打爆。
	goldMonitorDecisionMinGap = 60 * time.Second
	// goldMonitorInputTTL App 上报的量化输入（含持仓/成本/参考价）可用多久：
	// 超过就退回「只用 HA 实体价」的口径，不拿半天前的持仓算仓位建议。
	goldMonitorInputTTL = 30 * time.Minute
	// goldMonitorInputBarsTTL 上报输入里的 K 线多久后重新从 HA 拉一次。
	goldMonitorInputBarsTTL = 10 * time.Minute
	// goldMonitorSnapshotStaleMs 快照超过这个年龄就标记 stale，App 据此提示「后台未更新」。
	goldMonitorSnapshotStaleMs = 15 * 60 * 1000
	// goldMonitorPositionRefresh 实盘持仓（克重/成本/可用克重）刷新间隔，与 QuantSource 缓存同量级。
	goldMonitorPositionRefresh = 5 * time.Minute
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
	EntityID string                         `json:"entity_id"`
	Signals  market.GoldSignalState         `json:"signals"`
	Position market.GoldPositionSignalState `json:"position_signals,omitempty"`
	SavedAt  int64                          `json:"saved_at_ms"`
}

// GoldMonitorStatus GET /market/monitor 返回的全局状态快照。
type GoldMonitorStatus struct {
	Config             GoldMonitorConfig              `json:"config"`
	SupportedProducts  []string                       `json:"supported_products"`
	Running            bool                           `json:"running"`
	Price              float64                        `json:"price,omitempty"`
	PriceAtMs          int64                          `json:"price_at_ms,omitempty"`
	LastCheckAtMs      int64                          `json:"last_check_at_ms,omitempty"`
	LastCheckError     string                         `json:"last_check_error,omitempty"`
	DecisionAtMs       int64                          `json:"decision_at_ms,omitempty"`
	DecisionError      string                         `json:"decision_error,omitempty"`
	Decision           *GoldMonitorDecision           `json:"decision,omitempty"`
	NotifyTargets      []string                       `json:"notify_targets"`
	Signals            market.GoldSignalState         `json:"signals"`
	PositionSignals    market.GoldPositionSignalState `json:"position_signals"`
	PositionPlan       *market.GoldPositionPlan       `json:"position_plan,omitempty"`
	SignalStateSavedAt int64                          `json:"signal_state_saved_at_ms,omitempty"`
	LastAlerts         []GoldMonitorAlert             `json:"last_alerts"`
	Disclaimer         string                         `json:"disclaimer"`
}

// GoldMonitor 全局监控器。
type GoldMonitor struct {
	svc        *market.Service
	manager    *ha.Manager
	repo       *store.InstanceRepo
	users      *store.UserRepo
	userPrefs  *store.UserPrefs
	log        *slog.Logger
	jd         *JDFinance          // 平台实盘数据源（可为 nil：不接入该维度）
	goldPublic *goldPublicProvider // 积存金独立公开行情（不依赖外部实体）
	hb         *hub.Hub            // 可选：把提醒同步广播给 App 在线端（再推手环）
	wechat     *WeChatPush         // 可选：告警同步推送微信模板消息（配置 notify_monitor 开启）
	notify     *NotifyService      // 可选：告警推送到企业微信 / 钉钉 / QQ / 邮件等其它渠道

	wake chan struct{}
	mu   sync.Mutex

	started bool
	running bool

	cfg           GoldMonitorConfig
	decision      *market.QuantResult
	decisionAt    time.Time
	decisionPrice float64 // 上次算决策时的价格，用于价格异动触发
	forceRefresh  bool
	signals       market.GoldSignalState
	posSignals    market.GoldPositionSignalState // 实盘持仓止盈止损边沿状态
	positionPlan  *market.GoldPositionPlan       // 最近一次按实盘持仓算出的个性化计划
	jdPosition    *market.QuantJDInput           // 最近一次刷新的实盘持仓快照（5 分钟节流）
	jdPosAt       time.Time
	signalsSaved  int64 // 状态最后一次写入 prefs 的时间（毫秒）

	// lastInput 最近一次 App 上报的量化输入（含持仓克重/成本/参考价）。
	// 定时分析优先复用它，这样后台算出来的结论与用户在 App 里点「刷新」的口径一致。
	lastInput   *market.HAGoldInput
	lastInputAt time.Time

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
		goldPublic:    newGoldPublicProvider(),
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
		if cfg.PriceIntervalSec == goldMonitorLegacyPriceIntervalSec {
			cfg.PriceIntervalSec = goldMonitorDefaultPriceIntervalSec
		}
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
	m.posSignals = copyGoldPositionState(snap.Position)
	m.signalsSaved = snap.SavedAt
}

func copyGoldPositionState(s market.GoldPositionSignalState) market.GoldPositionSignalState {
	cp := s
	if s.LastAlertAt != nil {
		cp.LastAlertAt = make(map[string]int64, len(s.LastAlertAt))
		for k, v := range s.LastAlertAt {
			cp.LastAlertAt[k] = v
		}
	}
	return cp
}

func copyGoldPositionPlan(p *market.GoldPositionPlan) *market.GoldPositionPlan {
	if p == nil {
		return nil
	}
	cp := *p
	if p.SellPlan != nil {
		cp.SellPlan = append([]market.GoldPositionSellTier{}, p.SellPlan...)
	}
	return &cp
}

// persistSignalsLocked 写入状态快照，调用方必须持有 m.mu。
// 只在状态真正变化时由调用方写入（首次建立基线、产生提醒或显式重置），避免每轮轮询都写库。
func (m *GoldMonitor) persistSignalsLocked(ctx context.Context) {
	snap := goldMonitorSignalSnapshot{
		EntityID: m.cfg.EntityID,
		Signals:  copyGoldSignalState(m.signals),
		Position: copyGoldPositionState(m.posSignals),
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
		// 定时分析常开：即使关掉提醒也要按周期产出量化快照，App 才能秒开。
		m.runOnce(ctx)
		wait := 30 * time.Second
		if cfg.Enabled {
			wait = time.Duration(cfg.PriceIntervalSec) * time.Second
			if wait < 5*time.Second {
				wait = 5 * time.Second
			}
		} else {
			// 未开提醒时降频，只维持快照新鲜度。
			wait = 60 * time.Second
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
		m.posSignals.Reset()
		m.positionPlan = nil
		m.jdPosition = nil
		stateChanged = true
		m.alerts = nil
		m.notifyServices = nil
		m.notifyAt = time.Time{}
	}
	if next.Enabled && !old.Enabled {
		m.forceRefresh = true
		m.signals.Reset()
		m.posSignals.Reset()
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
	message := fmt.Sprintf("%s 后端监控通道测试成功：技术面关键节点与按京东实盘持仓计算的止盈①②③、止损、保本/移动止盈都会经 HA 推送手机/手表，并由 App 同步推送到手环。仅供分析，不自动下单。", market.GoldMonitorName)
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
		PositionSignals:    copyGoldPositionState(m.posSignals),
		PositionPlan:       copyGoldPositionPlan(m.positionPlan),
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

// runOnce 执行一轮：服务端自行拉取公开报价 → 必要时重算量化决策 →（监控开启时）评估关键节点并发送提醒。
// 分析本身不依赖 Home Assistant 实体，也不受 cfg.Enabled 限制——关掉提醒也要保留定时分析快照；
// 通知/告警只在 Enabled 时发，Home Assistant 不可用时自动降级为 App 广播 / 其它通知渠道。
func (m *GoldMonitor) runOnce(parent context.Context) {
	cfg := m.currentConfig()
	ctx, cancel := context.WithTimeout(parent, 90*time.Second)
	defer cancel()

	now := time.Now()
	// 未开提醒时只维护快照，失败不刷警告日志（否则每分钟一条噪声）。
	noteErr := func(msg string) {
		if cfg.Enabled {
			m.setCheckError(now, msg)
			return
		}
		m.mu.Lock()
		m.lastCheckAtMs = now.UnixMilli()
		m.lastCheckError = msg
		m.mu.Unlock()
	}

	data, jd, err := m.loadStandaloneGold(ctx, cfg.Interval, now)
	if err != nil {
		noteErr("积存金公开行情获取失败：" + err.Error())
		return
	}
	in := data.Input
	monitorQuote := data.Quote

	todayLow, todayHigh := 0.0, 0.0
	if monitorQuote != nil {
		if monitorQuote.TodayLow > 0 {
			todayLow = monitorQuote.TodayLow
		}
		if monitorQuote.TodayHigh > 0 {
			todayHigh = monitorQuote.TodayHigh
		}
	}
	if todayLow <= 0 || todayLow > in.Price {
		todayLow = in.Price
	}
	if todayHigh < in.Price {
		todayHigh = in.Price
	}

	m.mu.Lock()
	lastDecisionAt := m.decisionAt
	lastDecisionPrice := m.decisionPrice
	needDecision := m.decision == nil || m.forceRefresh
	m.mu.Unlock()

	// 周期到点 + 价格异动两条触发条件统一在纯函数里判断（可单测）。
	if !needDecision {
		needDecision = shouldRecomputeDecision(now, lastDecisionAt, lastDecisionPrice, in.Price,
			time.Duration(cfg.DecisionRefreshMin)*time.Minute)
		if needDecision && !lastDecisionAt.IsZero() && now.Sub(lastDecisionAt) < goldMonitorDecisionMinGap {
			needDecision = false
		} else if needDecision && lastDecisionPrice > 0 && in.Price > 0 &&
			math.Abs(in.Price/lastDecisionPrice-1) >= goldMonitorPriceMoveTrigger {
			m.log.Info("gold monitor: price move triggers decision", "last", lastDecisionPrice, "now", in.Price)
		}
	}

	if needDecision {
		qin := cloneHAGoldInput(in)
		m.enrichGoldReference(ctx, qin)
		vin, verr := market.ValidateHAGoldInput(qin)
		if verr != nil {
			m.mu.Lock()
			m.decisionError = verr.Error()
			m.forceRefresh = false
			m.mu.Unlock()
		} else {
			res, qerr := m.svc.QuantGold(ctx, vin, jd)
			m.mu.Lock()
			m.forceRefresh = false
			if qerr != nil {
				m.decisionError = qerr.Error()
				m.log.Warn("gold monitor: quant failed", "err", qerr.Error())
			} else {
				m.decision = res
				m.decisionAt = time.Now()
				m.decisionPrice = in.Price
				m.decisionError = ""
			}
			m.mu.Unlock()
		}
	}

	nowMs := now.UnixMilli()
	// 实盘持仓快照：作为个性化止盈/止损的锚点；未配置账户时使用公开行情点位 + 手动持仓。
	if jd != nil && (jd.HoldingsGram > 0 || jd.CostPrice > 0 || len(jd.Points) > 0) {
		m.mu.Lock()
		if m.jdPosition == nil || now.Sub(m.jdPosAt) >= goldMonitorPositionRefresh || jd.HoldingsGram > 0 {
			m.jdPosition = cloneJDPositionInput(jd)
			m.jdPosAt = time.Now()
		}
		m.mu.Unlock()
	}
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
	if decRes == nil || !cfg.Enabled {
		m.mu.Unlock()
		return
	}
	wasInit := m.signals.Initialized
	beforeSignals := copyGoldSignalState(m.signals)
	wasPosKey := m.posSignals.PositionKey
	wasPosInit := m.posSignals.Initialized
	alerts := market.EvaluateGoldSignalsWithRange(&m.signals, decRes.Decision, in.Price, todayLow, todayHigh, nowMs, buildGoldTrendBrief(decRes, monitorQuote, in.Price))

	// 基于实盘持仓（克重/成本/可用克重）的个性化止盈止损信号，与通用节点提醒共用 HA 通知通道。
	posInput := m.jdPosition
	if posInput == nil && decRes.JD != nil && decRes.JD.Position != nil {
		p := decRes.JD.Position
		posInput = &market.QuantJDInput{
			HoldingsGram:  p.HoldingsGram,
			AvailableGram: p.AvailableGram,
			CostPrice:     p.CostPrice,
		}
	}
	if plan := market.BuildGoldPositionPlan(posInput, decRes, in.Price, nowMs); plan != nil {
		posAlerts := market.EvaluateGoldPositionSignals(&m.posSignals, plan, in.Price, nowMs)
		m.positionPlan = plan
		alerts = append(alerts, posAlerts...)
	} else {
		// 无实盘持仓 / 数据不可用：不保留旧计划，避免清仓后仍按旧持仓提醒。
		m.posSignals.Reset()
		m.positionPlan = nil
	}
	posChanged := m.posSignals.PositionKey != wasPosKey || m.posSignals.Initialized != wasPosInit
	sigChanged := goldSignalStateChanged(beforeSignals, m.signals)
	if len(alerts) > 0 || !wasInit || posChanged || sigChanged {
		// 基线与边沿状态落盘：重启后不会把已提醒过的节点重新触发
		m.persistSignalsLocked(ctx)
	}
	m.mu.Unlock()

	// 通知仅在确实有告警时才解析 HA 连接；HA 不可用时仍通过 App 广播 / 其它渠道发送。
	var rest *client.Rest
	var instanceID int64
	if len(alerts) > 0 {
		if r, iid, rerr := m.resolveRest(ctx, cfg); rerr == nil {
			rest, instanceID = r, iid
		} else {
			m.log.Warn("gold monitor: ha unavailable, fallback notify", "err", rerr.Error())
		}
	}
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

// shouldRecomputeDecision 判断是否需要重算量化决策。
// 两条触发：①距上次超过周期；②价格相对上次决策价异动超过阈值（急拉急跌不能等周期）。
// 最短间隔由调用方另做保护（goldMonitorDecisionMinGap）。
func shouldRecomputeDecision(now time.Time, lastAt time.Time, lastPrice, price float64, every time.Duration) bool {
	if lastAt.IsZero() {
		return true
	}
	if every > 0 && now.Sub(lastAt) >= every {
		return true
	}
	if lastPrice > 0 && price > 0 && math.Abs(price/lastPrice-1) >= goldMonitorPriceMoveTrigger {
		return true
	}
	return false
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

// SetJDSource 注入平台数据源（路由组装阶段调用一次；nil 表示不接入）。
func (m *GoldMonitor) SetJDSource(jd *JDFinance) { m.jd = jd }

// SetHub 注入全局广播中心：提醒经 HA 发出后同步给 App 在线端，App 再推到手机通知/手环。
func (m *GoldMonitor) SetHub(hb *hub.Hub) { m.hb = hb }

// SetWeChatPush 注入微信模板消息推送服务（可选；配置未开启 notify_monitor 时不推送）。
func (m *GoldMonitor) SetWeChatPush(p *WeChatPush) { m.wechat = p }

// SetNotify 注入统一通知服务（可选；已启用的其它渠道随告警一起发送）。
func (m *GoldMonitor) SetNotify(n *NotifyService) { m.notify = n }

// SetLastInput 记录 App 最近一次量化输入中的手动持仓/成本补充。
// 行情字段始终由服务端自行拉取，这里只复用用户手动填写的仓位口径。
func (m *GoldMonitor) SetLastInput(in *market.HAGoldInput) {
	if in == nil || in.Price <= 0 {
		return
	}
	cp := cloneHAGoldInput(in)
	m.mu.Lock()
	m.lastInput = cp
	m.lastInputAt = time.Now()
	m.mu.Unlock()
}

// loadStandaloneGold 获取独立公开行情并合并平台账户/手动持仓，供后台监控与 App 共用同一口径。
func (m *GoldMonitor) loadStandaloneGold(ctx context.Context, interval string, now time.Time) (*goldStandaloneData, *market.QuantJDInput, error) {
	data, err := m.goldPublic.load(ctx, interval, now)
	if err != nil {
		return nil, nil, err
	}
	m.mu.Lock()
	last := m.lastInput
	m.mu.Unlock()
	var manualH, manualC *float64
	if last != nil {
		if last.HoldingsGrams != nil && *last.HoldingsGrams > 0 {
			manualH = floatPtr(*last.HoldingsGrams)
		}
		if last.CostPrice != nil && *last.CostPrice > 0 {
			manualC = floatPtr(*last.CostPrice)
		}
	}
	account := m.jdQuantSource(ctx)
	jd := mergeGoldJDSource(account, data.PublicJD, data.Input.Price, manualH, manualC)
	applyGoldPositionToInput(data.Input, jd, manualH, manualC)
	vin, err := market.ValidateHAGoldInput(data.Input)
	if err != nil {
		return nil, nil, err
	}
	data.Input = vin
	return data, jd, nil
}

// LatestQuant 返回最近一次完整量化结果（含报告 Markdown）。
// 供创作者中心发布等只读复用；后台未产出过结论时返回 nil。
// decision 指针由 runOnce 整体替换（不原地修改），锁内取出即安全。
func (m *GoldMonitor) LatestQuant() *market.QuantResult {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.decision
}

// cloneJDPositionInput 只复制构建持仓计划所需的实盘持仓字段，避免长时间持有整份报价/流水。
func cloneJDPositionInput(in *market.QuantJDInput) *market.QuantJDInput {
	if in == nil {
		return nil
	}
	return &market.QuantJDInput{
		Source:        in.Source,
		HoldingsGram:  in.HoldingsGram,
		AvailableGram: in.AvailableGram,
		CostPrice:     in.CostPrice,
		TotalIncome:   in.TotalIncome,
	}
}

// cloneHAGoldInput 深拷贝量化输入（切片必须复制，否则后台改价会污染 App 上报的原对象）。
func cloneHAGoldInput(in *market.HAGoldInput) *market.HAGoldInput {
	if in == nil {
		return nil
	}
	out := *in
	out.Bars = append([]market.Candle(nil), in.Bars...)
	out.BigBars = append([]market.Candle(nil), in.BigBars...)
	if in.PrevClose != nil {
		v := *in.PrevClose
		out.PrevClose = &v
	}
	if in.ChangePct != nil {
		v := *in.ChangePct
		out.ChangePct = &v
	}
	if in.ChangeAmount != nil {
		v := *in.ChangeAmount
		out.ChangeAmount = &v
	}
	if in.HoldingsGrams != nil {
		v := *in.HoldingsGrams
		out.HoldingsGrams = &v
	}
	if in.CostPrice != nil {
		v := *in.CostPrice
		out.CostPrice = &v
	}
	if in.Reference != nil {
		ref := *in.Reference
		out.Reference = &ref
	}
	return &out
}

// GoldQuantSnapshot 定时分析的快照（GET /market/quant/gold/snapshot）。
// App 进入看盘页先拿它秒开，再按需触发实时重算。
type GoldQuantSnapshot struct {
	Available     bool                `json:"available"`
	AsOfMs        int64               `json:"as_of_ms"`
	AgeMs         int64               `json:"age_ms"`
	Stale         bool                `json:"stale"`
	StaleAfterMs  int64               `json:"stale_after_ms"`
	Price         float64             `json:"price,omitempty"`
	PriceAtMs     int64               `json:"price_at_ms,omitempty"`
	WithHoldings  bool                `json:"with_holdings"`
	Refreshing    bool                `json:"refreshing"`
	DecisionError string              `json:"decision_error,omitempty"`
	Result        *market.QuantResult `json:"result,omitempty"`
}

// QuantSnapshot GET /api/v1/market/quant/gold/snapshot
// 返回后台定时分析的最新结论；不触发任何上游请求，所以 App 可以放心轮询。
func (m *GoldMonitor) QuantSnapshot(w http.ResponseWriter, r *http.Request) {
	now := time.Now()
	m.mu.Lock()
	res := m.decision
	at := m.decisionAt
	price := m.price
	priceAt := m.priceAtMs
	decErr := m.decisionError
	withHoldings := m.lastInput != nil && m.lastInput.HoldingsGrams != nil
	running := m.running
	m.mu.Unlock()

	out := GoldQuantSnapshot{
		StaleAfterMs:  goldMonitorSnapshotStaleMs,
		Price:         price,
		PriceAtMs:     priceAt,
		WithHoldings:  withHoldings,
		Refreshing:    running,
		DecisionError: decErr,
	}
	if res != nil {
		asOf := at.UnixMilli()
		age := now.Sub(at).Milliseconds()
		out.Available = true
		out.AsOfMs = asOf
		out.AgeMs = age
		out.Stale = age > goldMonitorSnapshotStaleMs
		out.Result = res
	}
	WriteJSON(w, 200, out)
}

// jdQuantSource 解析全局平台实盘数据源：取首个已配置凭证的管理员账号。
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

// jdMonitorQuote 取首个已配置平台凭证的管理员账号，拉取实时买入价与当日分时低点。
// 未配置 / 拉取失败返回 nil，由调用方回退 HA 实体价格。
func (m *GoldMonitor) jdMonitorQuote(ctx context.Context) *JDMonitorQuote {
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
		q, warn := m.jd.MonitorQuote(ctx, u.Username)
		if warn != "" {
			m.log.Warn("gold monitor: jd quote degraded", "user", u.Username, "reason", warn)
		}
		if q != nil {
			return q
		}
	}
	return nil
}

// applyJDQuoteToHAGoldInput 用平台实时报价覆盖由 HA 实体解析出的行情字段。
func applyJDQuoteToHAGoldInput(in *market.HAGoldInput, q *JDMonitorQuote) {
	if in == nil || q == nil || q.Price <= 0 {
		return
	}
	in.Price = q.Price
	if q.AtMs > 0 {
		in.UpdatedAtMs = q.AtMs
	}
	if q.PrevClose > 0 {
		pc := q.PrevClose
		in.PrevClose = &pc
		ch := q.Price - pc
		in.ChangeAmount = &ch
		pct := ch / pc * 100
		in.ChangePct = &pct
	} else {
		// 无昨收时清空 HA 的旧涨跌字段，避免与新价格不一致。
		in.PrevClose, in.ChangeAmount, in.ChangePct = nil, nil, nil
	}
}

// buildGoldTrendBrief 汇总「分时走势 + 日线量化指标」的趋势分析摘要，随买入区提醒一起推送。
// 数据缺失时降级为可用的部分，不因单一指标缺失而省略整段趋势说明。
func buildGoldTrendBrief(res *market.QuantResult, q *JDMonitorQuote, price float64) string {
	if res == nil || price <= 0 {
		return ""
	}
	parts := make([]string, 0, 3)
	if q != nil && q.TodayPoints >= 2 && q.TodayHigh > 0 && q.TodayLow > 0 {
		dir := "分时走平"
		if q.RecentChgPct >= 0.15 {
			dir = "分时回升"
		} else if q.RecentChgPct <= -0.15 {
			dir = "分时走弱"
		}
		pos := 50.0
		if q.TodayHigh > q.TodayLow {
			pos = (price - q.TodayLow) / (q.TodayHigh - q.TodayLow) * 100
			if pos < 0 {
				pos = 0
			} else if pos > 100 {
				pos = 100
			}
		}
		win := q.RecentWindowMn
		if win < 1 {
			win = 1
		}
		parts = append(parts, fmt.Sprintf("分时近%d分钟 %+.2f%%（%s），日内区间 %.2f–%.2f，现价位于区间 %.0f%%",
			win, q.RecentChgPct, dir, q.TodayLow, q.TodayHigh, pos))
	}

	ind := res.Indicators
	ema20 := ind.EMA20
	var tech []string
	if ind.MarketCycle != "" {
		tech = append(tech, "周期="+ind.MarketCycle)
	}
	if ema20 > 0 {
		if price >= ema20 {
			tech = append(tech, fmt.Sprintf("现价站上EMA20(%.2f)", ema20))
		} else {
			tech = append(tech, fmt.Sprintf("现价低于EMA20(%.2f)", ema20))
		}
	}
	if ema20 > 0 && res.EMA50 > 0 {
		if ema20 >= res.EMA50 {
			tech = append(tech, fmt.Sprintf("EMA20≥EMA50(%.2f，均线偏多)", res.EMA50))
		} else {
			tech = append(tech, fmt.Sprintf("EMA20<EMA50(%.2f，均线偏弱)", res.EMA50))
		}
	}
	if res.RSI14 > 0 {
		state := "中性"
		switch {
		case res.RSI14 >= 70:
			state = "超买"
		case res.RSI14 >= 50:
			state = "偏强"
		case res.RSI14 <= 30:
			state = "超卖"
		default:
			state = "偏弱"
		}
		tech = append(tech, fmt.Sprintf("RSI14 %.1f（%s）", res.RSI14, state))
	}
	if res.MACDHist != 0 {
		if res.MACDHist > 0 {
			tech = append(tech, fmt.Sprintf("MACD柱 +%.2f（多头动能）", res.MACDHist))
		} else {
			tech = append(tech, fmt.Sprintf("MACD柱 %.2f（空头动能）", res.MACDHist))
		}
	}
	trend := "震荡"
	strong := ema20 > 0 && price >= ema20 && res.MACDHist > 0 && res.RSI14 >= 50
	weak := ema20 > 0 && price < ema20 && res.MACDHist < 0 && res.RSI14 < 50
	if strong {
		trend = "偏强"
	} else if weak {
		trend = "偏弱、尚未企稳"
	}
	if len(tech) > 0 {
		parts = append(parts, fmt.Sprintf("日线趋势%s：%s", trend, strings.Join(tech, "，")))
	}
	d := res.Decision
	parts = append(parts, fmt.Sprintf("量化评分 %d/%d，建议：%s", d.Score, d.ScoreMax, d.Action))
	return strings.Join(parts, "；")
}

func goldSignalStateChanged(a, b market.GoldSignalState) bool {
	if a.InBuyZone != b.InBuyZone || a.BuyLowHit != b.BuyLowHit ||
		a.InSellZone != b.InSellZone || a.SellHighHit != b.SellHighHit ||
		a.TP1Hit != b.TP1Hit || a.TP2Hit != b.TP2Hit || a.TP3Hit != b.TP3Hit ||
		a.StopHit != b.StopHit || a.BreakoutHit != b.BreakoutHit ||
		a.LastScore != b.LastScore || a.LastAction != b.LastAction ||
		a.Day != b.Day || a.DayLow != b.DayLow || a.DipAlertLow != b.DipAlertLow ||
		a.DayHigh != b.DayHigh || a.PeakAlertHigh != b.PeakAlertHigh {
		return true
	}
	if len(a.LastAlertAt) != len(b.LastAlertAt) {
		return true
	}
	for k, v := range a.LastAlertAt {
		if bv, ok := b.LastAlertAt[k]; !ok || bv != v {
			return true
		}
	}
	return false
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
	// Home Assistant 只是通知通道之一：不可用时跳过它，继续走 App 广播 / 微信 / 其它渠道。
	if rest != nil {
		m.discoverNotifyServices(ctx, rest, instanceID)
		m.mu.Lock()
		mobile := append([]string(nil), m.notifyServices...)
		m.mu.Unlock()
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
	}
	// 同步广播给 App 在线端：App 收到 type=notify_apk 后弹本机通知并直接推送到手环，
	// 不依赖 HA Companion 通知或系统通知白名单（HA 的 mobile_app.notify 事件若也到达，App 会去重）。
	m.broadcastNotifyAPK(title, message, kind)
	// 同步推送微信模板消息：两个入口任一开启都生效，且已由 notify_monitor 发送后不再重复发送。
	//   1) 微信通知卡片里的「监控告警同步推送到微信」（notify_monitor，独立开关）；
	//   2) 通知渠道 → 微信（统一通知渠道开关，复用同一套模板消息配置）。
	// 旧逻辑在统一渠道中固定跳过 wechat，导致只打开「通知渠道 → 微信」时积存金告警收不到微信通知。
	skipWechat := false
	if m.wechat != nil {
		if ok, werr := m.wechat.PushAlert(ctx, title, message); werr != nil {
			errs = append(errs, "wechat_push: "+werr.Error())
			skipWechat = true // 已尝试过微信推送，避免统一渠道再次发送造成重复
		} else if ok {
			channels = append(channels, "wechat_push")
			skipWechat = true
		}
	}
	// 统一通知渠道：微信（上方未推送时）/ 企业微信 / 钉钉 / QQ / 邮件。
	if m.notify != nil {
		if res, nerr := m.notify.Send(ctx, title, message, map[string]bool{"wechat": skipWechat}); nerr != nil {
			errs = append(errs, "notify_channels: "+nerr.Error())
		} else {
			for _, ch := range res.Sent {
				channels = append(channels, "notify_"+ch)
			}
			for _, c := range res.Channels {
				if !c.OK && c.Error != "" {
					errs = append(errs, "notify_"+c.Channel+": "+c.Error)
				}
			}
		}
	}
	return channels, errs
}

// broadcastNotifyAPK 通过全局 WS 向所有在线端推送一条 HA 通知事件。
func (m *GoldMonitor) broadcastNotifyAPK(title, message, kind string) {
	if m.hb == nil {
		return
	}
	payload, err := json.Marshal(map[string]any{
		"type":      "notify_apk",
		"device_id": "",
		"title":     title,
		"message":   message,
		"data": map[string]any{
			"tag":   "stickykee_gold_" + kind,
			"group": "stickykee_gold_monitor",
		},
	})
	if err != nil {
		return
	}
	m.hb.BroadcastAll(payload)
}

// enrichGoldReference 补充 XAUUSDT 实时对比参考（与 App 上报的黄金对比口径一致），
// 供量化引擎在缺少昨收时仍能稳定锚定溢价，避免关键价位随现价漂移。
func (m *GoldMonitor) enrichGoldReference(ctx context.Context, in *market.HAGoldInput) {
	if in == nil {
		return
	}
	// 公开行情聚合已提供完整伦敦金 + 汇率折算参考时直接复用，不再重复请求数字资产行情。
	if r := in.Reference; r != nil && r.XAUUSDTPrice != nil && *r.XAUUSDTPrice > 0 && r.XAUCnyPerGram != nil && *r.XAUCnyPerGram > 0 {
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
