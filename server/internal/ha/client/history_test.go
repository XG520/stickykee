package client

import (
	"context"
	"net/http"
	"net/http/httptest"
	"net/url"
	"testing"
	"time"
)

func TestHistoryStartUsesPathParameter(t *testing.T) {
	start := time.Date(2026, 12, 19, 10, 0, 0, 0, time.UTC)
	end := start.Add(time.Hour)

	var gotPath, gotRawQuery string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		gotRawQuery = r.URL.RawQuery
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`[]`))
	}))
	defer srv.Close()

	c := NewRest(srv.URL, "token", false)
	if _, err := c.GetTrackHistory(context.Background(), "device_tracker.demo", start, end); err != nil {
		t.Fatalf("GetTrackHistory: %v", err)
	}

	wantPath := "/api/history/period/2026-12-19T10:00:00Z"
	if gotPath != wantPath {
		t.Fatalf("history path = %q, want %q", gotPath, wantPath)
	}
	if gotRawQuery == "" {
		t.Fatal("expected query parameters")
	}
	q, err := url.ParseQuery(gotRawQuery)
	if err != nil {
		t.Fatal(err)
	}
	if q.Has("start_time") {
		t.Fatalf("start_time query must not be used; HA reads path timestamp: %s", gotRawQuery)
	}
	if q.Get("end_time") != end.Format(time.RFC3339) {
		t.Fatalf("end_time = %q, want %q", q.Get("end_time"), end.Format(time.RFC3339))
	}
	if q.Get("filter_entity_id") != "device_tracker.demo" {
		t.Fatalf("filter_entity_id = %q", q.Get("filter_entity_id"))
	}

	// 普通历史接口同样要把开始时间放到 path，避免历史曲线时间范围被 HA 默认窗口覆盖。
	if _, err := c.GetHistory(context.Background(), []string{"sensor.demo"}, start, end); err != nil {
		t.Fatalf("GetHistory: %v", err)
	}
	if gotPath != wantPath {
		t.Fatalf("GetHistory path = %q, want %q", gotPath, wantPath)
	}
}
