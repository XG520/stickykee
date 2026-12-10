package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 设备注册表端点（GET/POST/PUT/DELETE /devices）。
 * 设备按 device_id 去重，支持别名；改名时服务端尽力同步 HA 设备名（ha_renamed/ha_message）。
 * 与 Web 端 utils/device.js 对齐。
 */
class DeviceApi(private val api: ApiClient) {

    /** 一条设备注册记录。 */
    data class Device(
        val deviceId: String,
        val name: String,
        val updatedAt: Long = 0,
    )

    /** 改名结果（含 HA 同步状态）。 */
    data class RenameResult(val name: String, val haRenamed: Boolean, val haMessage: String = "")

    /** 当前用户的设备列表。 */
    suspend fun list(): List<Device> {
        val arr = api.getJson("devices").jsonArray
        return arr.mapNotNull { el ->
            val obj = (el as? JsonObject) ?: return@mapNotNull null
            Device(
                deviceId = obj.str("device_id") ?: return@mapNotNull null,
                name = obj.str("name") ?: obj.str("device_id") ?: "",
                updatedAt = obj.long("updated_at") ?: obj.long("created_at") ?: 0L,
            )
        }
    }

    /** 改设备别名。 */
    suspend fun rename(deviceId: String, name: String): RenameResult {
        val body = buildJsonObject { put("name", name) }
        val data = api.putJson("devices/$deviceId", body)
        val obj = data as? JsonObject
        return RenameResult(
            name = obj?.str("name") ?: name,
            haRenamed = obj?.str("ha_renamed") == "true",
            haMessage = obj?.str("ha_message") ?: "",
        )
    }

    /** 删除设备（服务端尽力同步移除 HA 设备）。 */
    suspend fun delete(deviceId: String) {
        api.exec(io.ktor.http.HttpMethod.Delete, "devices/$deviceId")
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

    private fun JsonObject.long(key: String): Long? = str(key)?.toLongOrNull()
}
