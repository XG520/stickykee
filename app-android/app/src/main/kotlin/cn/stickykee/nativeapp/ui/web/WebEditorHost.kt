package cn.stickykee.nativeapp.ui.web

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import cn.stickykee.nativeapp.scan.BarcodeScannerActivity
import cn.stickykee.nativeapp.scan.ScanBus
import cn.stickykee.nativeapp.service.ApkUpdater
import cn.stickykee.nativeapp.service.GpsTracker
import cn.stickykee.nativeapp.service.NativeWsBridge
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.service.TtsService
import org.json.JSONObject

/**
 * WebView 承载容器（设计文档 §6）：加载现有 Vue 构建产物（仪表盘 / 户型图 / 自动化编辑器）。
 * JS 桥注册名沿用 window.StickyKeeNative，与 Web 端页面约定一致。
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

    // WebView 实例先创建，原生 WS 桥需要把帧回注到它
    val holder = remember { arrayOfNulls<WebView>(1) }
    val nativeWs = remember {
        NativeWsBridge(
            dispatchJs = { js ->
                holder[0]?.post { holder[0]?.evaluateJavascript(js, null) }
            },
        )
    }

    val webView = remember {
        val w = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
        }
        holder[0] = w

        w.addJavascriptInterface(
            StickyKeeNativeBridge(
                context = context,
                tokenProvider = { token },
                serverUrlProvider = { serverUrl },
                onServerUrlChange = onServerUrlChange,
                onBack = onBack,
                nativeWs = nativeWs,
                // TTS/WS 等结果需要从任意线程派发回 WebView，统一 post 到 UI 线程
                dispatchJs = { js -> w.post { w.evaluateJavascript(js, null) } },
            ),
            "StickyKeeNative",
        )

        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                super.onPageFinished(view, loadedUrl)
                // 注入登录 token（Web 端启动时读取）；token 为空则不注入，避免覆盖已有会话
                if (token.isNotBlank()) {
                    view?.evaluateJavascript("window.__TOKEN__='$token';", null)
                }
            }
        }

        w.loadUrl(url)
        w
    }

    DisposableEffect(Unit) {
        onDispose {
            nativeWs.stop()
            holder[0] = null
            webView.removeJavascriptInterface("StickyKeeNative")
            webView.destroy()
        }
    }

    // 返回手势/返回键接管：Web 页内可后退则页内后退，否则退出到原生页。
    // 内层注册的 BackHandler 优先于 ShellScreen 的全局 BackHandler 生效。
    BackHandler(enabled = true) {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            onBack()
        }
    }

    AndroidView(
        factory = { webView },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * JS 桥（供 Web 端页面经 window.StickyKeeNative 调用）。
 * 覆盖设计文档 §6 的方法子集：TTS / 通知 / 定位 / 扫码 / 应用内更新 / 原生 WS 接管 / 常亮。
 * 页面检测到 startNativeWs 存在时不再自建 JS WS，改由 [NativeWsBridge] 维持连接。
 */
class StickyKeeNativeBridge(
    private val context: Context,
    private val tokenProvider: () -> String,
    private val serverUrlProvider: () -> String,
    private val onServerUrlChange: (String) -> Unit,
    private val onBack: () -> Unit,
    private val nativeWs: NativeWsBridge,
    private val dispatchJs: (String) -> Unit = {},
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
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.1"
    } catch (e: Exception) {
        "0.0.1"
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

    /** 消息通知（silent=true 为免打扰渠道）。 */
    @JavascriptInterface
    fun showNotification2(title: String, body: String, silent: Boolean) =
        NotificationService.showMessage(context, title, body, silent)

    /** 来电横幅（常驻通知 + 超级岛）。 */
    @JavascriptInterface
    fun callNotification(title: String, body: String) =
        NotificationService.showCall(context, title, body)

    @JavascriptInterface
    fun cancelCallNotification() = NotificationService.cancelCall(context)

    /** Edge TTS 同步版（旧前端兼容）：返回 Base64 MP3，失败空串。会阻塞 JS 线程。 */
    @JavascriptInterface
    fun speakEdge(text: String, voice: String): String = TtsService.speakEdgeSync(text, voice)

    /** Edge TTS 异步版：合成完成后经 stickykee-tts 事件回传 {req, ok, audio, mime}。 */
    @JavascriptInterface
    fun speakEdge2(text: String, voice: String, req: String) =
        TtsService.speakEdgeAsync(text, voice, req) { r, ok, audio, mime ->
            dispatchTts(r, ok, audio, mime)
        }

    @JavascriptInterface
    fun cancelTTS() = TtsService.cancelEdge()

    /** 系统 TTS（无结果需求时使用）。 */
    @JavascriptInterface
    fun speakSystem(text: String) =
        TtsService.speakSystem(context, text, null) { r, ok, audio, mime ->
            dispatchTts(r, ok, audio, mime)
        }

    /** 系统 TTS（结果感知版）：初始化/语言/播报失败回 ok:false，前端据此降级。 */
    @JavascriptInterface
    fun speakSystem2(text: String, req: String) =
        TtsService.speakSystem(context, text, req) { r, ok, audio, mime ->
            dispatchTts(r, ok, audio, mime)
        }

    @JavascriptInterface
    fun stopSystem() = TtsService.stopSystem()

    /** 支持的 Edge 音色（JSON 字符串）。 */
    @JavascriptInterface
    fun edgeVoices(): String = TtsService.edgeVoicesJson()

    private fun dispatchTts(req: String, ok: Boolean, audio: String, mime: String) {
        val js = "window.dispatchEvent(new CustomEvent('stickykee-tts',{detail:{" +
            "req:" + JSONObject.quote(req) +
            ",ok:" + ok +
            ",audio:" + JSONObject.quote(audio) +
            ",mime:" + JSONObject.quote(mime) +
            ",seq:0,done:true}}))"
        dispatchJs(js)
    }

    // ---- 原生定位（与旧桥同协议：结果经 stickykee-gps 事件回传）----

    @JavascriptInterface
    fun hasGps(): Boolean = GpsTracker.hasGps(context)

    @JavascriptInterface
    fun requestGpsPermission() =
        GpsTracker.requestPermission(context) { req, ok, lat, lng, acc, provider ->
            dispatchGps(req, ok, lat, lng, acc, provider)
        }

    @JavascriptInterface
    fun gpsOnce(req: String, timeoutMs: Int) =
        GpsTracker.gpsOnce(context, req, timeoutMs) { r, ok, lat, lng, acc, provider ->
            dispatchGps(r, ok, lat, lng, acc, provider)
        }

    @JavascriptInterface
    fun startGpsWatch() =
        GpsTracker.startWatch(context) { req, ok, lat, lng, acc, provider ->
            dispatchGps(req, ok, lat, lng, acc, provider)
        }

    @JavascriptInterface
    fun stopGpsWatch() = GpsTracker.stopWatch()

    /** 系统 Geocoder 逆地理（同步阻塞，返回 {"ok":bool,"address":string}）。 */
    @JavascriptInterface
    fun geocode(lat: Double, lng: Double): String = GpsTracker.geocode(context, lat, lng)

    private fun dispatchGps(
        req: String,
        ok: Boolean,
        lat: Double,
        lng: Double,
        acc: Float,
        provider: String,
    ) {
        val js = "window.dispatchEvent(new CustomEvent('stickykee-gps',{detail:{" +
            "req:" + JSONObject.quote(req) +
            ",ok:" + ok +
            ",lat:" + lat +
            ",lng:" + lng +
            ",acc:" + acc +
            ",provider:" + JSONObject.quote(provider) +
            "}}))"
        dispatchJs(js)
    }

    // ---- 扫码（结果经 stickykee-scan 事件回传 {req, ok, value, format, message}）----

    @JavascriptInterface
    fun scanBarcode(req: String) {
        ScanBus.callback = { r, ok, value, format, message ->
            dispatchScan(r, ok, value, format, message)
        }
        try {
            val intent = Intent(context, BarcodeScannerActivity::class.java)
                .putExtra(BarcodeScannerActivity.EXTRA_REQ, req)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            ScanBus.callback = null
            dispatchScan(req, false, "", "", "无法启动扫码")
        }
    }

    private fun dispatchScan(
        req: String,
        ok: Boolean,
        value: String,
        format: String,
        message: String,
    ) {
        val js = "window.dispatchEvent(new CustomEvent('stickykee-scan',{detail:{" +
            "req:" + JSONObject.quote(req) +
            ",ok:" + ok +
            ",value:" + JSONObject.quote(value) +
            ",format:" + JSONObject.quote(format) +
            ",message:" + JSONObject.quote(message) +
            "}}))"
        dispatchJs(js)
    }

    // ---- 应用内更新（进度经 stickykee-apk 事件回传 {req, phase, pct, path, message}）----

    @JavascriptInterface
    fun downloadAndInstallApk(url: String, token: String, req: String) =
        ApkUpdater.downloadAndInstall(context, url, token, req, dispatchJs)

    // ---- 原生 WebSocket 接管（旧 APK 同协议）----

    @JavascriptInterface
    fun startNativeWs(url: String) = nativeWs.start(url)

    @JavascriptInterface
    fun stopNativeWs() = nativeWs.stop()

    @JavascriptInterface
    fun sendNativeWs(text: String): Boolean = nativeWs.send(text)

    @JavascriptInterface
    fun sendNativeWsBinary(base64: String): Boolean = nativeWs.sendBinary(base64)

    // ---- 系统栏 / 常亮 ----

    /** Web 页主题色变化时调用；系统栏颜色由 Compose Shell 统一管理，这里仅保留入参。 */
    @JavascriptInterface
    fun setBars(color: String, dark: Boolean) = Unit

    @JavascriptInterface
    fun keepScreenOn(enabled: Boolean) {
        val activity = context as? Activity ?: return
        activity.runOnUiThread {
            if (enabled) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private fun dimen(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }
}
