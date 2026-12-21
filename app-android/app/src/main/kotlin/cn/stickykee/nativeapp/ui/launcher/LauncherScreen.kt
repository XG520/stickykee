package cn.stickykee.nativeapp.ui.launcher

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.ui.design.LocalWindowLayout
import cn.stickykee.nativeapp.ui.design.WindowForm
import androidx.compose.ui.zIndex
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.DomainOf
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.isFoldableItem
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.card.CardLayoutStore
import cn.stickykee.nativeapp.ui.card.cardCanvas
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import cn.stickykee.nativeapp.ui.card.remoteServiceForDomain
import cn.stickykee.nativeapp.ui.card.defaultRemoteKeys
import cn.stickykee.nativeapp.ui.card.defaultHeaterKeys
import cn.stickykee.nativeapp.ui.card.heaterKeysWithDefaults
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.PillButton
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.energy.GridEnergyDetailSheet
import cn.stickykee.nativeapp.ui.mining.LineChartDetailSheet
import cn.stickykee.nativeapp.ui.telecom.TelecomUsageDetailSheet
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.min

/**
 * 小米桌面式首页：4 列图标网格 + 左右滑动分页 + 抖动编辑模式 + 底部 dock。
 * 点图标开设备抽屉；长按进入整理，设备操作收在抽屉中。
 * 小组件复用卡片渲染器，点它进卡片编辑器 —— 与主页「所见即所编辑」一致。
 *
 * 拖拽在根层完成：手势集中在根层单一 pointerInput（Initial pass + consume），
 * 每个槽位只是纯视觉单元，被拖物体画在根层最上层，完全跟手，松手直接落到预览槽位；
 * dock 与网格共用同一个图标组件、同一套槽位度量 —— 就是同一份图标。
 */
@Composable
fun LauncherScreen(
    launcher: LauncherLayoutStore,
    cardLayout: CardLayoutStore,
    entityApi: EntityApi,
    store: EntityStateStore,
    theme: ThemeConfig,
    snackbar: SnackbarHostState,
    onOpenApp: (String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val m = LauncherMetrics
    val d = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val entities by store.states.collectAsState()
    val actions = remember(entityApi, store) { LauncherActions(entityApi, store) }
    val cardLookupMap = remember(cardLayout.layout) {
        cardLayout.layout?.pages?.flatMap { it.cards }?.associateBy { it.id }.orEmpty()
    }
    val widgetSizes = remember(cardLookupMap) {
        cardLookupMap.values.associate { card ->
            val normalized = normalizeCard(card)
            card.id to (normalized.w to normalized.h)
        }
    }

    val dark = theme.mode == "dark" || (theme.mode == "system" && isSystemInDarkTheme())
    val canvas = remember(p, dark) { cardCanvas(p, dark) }
    // 排版预设（4×6 / 4×7 / 5×9）：随 ThemeConfig.gridPreset 切换，网格尺寸/间距/容量全部自适应
    LaunchedEffect(theme.gridPreset) { LauncherMetrics.applyPreset(theme.gridPreset) }

    var editing by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    // 长按图标：动作菜单（重命名 / 换图标 / 信息），不进编辑模式。锚点 = 长按点的根坐标
    var menuEntry by remember { mutableStateOf<SlotEntry?>(null) }
    var menuAnchor by remember { mutableStateOf(Offset.Zero) }
    // 长按菜单「删除」的二次确认
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SlotEntry?>(null) }
    // 页预览条「删除页面」二次确认：待删页 id
    var confirmDeletePage by remember { mutableStateOf<String?>(null) }
    // 菜单里打开的二级弹窗："rename" / "icon" / "info"
    var itemDialog by remember { mutableStateOf("") }
    // 预设卡「更换绑定设备」弹层的目标条目
    var rebindTarget by remember { mutableStateOf<SlotEntry?>(null) }
    // 遥控器面板 / 按键配置 / 传感器折线图的当前目标
    var bindTarget by remember { mutableStateOf<SlotEntry?>(null) }
    var bindKeyId by remember { mutableStateOf<String?>(null) }
    var remoteConfigTarget by remember { mutableStateOf<SlotEntry?>(null) }
    var onlinePickTarget by remember { mutableStateOf<SlotEntry?>(null) }
    var chartEntityId by remember { mutableStateOf<String?>(null) }
    // 折线图卡片详情（未绑定实体时也允许打开，展示模拟趋势与洞察）
    var lineChartTarget by remember { mutableStateOf<LauncherItem?>(null) }
    // 国家电网能源卡片详情（分时图表 / 历史趋势 / 全部传感器）
    var gridEnergyTarget by remember { mutableStateOf<LauncherItem?>(null) }
    // 话费流量卡片详情（账单 / 流量 / 语音 / 短信全部套餐指标）
    var telecomTarget by remember { mutableStateOf<LauncherItem?>(null) }
    // 小米式图标组：展开面板 / 组内编辑 / 重命名 / 添加 / 长按菜单选择目标组
    var openFolderKey by remember { mutableStateOf<String?>(null) }
    var folderEditing by remember { mutableStateOf(false) }
    var folderRenameOpen by remember { mutableStateOf(false) }
    var folderAddTarget by remember { mutableStateOf<String?>(null) }
    var folderPickerTarget by remember { mutableStateOf<SlotEntry?>(null) }
    // number / input_number 实体图标的数值调节面板
    var numberControlItem by remember { mutableStateOf<LauncherItem?>(null) }
    // 从图标组内打开抽屉时，用图标组当前屏幕位置做弹出锚点（组内成员没有桌面槽位）
    var drawerAnchorPx by remember { mutableStateOf<Offset?>(null) }
    val context = LocalContext.current
    // 逐个图标的名称/字形/图片：启动读一次，之后读内存态
    LaunchedEffect(Unit) { ItemStyleStore.ensure(context) }
    // 长按空白格时记录插入位置（-1 表示追加到队尾）
    var pendingIndex by remember { mutableStateOf(-1) }
    var pendingSlot by remember { mutableStateOf(-1) }
    // 添加弹层的初始分页：0 设备图标，1 小组件
    var addTab by remember { mutableStateOf(0) }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 根层槽位登记 + 拖拽状态：网格、dock、根层悬浮层共用同一套模型
    val reg = remember { SlotRegistry() }
    val drag = remember { DragState() }
    // 记录每页是否已占满一屏（内容超出可见行）；满页时新增自动转到下一页
    val pageFull = remember { mutableMapOf<String, Boolean>() }
    // 批量选择 / 聚合：空心圆选中，长按已选中图标把整组收拢成一个可拖动整体
    val group = remember { GroupState() }

    // 回弹（ease-out，240ms）：跟手阶段不过动画；落点被拒绝时从松手位置平滑回到拖拽前的原位
    val followSpec = remember { snap<Float>() }
    val snapSpec = tween<Float>(m.snapBackMs, easing = snapBackEasing())
    val liftScale by animateFloatAsState(
        if (drag.returning) 1f else 1.06f,
        if (drag.returning) snapSpec else followSpec,
        label = "liftScale",
    )
    LaunchedEffect(drag.returning) {
        if (!drag.returning) return@LaunchedEffect
        // 动画跑完才解除拖拽状态：提前 end() 会让悬浮层在半路消失、图标跳到格位
        delay(m.snapBackMs.toLong())
        drag.end()
    }

    // 聚合：收拢动画跑完才转入完全跟手（跟手阶段不过动画）；整组回弹同样等动画跑完才解除状态
    val mergeSpec = tween<Float>(m.mergeMs, easing = snapBackEasing())
    LaunchedEffect(group.merged) {
        if (!group.merged) return@LaunchedEffect
        delay(m.mergeMs.toLong())
        group.mergeDone = true
    }
    LaunchedEffect(group.returning) {
        if (!group.returning) return@LaunchedEffect
        delay(m.mergeMs.toLong())
        group.end()
    }
    // 页预览条只在编辑态存在：退出编辑后清掉落点登记，避免残留矩形参与命中
    LaunchedEffect(editing) {
        if (!editing) reg.previewRects.clear()
    }

    var drawerKey by remember { mutableStateOf<String?>(null) }
    var drawerClosing by remember { mutableStateOf(false) }
    // dock 里已占用的元素 key 集合（网格渲染时跳过，避免双重绘制）
    val dockKeys = remember(launcher.layout?.dock) {
        launcher.layout?.dock
            ?.filter { it.kind == "folder" || it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }
            ?.map(::itemKey)?.toSet() ?: emptySet()
    }

    LaunchedEffect(launcher) {
        // 先读本地缓存（DataStore，极快）：命中则立刻渲染，避免「空」闪现
        // 后台同步服务端最多一次；服务端变更另经 WS prefs 广播自动热刷
        launcher.bootstrap()
    }

    LaunchedEffect(launcher.layout, launcher.loading, launcher.error, entities) {
        val layout = launcher.layout ?: return@LaunchedEffect
        if (!launcher.loading && launcher.error == null && layout.pages.all { it.items.isEmpty() }) {
            launcher.seedEmptyPage(defaultItems(entities))
        }
    }

    val pages = remember(launcher.layout) { launcher.layout?.pages.orEmpty() }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val openFolderItem = remember(launcher.layout, openFolderKey) {
        val k = openFolderKey
        if (k == null) null
        else (launcher.layout?.pages.orEmpty().flatMap { it.items } + launcher.layout?.dock.orEmpty())
            .firstOrNull { it.kind == "folder" && itemKey(it) == k }
    }
    LaunchedEffect(openFolderKey, openFolderItem) {
        if (openFolderKey != null && openFolderItem == null) {
            openFolderKey = null
            folderEditing = false
            folderRenameOpen = false
            folderAddTarget = null
        }
    }
    // 实时读布局：手势是长生命期协程，用 pages 快照会在翻页/新增页后指到错的页
    fun currentPageId(): String =
        launcher.layout?.pages?.getOrNull(pagerState.currentPage)?.id.orEmpty()
    val cardLookup: (String) -> NativeCard? = remember(cardLookupMap) { { id -> cardLookupMap[id] } }
    // 面向用户的连接错误文案（接口地址 / 超时阈值只在日志里：store.rawError）
    val connErr = launcher.error ?: cardLayout.error

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        // 秒级 tick：翻页时钟秒位每秒变化并重播翻入动画；普通时分钟卡随之刷新无副作用。
        // 仅在页面处于 RESUMED 时运行：应用退到后台后暂停，避免每秒写状态触发重组与 GC。
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(1_000)
                clockNow = System.currentTimeMillis()
            }
        }
    }

    fun closeDrawer() {
        if (drawerKey != null) drawerClosing = true
    }

    // 磨玻璃半径：打开 20dp、关闭回到 0，沿用抽屉的 popMs / dismissMs 与同一条曲线
    val blurRadius by animateDpAsState(
        targetValue = if (drawerKey == null || drawerClosing) 0.dp else m.blurMax,
        animationSpec = tween(if (drawerClosing) m.dismissMs else m.popMs, easing = popEasing()),
    )
    // 进入/退出编辑的过渡改为纯 transform：padding 只在切换瞬间固化一次（网格不再逐帧重排、
    // Text 不再逐帧重测量），过渡期间每槽位按「旧布局位置 → 新布局位置」用 graphicsLayer 平移
    // 插值。槽位位置与格高线性相关，缓动进度上的线性插值与原来的逐帧布局动画逐帧等价，
    // 视觉效果不变。这是本次卡顿优化的核心：动画路径上没有任何 layout。
    val editAnim = remember { Animatable(0f) }
    LaunchedEffect(editing) {
        editAnim.animateTo(
            targetValue = if (editing) 1f else 0f,
            animationSpec = tween(
                durationMillis = if (editing) m.editEnterMs else m.editExitMs,
                easing = if (editing) editEnterEasing() else editExitEasing(),
            ),
        )
    }
    val editT = editAnim.value
    // 用进度是否到位判断过渡态，而不是 isRunning：editing 翻转首帧 effect 尚未执行，
    // isRunning 还是 false 会漏掉首帧补偿（图标先跳终点再弹回 = 闪烁）。editT 末帧精确
    // 收敛到目标，所以这个判定首帧即生效、末帧即退出，与 effect 调度时序无关。
    val transitioning = editTransitioning(editT, editing)
    val topPx = with(d) { m.editTopReserve.toPx() }
    val stripPx = with(d) { m.editStripReserve.toPx() }
    // 编辑态 = 整张桌面（网格 + 页点 + dock）作为一块，围绕中心等比缩小到刚好让出
    // 顶部操作条与底部预览条的高度；排版尺寸（格高、间距、卡片）一律不变，
    // 因此卡片不会被压扁、间距与图标按同一比例一起缩 —— 不是「单独缩小图标」。
    // 顶部胶囊与页预览条画在根层，不参与这块缩放。
    var boardH by remember { mutableStateOf(0f) }
    val fitK = if (boardH > topPx + stripPx && boardH > 0f) {
        ((boardH - topPx - stripPx) / boardH).coerceIn(0.55f, 1f)
    } else 1f
    val boardScale = lerpF(1f, fitK, editT)
    // 缩放绕中心，缩小后上下各让出 (1-k)H/2；再把整块往下/上挪，让上留白 = topPx、下留白 = stripPx
    val boardDY = lerpF(0f, (topPx - stripPx) / 2f, editT)

    // 旋转屏幕时结束进行中的拖拽 / 编辑，避免横竖屏坐标系切换后残留落点或错位
    val landscapeNow = LocalWindowLayout.current.isLandscape
    LaunchedEffect(landscapeNow) {
        if (drag.key != null) drag.end()
        if (group.merged) group.end()
        group.clearSelection()
        editing = false
        pendingIndex = -1
        pendingSlot = -1
        openFolderKey = null
        folderEditing = false
        folderRenameOpen = false
        folderAddTarget = null
        folderPickerTarget = null
        numberControlItem = null
    }

    fun resetPending() {
        pendingIndex = -1
        pendingSlot = -1
    }

    // 编辑模式操作条里的添加入口（未长按具体格时追加到末尾）
    fun openAdd(which: Int) {
        addTab = which
        showAdd = true
    }

    BackHandler(enabled = editing) {
        editing = false
        resetPending()
        group.clearSelection()
    }
    BackHandler(enabled = showAdd) {
        showAdd = false
        resetPending()
    }
    BackHandler(enabled = itemDialog.isNotBlank()) { itemDialog = "" }
    BackHandler(enabled = menuEntry != null && itemDialog.isBlank()) { menuEntry = null }
    BackHandler(enabled = drawerKey != null) { closeDrawer() }
    BackHandler(enabled = bindTarget != null) { bindTarget = null; bindKeyId = null }
    // 单键绑定页打开时，列表页返回 handler 让位：返回先关单键页、回到列表
    BackHandler(enabled = remoteConfigTarget != null && bindTarget == null) { remoteConfigTarget = null }
    BackHandler(enabled = onlinePickTarget != null) { onlinePickTarget = null }
    BackHandler(enabled = chartEntityId != null) { chartEntityId = null }
    BackHandler(enabled = lineChartTarget != null) { lineChartTarget = null }
    BackHandler(enabled = gridEnergyTarget != null) { gridEnergyTarget = null }
    BackHandler(enabled = telecomTarget != null) { telecomTarget = null }

    // 同一故障只提示一次：断网时重复操作不再刷屏，状态由常驻引导条说明
    fun report(err: String?, prefix: String = "保存失败") {
        if (err == null) return
        val msg = if (launcher.offline || cardLayout.offline) err else "$prefix：$err"
        val notice = launcher.next(msg) ?: return
        scope.launch { snackbar.showSnackbar(notice) }
    }

    /** 取条目内某键的绑定；未登记时回退出厂默认服务 / 命令。 */
    fun remoteKeyOf(item: LauncherItem, keyId: String): RemoteKey {
        val def = remoteKeyDef(keyId)
        return item.remoteKeys.firstOrNull { it.key == keyId }
            ?: RemoteKey(key = keyId, label = def.label, service = def.defaultService, command = def.defaultCommand)
    }

    /** 遥控器按键执行：解析实体 / 服务 / 命令，直连 HA 服务（命令类按键不做乐观开关预写）。 */
    fun execRemoteKey(key: RemoteKey) {
        if (key.entity.isBlank()) { report("该按键未绑定实体", "无法执行"); return }
        scope.launch {
            var svc = key.service
            var domain = DomainOf(key.entity)
            if (svc.contains(".")) { domain = svc.substringBefore("."); svc = svc.substringAfter(".") }
            // 兜底：按实体域校正到该域支持的服务（button 只有 press，scene/script/automation 用 turn_on），
            // 避免出厂默认的 toggle / send_command 打到不支持该服务的实体上导致调用失败
            svc = remoteServiceForDomain(domain, svc)
            val data = mutableMapOf<String, JsonElement>()
            // 仅 send_command（遥控/媒体发命令）需要 command；press / toggle / turn_on 等无参服务
            // 不带命令字段，避免把命令码塞进 service_data 被严格校验的 HA 拒成 400。
            if (svc == "send_command" && key.command.isNotBlank()) {
                data["command"] = JsonPrimitive(key.command)
            }
            key.data.forEach { (k, v) -> data[k] = JsonPrimitive(v) }
            // 域随实体走：实体前缀即调用域（remote / media_player / button …），不再强行改写
            val callDomain = domain
            val error = runCatching {
                withContext(Dispatchers.Default) { entityApi.callService(callDomain, svc, key.entity, data) }
            }.exceptionOrNull()?.message
            report(error, "按键失败")
        }
    }

    // 用户主动重试：经事件总线触发同步（本层不引用同步模块），结果由事件总线回传后提示。
    // gate 在 requestSync 内已复位，所以这次尝试的结果仍会出现一次（不会重复刷屏）
    fun retryNow() {
        launcher.requestSync()
        cardLayout.requestSync()
    }

    fun sized(item: LauncherItem): LauncherItem {
        if (item.kind == "preset") {
            val pe = presetEntry(item.presetId)
            // 仅在尺寸缺失时回退注册表默认；已选的 1×1 紧凑形态保持不变
            if (pe != null && (item.w <= 0 || item.h <= 0)) {
                return item.copy(w = pe.w, h = pe.h, slot = -1)
            }
        }
        val size = if (item.kind == "widget") widgetSizes[item.cardId] else null
        return if (size == null) item else item.copy(w = size.first, h = size.second)
    }

    // 网格里的元素（dock 里的元素只在 dock 行绘制，网格跳过避免双重绘制）
    // 必须实时读 store 的最新布局：手势层是长生命期协程（pointerInput(Unit)），
    // 捕获 composable 外层的 pages 只会拿到首次组合时的快照，用它算让位/落点会按老布局判断，
    // 出现「明明放得下却把卡片塞到别处、甚至塞到屏幕外」。
    fun gridItems(pageId: String): List<LauncherItem> {
        val layout = launcher.layout ?: return emptyList()
        val dockNow = layout.dock.map { itemKey(it) }.toSet()
        return layout.pages.firstOrNull { it.id == pageId }?.items.orEmpty()
            .filterNot { itemKey(it) in dockNow }
            .map(::sized)
    }

    /** 实体单击分流：可控域按偏好直切/开抽屉；数值传感器开折线图；其余开抽屉。 */
    fun handleEntityTap(item: LauncherItem, anchorPx: Offset? = null) {
        drawerAnchorPx = anchorPx
        // 折线图预设卡：无论是否绑定实体都打开趋势详情；未绑定走模拟数据
        if (item.kind == "preset" && item.presetId == "line_chart") {
            lineChartTarget = item
            return
        }
        if (item.kind == "preset" && item.presetId == "grid_energy") {
            gridEnergyTarget = item
            return
        }
        if (item.kind == "preset" && item.presetId == "telecom_usage") {
            telecomTarget = item
            return
        }
        val eid = item.entityId
        if (eid.isBlank()) return
        val ent = entities[eid]
        val domain = ent?.domain ?: DomainOf(eid)
        // number / input_number 图标：点按直接打开滑杆面板调节数值（如风速档位）
        if (isNumberControlItem(item, domain)) {
            numberControlItem = item
            return
        }
        // 卡片包可在包内声明单击动作（toggle / turn_on / turn_off），覆盖实体域默认逻辑
        val pluginTap = if (item.kind == "preset") {
            cn.stickykee.nativeapp.ui.launcher.CardPluginRegistry
                .specForPreset(item.presetId)?.tapAction.orEmpty()
        } else ""
        if (pluginTap.isNotBlank() && ent != null) {
            scope.launch { actions.invoke(eid, pluginTap)?.let { report(it, "执行失败") } }
            return
        }
        when {
            domain in SENSOR_NUMERIC_DOMAINS -> chartEntityId = eid
            domain in EXECUTE_DOMAINS -> {
                // 场景 / 脚本 / 自动化 / 按钮：单击即触发，不开抽屉
                scope.launch { actions.invoke(eid, executeService(domain))?.let { report(it, "执行失败") } }
            }
            domain in CONTROL_DOMAINS -> {
                if (LauncherPrefs.tapOpensDrawer(context)) {
                    drawerKey = "icon:$eid"
                    drawerClosing = false
                } else {
                    scope.launch { actions.invoke(eid, "toggle")?.let { report(it, "执行失败") } }
                }
            }
            else -> {
                drawerKey = "icon:$eid"
                drawerClosing = false
            }
        }
    }

    fun openEntry(e: SlotEntry) {
        when (e.item.kind) {
            "app" -> onOpenApp(e.item.appId)
            // 旧的自定义卡片不再提供编辑入口：点击仅做无害的空操作，避免误入已下线的编辑器
            "widget" -> Unit
            "icon" -> handleEntityTap(e.item)
            "preset" -> handleEntityTap(e.item)
            "folder" -> {
                menuEntry = null
                folderEditing = false
                openFolderKey = e.key
            }
        }
    }

    /** 在图标组面板里点某个成员：先收起面板再执行，抽屉用图标组位置作为锚点。 */
    fun openFolderChild(folderKey: String, child: LauncherItem) {
        val anchor = reg.anchorFor(folderKey).takeIf { it != Offset.Zero }
        openFolderKey = null
        folderEditing = false
        folderAddTarget = null
        folderRenameOpen = false
        when (child.kind) {
            "app" -> onOpenApp(child.appId)
            "icon" -> handleEntityTap(child, anchor)
            "preset" -> handleEntityTap(child, anchor)
        }
    }

    // 长按空白格：只记录插入位置（进入编辑模式由长按计时完成，不自动弹添加抽屉）
    fun markAddAt(p: Offset) {
        val slot = reg.gridSlotAt(p)
        if (slot >= 0) {
            val row = slot / 64
            val col = slot % 64
            pendingSlot = slot
            pendingIndex = reg.gridEntries.count {
                val r = it.slot / 64
                val c = it.slot % 64
                it.slot >= 0 && (r < row || (r == row && c < col))
            }
        } else {
            pendingSlot = -1
            pendingIndex = -1
        }
    }

    // 提交拖拽结果：与屏幕上的让位预览完全一致（同一个预览序），所以松手不会回弹
    fun commitDrop() {
        val key = drag.key ?: return
        val item = drag.item ?: return
        val pageId = drag.pageId
        // 落点与来源要在 drag.end() 之前定格：drag 是松手后立刻清空的状态，
        // 若把 drag.liveSlot / drag.fromDock 留在 launch 里读，读到的永远是 end() 之后的值
        val slot = drag.liveSlot
        // 边缘翻页后指针通常还贴在外框之外：按网格算会得到 -1（判成落点无效而回弹）。
        // 跨过页的拖拽把指针夹回网格内再折算槽位，这样「拖到边缘翻页 → 松手」就落在新页上。
        val crossPage = pageId.isNotBlank() && pageId != drag.startPageId
        val landSlot = if (slot >= 0 || !crossPage) slot
        else reg.clampedGridSlotAt(drag.center, item.w, item.h)
        val insertIndex = drag.liveIndex
        val fromDock = drag.fromDock
        // 拖到图标组上松手 = 直接移入该组（小米桌面同款手势；卡片 / 小组件 / 图标组本身不接收）
        val folderHit = (reg.entryAt(drag.center) ?: reg.entryAt(drag.pointer))
            ?.takeIf { it.item.kind == "folder" && it.key != key }
        if (folderHit != null && isFoldableItem(item)) {
            scope.launch {
                report(launcher.moveItemsToFolder(folderHit.key, listOf(key)), "移入失败")
                drag.end()
            }
            return
        }
        // 拖到底部页预览条上的另一页 = 直接把这一张搬到那一页：原页立刻少一张、目标页按空位落位，
        // 不做整页重排，所以两侧的既有卡片都不会被动。目标页放不下时回弹，不硬塞也不缩放。
        val destPage = reg.previewPageAt(drag.pointer).ifBlank { reg.previewPageAt(drag.center) }
        if (destPage.isNotBlank() && destPage != pageId) {
            val cols = if (reg.columns > 0) reg.columns else m.columns
            val rowsNow = if (reg.rows > 0) reg.rows else m.ROWS_PER_PAGE
            val moved = listOf(sized(item))
            scope.launch {
                val sel = moved.map(::itemKey).toSet()
                val existing = launcher.layout?.pages?.firstOrNull { it.id == destPage }?.items.orEmpty()
                    .filterNot { itemKey(it) in sel }
                    .map(::sized)
                val toSlots = groupSlots(existing, moved, -1, cols, rowsNow)
                if ((toSlots[itemKey(moved.first())] ?: -1) < 0) {
                    report("目标页已没有空位")
                    drag.snapBack()
                    return@launch
                }
                val err = launcher.placeGroupOnPage(moved, destPage, toSlots)
                if (err != null) {
                    report(err)
                    drag.snapBack()
                    return@launch
                }
                val idx = launcher.layout?.pages.orEmpty().indexOfFirst { it.id == destPage }
                if (idx >= 0) pagerState.scrollToPage(idx)
                drag.end()
            }
            return
        }
        if (landSlot >= 0) {
            val base = reg.viewportItems(gridItems(pageId))
            // 跨页拖拽时被拖元素不在目标页的 items 里，补进去才能按实时落点钉住
            val preview = if (base.any { itemKey(it) == key }) base else base + sized(item)
            // 用注册表里的「当前窗口列数」：横屏列数与预设不同，这里必须与屏幕上排布同源，
            // 否则松手写回的 slot 按竖屏列数算，切回竖屏会整体错位
            val cols = if (reg.columns > 0) reg.columns else m.columns
            val rowsNow = if (reg.rows > 0) reg.rows else LauncherMetrics.ROWS_PER_PAGE
            // 跨页时不带「原槽优先」：原槽属于上一页，留着会让让位判断把元素吸到别的页位置
            val originSlot = if (crossPage) -1 else drag.originSlot
            val cells = liveGridCells(preview, key, landSlot, originSlot, cols, rowsNow)
            if (reg.landscape) {
                // 横屏视觉顺序归一成竖屏可承载的规范槽位再落盘：竖屏布局不会被横屏列号打乱
                val ordered = cells
                    .sortedWith(compareBy({ it.row }, { it.col }))
                    .map { it.item }
                val storage = packItemsForViewport(ordered, m.columns, m.ROWS_PER_PAGE)
                val slots = storage.associate { itemKey(it) to it.slot }
                scope.launch {
                    report(launcher.dropToGrid(pageId, key, slots, fromDock, m.columns, m.ROWS_PER_PAGE))
                }
                return
            }
            // 只提交「被拖元素 + 位置真的变了的让位者」。
            // 手势协程是 pointerInput(Unit) 起的长生命周期作用域，闭包里的 pages 是启动时的快照，
            // 之后别的拖拽改动到不了这里；把它整体写回会把无关元素按旧坐标覆盖回去，
            // 表现就是「拖一个，别的卡片自己跳回原位」。
            // 冻结元素在 cells 里恒等于 preview 的槽位，所以「变了」等价于「本次参与让位」。
            val before = preview.associate { itemKey(it) to it.slot }
            val slots = cells.associate { itemKey(it.item) to it.row * 64 + it.col }
                .filter { (k, v) -> k == key || before[k] != v }
            scope.launch { report(launcher.dropToGrid(pageId, key, slots, fromDock, cols, rowsNow)) }
            return
        }
        if (insertIndex >= 0) {
            val order = liveDockOrder(launcher.dockItems, key, insertIndex, item)
            scope.launch { report(launcher.dropToDock(pageId, key, order, fromDock)) }
            return
        }
        // 没有可提交的落点（dock 已满时 dockIndexAt 返回 -1）：不写入，图标回弹到拖拽前的原位
        Log.d("LauncherLayout", "drop rejected key=$key, snap back to origin")
        drag.snapBack()
    }

    // 整组落点：保留选中元素之间的相对排布，落到目标页首个可用区；整块放不下时逐格追加，
    // 目标页没有空间的那部分自动开新页承接（与小米满页自动翻页一致）。落点无效则整组回弹。
    fun commitGroupDrop() {
        val moved = group.selected.mapNotNull { group.items[it] }.map(::sized)
        if (moved.isEmpty()) return
        val target = group.targetPage
        if (target.isBlank()) {
            Log.d("LauncherLayout", "group drop rejected size=${moved.size}, snap back to origin")
            group.snapBack()
            return
        }
        val sel = moved.map(::itemKey).toSet()
        val existing = pages.firstOrNull { it.id == target }?.items.orEmpty()
            .filterNot { itemKey(it) in sel }
            .map(::sized)
        // 与当前窗口排布同源（横屏列数/行数可能与预设不同）
        val gCols = if (reg.columns > 0) reg.columns else m.columns
        val gRows = if (reg.rows > 0) reg.rows else m.ROWS_PER_PAGE
        val existingNow = if (reg.landscape) reg.viewportItems(existing) else existing
        val slots = groupSlots(existingNow, moved, group.anchorSlot, gCols, gRows)
        val fit = moved.filter { (slots[itemKey(it)] ?: -1) >= 0 }
        val overflow = moved.filter { (slots[itemKey(it)] ?: -1) < 0 }
        var landed = target
        scope.launch {
            if (fit.isNotEmpty()) {
                val err = launcher.placeGroupOnPage(fit, target, slots)
                if (err != null) { report(err); return@launch }
            }
            if (overflow.isNotEmpty()) {
                val newId = launcher.addPage()
                if (newId == null) { report("没有可用页放置剩余图标"); return@launch }
                val fresh = groupSlots(emptyList(), overflow, group.anchorSlot, gCols, gRows)
                val err = launcher.placeGroupOnPage(overflow, newId, fresh)
                if (err != null) { report(err); return@launch }
                landed = newId
            }
            // 落到哪页就翻到哪页：批量放置的结果立刻可见（编辑态锁页，翻页由这里完成）
            val pages0 = launcher.layout?.pages.orEmpty()
            val at = pages0.indexOfFirst { it.id == landed }
            if (at >= 0) pagerState.scrollToPage(at)
        }
    }

    // 系统触摸阈值（dp → px 在组合期换算，手势层直接使用）
    val slopPx = with(d) { 9.dp.toPx() }
    // 边缘翻页热区宽度与停留时长：拖到屏幕左右边缘停一下，自动翻到相邻页
    val edgePx = with(d) { 46.dp.toPx() }
    val edgeDwellMs = 420L
    // 手势层只写这两个状态（指针贴在哪一侧 / 何时贴上去），计时与翻页由下面的看门狗驱动：
    // 把协程写进手势 lambda 会捕获过多局部变量，在真机上触发 D8 的寄存器类型校验失败。
    val edgeDir = remember { mutableIntStateOf(0) }
    val edgeSince = remember { mutableLongStateOf(0L) }
    val dragActive = drag.key != null || group.merged
    LaunchedEffect(dragActive) {
        if (!dragActive) {
            edgeDir.intValue = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(50)
            val dir = edgeDir.intValue
            if (dir == 0) continue
            if (System.currentTimeMillis() - edgeSince.longValue < edgeDwellMs) continue
            val pagesNow = launcher.layout?.pages.orEmpty()
            val nxt = pagerState.currentPage + dir
            if (nxt !in pagesNow.indices) {
                // 已经是最左/最右页：重置计时，不在同一侧反复触发
                edgeSince.longValue = System.currentTimeMillis()
                continue
            }
            pagerState.animateScrollToPage(nxt)
            if (drag.key != null) {
                // 归属迁到新页：松手就落在这一页，而不是被写回原页
                drag.pageId = pagesNow.getOrNull(pagerState.currentPage)?.id ?: drag.pageId
                // 原槽属于上一页，跨页后没有「原槽优先」的意义
                drag.originSlot = -1
            } else {
                group.anchorSlot = -1
            }
            edgeSince.longValue = System.currentTimeMillis()
        }
    }

    // 顶栏已移除：状态栏留白统一由外层 Scaffold 的 content padding 处理，
    // 这里不再叠加 statusBarsPadding，页面顶部与状态栏直接衔接
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                reg.rootOrigin = coords.positionInRoot()
                reg.rootSize = coords.size
            }
            // 根层唯一手势层：点按 / 长按 / 长按拖动都从这里出发，跨网格与 dock 不断手
            // key 固定为 Unit：手势内部读 editing / showAdd / drawerKey 的当前值，
            // 若把它们当 key，长按进入编辑会重启手势作用域、打断正在进行的拖拽
            .pointerInput(Unit) {
                val longMs = viewConfiguration.longPressTimeoutMillis
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitPointerEvent(PointerEventPass.Initial)
                        val ch = down.changes.firstOrNull() ?: continue
                        if (!ch.pressed) continue
                        // 弹层内的手势交还弹层自己处理（这里不 consume）；任何表单 / 抽屉 / 配置页打开时，
                        // 根层手势都不再命中后方桌面元素，避免点击穿透到底下的图标 / 卡片
                        val overlayOpen = showAdd || drawerKey != null || menuEntry != null ||
                            rebindTarget != null || bindTarget != null || remoteConfigTarget != null || onlinePickTarget != null ||
                            chartEntityId != null || lineChartTarget != null || gridEnergyTarget != null || telecomTarget != null || confirmDelete || deleteTarget != null ||
                            confirmDeletePage != null || itemDialog.isNotBlank() ||
                            openFolderKey != null || folderRenameOpen || folderAddTarget != null || folderPickerTarget != null ||
                            numberControlItem != null
                        if (overlayOpen) continue
                        val start = reg.rootOrigin + ch.position
                        val hit = reg.entryAt(start)
                        // 卡片内按键命中：点按直触发，长按该键弹单键绑定（优先级高于卡片菜单）
                        val keyHit = reg.keyAt(start)
                        // 选择圆按「谁画了它」命中（改样式不改命中几何，与原 × 同一条规则）：
                        // dock 槽位命中区比槽距宽、未满时重叠，中心最近规则会把圆归到相邻图标，
                        // 选择就落到别的图标上
                        val selectEntry = if (editing) reg.badgeHitEntry(start, reg.badgeR) else null
                        val badge = selectEntry != null
                        var held = false
                        var moved = false
                        var dragging = false
                        // 长按已选中的图标 = 整组聚合拖动（与单图标拖拽互斥）
                        var groupDragging = false
                        // 本次长按落在图标上：抬手未移动就弹动作菜单（小米 / iOS 行为）
                        var menuPick = false
                        var pressed = true
                        var lastUp: Offset = start
                        // 拖拽意图一旦判定就锁存被抓取元素：之后每一帧都跟手。之前每帧都要重新命中，
                        // 指针移到空白格或网格边界外（dock、页预览条一带）时 hit 变 null，整组在半路
                        // 冻住、无法向下移动
                        var grabbed: SlotEntry? = null
                        // awaitPointerEvent 只在有事件时返回：手指静止不动就没有事件，所以另开计时，
                        // 到长按时限立刻进入编辑模式（与小米桌面一致）
                        val longTimer = scope.launch {
                            delay(longMs)
                            if (!pressed) return@launch
                            // 时限内已经移动 = 翻页/拖拽意图，不是「长按」
                            if (!longPressIntent(moved, badge)) return@launch
                            held = true
                            // 与小米桌面一致：按满时长立刻反馈（震一下），不等抬手
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (editing) return@launch
                            if (keyHit != null) {
                                // 长按卡内按键：直接进入该键的绑定配置，不弹卡片动作菜单
                                bindTarget = keyHit.first
                                bindKeyId = keyHit.second
                            } else if (hit != null) {
                                // 长按图标 = 立刻弹出动作菜单，手指仍按着也算触发；
                                // 之后若继续移动，下面会关掉菜单转成拖拽
                                menuPick = true
                                menuEntry = hit
                                menuAnchor = start
                            } else {
                                // 长按空白 = 进入仪表盘编辑模式
                                editing = true
                            }
                        }
                        // 事件循环：手指移动时持续更新落点；边缘翻页由 LaunchedEffect 的看门狗负责
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val c = ev.changes.firstOrNull() ?: continue
                            if (!c.pressed) {
                                pressed = false
                                longTimer.cancel()
                                // 落点按抬手位置判定（指针静止时没有事件，最后一次 update 可能早于抬手）
                                if (groupDragging) group.targetPage = reg.previewPageAt(reg.rootOrigin + c.position)
                                break
                            }
                            val pos = reg.rootOrigin + c.position
                            lastUp = pos
                            if ((pos - start).getDistanceSquared() > slopPx * slopPx) moved = true
                            val target = dragTarget(grabbed, held, editing, hit, badge, moved)
                            if (target != null) {
                                // 菜单已经弹出、手指又继续移动：让位给拖拽（小米同款）
                                if (menuEntry != null) menuEntry = null
                                if (bindTarget != null) { bindTarget = null; bindKeyId = null }
                                if (grabbed == null) {
                                    // 长按已选中的图标 = 整组收拢；单图标仍按原规则拖拽
                                    if (held && target.key in group.selected) groupDragging = true
                                    else dragging = true
                                    grabbed = target
                                }
                                if (groupDragging) {
                                    if (!group.merged) group.beginMerge(reg, target, start)
                                    // 一旦移动就结束收拢阶段：整组立刻零插值跟手。
                                    // 只有「长按不动」时才看得到收拢动画；否则拖动时还要带着
                                    // mergeMs 的缓动拖尾（手指已到下一行，图标还在半路）
                                    if (moved && !group.mergeDone) group.mergeDone = true
                                    group.update(pos, reg)
                                } else {
                                    if (drag.key == null) drag.begin(target, currentPageId(), start, reg)
                                    drag.update(pos, reg)
                                }
                                // 边缘热区判定：用相对根容器的横坐标，拖到左右两侧停一下即自动翻页
                                val rw = reg.rootSize.width.toFloat()
                                val nd = when {
                                    rw <= 0f -> 0
                                    c.position.x <= edgePx -> -1
                                    c.position.x >= rw - edgePx -> 1
                                    else -> 0
                                }
                                if (nd != edgeDir.intValue) {
                                    edgeDir.intValue = nd
                                    edgeSince.longValue = System.currentTimeMillis()
                                }
                                c.consume()
                            }
                        }
                        if (dragging || groupDragging) {
                            if (dragging) {
                                commitDrop()
                                // 回弹阶段要等动画跑完才解除：提前 end() 会让悬浮层在半路消失，
                                // 图标直接跳到落位（真机上看不到回弹）
                                if (!drag.returning) drag.end()
                            }
                            if (groupDragging) {
                                commitGroupDrop()
                                if (!group.returning) group.end()
                            }
                        } else if (selectEntry != null) {
                            // 空心圆 = 选择 / 取消选择；删除只在胶囊的删除按钮上执行（一次 commit）
                            group.toggle(selectEntry.key)
                        } else if (menuPick && !moved && hit != null) {
                            // 菜单在按满时长那一刻已经弹出；这里只兜底（例如计时器被系统延迟）
                            if (menuEntry == null) {
                                menuEntry = hit
                                menuAnchor = start
                            }
                        } else if (held && !moved && hit == null) {
                            markAddAt(start)
                        } else if (!held) {
                            // 只有「按下未移动直接抬手」才触发点击；滑动的抬手不补发 click。
                            // 长按（held）已弹菜单 / 按键绑定 / 进入编辑态，抬手不再补发 tap。
                            // （编辑模式下单击图标无反应，删除只走右上角 ×）
                            val tap = tapIntent(hit, moved, badge, editing)
                            if (tap != null) {
                                val upKey = reg.keyAt(lastUp)
                                if (upKey != null && upKey.first.key == tap.key) {
                                    // 电视离线（在线传感器离线）时按键无效：不调用服务，避免 502 报错
                                    if (resolveRemoteOnline(tap.item, entities).online != false) {
                                        execRemoteKey(remoteKeyOf(tap.item, upKey.second))
                                    }
                                } else openEntry(tap)
                            }
                        }
                    }
                }
            },
    ) {
        // 桌面内容整层被模糊；抽屉卸载后立刻不挂 blur，避免常态每帧开销
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 编辑态：整张桌面（网格 + 页点 + dock）作为一块，围绕中心等比缩放让出
                // 顶部操作条与底部预览条的位置。这里不再改 padding —— 改 padding 会让网格
                // 重新排版（格高变矮、卡片被压扁），看起来就成了「只缩小图标、间距没缩」。
                .onSizeChanged { boardH = it.height.toFloat() }
                .graphicsLayer {
                    scaleX = boardScale
                    scaleY = boardScale
                    transformOrigin = TransformOrigin.Center
                    translationY = boardDY
                }
                // 长按菜单 / 抽屉打开时整层磨玻璃：菜单是浮在模糊桌面上的独立卡片
                .then(
                    when {
                        menuEntry != null -> Modifier.blur(m.blurMax)
                        drawerKey != null -> Modifier.blur(blurRadius)
                        else -> Modifier
                    },
                ),
        ) {
            // 首次布局加载完成前显示整屏加载圈，避免「0 桌面项目 + 仪表盘是空的」闪现
            if (launcher.layout == null && launcher.loading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                return@Column
            }
            // 顶部固定时间卡已移除：时钟改为预设小组件（preset:clock），可像其它元素一样自由添加/排布

            if (pages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(editing) {
                            detectTapGestures(onLongPress = {
                                editing = true
                                pendingIndex = 0
                                pendingSlot = 0
                                showAdd = true
                            })
                        },
                ) {
                    EmptyState(
                        title = if (launcher.loading) "正在读取仪表盘"
                        else (connErr ?: "仪表盘是空的"),
                        hint = if (connErr != null)
                            "请检查网络连接，或确认服务已启动；可点击下方「点击重试」"
                        else "长按空白处添加设备，或把已有卡片放到桌面",
                        actionLabel = if (connErr == null && editing) "添加内容" else null,
                        onAction = { openAdd(0) },
                        modifier = Modifier.fillMaxSize(),
                        // 仪表盘空态不渲染占位圆块
                        showGlyph = false,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .zIndex(if (drag.key != null) 2f else 0f),
                ) {
                    HorizontalPager(
                        state = pagerState,
                        // 拖拽期间锁页：让位预览只在当前页计算，翻页会让落点与预览不一致
                        // 整组聚合期间锁页：落点是底部页预览条，翻页会让落点与预览不一致
                        // 拖拽中禁用滑动，避免 pager 和自定义拖拽同时跟手（整盘被横向拖走）；
                        // 编辑态同样允许左右横滑翻页，只在卡片被拖动 / 整组聚合时才锁页
                        userScrollEnabled = drag.key == null && !group.merged,
                        // 预保留相邻一页：横滑起步时相邻页已完成组合，减少首帧卡顿
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize(),
                    ) { pageIndex ->
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val page = pages[pageIndex.coerceIn(0, pages.lastIndex)]
                            val isCurrent = pageIndex == pagerState.currentPage
                            val rawBase = remember(page.items, dockKeys, widgetSizes) {
                                page.items
                                    .filterNot { itemKey(it) in dockKeys }
                                    .map(::sized)
                            }
                            // 横屏 / 平板：按窗口档位换一套行列（只影响当前窗口的排布，不动存储）。
                            // 列数的目标是让「每格物理宽度」和竖屏接近，卡片与图标因此不会被横向拉伸：
                            //   · 手机横屏（600–839dp）→ 8 列，每格约 100dp（竖屏 4 列约 97dp）
                            //   · 平板横屏（≥840dp）→ 6 列，每格约 210dp（平板竖屏 4 列约 200dp）
                            // 行数按「可用高度 / 每行 128dp」估，再用「列×行 ≥ 页容量」兜底。
                            // 横屏还需要按整屏重排并保证所有内容都在可见行内，避免旧 4 列槽位把内容挤到左边，
                            // 或超出可见行后压在页点和 dock 上。
                            val win = LocalWindowLayout.current
                            val effColumns = remember(win.width, win.height, m.columns) {
                                if (!win.isLandscape) {
                                    m.columns
                                } else {
                                    val target = if (win.form == WindowForm.Expanded) 6 else 8
                                    target.coerceIn(m.columns, 8)
                                }
                            }
                            // 横屏主屏可见行数：按高度估算（手机横屏 3 行、平板横屏更多），
// 保证格高足够大；超出的 2×2 卡片/图标放进页内纵向滚动，不再压小整页格子。
                            val viewRows = remember(win.width, win.height, m.ROWS_PER_PAGE) {
                                if (!win.isLandscape) {
                                    m.ROWS_PER_PAGE
                                } else {
                                    ((win.height.value - 104f) / 92f).toInt().coerceIn(3, m.ROWS_PER_PAGE)
                                }
                            }
                            val baseItems = remember(rawBase, win.isLandscape, effColumns, viewRows) {
                                if (win.isLandscape) landscapePacked(rawBase, effColumns, viewRows) else rawBase
                            }
                            // 内容实际需要的行数：超过可见行数时纵向滚动，保证卡片保持可读尺寸
                            val effRows = remember(baseItems, viewRows, win.isLandscape) {
                                if (!win.isLandscape) {
                                    viewRows
                                } else {
                                    val needed = baseItems.maxOfOrNull { it.slot / 64 + it.h } ?: viewRows
                                    maxOf(viewRows, needed).coerceAtMost(8)
                                }
                            }
                            // 当前页有元素被抬起时走预览序：被拖元素钉在实时落点，其余元素让位。
                            // 回弹阶段不走预览序 —— 落点已被拒绝，任何让位都会让现有图标多走一步
                            val previewItems = if (isCurrent && drag.key != null && !drag.returning && drag.fromDock && drag.item != null) {
                                val extra = sized(drag.item!!)
                                if (baseItems.any { itemKey(it) == itemKey(extra) }) baseItems else baseItems + extra
                            } else {
                                baseItems
                            }
                            // 过渡期间逐帧重组时不再逐帧重算排布：输入不变直接复用（根因之一）
                            val cells = remember(previewItems, isCurrent, drag.key, drag.liveSlot, drag.originSlot, effColumns, effRows) {
                                if (isCurrent && drag.key != null && !drag.returning) {
                                    liveGridCells(previewItems, drag.key, drag.liveSlot, drag.originSlot, effColumns, effRows)
                                } else {
                                    placeCells(previewItems, effColumns, effRows)
                                }
                            }
                            // 格子高度按可见行数计算（不随内容总行数压缩）；内容多出的行通过纵向滚动查看
                            val rows = effRows
                            val availH = (maxHeight - m.edge * 2 - m.gapV * (viewRows - 1)).coerceAtLeast(0.dp)
                            // 格高只由可用高度决定，编辑态不再二次压缩：编辑态的空间让位由外层
                            // 整盘缩放承担，内部排版与常态完全一致（间距因此也等比缩放）。
                            val cellHdp = if (availH > 0.dp) availH / viewRows else m.cellHeight
                            val gapHpx = with(d) { m.gapH.toPx() }
                            val gapVpx = with(d) { m.gapV.toPx() }
                            val edgePx = with(d) { m.edge.toPx() }
                            val cellHpx = with(d) { cellHdp.toPx() }
                            val cellWpx = gridCellWidth(with(d) { maxWidth.toPx() }, effColumns, gapHpx, edgePx)
                            // 图标块尺寸同时受格高约束：横屏格高被压到 70dp 上下时，
                            // 只按格宽取 tile 会让图标 + 两行文字整体溢出格子（标签被裁、卡内容被压扁）
                            val tilePx = min(min(with(d) { m.tile.toPx() }, cellWpx), cellHpx * 0.62f)
                            // label 两行行高按字号 ×1.2 计（与 LauncherIcon 实际排版同一口径）
                            val labelGapPx = with(d) { m.labelGap.toPx() }
                            val labelLinePx = with(d) { m.labelSize.sp.toPx() } * 1.2f
                            val stateLinePx = with(d) { m.stateSize.sp.toPx() } * 1.2f
                            if (isCurrent) {
                                reg.landscape = win.isLandscape
                                reg.rows = rows
                                reg.labelH = labelGapPx + labelLinePx + stateLinePx
                                reg.columns = effColumns
                                reg.cellW = cellWpx
                                reg.cellH = cellHpx
                                reg.gapH = gapHpx
                                reg.gapV = gapVpx
                                // 整盘缩放时屏幕坐标被同比例压缩，命中判定要按这个系数换算回布局 px
                                reg.editScale = if (boardScale > 0.01f) boardScale else 1f
                                // reg.tile 存「未受格高压缩的图标块尺寸」：dock 与拖拽浮层都读它，
                                // 横屏下网格里的图标会按格高略缩，但 dock 应保持主题设定的大小
                                reg.tile = with(d) { m.tile.toPx() }
                                reg.badgeR = with(d) { m.badgeHitR.toPx() }
                                reg.badgeHalf = with(d) { (m.badgeSize / 2).toPx() }
                                reg.dockBandUp = with(d) { m.dockBandUp.toPx() }
                            }

                            // 本页是否已占满一屏：按真实打包结果判断 —— 有元素落到续行（超出主行数）
                            // 或占用格数达到容量即视为满，新增图标自动开新页（小米口径）。
                            val capacity = m.PAGE_CAPACITY
                            LaunchedEffect(baseItems, capacity, effColumns, effRows) {
                                val packed = placeCells(baseItems, effColumns, effRows)
                                val overflow = packed.any { it.row >= effRows }
                                val used = baseItems.sumOf { it.w * it.h }
                                val full = overflow || used >= capacity
                                if (pageFull[page.id] != full) pageFull[page.id] = full
                            }

                            val entries = cells.mapIndexed { i, cell ->
                                val key = itemKey(cell.item)
                                val multi = cell.item.kind == "widget" || cell.item.kind == "preset"
                                val boxW = if (multi) cellWpx * cell.item.w + gapHpx * (cell.item.w - 1) else cellWpx
                                val boxH = if (multi) cellHpx * cell.item.h else cellHpx
                                // 卡片内容基准高：取「预设基准格高」和「当前格高」的较大者。横屏整屏更矮、
// 行数被拉多时格高会变小，卡内按基准尺寸排版再整体 GPU 等比缩放进当前框，避免挤扁裁切。
                                // 编辑态不再额外抬基准（空间让位由整盘缩放承担），k 只反映格高本身。
                                val baseCellHpx = with(d) { m.cellHeight.toPx() }
                                // 横屏格高被压缩时，卡片仍按竖屏基准尺寸测量，再等比缩放进当前格子；
                                // 槽位容器必须与格子同高，避免未缩放的设计高度压到下一行。
                                val tightLandscape = win.isLandscape && cellHpx < baseCellHpx
                                val cellHNormal = if (tightLandscape) baseCellHpx else maxOf(cellHpx, baseCellHpx)
                                val editK = if (multi) {
                                    if (tightLandscape) (cellHpx / cellHNormal).coerceIn(0.35f, 1f)
                                    else (cellHpx / cellHNormal).coerceIn(0.6f, 1f)
                                } else 1f
                                val rawBlockW = if (multi) boxW else tilePx
                                val rawBlockH = if (multi) cellHNormal * cell.item.h else tilePx
                                // 宽卡占位框用原始高以放开内部测量约束；横屏紧凑模式槽位高度收回到格子高度
                                val entryH = if (multi && !tightLandscape) rawBlockH else boxH
                                val pos = gridCellPos(cell.row, cell.col, cellWpx, cellHpx, gapHpx, gapVpx)
                                SlotEntry(
                                    key = key,
                                    item = cell.item,
                                    x = pos.x,
                                    y = pos.y,
                                    w = boxW,
                                    h = entryH,
                                    blockW = rawBlockW,
                                    blockH = rawBlockH,
                                    editK = editK,
                                    index = i,
                                    slot = cell.row * 64 + cell.col,
                                    // 单图标拖拽：原槽位留落点轮廓；整组：原槽位什么都不画
                                    //（本体由根层整组接管，原位置不留白色占位框）
                                    ghost = isCurrent && key == drag.key,
                                    hidden = isCurrent && group.hiddenFor(key),
                                )
                            }
                            // 编辑态让位改由整层缩放承担，内部槽位与常态完全一致：渲染与命中始终用同一份 entries
                            if (isCurrent) reg.gridEntries = entries

                            val gridBox = @Composable {
                                Box(
                                    modifier = if (effRows > viewRows) {
                                        Modifier
                                            .fillMaxWidth()
                                            .height(
                                                m.edge * 2 + cellHdp * effRows + m.gapV * (effRows - 1),
                                            )
                                            .padding(m.edge)
                                            .clipToBounds()
                                            .onGloballyPositioned { coords ->
                                                if (isCurrent) reg.gridOrigin = coords.positionInRoot()
                                            }
                                    } else {
                                        Modifier
                                            .padding(m.edge)
                                            .fillMaxSize()
                                            // 极端脏数据 / 负载过高时也不让网格条目画到页点或 dock 上
                                            .clipToBounds()
                                            .onGloballyPositioned { coords ->
                                                if (isCurrent) reg.gridOrigin = coords.positionInRoot()
                                            }
                                    },
                                ) {
                                    entries.forEach { e ->
                                        AnimatedSlot(e, entities, if (itemNeedsLiveNow(e.item)) clockNow else 0L, canvas, cardLookup, editing, e.key in group.selected, transitioning, onRemoteKey = ::execRemoteKey, onRegisterRect = { _, keyId, rect -> reg.setKeyRect(e.key, keyId, rect) })
                                    }
                                }
                            }
                            if (effRows > viewRows) {
                                val scrollState = rememberScrollState()
                                Box(
                                    modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
                                ) { gridBox() }
                            } else {
                                gridBox()
                            }
                        }
                    }
                }
            }

            // 连接异常统一错误占位：红色警示 + 问题说明 + 可执行操作（弹窗只在首次失败）
            if (connErr != null || launcher.offline || cardLayout.offline) {
                val shape = RoundedCornerShape(t.radiusCard)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = t.space3, end = t.space3, bottom = t.space1)
                        .clip(shape)
                        .background(p.err.copy(alpha = 0.08f), shape)
                        .border(1.dp, p.err.copy(alpha = 0.40f), shape)
                        .padding(horizontal = t.space2, vertical = t.space1),
                    verticalArrangement = Arrangement.spacedBy(t.space0),
                ) {
                    Text(
                        text = connErr ?: "无法连接到服务器",
                        style = t.fontXS.copy(color = p.err, fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = if (launcher.pendingSync || cardLayout.pendingSync)
                            "当前离线：改动已保存在本机，联网后自动上传"
                        else "请检查网络连接，或确认服务已启动",
                        style = t.fontXS.copy(color = p.textLow),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = t.space0),
                        horizontalArrangement = Arrangement.spacedBy(t.space2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PillButton(text = "点击重试", onClick = { retryNow() })
                        Text(
                            text = if (launcher.pendingSync || cardLayout.pendingSync)
                                "点击可立即重试同步"
                            else "可继续整理，改动自动保存",
                            style = t.fontXS.copy(color = p.textLow),
                        )
                    }
                }
            }

            // 页指示点（Xiaomi 桌面分页）
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = t.space1),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pages.forEachIndexed { i, _ ->
                    val active = pagerState.currentPage == i
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .width(m.pageDot)
                            .height(m.pageDot)
                            .clip(RoundedCornerShape(m.pageDot / 2))
                            .background(if (active) p.accentInk else p.hairlineHi),
                    )
                }
            }

            // 底部固定 dock 行：与网格同一套槽位、同一个图标组件（同一尺寸、同一份样式）
            val dockNow = launcher.dockItems
            val dockOrder = if (drag.key != null) liveDockOrder(dockNow, drag.key, drag.liveIndex, drag.item) else dockNow
            DockBar(dockOrder, reg, entities, clockNow, canvas, cardLookup, editing,
                // dock 在整盘缩放层内，与网格同比例缩小；不再单独做纵向让位
                0f,
                transitioning, drag.key, group, onRemoteKey = ::execRemoteKey)
        }

        // 根层拖拽悬浮层：跟手时位置 = 指针 + 抓取偏移（完全跟手）；
        // 落点被拒绝时（dock 已满）用 ease-out 从松手位置走回拖拽前的原位
        if (drag.key != null && drag.item != null) {
            val overlay = drag.overlayEntry(reg)
            val target = if (drag.returning) {
                drag.originBlockRoot - reg.rootOrigin
            } else {
                // 跟手阶段直接用浮层自己的左上角（已按 editScale 缩过）。用未缩放的
                // blockTopLeft() 会让浮层比落点框偏左上 (1-k)·w/2，松手时看着「跳一下」。
                Offset(overlay.x, overlay.y)
            }
            val spec = if (drag.returning) snapSpec else followSpec
            val ax by animateFloatAsState(target.x, spec, label = "snapX")
            val ay by animateFloatAsState(target.y, spec, label = "snapY")
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(10f),
                contentAlignment = Alignment.TopStart,
            ) {
                // 跟手阶段 spec 是 snap（不过动画）；回弹阶段才用 ease-out，起点就是松手位置
                LauncherIcon(
                    entry = overlay,
                    entities = entities,
                    now = if (itemNeedsLiveNow(overlay.item)) clockNow else 0L,
                    canvas = canvas,
                    cardOf = cardLookup,
                    editing = editing,
                    wobbleDeg = 0f,
                    translate = Offset(ax, ay),
                    lift = true,
                    liftScale = liftScale,
                )
            }
        }

        // 聚合态整组：画在根层最上层，可以跨过 dock 与页预览条，不与任何槽位手势打架
        if (group.merged) {
            GroupStack(group, reg, entities, clockNow, canvas, cardLookup, mergeSpec)
        }

        // 编辑态悬浮胶囊（小米口径）：完成常驻在上部，选中后左侧弹出删除；
        // 下部留出的空间是页预览条，也就是整组拖拽的唯一落点
        if (editing) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = t.space3, vertical = t.space1),
                horizontalArrangement = Arrangement.spacedBy(t.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (group.selected.isNotEmpty()) {
                    val shape = RoundedCornerShape(t.radiusPill)
                    Box(
                        modifier = Modifier
                            .heightIn(min = t.minTouch)
                            .clip(shape)
                            .background(p.err.copy(alpha = 0.12f), shape)
                            .border(t.strokeWidth, p.err, shape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    val keys = group.selected.toList()
                                    scope.launch {
                                        report(launcher.removeItems(keys))
                                        group.clearSelection()
                                    }
                                },
                            )
                            .padding(horizontal = t.space2),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "删除 ${group.selected.size}",
                            style = t.fontSM.copy(fontWeight = FontWeight.SemiBold),
                            color = p.err,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = t.minTouch)
                        .clip(RoundedCornerShape(t.radiusPill))
                        .background(p.accent, RoundedCornerShape(t.radiusPill))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { editing = false; resetPending(); group.clearSelection() },
                        )
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("完成", style = t.fontSM.copy(fontWeight = FontWeight.SemiBold), color = p.onAccent)
                }
                // 添加入口保留在胶囊右端（编辑态唯一的添加入口，空态与长按空白格仍走原路径）
                Box(
                    modifier = Modifier
                        .size(t.minTouch)
                        .clip(CircleShape)
                        .background(p.accentPale, CircleShape)
                        .border(t.strokeWidth, p.accent, CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { openAdd(0) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", style = t.fontSM.copy(fontSize = 24.sp, fontWeight = FontWeight.Medium), color = p.accentInk)
                }
            }

            // 下部留出的空间：所有页的缩小预览图（按当前预设的列/行等比缩小，与真实排布同构），
            // 把整组拖到某个预览图上松手 = 批量放到那一页
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = t.space3, vertical = t.space1)
                    .horizontalScroll(rememberScrollState()),
                // 内容不满一屏时居中（页数少时不会缩在左侧），超出后可横向滚动
                horizontalArrangement = Arrangement.spacedBy(t.space1, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 缩略图与当前窗口同源：横屏是 8×4，缩略点阵也按 8 列 4 行画，比例与屏幕一致
                val pCols = if (reg.columns > 0) reg.columns else m.columns
                val pRows = if (reg.rows > 0) reg.rows else m.ROWS_PER_PAGE
                val previewW = m.thumbCell * pCols + m.thumbGap * (pCols - 1)
                val previewH = m.thumbCell * pRows + m.thumbGap * (pRows - 1)
                // 单张拖拽的悬停页：手指压在缩略图上就算（图标中心会因抓取偏移偏出缩略图）
                val hoverPage = if (drag.key == null) ""
                else reg.previewPageAt(drag.pointer).ifBlank { reg.previewPageAt(drag.center) }
                pages.forEach { page ->
                    val target = group.targetPage == page.id || hoverPage == page.id
                    val current = pagerState.currentPage == pages.indexOf(page)
                    val shape = RoundedCornerShape(t.radiusCard)
                    Box {
                        Column(
                            modifier = Modifier
                                .clip(shape)
                                .background(if (target) p.accentPale else Color.Transparent, shape)
                                .border(t.strokeWidth, if (target) p.accent else if (current) p.accentInk else p.hairlineHi, shape)
                                .padding(3.dp)
                                .onGloballyPositioned { coords ->
                                    reg.registerPreview(page.id, coords.positionInRoot(), coords.size.width, coords.size.height)
                                },
                        ) {
                            val rawCells = page.items.filterNot { itemKey(it) in dockKeys }.map(::sized)
                            val viewCells = if (reg.landscape) landscapePacked(rawCells, pCols, pRows) else rawCells
                            val cells = placeCells(viewCells, pCols, pRows)
                            for (r in 0 until pRows) {
                                Row(horizontalArrangement = Arrangement.spacedBy(m.thumbGap)) {
                                    for (c in 0 until pCols) {
                                        val filled = cells.any { it.row == r && it.col == c }
                                        Box(
                                            modifier = Modifier
                                                .size(m.thumbCell)
                                                .clip(CircleShape)
                                                .background(if (filled) p.accentInk else p.hairlineHi, CircleShape),
                                        )
                                    }
                                }
                            }
                        }
                        // 页删除徽标：仅多页时出现；非空页提示先移走元素，空页走二次确认
                        if (pages.size > 1) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(p.err, CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        if (page.items.isNotEmpty()) {
                                            report("请先移走本页的图标和卡片", "无法删除")
                                        } else {
                                            confirmDeletePage = page.id
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "×",
                                    style = t.fontXS.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // 新增一页：与页缩略图同尺寸的「+」占位，点击追加空白页并跳转过去
                val addShape = RoundedCornerShape(t.radiusCard)
                Box(
                    modifier = Modifier
                        .size(previewW, previewH)
                        .clip(addShape)
                        .background(p.accentPale, addShape)
                        .border(t.strokeWidth, p.accent, addShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            scope.launch {
                                val newId = launcher.addPage()
                                if (newId != null) {
                                    val idx = launcher.layout?.pages?.indexOfFirst { it.id == newId } ?: 0
                                    pagerState.scrollToPage(
                                        idx.coerceIn(0, (launcher.layout?.pages?.size ?: 1) - 1),
                                    )
                                }
                            }
                        }
                        .padding(3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", style = t.fontLG.copy(fontWeight = FontWeight.SemiBold), color = p.accentInk)
                }
            }
        }

        // 小米式图标组展开面板：盖在桌面之上，组内图标可点按控制，编辑态可移出
        val fKey = openFolderKey
        val fItem = openFolderItem
        if (fKey != null && fItem != null) {
            FolderPanel(
                folder = fItem,
                entities = entities,
                now = clockNow,
                canvas = canvas,
                cardOf = cardLookup,
                editing = folderEditing,
                onToggleEdit = { folderEditing = !folderEditing },
                onRename = { folderRenameOpen = true },
                onAdd = { folderAddTarget = fKey },
                onRemoveChild = { childKey ->
                    scope.launch {
                        report(launcher.removeFolderChild(fKey, childKey), "移出失败")
                    }
                },
                onTapChild = { child -> openFolderChild(fKey, child) },
                onDismiss = {
                    openFolderKey = null
                    folderEditing = false
                    folderRenameOpen = false
                    folderAddTarget = null
                },
            )
        }
        if (folderRenameOpen && fKey != null && fItem != null) {
            ItemRenameDialog(
                current = fItem.name,
                hint = "图标组",
                onDismiss = { folderRenameOpen = false },
                onConfirm = { value ->
                    folderRenameOpen = false
                    scope.launch { report(launcher.renameFolder(fKey, value), "重命名失败") }
                },
            )
        }

        // 长按图标 →「移入图标组」目标选择
        val folderPicker = folderPickerTarget
        if (folderPicker != null) {
            val folderList = remember(launcher.layout) {
                launcher.layout?.pages.orEmpty().flatMap { page ->
                    page.items.filter { it.kind == "folder" }
                }
            }
            FolderPickerSheet(
                sourceLabel = iconLabel(
                    folderPicker.item,
                    entities[itemEntityId(folderPicker.item)],
                    folderPicker.key,
                ),
                folders = folderList,
                entities = entities,
                now = clockNow,
                canvas = canvas,
                cardOf = cardLookup,
                onNew = {
                    val src = folderPicker
                    folderPickerTarget = null
                    val uid = "f" + System.currentTimeMillis().toString(36) +
                        kotlin.random.Random.nextInt(1000, 9999).toString(36)
                    scope.launch {
                        val err = launcher.createFolderFromItem(currentPageId(), src.key, uid)
                        if (err != null) {
                            report(err, "创建图标组失败")
                            return@launch
                        }
                        delay(160)
                        openFolderKey = "folder:$uid"
                        folderEditing = false
                    }
                },
                onPick = { targetFolderKey ->
                    folderPickerTarget = null
                    scope.launch {
                        report(launcher.moveItemsToFolder(targetFolderKey, listOf(folderPicker.key)), "移入失败")
                    }
                },
                onDismiss = { folderPickerTarget = null },
            )
        }

        // 图标组内「＋」添加设备/应用（只允许 1×1 图标与功能入口）
        val fAddKey = folderAddTarget
        val fAddFolder = if (fAddKey != null && fAddKey == openFolderKey) openFolderItem else null
        if (fAddKey != null && fAddFolder != null) {
            AddSheet(
                entities = entities,
                existingItems = fAddFolder.children,
                target = "添加到「${fAddFolder.name.ifBlank { "图标组" }}」",
                initialTab = 0,
                themeId = theme.themeId,
                title = "添加到「${fAddFolder.name.ifBlank { "图标组" }}」",
                allowWidgets = false,
                onAdd = { item ->
                    scope.launch {
                        report(launcher.addItemsToFolder(fAddKey, listOf(item)), "添加失败")
                    }
                },
                onDismiss = { folderAddTarget = null },
            )
        }

        // 二级抽屉：从图标位置弹出，画在磨玻璃层之上（面板本体不被模糊，遮罩覆盖全屏）
        val key = drawerKey
        if (key != null) {
            val entity = entities[key.removePrefix("icon:")]
            DeviceDrawer(
                entity = entity,
                info = if (entity != null) deviceInfo(entity, entities) else DeviceInfo(null, null, null, ""),
                actions = if (entity != null) actionsFor(entity.domain) else emptyList(),
                busy = actions.busyEntity == entity?.entityId,
                lastLatencyMs = actions.lastLatencyMs,
                // 抽屉锚点：槽位登记里的视觉块中心（根坐标）；组内成员用图标组位置兜底
                anchorPx = drawerAnchorPx ?: reg.anchorFor(key),
                areaPx = reg.rootSize,
                closing = drawerClosing,
                onAction = { svc, data ->
                    val id = entity?.entityId ?: return@DeviceDrawer
                    scope.launch {
                        actions.invoke(id, svc, data)?.let { report(it, "执行失败") }
                    }
                },
                onClose = { closeDrawer() },
                onClosed = {
                    drawerKey = null
                    drawerClosing = false
                    drawerAnchorPx = null
                },
            )
        }

        // number / input_number：数值调节面板（滑杆 + 步进加减）
        val numItem = numberControlItem
        if (numItem != null) {
            val numEid = numItem.entityId
            val numEntity = entities[numEid]
            NumberControlSheet(
                entityId = numEid,
                entity = numEntity,
                title = iconLabel(numItem, numEntity, itemKey(numItem)),
                busy = actions.busyEntity == numEid,
                onCommit = { value, rawState, data ->
                    scope.launch {
                        report(
                            actions.setNumberValue(numEid, rawState, data),
                            "调节失败",
                        )
                    }
                },
                onViewHistory = {
                    numberControlItem = null
                    chartEntityId = numEid
                },
                onDismiss = { numberControlItem = null },
            )
        }

        if (showAdd) {
            fun commitItem(item: LauncherItem) {
                val curId = pages.getOrNull(pagerState.currentPage)?.id.orEmpty()
                val index = pendingIndex
                val slot = pendingSlot
                scope.launch {
                    val cols = if (reg.columns > 0) reg.columns else m.columns
                    val rowsNow = if (reg.rows > 0) reg.rows else m.ROWS_PER_PAGE
                    // 落位一律现算：长按空白给的槽位可能已被别的东西占了，
                    // 而「当前页满」也不能只看上一次布局的快照 —— 否则会写进一个非法槽位（表现是卡片叠在一起或凭空消失）
                    fun landOn(pageId: String, anchor: Int): Int {
                        val rawExisting = launcher.layout?.pages?.firstOrNull { it.id == pageId }
                            ?.items.orEmpty()
                            .filterNot { itemKey(it) == itemKey(item) }
                            .map(::sized)
                        val existing = if (reg.landscape) reg.viewportItems(rawExisting) else rawExisting
                        return groupSlots(existing, listOf(sized(item)), anchor, cols, rowsNow)[itemKey(item)] ?: -1
                    }

                    var targetPage = curId
                    var land = if (curId.isBlank()) -1 else landOn(curId, slot)
                    if (land < 0) {
                        // 当前页放不下：顺延到后面第一个放得下的页，不挤动已有卡片
                        val order = launcher.layout?.pages.orEmpty()
                        val from = order.indexOfFirst { it.id == curId }.coerceAtLeast(-1) + 1
                        for (i in from until order.size) {
                            val s = landOn(order[i].id, -1)
                            if (s >= 0) {
                                targetPage = order[i].id
                                land = s
                                break
                            }
                        }
                    }
                    if (land < 0) {
                        // 所有页都满了才新开一页，新卡落在首格
                        val newId = launcher.addPage()
                        if (newId != null) {
                            targetPage = newId
                            land = 0
                        }
                    }
                    if (land < 0) {
                        report("桌面已经没有空位了")
                        return@launch
                    }
                    val err = launcher.addItem(targetPage, item.copy(slot = land), index)
                    if (err != null) {
                        report(err)
                        return@launch
                    }
                    resetPending()
                    val targetIndex = launcher.layout?.pages?.indexOfFirst { it.id == targetPage } ?: 0
                    if (targetIndex >= 0 && targetIndex != pagerState.currentPage) {
                        pagerState.scrollToPage(
                            targetIndex.coerceIn(0, (launcher.layout?.pages?.size ?: 1) - 1),
                        )
                    }
                }
            }
            AddSheet(
                entities = entities,
                existingItems = pages.getOrNull(pagerState.currentPage)?.items.orEmpty(),
                target = if (pendingSlot >= 0) "放到你长按的空白位置" else "追加到当前页末尾",
                initialTab = addTab,
                themeId = theme.themeId,
                onAdd = { item -> commitItem(item) },
                onDismiss = {
                    showAdd = false
                    resetPending()
                },
            )
        }

        // 长按图标：动作菜单 + 二级弹窗（同包组件，全部原生 Compose，不依赖 Web）
        val menu = menuEntry
        if (menu != null) {
            val mKey = menu.key
            val mItem = menu.item
            val mEntity = entities[itemEntityId(mItem)]
            // 菜单里点开二级弹窗要等这一下抬手事件走完：Dialog 若在 UP 之前建出来，
            // 那个 UP 会被当成「点到弹窗外」直接 dismiss，表现为「点了没反应」
            fun openDialog(id: String) {
                if (itemDialog.isNotBlank()) return
                scope.launch {
                    delay(160)
                    if (itemDialog.isBlank()) itemDialog = id
                }
            }
            LauncherItemMenu(
                item = mItem,
                anchor = menuAnchor,
                inDock = menu.zone != SlotZone.GRID,
                onDismiss = { menuEntry = null },
                onRename = { openDialog("rename") },
                onChangeIcon = { openDialog("icon") },
                onInfo = { openDialog("info") },
                onMoveToDesktop = {
                    val at = launcher.dockItems.indexOfFirst { itemKey(it) == mKey }
                    if (at >= 0) {
                        scope.launch { report(launcher.moveItemFromDock(currentPageId(), at), "移到桌面失败") }
                    }
                    menuEntry = null
                },
                onRebind = if (menu.zone == SlotZone.GRID && mItem.kind != "folder" && rebindableItem(mItem)) {
                    {
                        menuEntry = null
                        rebindTarget = menu
                    }
                } else null,
                onOpenFolder = if (mItem.kind == "folder") {
                    {
                        val folderKey = mKey
                        menuEntry = null
                        scope.launch {
                            delay(160)
                            folderEditing = false
                            openFolderKey = folderKey
                        }
                    }
                } else null,
                onMoveToFolder = if (isFoldableItem(mItem)) {
                    {
                        val src = menu
                        menuEntry = null
                        scope.launch {
                            delay(160)
                            folderPickerTarget = src
                        }
                    }
                } else null,
                onRemoteConfig = if (mItem.kind == "preset" && presetEntry(mItem.presetId)?.renderer in setOf("remote", "heater_remote")) {
                    {
                        menuEntry = null
                        // 与二级弹窗一致：等菜单 Dialog 销毁、抬手事件走完后再建面板，避免 UP 被当成点到遮罩误关
                        scope.launch {
                            delay(160)
                            remoteConfigTarget = menu
                        }
                    }
                } else null,
                onTapMode = if ((mEntity?.domain ?: DomainOf(mItem.entityId)) in CONTROL_DOMAINS) {
                    {
                        LauncherPrefs.setTapOpensDrawer(context, !LauncherPrefs.tapOpensDrawer(context))
                        menuEntry = null
                    }
                } else null,
                tapModeLabel = if (LauncherPrefs.tapOpensDrawer(context)) "单击：打开抽屉" else "单击：直接切换",
                deleteLabel = if (mItem.kind == "folder") "删除图标组" else "删除",
                onDelete = {
                    deleteTarget = menu
                    menuEntry = null
                    confirmDelete = true
                },
            )

            when (itemDialog) {
                "rename" -> ItemRenameDialog(
                    current = if (mItem.kind == "folder") mItem.name else ItemStyleStore.label(mKey),
                    hint = if (mItem.kind == "folder") "图标组" else defaultLabelOf(mItem, mEntity),
                    onDismiss = { itemDialog = "" },
                    onConfirm = { value ->
                        if (mItem.kind == "folder") {
                            val folderKey = mKey
                            itemDialog = ""
                            menuEntry = null
                            scope.launch { report(launcher.renameFolder(folderKey, value), "重命名失败") }
                        } else {
                            ItemStyleStore.rename(context, mKey, value)
                            itemDialog = ""
                            menuEntry = null
                        }
                    },
                )

                "icon" -> ItemIconDialog(
                    currentGlyph = ItemStyleStore.glyph(mKey),
                    hasImage = ItemStyleStore.image(mKey) != null,
                    onDismiss = { itemDialog = "" },
                    onPickGlyph = { glyph ->
                        ItemStyleStore.setGlyph(context, mKey, glyph)
                        itemDialog = ""
                        menuEntry = null
                    },
                    onPickImage = { uri ->
                        val ok = ItemStyleStore.setImage(context, mKey, uri)
                        if (!ok) scope.launch { snackbar.showSnackbar("读取图片失败，换一张试试") }
                        itemDialog = ""
                        menuEntry = null
                    },
                    onReset = {
                        ItemStyleStore.reset(context, mKey)
                        itemDialog = ""
                        menuEntry = null
                    },
                )

                "info" -> ItemInfoDialog(
                    title = iconLabel(mItem, mEntity, mKey),
                    rows = itemInfoRows(mItem, mEntity, menu, pagerState.currentPage),
                    onDismiss = { itemDialog = "" },
                )
            }
        }

        // 「更换绑定设备」：预设卡按同域过滤；实体图标 / 遗留卡片列出全部实体，写回 entityId
        val rebind = rebindTarget
        if (rebind != null) {
            val rebindEntry = presetEntry(rebind.item.presetId)
            RebindSheet(
                label = rebindEntry?.label ?: "设备",
                domains = rebindEntry?.domains ?: emptyList(),
                sampleItem = rebind.item,
                currentEntityId = rebind.item.entityId,
                entities = entities,
                onPick = { entityId ->
                    val key = rebind.key
                    val pageId = currentPageId()
                    rebindTarget = null
                    scope.launch {
                        report(launcher.rebindItem(pageId, key, entityId), "更换绑定失败")
                    }
                },
                onDismiss = { rebindTarget = null },
            )
        }

        // 遥控器按键列表：卡片级「配置遥控器按键」入口，点行进单键绑定
        val cfgEntry = remoteConfigTarget
        if (cfgEntry != null && bindTarget == null) {
            // 旧布局恢复时 remoteKeys 可能为空：按渲染器回退出厂默认键，避免配置列表空白
            val renderer = presetEntry(cfgEntry.item.presetId)?.renderer
            val fallbackKeys = when (renderer) {
                "heater_remote" -> defaultHeaterKeys()
                "remote" -> defaultRemoteKeys()
                else -> emptyList()
            }
            val cfgKeys = when (renderer) {
                "heater_remote" -> heaterKeysWithDefaults(cfgEntry.item.remoteKeys)
                else -> cfgEntry.item.remoteKeys.ifEmpty { fallbackKeys }
            }
            val cfgOnlineInfo = resolveRemoteOnline(cfgEntry.item.onlineSensor, cfgKeys, entities)
            val cfgAutoSensor = inferRemoteOnlineSensor(cfgKeys, entities)
            RemoteKeysSheet(
                keys = cfgKeys,
                entities = entities,
                onlineSensor = cfgEntry.item.onlineSensor,
                onlineInfo = cfgOnlineInfo,
                onPickOnlineSensor = if (presetEntry(cfgEntry.item.presetId)?.renderer == "remote") {
                    { onlinePickTarget = cfgEntry }
                } else null,
                onPick = { keyId ->
                    // 保留列表状态：进单键绑定页后，返回先回列表，而不是直接退回桌面
                    bindTarget = cfgEntry
                    bindKeyId = keyId
                },
                onDismiss = { remoteConfigTarget = null },
            )
        }

        // 在线传感器选择页（叠在按键列表之上）
        val onlinePick = onlinePickTarget
        if (onlinePick != null) {
            val fallbackKeys = when (presetEntry(onlinePick.item.presetId)?.renderer) {
                "heater_remote" -> defaultHeaterKeys()
                "remote" -> defaultRemoteKeys()
                else -> emptyList()
            }
            val pickKeys = onlinePick.item.remoteKeys.ifEmpty { fallbackKeys }
            RemoteOnlineSensorSheet(
                currentSensor = onlinePick.item.onlineSensor,
                autoResolved = inferRemoteOnlineSensor(pickKeys, entities),
                entities = entities,
                onPick = { picked ->
                    val pageId = currentPageId()
                    onlinePickTarget = null
                    remoteConfigTarget = remoteConfigTarget?.let { cfg ->
                        if (cfg.key == onlinePick.key) cfg.copy(item = cfg.item.copy(onlineSensor = picked)) else cfg
                    }
                    scope.launch { report(launcher.setOnlineSensor(pageId, onlinePick.key, picked), "保存在线传感器失败") }
                },
                onDismiss = { onlinePickTarget = null },
            )
        }

        // 遥控器单键绑定：长按卡内某一键弹出，保存后回写该键的实体
        val bindEntry = bindTarget
        val bindId = bindKeyId
        if (bindEntry != null && bindId != null) {
            val bindKey = remoteKeyOf(bindEntry.item, bindId)
            RemoteKeyBindSheet(
                key = bindKey,
                entities = entities,
                onSave = { saved ->
                    // 旧布局恢复时 remoteKeys 可能为空：先回退出厂默认键再合并本次保存，
                    // 避免只存下当前这一个键、其余按键绑定被清空
                    val renderer = presetEntry(bindEntry.item.presetId)?.renderer
                    val fallback = when (renderer) {
                        "heater_remote" -> defaultHeaterKeys()
                        "remote" -> defaultRemoteKeys()
                        else -> emptyList()
                    }
                    val pageId = currentPageId()
                    // 从最新布局取当前卡的已存键：配置列表/单键页持有的是打开时的快照，
                    // 若直接用快照做 base，连续绑定多个键时后一次会把前一次的绑定覆盖回旧值。
                    val latest = launcher.layout?.pages
                        ?.firstOrNull { it.id == pageId }
                        ?.items?.firstOrNull { itemKey(it) == bindEntry.key }
                    val latestKeys = latest?.remoteKeys ?: bindEntry.item.remoteKeys
                    val base = when (renderer) {
                        "heater_remote" -> heaterKeysWithDefaults(latestKeys)
                        else -> latestKeys.ifEmpty { fallback }
                    }
                    val merged = base.map { if (it.key == saved.key) saved else it }
                    val keys = if (merged.any { it.key == saved.key }) merged else merged + saved
                    bindTarget = null
                    bindKeyId = null
                    // 同步刷新列表快照：回到配置列表即时显示最新绑定，而不是陈旧的未绑定状态
                    remoteConfigTarget = remoteConfigTarget?.let { cfg ->
                        if (cfg.key == bindEntry.key) cfg.copy(item = cfg.item.copy(remoteKeys = keys)) else cfg
                    }
                    scope.launch { report(launcher.setRemoteKeys(pageId, bindEntry.key, keys), "保存按键失败") }
                },
                onDismiss = { bindTarget = null; bindKeyId = null },
            )
        }

        // 数值传感器历史折线图（原生 Canvas，无 WebView）
        val chartId = chartEntityId
        if (chartId != null) {
            val chartEntity = entities[chartId]
            if (chartEntity != null) {
                SensorChartSheet(entity = chartEntity, entityApi = entityApi, onDismiss = { chartEntityId = null })
            } else {
                chartEntityId = null
            }
        }

        // 折线图卡片详情：绑定实体则读取 HA 历史，否则展示模拟曲线
        val lcItem = lineChartTarget
        if (lcItem != null) {
            val lcEntity = lcItem.entityId.takeIf { it.isNotBlank() }?.let { entities[it] }
            LineChartDetailSheet(
                entity = lcEntity,
                entityApi = entityApi,
                onDismiss = { lineChartTarget = null },
            )
        }

        // 国家电网能源卡片详情：分时用电图表 + 历史趋势 + 该账户全部传感器读数
        val geItem = gridEnergyTarget
        if (geItem != null) {
            GridEnergyDetailSheet(
                anchorEntityId = geItem.entityId,
                entities = entities,
                entityApi = entityApi,
                onDismiss = { gridEnergyTarget = null },
            )
        }

        // 话费流量卡片详情：账单、流量分类、语音短信与全部套餐读数
        val tuItem = telecomTarget
        if (tuItem != null) {
            TelecomUsageDetailSheet(
                item = tuItem,
                entities = entities,
                onDismiss = { telecomTarget = null },
            )
        }

        // 长按菜单删除：二次确认后按所在分区删除（网格 / dock）
        if (confirmDelete) {
            val target = deleteTarget
            val tEntity = target?.let { entities[itemEntityId(it.item)] }
            val isFolderTarget = target?.item?.kind == "folder"
            GlassConfirm(
                title = if (isFolderTarget) "删除图标组" else "删除图标",
                text = if (isFolderTarget)
                    "确定删除「${target?.let { iconLabel(it.item, tEntity, it.key) } ?: ""}」？组内图标会回到桌面，不会丢失。"
                else
                    "确定删除「${target?.let { iconLabel(it.item, tEntity, it.key) } ?: ""}」？删除后可重新添加。",
                confirmText = "删除",
                dismissText = "取消",
                onConfirm = {
                    if (target != null) {
                        scope.launch {
                            when {
                                target.item.kind == "folder" ->
                                    report(launcher.dissolveFolder(target.key), "删除失败")
                                target.zone == SlotZone.GRID ->
                                    report(launcher.removeItem(currentPageId(), target.key), "删除失败")
                                else ->
                                    report(launcher.removeFromDock(target.index), "删除失败")
                            }
                        }
                    }
                    confirmDelete = false
                    deleteTarget = null
                },
                onDismiss = {
                    confirmDelete = false
                    deleteTarget = null
                },
            )
        }

        // 页删除二次确认：仅空页可删，删除后跳转到相邻页
        confirmDeletePage?.let { pid ->
            GlassConfirm(
                title = "删除页面",
                text = "确定删除这一页？页面为空，删除后不可恢复。",
                confirmText = "删除",
                dismissText = "取消",
                onConfirm = {
                    scope.launch {
                        val err = launcher.deletePage(pid)
                        report(err, "删除失败")
                        if (err == null) {
                            val remain = launcher.layout?.pages.orEmpty()
                            val at = remain.indexOfFirst { it.id == pid }
                            val fallback = remain.lastIndex.coerceAtLeast(0)
                            val targetIdx = (if (at >= 0) at else fallback).coerceIn(0, fallback)
                            pagerState.scrollToPage(targetIdx)
                        }
                    }
                    confirmDeletePage = null
                },
                onDismiss = { confirmDeletePage = null },
            )
        }
    }
}

/** 默认名称（忽略用户自定义）：重命名弹窗的占位提示、信息面板里对照「原名」用。 */
internal fun defaultLabelOf(item: LauncherItem, entity: DisplayEntity?): String {
    if (item.kind == "folder") return "图标组"
    APP_ENTRIES.firstOrNull { it.appId == item.appId }?.let { return it.label }
    if (entity != null) return displayName(entity)
    presetEntry(item.presetId)?.let { return it.label }
    return when (item.kind) {
        "widget" -> "自定义卡片"
        else -> "图标"
    }
}

/** 「查看信息」的行内容：类型、位置、实体/应用标识、状态、是否自定义过外观。 */
internal fun itemInfoRows(
    item: LauncherItem,
    entity: DisplayEntity?,
    entry: SlotEntry,
    pageIndex: Int,
): List<Pair<String, String>> {
    val kindText = when (item.kind) {
        "app" -> "功能入口"
        "widget" -> "自定义卡片"
        "preset" -> "预设小组件"
        "folder" -> "图标组"
        else -> "设备图标"
    }
    val position = when {
        entry.zone != SlotZone.GRID -> "底部常驻栏 · 第 ${entry.index + 1} 位"
        entry.slot >= 0 -> "第 ${pageIndex + 1} 页 · 第 ${entry.slot / 64 + 1} 行第 ${entry.slot % 64 + 1} 列"
        else -> "第 ${pageIndex + 1} 页"
    }
    val rows = mutableListOf<Pair<String, String>>()
    rows += "类型" to kindText
    rows += "位置" to position
    if (item.kind == "folder") {
        rows += "组内图标" to "${item.children.size} 个"
    }
    if (item.entityId.isNotBlank()) {
        rows += "实体" to item.entityId
        if (entity != null) {
            if (!entity.area.isNullOrBlank()) rows += "区域" to entity.area.orEmpty()
            if (!entity.floor.isNullOrBlank()) rows += "楼层" to entity.floor.orEmpty()
            if (entity.domain.isNotBlank()) rows += "域" to entity.domain
            rows += "状态" to stateText(entity)
        }
    }
    if (item.appId.isNotBlank()) rows += "功能" to item.appId
    if (item.cardId.isNotBlank()) rows += "卡片" to item.cardId
    if (item.presetId.isNotBlank()) rows += "预设" to item.presetId
    val style = ItemStyleStore.style(entry.key)
    if (style != null) {
        val changed = buildList {
            if (style.label.isNotBlank()) add("名称")
            if (style.glyph.isNotBlank()) add("内置字形")
            if (style.image.isNotBlank()) add("自定义图片")
        }
        if (changed.isNotEmpty()) rows += "自定义" to changed.joinToString(" · ")
    }
    return rows
}

