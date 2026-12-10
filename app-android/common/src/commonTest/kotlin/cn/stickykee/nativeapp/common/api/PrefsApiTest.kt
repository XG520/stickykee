package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * PrefsApi 配置序列化回归：与 Web 端 SettingsView persistPrefs 的 JSON 结构逐字段对齐，
 * 服务端（health_prefs.go）按这些键名解析，键名或结构漂移会导致设置项静默失效。
 */
class PrefsApiTest {

    @Test
    fun aiConfig_matchesWebSchema() {
        val obj = PrefsJson.parseRaw(PrefsApi.aiConfig("user", " https://api.deepseek.com/v1 ", "deepseek-chat", "sk-x"))
        assertEquals("user", obj.str("scope"))
        assertEquals("https://api.deepseek.com/v1", obj.str("base_url"))
        assertEquals("deepseek-chat", obj.str("model"))
        assertEquals("sk-x", obj.str("api_key"))
        assertFalse(obj.bool("clear_key"))
    }

    @Test
    fun aiConfig_clearKeyFlag() {
        val obj = PrefsJson.parseRaw(PrefsApi.aiConfig("global", "", "", "", clearKey = true))
        assertEquals("global", obj.str("scope"))
        assertTrue(obj.bool("clear_key"))
    }

    @Test
    fun barcodeConfig_matchesWebSchema() {
        val obj = PrefsJson.parseRaw(PrefsApi.barcodeConfig("k1", "s1", "z1"))
        assertEquals("k1", obj.str("taobao_app_key"))
        assertEquals("s1", obj.str("taobao_app_secret"))
        assertEquals("z1", obj.str("apizero_key"))
    }

    @Test
    fun prefsKeys_alignWithServer() {
        // 键名与 server/internal/api/handler/health_prefs.go 的解析分支保持一致
        assertEquals("ha_token", PrefsApi.Keys.HA_TOKEN)
        assertEquals("ha_token_configured", PrefsApi.Keys.HA_TOKEN_CONFIGURED)
        assertEquals("ai_config", PrefsApi.Keys.AI_CONFIG)
        assertEquals("barcode_config", PrefsApi.Keys.BARCODE_CONFIG)
    }
}

/** 测试辅助：解析 ai_config / barcode_config 的 JSON 字符串。 */
private object PrefsJson {
    private val json = cn.stickykee.nativeapp.common.model.stickyJson
    fun parseRaw(raw: String) = json.parseToJsonElement(raw).jsonObject
}

private fun kotlinx.serialization.json.JsonObject.str(k: String): String? =
    (this[k] as? JsonPrimitive)?.contentOrNull

private fun kotlinx.serialization.json.JsonObject.bool(k: String): Boolean =
    (this[k] as? JsonPrimitive)?.booleanOrNull ?: (str(k) == "true")
