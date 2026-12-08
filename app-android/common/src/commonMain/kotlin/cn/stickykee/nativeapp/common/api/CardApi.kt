package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.CardLayout
import cn.stickykee.nativeapp.common.model.stickyJson
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 原生卡片布局读写。服务端只有通用 `/prefs` 键值接口（body 与返回都是 map[string]string），
 * 因此布局 JSON 序列化后作为单个键值写入。
 *
 * 键对齐 app/src/utils/dashboard.js：
 *  - `dashboard_apk_<deviceId>`  本机布局（按设备隔离）
 *  - `dashboard_apk`             回退布局（无设备 id 时）
 *  - `dashboard`                 Web 端布局（最终回退，升级过渡）
 */
class CardApi(
    private val api: ApiClient,
    val deviceId: String,
) {

    /** 本机布局键（无 deviceId 时回退 dashboard_apk）。 */
    val layoutKey: String = if (deviceId.isBlank()) "dashboard_apk" else "dashboard_apk_$deviceId"

    private fun asPrefs(data: kotlinx.serialization.json.JsonElement): Map<String, String> =
        data.jsonObject.mapValues { it.value.jsonPrimitive.content }

    /** 读取当前用户偏好（含布局键）。 */
    suspend fun prefs(): Map<String, String> = asPrefs(api.getJson("prefs"))

    /** 读取布局：本机键 → dashboard_apk → dashboard 回退链（与 Web 端一致）。 */
    suspend fun loadLayout(): CardLayout {
        val raw = prefs()
        val json = raw[layoutKey].orEmpty()
            .ifBlank { raw["dashboard_apk"].orEmpty() }
            .ifBlank { raw["dashboard"].orEmpty() }
        if (json.isBlank()) return CardLayout()
        return runCatching { stickyJson.decodeFromString(CardLayout.serializer(), json) }.getOrDefault(CardLayout())
    }

    /** 保存布局（只写本机布局键，不动其它偏好）。 */
    suspend fun saveLayout(layout: CardLayout) {
        val body = buildJsonObject {
            put(layoutKey, JsonPrimitive(stickyJson.encodeToString(CardLayout.serializer(), layout)))
        }
        api.postJson("prefs", body)
    }
}
