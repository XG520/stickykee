package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"sort"
	"strconv"
	"strings"
	"time"
)

// ── 记账数据模型 ──────────────────────────────────────────────────

// FinAccount 资金账户；余额不落库，由流水实时计算。
type FinAccount struct {
	ID             int64  `json:"id"`
	Name           string `json:"name"`
	Kind           string `json:"kind"`
	Currency       string `json:"currency"`
	OpeningBalance int64  `json:"opening_balance"`
	Icon           string `json:"icon"`
	Sort           int    `json:"sort"`
	Archived       bool   `json:"archived"`
	Balance        int64  `json:"balance"`
}

// FinCategory 收支分类；一级分类带 children。
// 统一分类体系：同一份分类同时服务记账、库存、计划三个模块，
// 通过 ModuleXxx 开关控制其在各模块中的可见性。
type FinCategory struct {
	ID              int64         `json:"id"`
	Name            string        `json:"name"`
	Type            string        `json:"type"`
	ParentID        int64         `json:"parent_id"`
	Icon            string        `json:"icon"`
	Sort            int           `json:"sort"`
	MonthlyBudget   int64         `json:"monthly_budget"`
	ModuleFinance   bool          `json:"module_finance"`
	ModuleInventory bool          `json:"module_inventory"`
	ModulePlan      bool          `json:"module_plan"`
	Usage           int           `json:"usage"`
	Children        []FinCategory `json:"children,omitempty"`
}

// FinTransaction 交易流水（金额单位为分）。
type FinTransaction struct {
	ID             int64   `json:"id"`
	Type           string  `json:"type"`
	Amount         int64   `json:"amount"`
	AccountID      int64   `json:"account_id"`
	AccountName    string  `json:"account_name"`
	ToAccountID    int64   `json:"to_account_id"`
	ToAccountName  string  `json:"to_account_name"`
	CategoryID     int64   `json:"category_id"`
	CategoryName   string  `json:"category_name"`
	CategoryParent string  `json:"category_parent"`
	Currency       string  `json:"currency"`
	OrigAmount     int64   `json:"orig_amount"`
	FxRate         float64 `json:"fx_rate"`
	Note           string  `json:"note"`
	Tags           string  `json:"tags"`
	Source         string  `json:"source"`
	PayMethod      string  `json:"pay_method"`
	RefType        string  `json:"ref_type"`
	RefID          int64   `json:"ref_id"`
	OccurredAt     string  `json:"occurred_at"`
	CreatedBy      string  `json:"created_by"`
	CreatedAt      string  `json:"created_at"`
	UpdatedAt      string  `json:"updated_at"`
}

// FinAccountInput 账户新建/编辑入参。
type FinAccountInput struct {
	Name           string `json:"name"`
	Kind           string `json:"kind"`
	Currency       string `json:"currency"`
	OpeningBalance int64  `json:"opening_balance"`
	Icon           string `json:"icon"`
	Sort           int    `json:"sort"`
}

// FinCategoryInput 分类新建/编辑入参。
// 模块开关使用指针：新建时缺省为「记账/计划可见、库存不可见」；编辑时缺省保留原值。
type FinCategoryInput struct {
	Name            string `json:"name"`
	Type            string `json:"type"`
	ParentID        int64  `json:"parent_id"`
	Icon            string `json:"icon"`
	Sort            int    `json:"sort"`
	MonthlyBudget   int64  `json:"monthly_budget"`
	ModuleFinance   *bool  `json:"module_finance"`
	ModuleInventory *bool  `json:"module_inventory"`
	ModulePlan      *bool  `json:"module_plan"`
}

// FinTransactionInput 记账/改账入参。
type FinTransactionInput struct {
	Type        string  `json:"type"`
	Amount      int64   `json:"amount"`
	AccountID   int64   `json:"account_id"`
	ToAccountID int64   `json:"to_account_id"`
	CategoryID  int64   `json:"category_id"`
	Currency    string  `json:"currency"`
	OrigAmount  int64   `json:"orig_amount"`
	FxRate      float64 `json:"fx_rate"`
	Note        string  `json:"note"`
	Tags        string  `json:"tags"`
	PayMethod   string  `json:"pay_method"`
	OccurredAt  string  `json:"occurred_at"`
}

// FinTransactionFilter 流水筛选条件。
type FinTransactionFilter struct {
	Month      string
	Day        string
	Type       string
	AccountID  int64
	CategoryID int64
	Query      string
	Tag        string
	RefType    string
	RefID      int64
	Page       int
	PageSize   int
}

// FinTransactionPage 分页流水。
type FinTransactionPage struct {
	Items    []FinTransaction `json:"items"`
	Total    int              `json:"total"`
	Page     int              `json:"page"`
	PageSize int              `json:"page_size"`
}

// FinCategoryStat 分类支出占比。
type FinCategoryStat struct {
	CategoryID int64   `json:"category_id"`
	Name       string  `json:"name"`
	Amount     int64   `json:"amount"`
	Percent    float64 `json:"percent"`
}

// FinDayStat 某天的收支合计（用于收支日历）。
type FinDayStat struct {
	Day     string `json:"day"`
	Expense int64  `json:"expense"`
	Income  int64  `json:"income"`
}

// FinBudgetProgress 分类预算进度。
type FinBudgetProgress struct {
	CategoryID int64  `json:"category_id"`
	Name       string `json:"name"`
	Budget     int64  `json:"budget"`
	Spent      int64  `json:"spent"`
	Left       int64  `json:"left"`
	Pct        int    `json:"pct"`
}

// FinBudget 月度预算（category_id=0 为总预算）。
type FinBudget struct {
	ID         int64  `json:"id"`
	Month      string `json:"month"`
	CategoryID int64  `json:"category_id"`
	Amount     int64  `json:"amount"`
}

// FinBudgetInput 预算设置入参。
type FinBudgetInput struct {
	CategoryID int64 `json:"category_id"`
	Amount     int64 `json:"amount"`
}

// FinTrendPoint 月度收支趋势点。
type FinTrendPoint struct {
	Month   string `json:"month"`
	Expense int64  `json:"expense"`
	Income  int64  `json:"income"`
}

// FinNoteSuggestion 历史备注推荐项：count 为使用次数，last_used_at 为最近一次记账时间。
type FinNoteSuggestion struct {
	Note       string `json:"note"`
	Count      int    `json:"count"`
	LastUsedAt string `json:"last_used_at"`
}

// FinRecurring 周期账单。
type FinRecurring struct {
	ID           int64  `json:"id"`
	Name         string `json:"name"`
	Type         string `json:"type"`
	Amount       int64  `json:"amount"`
	AccountID    int64  `json:"account_id"`
	AccountName  string `json:"account_name"`
	CategoryID   int64  `json:"category_id"`
	CategoryName string `json:"category_name"`
	DayOfMonth   int    `json:"day_of_month"`
	Enabled      bool   `json:"enabled"`
	LastRunMonth string `json:"last_run_month"`
}

// FinRecurringInput 周期账单入参。
type FinRecurringInput struct {
	Name       string `json:"name"`
	Type       string `json:"type"`
	Amount     int64  `json:"amount"`
	AccountID  int64  `json:"account_id"`
	CategoryID int64  `json:"category_id"`
	DayOfMonth int    `json:"day_of_month"`
	Enabled    bool   `json:"enabled"`
}

// FinStats 本月概览。
type FinStats struct {
	Month         string              `json:"month"`
	Expense       int64               `json:"expense"`
	Income        int64               `json:"income"`
	Balance       int64               `json:"balance"`
	BudgetTotal   int64               `json:"budget_total"`
	BudgetLeft    int64               `json:"budget_left"`
	BudgetPct     int                 `json:"budget_pct"`
	BudgetOverall bool                `json:"budget_overall"`
	ByCategory    []FinCategoryStat   `json:"by_category"`
	ByDay         []FinDayStat        `json:"by_day"`
	ByAccount     []FinAccount        `json:"by_account"`
	Budgets       []FinBudgetProgress `json:"budgets"`
}

// FinanceRepo 提供记账相关持久化访问。
type FinanceRepo struct{ db *sql.DB }

// NewFinanceRepo 构造仓储。
func NewFinanceRepo(db *sql.DB) *FinanceRepo { return &FinanceRepo{db: db} }

// ── 默认数据 ──────────────────────────────────────────────────────

type seedCategory struct {
	name, icon string
}

var seedExpenseCategories = []seedCategory{
	{"餐饮", "restaurant"},
	{"食品", "local_grocery_store"},
	{"交通", "directions_bus"},
	{"购物", "shopping_bag"},
	{"日用", "home"},
	{"居住", "apartment"},
	{"通讯", "phone_iphone"},
	{"娱乐", "sports_esports"},
	{"旅游", "flight"},
	{"医疗", "medical_services"},
	{"教育", "school"},
	{"运动", "fitness_center"},
	{"宠物", "pets"},
	{"人情", "redeem"},
	{"其他支出", "more_horiz"},
}

var seedIncomeCategories = []seedCategory{
	{"工资", "payments"},
	{"奖金", "emoji_events"},
	{"理财", "trending_up"},
	{"兼职", "work"},
	{"红包", "card_giftcard"},
	{"其他收入", "more_horiz"},
}

// ensureDefaults 第一次使用账本时补齐默认账户与分类。
// 分类采用「幂等补齐」：即使实例里已有自定义分类，也会把缺失的默认分类自动生成，
// 保证记账弹窗首次打开就能直接选择餐饮、交通、购物等（参考主流记账软件）。
// 用 prefs 标记只补一次，用户后续主动删除的默认分类不会被反复塞回。
func (r *FinanceRepo) ensureDefaults(ctx context.Context, instanceID int64) error {
	// 没有任何账户时自动创建「现金」；单条语句保证并发加载不会重复创建
	if _, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_accounts(instance_id, name, kind, icon, sort)
		 SELECT ?,?,?,?,? WHERE NOT EXISTS (SELECT 1 FROM fin_accounts WHERE instance_id=?)`,
		instanceID, "现金", "cash", "payments", 0, instanceID); err != nil {
		return err
	}

	flagKey := fmt.Sprintf("fin_cat_seed_v2_%d", instanceID)
	var flag string
	err := r.db.QueryRowContext(ctx, `SELECT value FROM prefs WHERE key=?`, flagKey).Scan(&flag)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	if flag != "" {
		return nil
	}
	for i, c := range seedExpenseCategories {
		if err := r.insertMissingCategory(ctx, instanceID, "expense", c, i); err != nil {
			return err
		}
	}
	for i, c := range seedIncomeCategories {
		if err := r.insertMissingCategory(ctx, instanceID, "income", c, i); err != nil {
			return err
		}
	}
	_, err = r.db.ExecContext(ctx,
		`INSERT INTO prefs(key, value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value`,
		flagKey, "1")
	return err
}

// insertMissingCategory 仅在该名称的顶层分类不存在时插入。
// 语句级 NOT EXISTS 让并发加载账户/分类时也不会生成重复分类。
func (r *FinanceRepo) insertMissingCategory(ctx context.Context, instanceID int64, typ string, c seedCategory, sort int) error {
	// 记账/计划默认可见；库存仅实物相关支出默认可见，避免旅游、餐饮等非实物分类混入库存。
	inventory := 0
	if typ == "expense" && inventoryPhysicalExpenseNames[c.name] {
		inventory = 1
	}
	_, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_categories(instance_id, name, type, icon, sort,
			module_finance, module_inventory, module_plan)
		 SELECT ?,?,?,?,?,?,?,? WHERE NOT EXISTS (
		   SELECT 1 FROM fin_categories
		   WHERE instance_id=? AND type=? AND name=? AND parent_id=0
		 )`,
		instanceID, c.name, typ, c.icon, sort, 1, inventory, 1,
		instanceID, typ, c.name)
	return err
}

// ── 账户 ──────────────────────────────────────────────────────────

const finAccountSelect = `SELECT a.id, a.name, a.kind, a.currency, a.opening_balance, a.icon, a.sort, a.archived,
	a.opening_balance
	+ COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
		WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='income' AND t.account_id=a.id),0)
	- COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
		WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='expense' AND t.account_id=a.id),0)
	- COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
		WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='transfer' AND t.account_id=a.id),0)
	+ COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
		WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='transfer' AND t.to_account_id=a.id),0)
	FROM fin_accounts a`

// finAccountListSelect 列表专用：先按账户聚合一次流水再 JOIN，避免每个账户重复 4 次全量相关子查询。
const finAccountListSelect = `SELECT a.id, a.name, a.kind, a.currency, a.opening_balance, a.icon, a.sort, a.archived,
	a.opening_balance + COALESCE(d.delta,0)
	FROM fin_accounts a
	LEFT JOIN (
		SELECT acc AS account_id, SUM(delta) AS delta FROM (
			SELECT account_id AS acc,
				CASE type WHEN 'income' THEN amount WHEN 'expense' THEN -amount ELSE -amount END AS delta
			FROM fin_transactions
			WHERE instance_id=? AND deleted_at='' AND type IN ('income','expense','transfer')
			UNION ALL
			SELECT to_account_id AS acc, amount
			FROM fin_transactions
			WHERE instance_id=? AND deleted_at='' AND type='transfer' AND to_account_id>0
		) GROUP BY acc
	) d ON d.account_id=a.id`

func scanFinAccount(row interface{ Scan(...any) error }) (FinAccount, error) {
	var a FinAccount
	var archived int
	err := row.Scan(&a.ID, &a.Name, &a.Kind, &a.Currency, &a.OpeningBalance,
		&a.Icon, &a.Sort, &archived, &a.Balance)
	a.Archived = archived != 0
	return a, err
}

// ListAccounts 列出账户（含实时余额）。
func (r *FinanceRepo) ListAccounts(ctx context.Context, instanceID int64, includeArchived bool) ([]FinAccount, error) {
	if err := r.ensureDefaults(ctx, instanceID); err != nil {
		return nil, err
	}
	q := finAccountListSelect + ` WHERE a.instance_id=?`
	if !includeArchived {
		q += ` AND a.archived=0`
	}
	q += ` ORDER BY a.archived, a.sort, a.id`
	rows, err := r.db.QueryContext(ctx, q, instanceID, instanceID, instanceID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FinAccount{}
	for rows.Next() {
		a, err := scanFinAccount(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (r *FinanceRepo) getAccount(ctx context.Context, instanceID, id int64) (FinAccount, error) {
	row := r.db.QueryRowContext(ctx, finAccountSelect+` WHERE a.instance_id=? AND a.id=?`, instanceID, id)
	a, err := scanFinAccount(row)
	if errors.Is(err, sql.ErrNoRows) {
		return FinAccount{}, ErrNotFound
	}
	return a, err
}

// CreateAccount 新增账户。
func (r *FinanceRepo) CreateAccount(ctx context.Context, instanceID int64, in FinAccountInput) (FinAccount, error) {
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		return FinAccount{}, errors.New("账户名称不能为空")
	}
	if in.Kind == "" {
		in.Kind = "cash"
	}
	if in.Currency == "" {
		in.Currency = "CNY"
	}
	res, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_accounts(instance_id, name, kind, currency, opening_balance, icon, sort)
		 VALUES(?,?,?,?,?,?,?)`,
		instanceID, in.Name, in.Kind, in.Currency, in.OpeningBalance, in.Icon, in.Sort)
	if err != nil {
		return FinAccount{}, err
	}
	id, _ := res.LastInsertId()
	return r.getAccount(ctx, instanceID, id)
}

// UpdateAccount 编辑账户。
func (r *FinanceRepo) UpdateAccount(ctx context.Context, instanceID, id int64, in FinAccountInput) (FinAccount, error) {
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		return FinAccount{}, errors.New("账户名称不能为空")
	}
	if in.Kind == "" {
		in.Kind = "cash"
	}
	if in.Currency == "" {
		in.Currency = "CNY"
	}
	res, err := r.db.ExecContext(ctx,
		`UPDATE fin_accounts SET name=?, kind=?, currency=?, opening_balance=?, icon=?, sort=?,
			updated_at=datetime('now') WHERE id=? AND instance_id=?`,
		in.Name, in.Kind, in.Currency, in.OpeningBalance, in.Icon, in.Sort, id, instanceID)
	if err != nil {
		return FinAccount{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return FinAccount{}, ErrNotFound
	}
	return r.getAccount(ctx, instanceID, id)
}

// DeleteAccount 删除账户；有流水时转为归档，保留历史账目。
func (r *FinanceRepo) DeleteAccount(ctx context.Context, instanceID, id int64) (bool, error) {
	var used int
	if err := r.db.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM fin_transactions WHERE instance_id=? AND (account_id=? OR to_account_id=?)`,
		instanceID, id, id).Scan(&used); err != nil {
		return false, err
	}
	if used > 0 {
		res, err := r.db.ExecContext(ctx,
			`UPDATE fin_accounts SET archived=1, updated_at=datetime('now') WHERE id=? AND instance_id=?`,
			id, instanceID)
		if err != nil {
			return false, err
		}
		if n, _ := res.RowsAffected(); n == 0 {
			return false, ErrNotFound
		}
		return true, nil
	}
	res, err := r.db.ExecContext(ctx, `DELETE FROM fin_accounts WHERE id=? AND instance_id=?`, id, instanceID)
	if err != nil {
		return false, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return false, ErrNotFound
	}
	return false, nil
}

// ── 分类（统一分类体系：记账 / 库存 / 计划共用） ────────────────────

const finCategoryCols = `id, name, type, parent_id, icon, sort, monthly_budget,
	module_finance, module_inventory, module_plan`

func scanFinCategory(row interface{ Scan(...any) error }) (FinCategory, error) {
	var c FinCategory
	var mf, mi, mp int
	err := row.Scan(&c.ID, &c.Name, &c.Type, &c.ParentID, &c.Icon, &c.Sort,
		&c.MonthlyBudget, &mf, &mi, &mp)
	c.ModuleFinance = mf != 0
	c.ModuleInventory = mi != 0
	c.ModulePlan = mp != 0
	return c, err
}

// ListCategories 返回分类树（type 为空时返回全部；module 非空时只返回该模块可见的分类）。
func (r *FinanceRepo) ListCategories(ctx context.Context, instanceID int64, typ, module string) ([]FinCategory, error) {
	if err := r.ensureDefaults(ctx, instanceID); err != nil {
		return nil, err
	}
	if err := EnsureCategorySystem(ctx, r.db, instanceID); err != nil {
		return nil, err
	}
	q := `SELECT ` + finCategoryCols + ` FROM fin_categories WHERE instance_id=?`
	args := []any{instanceID}
	if typ != "" {
		q += ` AND type=?`
		args = append(args, typ)
	}
	switch module {
	case "finance":
		q += ` AND module_finance=1`
	case "inventory":
		q += ` AND module_inventory=1`
	case "plan":
		q += ` AND module_plan=1`
	}
	q += ` ORDER BY sort, id`
	rows, err := r.db.QueryContext(ctx, q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var all []FinCategory
	for rows.Next() {
		c, err := scanFinCategory(rows)
		if err != nil {
			return nil, err
		}
		all = append(all, c)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	usage, err := r.categoryUsage(ctx, instanceID)
	if err != nil {
		return nil, err
	}
	for i := range all {
		all[i].Usage = usage[all[i].ID]
	}
	return buildCategoryTree(all), nil
}

// categoryUsage 汇总各分类被业务数据引用的次数（记账流水/周期账单/预算/库存物品）。
func (r *FinanceRepo) categoryUsage(ctx context.Context, instanceID int64) (map[int64]int, error) {
	out := map[int64]int{}
	queries := []string{
		`SELECT category_id, COUNT(1) FROM fin_transactions
			WHERE instance_id=? AND deleted_at='' AND category_id>0 GROUP BY category_id`,
		`SELECT category_id, COUNT(1) FROM fin_recurring
			WHERE instance_id=? AND category_id>0 GROUP BY category_id`,
		`SELECT category_id, COUNT(1) FROM fin_budgets
			WHERE instance_id=? AND category_id>0 GROUP BY category_id`,
		`SELECT category_id, COUNT(1) FROM inventory_items
			WHERE instance_id=? AND category_id>0 GROUP BY category_id`,
	}
	for _, q := range queries {
		rows, err := r.db.QueryContext(ctx, q, instanceID)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var id int64
			var n int
			if err := rows.Scan(&id, &n); err != nil {
				rows.Close()
				return nil, err
			}
			out[id] += n
		}
		if err := rows.Err(); err != nil {
			rows.Close()
			return nil, err
		}
		rows.Close()
	}
	return out, nil
}

func (r *FinanceRepo) getCategory(ctx context.Context, instanceID, id int64) (FinCategory, error) {
	row := r.db.QueryRowContext(ctx,
		`SELECT `+finCategoryCols+` FROM fin_categories WHERE id=? AND instance_id=?`, id, instanceID)
	c, err := scanFinCategory(row)
	if errors.Is(err, sql.ErrNoRows) {
		return FinCategory{}, ErrNotFound
	}
	return c, err
}

// resolveCategoryFlags 计算新建/编辑时最终生效的三模块开关。
// 未显式传入时：编辑沿用原值，新建默认「记账/计划可见、库存不可见」，子分类继承父分类。
func resolveCategoryFlags(in *FinCategoryInput, base FinCategory) {
	mf, mi, mp := base.ModuleFinance, base.ModuleInventory, base.ModulePlan
	if in.ModuleFinance != nil {
		mf = *in.ModuleFinance
	}
	if in.ModuleInventory != nil {
		mi = *in.ModuleInventory
	}
	if in.ModulePlan != nil {
		mp = *in.ModulePlan
	}
	in.ModuleFinance = &mf
	in.ModuleInventory = &mi
	in.ModulePlan = &mp
}

// CreateCategory 新增分类。
func (r *FinanceRepo) CreateCategory(ctx context.Context, instanceID int64, in FinCategoryInput) (FinCategory, error) {
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		return FinCategory{}, errors.New("分类名称不能为空")
	}
	if in.Type != "income" {
		in.Type = "expense"
	}
	// 新建默认值：记账/计划可见，库存不可见
	base := FinCategory{ModuleFinance: true, ModuleInventory: false, ModulePlan: true}
	if in.ParentID > 0 {
		parent, err := r.getCategory(ctx, instanceID, in.ParentID)
		if err != nil {
			return FinCategory{}, errors.New("上级分类不存在")
		}
		in.Type = parent.Type
		base = parent
	}
	if err := r.ensureUniqueName(ctx, instanceID, 0, in.Type, in.ParentID, in.Name); err != nil {
		return FinCategory{}, err
	}
	resolveCategoryFlags(&in, base)
	res, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_categories(instance_id, name, type, parent_id, icon, sort, monthly_budget,
			module_finance, module_inventory, module_plan)
		 VALUES(?,?,?,?,?,?,?,?,?,?)`,
		instanceID, in.Name, in.Type, in.ParentID, in.Icon, in.Sort, in.MonthlyBudget,
		boolInt(*in.ModuleFinance), boolInt(*in.ModuleInventory), boolInt(*in.ModulePlan))
	if err != nil {
		return FinCategory{}, err
	}
	id, _ := res.LastInsertId()
	return r.getCategory(ctx, instanceID, id)
}

// UpdateCategory 编辑分类（含三模块可见性）。
func (r *FinanceRepo) UpdateCategory(ctx context.Context, instanceID, id int64, in FinCategoryInput) (FinCategory, error) {
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		return FinCategory{}, errors.New("分类名称不能为空")
	}
	if in.Type != "income" {
		in.Type = "expense"
	}
	if in.ParentID == id {
		return FinCategory{}, errors.New("上级分类不能是自己")
	}
	current, err := r.getCategory(ctx, instanceID, id)
	if err != nil {
		return FinCategory{}, err
	}
	if in.ParentID > 0 {
		parent, err := r.getCategory(ctx, instanceID, in.ParentID)
		if err != nil {
			return FinCategory{}, errors.New("上级分类不存在")
		}
		if err := r.ensureNoCycle(ctx, instanceID, id, in.ParentID); err != nil {
			return FinCategory{}, err
		}
		in.Type = parent.Type
	}
	if err := r.ensureUniqueName(ctx, instanceID, id, in.Type, in.ParentID, in.Name); err != nil {
		return FinCategory{}, err
	}
	resolveCategoryFlags(&in, current)
	res, err := r.db.ExecContext(ctx,
		`UPDATE fin_categories SET name=?, type=?, parent_id=?, icon=?, sort=?, monthly_budget=?,
			module_finance=?, module_inventory=?, module_plan=?
		 WHERE id=? AND instance_id=?`,
		in.Name, in.Type, in.ParentID, in.Icon, in.Sort, in.MonthlyBudget,
		boolInt(*in.ModuleFinance), boolInt(*in.ModuleInventory), boolInt(*in.ModulePlan),
		id, instanceID)
	if err != nil {
		return FinCategory{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return FinCategory{}, ErrNotFound
	}
	// 一级分类的模块开关变化时同步到子分类，避免子分类失去可见父级而“消失”。
	if in.ParentID == 0 {
		for _, m := range []struct {
			col    string
			now    bool
			before bool
		}{
			{"module_finance", *in.ModuleFinance, current.ModuleFinance},
			{"module_inventory", *in.ModuleInventory, current.ModuleInventory},
			{"module_plan", *in.ModulePlan, current.ModulePlan},
		} {
			if m.now == m.before {
				continue
			}
			if _, err := r.db.ExecContext(ctx,
				`UPDATE fin_categories SET `+m.col+`=? WHERE instance_id=? AND parent_id=?`,
				boolInt(m.now), instanceID, id); err != nil {
				return FinCategory{}, err
			}
		}
	}
	// 分类改名后同步库存物品上的冗余名称，保证三个模块展示一致。
	if current.Name != in.Name {
		if _, err := r.db.ExecContext(ctx,
			`UPDATE inventory_items SET category=? WHERE instance_id=? AND category_id=?`,
			in.Name, instanceID, id); err != nil {
			return FinCategory{}, err
		}
		// 仅当没有其他同名分类时才同步未回填 ID 的历史物品，
		// 避免同名分类并存时把物品误挂到别的分类上。
		var sameName int
		if err := r.db.QueryRowContext(ctx,
			`SELECT COUNT(1) FROM fin_categories WHERE instance_id=? AND name=? AND id<>?`,
			instanceID, current.Name, id).Scan(&sameName); err != nil {
			return FinCategory{}, err
		}
		if sameName == 0 {
			if _, err := r.db.ExecContext(ctx,
				`UPDATE inventory_items SET category=? WHERE instance_id=? AND category_id=0 AND category=?`,
				in.Name, instanceID, current.Name); err != nil {
				return FinCategory{}, err
			}
		}
	}
	return r.getCategory(ctx, instanceID, id)
}

// ensureUniqueName 保证同一实例、同一收支类型、同一层级下分类名称唯一，统一命名规范。
func (r *FinanceRepo) ensureUniqueName(ctx context.Context, instanceID, excludeID int64, typ string, parentID int64, name string) error {
	var n int
	if err := r.db.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM fin_categories
		 WHERE instance_id=? AND type=? AND parent_id=? AND name=? AND id<>?`,
		instanceID, typ, parentID, name, excludeID).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return errors.New("同层级已存在同名分类")
	}
	return nil
}

// ensureNoCycle 防止把分类挂到自己的后代下面形成环。
func (r *FinanceRepo) ensureNoCycle(ctx context.Context, instanceID, id, parentID int64) error {
	cur := parentID
	for cur > 0 {
		if cur == id {
			return errors.New("上级分类不能是自己的子分类")
		}
		var next int64
		if err := r.db.QueryRowContext(ctx,
			`SELECT parent_id FROM fin_categories WHERE id=? AND instance_id=?`, cur, instanceID).Scan(&next); err != nil {
			return nil
		}
		cur = next
	}
	return nil
}

// DeleteCategory 删除分类：存在子分类或被任一模块业务数据引用时拒绝，避免关联异常。
func (r *FinanceRepo) DeleteCategory(ctx context.Context, instanceID, id int64) error {
	var children int
	if err := r.db.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM fin_categories WHERE instance_id=? AND parent_id=?`,
		instanceID, id).Scan(&children); err != nil {
		return err
	}
	if children > 0 {
		return errors.New("请先删除或迁移子分类")
	}
	usage, err := r.categoryUsage(ctx, instanceID)
	if err != nil {
		return err
	}
	if n := usage[id]; n > 0 {
		return fmt.Errorf("该分类已被 %d 条业务数据使用，无法删除；请先迁移到其他分类", n)
	}
	// 兼容历史库存数据：未回填 category_id 的物品按名称关联分类
	cat, err := r.getCategory(ctx, instanceID, id)
	if err != nil {
		return err
	}
	var legacy int
	if err := r.db.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM inventory_items WHERE instance_id=? AND category_id=0 AND category=?`,
		instanceID, cat.Name).Scan(&legacy); err != nil {
		return err
	}
	if legacy > 0 {
		return fmt.Errorf("该分类仍被 %d 件库存物品使用，无法删除；请先迁移到其他分类", legacy)
	}
	res, err := r.db.ExecContext(ctx, `DELETE FROM fin_categories WHERE id=? AND instance_id=?`, id, instanceID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// MigrateCategory 把某分类下的业务数据批量迁移到目标分类，可选迁移后删除源分类。
func (r *FinanceRepo) MigrateCategory(ctx context.Context, instanceID, fromID, toID int64, deleteSource bool) (map[string]int64, error) {
	if fromID == toID {
		return nil, errors.New("源分类与目标分类不能相同")
	}
	src, err := r.getCategory(ctx, instanceID, fromID)
	if err != nil {
		return nil, errors.New("源分类不存在")
	}
	dst, err := r.getCategory(ctx, instanceID, toID)
	if err != nil {
		return nil, errors.New("目标分类不存在")
	}
	if err := r.ensureNoCycle(ctx, instanceID, fromID, toID); err != nil {
		return nil, errors.New("不能迁移到自己的子分类")
	}
	// 目标与源类型不同时，流水类型会失真，直接拒绝。
	if src.Type != dst.Type {
		return nil, errors.New("只能迁移到相同收支类型的分类")
	}
	var moved = map[string]int64{}
	// 先做删除前置校验，避免已改动数据后再回滚（回滚虽安全，但失败要尽早）。
	if deleteSource {
		var children int
		if err := r.db.QueryRowContext(ctx,
			`SELECT COUNT(1) FROM fin_categories WHERE instance_id=? AND parent_id=?`,
			instanceID, fromID).Scan(&children); err != nil {
			return nil, err
		}
		if children > 0 {
			return nil, errors.New("源分类仍有子分类，请先处理子分类")
		}
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer tx.Rollback()
	// 记账流水、周期账单直接改挂到目标分类（历史数据只增不删）。
	for _, st := range []struct{ key, q string }{
		{"transactions", `UPDATE fin_transactions SET category_id=? WHERE instance_id=? AND category_id=?`},
		{"recurring", `UPDATE fin_recurring SET category_id=? WHERE instance_id=? AND category_id=?`},
	} {
		res, e := tx.ExecContext(ctx, st.q, toID, instanceID, fromID)
		if e != nil {
			return nil, e
		}
		n, _ := res.RowsAffected()
		moved[st.key] = n
	}
	// 预算受 UNIQUE(instance_id, month, category_id) 约束：
	// 目标分类同月已有预算时保留目标值，仅清理源分类的重复行，绝不覆盖用户已设预算。
	res, err := tx.ExecContext(ctx,
		`DELETE FROM fin_budgets WHERE instance_id=? AND category_id=? AND month IN (
			SELECT month FROM fin_budgets WHERE instance_id=? AND category_id=?)`,
		instanceID, fromID, instanceID, toID)
	if err != nil {
		return nil, err
	}
	conflicted, _ := res.RowsAffected()
	res, err = tx.ExecContext(ctx,
		`UPDATE fin_budgets SET category_id=? WHERE instance_id=? AND category_id=?`,
		toID, instanceID, fromID)
	if err != nil {
		return nil, err
	}
	n, _ := res.RowsAffected()
	moved["budgets"] = n
	moved["budgets_merged"] = conflicted
	// 库存物品同时更新关联 ID 与冗余名称，兼容尚未回填 ID 的历史数据。
	res, err = tx.ExecContext(ctx,
		`UPDATE inventory_items SET category_id=?, category=?
		 WHERE instance_id=? AND (category_id=? OR (category_id=0 AND category=?))`,
		toID, dst.Name, instanceID, fromID, src.Name)
	if err != nil {
		return nil, err
	}
	n, _ = res.RowsAffected()
	moved["inventory"] = n
	if deleteSource {
		if _, err := tx.ExecContext(ctx, `DELETE FROM fin_categories WHERE id=? AND instance_id=?`, fromID, instanceID); err != nil {
			return nil, err
		}
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return moved, nil
}


// ── 流水 ──────────────────────────────────────────────────────────

// 前置空格保证与 SELECT 列段拼接时不粘连（原 finTxSelect 靠换行分隔）。
const finTxFrom = ` FROM fin_transactions t
	LEFT JOIN fin_accounts a ON a.id=t.account_id
	LEFT JOIN fin_accounts a2 ON a2.id=t.to_account_id
	LEFT JOIN fin_categories c ON c.id=t.category_id
	LEFT JOIN fin_categories p ON p.id=c.parent_id`

const finTxSelect = `SELECT t.id, t.type, t.amount, t.account_id, COALESCE(a.name,''),
	t.to_account_id, COALESCE(a2.name,''), t.category_id, COALESCE(c.name,''), COALESCE(p.name,''),
	t.currency, t.orig_amount, t.fx_rate, t.note, t.tags, t.source, t.pay_method, t.ref_type, t.ref_id, t.occurred_at,
	t.created_by, t.created_at, t.updated_at` + finTxFrom

func scanFinTx(row interface{ Scan(...any) error }) (FinTransaction, error) {
	var t FinTransaction
	err := row.Scan(&t.ID, &t.Type, &t.Amount, &t.AccountID, &t.AccountName,
		&t.ToAccountID, &t.ToAccountName, &t.CategoryID, &t.CategoryName, &t.CategoryParent,
		&t.Currency, &t.OrigAmount, &t.FxRate, &t.Note, &t.Tags, &t.Source, &t.PayMethod, &t.RefType, &t.RefID, &t.OccurredAt,
		&t.CreatedBy, &t.CreatedAt, &t.UpdatedAt)
	return t, err
}

// ListTransactions 分页查询流水。
func (r *FinanceRepo) ListTransactions(ctx context.Context, instanceID int64, f FinTransactionFilter) (FinTransactionPage, error) {
	if f.Page <= 0 {
		f.Page = 1
	}
	if f.PageSize <= 0 || f.PageSize > 200 {
		f.PageSize = 50
	}
	where := []string{"t.instance_id=?", "t.deleted_at=''"}
	args := []any{instanceID}
	if start, end, ok := monthRange(f.Month); ok {
		// 用范围比较代替 substr(occurred_at,1,7)=?，可命中 (instance_id, occurred_at) 索引
		where = append(where, "t.occurred_at >= ? AND t.occurred_at < ?")
		args = append(args, start, end)
	} else if f.Month != "" {
		where = append(where, "substr(t.occurred_at,1,7)=?")
		args = append(args, f.Month)
	}
	if start, end, ok := dayRange(f.Day); ok {
		where = append(where, "t.occurred_at >= ? AND t.occurred_at < ?")
		args = append(args, start, end)
	} else if f.Day != "" {
		where = append(where, "substr(t.occurred_at,1,10)=?")
		args = append(args, f.Day)
	}
	if f.Type != "" {
		where = append(where, "t.type=?")
		args = append(args, f.Type)
	}
	if f.AccountID > 0 {
		where = append(where, "(t.account_id=? OR t.to_account_id=?)")
		args = append(args, f.AccountID, f.AccountID)
	}
	if f.CategoryID > 0 {
		where = append(where, "(t.category_id=? OR c.parent_id=?)")
		args = append(args, f.CategoryID, f.CategoryID)
	}
	if f.RefType != "" {
		where = append(where, "t.ref_type=? AND t.ref_id=?")
		args = append(args, f.RefType, f.RefID)
	}
	if q := strings.TrimSpace(f.Query); q != "" {
		like := "%" + q + "%"
		// 纯数字搜索同时按金额匹配（按元输入，库内为分）。
		cleaned := strings.NewReplacer("¥", "", "￥", "", ",", "", "元", "").Replace(q)
		if v, err := strconv.ParseFloat(cleaned, 64); err == nil && v > 0 {
			where = append(where, "(t.note LIKE ? OR t.tags LIKE ? OR t.amount=?)")
			args = append(args, like, like, int64(math.Round(v*100)))
		} else {
			where = append(where, "(t.note LIKE ? OR t.tags LIKE ?)")
			args = append(args, like, like)
		}
	}
	if tag := strings.TrimSpace(f.Tag); tag != "" {
		where = append(where, "(',' || t.tags || ',') LIKE ?")
		args = append(args, "%,"+tag+",%")
	}
	cond := " WHERE " + strings.Join(where, " AND ")

	var total int
	if err := r.db.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM fin_transactions t
		 LEFT JOIN fin_categories c ON c.id=t.category_id`+cond, args...).Scan(&total); err != nil {
		return FinTransactionPage{}, err
	}
	q := finTxSelect + cond + ` ORDER BY t.occurred_at DESC, t.id DESC LIMIT ? OFFSET ?`
	qargs := append(append([]any{}, args...), f.PageSize, (f.Page-1)*f.PageSize)
	rows, err := r.db.QueryContext(ctx, q, qargs...)
	if err != nil {
		return FinTransactionPage{}, err
	}
	defer rows.Close()
	items := []FinTransaction{}
	for rows.Next() {
		t, err := scanFinTx(rows)
		if err != nil {
			return FinTransactionPage{}, err
		}
		items = append(items, t)
	}
	return FinTransactionPage{Items: items, Total: total, Page: f.Page, PageSize: f.PageSize}, rows.Err()
}

// GetTransaction 取一笔未删除的流水。
func (r *FinanceRepo) GetTransaction(ctx context.Context, instanceID, id int64) (FinTransaction, error) {
	row := r.db.QueryRowContext(ctx,
		finTxSelect+` WHERE t.instance_id=? AND t.id=? AND t.deleted_at=''`, instanceID, id)
	t, err := scanFinTx(row)
	if errors.Is(err, sql.ErrNoRows) {
		return FinTransaction{}, ErrNotFound
	}
	return t, err
}

func normOccurred(v string) string {
	v = strings.TrimSpace(strings.ReplaceAll(v, "T", " "))
	if v == "" {
		return time.Now().Format("2006-01-02 15:04")
	}
	if len(v) == 10 {
		return v + " 00:00"
	}
	if len(v) > 16 {
		return v[:16]
	}
	return v
}

func (r *FinanceRepo) checkAccount(ctx context.Context, instanceID, id int64) error {
	if id <= 0 {
		return errors.New("请选择账户")
	}
	var n int
	if err := r.db.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM fin_accounts WHERE id=? AND instance_id=?`, id, instanceID).Scan(&n); err != nil {
		return err
	}
	if n == 0 {
		return errors.New("账户不存在")
	}
	return nil
}

func (r *FinanceRepo) normalizeTxInput(ctx context.Context, instanceID int64, in *FinTransactionInput) error {
	if in.Type != "income" {
		in.Type = "expense"
	}
	in.Currency = strings.ToUpper(strings.TrimSpace(in.Currency))
	if in.Currency == "" {
		in.Currency = "CNY"
	}
	if in.Currency != "CNY" {
		if in.OrigAmount <= 0 || in.FxRate <= 0 {
			return errors.New("外币记账请填写原币金额与汇率")
		}
		in.Amount = int64(math.Round(float64(in.OrigAmount) * in.FxRate))
	} else {
		in.OrigAmount = 0
		in.FxRate = 0
	}
	if in.Amount <= 0 {
		return errors.New("金额必须大于 0")
	}
	if err := r.checkAccount(ctx, instanceID, in.AccountID); err != nil {
		return err
	}
	if in.CategoryID > 0 {
		if _, err := r.getCategory(ctx, instanceID, in.CategoryID); err != nil {
			return errors.New("分类不存在")
		}
	}
	in.OccurredAt = normOccurred(in.OccurredAt)
	in.Note = strings.TrimSpace(in.Note)
	in.Tags = strings.TrimSpace(in.Tags)
	in.PayMethod = strings.TrimSpace(in.PayMethod)
	return nil
}

// CreateTransaction 记一笔收支。
func (r *FinanceRepo) CreateTransaction(ctx context.Context, instanceID int64, in FinTransactionInput, user string) (FinTransaction, error) {
	if err := r.normalizeTxInput(ctx, instanceID, &in); err != nil {
		return FinTransaction{}, err
	}
	res, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_transactions(instance_id, type, amount, account_id, category_id, currency,
			orig_amount, fx_rate, note, tags, source, pay_method, occurred_at, created_by)
		 VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
		instanceID, in.Type, in.Amount, in.AccountID, in.CategoryID, in.Currency,
		in.OrigAmount, in.FxRate, in.Note, in.Tags, "manual", in.PayMethod, in.OccurredAt, user)
	if err != nil {
		return FinTransaction{}, err
	}
	id, _ := res.LastInsertId()
	return r.GetTransaction(ctx, instanceID, id)
}

// UpdateTransaction 修改一笔流水（来源与关联批次保持不变）。
func (r *FinanceRepo) UpdateTransaction(ctx context.Context, instanceID, id int64, in FinTransactionInput) (FinTransaction, error) {
	if err := r.normalizeTxInput(ctx, instanceID, &in); err != nil {
		return FinTransaction{}, err
	}
	res, err := r.db.ExecContext(ctx,
		`UPDATE fin_transactions SET type=?, amount=?, account_id=?, category_id=?, currency=?,
			orig_amount=?, fx_rate=?, note=?, tags=?, pay_method=?, occurred_at=?, updated_at=datetime('now')
		 WHERE id=? AND instance_id=? AND deleted_at=''`,
		in.Type, in.Amount, in.AccountID, in.CategoryID, in.Currency,
		in.OrigAmount, in.FxRate, in.Note, in.Tags, in.PayMethod, in.OccurredAt, id, instanceID)
	if err != nil {
		return FinTransaction{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return FinTransaction{}, ErrNotFound
	}
	return r.GetTransaction(ctx, instanceID, id)
}

// DeleteTransaction 软删除（保留 30 天可恢复）。
func (r *FinanceRepo) DeleteTransaction(ctx context.Context, instanceID, id int64) error {
	res, err := r.db.ExecContext(ctx,
		`UPDATE fin_transactions SET deleted_at=datetime('now'), updated_at=datetime('now')
		 WHERE id=? AND instance_id=? AND deleted_at=''`, id, instanceID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// RestoreTransaction 恢复软删除。
func (r *FinanceRepo) RestoreTransaction(ctx context.Context, instanceID, id int64) error {
	res, err := r.db.ExecContext(ctx,
		`UPDATE fin_transactions SET deleted_at='', updated_at=datetime('now')
		 WHERE id=? AND instance_id=? AND deleted_at<>''`, id, instanceID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// CreateTransfer 账户间转账：单条 type=transfer 记录，校验转出余额（信用卡允许负）。
func (r *FinanceRepo) CreateTransfer(ctx context.Context, instanceID, fromID, toID, amount int64, note string, occurredAt string, user string) (FinTransaction, error) {
	if amount <= 0 {
		return FinTransaction{}, errors.New("金额必须大于 0")
	}
	if fromID <= 0 || toID <= 0 {
		return FinTransaction{}, errors.New("请选择转出与转入账户")
	}
	if fromID == toID {
		return FinTransaction{}, errors.New("转出与转入账户不能相同")
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return FinTransaction{}, err
	}
	defer tx.Rollback()
	var kind string
	var balance int64
	err = tx.QueryRowContext(ctx,
		`SELECT a.kind,
			a.opening_balance
			+ COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
				WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='income' AND t.account_id=a.id),0)
			- COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
				WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='expense' AND t.account_id=a.id),0)
			- COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
				WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='transfer' AND t.account_id=a.id),0)
			+ COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
				WHERE t.instance_id=a.instance_id AND t.deleted_at='' AND t.type='transfer' AND t.to_account_id=a.id),0)
		 FROM fin_accounts a WHERE a.id=? AND a.instance_id=?`, fromID, instanceID).Scan(&kind, &balance)
	if errors.Is(err, sql.ErrNoRows) {
		return FinTransaction{}, errors.New("转出账户不存在")
	}
	if err != nil {
		return FinTransaction{}, err
	}
	var toExists int
	if err := tx.QueryRowContext(ctx,
		`SELECT COUNT(1) FROM fin_accounts WHERE id=? AND instance_id=?`, toID, instanceID).Scan(&toExists); err != nil {
		return FinTransaction{}, err
	}
	if toExists == 0 {
		return FinTransaction{}, errors.New("转入账户不存在")
	}
	if kind != "credit" && balance < amount {
		return FinTransaction{}, errors.New("转出账户余额不足")
	}
	res, err := tx.ExecContext(ctx,
		`INSERT INTO fin_transactions(instance_id, type, amount, account_id, to_account_id, currency,
			note, source, occurred_at, created_by)
		 VALUES(?,?,?,?,?,?,?,?,?,?)`,
		instanceID, "transfer", amount, fromID, toID, "CNY",
		strings.TrimSpace(note), "manual", normOccurred(occurredAt), user)
	if err != nil {
		return FinTransaction{}, err
	}
	id, _ := res.LastInsertId()
	if err := tx.Commit(); err != nil {
		return FinTransaction{}, err
	}
	return r.GetTransaction(ctx, instanceID, id)
}

// ── 统计 ──────────────────────────────────────────────────────────

// MonthOf 规范化月份参数（yyyy-mm），非法时返回当前月份。
func MonthOf(v string) string {
	v = strings.TrimSpace(v)
	if len(v) == 7 && v[4] == '-' {
		return v
	}
	return time.Now().Format("2006-01")
}

// monthRange 返回某月 [start, end) 的日期边界，供 occurred_at 索引范围扫描。
func monthRange(month string) (string, string, bool) {
	t, err := time.Parse("2006-01", strings.TrimSpace(month))
	if err != nil {
		return "", "", false
	}
	return t.Format("2006-01-02"), t.AddDate(0, 1, 0).Format("2006-01-02"), true
}

// dayRange 返回某日 [start, end) 的时间边界，供 occurred_at 索引范围扫描。
func dayRange(day string) (string, string, bool) {
	t, err := time.Parse("2006-01-02", strings.TrimSpace(day))
	if err != nil {
		return "", "", false
	}
	return t.Format("2006-01-02 15:04"), t.AddDate(0, 0, 1).Format("2006-01-02 15:04"), true
}

// Stats 汇总某月收支、分类占比、账户余额与预算进度。
func (r *FinanceRepo) Stats(ctx context.Context, instanceID int64, month string) (FinStats, error) {
	month = MonthOf(month)
	start, end, _ := monthRange(month)
	st := FinStats{Month: month, ByCategory: []FinCategoryStat{}, ByDay: []FinDayStat{}, ByAccount: []FinAccount{}, Budgets: []FinBudgetProgress{}}
	if err := r.db.QueryRowContext(ctx,
		`SELECT COALESCE(SUM(CASE WHEN type='expense' THEN amount ELSE 0 END),0),
			COALESCE(SUM(CASE WHEN type='income' THEN amount ELSE 0 END),0)
		 FROM fin_transactions
		 WHERE instance_id=? AND deleted_at='' AND type IN ('expense','income')
		   AND occurred_at >= ? AND occurred_at < ?`, instanceID, start, end).
		Scan(&st.Expense, &st.Income); err != nil {
		return st, err
	}
	rows, err := r.db.QueryContext(ctx,
		`SELECT t.category_id, COALESCE(c.name,'未分类'), SUM(t.amount)
		 FROM fin_transactions t LEFT JOIN fin_categories c ON c.id=t.category_id
		 WHERE t.instance_id=? AND t.deleted_at='' AND t.type='expense'
		   AND t.occurred_at >= ? AND t.occurred_at < ?
		 GROUP BY t.category_id ORDER BY SUM(t.amount) DESC`, instanceID, start, end)
	if err != nil {
		return st, err
	}
	for rows.Next() {
		var cs FinCategoryStat
		if err := rows.Scan(&cs.CategoryID, &cs.Name, &cs.Amount); err != nil {
			rows.Close()
			return st, err
		}
		if st.Expense > 0 {
			cs.Percent = math.Round(float64(cs.Amount)*1000/float64(st.Expense)) / 10
		}
		st.ByCategory = append(st.ByCategory, cs)
	}
	rows.Close()
	drows, err := r.db.QueryContext(ctx,
		`SELECT substr(occurred_at,1,10),
			COALESCE(SUM(CASE WHEN type='expense' THEN amount ELSE 0 END),0),
			COALESCE(SUM(CASE WHEN type='income' THEN amount ELSE 0 END),0)
		 FROM fin_transactions
		 WHERE instance_id=? AND deleted_at='' AND type IN ('expense','income')
		   AND occurred_at >= ? AND occurred_at < ?
		 GROUP BY substr(occurred_at,1,10) ORDER BY 1`, instanceID, start, end)
	if err != nil {
		return st, err
	}
	for drows.Next() {
		var ds FinDayStat
		if err := drows.Scan(&ds.Day, &ds.Expense, &ds.Income); err != nil {
			drows.Close()
			return st, err
		}
		st.ByDay = append(st.ByDay, ds)
	}
	drows.Close()
	accounts, err := r.ListAccounts(ctx, instanceID, true)
	if err != nil {
		return st, err
	}
	st.ByAccount = accounts
	for _, a := range accounts {
		st.Balance += a.Balance
	}
	st.Budgets = []FinBudgetProgress{}
	var overall int64
	if err := r.db.QueryRowContext(ctx,
		`SELECT COALESCE(SUM(amount),0) FROM fin_budgets
		 WHERE instance_id=? AND month=? AND category_id=0`, instanceID, month).Scan(&overall); err != nil {
		return st, err
	}
	brows, err := r.db.QueryContext(ctx,
		`SELECT c.id, c.name,
			COALESCE((SELECT b.amount FROM fin_budgets b
				WHERE b.instance_id=c.instance_id AND b.month=? AND b.category_id=c.id), c.monthly_budget),
			COALESCE((SELECT SUM(t.amount) FROM fin_transactions t
				WHERE t.instance_id=c.instance_id AND t.deleted_at='' AND t.type='expense'
				  AND t.occurred_at >= ? AND t.occurred_at < ?
				  AND (t.category_id=c.id OR t.category_id IN
				       (SELECT id FROM fin_categories WHERE parent_id=c.id))),0)
		 FROM fin_categories c
		 WHERE c.instance_id=? AND c.type='expense' AND c.parent_id=0
		 ORDER BY c.sort, c.id`, month, start, end, instanceID)
	if err != nil {
		return st, err
	}
	defer brows.Close()
	var sumBudgets int64
	for brows.Next() {
		var bp FinBudgetProgress
		if err := brows.Scan(&bp.CategoryID, &bp.Name, &bp.Budget, &bp.Spent); err != nil {
			return st, err
		}
		if bp.Budget <= 0 {
			continue
		}
		bp.Left = bp.Budget - bp.Spent
		bp.Pct = int(math.Round(float64(bp.Spent) * 100 / float64(bp.Budget)))
		sumBudgets += bp.Budget
		st.Budgets = append(st.Budgets, bp)
	}
	if err := brows.Err(); err != nil {
		return st, err
	}
	if overall > 0 {
		st.BudgetTotal = overall
		st.BudgetOverall = true
	} else {
		st.BudgetTotal = sumBudgets
	}
	if st.BudgetTotal > 0 {
		st.BudgetLeft = st.BudgetTotal - st.Expense
		st.BudgetPct = int(math.Round(float64(st.Expense) * 100 / float64(st.BudgetTotal)))
	}
	return st, nil
}

// InstanceIDsWithFinance 返回存在账户的实例 id（供定时同步使用）。
func (r *FinanceRepo) InstanceIDsWithFinance(ctx context.Context) ([]int64, error) {
	rows, err := r.db.QueryContext(ctx, `SELECT DISTINCT instance_id FROM fin_accounts`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []int64
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

// ── 库存联动 ──────────────────────────────────────────────────────

// itemCategoryName 把库存物品分类映射到记账分类名。
func itemCategoryName(c string) string {
	switch strings.TrimSpace(c) {
	case "食品", "饮料", "生鲜", "蔬菜", "水果", "零食", "粮油", "乳品",
		"肉禽蛋", "水产", "酒水", "调味品", "冷冻食品", "熟食", "主食粮油":
		return "食品"
	case "药品", "医药", "保健品", "医疗器械":
		return "医疗"
	case "日用品", "日用", "清洁", "纸品", "清洁用品", "厨房用品", "家居用品", "收纳整理", "个护美妆":
		return "日用"
	default:
		return "其他支出"
	}
}

func queryIntRow(ctx context.Context, ex interface {
	QueryRowContext(context.Context, string, ...any) *sql.Row
}, q string, args ...any) (int64, bool) {
	var id int64
	if err := ex.QueryRowContext(ctx, q, args...).Scan(&id); err != nil {
		return 0, false
	}
	return id, true
}

// defaultAccountTx 取默认账户；没有账户时补一个「现金」。
func defaultAccountTx(ctx context.Context, ex interface {
	QueryRowContext(context.Context, string, ...any) *sql.Row
	ExecContext(context.Context, string, ...any) (sql.Result, error)
}, instanceID int64) (int64, error) {
	if id, ok := queryIntRow(ctx, ex,
		`SELECT id FROM fin_accounts WHERE instance_id=? AND archived=0 ORDER BY sort, id LIMIT 1`,
		instanceID); ok {
		return id, nil
	}
	res, err := ex.ExecContext(ctx,
		`INSERT INTO fin_accounts(instance_id, name, kind, icon, sort) VALUES(?,?,?,?,?)`,
		instanceID, "现金", "cash", "payments", 0)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

// defaultExpenseCategoryTx 按物品分类挑记账分类，未命中落「其他支出」。
func defaultExpenseCategoryTx(ctx context.Context, ex interface {
	QueryRowContext(context.Context, string, ...any) *sql.Row
}, instanceID int64, itemCategory string) int64 {
	candidates := []string{strings.TrimSpace(itemCategory), itemCategoryName(itemCategory), "其他支出"}
	for _, name := range candidates {
		if name == "" {
			continue
		}
		if id, ok := queryIntRow(ctx, ex,
			`SELECT id FROM fin_categories WHERE instance_id=? AND type='expense' AND name=? ORDER BY id LIMIT 1`,
			instanceID, name); ok {
			return id
		}
	}
	id, _ := queryIntRow(ctx, ex,
		`SELECT id FROM fin_categories WHERE instance_id=? AND type='expense' ORDER BY sort, id LIMIT 1`, instanceID)
	return id
}

func insertAutoTx(ctx context.Context, tx *sql.Tx, instanceID int64, refType string, refID int64,
	accountID, categoryID, amount int64, source, note, occurredAt, user string) error {
	_, err := tx.ExecContext(ctx,
		`INSERT OR IGNORE INTO fin_transactions(instance_id, type, amount, account_id, category_id,
			currency, note, source, ref_type, ref_id, occurred_at, created_by)
		 VALUES(?,?,?,?,?,?,?,?,?,?,?,?)`,
		instanceID, "expense", amount, accountID, categoryID, "CNY", note,
		source, refType, refID, normOccurred(occurredAt), user)
	return err
}

// recordAutoTx 自动记账公共实现：按 (ref_type, ref_id) 幂等。
func (r *FinanceRepo) recordAutoTx(ctx context.Context, instanceID int64, source, refType string, refID int64,
	itemName, itemCategory string, amount int64, occurredAt, user string) error {
	if amount <= 0 || refID <= 0 {
		return nil
	}
	if err := r.ensureDefaults(ctx, instanceID); err != nil {
		return err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	accountID, err := defaultAccountTx(ctx, tx, instanceID)
	if err != nil {
		return err
	}
	categoryID := defaultExpenseCategoryTx(ctx, tx, instanceID, itemCategory)
	if err := insertAutoTx(ctx, tx, instanceID, refType, refID,
		accountID, categoryID, amount, source, itemName, occurredAt, user); err != nil {
		return err
	}
	return tx.Commit()
}

// RecordInventoryPurchase 库存入库自动记一笔支出（按批次幂等）。
func (r *FinanceRepo) RecordInventoryPurchase(ctx context.Context, instanceID int64, itemName, itemCategory string, batchID, amount int64, occurredAt, user string) error {
	return r.recordAutoTx(ctx, instanceID, "inventory", "inventory_batch", batchID,
		"入库："+itemName, itemCategory, amount, occurredAt, user)
}

// RecordInventoryLoss 丢弃批次自动记一笔损耗支出（独立 ref_type，避免与入库冲突）。
func (r *FinanceRepo) RecordInventoryLoss(ctx context.Context, instanceID int64, itemName string, batchID, amount int64, occurredAt, user string) error {
	return r.recordAutoTx(ctx, instanceID, "inventory", "inventory_loss", batchID,
		"损耗："+itemName, "", amount, occurredAt, user)
}

// RecordShoppingPurchase 购物清单入库自动记一笔支出（按清单项幂等）。
func (r *FinanceRepo) RecordShoppingPurchase(ctx context.Context, instanceID int64, itemName, itemCategory string, shoppingID, amount int64, occurredAt, user string) error {
	return r.recordAutoTx(ctx, instanceID, "shopping", "shopping_item", shoppingID,
		"采购："+itemName, itemCategory, amount, occurredAt, user)
}

// ── 预算 ──────────────────────────────────────────────────────────

// ListBudgets 列出某月预算。
func (r *FinanceRepo) ListBudgets(ctx context.Context, instanceID int64, month string) ([]FinBudget, error) {
	month = MonthOf(month)
	rows, err := r.db.QueryContext(ctx,
		`SELECT id, month, category_id, amount FROM fin_budgets
		 WHERE instance_id=? AND month=? ORDER BY category_id`, instanceID, month)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FinBudget{}
	for rows.Next() {
		var b FinBudget
		if err := rows.Scan(&b.ID, &b.Month, &b.CategoryID, &b.Amount); err != nil {
			return nil, err
		}
		out = append(out, b)
	}
	return out, rows.Err()
}

// SetBudgets 整体替换某月预算。
func (r *FinanceRepo) SetBudgets(ctx context.Context, instanceID int64, month string, items []FinBudgetInput) error {
	month = MonthOf(month)
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx,
		`DELETE FROM fin_budgets WHERE instance_id=? AND month=?`, instanceID, month); err != nil {
		return err
	}
	for _, it := range items {
		if it.Amount < 0 {
			return errors.New("预算不能为负数")
		}
		if it.Amount == 0 {
			continue
		}
		if it.CategoryID < 0 {
			continue
		}
		if _, err := tx.ExecContext(ctx,
			`INSERT INTO fin_budgets(instance_id, month, category_id, amount) VALUES(?,?,?,?)
			 ON CONFLICT(instance_id, month, category_id) DO UPDATE SET amount=excluded.amount`,
			instanceID, month, it.CategoryID, it.Amount); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// ── 趋势与导出 ────────────────────────────────────────────────────

// Trend 返回近 N 个月（含本月）的收支趋势。
func (r *FinanceRepo) Trend(ctx context.Context, instanceID int64, months int) ([]FinTrendPoint, error) {
	if months <= 0 || months > 24 {
		months = 6
	}
	start := time.Now().AddDate(0, -(months - 1), 0).Format("2006-01")
	rows, err := r.db.QueryContext(ctx,
		`SELECT substr(occurred_at,1,7) AS m,
			COALESCE(SUM(CASE WHEN type='expense' THEN amount ELSE 0 END),0),
			COALESCE(SUM(CASE WHEN type='income' THEN amount ELSE 0 END),0)
		 FROM fin_transactions
		 WHERE instance_id=? AND deleted_at='' AND type IN ('expense','income')
		   AND occurred_at >= ?
		 GROUP BY m`, instanceID, start+"-01")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	got := map[string]FinTrendPoint{}
	for rows.Next() {
		var p FinTrendPoint
		if err := rows.Scan(&p.Month, &p.Expense, &p.Income); err != nil {
			return nil, err
		}
		got[p.Month] = p
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	out := make([]FinTrendPoint, 0, months)
	for i := months - 1; i >= 0; i-- {
		m := time.Now().AddDate(0, -i, 0).Format("2006-01")
		if p, ok := got[m]; ok {
			out = append(out, p)
		} else {
			out = append(out, FinTrendPoint{Month: m})
		}
	}
	return out, nil
}

// SuggestNotes 基于历史流水备注生成推荐：默认取高频备注，q 非空时按包含匹配过滤。
func (r *FinanceRepo) SuggestNotes(ctx context.Context, instanceID int64, q string, limit int) ([]FinNoteSuggestion, error) {
	q = strings.TrimSpace(q)
	if limit <= 0 || limit > 20 {
		limit = 8
	}
	sqlText := `SELECT note, COUNT(1), MAX(occurred_at)
		FROM fin_transactions
		WHERE instance_id=? AND deleted_at='' AND note<>''`
	args := []any{instanceID}
	if q != "" {
		sqlText += ` AND note LIKE ? ESCAPE '\'`
		args = append(args, "%"+escapeLike(q)+"%")
	}
	sqlText += ` GROUP BY note ORDER BY COUNT(1) DESC, MAX(occurred_at) DESC LIMIT ?`
	args = append(args, limit)
	rows, err := r.db.QueryContext(ctx, sqlText, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FinNoteSuggestion{}
	for rows.Next() {
		var s FinNoteSuggestion
		if err := rows.Scan(&s.Note, &s.Count, &s.LastUsedAt); err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rows.Err()
}

// escapeLike 转义 LIKE 通配符，避免用户输入的 % 和 _ 被当成通配符。
func escapeLike(s string) string {
	return strings.NewReplacer(`\`, `\\`, "%", `\%`, "_", `\_`).Replace(s)
}

// MonthTransactions 返回某月全部流水（导出用，不分页）。
func (r *FinanceRepo) MonthTransactions(ctx context.Context, instanceID int64, month string) ([]FinTransaction, error) {
	month = MonthOf(month)
	start, end, _ := monthRange(month)
	rows, err := r.db.QueryContext(ctx,
		finTxSelect+` WHERE t.instance_id=? AND t.deleted_at='' AND t.occurred_at >= ? AND t.occurred_at < ?
		 ORDER BY t.occurred_at, t.id`, instanceID, start, end)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FinTransaction{}
	for rows.Next() {
		t, err := scanFinTx(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, t)
	}
	return out, rows.Err()
}

// ── 周期账单 ──────────────────────────────────────────────────────

const finRecurringSelect = `SELECT r.id, r.name, r.type, r.amount, r.account_id, COALESCE(a.name,''),
	r.category_id, COALESCE(c.name,''), r.day_of_month, r.enabled, r.last_run_month
	FROM fin_recurring r
	LEFT JOIN fin_accounts a ON a.id=r.account_id
	LEFT JOIN fin_categories c ON c.id=r.category_id`

func scanFinRecurring(row interface{ Scan(...any) error }) (FinRecurring, error) {
	var x FinRecurring
	var enabled int
	err := row.Scan(&x.ID, &x.Name, &x.Type, &x.Amount, &x.AccountID, &x.AccountName,
		&x.CategoryID, &x.CategoryName, &x.DayOfMonth, &enabled, &x.LastRunMonth)
	x.Enabled = enabled != 0
	return x, err
}

// ListRecurring 列出周期账单。
func (r *FinanceRepo) ListRecurring(ctx context.Context, instanceID int64) ([]FinRecurring, error) {
	rows, err := r.db.QueryContext(ctx,
		finRecurringSelect+` WHERE r.instance_id=? ORDER BY r.id`, instanceID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FinRecurring{}
	for rows.Next() {
		x, err := scanFinRecurring(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, x)
	}
	return out, rows.Err()
}

func (r *FinanceRepo) getRecurring(ctx context.Context, instanceID, id int64) (FinRecurring, error) {
	row := r.db.QueryRowContext(ctx, finRecurringSelect+` WHERE r.instance_id=? AND r.id=?`, instanceID, id)
	x, err := scanFinRecurring(row)
	if errors.Is(err, sql.ErrNoRows) {
		return FinRecurring{}, ErrNotFound
	}
	return x, err
}

func normalizeRecurring(ctx context.Context, r *FinanceRepo, instanceID int64, in *FinRecurringInput) error {
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		return errors.New("名称不能为空")
	}
	if in.Type != "income" {
		in.Type = "expense"
	}
	if in.Amount <= 0 {
		return errors.New("金额必须大于 0")
	}
	if err := r.checkAccount(ctx, instanceID, in.AccountID); err != nil {
		return err
	}
	if in.CategoryID > 0 {
		if _, err := r.getCategory(ctx, instanceID, in.CategoryID); err != nil {
			return errors.New("分类不存在")
		}
	}
	if in.DayOfMonth <= 0 || in.DayOfMonth > 31 {
		in.DayOfMonth = 1
	}
	return nil
}

// CreateRecurring 新增周期账单。
func (r *FinanceRepo) CreateRecurring(ctx context.Context, instanceID int64, in FinRecurringInput) (FinRecurring, error) {
	if err := normalizeRecurring(ctx, r, instanceID, &in); err != nil {
		return FinRecurring{}, err
	}
	res, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_recurring(instance_id, name, type, amount, account_id, category_id, day_of_month, enabled)
		 VALUES(?,?,?,?,?,?,?,?)`,
		instanceID, in.Name, in.Type, in.Amount, in.AccountID, in.CategoryID, in.DayOfMonth, boolInt(in.Enabled))
	if err != nil {
		return FinRecurring{}, err
	}
	id, _ := res.LastInsertId()
	return r.getRecurring(ctx, instanceID, id)
}

// UpdateRecurring 编辑周期账单。
func (r *FinanceRepo) UpdateRecurring(ctx context.Context, instanceID, id int64, in FinRecurringInput) (FinRecurring, error) {
	if err := normalizeRecurring(ctx, r, instanceID, &in); err != nil {
		return FinRecurring{}, err
	}
	res, err := r.db.ExecContext(ctx,
		`UPDATE fin_recurring SET name=?, type=?, amount=?, account_id=?, category_id=?,
			day_of_month=?, enabled=? WHERE id=? AND instance_id=?`,
		in.Name, in.Type, in.Amount, in.AccountID, in.CategoryID, in.DayOfMonth, boolInt(in.Enabled), id, instanceID)
	if err != nil {
		return FinRecurring{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return FinRecurring{}, ErrNotFound
	}
	return r.getRecurring(ctx, instanceID, id)
}

// DeleteRecurring 删除周期账单。
func (r *FinanceRepo) DeleteRecurring(ctx context.Context, instanceID, id int64) error {
	res, err := r.db.ExecContext(ctx, `DELETE FROM fin_recurring WHERE id=? AND instance_id=?`, id, instanceID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// RunRecurring 生成到期的周期账单（按 last_run_month 去重，跨月补生成一次）。
func (r *FinanceRepo) RunRecurring(ctx context.Context) (int, error) {
	now := time.Now()
	month := now.Format("2006-01")
	day := now.Day()
	lastDay := time.Date(now.Year(), now.Month()+1, 0, 0, 0, 0, 0, now.Location()).Day()
	if day > lastDay {
		day = lastDay
	}
	rows, err := r.db.QueryContext(ctx,
		`SELECT id, instance_id, name, type, amount, account_id, category_id, day_of_month
		 FROM fin_recurring WHERE enabled=1 AND last_run_month<>?`, month)
	if err != nil {
		return 0, err
	}
	type due struct {
		id, instanceID, amount, accountID, categoryID int64
		dayOfMonth                                    int
		name, typ                                     string
	}
	var list []due
	for rows.Next() {
		var d due
		if err := rows.Scan(&d.id, &d.instanceID, &d.name, &d.typ, &d.amount, &d.accountID, &d.categoryID, &d.dayOfMonth); err != nil {
			rows.Close()
			return 0, err
		}
		list = append(list, d)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return 0, err
	}
	run := 0
	for _, d := range list {
		effDay := d.dayOfMonth
		if effDay > lastDay {
			effDay = lastDay
		}
		if day < effDay {
			continue
		}
		tx, err := r.db.BeginTx(ctx, nil)
		if err != nil {
			return run, err
		}
		var exists int
		if err := tx.QueryRowContext(ctx,
			`SELECT COUNT(1) FROM fin_accounts WHERE id=? AND instance_id=? AND archived=0`,
			d.accountID, d.instanceID).Scan(&exists); err != nil {
			tx.Rollback()
			continue
		}
		if exists == 0 {
			tx.Rollback()
			continue
		}
		occurred := fmt.Sprintf("%s-%02d 00:00", month, effDay)
		if _, err := tx.ExecContext(ctx,
			`INSERT INTO fin_transactions(instance_id, type, amount, account_id, category_id, currency,
				note, source, occurred_at, created_by)
			 VALUES(?,?,?,?,?,?,?,?,?,?)`,
			d.instanceID, d.typ, d.amount, d.accountID, d.categoryID, "CNY",
			d.name, "recurring", occurred, "system"); err != nil {
			tx.Rollback()
			continue
		}
		if _, err := tx.ExecContext(ctx,
			`UPDATE fin_recurring SET last_run_month=? WHERE id=?`, month, d.id); err != nil {
			tx.Rollback()
			continue
		}
		if err := tx.Commit(); err != nil {
			continue
		}
		run++
	}
	return run, nil
}

func boolInt(v bool) int {
	if v {
		return 1
	}
	return 0
}

// FormatCents 把分转换为元的字符串表示（供日志/导出复用）。
func FormatCents(c int64) string {
	return fmt.Sprintf("%.2f", float64(c)/100)
}

// ── 报表 ─────────────────────────────────────────────────────────

// ReportFilter 报表筛选条件（金额单位仍为分；类型仅含 expense/income，不含 transfer）。
type ReportFilter struct {
	Start      string   `json:"start"` // yyyy-mm-dd
	End        string   `json:"end"`   // yyyy-mm-dd
	Types      []string `json:"types"` // 收支类型：expense / income（空=全部）
	Categories []int64  `json:"categories"`
	NoCategory bool     `json:"no_category"` // 仅匹配未分类流水（category_id=0）
	PayMethods []string `json:"pay_methods"`
	AccountIDs []int64  `json:"account_ids"`
}

const maxReportRangeDays = 3660 // 报表时间范围上限：10 年（防零填充序列过长）

// Validate 校验并归一化筛选条件（原地去重、去空值；types 为空表示全部）。
func (f *ReportFilter) Validate() error {
	start, err := time.Parse("2006-01-02", f.Start)
	if err != nil {
		return errors.New("开始日期格式应为 yyyy-mm-dd")
	}
	end, err := time.Parse("2006-01-02", f.End)
	if err != nil {
		return errors.New("结束日期格式应为 yyyy-mm-dd")
	}
	if end.Before(start) {
		return errors.New("结束日期不能早于开始日期")
	}
	if end.Sub(start).Hours()/24 > maxReportRangeDays {
		return errors.New("报表时间范围最长 10 年")
	}
	seen := map[string]bool{}
	keep := f.Types[:0]
	for _, t := range f.Types {
		t = strings.TrimSpace(t)
		if t != "expense" && t != "income" || seen[t] {
			continue
		}
		seen[t] = true
		keep = append(keep, t)
	}
	if len(keep) == 0 {
		keep = []string{"expense", "income"}
	}
	f.Types = keep
	seenI := map[int64]bool{}
	keepI := f.Categories[:0]
	for _, id := range f.Categories {
		if id <= 0 || seenI[id] {
			continue
		}
		seenI[id] = true
		keepI = append(keepI, id)
	}
	f.Categories = keepI
	seenP := map[string]bool{}
	keepP := f.PayMethods[:0]
	for _, p := range f.PayMethods {
		p = strings.TrimSpace(p)
		if p == "" || seenP[p] {
			continue
		}
		seenP[p] = true
		keepP = append(keepP, p)
	}
	f.PayMethods = keepP
	seenA := map[int64]bool{}
	keepA := f.AccountIDs[:0]
	for _, id := range f.AccountIDs {
		if id <= 0 || seenA[id] {
			continue
		}
		seenA[id] = true
		keepA = append(keepA, id)
	}
	f.AccountIDs = keepA
	return nil
}

// FinSummary 报表汇总（金额单位：分）。
type FinSummary struct {
	Income  int64 `json:"income"`
	Expense int64 `json:"expense"`
	Balance int64 `json:"balance"`
	Count   int   `json:"count"`
}

// FinMonthStat 某月收支合计（金额单位：分）。
type FinMonthStat struct {
	Month   string `json:"month"` // yyyy-mm
	Income  int64  `json:"income"`
	Expense int64  `json:"expense"`
}

// FinCatStat 分类占比（按类型分组，percent 为该类型内的占比）。
type FinCatStat struct {
	Type       string  `json:"type"` // expense / income
	CategoryID int64   `json:"category_id"`
	Name       string  `json:"name"`
	Amount     int64   `json:"amount"` // 分
	Percent    float64 `json:"percent"`
}

// FinReportData 报表完整数据（序列含零值填充，前端可直接绘图）。
type FinReportData struct {
	Summary    FinSummary     `json:"summary"`
	ByDay      []FinDayStat   `json:"by_day"`
	ByMonth    []FinMonthStat `json:"by_month"`
	ByCategory []FinCatStat   `json:"by_category"`
}

// FinReport 已保存的报表（筛选条件快照）。
type FinReport struct {
	ID        int64        `json:"id"`
	Name      string       `json:"name"`
	Filters   ReportFilter `json:"filters"`
	Summary   FinSummary   `json:"summary"`
	CreatedBy string       `json:"created_by"`
	CreatedAt string       `json:"created_at"`
}

// inPlaceholders 生成 SQL IN 占位符：(?,?,?)。
func inPlaceholders(n int) string {
	if n <= 0 {
		return "(NULL)"
	}
	return "(" + strings.TrimRight(strings.Repeat("?,", n), ",") + ")"
}

// toAnyIDs []int64 → []any（供 SQL 参数拼接）。
func toAnyIDs(ids []int64) []any {
	out := make([]any, len(ids))
	for i, id := range ids {
		out[i] = id
	}
	return out
}

// finReportFrom 报表聚合查询的 FROM 段（JOIN 分类供分类/父分类筛选）。
const finReportFrom = `fin_transactions t LEFT JOIN fin_categories c ON c.id=t.category_id`

// reportWhere 报表查询的 WHERE 条件（日期按 occurred_at 字典序比较，可走索引）。
func (f *ReportFilter) reportWhere(instanceID int64) (string, []any) {
	where := []string{
		"t.instance_id=?", "t.deleted_at=''",
		"t.occurred_at >= ?", "t.occurred_at <= ?",
	}
	args := []any{instanceID, f.Start + " 00:00", f.End + " 23:59"}
	if len(f.Types) > 0 {
		where = append(where, "t.type IN "+inPlaceholders(len(f.Types)))
		for _, t := range f.Types {
			args = append(args, t)
		}
	}
	if len(f.Categories) > 0 {
		ph := inPlaceholders(len(f.Categories))
		where = append(where, "(t.category_id IN "+ph+" OR c.parent_id IN "+ph+")")
		args = append(args, toAnyIDs(f.Categories)...)
		args = append(args, toAnyIDs(f.Categories)...)
	}
	if f.NoCategory {
		where = append(where, "t.category_id=0")
	}
	if len(f.PayMethods) > 0 {
		where = append(where, "t.pay_method IN "+inPlaceholders(len(f.PayMethods)))
		for _, p := range f.PayMethods {
			args = append(args, p)
		}
	}
	if len(f.AccountIDs) > 0 {
		where = append(where, "t.account_id IN "+inPlaceholders(len(f.AccountIDs)))
		args = append(args, toAnyIDs(f.AccountIDs)...)
	}
	return " WHERE " + strings.Join(where, " AND "), args
}

// ReportSummary 报表汇总统计（不含序列，供列表/预览使用）。
func (r *FinanceRepo) ReportSummary(ctx context.Context, instanceID int64, f ReportFilter) (FinSummary, error) {
	if err := f.Validate(); err != nil {
		return FinSummary{}, err
	}
	cond, args := f.reportWhere(instanceID)
	var s FinSummary
	err := r.db.QueryRowContext(ctx,
		`SELECT COALESCE(SUM(CASE WHEN t.type='income' THEN t.amount ELSE 0 END),0),
		        COALESCE(SUM(CASE WHEN t.type='expense' THEN t.amount ELSE 0 END),0), COUNT(1)
		 FROM `+finReportFrom+cond, args...).Scan(&s.Income, &s.Expense, &s.Count)
	if err != nil {
		return FinSummary{}, err
	}
	s.Balance = s.Income - s.Expense
	return s, nil
}

// ReportData 报表完整数据：汇总 + 按日/按月序列（零值填充）+ 分类占比。
func (r *FinanceRepo) ReportData(ctx context.Context, instanceID int64, f ReportFilter) (FinReportData, error) {
	if err := f.Validate(); err != nil {
		return FinReportData{}, err
	}
	cond, args := f.reportWhere(instanceID)
	from := finReportFrom + cond
	var d FinReportData

	// 汇总
	if err := r.db.QueryRowContext(ctx,
		`SELECT COALESCE(SUM(CASE WHEN t.type='income' THEN t.amount ELSE 0 END),0),
		        COALESCE(SUM(CASE WHEN t.type='expense' THEN t.amount ELSE 0 END),0), COUNT(1)
		 FROM `+from, args...).Scan(&d.Summary.Income, &d.Summary.Expense, &d.Summary.Count); err != nil {
		return FinReportData{}, err
	}
	d.Summary.Balance = d.Summary.Income - d.Summary.Expense

	start, _ := time.Parse("2006-01-02", f.Start)
	end, _ := time.Parse("2006-01-02", f.End)

	// 按日序列（零值填充）
	rows, err := r.db.QueryContext(ctx,
		`SELECT substr(t.occurred_at,1,10),
		        COALESCE(SUM(CASE WHEN t.type='income' THEN t.amount ELSE 0 END),0),
		        COALESCE(SUM(CASE WHEN t.type='expense' THEN t.amount ELSE 0 END),0)
		 FROM `+from+` GROUP BY substr(t.occurred_at,1,10)`, args...)
	if err != nil {
		return FinReportData{}, err
	}
	byDay := map[string]FinDayStat{}
	for rows.Next() {
		var day string
		var inc, exp int64
		if err := rows.Scan(&day, &inc, &exp); err != nil {
			rows.Close()
			return FinReportData{}, err
		}
		byDay[day] = FinDayStat{Day: day, Income: inc, Expense: exp}
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return FinReportData{}, err
	}
	d.ByDay = []FinDayStat{}
	for day := start; !day.After(end); day = day.AddDate(0, 0, 1) {
		key := day.Format("2006-01-02")
		if v, ok := byDay[key]; ok {
			d.ByDay = append(d.ByDay, v)
		} else {
			d.ByDay = append(d.ByDay, FinDayStat{Day: key})
		}
	}

	// 按月序列（零值填充）
	rows, err = r.db.QueryContext(ctx,
		`SELECT substr(t.occurred_at,1,7),
		        COALESCE(SUM(CASE WHEN t.type='income' THEN t.amount ELSE 0 END),0),
		        COALESCE(SUM(CASE WHEN t.type='expense' THEN t.amount ELSE 0 END),0)
		 FROM `+from+` GROUP BY substr(t.occurred_at,1,7)`, args...)
	if err != nil {
		return FinReportData{}, err
	}
	byMonth := map[string]FinMonthStat{}
	for rows.Next() {
		var m string
		var inc, exp int64
		if err := rows.Scan(&m, &inc, &exp); err != nil {
			rows.Close()
			return FinReportData{}, err
		}
		byMonth[m] = FinMonthStat{Month: m, Income: inc, Expense: exp}
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return FinReportData{}, err
	}
	d.ByMonth = []FinMonthStat{}
	for m := start; !m.After(end); m = m.AddDate(0, 1, 0) {
		key := m.Format("2006-01")
		if v, ok := byMonth[key]; ok {
			d.ByMonth = append(d.ByMonth, v)
		} else {
			d.ByMonth = append(d.ByMonth, FinMonthStat{Month: key})
		}
	}

	// 分类占比（按类型分组；金额降序）
	rows, err = r.db.QueryContext(ctx,
		`SELECT t.type, t.category_id, COALESCE(c.name,''), SUM(t.amount)
		 FROM `+from+` GROUP BY t.type, t.category_id`, args...)
	if err != nil {
		return FinReportData{}, err
	}
	type catAgg struct {
		id   int64
		name string
		sum  int64
	}
	perType := map[string][]catAgg{}
	totalPerType := map[string]int64{}
	for rows.Next() {
		var typ string
		var ca catAgg
		if err := rows.Scan(&typ, &ca.id, &ca.name, &ca.sum); err != nil {
			rows.Close()
			return FinReportData{}, err
		}
		perType[typ] = append(perType[typ], ca)
		totalPerType[typ] += ca.sum
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return FinReportData{}, err
	}
	d.ByCategory = []FinCatStat{}
	for _, typ := range []string{"expense", "income"} {
		list := perType[typ]
		sort.Slice(list, func(i, j int) bool {
			if list[i].sum != list[j].sum {
				return list[i].sum > list[j].sum
			}
			return list[i].id < list[j].id
		})
		total := totalPerType[typ]
		for _, ca := range list {
			pct := float64(0)
			if total > 0 {
				pct = math.Round(float64(ca.sum) / float64(total) * 1000) / 10
			}
			d.ByCategory = append(d.ByCategory, FinCatStat{Type: typ, CategoryID: ca.id, Name: ca.name, Amount: ca.sum, Percent: pct})
		}
	}
	return d, nil
}

// ListReportTransactions 报表明细分页（默认 50/页，上限 200）。
func (r *FinanceRepo) ListReportTransactions(ctx context.Context, instanceID int64, f ReportFilter, page, pageSize int) (FinTransactionPage, error) {
	if err := f.Validate(); err != nil {
		return FinTransactionPage{}, err
	}
	if page <= 0 {
		page = 1
	}
	if pageSize <= 0 || pageSize > 200 {
		pageSize = 50
	}
	cond, args := f.reportWhere(instanceID)
	var total int
	if err := r.db.QueryRowContext(ctx, `SELECT COUNT(1) `+finTxFrom+cond, args...).Scan(&total); err != nil {
		return FinTransactionPage{}, err
	}
	rows, err := r.db.QueryContext(ctx, finTxSelect+cond+` ORDER BY t.occurred_at DESC, t.id DESC LIMIT ? OFFSET ?`,
		append(append([]any{}, args...), pageSize, (page-1)*pageSize)...)
	if err != nil {
		return FinTransactionPage{}, err
	}
	defer rows.Close()
	items := []FinTransaction{}
	for rows.Next() {
		t, err := scanFinTx(rows)
		if err != nil {
			return FinTransactionPage{}, err
		}
		items = append(items, t)
	}
	return FinTransactionPage{Items: items, Total: total, Page: page, PageSize: pageSize}, rows.Err()
}

// ExportReportTransactions 报表全部明细（导出用，不分页，按时间升序）。
func (r *FinanceRepo) ExportReportTransactions(ctx context.Context, instanceID int64, f ReportFilter) ([]FinTransaction, error) {
	if err := f.Validate(); err != nil {
		return nil, err
	}
	cond, args := f.reportWhere(instanceID)
	rows, err := r.db.QueryContext(ctx, finTxSelect+cond+` ORDER BY t.occurred_at ASC, t.id ASC`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	items := []FinTransaction{}
	for rows.Next() {
		t, err := scanFinTx(rows)
		if err != nil {
			return nil, err
		}
		items = append(items, t)
	}
	return items, rows.Err()
}

// CreateReport 保存一份报表（筛选条件快照），并计算其汇总。
func (r *FinanceRepo) CreateReport(ctx context.Context, instanceID int64, name string, f ReportFilter, user string) (FinReport, error) {
	if err := f.Validate(); err != nil {
		return FinReport{}, err
	}
	name = strings.TrimSpace(name)
	if name == "" {
		name = "报表 " + f.Start + "~" + f.End
	}
	b, err := json.Marshal(f)
	if err != nil {
		return FinReport{}, err
	}
	res, err := r.db.ExecContext(ctx,
		`INSERT INTO fin_reports (instance_id, name, filters, created_by, created_at, updated_at)
		 VALUES (?,?,?,?,datetime('now'),datetime('now'))`,
		instanceID, name, string(b), user)
	if err != nil {
		return FinReport{}, err
	}
	id, _ := res.LastInsertId()
	rep, err := r.GetReport(ctx, instanceID, id)
	if err != nil {
		return FinReport{}, err
	}
	rep.Summary, err = r.ReportSummary(ctx, instanceID, rep.Filters)
	return rep, err
}

// ListReports 报表列表（附各自汇总），按创建时间倒序。
func (r *FinanceRepo) ListReports(ctx context.Context, instanceID int64) ([]FinReport, error) {
	rows, err := r.db.QueryContext(ctx,
		`SELECT id, name, filters, created_by, created_at FROM fin_reports WHERE instance_id=? ORDER BY id DESC`, instanceID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FinReport{}
	for rows.Next() {
		var rep FinReport
		var fb string
		if err := rows.Scan(&rep.ID, &rep.Name, &fb, &rep.CreatedBy, &rep.CreatedAt); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(fb), &rep.Filters); err != nil {
			return nil, err
		}
		rep.Summary, err = r.ReportSummary(ctx, instanceID, rep.Filters)
		if err != nil {
			return nil, err
		}
		out = append(out, rep)
	}
	return out, rows.Err()
}

// GetReport 取一份报表（不含汇总；汇总由 ReportData/ReportSummary 计算）。
func (r *FinanceRepo) GetReport(ctx context.Context, instanceID, id int64) (FinReport, error) {
	var rep FinReport
	var fb string
	err := r.db.QueryRowContext(ctx,
		`SELECT id, name, filters, created_by, created_at FROM fin_reports WHERE id=? AND instance_id=?`, id, instanceID).
		Scan(&rep.ID, &rep.Name, &fb, &rep.CreatedBy, &rep.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return FinReport{}, ErrNotFound
	}
	if err != nil {
		return FinReport{}, err
	}
	if err := json.Unmarshal([]byte(fb), &rep.Filters); err != nil {
		return FinReport{}, err
	}
	return rep, nil
}

// DeleteReport 删除一份报表。
func (r *FinanceRepo) DeleteReport(ctx context.Context, instanceID, id int64) error {
	res, err := r.db.ExecContext(ctx, `DELETE FROM fin_reports WHERE id=? AND instance_id=?`, id, instanceID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// PayMethodLabel 支付方式 key → 中文名（CSV 导出用；未识别的 key 原样返回）。
func PayMethodLabel(key string) string {
	switch key {
	case "alipay":
		return "支付宝"
	case "wechat":
		return "微信支付"
	case "bankcard":
		return "银行卡"
	case "credit":
		return "信用卡"
	case "cash":
		return "现金"
	case "other":
		return "其他"
	default:
		return key
	}
}
