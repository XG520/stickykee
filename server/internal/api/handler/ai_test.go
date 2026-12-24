package handler

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"

	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

// newTestAI 构造一个指向本地假上游的 AI handler，并写入全局 ai_config。
// 密钥环用固定材料派生，保证测试可复现且不落盘。
func newTestAI(t *testing.T, upstreamURL string) *AI {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	prefs := store.NewUserPrefs(st.DB())
	vault := testKeyring(t)
	cfg := `{"base_url":"` + upstreamURL + `","api_key":"test-key","model":"test-model"}`
	if err := repo.SetPref(context.Background(), "ai_config", cfg); err != nil {
		t.Fatalf("set ai_config: %v", err)
	}
	return NewAI(prefs, repo, vault)
}

// testKeyring 用固定材料派生密钥环（不读写 data/.data_key）。
func testKeyring(t *testing.T) *secure.Keyring {
	t.Helper()
	t.Setenv(secure.DataKeyEnv, "test-key-material-for-ai-handler")
	kr, err := secure.LoadOrCreateKeyring()
	if err != nil {
		t.Fatalf("load keyring: %v", err)
	}
	if !kr.Ready() {
		t.Fatal("keyring not ready")
	}
	return kr
}

// fakeUpstream 记录收到的请求体，按 OpenAI chat 结构返回。
func fakeUpstream(t *testing.T, seen *string) *httptest.Server {
	t.Helper()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		*seen = string(body)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"ok"}}]}`))
	}))
	t.Cleanup(srv.Close)
	return srv
}

// 用户在与 AI 交互时主动粘贴凭据，对外请求里不能出现原文。
func TestAIChatRedactsCredentialsInUserInput(t *testing.T) {
	var seen string
	srv := fakeUpstream(t, &seen)
	h := newTestAI(t, srv.URL)

	body := `{"messages":[{"role":"user","content":"帮我看看，我的 key 是 sk-proj-abcdefghijklmnop，password: hunter2"}]}`
	req := httptest.NewRequest(http.MethodPost, "/api/v1/ai/chat", strings.NewReader(body))
	rec := httptest.NewRecorder()
	h.Chat(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("unexpected status %d: %s", rec.Code, rec.Body.String())
	}
	if strings.Contains(seen, "sk-proj-abcdefghijklmnop") || strings.Contains(seen, "hunter2") {
		t.Fatalf("外发请求仍含用户凭据: %s", seen)
	}
	if !strings.Contains(seen, "***") {
		t.Fatalf("未做脱敏替换: %s", seen)
	}
	if got := rec.Header().Get("X-AI-Redacted-Messages"); got != "1" {
		t.Fatalf("脱敏条数响应头应为 1，得到 %q", got)
	}
	// 上游返回结构必须原样透传，否则前端取不到 choices[0].message.content
	var out map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("响应不是合法 JSON: %v", err)
	}
}

// 不含凭据的正常输入必须原样透传，不能被脱敏误伤。
func TestAIChatPassesBenignInputThrough(t *testing.T) {
	var seen string
	srv := fakeUpstream(t, &seen)
	h := newTestAI(t, srv.URL)

	const content = "生成一个登录页，包含用户名与密码输入框"
	body := `{"messages":[{"role":"user","content":"` + content + `"}]}`
	req := httptest.NewRequest(http.MethodPost, "/api/v1/ai/chat", strings.NewReader(body))
	rec := httptest.NewRecorder()
	h.Chat(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("unexpected status %d: %s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(seen, content) {
		t.Fatalf("正常输入被改写: %s", seen)
	}
	if got := rec.Header().Get("X-AI-Redacted-Messages"); got != "" {
		t.Fatalf("无凭据时不应设置脱敏响应头，得到 %q", got)
	}
}

// redactAIMessages 只改 content，保留 role 与其余字段。
func TestRedactAIMessagesKeepsStructure(t *testing.T) {
	in := []map[string]string{
		{"role": "system", "content": "你是助手"},
		{"role": "user", "name": "alice", "content": "ha_token=abcdef123456"},
	}
	out, hits := redactAIMessages(in)
	if hits != 1 {
		t.Fatalf("期望命中 1 条，得到 %d", hits)
	}
	if len(out) != 2 || out[0]["content"] != "你是助手" || out[1]["role"] != "user" || out[1]["name"] != "alice" {
		t.Fatalf("消息结构被破坏: %+v", out)
	}
	if strings.Contains(out[1]["content"], "abcdef123456") {
		t.Fatalf("凭据未脱敏: %q", out[1]["content"])
	}
}

// 明文 http 只允许回环/内网；公网必须 https，否则 API Key 会明文过网。
func TestAIBaseURLValidation(t *testing.T) {
	cases := []struct {
		url     string
		wantErr bool
	}{
		{"", false}, // 空 → 默认 https://api.openai.com/v1
		{"https://api.openai.com/v1", false},
		{"https://my-gateway.example.com/v1", false},
		{"http://127.0.0.1:11434/v1", false},     // 本地 Ollama
		{"http://localhost:8080/v1", false},      // 本地网关
		{"http://192.168.1.10:8000/v1", false},   // 内网网关
		{"http://api.example.com/v1", true},      // 公网明文
		{"ftp://api.example.com/v1", true},       // 非 http(s)
		{"https://user:pw@example.com/v1", true}, // 内嵌账号密码
		{"https://example.com/v1?x=1", true},     // 带查询参数
		{"not-a-url", true},
	}
	for _, c := range cases {
		err := aiBaseURLError(c.url)
		if (err != nil) != c.wantErr {
			t.Fatalf("aiBaseURLError(%q) err=%v, wantErr=%v", c.url, err, c.wantErr)
		}
	}
}

// 前端透传 tool/function 等不支持的角色必须被拒绝；system 需保留（卡片技能文档靠它注入）。
func TestAIChatRoleWhitelist(t *testing.T) {
	var seen string
	srv := fakeUpstream(t, &seen)
	h := newTestAI(t, srv.URL)

	bad := `{"messages":[{"role":"tool","content":"x"}]}`
	req := httptest.NewRequest(http.MethodPost, "/api/v1/ai/chat", strings.NewReader(bad))
	rec := httptest.NewRecorder()
	h.Chat(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("不支持的角色应返回 400，得到 %d", rec.Code)
	}

	ok := `{"messages":[{"role":"system","content":"你是助手"},{"role":"user","content":"hi"}]}`
	req = httptest.NewRequest(http.MethodPost, "/api/v1/ai/chat", strings.NewReader(ok))
	rec = httptest.NewRecorder()
	h.Chat(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("system+user 应放行，得到 %d: %s", rec.Code, rec.Body.String())
	}
}

// api_key 落库为密文，读出时必须能解密并注入到 Authorization 头；库里不得出现明文。
func TestAIKeySealedAtRest(t *testing.T) {
	var seenAuth string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seenAuth = r.Header.Get("Authorization")
		_, _ = w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"ok"}}]}`))
	}))
	t.Cleanup(srv.Close)

	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	prefs := store.NewUserPrefs(st.DB())
	vault := testKeyring(t)

	sealed, err := sealAIKey(vault, "sk-secret-1234567890")
	if err != nil {
		t.Fatalf("seal: %v", err)
	}
	if !isSealedAIKey(sealed) || strings.Contains(sealed, "sk-secret-1234567890") {
		t.Fatalf("落库值必须是密文: %q", sealed)
	}
	cfg := `{"base_url":"` + srv.URL + `","api_key":"` + sealed + `","model":"m"}`
	if err := repo.SetPref(context.Background(), "ai_config", cfg); err != nil {
		t.Fatalf("set ai_config: %v", err)
	}

	h := NewAI(prefs, repo, vault)
	req := httptest.NewRequest(http.MethodPost, "/api/v1/ai/chat", strings.NewReader(`{"messages":[{"role":"user","content":"hi"}]}`))
	rec := httptest.NewRecorder()
	h.Chat(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("unexpected status %d: %s", rec.Code, rec.Body.String())
	}
	if seenAuth != "Bearer sk-secret-1234567890" {
		t.Fatalf("解密后的 key 未正确注入: %q", seenAuth)
	}
}

// 密钥环不可用时必须拒绝加密，而不是静默退化为明文存储。
func TestSealAIKeyRefusesWithoutVault(t *testing.T) {
	if _, err := sealAIKey(nil, "sk-x"); err == nil {
		t.Fatal("无密钥环时 sealAIKey 必须报错")
	}
	if _, err := sealAIKey(&secure.Keyring{}, "sk-x"); err == nil {
		t.Fatal("空密钥环时 sealAIKey 必须报错")
	}
}

// /prefs 无论是否带用户上下文，都不能把 ai_config 的 key（含密文）透给前端。
func TestPrefsGetNeverLeaksAIKey(t *testing.T) {
	st, err := store.Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })
	repo := store.NewInstanceRepo(st.DB())
	prefsRepo := store.NewUserPrefs(st.DB())
	vault := testKeyring(t)

	sealed, err := sealAIKey(vault, "sk-secret-1234567890")
	if err != nil {
		t.Fatalf("seal: %v", err)
	}
	cfg := `{"base_url":"https://api.openai.com/v1","api_key":"` + sealed + `","model":"gpt-4o-mini"}`
	if err := repo.SetPref(context.Background(), "ai_config", cfg); err != nil {
		t.Fatalf("set ai_config: %v", err)
	}

	h := NewPrefs(repo, prefsRepo, nil, nil, nil)
	h.SetVault(vault)
	// 模拟无用户上下文的读取路径（历史上该分支会把全局 ai_config 原样透出）。
	req := httptest.NewRequest(http.MethodGet, "/api/v1/prefs", nil)
	rec := httptest.NewRecorder()
	h.Get(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("unexpected status %d: %s", rec.Code, rec.Body.String())
	}
	body := rec.Body.String()
	if strings.Contains(body, "sk-secret-1234567890") || strings.Contains(body, sealed) {
		t.Fatalf("prefs 响应泄露了 AI key: %s", body)
	}
	if !strings.Contains(body, `\"has_key\":true`) && !strings.Contains(body, `"has_key":true`) {
		t.Fatalf("应告知 has_key 状态: %s", body)
	}
}
