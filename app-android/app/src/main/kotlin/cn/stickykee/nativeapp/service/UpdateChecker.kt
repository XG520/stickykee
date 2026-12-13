package cn.stickykee.nativeapp.service

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 新版本检查：问服务端 `/api/v1/app/info` 的 nativeVersion，和本机 versionName 比。
 *
 * 只做「弹一条系统通知」，不自动下载安装（安装仍走用户主动点的应用内更新流程）。
 * 同一版本只提醒一次，避免每次冷启动都弹。
 */
object UpdateChecker {

    private const val KEY_LAST_NOTIFIED = "hc_update_last_notified"

    fun checkAsync(context: Context) {
        val base = NativePrefs.baseUrl(context)
        if (base.isBlank()) return
        val app = context.applicationContext
        thread(name = "sk-update-check") {
            runCatching { check(app, base) }
        }
    }

    private fun check(context: Context, baseUrl: String) {
        val conn = (URL("$baseUrl/api/v1/app/info").openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            requestMethod = "GET"
            NativePrefs.token(context).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("Authorization", "Bearer $it")
            }
        }
        try {
            if (conn.responseCode != 200) return
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val data = JSONObject(body).optJSONObject("data") ?: JSONObject(body)
            val remote = data.optString("nativeVersion").ifBlank { return }
            val current = appVersion(context)
            if (current.isBlank()) return
            if (!isNewer(remote, current)) return
            val last = NativePrefs.prefs(context).getString(KEY_LAST_NOTIFIED, "").orEmpty()
            if (last == remote) return
            NotificationService.showSystem(
                context,
                "有新版本 v$remote",
                "当前 v$current，打开应用 → 设置 → 关于 可直接更新。",
            )
            NativePrefs.prefs(context).edit().putString(KEY_LAST_NOTIFIED, remote).apply()
        } finally {
            conn.disconnect()
        }
    }

    /** 当前安装包版本名（versionName，取真实 PackageManager，不依赖 BuildConfig）。 */
    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    /** 逐段比较版本号（1.2.10 > 1.2.9），非数字段按字典序。 */    internal fun isNewer(remote: String, current: String): Boolean {
        val a = remote.split(".", "-")
        val b = current.split(".", "-")
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i) ?: "0"
            val y = b.getOrNull(i) ?: "0"
            val xn = x.toIntOrNull()
            val yn = y.toIntOrNull()
            if (xn != null && yn != null) {
                if (xn != yn) return xn > yn
            } else {
                val cmp = x.compareTo(y)
                if (cmp != 0) return cmp > 0
            }
        }
        return false
    }
}
