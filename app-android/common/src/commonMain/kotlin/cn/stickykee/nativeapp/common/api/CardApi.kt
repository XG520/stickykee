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
 * 键对齐 app/src/utils/dashboard.js（账号级：同账号所有设备共用，换手机布局不丢失）：
 *  - `dashboard_apk`                账号级共享布局（读写）
 *  - `dashboard_apk_<deviceId>`     旧的按设备键，仅读取用于迁移：首次加载时
 *    取卡片最多的候选写回共享键
 *  - `dashboard`                    Web 端布局（最终回退，升级过渡）
 */
class CardApi(
    private val api: ApiClient,
) {

    /** 账号级共享布局键。 */
    val layoutKey: String = "dashboard_apk"

    /** 服务器地址（仅用于日志，不显示给用户）。 */
    val host: String get() = api.baseUrl.substringAfter("://", "").substringBefore('/')

    /** 异常 → 面向用户的文案（技术细节走日志）。 */
    fun friendly(t: Throwable): String =
        if (t is ApiException) t.friendly() else t.message ?: "未知错误"

    private fun asPrefs(data: kotlinx.serialization.json.JsonElement): Map<String, String> =
        data.jsonObject.mapValues { it.value.jsonPrimitive.content }

    /** 读取当前用户偏好（含布局键）。 */
    suspend fun prefs(): Map<String, String> = asPrefs(api.getJson("prefs"))

    /**
     * 读取布局：共享键 → 旧按设备键最完整候选（迁移写回共享键） → dashboard（Web 端）。
     * 回退到 Web 端 `dashboard` 时只保留原生声明式卡片（type == "native"）：
     * Web 端的 html/css/js 卡片（overview/map/…）与原生 [NativeCard] schema 不匹配，
     * 若直接 coerce 会被静默降级成空卡，导致原生「首页卡片区」渲染为空。
     * 这类 html 卡属于 WebView（WebEditorHost）范畴，不应混进原生布局。
     */
    suspend fun loadLayout(): CardLayout {
        val raw = prefs()
        val own = raw[layoutKey].orEmpty()
        val legacy = own.ifBlank { bestLegacy(raw) }
        val json = legacy.ifBlank { raw["dashboard"].orEmpty() }
        if (json.isBlank()) return CardLayout()
        // 回退到 Web dashboard（own 与 legacy 均为空）时，须滤掉 Web html 卡，防止污染原生布局
        val isWebFallback = own.isBlank() && legacy.isBlank()
        val layout = runCatching { stickyJson.decodeFromString(CardLayout.serializer(), json) }
            .getOrDefault(CardLayout())
        // 只迁移原生布局；Web 端 dashboard 保持实时回退，不提前固化
        if (own.isBlank() && legacy.isNotBlank()) runCatching { saveLayout(layout) }
        return if (isWebFallback) layout.keepNativeCardsOnly() else layout
    }

    /** 仅保留原生声明式卡片（type == "native"），丢弃 Web html 卡（type 为 overview/map/… 或非 native）。 */
    private fun CardLayout.keepNativeCardsOnly(): CardLayout = copy(
        pages = pages.map { page ->
            page.copy(cards = page.cards.filter { it.type == "native" })
        }.filter { it.cards.isNotEmpty() },
    )

    /** 保存布局（只写账号级共享布局键，不动其它偏好）。 */
    suspend fun saveLayout(layout: CardLayout) {
        val body = buildJsonObject {
            put(layoutKey, JsonPrimitive(stickyJson.encodeToString(CardLayout.serializer(), layout)))
        }
        api.putJson("prefs", body)
    }

    /** 旧按设备键中取卡片最多的候选作为迁移来源（跳过列数键 dashboard_apk_cols_*）。 */
    private fun bestLegacy(raw: Map<String, String>): String {
        var best = ""
        var bestCount = 0
        for ((k, v) in raw) {
            if (!k.startsWith("dashboard_apk_") || k.startsWith("dashboard_apk_cols_") || v.isBlank()) continue
            val n = runCatching { stickyJson.decodeFromString(CardLayout.serializer(), v) }
                .getOrNull()?.pages?.sumOf { it.cards.size } ?: 0
            if (n > bestCount) {
                bestCount = n
                best = v
            }
        }
        return best
    }
}
