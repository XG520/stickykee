package store

// 京东金融交易流水导入与积存金持仓汇总的单元测试。
// 全部样例都是脱敏 mock：假订单号、金额为构造值，不含任何真实账户信息。

import (
	"context"
	"path/filepath"
	"strings"
	"testing"
)

func jdTestRepo(t *testing.T) (*FinanceRepo, int64) {
	t.Helper()
	st, err := Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	t.Cleanup(func() { st.Close() })
	res, err := st.DB().Exec(`INSERT INTO instances(name, url) VALUES('test', 'http://127.0.0.1')`)
	if err != nil {
		t.Fatalf("insert instance: %v", err)
	}
	id, _ := res.LastInsertId()
	return NewFinanceRepo(st.DB()), id
}

// jdSample 京东金融流水：业务类型驱动方向（无收/支列），摘要带克重，金额带负号。
const jdSample = `京东金融交易流水
交易时间,业务类型,交易金额,交易摘要,交易状态,交易流水号
2026-01-05 10:00:00,买入积存金,-6000.00,买入积存金 10.0000克,交易成功,MOCK-JD-0001
2026-02-10 10:00:00,买入积存金,-3100.00,买入积存金 5.0000克,交易成功,MOCK-JD-0002
2026-03-15 10:00:00,卖出积存金,7800.00,卖出积存金 12.0000克,交易成功,MOCK-JD-0003
2026-03-20 10:00:00,积存金收益,12.34,持有收益到账,交易成功,MOCK-JD-0004
2026-03-21 10:00:00,买入积存金,-50.00,交易关闭,已关闭,MOCK-JD-0005
2026-03-22 10:00:00,话费充值,-30.00,手机话费充值,交易成功,MOCK-JD-0006
`

func TestFindJDColumns(t *testing.T) {
	recs, err := readBillCSV(jdSample)
	if err != nil {
		t.Fatalf("read csv: %v", err)
	}
	cols, headerAt, ok := findJDColumns(recs, jdSample)
	if !ok {
		t.Fatal("应当识别出京东金融流水表头")
	}
	if headerAt != 1 {
		t.Fatalf("表头行号应为 1，实际 %d", headerAt)
	}
	if cols.hasDir {
		t.Error("该样例没有收/支列，hasDir 应为 false")
	}
	if cols.kind < 0 || cols.bill.time < 0 || cols.bill.amount < 0 || cols.bill.tradeNo < 0 {
		t.Errorf("关键列未定位：%+v", cols)
	}

	// 通用账本（鲨鱼记账）不能被误判成京东
	ledger := "日期,类型,金额,分类,备注\n2026-01-01,支出,12.00,餐饮,午饭"
	lrecs, _ := readBillCSV(ledger)
	if _, _, ok := findJDColumns(lrecs, ledger); ok {
		t.Error("普通账本被误判为京东金融流水")
	}
}

func TestJDDirection(t *testing.T) {
	cases := []struct {
		name, dir, kind, amount string
		hasDir                  bool
		want, wantReason        string
	}{
		{"买入是支出", "", "买入积存金", "-6000.00", false, "expense", ""},
		{"卖出是收入", "", "卖出积存金", "7800.00", false, "income", ""},
		{"收益是收入", "", "积存金收益", "12.34", false, "income", ""},
		{"借为支出", "借", "消费", "100", true, "expense", ""},
		{"贷为收入", "贷", "转账", "100", true, "income", ""},
		{"负号兜底支出", "", "其他业务", "-88.00", false, "expense", ""},
		{"正号兜底收入", "", "其他业务", "+88.00", false, "income", ""},
		{"无法判断时不猜", "未知", "其他业务", "88.00", true, "", "无法"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got, reason := jdDirection(c.dir, c.kind, c.amount, c.hasDir)
			if got != c.want {
				t.Fatalf("方向 = %q，期望 %q（reason=%q）", got, c.want, reason)
			}
			if c.wantReason != "" && !strings.Contains(reason, c.wantReason) {
				t.Fatalf("原因应包含 %q，实际 %q", c.wantReason, reason)
			}
			if c.wantReason == "" && reason != "" {
				t.Fatalf("不应有失败原因，实际 %q", reason)
			}
		})
	}
}

func TestImportJDRows(t *testing.T) {
	repo, inst := jdTestRepo(t)
	ctx := context.Background()

	// 预览：不写库
	pre, err := repo.ImportBill(ctx, inst, FinImportInput{Content: jdSample}, "tester")
	if err != nil {
		t.Fatalf("preview: %v", err)
	}
	if pre.Source != "jd_finance" {
		t.Fatalf("source = %q，期望 jd_finance", pre.Source)
	}
	// 6 行流水：4 条可导入 + 1 条已关闭 + 1 条话费（同样可导入）
	if pre.Total != 6 {
		t.Fatalf("total = %d，期望 6", pre.Total)
	}
	if pre.Skipped != 1 {
		t.Fatalf("skipped = %d，期望 1（交易关闭）", pre.Skipped)
	}
	if pre.Importable != 5 {
		t.Fatalf("importable = %d，期望 5", pre.Importable)
	}
	if pre.Imported != 0 {
		t.Fatalf("预览不应写库，imported = %d", pre.Imported)
	}
	var n int
	if err := repo.db.QueryRow(`SELECT COUNT(*) FROM fin_transactions WHERE instance_id=?`, inst).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if n != 0 {
		t.Fatalf("预览后流水表应为空，实际 %d 条", n)
	}

	// 逐条校验解析结果
	byTrade := map[string]FinImportItem{}
	for _, it := range pre.Items {
		if !it.Skipped {
			byTrade[it.Note] = it
		}
	}
	buy, ok := byTrade["买入积存金 10.0000克"]
	if !ok {
		t.Fatalf("未解析到买入行，实际备注：%v", byTrade)
	}
	if buy.Type != "expense" || buy.Amount != 600000 {
		t.Fatalf("买入行 type=%q amount=%d，期望 expense/600000", buy.Type, buy.Amount)
	}
	if !buy.Gold || buy.GoldGrams != 10 {
		t.Fatalf("买入行克重 = %v（gold=%v），期望 10", buy.GoldGrams, buy.Gold)
	}
	sell := byTrade["卖出积存金 12.0000克"]
	if sell.Type != "income" || sell.Amount != 780000 || sell.GoldGrams != 12 {
		t.Fatalf("卖出行解析错误：%+v", sell)
	}
	div := byTrade["持有收益到账"]
	if div.Type != "income" || div.GoldGrams != 0 {
		t.Fatalf("收益行解析错误：%+v", div)
	}

	// 正式导入
	committed, err := repo.ImportBill(ctx, inst, FinImportInput{Content: jdSample, Commit: true}, "tester")
	if err != nil {
		t.Fatalf("commit: %v", err)
	}
	if committed.Imported != 5 {
		t.Fatalf("imported = %d，期望 5", committed.Imported)
	}

	// 幂等：再次导入全部判重
	again, err := repo.ImportBill(ctx, inst, FinImportInput{Content: jdSample, Commit: true}, "tester")
	if err != nil {
		t.Fatalf("re-commit: %v", err)
	}
	if again.Imported != 0 || again.Duplicates != 5 {
		t.Fatalf("重复导入 imported=%d duplicates=%d，期望 0/5", again.Imported, again.Duplicates)
	}
}

func TestSumGoldHoldingsFIFO(t *testing.T) {
	repo, inst := jdTestRepo(t)
	ctx := context.Background()
	if _, err := repo.ImportBill(ctx, inst, FinImportInput{Content: jdSample, Commit: true}, "tester"); err != nil {
		t.Fatalf("import: %v", err)
	}
	h, err := repo.SumGoldHoldings(ctx, inst)
	if err != nil {
		t.Fatalf("holdings: %v", err)
	}
	if !h.Complete {
		t.Errorf("样例数据完整，complete 应为 true，warnings=%v", h.Warnings)
	}
	// 买 10 + 买 5 − 卖 12 = 3 克
	if h.Grams != 3 {
		t.Errorf("持仓克重 = %v，期望 3", h.Grams)
	}
	if h.BuyGrams != 15 || h.SellGrams != 12 {
		t.Errorf("买入/卖出克重 = %v/%v，期望 15/12", h.BuyGrams, h.SellGrams)
	}
	// 卖出 12 克 FIFO 成本 = 10×600 元 + 2×620 元 = 7240 元，收入 7800 元 → 已实现 560 元
	if h.Realized != 56000 {
		t.Errorf("已实现盈亏 = %d 分，期望 56000", h.Realized)
	}
	// 剩余 3 克全部来自 620 元/克批次
	if h.AvgCost != 62000 {
		t.Errorf("平均成本 = %d 分/克，期望 62000", h.AvgCost)
	}
	// 净投入 = 6000 + 3100 − 7800 − 12.34 = 1287.66 元
	if h.NetInvest != 128766 {
		t.Errorf("净投入 = %d 分，期望 128766", h.NetInvest)
	}
	if h.Dividend != 1234 {
		t.Errorf("收益合计 = %d 分，期望 1234", h.Dividend)
	}
}

func TestSumGoldHoldingsMissingGrams(t *testing.T) {
	repo, inst := jdTestRepo(t)
	ctx := context.Background()
	// 缺份额列，摘要里也没有「x克」：必须标为不完整，不能编出一个克重
	csv := `京东金融交易流水
交易时间,业务类型,交易金额,交易摘要,交易流水号
2026-01-05 10:00:00,买入积存金,-6000.00,买入积存金, MOCK-NG-1
2026-01-06 10:00:00,卖出积存金,1200.00,卖出积存金,MOCK-NG-2
`
	if _, err := repo.ImportBill(ctx, inst, FinImportInput{Content: csv, Commit: true}, "tester"); err != nil {
		t.Fatalf("import: %v", err)
	}
	h, err := repo.SumGoldHoldings(ctx, inst)
	if err != nil {
		t.Fatalf("holdings: %v", err)
	}
	if h.Complete {
		t.Error("缺克重时 complete 必须为 false")
	}
	if h.Grams != 0 || h.AvgCost != 0 || h.Realized != 0 {
		t.Errorf("缺克重时不得输出克重/成本/盈亏，实际 grams=%v avg=%d realized=%d", h.Grams, h.AvgCost, h.Realized)
	}
	if h.MissingGrams != 2 {
		t.Errorf("missing_grams = %d，期望 2", h.MissingGrams)
	}
	if len(h.Warnings) == 0 {
		t.Error("缺克重必须给出 warnings")
	}
	// 资金侧仍然可用
	if h.BuyAmount != 600000 || h.SellAmount != 120000 {
		t.Errorf("金额合计 buy=%d sell=%d，期望 600000/120000", h.BuyAmount, h.SellAmount)
	}
}

// TestImportBillAlipayRegression 确认新增京东分支没有破坏原有的支付宝账单识别。
func TestImportBillAlipayRegression(t *testing.T) {
	repo, inst := jdTestRepo(t)
	ctx := context.Background()
	csv := `支付宝交易记录明细查询
交易时间,交易分类,交易对方,商品说明,收/支,金额(元),收/付款方式,交易状态,交易订单号
2026-01-02 12:00:00,餐饮美食,某餐厅,午餐,支出,35.00,余额,交易成功,MOCK-ALI-1
2026-01-03 09:00:00,转账红包,某好友,红包,收入,88.00,余额,交易成功,MOCK-ALI-2
`
	pre, err := repo.ImportBill(ctx, inst, FinImportInput{Content: csv}, "tester")
	if err != nil {
		t.Fatalf("alipay preview: %v", err)
	}
	if pre.Source != "alipay" {
		t.Fatalf("source = %q，期望 alipay", pre.Source)
	}
	if pre.Importable != 2 {
		t.Fatalf("importable = %d，期望 2", pre.Importable)
	}
	for _, it := range pre.Items {
		if it.Gold || it.GoldGrams != 0 {
			t.Errorf("非京东流水不应带积存金字段：%+v", it)
		}
	}
}
