package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.FinRecurring
import cn.stickykee.native.common.model.FinRecurringInput
import io.ktor.client.call.*
import io.ktor.client.request.*

/**
 * 周期账单 API 封装（对齐 server/internal/api/router.go 中 /finance/recurring 路由）。
 */
class RecurringApi(private val client: ApiClient) {

    /** 列出全部周期账单。 */
    suspend fun listRecurring(): List<FinRecurring> =
        client.http.get("/finance/recurring").body()

    /** 创建周期账单。 */
    suspend fun createRecurring(input: FinRecurringInput): FinRecurring =
        client.http.post("/finance/recurring") { setBody(input) }.body()

    /** 更新周期账单。 */
    suspend fun updateRecurring(id: Long, input: FinRecurringInput): FinRecurring =
        client.http.put("/finance/recurring/$id") { setBody(input) }.body()

    /** 删除周期账单（空响应）。 */
    suspend fun deleteRecurring(id: Long): Map<String, String> =
        runCatching { client.http.delete("/finance/recurring/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())
}
