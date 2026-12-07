package cn.stickykee.native.service

import android.content.Context
import cn.stickykee.native.common.storage.KeyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray

/**
 * 自动记账通知队列 + 后台上传。
 * 移植自旧 APK FinanceAutoBridge.java 的入队 + flushAsync 逻辑：
 *  - 通知文本入队（上限 200 条，超出丢弃最旧）
 *  - 单线程协程后台上传 POST /finance/notification
 *  - 4xx（通知无法识别）直接丢弃；401/403（令牌失效）保留在队列等下次更新令牌
 */
object FinanceAutoUploader {
    private const val KEY_PENDING = "finance_auto_pending"
    private const val KEY_BASE_URL = "finance_auto_base_url"
    private const val KEY_TOKEN = "finance_auto_token"
    private const val UPLOAD_PATH = "/finance/notification"
    private const val MAX_PENDING = 200

    // 单线程协程作用域（对应旧 APK Executors.newSingleThreadExecutor）
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    // 复用同一个 HttpClient（OkHttp 引擎，androidMain 可用）
    private val client = HttpClient(OkHttp) {
        // 超时由 OkHttp 默认值决定
    }

    /** 入队一条通知负载（NotificationListenerService 调用）。 */
    fun enqueue(context: Context, payloadJson: String) {
        val kv = KeyValueStore(context)
        val arr = loadPending(kv).toMutableList()
        arr.add(json.parseToJsonElement(payloadJson))
        // 超出上限丢弃最旧
        while (arr.size > MAX_PENDING) arr.removeAt(0)
        savePending(kv, arr)
        // 异步触发上传
        scope.launch { flush(context) }
    }

    /** 待同步队列长度。 */
    fun pendingCount(context: Context): Int =
        loadPending(KeyValueStore(context)).size

    /** 清空队列（退出登录时）。 */
    fun clear(context: Context) {
        KeyValueStore(context).putString(KEY_PENDING, "[]")
    }

    // ---------- 内部：队列读写 ----------

    private fun loadPending(kv: KeyValueStore): List<JsonElement> {
        val raw = kv.getString(KEY_PENDING, "[]")
        return try {
            (json.parseToJsonElement(raw) as? JsonArray)?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun savePending(kv: KeyValueStore, arr: List<JsonElement>) {
        kv.putString(KEY_PENDING, JsonArray(arr).toString())
    }

    // ---------- 内部：后台上传 ----------

    private suspend fun flush(context: Context) {
        val kv = KeyValueStore(context)
        val base = kv.getString(KEY_BASE_URL, "")
        val token = kv.getString(KEY_TOKEN, "")
        if (base.isBlank() || token.isBlank()) return

        val arr = loadPending(kv)
        val remaining = mutableListOf<JsonElement>()
        for (item in arr) {
            val ok = try {
                post("$base$UPLOAD_PATH", token, item.toString())
            } catch (e: Exception) {
                false
            }
            if (!ok) remaining.add(item) // 上传失败的保留
        }
        savePending(kv, remaining)
    }

    /** POST 一条通知负载。返回 true 表示可从队列移除。 */
    private suspend fun post(url: String, token: String, body: String): Boolean {
        val resp = client.post(url) {
            header("Authorization", "Bearer $token")
            header("Content-Type", "application/json")
            setBody(body)
        }
        val code = resp.status.value
        // 2xx 成功；4xx（通知无法识别）直接丢弃重试无意义；401/403 令牌失效保留等下次
        return code in 200..299 || (code in 400..499 && code != 401 && code != 403)
    }
}
