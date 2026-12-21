package cn.stickykee.nativeapp.service

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** 服务端发布的新版本信息。 */
data class AppUpdateInfo(
    val version: String,
    val downloadUrl: String,
    val apkAvailable: Boolean,
)

/** 原生更新状态：设置 → 关于 与启动更新弹窗共用同一份状态。 */
data class UpdateState(
    val currentVersion: String = "",
    val checking: Boolean = false,
    val available: AppUpdateInfo? = null,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val message: String = "",
    val error: String = "",
)

/**
 * 新版本检查与应用内更新：
 * 问服务端 `/api/v1/app/info` 的 version，和本机 versionName 比；发现新版本时
 * 冷启动会弹一条系统通知，应用内则展示更新弹窗 / 设置 → 关于 的更新入口，
 * 用户确认后走 [ApkUpdater] 下载并拉起系统安装器。
 */
object UpdateChecker {

    private const val KEY_LAST_NOTIFIED = "hc_update_last_notified"

    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state

    private val checking = AtomicBoolean(false)

    /** 与旧版保持兼容：冷启动检查（非手动，命中新版本才发系统通知）。 */
    fun checkAsync(context: Context, manual: Boolean = false) {
        val app = context.applicationContext
        val base = NativePrefs.baseUrl(app).trimEnd('/')
        val token = NativePrefs.token(app)
        if (base.isBlank() || token.isBlank()) {
            if (manual) {
                _state.update { it.copy(error = "请先登录并配置服务器") }
            }
            return
        }
        if (_state.value.downloading) return
        if (!checking.compareAndSet(false, true)) return

        _state.update {
            it.copy(
                currentVersion = it.currentVersion.ifBlank { appVersion(app) },
                checking = true,
                message = "",
                error = "",
            )
        }
        thread(name = "sk-update-check") {
            try {
                check(app, base, token, manual)
            } catch (e: Exception) {
                _state.update {
                    it.copy(checking = false, error = if (manual) (e.message ?: "检查更新失败") else "")
                }
            } finally {
                checking.set(false)
                _state.update { it.copy(checking = false) }
            }
        }
    }

    private fun check(context: Context, baseUrl: String, token: String, manual: Boolean) {
        val conn = (URL("$baseUrl/api/v1/app/info").openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            requestMethod = "GET"
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            if (conn.responseCode != 200) {
                _state.update {
                    it.copy(
                        checking = false,
                        error = if (manual) "检查失败（服务端返回 ${conn.responseCode}）" else "",
                    )
                }
                return
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val data = JSONObject(body).optJSONObject("data") ?: JSONObject(body)
            val remote = data.optString("version").trim()
            val apkAvailable = if (data.has("apkAvailable")) data.optBoolean("apkAvailable", false) else true
            val rawUrl = data.optString("downloadUrl").ifBlank { "/api/v1/app/download" }
            val downloadUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
                rawUrl
            } else {
                "$baseUrl/${rawUrl.trimStart('/')}"
            }
            val current = appVersion(context)
            if (current.isBlank()) {
                _state.update { it.copy(checking = false) }
                return
            }
            if (!apkAvailable) {
                _state.update {
                    it.copy(
                        checking = false,
                        currentVersion = current,
                        available = null,
                        message = if (manual) "服务端暂未提供安装包" else "",
                        error = "",
                    )
                }
                return
            }
            if (remote.isBlank() || !isNewer(remote, current)) {
                _state.update {
                    it.copy(
                        checking = false,
                        currentVersion = current,
                        available = null,
                        message = if (manual) "已是最新版本" else "",
                        error = "",
                    )
                }
                return
            }
            val info = AppUpdateInfo(version = remote, downloadUrl = downloadUrl, apkAvailable = true)
            _state.update {
                it.copy(
                    checking = false,
                    currentVersion = current,
                    available = info,
                    message = "",
                    error = "",
                )
            }
            if (!manual) {
                val last = NativePrefs.prefs(context).getString(KEY_LAST_NOTIFIED, "").orEmpty()
                if (last != remote) {
                    NotificationService.showSystem(
                        context,
                        "有新版本 v$remote",
                        "当前 v$current，打开应用即可下载安装，或前往 设置 → 关于 更新。",
                    )
                    NativePrefs.prefs(context).edit().putString(KEY_LAST_NOTIFIED, remote).apply()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** 下载并拉起安装器（需已有可用新版本；UI 层按钮点击触发）。 */
    fun downloadAndInstall(context: Context) {
        val app = context.applicationContext
        val info = _state.value.available ?: return
        if (_state.value.downloading) return
        val token = NativePrefs.token(app)
        _state.update {
            it.copy(downloading = true, progress = 0, message = "", error = "")
        }
        ApkUpdater.downloadAndInstall(
            app,
            info.downloadUrl,
            token,
            object : ApkUpdater.Listener {
                override fun onProgress(pct: Int) {
                    _state.update { it.copy(progress = pct) }
                }

                override fun onDone(path: String) {
                    _state.update {
                        it.copy(downloading = false, progress = 100, message = "已下载完成，正在打开系统安装器")
                    }
                }

                override fun onError(message: String) {
                    _state.update {
                        it.copy(downloading = false, message = "", error = message)
                    }
                }
            },
        )
    }

    /** 当前安装包版本名（versionName，取真实 PackageManager，不依赖 BuildConfig）。 */
    fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    /** 逐段比较版本号（1.2.10 > 1.2.9），非数字段按字典序。 */
    internal fun isNewer(remote: String, current: String): Boolean {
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