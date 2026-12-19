package handler

import "testing"

// sensor_config 解析单测：值类型混用（开关布尔、_interval 数字、历史字符串）
// 都必须能解析出启用项，否则上报只注册设备、不注册传感器实体。
func TestParseSensorConfigMixedTypes(t *testing.T) {
	raw := `{
		"dev-native": {"_interval": 60, "battery_level": true, "wifi_ssid": false},
		"dev-web":    {"_interval": "120", "battery_level": "true", "connection_type": "false"},
		"dev-plain":  {"battery_level": 1, "screen_state": 0}
	}`
	cfg := parseSensorConfig(raw)

	cases := []struct {
		device string
		key    string
		want   bool
	}{
		{"dev-native", "battery_level", true},
		{"dev-native", "wifi_ssid", false},
		{"dev-native", "_interval", false}, // 非传感器键：只要解析不失败即可，不参与开关判定
		{"dev-web", "battery_level", true},
		{"dev-web", "connection_type", false},
		{"dev-plain", "battery_level", true},
		{"dev-plain", "screen_state", false},
		{"dev-missing", "battery_level", false},
	}
	for _, c := range cases {
		if got := cfg[c.device][c.key]; got != c.want {
			t.Fatalf("%s.%s = %v, want %v", c.device, c.key, got, c.want)
		}
	}
}

// 损坏的 JSON 必须返回空表而不是 panic（调用方据此按「未启用」处理）。
func TestParseSensorConfigBroken(t *testing.T) {
	if cfg := parseSensorConfig("not-json"); len(cfg) != 0 {
		t.Fatalf("expected empty config, got %v", cfg)
	}
}

// 手环帧必须从手机传感器集合中拆出；旧版 APK 纯手环上报也要能被识别为独立链路。
func TestBandOnlyPayloadClassification(t *testing.T) {
	body := sensorReport{
		BandDeviceID: "band_abc",
		Sensors: map[string]sensorValue{
			"band_steps":   {State: 100},
			"band_battery": {State: 80},
		},
	}
	band := extractBandSensorValues(body.Sensors)
	if len(band) != 2 {
		t.Fatalf("band sensors = %d, want 2", len(band))
	}
	if !isBandOnlyReport(body, band) {
		t.Fatal("pure band report should be classified as band-only")
	}

	mixed := body
	mixed.Sensors["battery_level"] = sensorValue{State: 90}
	bandMixed := extractBandSensorValues(mixed.Sensors)
	if isBandOnlyReport(mixed, bandMixed) {
		t.Fatal("mixed phone+band report must keep legacy phone processing path")
	}

	withoutTarget := body
	withoutTarget.BandDeviceID = ""
	if isBandOnlyReport(withoutTarget, band) {
		t.Fatal("report without band device id cannot be band-only")
	}
}
