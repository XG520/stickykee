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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/**
 * 自动记账通知队列 + 后台上传：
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
    // 队列的读改写与多路 flush 必须串行：否则并发上传会重复记账，或后完成的 flush 把新入队通知覆盖掉
    private val flushMutex = Mutex()
    private val stateLock = Any()
    @Volatile private var clearEpoch = 0L

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("stickykee_native_service", Context.MODE_PRIVATE)

    /** 入队一条通知负载（FinanceNotificationService 调用）。 */
    fun enqueue(context: Context, payloadJson: String) {
        val ctx = context.applicationContext
        val elem = runCatching { json.parseToJsonElement(payloadJson) }.getOrNull() ?: return
        synchronized(stateLock) {
            val arr = loadPending(ctx).toMutableList()
            arr.add(elem)
            while (arr.size > MAX_PENDING) arr.removeAt(0)
            savePending(ctx, arr)
        }
        scope.launch { flush(ctx) }
    }

    /** 待同步队列长度。 */
    fun pendingCount(context: Context): Int = synchronized(stateLock) { loadPending(context).size }

    /** 清空队列（退出登录时）。 */
    fun clear(context: Context) {
        clearEpoch += 1
        synchronized(stateLock) {
            prefs(context).edit().putString(KEY_PENDING, "[]").apply()
        }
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
        val ctx = context.applicationContext
        flushMutex.withLock {
            val epoch = clearEpoch
            val base = NativePrefs.baseUrl(ctx)
            val token = NativePrefs.token(ctx)
            if (base.isBlank() || token.isBlank()) return@withLock

            val snapshot = synchronized(stateLock) { loadPending(ctx) }
            if (snapshot.isEmpty()) return@withLock
            val succeeded = ArrayList<JsonElement>()
            for (item in snapshot) {
                val ok = try {
                    post("$base$UPLOAD_PATH", token, item.toString())
                } catch (e: Exception) {
                    false
                }
                if (ok) succeeded.add(item)
            }
            if (succeeded.isEmpty()) return@withLock
            synchronized(stateLock) {
                // flush 期间若用户退出登录清空队列，结果直接作废，不能把旧数据写回去
                if (epoch != clearEpoch) return@withLock
                val current = loadPending(ctx).toMutableList()
                for (done in succeeded) {
                    val idx = current.indexOf(done)
                    if (idx >= 0) current.removeAt(idx)
                }
                savePending(ctx, current)
            }
        }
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
