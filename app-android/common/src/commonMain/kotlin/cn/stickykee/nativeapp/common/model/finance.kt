package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 金额约定：所有金额字段单位为「分」（Long），不做浮点；UI 层格式化时 ÷100。
 * 对齐服务端 server/internal/store/finance_repo.go。
 */

/** 账户（cash/credit/debit/ewallet/savings）。 */
@Serializable
data class FinAccount(
    val id: Long, // 账户 id
    val name: String, // 账户名
    val kind: String, // 类型：cash / credit / debit / ewallet / savings
    val currency: String, // 币种：CNY / USD ...
    @SerialName("opening_balance") val openingBalance: Long, // 初始余额（分）
    val icon: String, // 图标
    val sort: Int, // 排序
    val archived: Boolean, // 是否归档
    val balance: Long, // 当前余额（服务端计算，分）
)

/** 创建/更新账户请求体。 */
@Serializable
data class FinAccountInput(
    val name: String, // 账户名
    val kind: String, // 类型
    val currency: String, // 币种
    @SerialName("opening_balance") val openingBalance: Long, // 初始余额（分）
    val icon: String, // 图标
    val sort: Int, // 排序
)

/** 分类（支持树形，children 为子分类）。 */
@Serializable
data class FinCategory(
    val id: Long, // 分类 id
    val name: String, // 分类名
    val type: String, // 类型：expense / income / transfer
    @SerialName("parent_id") val parentId: Long, // 父分类 id（0=顶级）
    val icon: String, // 图标
    val sort: Int, // 排序
    @SerialName("monthly_budget") val monthlyBudget: Long, // 月度预算（分，0=无预算）
    @SerialName("module_finance") val moduleFinance: Boolean, // 启用记账模块
    @SerialName("module_inventory") val moduleInventory: Boolean, // 启用库存模块
    @SerialName("module_plan") val modulePlan: Boolean, // 启用计划模块
    val usage: Int, // 使用次数（服务端统计）
    val children: List<FinCategory>? = null, // 子分类（树形返回）
)

/** 创建/更新分类请求体（module_* 可空 Boolean?，对应 Go *bool）。 */
@Serializable
data class FinCategoryInput(
    val name: String, // 分类名
    val type: String, // 类型：expense / income / transfer
    @SerialName("parent_id") val parentId: Long, // 父分类 id
    val icon: String, // 图标
    val sort: Int, // 排序
    @SerialName("monthly_budget") val monthlyBudget: Long, // 月度预算（分）
    @SerialName("module_finance") val moduleFinance: Boolean? = null,
    @SerialName("module_inventory") val moduleInventory: Boolean? = null,
    @SerialName("module_plan") val modulePlan: Boolean? = null,
)

/** 流水（一笔账目）。 */
@Serializable
data class FinTransaction(
    val id: Long, // 流水 id
    val type: String, // 类型：expense / income / transfer
    val amount: Long, // 金额（分，正数；方向看 type）
    @SerialName("account_id") val accountId: Long, // 账户 id
    @SerialName("account_name") val accountName: String, // 账户名（服务端填充）
    @SerialName("to_account_id") val toAccountId: Long, // 转账目标账户（非 transfer 时为 0）
    @SerialName("to_account_name") val toAccountName: String, // 转账目标账户名
    @SerialName("category_id") val categoryId: Long, // 分类 id
    @SerialName("category_name") val categoryName: String, // 分类名（服务端填充）
    @SerialName("category_parent") val categoryParent: String, // 父分类名
    val currency: String, // 币种
    @SerialName("orig_amount") val origAmount: Long, // 原币金额（分，非本币时）
    @SerialName("fx_rate") val fxRate: Double, // 汇率
    val note: String, // 备注
    val tags: String, // 逗号分隔标签
    val source: String, // 来源：manual / notification / import / ocr
    @SerialName("pay_method") val payMethod: String, // 支付方式
    @SerialName("ref_type") val refType: String, // 关联类型
    @SerialName("ref_id") val refId: Long, // 关联 id
    @SerialName("occurred_at") val occurredAt: String, // 发生时间（RFC3339）
    @SerialName("created_by") val createdBy: String, // 创建人
    @SerialName("created_at") val createdAt: String, // 创建时间
    @SerialName("updated_at") val updatedAt: String, // 更新时间
)

/** 创建/更新流水请求体。 */
@Serializable
data class FinTransactionInput(
    val type: String, // 类型：expense / income / transfer
    val amount: Long, // 金额（分）
    @SerialName("account_id") val accountId: Long, // 账户 id
    @SerialName("to_account_id") val toAccountId: Long = 0, // 转账目标账户（transfer 时必填）
    @SerialName("category_id") val categoryId: Long = 0, // 分类 id
    val currency: String, // 币种
    @SerialName("orig_amount") val origAmount: Long = 0, // 原币金额（分）
    @SerialName("fx_rate") val fxRate: Double = 0.0, // 汇率
    val note: String = "", // 备注
    val tags: String = "", // 逗号分隔标签
    @SerialName("pay_method") val payMethod: String = "", // 支付方式
    @SerialName("occurred_at") val occurredAt: String, // 发生时间（RFC3339）
)

/** 历史备注推荐项（GET /finance/notes/suggestions）。 */
@Serializable
data class FinNoteSuggestion(
    val note: String = "",
    val count: Int = 0,
    @SerialName("last_used_at") val lastUsedAt: String = "",
)

/** 识图候选流水：amount 单位为分，occurred_at 为 "yyyy-MM-dd HH:mm"。 */
@Serializable
data class FinRecognizedItem(
    val type: String = "expense",
    val amount: Long = 0,
    val category: String = "",
    val note: String = "",
    val tags: String = "",
    @SerialName("occurred_at") val occurredAt: String = "",
)

/** 月度预算请求体（批量设置）。 */
@Serializable
data class FinBudgetInput(
    @SerialName("category_id") val categoryId: Long, // 分类 id
    val amount: Long, // 预算金额（分）
)

// ==================== 统计/报表（对齐 FinStats） ====================

/** 分类支出占比。 */
@Serializable
data class FinCategoryStat(
    @SerialName("category_id") val categoryId: Long, // 分类 id
    val name: String, // 分类名
    val amount: Long, // 支出金额（分）
    val percent: Double, // 占比 %（服务端已算好）
)

/** 单日收支合计（收支日历用）。 */
@Serializable
data class FinDayStat(
    val day: String, // 日期 yyyy-MM-dd
    val expense: Long, // 当日支出（分）
    val income: Long, // 当日收入（分）
)

/** 分类预算进度。 */
@Serializable
data class FinBudgetProgress(
    @SerialName("category_id") val categoryId: Long, // 分类 id
    val name: String, // 分类名
    val budget: Long, // 预算（分）
    val spent: Long, // 已花（分）
    val left: Long, // 剩余（分）
    val pct: Int, // 已用百分比
)

/**
 * 月度统计汇总（对齐 server/internal/store/finance_repo.go FinStats）。
 * 报表页直接消费此强类型，不再用 Map<String, Any> 动态解析。
 */
@Serializable
data class FinStats(
    val month: String, // 月份 yyyy-MM
    val expense: Long, // 总支出（分）
    val income: Long, // 总收入（分）
    val balance: Long, // 净额 = income - expense（分）
    @SerialName("budget_total") val budgetTotal: Long, // 预算总额（分）
    @SerialName("budget_left") val budgetLeft: Long, // 预算剩余（分）
    @SerialName("budget_pct") val budgetPct: Int, // 预算已用百分比
    @SerialName("budget_overall") val budgetOverall: Boolean, // 是否启用了总预算
    @SerialName("by_category") val byCategory: List<FinCategoryStat> = emptyList(), // 分类支出占比
    @SerialName("by_day") val byDay: List<FinDayStat> = emptyList(), // 每日收支
    @SerialName("by_account") val byAccount: List<FinAccount> = emptyList(), // 各账户余额
    val budgets: List<FinBudgetProgress> = emptyList(), // 各分类预算进度
)

// ==================== 报表实时聚合（图表页） ====================
// 对齐 server/internal/store/finance_repo.go 的 ReportFilter / FinReportData：
// 图表页按任意区间（周/月/年/自定义）直接取聚合结果，无需先保存报表。

/** 报表筛选条件（日期为 yyyy-MM-dd，含首尾两天）。 */
@Serializable
data class FinReportFilter(
    val start: String = "", // 开始日期
    val end: String = "", // 结束日期
    val types: List<String> = emptyList(), // expense / income（空=全部）
    val categories: List<Long> = emptyList(), // 分类 id（空=不限）
    @SerialName("no_category") val noCategory: Boolean = false, // 仅未分类流水
)

/** 报表汇总（金额单位：分）。 */
@Serializable
data class FinSummary(
    val income: Long = 0, // 收入合计
    val expense: Long = 0, // 支出合计
    val balance: Long = 0, // 结余
    val count: Int = 0, // 笔数
)

/** 某月收支合计（趋势按月聚合时使用）。 */
@Serializable
data class FinMonthStat(
    val month: String = "", // yyyy-MM
    val income: Long = 0, // 收入
    val expense: Long = 0, // 支出
)

/** 分类占比（按类型分组，percent 为该类型内占比）。 */
@Serializable
data class FinCatStat(
    val type: String = "", // expense / income
    @SerialName("category_id") val categoryId: Long = 0, // 分类 id（0=未分类）
    val name: String = "", // 分类名
    val amount: Long = 0, // 金额（分）
    val percent: Double = 0.0, // 占比 %
)

/** 报表完整数据（服务端已做零值填充，可直接绘图）。 */
@Serializable
data class FinReportData(
    val summary: FinSummary = FinSummary(), // 汇总
    @SerialName("by_day") val byDay: List<FinDayStat> = emptyList(), // 逐日收支
    @SerialName("by_month") val byMonth: List<FinMonthStat> = emptyList(), // 逐月收支
    @SerialName("by_category") val byCategory: List<FinCatStat> = emptyList(), // 分类占比
)

/** CSV 导出结果（GET /finance/export，content 为带 BOM 的 CSV 文本）。 */
@Serializable
data class FinExport(
    val filename: String = "", // 建议文件名
    val content: String = "", // CSV 内容
)
