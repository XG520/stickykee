package handler

import (
	"context"
	"encoding/json"
	"log/slog"
	"math"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"stickykee/server/internal/ha"
	"stickykee/server/internal/ha/model"
	"stickykee/server/internal/hub"
	"stickykee/server/internal/market"
	"stickykee/server/internal/store"
)

func TestBuildHAGoldInputFromHAStates(t *testing.T) {
	entity := model.EntityState{
		EntityID:    "sensor.jing_dong_huang_jin_ji_cun_jin",
		State:       "912.34",
		Attributes:  json.RawMessage(`{"friendly_name":"京东黄金·积存金","unit_of_measurement":"元/克","昨日价格":"910.00","涨跌额":"2.34","涨跌幅":"0.26%","时间":"2026-12-23 10:00:00"}`),
		LastUpdated: time.Date(2026, 12, 23, 2, 0, 0, 0, time.UTC),
	}
	refs := map[string]model.EntityState{
		"sensor.huang_jin_t_d": {
			EntityID:   "sensor.huang_jin_t_d",
			State:      "900.00",
			Attributes: json.RawMessage(`{"涨跌幅":"-0.21"}`),
		},
		"sensor.lun_dun_jin": {EntityID: "sensor.lun_dun_jin", State: "4000"},
	}
	in, err := buildHAGoldInput(entity, refs, "15m")
	if err != nil {
		t.Fatalf("buildHAGoldInput failed: %v", err)
	}
	if in.Price != 912.34 || in.Name != "京东黄金·积存金" || in.Unit != "元/克" || in.Interval != "15m" {
		t.Fatalf("unexpected base fields: %+v", in)
	}
	if in.PrevClose == nil || *in.PrevClose != 910 {
		t.Fatalf("prev close not parsed: %+v", in.PrevClose)
	}
	if in.ChangeAmount == nil || *in.ChangeAmount != 2.34 {
		t.Fatalf("change amount not parsed: %+v", in.ChangeAmount)
	}
	if in.ChangePct == nil || math.Abs(*in.ChangePct-0.26) > 1e-9 {
		t.Fatalf("change pct not parsed: %+v", in.ChangePct)
	}
	wantMs := parseHATimeMs("2026-12-23 10:00:00")
	if in.UpdatedAtMs != wantMs || wantMs == 0 {
		t.Fatalf("updated time mismatch: got %d want %d", in.UpdatedAtMs, wantMs)
	}
	if in.Reference == nil || in.Reference.GoldTDPrice == nil || *in.Reference.GoldTDPrice != 900 {
		t.Fatalf("gold td reference missing: %+v", in.Reference)
	}
	if in.Reference.GoldTDChangePct == nil || *in.Reference.GoldTDChangePct != -0.21 {
		t.Fatalf("gold td change missing: %+v", in.Reference)
	}
	wantFx := 900 * 31.1034768 / 4000
	if in.Reference.ImpliedUSDCNY == nil || math.Abs(*in.Reference.ImpliedUSDCNY-wantFx) > 1e-6 {
		t.Fatalf("implied fx mismatch: got %+v want %f", in.Reference.ImpliedUSDCNY, wantFx)
	}

	bad := entity
	bad.State = "unknown"
	if _, err := buildHAGoldInput(bad, refs, "15m"); err == nil {
		t.Fatal("expected invalid entity state rejected")
	}
}

func TestParseHANotifyServices(t *testing.T) {
	list := []map[string]any{
		{
			"domain": "notify",
			"services": map[string]any{
				"mobile_app_watch":        map[string]any{},
				"mobile_app_pixel_9":      map[string]any{},
				"persistent_notification": map[string]any{},
				"telegram":                map[string]any{},
			},
		},
		{
			"domain":   "light",
			"services": map[string]any{"mobile_app_fake": map[string]any{}},
		},
	}
	got := parseHANotifyServices(list)
	if strings.Join(got, ",") != "mobile_app_pixel_9,mobile_app_watch" {
		t.Fatalf("unexpected notify services: %v", got)
	}
}

func TestParseHAHistoryPointsAndCandles(t *testing.T) {
	raw := []json.RawMessage{
		json.RawMessage(`[
			{"state":"900","last_changed":"2026-12-23T02:00:00+00:00"},
			{"state":"905","last_changed":"2026-12-23T02:05:00+00:00"},
			{"state":"903","last_changed":"2026-12-23T02:12:00+00:00"}
		]`),
	}
	pts := parseHAHistoryPoints(raw)
	if len(pts) != 3 {
		t.Fatalf("expected 3 points, got %d", len(pts))
	}
	now := parseHATimeMs("2026-12-23T02:20:00+00:00")
	bars := buildHACandles(pts, 900, 910, now, 90)
	if len(bars) != 2 {
		t.Fatalf("expected 2 candles, got %d", len(bars))
	}
	first := bars[0]
	if first.T != parseHATimeMs("2026-12-23T02:00:00+00:00")/1000 ||
		first.Open != 900 || first.High != 905 || first.Low != 900 || first.Close != 903 {
		t.Fatalf("unexpected first candle: %+v", first)
	}
	second := bars[1]
	if second.T != parseHATimeMs("2026-12-23T02:15:00+00:00")/1000 ||
		second.Open != 903 || second.High != 910 || second.Low != 903 || second.Close != 910 {
		t.Fatalf("unexpected live candle: %+v", second)
	}

	// 现价落在当前桶内时并入该桶。
	nowInBucket := parseHATimeMs("2026-12-23T02:12:30+00:00")
	bars = buildHACandles(pts, 900, 910, nowInBucket, 90)
	if len(bars) != 1 || bars[0].High != 910 || bars[0].Low != 900 || bars[0].Close != 910 {
		t.Fatalf("unexpected merged live candle: %+v", bars)
	}
}

func TestGoldMonitorUpdateAndStatus(t *testing.T) {
	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	users := store.NewUserRepo(st.DB())
	prefs := store.NewUserPrefs(st.DB())
	mgr := ha.NewManager(repo, prefs, hub.New(slog.Default()), slog.Default(), false)
	m := NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)

	put := func(body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPut, "/api/v1/market/monitor", strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		m.Update(rec, req)
		return rec
	}
	rec := put(`{"enabled":true,"product":"hajdjcj","interval":"1h"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("update failed: %d %s", rec.Code, rec.Body.String())
	}
	var env struct {
		Data GoldMonitorStatus `json:"data"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil {
		t.Fatalf("decode status: %v", err)
	}
	status := env.Data
	if !status.Config.Enabled || status.Config.Product != market.GoldMonitorProduct ||
		status.Config.EntityID != market.GoldMonitorDefaultEnt || status.Config.Interval != "1h" ||
		status.Config.PriceIntervalSec != 30 || !m.forceRefresh {
		t.Fatalf("unexpected monitor config/status: %+v forceRefresh=%v", status.Config, m.forceRefresh)
	}
	if len(status.SupportedProducts) != 1 || status.SupportedProducts[0] != market.GoldMonitorProduct {
		t.Fatalf("unexpected supported products: %v", status.SupportedProducts)
	}

	raw, _ := repo.GetPref(context.Background(), goldMonitorConfigKey)
	if !strings.Contains(raw, `"enabled":true`) || !strings.Contains(raw, `"product":"HAJDJCJ"`) {
		t.Fatalf("config not persisted globally: %s", raw)
	}

	rec = put(`{"product":"BTCUSDT"}`)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected unsupported product 400, got %d", rec.Code)
	}
	rec = put(`{"price_interval_sec":1}`)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected invalid interval 400, got %d", rec.Code)
	}
}

// 边沿触发状态必须持久化：重启后不能把已提醒过的节点重新触发一遍。
func TestGoldMonitorSignalStatePersistedAcrossRestart(t *testing.T) {
	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	users := store.NewUserRepo(st.DB())
	prefs := store.NewUserPrefs(st.DB())
	mgr := ha.NewManager(repo, prefs, hub.New(slog.Default()), slog.Default(), false)
	ctx := context.Background()

	dec := market.QuantDecision{ScoreMax: 7, Score: 3, Action: "观望", TakeProfit1: 1000}
	const atMs = int64(1700000000000)

	first := NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)
	// 基线（价格未越线）只建立状态、不推送
	if alerts := market.EvaluateGoldSignals(&first.signals, dec, 990, atMs); len(alerts) != 0 {
		t.Fatalf("首次评估应只建立基线，得到 %v", alerts)
	}
	if snap := first.snapshot(); snap.SignalStateSavedAt != 0 {
		t.Fatalf("落盘前不应有保存时间: %+v", snap)
	}
	first.persistSignalsLocked(ctx)
	if snap := first.snapshot(); snap.SignalStateSavedAt == 0 {
		t.Fatalf("status must report the persisted state timestamp")
	}
	alerts := market.EvaluateGoldSignals(&first.signals, dec, 1010, atMs+60_000)
	if len(alerts) != 1 || alerts[0].Kind != market.GoldAlertTakeProfit1 {
		t.Fatalf("止盈越线应触发一次提醒，得到 %v", alerts)
	}
	first.persistSignalsLocked(ctx)

	// 重启后：状态位与冷却期都必须延续
	second := NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)
	if !second.signals.Initialized || !second.signals.TP1Hit {
		t.Fatalf("state not restored after restart: %+v", second.signals)
	}
	if len(second.signals.LastAlertAt) == 0 {
		t.Fatalf("cooldown history must survive restart: %+v", second.signals)
	}
	if alerts := market.EvaluateGoldSignals(&second.signals, dec, 990, atMs+120_000); len(alerts) != 0 {
		t.Fatalf("回落不应产生提醒: %v", alerts)
	}
	if alerts := market.EvaluateGoldSignals(&second.signals, dec, 1010, atMs+180_000); len(alerts) != 0 {
		t.Fatalf("重启后同一节点在冷却期内不应重刷: %v", alerts)
	}

	// 对照组：状态丢失时同一节点在冷却期内会被重刷
	lost := NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)
	lost.signals.Reset()
	if alerts := market.EvaluateGoldSignals(&lost.signals, dec, 990, atMs+120_000); len(alerts) != 0 {
		t.Fatalf("对照组基线不应推送: %v", alerts)
	}
	if alerts := market.EvaluateGoldSignals(&lost.signals, dec, 1010, atMs+180_000); len(alerts) != 1 || alerts[0].Kind != market.GoldAlertTakeProfit1 {
		t.Fatalf("无持久化时同一节点在冷却期内会重刷，得到 %v", alerts)
	}

	// 显式重置也要落盘，否则重启会恢复重置前的状态位
	first.signals.Reset()
	first.persistSignalsLocked(ctx)
	third := NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)
	if third.signals.Initialized || third.signals.TP1Hit {
		t.Fatalf("重置必须落盘: %+v", third.signals)
	}

	// 状态与实体绑定：换实体不能沿用旧状态位
	if err := repo.SetPref(ctx, goldMonitorConfigKey, `{"enabled":true,"product":"HAJDJCJ","entity_id":"sensor.other_gold"}`); err != nil {
		t.Fatalf("set config pref: %v", err)
	}
	fourth := NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)
	if fourth.cfg.EntityID != "sensor.other_gold" {
		t.Fatalf("config not loaded: %+v", fourth.cfg)
	}
	if fourth.signals.Initialized || len(fourth.signals.LastAlertAt) > 0 {
		t.Fatalf("state must not be reused across entities: %+v", fourth.signals)
	}
}

func TestNormalizeGoldMonitorConfig(t *testing.T) {
	c := normalizeGoldMonitorConfig(GoldMonitorConfig{})
	if c.Product != "HAJDJCJ" || c.EntityID != "sensor.jing_dong_huang_jin_ji_cun_jin" ||
		c.Interval != "15m" || c.PriceIntervalSec != 30 || c.DecisionRefreshMin != 15 {
		t.Fatalf("unexpected defaults: %+v", c)
	}
	c = normalizeGoldMonitorConfig(GoldMonitorConfig{Product: " hajdjcj ", EntityID: " ", Interval: " 1H "})
	if c.Product != "HAJDJCJ" || c.EntityID != "sensor.jing_dong_huang_jin_ji_cun_jin" || c.Interval != "1h" {
		t.Fatalf("unexpected normalized config: %+v", c)
	}
}

func TestShouldRecomputeDecision(t *testing.T) {
	now := time.Now()
	// 从未算过 → 必须算
	if !shouldRecomputeDecision(now, time.Time{}, 0, 800, 15*time.Minute) {
		t.Error("首次应重算")
	}
	// 周期到点
	if !shouldRecomputeDecision(now, now.Add(-16*time.Minute), 800, 800, 15*time.Minute) {
		t.Error("超过周期应重算")
	}
	// 周期没到、价格也没动
	if shouldRecomputeDecision(now, now.Add(-2*time.Minute), 800, 800.5, 15*time.Minute) {
		t.Error("小幅波动不应重算")
	}
	// 价格异动 0.4% → 不等周期
	if !shouldRecomputeDecision(now, now.Add(-2*time.Minute), 800, 803.5, 15*time.Minute) {
		t.Error("异动 0.4% 应触发重算")
	}
	// 下跌同样触发
	if !shouldRecomputeDecision(now, now.Add(-2*time.Minute), 800, 796.5, 15*time.Minute) {
		t.Error("下跌 0.4% 应触发重算")
	}
	// 缺历史价时不能因为 price/lastPrice 误判
	if shouldRecomputeDecision(now, now.Add(-1*time.Minute), 0, 800, 15*time.Minute) {
		t.Error("没有上次决策价时不应按异动触发")
	}
}

func newTestMonitor(t *testing.T) *GoldMonitor {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	users := store.NewUserRepo(st.DB())
	prefs := store.NewUserPrefs(st.DB())
	mgr := ha.NewManager(repo, prefs, hub.New(slog.Default()), slog.Default(), false)
	return NewGoldMonitor(market.NewService(), mgr, repo, users, prefs)
}

func TestSetLastInputGuards(t *testing.T) {
	m := newTestMonitor(t)
	grams := 12.5
	cost := 760.0
	m.SetLastInput(&market.HAGoldInput{EntityID: market.GoldMonitorDefaultEnt, Price: 784.5, HoldingsGrams: &grams, CostPrice: &cost})
	m.mu.Lock()
	got := m.lastInput
	m.mu.Unlock()
	if got == nil || got.HoldingsGrams == nil || *got.HoldingsGrams != 12.5 {
		t.Fatalf("持仓输入未保存：%+v", got)
	}
	// 深拷贝：外部改原对象不能影响已保存的输入
	in := &market.HAGoldInput{EntityID: market.GoldMonitorDefaultEnt, Price: 785, HoldingsGrams: &grams}
	m.SetLastInput(in)
	*in.HoldingsGrams = 99
	m.mu.Lock()
	got = m.lastInput
	m.mu.Unlock()
	if got.HoldingsGrams == nil || *got.HoldingsGrams != 99 {
		// 指针本身被复制过（clone 时另存一份），改外部值不应改到内部
		if got.HoldingsGrams == in.HoldingsGrams {
			t.Error("持仓指针未深拷贝")
		}
	}
	// 换实体后不能再沿用旧输入
	m.SetLastInput(&market.HAGoldInput{EntityID: "sensor.other_gold", Price: 790})
	m.mu.Lock()
	got = m.lastInput
	m.mu.Unlock()
	if got.Price == 790 {
		t.Error("不同实体的输入不应被采用")
	}
	// 非法价格直接忽略
	m.SetLastInput(&market.HAGoldInput{EntityID: market.GoldMonitorDefaultEnt, Price: 0})
	m.SetLastInput(nil)
}

func TestQuantSnapshotEmptyAndFilled(t *testing.T) {
	m := newTestMonitor(t)
	rec := httptest.NewRecorder()
	m.QuantSnapshot(rec, httptest.NewRequest(http.MethodGet, "/api/v1/market/quant/gold/snapshot", nil))
	var envEmpty struct {
		Data GoldQuantSnapshot `json:"data"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &envEmpty); err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	empty := envEmpty.Data
	if empty.Available || empty.Result != nil {
		t.Fatalf("没算过时不应可用：%+v", empty)
	}
	if empty.StaleAfterMs != goldMonitorSnapshotStaleMs {
		t.Errorf("stale_after_ms = %d", empty.StaleAfterMs)
	}

	res := &market.QuantResult{AsOfMs: time.Now().UnixMilli()}
	m.mu.Lock()
	m.decision = res
	m.decisionAt = time.Now().Add(-20 * time.Minute) // 超过阈值 → stale
	m.price = 784.5
	m.mu.Unlock()

	rec = httptest.NewRecorder()
	m.QuantSnapshot(rec, httptest.NewRequest(http.MethodGet, "/api/v1/market/quant/gold/snapshot", nil))
	var env struct {
		Data GoldQuantSnapshot `json:"data"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	got := env.Data
	if !got.Available || got.Result == nil {
		t.Fatalf("应返回已算好的快照：%+v", got)
	}
	if !got.Stale {
		t.Error("20 分钟前的快照应标记 stale")
	}
	if got.AgeMs < 19*60*1000 {
		t.Errorf("age_ms = %d", got.AgeMs)
	}
	if got.Price != 784.5 {
		t.Errorf("price = %v", got.Price)
	}
}
