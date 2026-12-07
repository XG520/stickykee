package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.FinRecurring
import cn.stickykee.nativeapp.common.model.FinRecurringInput
import kotlinx.serialization.json.JsonElement

/** 周期账单 API（对齐 /finance/recurring 路由）。 */
class RecurringApi(private val api: ApiClient) {

    suspend fun listRecurring(): List<FinRecurring> =
        api.get("finance/recurring")

    suspend fun createRecurring(input: FinRecurringInput): FinRecurring =
        api.post("finance/recurring", input)

    suspend fun updateRecurring(id: Long, input: FinRecurringInput): FinRecurring =
        api.put("finance/recurring/$id", input)

    suspend fun deleteRecurring(id: Long) {
        api.delete<JsonElement>("finance/recurring/$id")
    }
}
