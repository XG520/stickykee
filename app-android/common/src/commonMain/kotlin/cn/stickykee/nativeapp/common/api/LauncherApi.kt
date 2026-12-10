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
 * 键（账号级：同账号所有设备共用，换手机布局不丢失）：
 *  - `launcher_apk`              账号级共享布局（读写）
 *  - `launcher_apk_<deviceId>`   旧的按设备键，仅读取用于迁移：首次加载时
 *    取元素最多的候选写回共享键
 */
class LauncherApi(
    private val api: ApiClient,
) {

    val layoutKey: String = "launcher_apk"

    /** 服务器地址（仅用于日志，不显示给用户）。 */
    val host: String get() = api.baseUrl.substringAfter("://", "").substringBefore('/')

    /** 异常 → 面向用户的文案（技术细节走日志）。 */
    fun friendly(t: Throwable): String =
        if (t is ApiException) t.friendly() else t.message ?: "未知错误"

    private fun asPrefs(data: JsonElement): Map<String, String> =
        data.jsonObject.mapValues { it.value.jsonPrimitive.content }

    /** 读取当前用户偏好（含桌面布局键）。 */
    suspend fun prefs(): Map<String, String> = asPrefs(api.getJson("prefs"))

    /** 读取桌面布局：共享键 → 旧按设备键最完整候选（迁移写回共享键）。 */
    suspend fun loadLayout(): LauncherLayout {
        val raw = prefs()
        val own = raw[layoutKey].orEmpty()
        val json = own.ifBlank { bestLegacy(raw) }
        if (json.isBlank()) return LauncherLayout()
        val layout = runCatching { stickyJson.decodeFromString(LauncherLayout.serializer(), json) }
            .getOrDefault(LauncherLayout())
        if (own.isBlank() && layout.pages.any { it.items.isNotEmpty() }) runCatching { saveLayout(layout) }
        return layout
    }

    /** 保存桌面布局（只写账号级共享键，不动其它偏好）。 */
    suspend fun saveLayout(layout: LauncherLayout) {
        val body = buildJsonObject {
            put(layoutKey, JsonPrimitive(stickyJson.encodeToString(LauncherLayout.serializer(), layout)))
        }
        api.putJson("prefs", body)
    }

    /** 旧按设备键中取元素最多的候选作为迁移来源。 */
    private fun bestLegacy(raw: Map<String, String>): String {
        var best = ""
        var bestCount = 0
        for ((k, v) in raw) {
            if (!k.startsWith("launcher_apk_") || v.isBlank()) continue
            val n = runCatching { stickyJson.decodeFromString(LauncherLayout.serializer(), v) }
                .getOrNull()?.pages?.sumOf { it.items.size } ?: 0
            if (n > bestCount) {
                bestCount = n
                best = v
            }
        }
        return best
    }
}
