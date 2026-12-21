package cn.stickykee.nativeapp.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 应用内更新：后台下载 APK → 进度回调 → 完成后拉起系统安装器。
 *
 * 两套调用入口共用同一实现：
 * - 原生页面（设置 → 关于 / 启动更新弹窗）：[Listener]
 * - WebView 页面经 StickyKeeNative.downloadAndInstallApk：stickykee-apk 自定义事件
 */
object ApkUpdater {

    interface Listener {
        fun onProgress(pct: Int)
        fun onDone(path: String)
        fun onError(message: String)
    }

    fun downloadAndInstall(
        context: Context,
        url: String,
        token: String,
        listener: Listener,
    ) {
        val app = context.applicationContext
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val dir = File(app.getExternalFilesDir(null), "update")
                if (!dir.exists()) dir.mkdirs()
                val target = File(dir, "update.apk")

                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 30_000
                    requestMethod = "GET"
                    if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    listener.onError("服务端返回 $code")
                    return@Thread
                }

                val total = conn.contentLength.toLong()
                conn.inputStream.use { input ->
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(8192)
                        var downloaded = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buffer)
                            if (n <= 0) break
                            output.write(buffer, 0, n)
                            downloaded += n
                            if (total > 0) {
                                val pct = (downloaded * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    listener.onProgress(pct)
                                }
                            }
                        }
                    }
                }
                if (target.length() <= 0L) {
                    listener.onError("下载的安装包为空")
                    return@Thread
                }

                if (!canInstallPackages(app)) {
                    openUnknownSourcesSettings(app)
                    listener.onError("请在系统设置中允许「安装未知应用」后重试")
                    return@Thread
                }
                listener.onDone(target.absolutePath)
                try {
                    installApk(app, target)
                } catch (e: Exception) {
                    openUnknownSourcesSettings(app)
                    listener.onError("打开系统安装器失败：${e.message ?: "未知错误"}")
                }
            } catch (e: Exception) {
                listener.onError(e.message ?: "下载失败")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    fun downloadAndInstall(
        context: Context,
        url: String,
        token: String,
        req: String,
        dispatchJs: (String) -> Unit,
    ) {
        downloadAndInstall(
            context,
            url,
            token,
            object : Listener {
                override fun onProgress(pct: Int) {
                    dispatchJs(progressJs(req, "progress", pct, "", ""))
                }

                override fun onDone(path: String) {
                    dispatchJs(progressJs(req, "done", 100, path, ""))
                }

                override fun onError(message: String) {
                    dispatchJs(progressJs(req, "error", 0, "", message))
                }
            },
        )
    }

    private fun progressJs(req: String, phase: String, pct: Int, path: String, message: String): String {
        val detail = JSONObject()
            .put("req", req)
            .put("phase", phase)
            .put("pct", pct)
            .put("path", path)
            .put("message", message)
        return "window.dispatchEvent(new CustomEvent('stickykee-apk',{detail:$detail}))"
    }

    private fun canInstallPackages(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    private fun openUnknownSourcesSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 经 FileProvider 拉起安装器。 */
    private fun installApk(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}