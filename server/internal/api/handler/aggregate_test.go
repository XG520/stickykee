package handler

import (
	"encoding/json"
	"testing"
	"time"
)

// 轨迹回放服务端逻辑单测：从 HA 历史结构提取定位点 + 等间隔抽稀。
// 不依赖真实 HA：直接用 /api/history/period 的 JSON 结构构造输入。

func mkTrackGroup(records string) []json.RawMessage {
	return []json.RawMessage{json.RawMessage(records)}
}

func TestExtractTrackPoints(t *testing.T) {
	raw := mkTrackGroup(`[
		{"entity_id":"device_tracker.a","state":"home","attributes":{"latitude":39.90,"longitude":116.40},"last_changed":"2026-12-04T10:00:00+00:00"},
		{"entity_id":"device_tracker.a","state":"home","attributes":{"latitude":39.91,"longitude":116.41},"last_changed":"2026-12-04T10:05:00+00:00"},
		{"entity_id":"device_tracker.a","state":"not_home","attributes":{"latitude":40.0,"longitude":116.5},"last_changed":"2026-12-04T11:00:00+00:00"}
	]`)
	pts := extractTrackPoints(raw, "device_tracker.a")
	if len(pts) != 3 {
		t.Fatalf("expected 3 points, got %d", len(pts))
	}
	if pts[0].Lat != 39.90 || pts[0].Lng != 116.40 {
		t.Fatalf("first point mismatch: %+v", pts[0])
	}
	wantT := time.Date(2026, 12, 4, 10, 0, 0, 0, time.UTC).UnixMilli()
	if pts[0].T != wantT {
		t.Fatalf("first point t = %d, want %d", pts[0].T, wantT)
	}
	// 按 entity 过滤：其它实体的记录被忽略
	other := mkTrackGroup(`[
		{"entity_id":"light.b","state":"on","attributes":{"latitude":1,"longitude":2},"last_changed":"2026-12-04T10:00:00+00:00"}
	]`)
	if got := extractTrackPoints(other, "device_tracker.a"); len(got) != 0 {
		t.Fatalf("should filter other entities, got %d", len(got))
	}
	// 缺经纬度的记录被跳过
	noGeo := mkTrackGroup(`[
		{"entity_id":"device_tracker.a","state":"home","attributes":{"source":"gps"},"last_changed":"2026-12-04T10:00:00+00:00"}
	]`)
	if got := extractTrackPoints(noGeo, "device_tracker.a"); len(got) != 0 {
		t.Fatalf("should skip records without geo attrs, got %d", len(got))
	}
}

// 设备下「所在位置」传感器（geocoded_location）的历史：原生端短名 lat/lng，
// Web 端长名 latitude/longitude，两者都要能抽出轨迹点。
func TestExtractTrackPointsLocationSensor(t *testing.T) {
	id := "sensor.xiao_mi_15_3_suo_zai_wei_zhi_2"
	raw := mkTrackGroup(`[
		{"entity_id":"sensor.xiao_mi_15_3_suo_zai_wei_zhi_2","state":"北京市朝阳区","attributes":{"lat":39.90,"lng":116.40},"last_changed":"2026-12-04T10:00:00+00:00"},
		{"entity_id":"sensor.xiao_mi_15_3_suo_zai_wei_zhi_2","state":"北京市朝阳区","attributes":{"lat":39.91,"lng":116.41},"last_changed":"2026-12-04T10:05:00+00:00"},
		{"entity_id":"sensor.xiao_mi_15_3_suo_zai_wei_zhi_2","state":"unavailable","attributes":{},"last_changed":"2026-12-04T10:06:00+00:00"},
		{"entity_id":"sensor.xiao_mi_15_3_suo_zai_wei_zhi_2","state":"未知","attributes":{"lat":0,"lng":0},"last_changed":"2026-12-04T10:08:00+00:00"},
		{"entity_id":"sensor.xiao_mi_15_3_suo_zai_wei_zhi_2","state":"北京市海淀区","attributes":{"latitude":39.92,"longitude":116.42},"last_changed":"2026-12-04T10:10:00+00:00"}
	]`)
	pts := extractTrackPoints(raw, id)
	if len(pts) != 3 {
		t.Fatalf("expected 3 points, got %d", len(pts))
	}
	if pts[0].Lat != 39.90 || pts[0].Lng != 116.40 {
		t.Fatalf("lat/lng short keys not parsed: %+v", pts[0])
	}
	if pts[2].Lat != 39.92 || pts[2].Lng != 116.42 {
		t.Fatalf("latitude/longitude long keys not parsed: %+v", pts[2])
	}
}

func TestExtractTrackPointsUsesLastUpdatedForAttributeOnlyGPSChanges(t *testing.T) {
	raw := mkTrackGroup(`[
		{"entity_id":"sensor.location","state":"当前位置","attributes":{"lat":30.69,"lng":104.03},"last_changed":"2026-12-19T10:00:00+00:00","last_updated":"2026-12-19T10:00:00+00:00"},
		{"entity_id":"sensor.location","state":"当前位置","attributes":{"lat":30.70,"lng":104.04},"last_changed":"2026-12-19T10:00:00+00:00","last_updated":"2026-12-19T10:05:00+00:00"}
	]`)
	pts := extractTrackPoints(raw, "sensor.location")
	if len(pts) != 2 {
		t.Fatalf("expected 2 points, got %d", len(pts))
	}
	wantSecond := time.Date(2026, 12, 19, 10, 5, 0, 0, time.UTC).UnixMilli()
	if pts[1].T != wantSecond {
		t.Fatalf("attribute-only GPS update t = %d, want last_updated %d", pts[1].T, wantSecond)
	}
}

func TestDedupeTrackPoints(t *testing.T) {
	src := []trackPoint{
		{T: 1, Lat: 30.69, Lng: 104.03},
		{T: 1, Lat: 30.69, Lng: 104.03},
		{T: 2, Lat: 30.69, Lng: 104.03}, // 同一坐标不同时间是停留点，不能去重
		{T: 3, Lat: 30.70, Lng: 104.04},
	}
	out := dedupeTrackPoints(src)
	if len(out) != 3 {
		t.Fatalf("expected exact duplicate removed and dwell points kept, got %d: %+v", len(out), out)
	}
}

func TestDecimateTrackPoints(t *testing.T) {
	src := make([]trackPoint, 101)
	for i := range src {
		src[i] = trackPoint{T: int64(i), Lat: float64(i), Lng: float64(i)}
	}
	// n <= max：原样（拷贝）返回
	if out := decimateTrackPoints(src, 200); len(out) != 101 {
		t.Fatalf("expected 101, got %d", len(out))
	}
	// n > max：抽稀到 max，且保留首尾
	out := decimateTrackPoints(src, 11)
	if len(out) != 11 {
		t.Fatalf("expected 11, got %d", len(out))
	}
	if out[0].T != 0 || out[10].T != 100 {
		t.Fatalf("first/last not preserved: %d / %d", out[0].T, out[10].T)
	}
	for i := 1; i < len(out); i++ {
		if out[i].T <= out[i-1].T {
			t.Fatalf("not ascending at %d: %d <= %d", i, out[i].T, out[i-1].T)
		}
	}
	// max<=0 / 空输入：返回非 nil 空切片（JSON 序列化为 [] 而非 null）
	if out := decimateTrackPoints(src, 0); out == nil || len(out) != 0 {
		t.Fatalf("expected empty non-nil slice, got %v", out)
	}
	if out := decimateTrackPoints(nil, 10); out == nil || len(out) != 0 {
		t.Fatalf("expected empty non-nil slice for nil input, got %v", out)
	}
}

func TestToFloatAndParseTimeMs(t *testing.T) {
	if v, ok := toFloat(float64(39.9)); !ok || v != 39.9 {
		t.Fatalf("toFloat(float64) failed: %v %v", v, ok)
	}
	if v, ok := toFloat("116.4"); !ok || v != 116.4 {
		t.Fatalf("toFloat(string) failed: %v %v", v, ok)
	}
	if _, ok := toFloat("abc"); ok {
		t.Fatal("toFloat(bad string) should fail")
	}
	if v, ok := toFloat(nil); ok || v != 0 {
		t.Fatalf("toFloat(nil) should be (0,false), got %v %v", v, ok)
	}
	want := time.Date(2026, 12, 4, 10, 0, 0, 0, time.UTC).UnixMilli()
	if got := parseTimeMs("2026-12-04T10:00:00+00:00"); got != want {
		t.Fatalf("parseTimeMs = %d, want %d", got, want)
	}
	if got := parseTimeMs(""); got != 0 {
		t.Fatalf("parseTimeMs(empty) should be 0, got %d", got)
	}
}
