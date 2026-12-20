package handler

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net/http/httptest"
	"testing"

	"stickykee/server/internal/secure"
)

// 同一 token 的客户端与服务端会话密钥不一致（另一端重新握手）时，
// decodeEnvelope 必须返回 errNoSessionKey，让客户端重新握手后安全重试；
// 否则 SendText 只会返回 bad_request，表现为第二条消息发送失败。
func TestDecodeEnvelopeKeyMismatchReturnsNoSessionKey(t *testing.T) {
	keys := secure.NewStore()
	serverKey := bytes.Repeat([]byte{0x11}, 32)
	clientKey := bytes.Repeat([]byte{0x22}, 32)
	keys.Set("tok", serverKey)

	blob, err := secure.Seal(clientKey, []byte(`{"content":"hello"}`))
	if err != nil {
		t.Fatalf("seal: %v", err)
	}
	body, _ := json.Marshal(map[string]any{
		"enc": 1,
		"d":   base64.StdEncoding.EncodeToString(blob),
	})
	req := httptest.NewRequest("POST", "/api/v1/messages/ha-assistant", bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer tok")

	var dst struct {
		Content string `json:"content"`
	}
	err = decodeEnvelope(keys, req, &dst)
	if !errors.Is(err, errNoSessionKey) {
		t.Fatalf("want errNoSessionKey, got %v", err)
	}
}