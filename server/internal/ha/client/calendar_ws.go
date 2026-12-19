package client

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"fmt"
	"net/url"
	"strings"
	"time"

	"github.com/gorilla/websocket"
)

// CallWebSocketCommand 发起一次短连接 HA WebSocket 命令。
// 仅用于 REST 尚未覆盖的日历删除等低频操作，避免影响实时状态长连接。
func (c *Rest) CallWebSocketCommand(ctx context.Context, commandType string, payload map[string]any) (json.RawMessage, error) {
	wsURL, err := c.websocketURL()
	if err != nil {
		return nil, err
	}

	dialer := websocket.Dialer{
		TLSClientConfig:  &tls.Config{InsecureSkipVerify: c.insecureTLS}, // #nosec G402: 本地自签名 HA
		HandshakeTimeout: 10 * time.Second,
	}
	conn, _, err := dialer.DialContext(ctx, wsURL, nil)
	if err != nil {
		return nil, fmt.Errorf("ha websocket dial: %w", err)
	}
	defer conn.Close()

	_ = conn.SetReadDeadline(time.Now().Add(15 * time.Second))

	var hello struct {
		Type string `json:"type"`
	}
	if err := conn.ReadJSON(&hello); err != nil {
		return nil, fmt.Errorf("ha websocket hello: %w", err)
	}
	if hello.Type != "auth_required" {
		return nil, fmt.Errorf("unexpected ha websocket hello: %s", hello.Type)
	}
	if err := conn.WriteJSON(map[string]any{
		"type":         "auth",
		"access_token": c.token,
	}); err != nil {
		return nil, fmt.Errorf("ha websocket auth write: %w", err)
	}

	var authResult struct {
		Type    string `json:"type"`
		Success bool   `json:"success"`
	}
	if err := conn.ReadJSON(&authResult); err != nil {
		return nil, fmt.Errorf("ha websocket auth result: %w", err)
	}
	if authResult.Type != "auth_ok" {
		return nil, fmt.Errorf("ha websocket authentication failed")
	}

	command := map[string]any{
		"id":   1,
		"type": commandType,
	}
	for k, v := range payload {
		command[k] = v
	}
	if err := conn.WriteJSON(command); err != nil {
		return nil, fmt.Errorf("ha websocket command write: %w", err)
	}

	for {
		var msg struct {
			ID      uint64          `json:"id"`
			Type    string          `json:"type"`
			Success *bool           `json:"success"`
			Result  json.RawMessage `json:"result"`
			Error   *struct {
				Code    string `json:"code"`
				Message string `json:"message"`
			} `json:"error"`
		}
		if err := conn.ReadJSON(&msg); err != nil {
			return nil, fmt.Errorf("ha websocket response: %w", err)
		}
		// 认证后 HA 可能先推送事件；只消费 id=1 的命令结果。
		if msg.ID != 1 || msg.Type != "result" {
			continue
		}
		if msg.Success != nil && *msg.Success {
			return msg.Result, nil
		}
		if msg.Error != nil {
			return nil, fmt.Errorf("ha ws %s: %s", msg.Error.Code, msg.Error.Message)
		}
		return nil, fmt.Errorf("ha websocket command failed")
	}
}

func (c *Rest) websocketURL() (string, error) {
	u, err := url.Parse(c.baseURL)
	if err != nil {
		return "", err
	}
	switch strings.ToLower(u.Scheme) {
	case "https":
		u.Scheme = "wss"
	case "http":
		u.Scheme = "ws"
	case "wss", "ws":
	default:
		return "", fmt.Errorf("unsupported ha url scheme: %s", u.Scheme)
	}
	u.Path = strings.TrimRight(u.Path, "/") + "/api/websocket"
	u.RawQuery = ""
	return u.String(), nil
}
