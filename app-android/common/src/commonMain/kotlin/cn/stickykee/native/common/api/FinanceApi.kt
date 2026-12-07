package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.json.*

/**
 * 财务域 API 封装（对齐 server/internal/api/router.go 中 /finance/* 路由）。
 * 金额单位：分（Long），UI 层格式化时 ÷100。
 */
class FinanceApi(private val client: ApiClient) {

    // ==================== 账户 ====================

    /** 列出全部账户（含余额）。 */
    suspend fun listAccounts(): List<FinAccount> =
        client.http.get("/finance/accounts").body()

    /** 创建账户。 */
    suspend fun createAccount(input: FinAccountInput): FinAccount =
        client.http.post("/finance/accounts") { setBody(input) }.body()

    /** 更新账户。 */
    suspend fun updateAccount(id: Long, input: FinAccountInput): FinAccount =
        client.http.put("/finance/accounts/$id") { setBody(input) }.body()

    /** 删除账户（空响应）。 */
    suspend fun deleteAccount(id: Long): Map<String, String> =
        runCatching { client.http.delete("/finance/accounts/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    /** 归档/取消归档。 */
    suspend fun archiveAccount(id: Long): FinAccount =
        client.http.post("/finance/accounts/$id/archive").body()

    // ==================== 分类 ====================

    /** 列出全部分类（含 children 树形）。 */
    suspend fun listCategories(): List<FinCategory> =
        client.http.get("/finance/categories").body()

    /** 创建分类。 */
    suspend fun createCategory(input: FinCategoryInput): FinCategory =
        client.http.post("/finance/categories") { setBody(input) }.body()

    /** 更新分类。 */
    suspend fun updateCategory(id: Long, input: FinCategoryInput): FinCategory =
        client.http.put("/finance/categories/$id") { setBody(input) }.body()

    /** 删除分类。 */
    suspend fun deleteCategory(id: Long): Map<String, String> =
        runCatching { client.http.delete("/finance/categories/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 流水 ====================

    /** 查询流水（多条件可选过滤）。 */
    suspend fun listTransactions(
        accountId: Long? = null,
        categoryId: Long? = null,
        type: String? = null,
        from: String? = null,
        to: String? = null,
        page: Int? = null,
        size: Int? = null,
    ): List<FinTransaction> = client.http.get("/finance/transactions") {
        if (accountId != null) url.parameters.append("account_id", accountId.toString())
        if (categoryId != null) url.parameters.append("category_id", categoryId.toString())
        if (type != null) url.parameters.append("type", type)
        if (from != null) url.parameters.append("from", from)
        if (to != null) url.parameters.append("to", to)
        if (page != null) url.parameters.append("page", page.toString())
        if (size != null) url.parameters.append("size", size.toString())
    }.body()

    /** 单笔流水详情。 */
    suspend fun getTransaction(id: Long): FinTransaction =
        client.http.get("/finance/transactions/$id").body()

    /** 创建流水。 */
    suspend fun createTransaction(input: FinTransactionInput): FinTransaction =
        client.http.post("/finance/transactions") { setBody(input) }.body()

    /** 更新流水。 */
    suspend fun updateTransaction(id: Long, input: FinTransactionInput): FinTransaction =
        client.http.put("/finance/transactions/$id") { setBody(input) }.body()

    /** 删除流水。 */
    suspend fun deleteTransaction(id: Long): Map<String, String> =
        runCatching { client.http.delete("/finance/transactions/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 统计/报表 ====================

    /**
     * 月度统计汇总（对齐服务端 GET /finance/stats?month=yyyy-MM）。
     * 返回强类型 FinStats（含总收支/分类占比/每日收支/预算进度），不再用 Map 动态解析。
     * @param month 形如 "2026-12"；null 表示当月。
     */
    suspend fun stats(month: String? = null): FinStats =
        client.http.get("/finance/stats") {
            if (month != null) url.parameters.append("month", month)
        }.body()

    // ==================== 预算 ====================

    /**
     * 月度预算设置（对齐服务端）。
     * 预算数据已含在 FinStats.budgets 里；此方法用于批量覆盖设置预算金额。
     */
    suspend fun setBudget(inputs: List<FinBudgetInput>): Map<String, String> =
        client.http.put("/finance/budget") { setBody(inputs) }.body()

    // ==================== 导入导出 ====================

    /** 导入 CSV 文本。 */
    suspend fun importCsv(csv: String): Map<String, Any> {
        val resp = client.http.post("/finance/import/csv") {
            contentType(ContentType("text", "csv"))
            setBody(csv)
        }.body<JsonObject>()
        return resp.toAnyMap()
    }

    /** 导出 CSV 文本。 */
    suspend fun exportCsv(from: String? = null, to: String? = null): String =
        client.http.get("/finance/export/csv") {
            if (from != null) url.parameters.append("from", from)
            if (to != null) url.parameters.append("to", to)
        }.body()

    // ==================== JsonElement → Map 转换工具 ====================

    private fun JsonObject.toAnyMap(): Map<String, Any> =
        entries.associate { (key, value) -> key to value.toAny() }

    private fun JsonElement.toAnyMap(): Map<String, Any> =
        (this as? JsonObject)?.toAnyMap() ?: emptyMap()

    private fun JsonElement.toAny(): Any = when (this) {
        is JsonNull -> ""
        is JsonPrimitive -> when {
            isString -> content
            booleanOrNull != null -> booleanOrNull!!
            longOrNull != null -> longOrNull!!
            doubleOrNull != null -> doubleOrNull!!
            else -> content
        }
        is JsonObject -> toAnyMap()
        is JsonArray -> map { it.toAny() }
    }
}
