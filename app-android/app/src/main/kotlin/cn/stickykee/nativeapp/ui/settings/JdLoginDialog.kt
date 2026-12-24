package cn.stickykee.nativeapp.ui.settings

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/**
 * 京东账号短信登录（WebView 方案）。
 *
 * 为什么不自建登录接口：京东登录走 passport 域，带 h5st 签名与风控校验，
 * 服务端直连既拿不到 pt_key 也过不了风控。这里用官方 H5 登录页让用户在应用内
 * 完成「手机号 + 短信验证码」登录，登录态从 WebView 的 Cookie 管理器取出，
 * 再原样提交给自建服务端校验并加密保存 —— 与手动粘贴 Cookie 走同一个接口，
 * 不引入第二套凭据口径，也不在客户端长期留存 Cookie。
 */

/** 京东 H5 登录页（账号密码 / 短信验证码均可）。 */
private const val JD_LOGIN_URL =
    "https://plogin.m.jd.com/login/login?returnurl=https%3A%2F%2Fm.jdjygold.com%2F"

/** 积存金 H5 首页：登录页参数不对时的备用入口，由其页面内登录按钮自己拉起 passport。 */
private const val JD_GOLD_URL = "https://m.jdjygold.com/"

/**
 * 读登录态时依次探测的域。
 * pt_key / pt_pin 写在 .jd.com 域上，积存金网关域可能另有风控 cookie，一并带上更稳。
 */
private val JD_COOKIE_URLS = listOf(
    "https://api.jdjygold.com/",
    "https://m.jdjygold.com/",
    "https://plogin.m.jd.com/",
    "https://home.m.jd.com/",
    "https://www.jd.com/",
    "https://jd.com/",
)

/**
 * 汇总 WebView 里的京东登录态。
 * 没有 pt_key / pt_pin 视为未登录，返回 null（调用方据此提示先完成登录）。
 */
private fun collectJdCookie(): String? {
    val cm = CookieManager.getInstance()
    val merged = LinkedHashMap<String, String>()
    JD_COOKIE_URLS.forEach { url ->
        val raw = runCatching { cm.getCookie(url) }.getOrNull().orEmpty()
        raw.split(';').forEach { part ->
            val item = part.trim()
            if (item.isEmpty()) return@forEach
            val idx = item.indexOf('=')
            if (idx <= 0) return@forEach
            val key = item.substring(0, idx).trim()
            val value = item.substring(idx + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) merged[key] = value
        }
    }
    val ptKey = merged["pt_key"].orEmpty()
    val ptPin = merged["pt_pin"].orEmpty()
    if (ptKey.isBlank() || ptPin.isBlank()) return null
    return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

/**
 * 京东账号登录面板。
 *
 * @param onDismiss 关闭面板
 * @param onSaved 登录态已保存，参数为服务端返回的提示文案
 * @param saveCookie 把 Cookie 提交服务端校验并保存；失败抛异常，异常信息直接展示
 */
@Composable
fun JdLoginDialog(
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
    saveCookie: suspend (String) -> String,
) {
    val p = LocalPalette.current
    val t = SkType
    val scope = rememberCoroutineScope()

    var webView by remember { mutableStateOf<WebView?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("请在下方用京东账号登录，支持手机号 + 短信验证码") }
    // WebView 回调里只置标记，真正提交交给 LaunchedEffect，避免每完成一个页面就重复提交
    val loginDetected = remember { mutableStateOf(false) }

    suspend fun submit() {
        val cookie = collectJdCookie()
        if (cookie == null) {
            msg = "还没读到登录态：请先在该页面完成登录（回到积存金首页后再点保存）"
            failed = true
            return
        }
        busy = true
        failed = false
        msg = "已读到登录态，正在提交服务端校验…"
        runCatching { saveCookie(cookie) }
            .onSuccess { info ->
                saved = true
                msg = info.ifBlank { "登录态已保存" }
                onSaved(msg)
            }
            .onFailure {
                msg = it.message ?: "登录态保存失败"
                failed = true
            }
        busy = false
    }

    // 京东写入 pt_key 后自动提交一次；失败则等用户手动重试
    LaunchedEffect(loginDetected.value) {
        if (!loginDetected.value || saved || busy) return@LaunchedEffect
        submit()
    }

    // 保存成功后停一下让用户看清「已保存」，再自动收起面板
    LaunchedEffect(saved) {
        if (!saved) return@LaunchedEffect
        kotlinx.coroutines.delay(900)
        onDismiss()
    }

    DisposableEffect(Unit) {
        onDispose {
            // 退出时清掉登录页的会话，避免下次打开仍是上一个账号的登录态
            runCatching { webView?.loadUrl("about:blank") }
            runCatching { webView?.destroy() }
            webView = null
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(p.flatBackground)
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("京东账号登录", style = t.rowTitle, color = p.textHi)
                    Text(
                        "登录态只提交到你自己的服务端并加密保存，不经过第三方",
                        style = t.sub,
                        color = p.textLow,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "关闭",
                    fillWidth = false,
                    onClick = { if (!busy) onDismiss() },
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.cardBg),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(android.graphics.Color.WHITE)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String?) {
                                    super.onPageFinished(view, url)
                                    // 京东登录成功后把 pt_key / pt_pin 写进 .jd.com 域
                                    if (!saved && collectJdCookie() != null) {
                                        loginDetected.value = true
                                    }
                                }
                            }
                            loadUrl(JD_LOGIN_URL)
                        }
                    },
                    update = { webView = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        color = p.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    msg,
                    style = t.sub,
                    color = when {
                        failed -> p.err
                        saved -> p.ok
                        else -> p.textMid
                    },
                    // 服务端把原因写全（例如「当前登录的京东账号（132****7758）尚未开通积存金…」），
                    // 这里不要截成一行，否则用户只看到 502/FAIL 之类的结论
                    maxLines = 5,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkButton(
                    style = SkButtonStyle.Primary,
                    text = if (busy) "提交中…" else if (saved) "已保存" else "读取登录态并保存",
                    fillWidth = false,
                    onClick = {
                        if (busy || saved) return@SkButton
                        scope.launch { submit() }
                    },
                )
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "打开积存金页",
                    fillWidth = false,
                    onClick = {
                        if (busy) return@SkButton
                        failed = false
                        loginDetected.value = false
                        msg = "备用入口：在积存金首页点「登录」，登录完再点左边按钮保存"
                        webView?.loadUrl(JD_GOLD_URL)
                    },
                )
            }
        }
    }
}
