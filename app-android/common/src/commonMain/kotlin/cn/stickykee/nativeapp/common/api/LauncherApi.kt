package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.LauncherLayout
import cn.stickykee.nativeapp.common.model.stickyJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 桌面（图标网格 + 小组件）布局读写。服务端只有通用 `/prefs` 键值接口，
 * 因此布局 JSON 序列化后作为单个键值写入，与卡片布局（CardApi）同一套机制。
 *
 * 键：
 *  - `launcher_apk_<deviceId>`  本机桌面
 *  - `launcher_apk`             回退（无设备 id 时）
 */
class LauncherApi(
    private val api: ApiClient,
    val deviceId: String,
) {

    val layoutKey: String = if (deviceId.isBlank()) "launcher_apk" else "launcher_apk_$deviceId"

    private fun asPrefs(data: JsonElement): Map<String, String> =
        data.jsonObject.mapValues { it.value.jsonPrimitive.content }

    /** 读取当前用户偏好（含桌面布局键）。 */
    suspend fun prefs(): Map<String, String> = asPrefs(api.getJson("prefs"))

    /** 读取桌面布局：本机键 → launcher_apk 回退链。 */
    suspend fun loadLayout(): LauncherLayout {
        val raw = prefs()
        val json = raw[layoutKey].orEmpty().ifBlank { raw["launcher_apk"].orEmpty() }
        if (json.isBlank()) return LauncherLayout()
        return runCatching { stickyJson.decodeFromString(LauncherLayout.serializer(), json) }
            .getOrDefault(LauncherLayout())
    }

    /** 保存桌面布局（只写本机桌面键，不动其它偏好）。 */
    suspend fun saveLayout(layout: LauncherLayout) {
        val body = buildJsonObject {
            put(layoutKey, JsonPrimitive(stickyJson.encodeToString(LauncherLayout.serializer(), layout)))
        }
        api.postJson("prefs", body)
    }
}
