package cn.stickykee.nativeapp.ui.floorplan

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.FloorplanDoc
import cn.stickykee.nativeapp.common.model.FloorplanDocParser
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * 原生户型图页（3D 空间控制台）。
 *
 * 3D 模型由 web 端渲染（`/apk/floorplan?embed=1`，WebView 承载，保真度与网页完全一致：
 * glTF 家具、贴图、门窗、灯光都在 web 侧），**其余全部原生**：
 *
 * ```
 * 原生头部（返回 / 我的家 3D·平面 / 图层）
 * WebView 舞台（web 3D 场景，透明背景，去掉它自己的导航与面板）
 *   原生浮标层（web 每 80ms 回传设备图标的屏幕坐标 → 原生 40dp 浮标精确贴上）
 *   原生工具（平面/三维、复位）
 * 原生底部面板（概览态 / 设备控制态）—— 控制走 EntityApi，不经过 web
 * ```
 *
 * 桥约定（web `window.FpNative`，见 `app/src/views/FloorplanView.vue` 的 embed 分支）：
 * - `anchors(json)`：`{stage: 画布宽, items: [{id, x, y}]}`，CSS px（== dp）
 * - `tap(id, x, y)`：点了模型上的设备 → 原生开设备面板
 * - `blank()`：点空白 → 收起面板
 * - `ready()`：画面已就绪（首帧锚点已回传）
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun FloorplanScreen(
    prefsApi: PrefsApi,
    entityApi: EntityApi,
    sceneApi: SceneApi,
    store: EntityStateStore,
    webUrl: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    /** 原生已登录的会话 token：注入给 WebView 里的 web 端，免二次登录 */
    appToken: String = "",
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val states by store.states.collectAsState()
    val context = LocalContext.current

    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var doc by remember { mutableStateOf<FloorplanDoc?>(null) }
    var scenes by remember { mutableStateOf<List<DisplayEntity>>(emptyList()) }

    var webReady by remember { mutableStateOf(false) }
    /** 舞台（web 3D 页面）自身的加载失败原因：非空时用原生错误卡替代浏览器白页 */
    var stageError by remember { mutableStateOf<String?>(null) }
    /** 是否已从「联调地址」回落到线上地址，避免反复重试循环 */
    var fellBackToServer by remember { mutableStateOf(false) }
    var anchors by remember { mutableStateOf<Map<String, Pair<Float, Float>>>(emptyMap()) }
    var planMode by remember { mutableStateOf(false) }
    var showPods by remember { mutableStateOf(true) }
    var layersOpen by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var sheetMinimal by remember { mutableStateOf(false) }
    var stageW by remember { mutableStateOf(0f) }
    var stageH by remember { mutableStateOf(0f) }
    var stageTopPx by remember { mutableStateOf(0f) }
    var sheetTopPx by remember { mutableStateOf(0f) }
    // 首帧尺寸可能还没稳定（面板还没量到位置），稍后 bump 一次让取景高度重算
    var measureTick by remember { mutableStateOf(0) }
    val webView = remember { mutableStateOf<WebView?>(null) }

    // ---- 数据（设备/房间来自 prefs，设备控制走原生 API）----
    LaunchedEffect(prefsApi) {
        loading = true
        runCatching { prefsApi.all() }
            .onSuccess { prefs ->
                val raw = (prefs["floorplan_doc"] as? JsonPrimitive)?.content
                doc = FloorplanDocParser.parse(raw)
                loadError = null
            }
            .onFailure { loadError = it.message ?: "读取户型失败" }
        loading = false
    }
    LaunchedEffect(sceneApi) {
        runCatching { sceneApi.listScenes() }.onSuccess { scenes = it }
    }

    val devices = remember(doc, states) {
        doc?.let { FloorplanDevices.resolve(it.floor.devices, it.floor.rooms, states) }.orEmpty()
    }
    val rooms = doc?.floor?.rooms.orEmpty()
    val control = remember(entityApi) { FloorplanControl(entityApi) }

    fun warn(msg: String) = scope.launch { snackbar.showSnackbar(msg) }
    fun run(action: suspend () -> Unit) {
        scope.launch { runCatching { action() }.onFailure { warn(floorplanErrorText(it)) } }
    }

    val actions = FpControlActions(
        toggle = { d -> run { control.toggle(store, d) } },
        brightness = { d, v -> run { control.setBrightness(store, d, v) } },
        colorTemp = { d, v -> run { control.setColorTemp(store, d, v) } },
        temperature = { d, v -> run { control.setTemperature(store, d, v) } },
        hvacMode = { d, v -> run { control.setHvacMode(store, d, v) } },
        coverPos = { d, v -> run { control.setCoverPosition(store, d, v) } },
        fanSpeed = { d, v -> run { control.setFanSpeed(store, d, v) } },
    )
    val selected = devices.firstOrNull { it.doc.id == selectedId }

    // 调试用：debug 包里若存在 files/fp_dev_url，就优先用它（配合 adb reverse 做本地联调）
    val resolvedUrl = remember(webUrl) { devOverrideUrl(context) ?: webUrl }

    /**
     * 舞台加载看门狗：真机上联调地址失效（adb reverse 断开、files/fp_dev_url 残留）
     * 时 WebView 可能既不回调 onReceivedError 也不 ready，卡在加载圈里。
     * 这里 15 秒没就绪就切到原生错误卡，给用户一个能点的重试。
     */
    LaunchedEffect(resolvedUrl) {
        if (webReady) return@LaunchedEffect
        delay(15_000)
        if (!webReady && stageError == null) {
            stageError = if (resolvedUrl != webUrl) "联调地址不可用" else "户型图页面加载超时"
        }
    }

    // ---- 把「真正可见的舞台尺寸」推给 web ----------------------------------
    // 底部面板是叠在舞台之上的，WebView 自身比可见区高一截；只按 WebView 尺寸取景会让
    // 模型偏小、下半截被面板挡住。这里取「面板顶 − 舞台顶」作为有效取景高度。
    // 面板展开/收起是 320ms 的连续动画，尺寸每帧都在变 → conflate + 60ms 节流，
    // 只推最新值（web 那边收到后做相机缓动，两边才不会互相抖）。
    val density = androidx.compose.ui.platform.LocalDensity.current
    // 首帧面板可能还没量到顶部位置（sheetTopPx 仍是 0），会导致取景高度先按整块舞台算。
    // 页面加载完成后的一小段时间里补推几次，确保 web 挂好 __fpSetStage 之后能拿到正确尺寸
    //（web 端对相同尺寸是空操作，不会打扰用户操作）。
    LaunchedEffect(webReady) {
        if (!webReady) return@LaunchedEffect
        repeat(8) {
            delay(250)
            measureTick++
        }
    }
    LaunchedEffect(webReady) {
        if (!webReady) return@LaunchedEffect
        snapshotFlow {
            measureTick
            val visiblePx = if (sheetTopPx > stageTopPx && stageTopPx > 0f) {
                (sheetTopPx - stageTopPx).coerceAtLeast(180f * density.density)
            } else {
                stageH
            }
            Triple(stageW, visiblePx, density.density)
        }
            .conflate()
            .collect { (w, hPx, d) ->
                if (w <= 0f || hPx <= 0f) return@collect
                val wDp = (w / d).toInt()
                val hDp = (hPx / d).toInt()
                webView.value?.evaluateJavascript(
                    "window.__fpSetStage && window.__fpSetStage($wDp,$hDp)",
                    null,
                )
                delay(24)
            }
    }

    // 选设备时自动展开面板（极简态下点浮标也能直接看到控制）
    LaunchedEffect(selectedId) {
        if (selectedId != null) sheetMinimal = false
    }

    // ---- 原生主题 → web 背景 -------------------------------------------------
    // 3D 场景底色不再固定写死在户型文档里，而是跟随原生当前主题的面底色，
    // 深浅切换 / 换主题包时 WebView 里的舞台背景同步变化。
    val themeBgHex = remember(p.flatBackground) { hexOf(p.flatBackground) }
    val themeIsDark = remember(p.flatBackground) { p.flatBackground.luminance() < 0.5f }
    LaunchedEffect(themeBgHex, themeIsDark, webReady) {
        if (!webReady) return@LaunchedEffect
        webView.value?.evaluateJavascript(
            "window.__fpEmbed && window.__fpEmbed.setTheme('$themeBgHex', $themeIsDark)",
            null,
        )
    }

    Box(modifier = Modifier.fillMaxSize().background(p.flatBackground)) {
        Column(modifier = Modifier.fillMaxSize()) {
            FloorplanHeader(
                runningCount = devices.count { it.on },
                total = devices.size,
                planMode = planMode,
                layersOpen = layersOpen,
                onBack = onBack,
                onToggleLayers = { layersOpen = !layersOpen },
            )

            // ---- 舞台：web 3D + 原生浮标 / 工具 / 图层 ----
            // 舞台尺寸由 Compose 精确回传给 web（内嵌态 WebView 的 innerHeight 与可视区不一致，
            // 直接用它取景会导致模型偏小且有底部留白）。
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .onGloballyPositioned { c ->
                        stageTopPx = c.positionInRoot().y
                    }
                    .onSizeChanged { size ->
                        stageW = size.width.toFloat()
                        stageH = size.height.toFloat()
                    },
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                                WebView.setWebContentsDebuggingEnabled(true)
                            }
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.loadWithOverviewMode = false
                            settings.useWideViewPort = false
                            webViewClient = object : WebViewClient() {
                                override fun onReceivedError(
                                    view: WebView,
                                    req: android.webkit.WebResourceRequest,
                                    err: android.webkit.WebResourceError,
                                ) {
                                    Log.d("FPWEB", "load-error ${err.errorCode} ${req.url}")
                                    if (!req.isForMainFrame) return
                                    // 联调地址失效（典型：残留的 files/fp_dev_url 指向
                                    // 127.0.0.1:5199，而 adb reverse 早已断开）自动回落到
                                    // 线上地址，用户不会看到浏览器那张「网页无法打开」白页。
                                    if (!fellBackToServer && resolvedUrl != webUrl) {
                                        fellBackToServer = true
                                        stageError = null
                                        view.loadUrl(embedOf(webUrl))
                                    } else {
                                        stageError = "无法打开户型图页面（${err.errorCode}）"
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView,
                                    req: android.webkit.WebResourceRequest,
                                    resp: android.webkit.WebResourceResponse,
                                ) {
                                    if (!req.isForMainFrame) return
                                    Log.d("FPWEB", "http-error ${resp.statusCode} ${req.url}")
                                    if (resp.statusCode >= 400) {
                                        if (!fellBackToServer && resolvedUrl != webUrl) {
                                            fellBackToServer = true
                                            stageError = null
                                            view.loadUrl(embedOf(webUrl))
                                        } else {
                                            stageError = "户型图页面返回 ${resp.statusCode}"
                                        }
                                    }
                                }

                                // 页面每次加载完重新推一遍舞台尺寸：首帧的推送可能早于
                                // web 把 __fpSetStage 挂上，丢了就再也不会推（快照流只在变化时发）。
                                override fun onPageFinished(view: WebView, url: String?) {
                                    view.postDelayed({ measureTick++ }, 260)
                                }
                            }
                            // debug 包把页面 console 的错误打进 logcat（tag=FPWEB），便于联调
                            webChromeClient = object : android.webkit.WebChromeClient() {
                                override fun onConsoleMessage(msg: android.webkit.ConsoleMessage): Boolean {
                                    if (msg.messageLevel() != android.webkit.ConsoleMessage.MessageLevel.LOG) {
                                        Log.d("FPWEB", "${msg.message()} @${msg.lineNumber()}")
                                    }
                                    return true
                                }
                            }

                            addJavascriptInterface(
                                FpWebBridge(
                                    onAnchors = { list -> anchors = list },
                                    onTap = { id -> selectedId = id },
                                    onBlank = { selectedId = null },
                                    onReady = { webReady = true; stageError = null },
                                    tokenProvider = { appToken },                                ),
                                "FpNative",
                            )
                            loadUrl(embedOf(resolvedUrl))
                            webView.value = this
                        }
                    },
                    update = { },
                )

                if ((loading || !webReady) && stageError == null) {
                    StageLoading(Modifier.align(Alignment.Center))
                }

                // 舞台加载失败：用原生错误卡换掉浏览器默认的「网页无法打开」白页，
                // 并给一个能点的重试（重试先回到线上地址，不再纠缠失效的联调地址）。
                stageError?.let { message ->
                    // 先把 WebView 自己的错误页盖住，避免和原生错误卡叠在一起看不清
                    Box(Modifier.fillMaxSize().background(p.bgBase.copy(alpha = 0.94f)))
                    StageErrorCard(
                        modifier = Modifier.align(Alignment.Center),
                        message = message,
                        onRetry = {
                            stageError = null
                            webReady = false
                            anchors = emptyMap()
                            fellBackToServer = true
                            webView.value?.loadUrl(embedOf(webUrl))
                        },
                    )
                }

                // 原生浮标（位置来自 web 的设备图标投影）
                if (showPods && anchors.isNotEmpty()) {
                    DevicePodLayerByAnchor(
                        devices = devices,
                        anchorsPx = anchors,
                        selectedId = selectedId,
                        onSelect = { d ->
                            selectedId = d.doc.id
                            webView.value?.evaluateJavascript("window.__fpEmbed && window.__fpEmbed.focus('${d.doc.id}')", null)
                        },
                        onToggle = { d ->
                            if (!d.controllable) warn("这是只读传感器")
                            else run { control.toggle(store, d) }
                        },
                    )
                }

                // 右侧工具：平面/三维（web 相机预设）+ 复位
                Column(
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FpToolButton(
                        icon = if (planMode) Icons.Rounded.ViewInAr else Icons.Rounded.GridOn,
                        label = if (planMode) "3D" else "平面",
                    ) {
                        planMode = !planMode
                        webView.value?.evaluateJavascript(
                            "window.__fpEmbed && window.__fpEmbed.plan($planMode)",
                            null,
                        )
                    }
                    FpToolButton(icon = Icons.Rounded.RestartAlt, label = "复位") {
                        selectedId = null
                        planMode = false
                        webView.value?.evaluateJavascript(
                            "window.__fpEmbed && window.__fpEmbed.reset()",
                            null,
                        )
                    }
                }

                if (layersOpen) {
                    FloorplanLayerPanel(
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 12.dp),
                        showPods = showPods,
                        onPods = { showPods = it },
                        onEdit = onEdit,
                        onClose = { layersOpen = false },
                    )
                }
            }
        }

        // ---- 底部面板（概览 / 设备两态）----
        // 叠在舞台之上，而不是与舞台并排：折叠时 WebView 尺寸完全不变，
        // 不会出现「WebView 重排瞬间把旧画面纵向拉伸」的错误中间帧。
        if (!loading) {
            FpSheetSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .onGloballyPositioned { c -> sheetTopPx = c.positionInRoot().y },
            ) {
                    // 收起/展开就是「展开内容向上收折」：横条永远在最上面，
                    // 下面的内容用垂直展开/收起 + 淡入淡出，面板高度自然连续变化，
                    // 不需要再去猜面板高度（那样很容易和测量打架，变成硬切）。
                    FpSheetHeader(onClick = {
                        if (sheetMinimal) {
                            sheetMinimal = false
                        } else {
                            selectedId = null
                            sheetMinimal = true
                        }
                    })
                    AnimatedVisibility(
                        visible = sheetMinimal,
                        enter = expandVertically(tween(240, easing = FastOutSlowInEasing)) +
                            fadeIn(tween(180)),
                        exit = shrinkVertically(tween(200, easing = FastOutSlowInEasing)) +
                            fadeOut(tween(120)),
                    ) {
                        FpSheetMiniStatus(
                            running = devices.count { it.on },
                            total = devices.size,
                        )
                    }
                    AnimatedVisibility(
                        visible = !sheetMinimal,
                        enter = expandVertically(
                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                            expandFrom = Alignment.Top,
                        ) + fadeIn(tween(200)),
                        exit = shrinkVertically(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(tween(140)),
                    ) {
                        if (selected != null) {
                            Column(
                                modifier = Modifier
                                    .heightIn(max = 480.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(bottom = 18.dp),
                            ) {
                                FloorplanDeviceSheet(d = selected, actions = actions, onBack = { selectedId = null })
                                Spacer(Modifier.height(12.dp))
                                DeviceScenes(scenes) { s -> run { sceneApi.triggerScene(s.entityId) } }
                            }
                        } else {
                            FloorplanOverviewSheet(
                                devices = devices,
                                rooms = rooms,
                                focusRoomId = null,
                                scenes = scenes,
                                onEdit = onEdit,
                                onFocusRoom = { roomId -> webView.value?.evaluateJavascript("window.__fpEmbed && window.__fpEmbed.room('$roomId')", null) },
                                onAllOn = {
                                    devices.filter { it.domain == "light" && !it.on }.forEach { d ->
                                        run { control.setBrightness(store, d, d.brightness.coerceAtLeast(60)) }
                                    }
                                },
                                onAllOff = {
                                    devices.filter { it.domain == "light" && it.on }.forEach { d ->
                                        run { control.toggle(store, d) }
                                    }
                                },
                                onScene = { s -> run { sceneApi.triggerScene(s.entityId) } },
                            )
                        }
                    }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        )
    }
}

/* ===================== web ↔ 原生桥 ===================== */

@Serializable
private data class FpAnchorPayload(val stage: Float = 0f, val items: List<FpAnchorItem> = emptyList())

@Serializable
private data class FpAnchorItem(val id: String, val x: Float = 0f, val y: Float = 0f)

private val fpJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** 注入为 `window.FpNative`；JS 调用在 WebView 线程，统一切回主线程更新 Compose 状态。 */
private class FpWebBridge(
    private val onAnchors: (Map<String, Pair<Float, Float>>) -> Unit,
    private val onTap: (String) -> Unit,
    private val onBlank: () -> Unit,
    private val onReady: () -> Unit,
    /** 原生已登录的会话 token：web 端在自己启动前把它写进 localStorage，避免二次登录 */
    private val tokenProvider: () -> String = { "" },
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun token(): String = runCatching { tokenProvider() }.getOrDefault("")

    @JavascriptInterface
    fun anchors(json: String) {
        val map = runCatching {
            fpJson.decodeFromString<FpAnchorPayload>(json).items.associate { it.id to (it.x to it.y) }
        }.getOrDefault(emptyMap())
        main.post { onAnchors(map) }
    }

    @JavascriptInterface
    fun tap(id: String, x: String, y: String) {
        main.post { onTap(id) }
    }

    @JavascriptInterface
    fun blank() {
        main.post { onBlank() }
    }

    @JavascriptInterface
    fun ready() {
        main.post { onReady() }
    }
}

/** Compose 颜色 → #RRGGBB（给 web 的 CSS / three.js 用）。 */
private fun hexOf(c: Color): String = "#%06X".format(0xFFFFFF and c.toArgb())

/** 舞台 URL 加 embed=1（内嵌模式：隐藏 web 自己的导航与面板）。 */
private fun embedOf(url: String): String =
    if (url.contains("?")) "$url&embed=1" else "$url?embed=1"

/**
 * debug 包的本地联调地址（存在 files/fp_dev_url 时生效），正式包永远走 baseUrl。
 *
 * 只接受回环地址（配合 `adb reverse tcp:5199 tcp:5199` 才有意义）。这个文件是联调
 * 留下的痕迹，`adb reverse` 一断它就变成死地址 —— 渲染层会在加载失败时自动回落到
 * 线上地址（见 WebViewClient.onReceivedError），这里额外过滤掉明显不合法的内容。
 */
private fun devOverrideUrl(context: android.content.Context): String? {
    val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    if (!debuggable) return null
    val raw = runCatching {
        File(context.filesDir, "fp_dev_url").takeIf { it.exists() }?.readText()?.trim()
    }.getOrNull().orEmpty()
    if (raw.isEmpty()) return null
    val host = runCatching { java.net.URI(raw).host }.getOrNull().orEmpty()
    val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
    if (!isLoopback) {
        // 非回环的联调地址通常是手误，直接忽略，避免把线上访问导到奇怪的主机上
        Log.d("FPWEB", "ignore dev override (not loopback): $raw")
        return null
    }
    return raw
}

/* ===================== 头部 ===================== */

@Composable
private fun FloorplanHeader(
    runningCount: Int,
    total: Int,
    planMode: Boolean,
    layersOpen: Boolean,
    onBack: () -> Unit,
    onToggleLayers: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(p.bgGlass2)
                .border(BorderStroke(0.8.dp, p.hairline), CircleShape)
                .fpClick(onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                tint = p.textHi,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "我的家",
                    style = t.fontLG.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                    color = p.textHi,
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(HyperStyle.shape(7.dp))
                        .background(Color(0xFFFFD9A3))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (planMode) "平面" else "3D",
                        style = t.fontXS.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                        color = Color(0xFF14100A),
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = "$total 台设备 · $runningCount 台运行中",
                style = t.fontXS.copy(fontSize = 11.5.sp),
                color = p.textMid,
            )
        }
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(HyperStyle.shape(13.dp))
                .background(if (layersOpen) p.textHi.copy(alpha = 0.12f) else p.bgGlass2)
                .border(BorderStroke(0.8.dp, p.hairline), HyperStyle.shape(13.dp))
                .fpClick(onToggleLayers),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Layers,
                contentDescription = "图层",
                tint = p.textHi,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/* ===================== 舞台辅助 ===================== */

@Composable
private fun StageLoading(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(12.dp))
        Text(text = "正在加载 3D 户型…", style = t.fontXS.copy(fontSize = 12.sp), color = p.textMid)
    }
}

/** 舞台加载失败的原生卡片：说清原因 + 一个重试入口，避免把浏览器错误页暴露给用户。 */
@Composable
private fun StageErrorCard(
    modifier: Modifier = Modifier,
    message: String,
    onRetry: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(20.dp)
    Column(
        modifier = modifier
            .padding(horizontal = 28.dp)
            .clip(shape)
            .background(p.bgGlass2)
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Rounded.CloudOff,
            contentDescription = null,
            tint = p.textMid,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "3D 户型没能打开",
            style = t.fontMD.copy(fontSize = 14.sp),
            color = p.textHi,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = message,
            style = t.fontXS.copy(fontSize = 11.5.sp),
            color = p.textMid,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .clip(HyperStyle.shape(12.dp))
                .background(p.accent)
                .fpClick(onRetry)
                .padding(horizontal = 22.dp, vertical = 9.dp),
        ) {
            Text(text = "重试", style = t.fontMD.copy(fontSize = 13.sp), color = p.onAccent)
        }
    }
}

@Composable
private fun FpToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(14.dp)
    Column(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(p.bgGlass2)
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            .fpClick(onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = p.textHi, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(2.dp))
        Text(text = label, style = t.fontXS.copy(fontSize = 8.5.sp), color = p.textMid)
    }
}

/** 图层抽屉：浮标显隐 + 编辑入口（模型本身的图层在 web 端，原生不重复控制）。 */
@Composable
private fun FloorplanLayerPanel(
    modifier: Modifier = Modifier,
    showPods: Boolean,
    onPods: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onClose: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(20.dp)
    Column(
        modifier = modifier
            .width(228.dp)
            .clip(shape)
            .background(p.cardBg)
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "图层",
                style = t.fontXS.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                color = p.textLow,
            )
            Text(
                text = "收起",
                style = t.fontXS.copy(fontSize = 10.5.sp),
                color = p.textMid,
                modifier = Modifier.fpClick(onClose),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = "设备浮标", style = t.fontSM.copy(fontSize = 12.5.sp), color = p.textHi)
            cn.stickykee.nativeapp.ui.components.GlassToggle(checked = showPods, onCheckedChange = onPods)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(HyperStyle.shape(11.dp))
                .background(p.textHi.copy(alpha = 0.07f))
                .fpClick(onEdit)
                .padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = p.accentInk,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "网页端编辑户型",
                style = t.fontXS.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = p.textHi,
            )
        }
    }
}

/** 设备面板底部「场景联动」。 */
@Composable
private fun DeviceScenes(scenes: List<DisplayEntity>, onScene: (DisplayEntity) -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = Modifier.padding(horizontal = 18.dp)) {
        Text(
            text = "场景联动",
            style = t.fontXS.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
            color = p.textLow,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (scenes.isEmpty()) {
                ScenePill("观影", Color(0xFFFFB078)) {}
                ScenePill("晚安", Color(0xFF8CA0FF)) {}
            } else {
                scenes.take(3).forEachIndexed { i, s ->
                    ScenePill(
                        s.friendlyName.ifBlank { "场景 ${i + 1}" }.take(6),
                        listOf(Color(0xFFFFB078), Color(0xFF8CA0FF), Color(0xFF78D7AA))[i % 3],
                    ) { onScene(s) }
                }
            }
        }
    }
}

@Composable
private fun ScenePill(label: String, tint: Color, onClick: () -> Unit) {
    val t = DesignTokens
    Row(
        modifier = Modifier
            .clip(HyperStyle.shape(12.dp))
            .background(tint.copy(alpha = 0.16f))
            .fpClick(onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = t.fontXS.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = tint,
        )
    }
}
