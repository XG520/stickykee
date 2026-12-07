package cn.stickykee.native.ui.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

/**
 * WebView 承载容器（设计文档 §6）：加载现有 Vue 构建产物（仪表盘 / 户型图 / 自动化编辑器）。
 * JS 桥注册名与旧壳一致（window.StickyKeeNative），Web 端代码无需改动。
 *
 * @param url       完整页面地址（如 `http://host:18480/apk/`）
 * @param token     登录 token，注入 `window.__TOKEN__`
 * @param serverUrl 服务器根地址（Web 端桥 getServerConfig 读取）
 * @param onBack    桥内 goBack / 系统返回回调
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebEditorHost(
    url: String,
    token: String,
    serverUrl: String,
    onBack: () -> Unit,
    onServerUrlChange: (String) -> Unit = {},
) {
    val context = LocalContext.current

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false

            addJavascriptInterface(
                StickyKeeNativeBridge(
                    context = context,
                    tokenProvider = { token },
                    serverUrlProvider = { serverUrl },
                    onServerUrlChange = onServerUrlChange,
                    onBack = onBack,
                ),
                "StickyKeeNative",
            )

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                    super.onPageFinished(view, loadedUrl)
                    // 注入登录 token（Web 端启动时读取）；token 为空则不注入，避免覆盖已有会话
                    if (token.isNotBlank()) {
                        view?.evaluateJavascript("window.__TOKEN__='$token';", null)
                    }
                }
            }

            loadUrl(url)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView.removeJavascriptInterface("StickyKeeNative")
            webView.destroy()
        }
    }

    AndroidView(
        factory = { webView },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * JS 桥（与旧壳 NativeBridge 同名同协议）。
 * 实现设计文档 §6 的基础子集；WS 保活由原生 WsForegroundService 常驻，
 * 因此不暴露 startNativeWs/sendNativeWs（Web 页仅做展示与编辑）。
 */
class StickyKeeNativeBridge(
    private val context: Context,
    private val tokenProvider: () -> String,
    private val serverUrlProvider: () -> String,
    private val onServerUrlChange: (String) -> Unit,
    private val onBack: () -> Unit,
) {
    @JavascriptInterface
    fun vibrate(durationMs: Int) {
        val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        vib.vibrate(VibrationEffect.createOneShot(durationMs.toLong().coerceIn(1, 400), 255))
    }

    @JavascriptInterface
    fun getInsetTop(): Int = dimen("status_bar_height")

    @JavascriptInterface
    fun getInsetBottom(): Int = dimen("navigation_bar_height")

    @JavascriptInterface
    fun getAppVersion(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.0.0"
    } catch (e: Exception) {
        "2.0.0"
    }

    @JavascriptInterface
    fun deviceUid(): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"

    @JavascriptInterface
    fun getServerConfig(): String = serverUrlProvider()

    @JavascriptInterface
    fun setServerConfig(url: String) {
        onServerUrlChange(url.trim().trimEnd('/'))
    }

    /** Web 页需要 token 时主动拉取（比启动注入更可靠）。 */
    @JavascriptInterface
    fun getToken(): String = tokenProvider()

    /** 系统返回（Web 页拦截返回手势后回调原生）。 */
    @JavascriptInterface
    fun goBack() {
        onBack()
    }

    // 以下为旧协议占位：
    //  - setBars / keepScreenOn：Compose 侧由系统栏策略统一处理
    //  - speakEdge2 / edgeVoices / stopSystem：TTS 在 S6 的 TtsService 接入
    //  - showNotification2 / callNotification：通知在 S5 接入
    @JavascriptInterface
    fun setBars(color: String, dark: Boolean) = Unit

    @JavascriptInterface
    fun keepScreenOn(enabled: Boolean) = Unit

    @JavascriptInterface
    fun hasGps(): Boolean = true

    private fun dimen(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }
}
