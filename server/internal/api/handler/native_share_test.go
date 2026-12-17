package handler

import (
	"encoding/json"
	"testing"
)

func TestNormalizeShareTargetsNative(t *testing.T) {
	got, ok := normalizeShareTargets([]string{"native", "WEB", "native"})
	if !ok || len(got) != 2 || got[0] != "web" || got[1] != "native" {
		t.Fatalf("unexpected normalize result: %v ok=%v", got, ok)
	}
	if _, ok := normalizeShareTargets([]string{"bogus"}); ok {
		t.Fatal("bogus target should be rejected")
	}
}

func TestSanitizeNativeShareFiltersUnauthorizedEntities(t *testing.T) {
	allowed := map[string]bool{"sensor.ok": true}
	payload := `{
		"format":"sticky_native_layout",
		"version":1,
		"launcher":{
			"version":1,
			"pages":[{"id":"p1","name":"首页","items":[
				{"kind":"icon","entityId":"sensor.ok"},
				{"kind":"icon","entityId":"sensor.forbidden"},
				{"kind":"preset","presetId":"grid_energy","entityId":"sensor.forbidden"},
				{"kind":"preset","presetId":"remote","entityId":"sensor.ok","onlineSensor":"sensor.forbidden","remoteKeys":[
					{"key":"power","entity":"sensor.ok"},
					{"key":"vol","entity":"sensor.forbidden"},
					{"key":"home","entity":""}
				]}
			]}],
			"dock":[{"kind":"icon","entityId":"sensor.forbidden"}]
		},
		"dashboard":{
			"version":2,
			"pages":[{"id":"p1","name":"首页","cards":[
				{"id":"c1","bindings":[{"entity":"sensor.ok"},{"entity":"sensor.forbidden"}],"keys":[{"entity":"sensor.forbidden"},{"entity":"sensor.ok"}]}
			]}]
		}
	}`
	parts, err := sanitizeNativeShare(payload, func(e string) bool { return allowed[e] })
	if err != nil {
		t.Fatalf("sanitize failed: %v", err)
	}
	if !parts.HasLauncher || !parts.HasDash {
		t.Fatalf("expected both layouts: %+v", parts)
	}
	// 被解绑：forbidden icon(1) + preset entityId(1) + onlineSensor(1) + remoteKey(1)
	// + dock icon(1) + card binding(1) + card key(1) = 7
	if parts.Skipped != 7 {
		t.Fatalf("skipped = %d, want 7", parts.Skipped)
	}
	var launcher map[string]any
	if err := json.Unmarshal([]byte(parts.Launcher), &launcher); err != nil {
		t.Fatalf("launcher json: %v", err)
	}
	page := launcher["pages"].([]any)[0].(map[string]any)
	items := page["items"].([]any)
	if len(items) != 3 {
		t.Fatalf("items len = %d, want 3 (forbidden icon removed)", len(items))
	}
	preset := items[2].(map[string]any)
	if preset["entityId"] != "sensor.ok" || preset["onlineSensor"] != "" {
		t.Fatalf("preset allowed id kept / online sensor cleared: %+v", preset)
	}
	// 第二个 item 是被解绑的能源预设卡：保留卡片但 entityId 清空
	keptPreset := items[1].(map[string]any)
	if keptPreset["presetId"] != "grid_energy" || keptPreset["entityId"] != "" {
		t.Fatalf("preset should stay unbound: %+v", keptPreset)
	}
	rks := preset["remoteKeys"].([]any)
	if len(rks) != 2 {
		t.Fatalf("remoteKeys len = %d, want 2", len(rks))
	}
	if dock := launcher["dock"].([]any); len(dock) != 0 {
		t.Fatalf("dock len = %d, want 0", len(dock))
	}
	var dash map[string]any
	if err := json.Unmarshal([]byte(parts.Dashboard), &dash); err != nil {
		t.Fatalf("dashboard json: %v", err)
	}
	card := dash["pages"].([]any)[0].(map[string]any)["cards"].([]any)[0].(map[string]any)
	if b := card["bindings"].([]any); len(b) != 1 {
		t.Fatalf("bindings len = %d, want 1", len(b))
	}
	if k := card["keys"].([]any); len(k) != 1 {
		t.Fatalf("keys len = %d, want 1", len(k))
	}
}

func TestSanitizeNativeShareRejectsBadFormat(t *testing.T) {
	if _, err := sanitizeNativeShare(`{"format":"other","launcher":{}}`, nil); err == nil {
		t.Fatal("expected unsupported format error")
	}
	if _, err := sanitizeNativeShare(`not json`, nil); err == nil {
		t.Fatal("expected invalid payload error")
	}
}

func TestSanitizeNativeShareKeepsWidgetEntityId(t *testing.T) {
	payload := `{
		"format":"sticky_native_layout",
		"launcher":{"version":1,"pages":[{"id":"p1","name":"首页","items":[
			{"kind":"widget","cardId":"card-1","entityId":"card-1"}
		]}],"dock":[]}
	}`
	parts, err := sanitizeNativeShare(payload, func(string) bool { return false })
	if err != nil {
		t.Fatalf("sanitize failed: %v", err)
	}
	if parts.Skipped != 0 || !parts.HasLauncher {
		t.Fatalf("widget id should not be treated as entity: %+v", parts)
	}
}