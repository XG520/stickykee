package handler

// 账单导入 / 积存金持仓两个接口的 HTTP 层测试：
// 走真实的 Handler 方法 + httptest，验证路由签名、JSON 字段名与错误分支，
// 与 store 层的解析逻辑单测互补。

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"

	"stickykee/server/internal/store"
)

func newFinanceTestHandler(t *testing.T) *Finance {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "api.db"))
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	t.Cleanup(func() { st.Close() })
	res, err := st.DB().Exec(`INSERT INTO instances(name, url) VALUES('test', 'http://127.0.0.1')`)
	if err != nil {
		t.Fatalf("insert instance: %v", err)
	}
	id, _ := res.LastInsertId()
	if _, err := st.DB().Exec(`INSERT INTO prefs(key, value) VALUES('active_instance', ?)`, itoa(id)); err != nil {
		t.Fatalf("set active instance: %v", err)
	}
	return NewFinance(store.NewFinanceRepo(st.DB()), store.NewInstanceRepo(st.DB()), nil, nil)
}

func itoa(v int64) string {
	b, _ := json.Marshal(v)
	return string(b)
}

// decodeData 剥掉统一响应信封 {"data":{...}} 再解业务字段。
func decodeData(t *testing.T, body []byte, dst any) {
	t.Helper()
	var env struct {
		Data json.RawMessage `json:"data"`
	}
	if err := json.Unmarshal(body, &env); err != nil {
		t.Fatalf("decode envelope: %v（body=%s）", err, body)
	}
	if err := json.Unmarshal(env.Data, dst); err != nil {
		t.Fatalf("decode data: %v（data=%s）", err, env.Data)
	}
}

const handlerJDSample = `京东金融交易流水
交易时间,业务类型,交易金额,交易摘要,交易状态,交易流水号
2026-01-05 10:00:00,买入积存金,-6000.00,买入积存金 10.0000克,交易成功,MOCK-H-0001
2026-02-10 10:00:00,买入积存金,-3100.00,买入积存金 5.0000克,交易成功,MOCK-H-0002
2026-03-15 10:00:00,卖出积存金,7800.00,卖出积存金 12.0000克,交易成功,MOCK-H-0003
`

func TestImportHandlerJD(t *testing.T) {
	h := newFinanceTestHandler(t)
	body, _ := json.Marshal(store.FinImportInput{Content: handlerJDSample, Commit: true})
	req := httptest.NewRequest(http.MethodPost, "/api/v1/finance/import", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	h.Import(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d，body=%s", rec.Code, rec.Body.String())
	}
	var got store.FinImportResult
	decodeData(t, rec.Body.Bytes(), &got)
	if got.Source != "jd_finance" {
		t.Fatalf("source = %q，期望 jd_finance", got.Source)
	}
	if got.Imported != 3 {
		t.Fatalf("imported = %d，期望 3", got.Imported)
	}
}

func TestImportHandlerEmptyContent(t *testing.T) {
	h := newFinanceTestHandler(t)
	body, _ := json.Marshal(store.FinImportInput{Content: "   "})
	req := httptest.NewRequest(http.MethodPost, "/api/v1/finance/import", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	h.Import(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("空内容应返回 400，实际 %d", rec.Code)
	}
	if !strings.Contains(rec.Body.String(), "请先选择账单文件") {
		t.Fatalf("错误文案不符：%s", rec.Body.String())
	}
}

func TestGoldHoldingsHandler(t *testing.T) {
	h := newFinanceTestHandler(t)

	// 未导入时：200 + 明确提示，不返回伪造的克重。
	req := httptest.NewRequest(http.MethodGet, "/api/v1/finance/gold/holdings", nil)
	rec := httptest.NewRecorder()
	h.GoldHoldings(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d，body=%s", rec.Code, rec.Body.String())
	}
	var empty store.GoldHolding
	decodeData(t, rec.Body.Bytes(), &empty)
	if empty.Grams != 0 || len(empty.Warnings) == 0 {
		t.Fatalf("空数据应给出 0 克 + 提示，实际 %+v", empty)
	}

	// 导入后：克重 3 克，FIFO 已实现 560 元。
	body, _ := json.Marshal(store.FinImportInput{Content: handlerJDSample, Commit: true})
	ireq := httptest.NewRequest(http.MethodPost, "/api/v1/finance/import", bytes.NewReader(body))
	irec := httptest.NewRecorder()
	h.Import(irec, ireq)
	if irec.Code != http.StatusOK {
		t.Fatalf("import status = %d，body=%s", irec.Code, irec.Body.String())
	}

	req2 := httptest.NewRequest(http.MethodGet, "/api/v1/finance/gold/holdings", nil)
	rec2 := httptest.NewRecorder()
	h.GoldHoldings(rec2, req2)
	if rec2.Code != http.StatusOK {
		t.Fatalf("holdings status = %d，body=%s", rec2.Code, rec2.Body.String())
	}
	var got store.GoldHolding
	decodeData(t, rec2.Body.Bytes(), &got)
	if got.Grams != 3 {
		t.Errorf("grams = %v，期望 3", got.Grams)
	}
	if got.Realized != 56000 {
		t.Errorf("realized = %d，期望 56000", got.Realized)
	}
	if !got.Complete {
		t.Errorf("完整数据 complete 应为 true，warnings=%v", got.Warnings)
	}
}

