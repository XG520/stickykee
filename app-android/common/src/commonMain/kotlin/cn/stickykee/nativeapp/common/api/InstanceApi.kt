package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** HA 实例（对齐服务端 store.Instance 的展示字段）。 */
@Serializable
data class InstanceInfo(
    val id: Long,
    val name: String,
    val url: String = "",
    @SerialName("ha_url") val haUrl: String = "",
    val active: Boolean = false,
)

/** 实例列表与切换（/api/v1/instances）。 */
class InstanceApi(private val api: ApiClient) {

    suspend fun list(): List<InstanceInfo> = api.get("instances")

    suspend fun switch(id: Long) {
        api.postUnit("instances/$id/switch")
    }

    suspend fun status(id: Long): kotlinx.serialization.json.JsonElement =
        api.getJson("instances/$id/status")
}
