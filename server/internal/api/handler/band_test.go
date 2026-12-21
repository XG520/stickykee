package handler

import (
	"bytes"
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/go-chi/chi/v5"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/hub"
	"stickykee/server/internal/store"
)

type fakeHA struct {
	mu            sync.Mutex
	registrations []map[string]any
	registerSens  []map[string]any
	states        []map[string]any
	updates       []map[string]any
	failRegister  bool
	failWebhook   bool
	failOldHook   string
	failOnceReg   bool
	webhookID     string
}

func newFakeHA(t *testing.T) (*fakeHA, *httptest.Server) {
	t.Helper()
	f := &fakeHA{webhookID: "wh_test_1"}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f.mu.Lock()
		defer f.mu.Unlock()
		switch {
		case r.URL.Path == "/api/mobile_app/registrations":
			var body map[string]any
			_ = json.NewDecoder(r.Body).Decode(&body)
			if f.failRegister || f.failOnceReg {
				f.failOnceReg = false
				http.Error(w, `{"message":"boom"}`, http.StatusInternalServerError)
				return
			}
			f.registrations = append(f.registrations, body)
			_ = json.NewEncoder(w).Encode(map[string]any{"webhook_id": f.webhookID, "secret": "s3cret"})
		case strings.HasPrefix(r.URL.Path, "/api/webhook/"):
			if f.failOldHook != "" && strings.HasSuffix(r.URL.Path, "/"+f.failOldHook) {
				http.Error(w, "gone", http.StatusGone)
				return
			}
			var body map[string]any
			_ = json.NewDecoder(r.Body).Decode(&body)
			if f.failWebhook {
				http.Error(w, "gone", http.StatusGone)
				return
			}
			typ, _ := body["type"].(string)
			switch typ {
			case "get_config":
				_ = json.NewEncoder(w).Encode(map[string]any{"hass_device_id": "hass-dev-1"})
			case "register_sensor":
				if d, ok := body["data"].(map[string]any); ok {
					f.registerSens = append(f.registerSens, d)
				}
				_ = json.NewEncoder(w).Encode(map[string]any{"success": true})
			case "update_sensor_states":
				if data, ok := body["data"].([]any); ok {
					for _, item := range data {
						if m, ok := item.(map[string]any); ok {
							f.states = append(f.states, m)
						}
					}
				}
				_ = json.NewEncoder(w).Encode(map[string]any{"success": true})
			case "update_registration":
				if d, ok := body["data"].(map[string]any); ok {
					f.updates = append(f.updates, d)
				}
				_ = json.NewEncoder(w).Encode(map[string]any{"success": true})
			default:
				_ = json.NewEncoder(w).Encode(map[string]any{})
			}
		default:
			http.NotFound(w, r)
		}
	}))
	t.Cleanup(srv.Close)
	return f, srv
}

type bandTestEnv struct {
	band  *Band
	sens  *Sensors
	st    *store.Store
	repo  *store.InstanceRepo
	prefs *store.UserPrefs
	inst  int64
	ha    *fakeHA
	srv   *httptest.Server
	http  http.Handler
}

func newBandTestEnv(t *testing.T, fake *fakeHA, srv *httptest.Server) *bandTestEnv {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	ctx := context.Background()
	inst, err := repo.Create(ctx, "test", srv.URL, "", false)
	if err != nil {
		t.Fatalf("create instance: %v", err)
	}
	prefs := store.NewUserPrefs(st.DB())
	if err := prefs.Set(ctx, "alice", "ha_token", "ha-token"); err != nil {
		t.Fatalf("set token: %v", err)
	}
	bandRepo := store.NewBandRepo(st.DB())
	manager := ha.NewManager(repo, prefs, hub.New(slog.Default()), slog.Default(), true)
	sens := NewSensors(manager, repo, prefs)
	band := NewBand(repo, bandRepo, prefs, manager, sens)
	band.retryBase = time.Hour
	band.maxRetries = 5
	sens.SetBand(band)

	r := chi.NewRouter()
	r.Use(func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
			next.ServeHTTP(w, req.WithContext(auth.WithIdentity(req.Context(), auth.Identity{Username: "alice"})))
		})
	})
	r.Route("/instances/{id}", func(r chi.Router) {
		r.Post("/band/records", band.Ingest)
		r.Get("/band/records", band.ListRecords)
		r.Get("/band/metrics", band.ListMetrics)
		r.Get("/band/devices", band.ListDevices)
		r.Get("/band/sync-logs", band.ListSyncLogs)
		r.Get("/band/definitions", band.Definitions)
		r.Put("/band/devices/{band_device_id}", band.UpdateDevice)
		r.Post("/band/devices/{band_device_id}/sync", band.Sync)
		r.Post("/sensors/report", sens.Report)
	})
	return &bandTestEnv{band: band, sens: sens, st: st, repo: repo, prefs: prefs, inst: inst.ID, ha: fake, srv: srv, http: r}
}

func (e *bandTestEnv) do(t *testing.T, method, path string, body any) (int, map[string]any) {
	t.Helper()
	var buf bytes.Buffer
	if body != nil {
		if err := json.NewEncoder(&buf).Encode(body); err != nil {
			t.Fatalf("encode: %v", err)
		}
	}
	req := httptest.NewRequest(method, path, &buf)
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	e.http.ServeHTTP(rec, req)
	var raw map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &raw)
	if d, ok := raw["data"].(map[string]any); ok {
		return rec.Code, d
	}
	return rec.Code, raw
}

func sampleIngestBody(observedAt int64) map[string]any {
	return map[string]any{
		"band_device_id":   "band_AABBCCDDEEFF",
		"band_device_name": "小米手环 9 Pro",
		"band_model":       "M2345B1",
		"manufacturer":     "小米",
		"os_version":       "1.2.3",
		"trigger":          "activity_sync",
		"records": []map[string]any{
			{
				"record_id":   "rec-sleep-1",
				"record_type": "activity",
				"trigger":     "activity_sync",
				"observed_at": observedAt,
				"raw": map[string]any{
					"source": "band_activity",
					"sleep": []map[string]any{{
						"total_minutes": 420, "deep_minutes": 90, "light_minutes": 220, "rem_minutes": 80, "awake_minutes": 30,
						"stages": []map[string]any{{"timestamp_sec": 1700000000, "stage": "DEEP"}},
					}},
				},
				"metrics": map[string]any{
					"band_sleep": map[string]any{
						"state": 420,
						"attributes": map[string]any{
							"deep": 90, "light": 220, "rem": 80, "awake": 30,
							"score": 86.5, "grade": "良好",
						},
					},
					"band_steps": map[string]any{"state": 1234},
				},
			},
			{
				"record_id":   "rec-steps-1",
				"record_type": "activity",
				"trigger":     "activity_sync",
				"observed_at": observedAt + 1000,
				"raw":         map[string]any{"source": "band_activity", "steps": 1500},
				"metrics":     map[string]any{"band_steps": map[string]any{"state": 1500}},
			},
		},
	}
}

func TestBandIngestPersistsThenSyncsHAAndIsIdempotent(t *testing.T) {
	fake, srv := newFakeHA(t)
	env := newBandTestEnv(t, fake, srv)
	now := time.Now().UnixMilli()
	body := sampleIngestBody(now)

	code, out := env.do(t, http.MethodPost, "/instances/1/band/records", body)
	if code != 200 {
		t.Fatalf("ingest status=%d out=%v", code, out)
	}
	if got := int(out["stored"].(float64)); got != 2 {
		t.Fatalf("stored=%d want 2", got)
	}
	if out["ha_synced"] != true || out["registered"] != true {
		t.Fatalf("expected ha_synced/registered true, out=%v", out)
	}
	if got := int(out["band_reported"].(float64)); got != 2 {
		t.Fatalf("band_reported=%d want 2 latest metrics", got)
	}

	fake.mu.Lock()
	if len(fake.registrations) != 1 {
		t.Fatalf("registrations=%d want 1", len(fake.registrations))
	}
	reg := fake.registrations[0]
	if reg["os_name"] != "band" || reg["os_version"] != "1.2.3" || reg["device_name"] != "小米手环 9 Pro" {
		t.Fatalf("unexpected HA band registration payload: %v", reg)
	}
	if reg["supports_encryption"] != false || reg["app_id"] != "stickykee" {
		t.Fatalf("registration not official mobile_app payload: %v", reg)
	}
	if len(fake.registerSens) != 2 {
		t.Fatalf("register_sensor count=%d want 2: %v", len(fake.registerSens), fake.registerSens)
	}
	if len(fake.states) != 2 {
		t.Fatalf("update_sensor_states count=%d want 2", len(fake.states))
	}
	foundSleep := false
	for _, st := range fake.states {
		if st["unique_id"] == "band_sleep" {
			foundSleep = true
			if int(st["state"].(float64)) != 420 {
				t.Fatalf("band_sleep state=%v want 420", st["state"])
			}
			attrs, _ := st["attributes"].(map[string]any)
			if attrs == nil || attrs["grade"] != "良好" {
				t.Fatalf("band_sleep attributes lost: %v", st["attributes"])
			}
		}
	}
	if !foundSleep {
		t.Fatalf("band_sleep state not pushed: %v", fake.states)
	}
	fake.mu.Unlock()

	// 数据可查询：设备、记录、指标、日志
	code, out = env.do(t, http.MethodGet, "/instances/1/band/devices", nil)
	if code != 200 || int(out["total"].(float64)) != 1 {
		t.Fatalf("list devices code=%d out=%v", code, out)
	}
	code, out = env.do(t, http.MethodGet, "/instances/1/band/records?band_device_id=band_AABBCCDDEEFF", nil)
	if code != 200 || int(out["total"].(float64)) != 2 {
		t.Fatalf("list records code=%d out=%v", code, out)
	}
	code, out = env.do(t, http.MethodGet, "/instances/1/band/metrics?band_device_id=band_AABBCCDDEEFF&metric_key=band_steps", nil)
	if code != 200 || int(out["total"].(float64)) != 2 {
		t.Fatalf("list metrics code=%d out=%v", code, out)
	}
	items := out["items"].([]any)
	if got := int(items[0].(map[string]any)["state_num"].(float64)); got != 1500 {
		t.Fatalf("latest metric first ordering state_num=%d want 1500", got)
	}
	code, out = env.do(t, http.MethodGet, "/instances/1/band/sync-logs", nil)
	if code != 200 || int(out["total"].(float64)) < 1 {
		t.Fatalf("sync logs code=%d out=%v", code, out)
	}
	code, out = env.do(t, http.MethodGet, "/instances/1/band/definitions", nil)
	if code != 200 || out["protocol"] != "mobile_app" {
		t.Fatalf("definitions code=%d out=%v", code, out)
	}
	entities := out["entities"].([]any)
	if len(entities) < 5 {
		t.Fatalf("expected band entities, got %d", len(entities))
	}

	// 重放同一批记录：幂等去重，不重复写入/不重复请求 HA
	fake.mu.Lock()
	statesBefore := len(fake.states)
	fake.mu.Unlock()
	code, out = env.do(t, http.MethodPost, "/instances/1/band/records", body)
	if code != 200 {
		t.Fatalf("repeat ingest code=%d out=%v", code, out)
	}
	if int(out["stored"].(float64)) != 0 || int(out["duplicates"].(float64)) != 2 {
		t.Fatalf("repeat ingest stored=%v duplicates=%v", out["stored"], out["duplicates"])
	}
	fake.mu.Lock()
	if len(fake.states) != statesBefore {
		t.Fatalf("duplicate ingest should not re-push states: %d -> %d", statesBefore, len(fake.states))
	}
	fake.mu.Unlock()

	// 数据库内设备 HA 注册态与同步态
	dev, err := store.NewBandRepo(env.st.DB()).GetDevice(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF")
	if err != nil {
		t.Fatalf("get device: %v", err)
	}
	if !dev.HARegistered || dev.HAWebhookID != "wh_test_1" || dev.RecordCount != 2 {
		t.Fatalf("device state mismatch: %+v", dev)
	}
}

func TestBandHAServerFailureStillPersistsAndRetryRecovers(t *testing.T) {
	fake, srv := newFakeHA(t)
	fake.failRegister = true
	env := newBandTestEnv(t, fake, srv)
	now := time.Now().UnixMilli()
	body := sampleIngestBody(now)

	code, out := env.do(t, http.MethodPost, "/instances/1/band/records", body)
	if code != 200 {
		t.Fatalf("status=%d out=%v", code, out)
	}
	if out["ha_synced"] != false || out["ha_error"] == "" {
		t.Fatalf("expected ha fail feedback: %v", out)
	}
	if int(out["stored"].(float64)) != 2 {
		t.Fatalf("data must be persisted before HA: %v", out)
	}
	// 持久化不受 HA 影响，可直接查询
	code, out = env.do(t, http.MethodGet, "/instances/1/band/records", nil)
	if code != 200 || int(out["total"].(float64)) != 2 {
		t.Fatalf("records query after HA failure: code=%d out=%v", code, out)
	}
	// 错误日志与失败状态
	code, out = env.do(t, http.MethodGet, "/instances/1/band/sync-logs?band_device_id=band_AABBCCDDEEFF", nil)
	if code != 200 || int(out["total"].(float64)) < 1 {
		t.Fatalf("sync logs code=%d out=%v", code, out)
	}
	logs := out["items"].([]any)
	first := logs[0].(map[string]any)
	if first["level"] != "error" || first["action"] != "sync_failed" || first["error"] == "" {
		t.Fatalf("expected sync_failed error log, got %v", first)
	}
	repo := store.NewBandRepo(env.st.DB())
	dev, _ := repo.GetDevice(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF")
	if dev.HARegistered || dev.HALastError == "" || dev.HASyncAttempts < 1 {
		t.Fatalf("device failure state mismatch: %+v", dev)
	}
	pend, _ := repo.PendingRecords(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF", 10)
	if len(pend) != 2 {
		t.Fatalf("pending records=%d want 2", len(pend))
	}

	// HA 恢复后手动同步：补推最新指标并标记成功
	fake.mu.Lock()
	fake.failRegister = false
	fake.mu.Unlock()
	code, out = env.do(t, http.MethodPost, "/instances/1/band/devices/band_AABBCCDDEEFF/sync", nil)
	if code != 200 || out["ha_synced"] != true {
		t.Fatalf("manual sync code=%d out=%v", code, out)
	}
	dev, _ = repo.GetDevice(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF")
	if !dev.HARegistered || dev.HALastError != "" {
		t.Fatalf("device should be registered after retry: %+v", dev)
	}
	pend, _ = repo.PendingRecords(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF", 10)
	if len(pend) != 0 {
		t.Fatalf("pending after sync=%d want 0", len(pend))
	}
}

func TestBandAutoRetryTimerRecovers(t *testing.T) {
	fake, srv := newFakeHA(t)
	fake.failOnceReg = true
	env := newBandTestEnv(t, fake, srv)
	env.band.retryBase = 40 * time.Millisecond
	env.band.maxRetries = 3

	code, out := env.do(t, http.MethodPost, "/instances/1/band/records", sampleIngestBody(time.Now().UnixMilli()))
	if code != 200 || out["ha_synced"] != false {
		t.Fatalf("first ingest code=%d out=%v", code, out)
	}
	repo := store.NewBandRepo(env.st.DB())
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		dev, err := repo.GetDevice(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF")
		if err == nil && dev.HARegistered {
			pend, _ := repo.PendingRecords(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF", 10)
			if len(pend) == 0 {
				logs, _ := repo.ListSyncLogs(context.Background(), env.inst, "alice", "band_AABBCCDDEEFF", 10)
				foundOK := false
				for _, l := range logs {
					if l.Action == "sync_ok" && l.Attempt >= 2 {
						foundOK = true
					}
				}
				if foundOK {
					return
				}
			}
		}
		time.Sleep(30 * time.Millisecond)
	}
	t.Fatalf("automatic retry did not recover within deadline")
}

func TestBandUpdateDeviceSyncsRegistrationAndStaleWebhookRecovers(t *testing.T) {
	fake, srv := newFakeHA(t)
	env := newBandTestEnv(t, fake, srv)
	now := time.Now().UnixMilli()
	code, out := env.do(t, http.MethodPost, "/instances/1/band/records", sampleIngestBody(now))
	if code != 200 || out["ha_synced"] != true {
		t.Fatalf("seed ingest code=%d out=%v", code, out)
	}

	// 配置更新：改名/型号/os_version，应调用官方 update_registration 且不重复注册设备
	code, out = env.do(t, http.MethodPut, "/instances/1/band/devices/band_AABBCCDDEEFF", map[string]any{
		"name": "我的新手环", "model": "M2345B2", "os_version": "2.0.0",
	})
	if code != 200 || out["ha_synced"] != true {
		t.Fatalf("update device code=%d out=%v", code, out)
	}
	fake.mu.Lock()
	if len(fake.registrations) != 1 {
		t.Fatalf("config update should not re-register device, registrations=%d", len(fake.registrations))
	}
	if len(fake.updates) != 1 {
		t.Fatalf("expected 1 update_registration, got %d", len(fake.updates))
	}
	upd := fake.updates[0]
	if upd["device_name"] != "我的新手环" || upd["model"] != "M2345B2" || upd["os_version"] != "2.0.0" {
		t.Fatalf("unexpected update_registration payload: %v", upd)
	}
	fake.mu.Unlock()

	// 模拟设备重连后旧 webhook 失效（HA 侧设备被删除）：新记录先落库，再自动重注册并成功
	fake.mu.Lock()
	fake.failOldHook = "wh_test_1"
	fake.webhookID = "wh_test_2"
	fake.mu.Unlock()
	newBody := map[string]any{
		"band_device_id": "band_AABBCCDDEEFF",
		"trigger":        "reconnect",
		"records": []map[string]any{{
			"record_id": "rec-after-reconnect", "record_type": "snapshot", "observed_at": now + 5000,
			"raw":     map[string]any{"battery": 80},
			"metrics": map[string]any{"band_battery": map[string]any{"state": 80}},
		}},
	}
	code, out = env.do(t, http.MethodPost, "/instances/1/band/records", newBody)
	if code != 200 || out["ha_synced"] != true {
		t.Fatalf("ingest during stale webhook code=%d out=%v", code, out)
	}
	fake.mu.Lock()
	// 第一次注册（wh_test_1）探测失败/上报 410 后清缓存重注册；注意 ensureRegistration 的探活在失败前缓存有效时会直接 push 失败再走重注册
	if len(fake.registrations) < 2 {
		t.Fatalf("expected re-registration after stale webhook, registrations=%d", len(fake.registrations))
	}
	fake.mu.Unlock()
	code, out = env.do(t, http.MethodGet, "/instances/1/band/records", nil)
	if code != 200 || int(out["total"].(float64)) != 3 {
		t.Fatalf("reconnect record should persist: code=%d out=%v", code, out)
	}
}

func TestLegacyBandOnlyReportPersistsAndReturnsCompatFields(t *testing.T) {
	fake, srv := newFakeHA(t)
	env := newBandTestEnv(t, fake, srv)
	body := map[string]any{
		"device_id":        "phone_1",
		"device_name":      "小米15",
		"sensors":          map[string]any{"band_heart_rate": map[string]any{"state": 72}, "band_battery": map[string]any{"state": 65}},
		"band_device_id":   "band_112233445566",
		"band_device_name": "小米手环 8 Pro",
		"band_model":       "M2303B1",
		"band_only":        true,
		"os_version":       "17",
	}
	code, out := env.do(t, http.MethodPost, "/instances/1/sensors/report", body)
	if code != 200 {
		t.Fatalf("legacy report code=%d out=%v", code, out)
	}
	if int(out["stored"].(float64)) != 1 || out["ha_synced"] != true || int(out["band_reported"].(float64)) != 2 {
		t.Fatalf("legacy report response mismatch: %v", out)
	}
	// 旧手机设备未被注册到手环 webhook 下
	fake.mu.Lock()
	if len(fake.registrations) != 1 {
		t.Fatalf("registrations=%d want 1", len(fake.registrations))
	}
	if fake.registrations[0]["os_name"] != "band" || fake.registrations[0]["device_name"] != "小米手环 8 Pro" {
		t.Fatalf("legacy band registration mismatch: %v", fake.registrations[0])
	}
	fake.mu.Unlock()
	code, out = env.do(t, http.MethodGet, "/instances/1/band/records?record_type=legacy", nil)
	if code != 200 || int(out["total"].(float64)) != 1 {
		t.Fatalf("legacy records query code=%d out=%v", code, out)
	}
}

func TestBandValidationAndNoTokenFeedback(t *testing.T) {
	fake, srv := newFakeHA(t)
	env := newBandTestEnv(t, fake, srv)
	// 非法 raw / 空记录
	code, _ := env.do(t, http.MethodPost, "/instances/1/band/records", map[string]any{
		"band_device_id": "band_X",
		"records": []map[string]any{{
			"record_id": "bad-1", "raw": "not-json", "metrics": map[string]any{"band_steps": map[string]any{"state": 1}},
		}},
	})
	if code != 400 {
		t.Fatalf("invalid raw code=%d want 400", code)
	}
	code, _ = env.do(t, http.MethodPost, "/instances/1/band/records", map[string]any{"band_device_id": ""})
	if code != 400 {
		t.Fatalf("missing band id code=%d want 400", code)
	}
	// 无 HA token：仍先落库，返回 ha_synced=false + 明确错误
	if err := env.prefs.Set(context.Background(), "alice", "ha_token", ""); err != nil {
		t.Fatalf("clear token: %v", err)
	}
	code, out := env.do(t, http.MethodPost, "/instances/1/band/records", map[string]any{
		"band_device_id": "band_NOTOKEN",
		"records": []map[string]any{{
			"record_id": "nt-1", "observed_at": time.Now().UnixMilli(),
			"raw": map[string]any{"avg": 66}, "metrics": map[string]any{"band_heart_rate": map[string]any{"state": 66}},
		}},
	})
	if code != 200 || out["ha_synced"] != false || out["ha_error"] == "" {
		t.Fatalf("no token ingest code=%d out=%v", code, out)
	}
	if int(out["stored"].(float64)) != 1 {
		t.Fatalf("no token ingest must still store: %v", out)
	}
}
