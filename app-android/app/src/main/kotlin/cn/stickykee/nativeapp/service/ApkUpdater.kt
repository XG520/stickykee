package cn.stickykee.nativeapp.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 应用内更新：后台下载 APK → 进度经 stickykee-apk 事件回传 → 完成后拉起系统安装器。
 * 由 Web 端页面经 StickyKeeNative.downloadAndInstallApk 调用。
 */
object ApkUpdater {

    fun downloadAndInstall(
        context: Context,
        url: String,
        token: String,
        req: String,
        dispatchJs: (String) -> Unit,
    ) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val dir = File(context.getExternalFilesDir(null), "update")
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
                    dispatchJs(progressJs(req, "error", 0, "", "服务端返回 $code"))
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
                                    dispatchJs(progressJs(req, "progress", pct, "", ""))
                                }
                            }
                        }
                    }
                }

                dispatchJs(progressJs(req, "done", 100, target.absolutePath, ""))
                installApk(context, target)
            } catch (e: Exception) {
                dispatchJs(progressJs(req, "error", 0, "", e.message ?: "下载失败"))
            } finally {
                conn?.disconnect()
            }
        }.start()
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

    /** 经 FileProvider 拉起安装器；失败时引导到「安装未知应用」设置。 */
    private fun installApk(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}
