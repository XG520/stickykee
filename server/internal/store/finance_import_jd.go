package store

// 京东金融「交易流水」导入。
//
// 京东金融官方导出的流水（我的 → 账单 → 开具交易流水）表头与支付宝 / 微信不同：
//   · 多数版本没有「收/支」列，方向藏在「交易类型 / 业务类型」里（买入、卖出、赎回、收益…），
//     或者直接体现为金额正负号；
//   · 金额可能带负号（-1234.00），不能直接复用按「正数」校验的解析器；
//   · 黄金积存金流水额外带克重（份额），是持仓与收益计算的基础。
//
// 因此这里单独做一套列识别与方向推断，避免走通用账本分支时
// 把「买入积存金」这类流水判成「不计收支」直接丢掉。
// 全部按用户官方导出的 CSV 解析，不涉及任何登录态、凭据或私有接口。

import (
	"context"
	"math"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// jdColumns 京东流水列映射；bill 复用官方账单那套列位，便于共用备注 / 分类 / 去重逻辑。
type jdColumns struct {
	bill   billColumns
	hasDir bool // 是否存在收/支类列；没有则只能靠交易类型 / 金额符号推断
	kind   int  // 交易类型 / 业务类型
	shares int  // 份额 / 克重
}

// looksLikeJDHeaders 判断这行表头是不是京东金融流水。
// 命中任一项即可：内容或表头出现「京东」、表头出现京东金融特有列名。
// 只靠「交易时间 + 金额」不判定，避免把鲨鱼记账等通用账本误吞进来。
func looksLikeJDHeaders(headers []string, content string) bool {
	if strings.Contains(content, "京东") {
		return true
	}
	for _, h := range headers {
		switch {
		case h == "业务类型", h == "资金方向", h == "借贷标志", h == "借贷方向", h == "交易流水号":
			return true
		case strings.Contains(h, "京东"):
			return true
		}
	}
	return false
}

// findJDColumns 在前 60 行里定位京东流水表头。
func findJDColumns(records [][]string, content string) (jdColumns, int, bool) {
	for i, rec := range records {
		if i > 60 {
			break
		}
		headers := make([]string, len(rec))
		for j, h := range rec {
			headers[j] = strings.Trim(strings.TrimSpace(h), "`\"")
		}
		if !looksLikeJDHeaders(headers, content) {
			continue
		}
		timeCol := pickCol(headers, "交易时间", "交易日期", "发生时间", "记账日期", "时间", "日期")
		amountCol := pickCol(headers, "交易金额", "发生金额", "变动金额", "金额(元)", "金额（元）", "金额")
		if timeCol < 0 || amountCol < 0 {
			continue
		}
		cols := jdColumns{bill: billColumns{-1, -1, -1, -1, -1, -1, -1, -1, -1, -1}, kind: -1, shares: -1}
		cols.bill.time = timeCol
		cols.bill.amount = amountCol
		cols.bill.dir = pickCol(headers, "收/支", "收支", "资金方向", "借贷标志", "借贷方向", "收支方向")
		cols.hasDir = cols.bill.dir >= 0
		cols.bill.counterparty = pickCol(headers, "交易对方", "对方", "商户名称", "商户")
		cols.bill.product = pickCol(headers, "商品说明", "商品名称", "交易摘要", "摘要", "交易说明", "交易内容", "备注")
		cols.bill.status = pickCol(headers, "交易状态", "当前状态", "状态")
		cols.bill.tradeNo = pickCol(headers, "交易订单号", "交易流水号", "流水号", "订单号", "交易单号", "交易号")
		cols.bill.merchantNo = pickCol(headers, "商家订单号", "商户订单号", "商户单号")
		cols.bill.kind = pickCol(headers, "业务类型", "交易类型", "交易分类", "业务名称")
		cols.kind = cols.bill.kind
		cols.bill.method = pickCol(headers, "收/付款方式", "支付方式", "付款方式", "资金来源")
		cols.shares = pickCol(headers, "份额", "克重", "克数", "持有份额", "成交份额", "成交数量")
		// 方向线索一个都没有就没法定收支，宁可交给别的分支也不要瞎猜。
		if !cols.hasDir && cols.kind < 0 && cols.bill.product < 0 {
			continue
		}
		return cols, i, true
	}
	return jdColumns{}, 0, false
}

// 账本口径：买入积存金 = 现金流出（支出），卖出 / 赎回 = 现金流入（收入），
// 所以「买入、申购、定投」必须归到 expense，不能因为字面积极就往收入塞。
var jdIncomeWords = []string{"卖出", "赎回", "收益", "分红", "利息", "转入", "退款", "返现", "入账", "收款", "工资", "红包", "补贴", "奖励"}
var jdExpenseWords = []string{"买入", "申购", "定投", "转出", "消费", "还款", "手续费", "服务费", "扣款", "支出", "付款", "购买", "缴费", "充值"}

// jdDirection 推断收支方向，返回类型与失败原因。
// 优先级：收/支列 → 借贷标志 → 交易类型关键词 → 金额正负号。
// 全部落空时返回空类型，由调用方标为跳过并给出原因，绝不默认成支出。
func jdDirection(dirRaw, kindRaw, amountRaw string, hasDir bool) (string, string) {
	if typ := billDirection(dirRaw); typ != "" {
		return typ, ""
	}
	switch strings.ToLower(strings.TrimSpace(dirRaw)) {
	case "借", "借方", "d", "dr":
		return "expense", ""
	case "贷", "贷方", "c", "cr":
		return "income", ""
	}
	text := kindRaw
	if text != "" {
		for _, w := range jdIncomeWords {
			if strings.Contains(text, w) {
				return "income", ""
			}
		}
		for _, w := range jdExpenseWords {
			if strings.Contains(text, w) {
				return "expense", ""
			}
		}
	}
	amt := strings.TrimSpace(amountRaw)
	if strings.HasPrefix(amt, "-") || strings.HasPrefix(amt, "−") {
		return "expense", ""
	}
	if strings.HasPrefix(amt, "+") {
		return "income", ""
	}
	if hasDir {
		return "", "收支方向无法识别：" + strings.TrimSpace(dirRaw+" "+kindRaw)
	}
	return "", "无法判断收支方向（无收/支列，交易类型未命中已知关键词）"
}

// parseJDAmount 京东流水金额，允许负号与前置正号，取绝对值后转分。
func parseJDAmount(raw string) int64 {
	v := strings.Trim(strings.TrimSpace(raw), "`\"")
	v = strings.NewReplacer("¥", "", "￥", "", "元", "", ",", "", "，", "", " ", "", "+", "").Replace(v)
	v = strings.TrimPrefix(v, "-")
	v = strings.TrimPrefix(v, "−")
	if v == "" {
		return 0
	}
	f, err := strconv.ParseFloat(v, 64)
	if err != nil || f <= 0 {
		return 0
	}
	cents := int64(math.Round(f * 100))
	// 明显脏数据（超过 10 亿元）直接丢弃，避免污染账户余额。
	if cents > 100000000000 {
		return 0
	}
	return cents
}

// jdStatusSkipped 未成交的流水跳过；「已退款 / 退款成功」是真实资金变动，必须保留。
func jdStatusSkipped(v string) bool {
	s := strings.TrimSpace(v)
	if s == "" {
		return false
	}
	return containsAny(s, "失败", "撤销", "关闭", "取消", "未支付", "处理中")
}

// 单位「克」是非 ASCII 字符，不能跟 \b（ASCII 词边界），否则永远匹配不上。
var reGoldGrams = regexp.MustCompile(`([0-9]+(?:\.[0-9]{1,6})?)\s*克`)
var reGoldGramsLatin = regexp.MustCompile(`([0-9]+(?:\.[0-9]{1,6})?)\s*[gG]\b`)

func roundGrams(f float64) float64 {
	return math.Round(f*1e6) / 1e6
}

// parseGoldGrams 取积存金克重：优先份额列，其次从摘要文本里找「1.2345克」。
// 取不到就返回 0，由汇总逻辑明确标记为「缺克重」，不做任何估算。
func parseGoldGrams(cell, text string) float64 {
	if v := strings.Trim(strings.TrimSpace(cell), "`\""); v != "" {
		v = strings.NewReplacer("克", "", ",", "", "，", "", " ", "").Replace(v)
		if f, err := strconv.ParseFloat(v, 64); err == nil && f > 0 && f < 1e9 {
			return roundGrams(f)
		}
	}
	if m := reGoldGrams.FindStringSubmatch(text); m != nil {
		if f, err := strconv.ParseFloat(m[1], 64); err == nil && f > 0 && f < 1e9 {
			return roundGrams(f)
		}
	}
	if m := reGoldGramsLatin.FindStringSubmatch(text); m != nil {
		if f, err := strconv.ParseFloat(m[1], 64); err == nil && f > 0 && f < 1e9 {
			return roundGrams(f)
		}
	}
	return 0
}

// isGoldTx 是否黄金积存金相关流水。
func isGoldTx(text string) bool {
	if containsAny(text, "积存金", "积存", "黄金", "金条") {
		return true
	}
	return strings.Contains(strings.ToLower(text), "gold")
}

// jdGoldAction 区分积存金的资金动作：buy 买入 / sell 卖出赎回 / dividend 收益分红。
// 收益分红没有克重，不能和买卖混在一起算成本，否则会白白拉高「缺克重」告警。
func jdGoldAction(text string) string {
	switch {
	case containsAny(text, "买入", "申购", "定投", "购买"):
		return "buy"
	case containsAny(text, "卖出", "赎回"):
		return "sell"
	case containsAny(text, "收益", "分红", "利息", "派息"):
		return "dividend"
	}
	return ""
}

// jdTags 把「来源 + 是否积存金 + 资金动作 + 克重」落到 tags，
// 供持仓汇总直接取用，不必回头猜备注文本。
func jdTags(gold bool, action string, grams float64) string {
	parts := []string{"jd"}
	if gold {
		parts = append(parts, "gold")
		if action != "" {
			parts = append(parts, "act="+action)
		}
		if grams > 0 {
			parts = append(parts, "grams="+strconv.FormatFloat(grams, 'f', 6, 64))
		}
	}
	return strings.Join(parts, ";")
}

// importJDRows 导入京东金融流水行。写库字段与支付宝 / 微信分支一致，额外写入 tags。
func (r *FinanceRepo) importJDRows(ctx context.Context, ex finImportExecer, instanceID, accountID int64,
	records [][]string, cols jdColumns, headerAt int, out *FinImportResult, commit bool, user string) error {
	for i := headerAt + 1; i < len(records); i++ {
		rec := records[i]
		if len(rec) == 0 {
			continue
		}
		timeCell := billCell(rec, cols.bill.time)
		if !looksLikeBillTime(timeCell) {
			continue
		}
		out.Total++
		kindRaw := billCell(rec, cols.kind)
		item := FinImportItem{Line: i + 1, Source: out.Source, OccurredAt: normOccurred(timeCell)}
		item.Counterparty = billCell(rec, cols.bill.counterparty)
		item.Note = buildBillNote(rec, cols.bill, item.Counterparty)
		if item.Note == "" {
			item.Note = kindRaw
		}

		typ, reason := jdDirection(billCell(rec, cols.bill.dir), kindRaw, billCell(rec, cols.bill.amount), cols.hasDir)
		item.Type = typ
		if typ == "" {
			item.Skipped, item.Reason = true, reason
			out.Skipped++
			out.appendItem(item, commit)
			continue
		}
		item.Amount = parseJDAmount(billCell(rec, cols.bill.amount))
		if item.Amount <= 0 {
			item.Skipped, item.Reason = true, "金额无法解析"
			out.Skipped++
			out.appendItem(item, commit)
			continue
		}
		if status := billCell(rec, cols.bill.status); jdStatusSkipped(status) {
			item.Skipped, item.Reason = true, "交易状态："+status
			out.Skipped++
			out.appendItem(item, commit)
			continue
		}

		gold := isGoldTx(kindRaw + " " + item.Note + " " + item.Counterparty)
		grams := 0.0
		action := ""
		if gold {
			action = jdGoldAction(kindRaw + " " + item.Note)
			grams = parseGoldGrams(billCell(rec, cols.shares), kindRaw+" "+item.Note)
			item.Gold, item.GoldGrams = true, grams
		}

		catName := importCategoryName(item.Type, billCategoryText(rec, cols.bill, item.Counterparty)+" "+kindRaw)
		item.CategoryID = categoryIDByName(ctx, ex, instanceID, item.Type, catName)
		item.CategoryName = catName
		tags := jdTags(gold, action, grams)
		item.Tags = tags

		refID := billRefID(out.Source, rec, cols.bill, item)
		if txRefExists(ctx, ex, instanceID, "import", refID) {
			item.Duplicate = true
			out.Duplicates++
			out.appendItem(item, commit)
			continue
		}
		if !commit {
			out.Importable++
			out.appendItem(item, false)
			continue
		}
		res, err := ex.ExecContext(ctx,
			`INSERT OR IGNORE INTO fin_transactions(instance_id, type, amount, account_id, category_id,
				currency, note, tags, source, ref_type, ref_id, occurred_at, created_by)
			 VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)`,
			instanceID, item.Type, item.Amount, accountID, item.CategoryID, "CNY", item.Note, tags,
			"import", "import", refID, item.OccurredAt, user)
		if err != nil {
			out.Errors = append(out.Errors, "第"+strconv.Itoa(i+1)+"行："+err.Error())
			out.Skipped++
			continue
		}
		if n, _ := res.RowsAffected(); n == 0 {
			item.Duplicate = true
			out.Duplicates++
		} else {
			out.Imported++
			out.Importable++
		}
		out.appendItem(item, true)
	}
	return nil
}

// ── 积存金持仓汇总 ────────────────────────────────────────────────

// GoldHolding 积存金持仓汇总（FIFO 成本法）。
type GoldHolding struct {
	Source       string   `json:"source"`
	Complete     bool     `json:"complete"`
	Grams        float64  `json:"grams"`
	BuyGrams     float64  `json:"buy_grams"`
	SellGrams    float64  `json:"sell_grams"`
	BuyAmount    int64    `json:"buy_amount"`
	SellAmount   int64    `json:"sell_amount"`
	Dividend     int64    `json:"dividend"`
	NetInvest    int64    `json:"net_invest"`
	AvgCost      int64    `json:"avg_cost_per_gram"`
	Realized     int64    `json:"realized"`
	BuyCount     int      `json:"buy_count"`
	SellCount    int      `json:"sell_count"`
	MissingGrams int      `json:"missing_grams"`
	AsOf         string   `json:"as_of"`
	Warnings     []string `json:"warnings"`
}

type goldBatch struct {
	grams float64
	unit  float64 // 分/克
}

// SumGoldHoldings 从已导入的京东积存金流水汇总持仓：当前克重、净投入、平均成本、FIFO 已实现盈亏。
// 口径与账本一致：支出=买入，收入=卖出/赎回，收益分红单列不进成本。
// 缺克重的买卖流水不参与克重与成本计算，只累计到 MissingGrams 并在 Warnings 说明，
// 保证「宁可标不完整，也不编一个看起来合理的数字」。
func (r *FinanceRepo) SumGoldHoldings(ctx context.Context, instanceID int64) (GoldHolding, error) {
	out := GoldHolding{Source: "jd_gold_fifo", Complete: true, AsOf: time.Now().Format("2006-01-02 15:04"), Warnings: []string{}}
	rows, err := r.db.QueryContext(ctx,
		`SELECT type, amount, tags, note, occurred_at FROM fin_transactions
		 WHERE instance_id=? AND deleted_at='' AND tags LIKE '%gold%'
		 ORDER BY occurred_at ASC, id ASC`, instanceID)
	if err != nil {
		return out, err
	}
	defer rows.Close()

	queue := make([]goldBatch, 0, 32)
	for rows.Next() {
		var typ, tags, note, occurred string
		var amount int64
		if err := rows.Scan(&typ, &amount, &tags, &note, &occurred); err != nil {
			return out, err
		}
		action := tagsGoldAction(tags)
		if action == "" {
			// 老数据 / 摘要没写动作时按收支兜底：支出当买入，收入当卖出。
			if typ == "expense" {
				action = "buy"
			} else if typ == "income" {
				action = "sell"
			}
		}
		if action == "dividend" {
			out.Dividend += amount
			continue
		}
		_, grams := tagsGoldGrams(tags)
		if grams <= 0 {
			// 缺克重：资金侧照样记账（金额是真实的），但绝不估算克重与成本。
			if action == "buy" {
				out.BuyCount++
				out.BuyAmount += amount
			} else if action == "sell" {
				out.SellCount++
				out.SellAmount += amount
			}
			out.MissingGrams++
			out.Complete = false
			continue
		}
		if action == "buy" || action == "" && typ == "expense" {
			out.BuyCount++
			out.BuyGrams += grams
			out.BuyAmount += amount
			queue = append(queue, goldBatch{grams: grams, unit: float64(amount) / grams})
			continue
		}
		if action != "sell" {
			// 动作未知（既不是买卖也不是分红）：只记资金，不动持仓。
			out.Warnings = append(out.Warnings, "未识别的积存金动作（"+occurred+"），已跳过持仓计算")
			continue
		}
		out.SellCount++
		out.SellGrams += grams
		out.SellAmount += amount
		remain, cost := grams, 0.0
		for remain > 1e-9 && len(queue) > 0 {
			b := &queue[0]
			take := math.Min(remain, b.grams)
			cost += take * b.unit
			b.grams -= take
			remain -= take
			if b.grams <= 1e-9 {
				queue = queue[1:]
			}
		}
		out.Realized += amount - int64(math.Round(cost))
		if remain > 1e-9 {
			out.Complete = false
			out.Warnings = append(out.Warnings,
				"卖出克重超过当时持有克重（"+occurred+" 超出 "+strconv.FormatFloat(roundGrams(remain), 'f', 4, 64)+" 克），已实现盈亏仅供参考")
		}
	}
	if err := rows.Err(); err != nil {
		return out, err
	}

	heldCost := 0.0
	for _, b := range queue {
		out.Grams += b.grams
		heldCost += b.grams * b.unit
	}
	out.Grams = roundGrams(out.Grams)
	out.BuyGrams = roundGrams(out.BuyGrams)
	out.SellGrams = roundGrams(out.SellGrams)
	out.NetInvest = out.BuyAmount - out.SellAmount - out.Dividend
	if out.Grams > 1e-9 {
		out.AvgCost = int64(math.Round(heldCost / out.Grams))
	}
	if out.MissingGrams > 0 {
		out.Warnings = append(out.Warnings,
			strconv.Itoa(out.MissingGrams)+" 条积存金买卖流水缺少克重（导出文件未带份额列，摘要里也没有「x.xxxx克」），已排除在持仓与成本计算之外")
	}
	if out.BuyCount == 0 && out.SellCount == 0 && out.Dividend == 0 {
		out.Warnings = append(out.Warnings, "没有积存金流水：请先导入京东金融交易流水 CSV")
	}
	return out, nil
}

// tagsGoldAction 解析 tags 里的资金动作。
func tagsGoldAction(tags string) string {
	for _, p := range strings.Split(tags, ";") {
		if strings.HasPrefix(p, "act=") {
			return strings.TrimPrefix(p, "act=")
		}
	}
	return ""
}

// tagsGoldGrams 解析 tags 里的 gold 标记与克重。
func tagsGoldGrams(tags string) (bool, float64) {
	if !containsAny(tags, "gold") {
		return false, 0
	}
	for _, p := range strings.Split(tags, ";") {
		if strings.HasPrefix(p, "grams=") {
			if f, err := strconv.ParseFloat(strings.TrimPrefix(p, "grams="), 64); err == nil && f > 0 {
				return true, f
			}
		}
	}
	return true, 0
}
