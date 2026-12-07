package cn.stickykee.native.ui.web

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

/**
 * WebView 承载容器（设计文档 §6）。
 * 加载现有 Vue 构建产物（仪表盘 / 3D 户型图 / 自动化编辑器），
 * JS 桥与旧壳 NativeBridge 同名同协议（StickyKeeNative），Web 端代码无需改动。
 *
 * 本期 S3 只做最小可用实现：加载 URL + 注入 token + 提供 vibration 等基础桥方法。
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
 * 本期实现子集，其余方法后续按需补齐（设计文档 §6 列完整清单）。
 */
class StickyKeeNativeBridge(
    private val context: android.content.Context,
    private val onBack: () -> Unit,
) {
    /** 震动反馈（基础桥，对齐旧壳）。 */
    @JavascriptInterface
    fun vibrate(durationMs: Int) {
        val vib = context.getSystemService(android.content.Context.VIBRATOR_SERVICE)
                as? android.os.Vibrator
        vib?.vibrate(android.os.VibrationEffect.createOneShot(durationMs.toLong(), 255))
    }

    /** 返回手势（Web 端调用通知原生返回）。 */
    @JavascriptInterface
    fun goBack() {
        onBack()
    }

    // TODO: 以下方法后续按需补齐（设计文档 §6 完整清单）：
    //  getServerConfig / setServerConfig / startNativeWs / sendNativeWs /
    //  scanBarcode / hasGps / startGpsWatch / getAppVersion / deviceUid / ...
}
