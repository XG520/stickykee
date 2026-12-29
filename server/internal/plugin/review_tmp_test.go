package plugin

import (
	"archive/zip"
	"bytes"
	"context"
	"strings"
	"testing"
)

func mkZ2(t *testing.T, files map[string]string) []byte {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	for name, body := range files {
		w, _ := zw.Create(name)
		_, _ = w.Write([]byte(body))
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func TestLongIDsDefaultSensor(t *testing.T) {
	m := `{"id":"my-very-long-plugin-identifier-for-testing","type":"feature","name":"x",
	"permissions":["data.read","entities.publish"],
	"actions":{"a":{"source":"server","query":"entities"}},
	"jobs":[{"id":"very_long_job_identifier_for_testing_xx","every":"5m","action":"a","entity":{"name":"n"}}]}`
	b, err := ParseZip(mkZ2(t, map[string]string{"plugin.json": m}))
	if err != nil {
		t.Fatalf("长 id 默认传感器 id 校验失败：%v", err)
	}
	id := b.Manifest.Jobs[0].Entity.ID
	if !strings.HasPrefix(id, "sensor.sdp_") {
		t.Fatalf("id = %s", id)
	}
}

func TestJobStateValueObjectNeedsPath(t *testing.T) {
	obj := map[string]any{"items": []any{}, "total": float64(2)}
	if got := jobStateValue(Job{Entity: &JobEntity{}}, &ActionResult{JSON: obj}); got != "" {
		t.Fatalf("对象结果无 valuePath 时应返回空，实际 %q", got)
	}
	withPath := Job{Entity: &JobEntity{ValuePath: "total"}}
	if got := jobStateValue(withPath, &ActionResult{JSON: obj}); got != "2" {
		t.Fatalf("valuePath 取值 = %q", got)
	}
	if got := jobStateValue(Job{}, &ActionResult{Text: "idle"}); got != "idle" {
		t.Fatalf("文本结果 = %q", got)
	}
	if got := jobStateValue(Job{}, &ActionResult{JSON: "21.5"}); got != "21.5" {
		t.Fatalf("字符串结果 = %q", got)
	}
}

type capNotify struct{ title, body string }

func (c *capNotify) Send(_ context.Context, title, content string) error {
	c.title, c.body = title, content
	return nil
}

func TestNotifyFallsBackToTitle(t *testing.T) {
	m := Manifest{
		Permissions: []string{"notify"},
		Actions: map[string]Action{
			"ping": {Source: "notify", Title: "只有标题"},
		},
	}
	n := &capNotify{}
	if _, err := NewExecutor().Run(context.Background(), m, nil, "ping", nil, Services{Notify: n}); err != nil {
		t.Fatalf("notify: %v", err)
	}
	if n.body != "只有标题" {
		t.Fatalf("正文兜底 = %q", n.body)
	}
	if _, err := NewExecutor().Run(context.Background(), m, nil, "ping", nil, Services{}); err == nil {
		t.Fatal("未注入通知服务时应报错")
	}
}
