package handler

import (
	"encoding/json"
	"net/http"

	"stickykee/server/internal/diag"
)

// meta 放置响应元信息。
type meta struct {
	ActiveInstance int64 `json:"active_instance,omitempty"`
}

// envelope 统一响应包装。
type envelope struct {
	Data  any      `json:"data,omitempty"`
	Meta  *meta    `json:"meta,omitempty"`
	Error *errBody `json:"error,omitempty"`
}

type errBody struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

// WriteJSON 写标准响应。
func WriteJSON(w http.ResponseWriter, status int, data any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(envelope{Data: data})
}

// WriteMeta 带回 active 实例信息的响应。
func WriteMeta(w http.ResponseWriter, status int, data any, activeID int64) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(envelope{Data: data, Meta: &meta{ActiveInstance: activeID}})
}

// WriteErr 写错误响应。
// 消息统一过一遍凭据脱敏：错误文案有时会拼接上游返回或外部输入，
// 若其中夹带 key/token/cookie，也不能原样回给客户端。
func WriteErr(w http.ResponseWriter, status int, code, message string) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(envelope{Error: &errBody{Code: code, Message: diag.SanitizeCredentials(message)}})
}

// maxDecodeBodyBytes 单个 JSON 请求体上限。远高于现有业务最大载荷
// （账单 CSV 导入 16MB、图片识别 base64 约 10MB），只用于阻断超大请求占满内存。
const maxDecodeBodyBytes = 32 << 20

// DecodeBody 解析请求体（带大小上限）。
func DecodeBody(r *http.Request, dst any) error {
	defer r.Body.Close()
	return json.NewDecoder(http.MaxBytesReader(nil, r.Body, maxDecodeBodyBytes)).Decode(dst)
}
