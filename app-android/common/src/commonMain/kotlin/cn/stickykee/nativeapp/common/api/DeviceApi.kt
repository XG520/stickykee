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
        /** 该设备在 HA 中的实体数；-1 = 未知（HA 不可达或无管理员权限）。 */
        val entityCount: Int = -1,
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
                entityCount = obj.str("entity_count")?.toIntOrNull() ?: -1,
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

    /**
     * 注册/更新本机设备（按 device_id 去重），注册名由客户端自定义：
     * 同一部手机上的网页套壳与原生端各自登记自己的设备名，HA 中可区分；
     * 服务端会尽力把该名同步为 HA 设备显示名（ha_renamed/ha_message）。
     */
    suspend fun register(deviceId: String, name: String): RenameResult {
        val body = buildJsonObject {
            put("device_id", deviceId)
            put("name", name)
        }
        val data = api.postJson("devices", body)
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
