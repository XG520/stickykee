package cn.stickykee.nativeapp.service

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/**
 * 自动记账通知队列 + 后台上传（移植旧 APK FinanceAutoBridge 的入队 + flush 逻辑）：
 *  - 通知文本入队（上限 200 条，超出丢弃最旧），持久化到 SharedPreferences
 *  - 单线程协程后台上传 POST /api/v1/finance/notification
 *  - 4xx（通知无法识别）直接丢弃；401/403（令牌失效）保留在队列等下次更新令牌
 */
object FinanceAutoUploader {
    private const val KEY_PENDING = "finance_auto_pending"
    private const val UPLOAD_PATH = "/api/v1/finance/notification"
    private const val MAX_PENDING = 200

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("stickykee_native_service", Context.MODE_PRIVATE)

    /** 入队一条通知负载（FinanceNotificationService 调用）。 */
    fun enqueue(context: Context, payloadJson: String) {
        val arr = loadPending(context).toMutableList()
        arr.add(json.parseToJsonElement(payloadJson))
        while (arr.size > MAX_PENDING) arr.removeAt(0)
        savePending(context, arr)
        scope.launch { flush(context) }
    }

    /** 待同步队列长度。 */
    fun pendingCount(context: Context): Int = loadPending(context).size

    /** 清空队列（退出登录时）。 */
    fun clear(context: Context) {
        prefs(context).edit().putString(KEY_PENDING, "[]").apply()
    }

    private fun loadPending(context: Context): List<JsonElement> {
        val raw = prefs(context).getString(KEY_PENDING, "[]") ?: "[]"
        return try {
            (json.parseToJsonElement(raw) as? JsonArray)?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun savePending(context: Context, arr: List<JsonElement>) {
        prefs(context).edit().putString(KEY_PENDING, JsonArray(arr).toString()).apply()
    }

    private suspend fun flush(context: Context) {
        val base = NativePrefs.baseUrl(context)
        val token = NativePrefs.token(context)
        if (base.isBlank() || token.isBlank()) return

        val arr = loadPending(context)
        val remaining = mutableListOf<JsonElement>()
        for (item in arr) {
            val ok = try {
                post("$base$UPLOAD_PATH", token, item.toString())
            } catch (e: Exception) {
                false
            }
            if (!ok) remaining.add(item)
        }
        savePending(context, remaining)
    }

    /** POST 一条通知负载。返回 true 表示可从队列移除。 */
    private suspend fun post(url: String, token: String, body: String): Boolean {
        val resp = client.post(url) {
            header("Authorization", "Bearer $token")
            header("Content-Type", "application/json")
            setBody(body)
        }
        val code = resp.status.value
        // 2xx 成功；其余 4xx（无法识别）丢弃重试无意义；401/403 令牌失效保留等下次
        return code in 200..299 || (code in 400..499 && code != 401 && code != 403)
    }
}
