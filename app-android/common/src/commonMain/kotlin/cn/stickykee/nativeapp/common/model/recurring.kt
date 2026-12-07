package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 周期账单（对齐 server/internal/store/finance_repo.go FinRecurring）。
 * 每月固定日期自动生成一笔流水的模板。
 */
@Serializable
data class FinRecurring(
    val id: Long, // 周期账单 id
    val name: String, // 名称（如「房租」「话费」）
    val type: String, // 类型：expense / income / transfer
    val amount: Long, // 金额（分）
    @SerialName("account_id") val accountId: Long, // 账户 id
    @SerialName("account_name") val accountName: String, // 账户名（服务端填充）
    @SerialName("category_id") val categoryId: Long, // 分类 id
    @SerialName("category_name") val categoryName: String, // 分类名（服务端填充）
    @SerialName("day_of_month") val dayOfMonth: Int, // 每月几号（1-31）
    val enabled: Boolean, // 是否启用
    @SerialName("last_run_month") val lastRunMonth: String, // 上次执行月份 yyyy-MM
)

/** 创建/更新周期账单请求体。 */
@Serializable
data class FinRecurringInput(
    val name: String, // 名称
    val type: String, // 类型：expense / income / transfer
    val amount: Long, // 金额（分）
    @SerialName("account_id") val accountId: Long, // 账户 id
    @SerialName("category_id") val categoryId: Long, // 分类 id
    @SerialName("day_of_month") val dayOfMonth: Int, // 每月几号（1-31）
    val enabled: Boolean, // 是否启用
)
