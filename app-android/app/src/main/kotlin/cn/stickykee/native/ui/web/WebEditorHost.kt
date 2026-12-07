package cn.stickykee.native.ui.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import cn.stickykee.native.common.storage.KeyValueStore

/**
 * WebView 承载容器（设计文档 §6）。
 * 加载现有 Vue 构建产物（仪表盘 / 3D 户型图 / 自动化编辑器），
 * JS 桥与旧壳 NativeBridge 同名同协议（StickyKeeNative），Web 端代码无需改动。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebEditorHost(
    url: String,               // 要加载的 Vue 页面 URL（如 /apk/ 仪表盘路径）
    token: String,             // 登录 token（注入 window.__TOKEN__）
    onBack: () -> Unit,        // 返回回调
) {
    val context = LocalContext.current

    // 记忆 WebView 实例（Compose 重组不重建）
    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true // 启用 localStorage（Web 端登录态）
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true

            // JS 桥：与旧壳同名同协议（StickyKeeNative）
            addJavascriptInterface(StickyKeeNativeBridge(context, onBack), "StickyKeeNative")

            // 页面加载完成后注入 token
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    // 注入 token 到 window.__TOKEN__（Web 端读取）
                    view?.evaluateJavascript(
                        "window.__TOKEN__='$token';",
                        null,
                    )
                }
            }

            // 加载目标 URL
            loadUrl(url)
        }
    }

    AndroidView(
        factory = { webView },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * JS 桥（与旧壳 NativeBridge 同名同协议）。
 * 实现设计文档 §6 关键子集：基础信息 / 服务器配置 / 沉浸式 / 震动。
 */
class StickyKeeNativeBridge(
    private val context: Context,
    private val onBack: () -> Unit,
) {
    // ==================== 震动 ====================

    /** 震动反馈（基础桥，对齐旧壳）。 */
    @JavascriptInterface
    fun vibrate(durationMs: Int) {
        val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        vib?.vibrate(android.os.VibrationEffect.createOneShot(durationMs.toLong(), 255))
    }

    // ==================== 基础信息 ====================

    /** 获取应用版本名（对齐旧壳 getAppVersion）。 */
    @JavascriptInterface
    fun getAppVersion(): String {
        return try {
            val pm = context.packageManager
            val info = pm.getPackageInfo(context.packageName, 0)
            info.versionName ?: "2.0.0"
        } catch (e: Exception) {
            "2.0.0"
        }
    }

    /** 获取设备唯一 ID（对齐旧壳 deviceUid）。 */
    @JavascriptInterface
    fun deviceUid(): String {
        // 用 Android ID（兼容、无需权限）
        return android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID,
        ) ?: "unknown"
    }

    // ==================== 服务器配置 ====================

    /** 获取当前服务器地址（对齐旧壳 getServerConfig）。 */
    @JavascriptInterface
    fun getServerConfig(): String {
        val kv = KeyValueStore(context)
        return kv.getString("server_url", "")
    }

    /** 设置服务器地址（对齐旧壳 setServerConfig）。 */
    @JavascriptInterface
    fun setServerConfig(url: String) {
        val kv = KeyValueStore(context)
        kv.putString("server_url", url.trim().trimEnd('/'))
    }

    // ==================== 沉浸式 ====================

    /** 获取状态栏高度（px，对齐旧壳 getInsetTop）。 */
    @JavascriptInterface
    fun getInsetTop(): Int {
        // 用系统资源估算状态栏高度（约 24dp）
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
    }

    /** 获取导航栏高度（px，对齐旧壳 getInsetBottom）。 */
    @JavascriptInterface
    fun getInsetBottom(): Int {
        val resId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
    }

    // ==================== 返回手势 ====================

    /** 返回手势（Web 端调用通知原生返回）。 */
    @JavascriptInterface
    fun goBack() {
        onBack()
    }

    // TODO: 以下方法后续按需补齐（设计文档 §6 完整清单）：
    //  startNativeWs / sendNativeWs / sendNativeWsBinary（WS 原生通道）
    //  scanBarcode / hasGps / startGpsWatch / stopGpsWatch / geocode（扫码 + 定位）
    //  speakEdge2 / cancelTTS / stopSystem / edgeVoices（TTS）
    //  showNotification2 / callNotification / cancelCallNotification（通知 + 来电）
    //  downloadAndInstallApk（应用更新）
}
