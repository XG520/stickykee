package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinAccountInput
import cn.stickykee.nativeapp.common.model.FinBudgetInput
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinCategoryInput
import cn.stickykee.nativeapp.common.model.FinExport
import cn.stickykee.nativeapp.common.model.FinNoteSuggestion
import cn.stickykee.nativeapp.common.model.FinReportData
import cn.stickykee.nativeapp.common.model.FinReportFilter
import cn.stickykee.nativeapp.common.model.FinStats
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.common.model.FinTransactionInput
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 财务域 API（对齐 server/internal/api/router.go 的 finance 路由）。
 * 金额单位：分（Long），UI 格式化时 ÷100。
 *
 * 端点核对（服务端真实存在，勿臆造）：
 *  GET/POST/PUT/DELETE  accounts、categories、transactions、recurring
 *  GET  stats/budgets/trend/export/reports，POST reports/data、reports/transactions
 *  POST transfer / recognize / notification / import，PUT budgets
 */
class FinanceApi(private val api: ApiClient) {

    // ==================== 账户 ====================

    suspend fun listAccounts(all: Boolean = false): List<FinAccount> =
        api.get("finance/accounts", if (all) mapOf("all" to "1") else emptyMap())

    suspend fun createAccount(input: FinAccountInput): FinAccount =
        api.post("finance/accounts", input)

    suspend fun updateAccount(id: Long, input: FinAccountInput): FinAccount =
        api.put("finance/accounts/$id", input)

    suspend fun deleteAccount(id: Long) {
        api.delete<JsonElement>("finance/accounts/$id")
    }

    // ==================== 分类 ====================

    suspend fun listCategories(type: String? = null, module: String? = null): List<FinCategory> =
        api.get("finance/categories", mapOf("type" to type, "module" to module))

    /** 历史备注推荐（GET /finance/notes/suggestions?q=&limit=）。 */
    suspend fun suggestNotes(q: String = "", limit: Int = 8): List<FinNoteSuggestion> =
        api.get(
            "finance/notes/suggestions",
            mapOf("q" to q, "limit" to limit.toString()),
        )

    suspend fun createCategory(input: FinCategoryInput): FinCategory =
        api.post("finance/categories", input)

    suspend fun updateCategory(id: Long, input: FinCategoryInput): FinCategory =
        api.put("finance/categories/$id", input)

    suspend fun deleteCategory(id: Long) {
        api.delete<JsonElement>("finance/categories/$id")
    }

    /** 删除分类时把存量流水迁移到目标分类（单事务，服务端保证）。 */
    suspend fun migrateCategory(id: Long, targetId: Long) {
        api.postUnit("finance/categories/$id/migrate", buildJsonObject { put("target_id", targetId) })
    }

    // ==================== 流水 ====================

    /** 流水分页响应（含 total），明细页的笔数与「加载更多」需要它。 */
    suspend fun listTransactionsPage(
        month: String? = null,
        day: String? = null,
        accountId: Long? = null,
        categoryId: Long? = null,
        type: String? = null,
        q: String? = null,
        page: Int? = null,
        pageSize: Int? = null,
    ): FinTransactionPage = api.get<FinTransactionPage>(
        "finance/transactions",
        mapOf(
            "month" to month,
            "day" to day,
            "account" to accountId?.toString(),
            "category" to categoryId?.toString(),
            "type" to type,
            "q" to q,
            "page" to page?.toString(),
            "page_size" to pageSize?.toString(),
        ),
    )

    suspend fun listTransactions(
        month: String? = null,
        day: String? = null,
        accountId: Long? = null,
        categoryId: Long? = null,
        type: String? = null,
        q: String? = null,
        page: Int? = null,
        pageSize: Int? = null,
    ): List<FinTransaction> =
        listTransactionsPage(month, day, accountId, categoryId, type, q, page, pageSize).items

    suspend fun createTransaction(input: FinTransactionInput): FinTransaction =
        api.post("finance/transactions", input)

    suspend fun updateTransaction(id: Long, input: FinTransactionInput): FinTransaction =
        api.put("finance/transactions/$id", input)

    suspend fun deleteTransaction(id: Long) {
        api.delete<JsonElement>("finance/transactions/$id")
    }

    suspend fun restoreTransaction(id: Long) {
        api.postUnit("finance/transactions/$id/restore")
    }

    /** 账户间转账（服务端生成一对流水）。 */
    suspend fun transfer(body: JsonElement): JsonElement =
        api.postJson("finance/transfer", body)

    // ==================== 统计 / 报表 ====================

    /** 月度统计（GET /finance/stats?month=yyyy-MM）；null=当月。 */
    suspend fun stats(month: String? = null): FinStats =
        api.get("finance/stats", mapOf("month" to month))

    /** 月度收支趋势（GET /finance/trend?months=N）。 */
    suspend fun trend(months: Int = 6): JsonElement =
        api.getJson("finance/trend", mapOf("months" to months.toString()))

    /** 实时聚合报表数据（POST /finance/reports/data），供图表页按任意区间绘图。 */
    suspend fun reportData(filter: FinReportFilter): FinReportData =
        api.post("finance/reports/data", ReportDataRequest(filter))

    /** 按筛选条件分页取流水（POST /finance/reports/transactions），供图表点选明细。 */
    suspend fun reportTransactions(
        filter: FinReportFilter,
        page: Int = 1,
        pageSize: Int = 20,
    ): FinTransactionPage =
        api.post("finance/reports/transactions", ReportTxRequest(filter, page, pageSize))

    // ==================== 预算 ====================

    /** 批量覆盖设置月度预算（PUT /finance/budgets?month=）。 */
    suspend fun setBudget(inputs: List<FinBudgetInput>, month: String? = null) {
        api.put<BudgetPayload, JsonElement>(
            "finance/budgets",
            BudgetPayload(inputs),
            mapOf("month" to month),
        )
    }

    // ==================== 导入 / 导出 / 识别 ====================

    /** 官方账单 CSV 导入（POST /finance/import，commit=false 仅预览）。 */
    suspend fun importBill(content: String, accountId: Long = 0, commit: Boolean): JsonElement =
        api.postJson(
            "finance/import",
            buildJsonObject {
                put("content", content)
                put("account_id", accountId)
                put("commit", commit)
            },
        )

    /** 当月流水 CSV 导出（GET /finance/export?month=，响应信封内是带 BOM 的 CSV 文本）。 */
    suspend fun exportCsv(month: String? = null): FinExport =
        api.get("finance/export", mapOf("month" to month))

    /** 账单图片/文本识别（POST /finance/recognize）。 */
    suspend fun recognize(image: String): JsonElement =
        api.postJson("finance/recognize", buildJsonObject { put("image", image) })

    /** 安卓通知自动记账（POST /finance/notification）。 */
    suspend fun notification(body: JsonElement): JsonElement =
        api.postJson("finance/notification", body)

    /** 将 JsonElement 按原始 JSON 发送（供自动记账队列透传）。 */
    suspend fun postRaw(path: String, body: JsonElement): JsonElement =
        api.postJson(path, body)

    @Serializable
    private data class BudgetPayload(val items: List<FinBudgetInput>)

    /** POST /finance/reports/data 请求体。 */
    @Serializable
    private data class ReportDataRequest(val filters: FinReportFilter)

    /** POST /finance/reports/transactions 请求体。 */
    @Serializable
    private data class ReportTxRequest(
        val filters: FinReportFilter,
        val page: Int,
        @SerialName("page_size") val pageSize: Int,
    )

    /** 流水分页响应（对齐 store.FinTransactionPage）。 */
    @Serializable
    data class FinTransactionPage(
        val items: List<FinTransaction> = emptyList(),
        val total: Int = 0,
        val page: Int = 1,
        @kotlinx.serialization.SerialName("page_size") val pageSize: Int = 50,
    )
}
