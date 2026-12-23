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
