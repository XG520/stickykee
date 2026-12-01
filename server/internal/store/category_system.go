package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

// 统一分类体系：fin_categories 同时作为记账、库存、计划的唯一分类来源。
// 每个分类通过 module_finance / module_inventory / module_plan 三个开关控制
// 在对应模块中的可见性，任意模块的分类变更都会立即影响其余模块。

// inventoryCategoryGroup 库存默认分类分组（与历史前端预设保持一致，便于旧数据按名称回填）。
type inventoryCategoryGroup struct {
	name   string
	icon   string
	leaves []string
}

var inventoryCategoryGroups = []inventoryCategoryGroup{
	{"食品饮料", "local_grocery_store", []string{"蔬菜", "水果", "肉禽蛋", "水产", "乳品", "主食粮油", "零食", "饮料", "酒水", "调味品", "冷冻食品", "熟食"}},
	{"药品保健", "medical_services", []string{"药品", "保健品", "医疗器械"}},
	{"日化清洁", "cleaning_services", []string{"日用品", "清洁用品", "纸品", "个护美妆"}},
	{"家居厨房", "kitchen", []string{"厨房用品", "家居用品", "收纳整理"}},
	{"其他用品", "category", []string{"宠物用品", "母婴用品", "文具", "电子配件", "其他"}},
}

// inventoryPhysicalExpenseNames 记账默认支出分类中与实物商品相关的名称，
// 首次初始化时默认对库存模块可见；其余（餐饮、旅游、交通等）默认隐藏。
var inventoryPhysicalExpenseNames = map[string]bool{
	"食品":   true,
	"日用":   true,
	"购物":   true,
	"医疗":   true,
	"宠物":   true,
	"其他支出": true,
}

// EnsureCategorySystem 为实例补齐统一分类体系（幂等）：
//  1. 修正默认分类的模块可见性（仅首次，避免覆盖用户后续配置）；
//  2. 补种库存分类目录，使其纳入统一分类表；
//  3. 按名称回填历史库存物品的 category_id。
func EnsureCategorySystem(ctx context.Context, db *sql.DB, instanceID int64) error {
	if instanceID <= 0 {
		return nil
	}
	flagKey := fmt.Sprintf("fin_cat_modules_v1_%d", instanceID)
	var flag string
	err := db.QueryRowContext(ctx, `SELECT value FROM prefs WHERE key=?`, flagKey).Scan(&flag)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	if flag == "" {
		if err := seedInventoryCategories(ctx, db, instanceID); err != nil {
			return err
		}
		if _, err := db.ExecContext(ctx,
			`INSERT INTO prefs(key, value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value`,
			flagKey, "1"); err != nil {
			return err
		}
	}
	return backfillInventoryCategoryIDs(ctx, db, instanceID)
}

// seedInventoryCategories 首次初始化：设置默认分类的库存可见性，并补种库存分类目录。
func seedInventoryCategories(ctx context.Context, db *sql.DB, instanceID int64) error {
	rows, err := db.QueryContext(ctx,
		`SELECT id, name, type FROM fin_categories WHERE instance_id=? AND parent_id=0`, instanceID)
	if err != nil {
		return err
	}
	type rootCat struct {
		id   int64
		name string
		typ  string
	}
	var roots []rootCat
	for rows.Next() {
		var c rootCat
		if err := rows.Scan(&c.id, &c.name, &c.typ); err != nil {
			rows.Close()
			return err
		}
		roots = append(roots, c)
	}
	if err := rows.Err(); err != nil {
		rows.Close()
		return err
	}
	rows.Close()
	// 记账/计划默认全部可见；库存仅实物相关支出默认可见。
	for _, c := range roots {
		inventory := 0
		if c.typ == "expense" && inventoryPhysicalExpenseNames[c.name] {
			inventory = 1
		}
		if _, err := db.ExecContext(ctx,
			`UPDATE fin_categories SET module_finance=1, module_plan=1, module_inventory=? WHERE id=? AND instance_id=?`,
			inventory, c.id, instanceID); err != nil {
			return err
		}
	}
	for gi, g := range inventoryCategoryGroups {
		rootID, err := ensureCategoryRoot(ctx, db, instanceID, g.name, g.icon, gi)
		if err != nil {
			return err
		}
		for li, leaf := range g.leaves {
			// 已存在同名分类（用户自建或历史数据）时绝不重复插入，
			// 只确保其对库存模块可见，避免破坏用户既有分类结构。
			var existingID int64
			var existingType string
			err := db.QueryRowContext(ctx,
				`SELECT id, type FROM fin_categories WHERE instance_id=? AND name=? ORDER BY parent_id, id LIMIT 1`,
				instanceID, leaf).Scan(&existingID, &existingType)
			if err == nil {
				// 只对支出分类开启库存可见，收入分类保持原状
				if existingType == "expense" {
					if _, uerr := db.ExecContext(ctx,
						`UPDATE fin_categories SET module_inventory=1 WHERE id=? AND instance_id=?`,
						existingID, instanceID); uerr != nil {
						return uerr
					}
				}
				continue
			}
			if !errors.Is(err, sql.ErrNoRows) {
				return err
			}
			if _, err := db.ExecContext(ctx,
				`INSERT INTO fin_categories(instance_id, name, type, parent_id, icon, sort,
					module_finance, module_inventory, module_plan)
				 VALUES(?,?,?,?,?,?,?,?,?)`,
				instanceID, leaf, "expense", rootID, "label", li,
				1, 1, 1); err != nil {
				return err
			}
		}
	}
	return nil
}

// ensureCategoryRoot 确保库存分组（一级分类）存在，返回其 ID。
func ensureCategoryRoot(ctx context.Context, db *sql.DB, instanceID int64, name, icon string, sort int) (int64, error) {
	if _, err := db.ExecContext(ctx,
		`INSERT INTO fin_categories(instance_id, name, type, parent_id, icon, sort,
			module_finance, module_inventory, module_plan)
		 SELECT ?,?,?,?,?,?,?,?,? WHERE NOT EXISTS (
		   SELECT 1 FROM fin_categories WHERE instance_id=? AND type='expense' AND name=? AND parent_id=0
		 )`,
		instanceID, name, "expense", 0, icon, sort, 1, 1, 1, instanceID, name); err != nil {
		return 0, err
	}
	var id int64
	err := db.QueryRowContext(ctx,
		`SELECT id FROM fin_categories WHERE instance_id=? AND type='expense' AND name=? AND parent_id=0 ORDER BY id LIMIT 1`,
		instanceID, name).Scan(&id)
	return id, err
}

// backfillInventoryCategoryIDs 按分类名称把历史库存物品关联到统一分类 ID。
// 只处理仍为 0 的行；匹配不到时保持 0（用 COALESCE 兜底，避免 NULL 触发 NOT NULL 约束）。
func backfillInventoryCategoryIDs(ctx context.Context, db *sql.DB, instanceID int64) error {
	_, err := db.ExecContext(ctx,
		`UPDATE inventory_items SET category_id = COALESCE((
		   SELECT c.id FROM fin_categories c
		   WHERE c.instance_id = inventory_items.instance_id
		     AND c.name = inventory_items.category
		     AND c.module_inventory = 1
		   ORDER BY c.parent_id LIMIT 1), 0)
		 WHERE instance_id=? AND category_id=0 AND category<>''`, instanceID)
	return err
}

// buildCategoryTree 把扁平分类按 parent_id 组装成一级分类 + children。
func buildCategoryTree(all []FinCategory) []FinCategory {
	children := map[int64][]FinCategory{}
	roots := []FinCategory{}
	for _, c := range all {
		if c.ParentID == 0 {
			roots = append(roots, c)
		} else {
			children[c.ParentID] = append(children[c.ParentID], c)
		}
	}
	for i := range roots {
		if ch, ok := children[roots[i].ID]; ok {
			roots[i].Children = ch
		} else {
			roots[i].Children = []FinCategory{}
		}
	}
	return roots
}
