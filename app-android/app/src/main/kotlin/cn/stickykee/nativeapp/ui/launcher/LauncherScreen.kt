package cn.stickykee.nativeapp.ui.launcher

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.card.CardLayoutStore
import cn.stickykee.nativeapp.ui.card.CardView
import cn.stickykee.nativeapp.ui.card.cardCanvas
import cn.stickykee.nativeapp.ui.card.cardValues
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * 小米桌面式首页：时钟信息 + 4 列图标网格 + 左右滑动分页 + 抖动编辑模式。
 * 点图标开设备抽屉；长按进入整理，设备操作收在抽屉中。
 * 小组件复用卡片渲染器，点它进卡片编辑器 —— 与主页「所见即所编辑」一致。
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
    onEditCard: (String, String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val m = LauncherMetrics
    val scope = rememberCoroutineScope()

    val entities by store.states.collectAsState()
    val actions = remember(entityApi, store) { LauncherActions(entityApi, store) }
    val widgetSizes = remember(cardLayout.layout) {
        cardLayout.layout?.pages?.flatMap { it.cards }
            ?.associate { card ->
                val normalized = normalizeCard(card)
                card.id to (normalized.w to normalized.h)
            }
            .orEmpty()
    }

    val dark = theme.mode == "dark" || (theme.mode == "system" && isSystemInDarkTheme())
    val canvas = remember(p, dark) { cardCanvas(p, dark) }
    // 排版预设（4×6 / 4×7 / 5×9）：随 ThemeConfig.gridPreset 切换，网格尺寸/间距/容量全部自适应
    LaunchedEffect(theme.gridPreset) { LauncherMetrics.applyPreset(theme.gridPreset) }

    var editing by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    // 长按空白格时记录插入位置（-1 表示追加到队尾）
    var pendingIndex by remember { mutableStateOf(-1) }
    var pendingSlot by remember { mutableStateOf(-1) }
    // 添加弹层的初始分页：0 设备图标，1 小组件
    var addTab by remember { mutableStateOf(0) }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 图标格中心（相对舞台）：抽屉弹出定位与拖拽落点判定都依赖它
    val centers = remember { mutableStateMapOf<Pair<String, String>, Offset>() }
    val dragDelta = remember { mutableStateMapOf<Pair<String, String>, Offset>() }
    // 网格元素格子尺寸（根层拖拽悬浮渲染用：中心 + 尺寸可还原拖动物体的落位）
    val cellSize = remember { mutableStateMapOf<Pair<String, String>, IntSize>() }
    // 记录每页是否已占满一屏（内容超出可见行）；满页时新增自动转到下一页
    val pageFull = remember { mutableMapOf<String, Boolean>() }

    var drawerKey by remember { mutableStateOf<String?>(null) }
    var drawerPageId by remember { mutableStateOf("") }
    var drawerClosing by remember { mutableStateOf(false) }
    var stageOrigin by remember { mutableStateOf(Offset.Zero) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    // 整屏范围（遮罩覆盖整页，抽屉落点夹取用整屏尺寸）
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    // 底部固定 dock 行：根坐标（拖放判定）与每个已占槽的 x 中心（拖放插入位置）
    var dockTop by remember { mutableStateOf(0f) }
    var dockWidth by remember { mutableStateOf(0f) }
    var dockXs by remember { mutableStateOf<List<Float>>(emptyList()) }
    // dock 里已占用的元素 key 集合（网格渲染时跳过，避免双重绘制）
    val dockKeys = remember(launcher.layout?.dock) {
        launcher.layout?.dock
            ?.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }
            ?.map(::itemKey)?.toSet() ?: emptySet()
    }

    LaunchedEffect(launcher) {
        // 先读本地缓存（DataStore，极快）：命中则立刻渲染，避免「空」闪现
        launcher.loadFromCache()
        // 后台同步服务端：成功顺带刷新本地缓存；服务端变更另经 WS prefs 广播自动热刷
        launcher.reload()
    }

    LaunchedEffect(launcher.layout, launcher.loading, launcher.error, entities) {
        val layout = launcher.layout ?: return@LaunchedEffect
        if (!launcher.loading && launcher.error == null && layout.pages.all { it.items.isEmpty() }) {
            launcher.seedEmptyPage(defaultItems(entities))
        }
    }

    val pages = launcher.layout?.pages.orEmpty()
    val pagerState = rememberPagerState(pageCount = { pages.size })
    // 有网格元素正在拖动时，把网格整层抬到 dock 之上：拖进 dock 不被交接区遮挡（与 dock 拖出对称）
    val gridDragActive = dragDelta.values.any { it != Offset.Zero }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            clockNow = System.currentTimeMillis()
        }
    }

    val wobblePhase = if (editing) {
        rememberInfiniteTransition().animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(m.wobbleMs, easing = LinearEasing),
                RepeatMode.Restart,
            ),
        ).value
    } else 0f

    fun closeDrawer() {
        if (drawerKey != null) drawerClosing = true
    }

    // 磨玻璃半径：打开 20dp、关闭回到 0，沿用抽屉的 popMs / dismissMs 与同一条曲线
    val blurRadius by animateDpAsState(
        targetValue = if (drawerKey == null || drawerClosing) 0.dp else m.blurMax,
        animationSpec = tween(if (drawerClosing) m.dismissMs else m.popMs, easing = popEasing),
    )
    val editReserve by animateDpAsState(
        // 编辑态为悬浮操作条预留底部高度，避免遮住最后一行图标
        targetValue = if (editing) 72.dp else 0.dp,
        animationSpec = tween(220, easing = popEasing),
        label = "launcherEditReserve",
    )
    val editScale by animateFloatAsState(
        targetValue = if (editing) 0.94f else 1f,
        animationSpec = tween(220, easing = popEasing),
        label = "launcherEditScale",
    )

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
    }
    BackHandler(enabled = showAdd) {
        showAdd = false
        resetPending()
    }
    BackHandler(enabled = drawerKey != null) { closeDrawer() }

    fun report(err: String?) {
        if (err == null) return
        scope.launch { snackbar.showSnackbar("保存失败：$err") }
    }

    // 顶栏已移除：状态栏留白统一由外层 Scaffold 的 content padding 处理，
    // 这里不再叠加 statusBarsPadding，页面顶部与状态栏直接衔接
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> rootSize = coords.size },
    ) {
        // 桌面内容整层被模糊；抽屉卸载后立刻不挂 blur，避免常态每帧开销
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 编辑态为悬浮操作区预留空间，桌面同时轻微缩放，避免控制按钮盖住图标。
                .padding(bottom = editReserve)
                .graphicsLayer {
                    scaleX = editScale
                    scaleY = editScale
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .then(if (drawerKey != null) Modifier.blur(blurRadius) else Modifier),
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
                        else (launcher.error ?: cardLayout.error ?: "仪表盘是空的"),
                        hint = "长按空白处添加设备，或把已有卡片放到桌面",
                        actionLabel = if (editing) "添加内容" else null,
                        onAction = if (editing) { { openAdd(0) } } else null,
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
                        .zIndex(if (gridDragActive) 2f else 0f)
                        .onGloballyPositioned { coords ->
                            stageOrigin = coords.positionInRoot()
                            stageSize = coords.size
                        },
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { pageIndex ->
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val page = pages[pageIndex.coerceIn(0, pages.lastIndex)]
                            val layoutItems = remember(page.items, widgetSizes, dockKeys) {
                                page.items.filterNot { itemKey(it) in dockKeys }.map { item ->
                                    val size = if (item.kind == "widget") widgetSizes[item.cardId] else null
                                    if (size == null) item else item.copy(w = size.first, h = size.second)
                                }
                            }
                            val cells = placeCells(layoutItems, m.columns)
                            val contentRows = (maxRow(cells) + 1).coerceAtLeast(1)
                            // 整屏均匀分布（小米式）：行数取「预设行数」与「内容行数」的较大值，
                            // 行高 = 可用高度 ÷ 行数，自动铺满全屏、不留大块空白；屏越大间距越舒展
                            val rows = maxOf(contentRows, m.ROWS_PER_PAGE)
                            val availH = (maxHeight - m.edge * 2 - m.gapV * (rows - 1)).coerceAtLeast(0.dp)
                            val cellH = if (availH > 0.dp) {
                                availH / rows
                            } else m.cellHeight
                            val cellW = (maxWidth - m.edge * 2 - m.gapH * (m.columns - 1)) / m.columns
                            // 本页是否已占满一屏（占用格数 ≥ 可见格数）：满则新增图标自动开新页。
                            // 用占用格数而非行数判定，避免图标堆到滚出屏外、或第一页未铺满就提前翻页
                            // 本页容量 = 预设列×行（4×6=24 / 4×7=28 / 5×9=45）：满则自动开新页
                            val capacity = m.PAGE_CAPACITY
                            LaunchedEffect(layoutItems, capacity) {
                                val used = layoutItems.sumOf { it.w * it.h }
                                val full = used >= capacity
                                if (pageFull[page.id] != full) pageFull[page.id] = full
                            }


                            // 长按空白格直接进入整理并打开添加面板；插入位置对应当前格。
                            val onBlank: (Int, Int) -> Unit = { r, c ->
                                editing = true
                                pendingIndex = cells.count { it.row < r || (it.row == r && it.col < c) }
                                pendingSlot = r * 64 + c
                                showAdd = true
                            }



                            Box(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = m.edge, vertical = m.edge)
                                        .height(cellH * rows + m.gapV * (rows - 1)),
                                ) {
                                    val occupied = HashSet<Long>()
                                    cells.forEach { cell ->
                                        for (r in cell.row until cell.row + cell.item.h) {
                                            for (c in cell.col until cell.col + cell.item.w) {
                                                occupied.add(r * 64L + c)
                                            }
                                        }
                                    }

                                    for (r in 0 until rows) {
                                        for (c in 0 until m.columns) {
                                            if (occupied.contains(r * 64L + c)) continue
                                            Box(
                                                modifier = Modifier
                                                    .offset(
                                                        x = cellW * c + m.gapH * c,
                                                        y = cellH * r + m.gapV * r,
                                                    )
                                                    .size(width = cellW, height = cellH)
                                                    .pointerInput(r, c, editing) {
                                                        detectTapGestures(onLongPress = { onBlank(r, c) })
                                                    },
                                            )
                                        }
                                    }

                                    cells.forEachIndexed { index, cell ->
                                        val item = cell.item
                                        val key = itemKey(item)
                                        val x = cellW * cell.col + m.gapH * cell.col
                                        val y = cellH * cell.row + m.gapV * cell.row
                                        val boxW = cellW * item.w + m.gapH * (item.w - 1)
                                        val boxH = cellH * item.h

                                        if (item.kind == "widget") {
                                            val card = cardOf(cardLayout, item.cardId)
                                            val dragKey = page.id to key
                                            val dragPx = dragDelta[dragKey] ?: Offset.Zero
                                            val widgetInput = if (editing) {
                                                Modifier.pointerInput(key) {
                                                    detectDragGesturesAfterLongPress(
                                                        onDrag = { _, amount ->
                                                            dragDelta[dragKey] = (dragDelta[dragKey] ?: Offset.Zero) + amount
                                                        },
                                                        onDragEnd = {
                                                            val origin = centers[dragKey]
                                                            val now = origin?.let { it + (dragDelta[dragKey] ?: Offset.Zero) }
                                                            if (now != null && (dragDelta[dragKey] ?: Offset.Zero).getDistanceSquared() > 900f) {
                                                                // 落点在底部 dock 行：小组件也可拖进常驻条，按 x 坐标算插入位置
                                                                val rootNow = now + stageOrigin
                                                                if (editing && dockWidth > 0f && rootNow.y >= dockTop) {
                                                                    val insertAt = dockXs.count { it < rootNow.x }
                                                                    scope.launch { report(launcher.moveItemToDock(page.id, key, insertAt)) }
                                                                } else {
                                                                    val target = page.items.asSequence()
                                                                        .map(::itemKey)
                                                                        .filter { it != key }
                                                                        .mapNotNull { candidate ->
                                                                            centers[page.id to candidate]?.let { candidate to it }
                                                                        }
                                                                        .minByOrNull { (_, center) -> (center - now).getDistanceSquared() }
                                                                        ?.first
                                                                    if (target != null) {
                                                                        scope.launch {
                                                                            report(launcher.moveItem(page.id, key, target, widgetSizes))
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            dragDelta[dragKey] = Offset.Zero
                                                        },
                                                        onDragCancel = { dragDelta[dragKey] = Offset.Zero },
                                                    )
                                                }
                                            } else {
                                                Modifier.clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    onClick = { onEditCard(page.id, item.cardId) },
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .offset(x = x, y = y)
                                                    .size(width = boxW, height = boxH)
                                                    .onGloballyPositioned { coords ->
                                                        centers[dragKey] = coords.boundsInRoot().center - dragPx - stageOrigin
                                                    }
                                                    .zIndex(if (dragPx != Offset.Zero) 4f else 0f)
                                                    .graphicsLayer {
                                                        translationX = dragPx.x
                                                        translationY = dragPx.y
                                                        scaleX = if (dragPx != Offset.Zero) 1.02f else 1f
                                                        scaleY = if (dragPx != Offset.Zero) 1.02f else 1f
                                                    }
                                                    .clipToBounds()
                                                    .then(widgetInput),
                                            ) {
                                                if (card == null) {
                                                    Text(
                                                        text = "小组件卡片已删除",
                                                        style = t.fontXS.copy(color = p.textLow),
                                                    )
                                                } else {
                                                    CardView(
                                                        card = normalizeCard(card),
                                                        canvas = canvas,
                                                        values = cardValues(normalizeCard(card), entities),
                                                        modifier = Modifier.fillMaxSize(),
                                                        emptyMessage = "暂无内容",
                                                        compactEmpty = true,
                                                    )
                                                }
                                                if (editing) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .size(44.dp)
                                                            .clickable(
                                                                interactionSource = remember { MutableInteractionSource() },
                                                                onClick = {
                                                                    scope.launch {
                                                                        report(launcher.removeItem(page.id, key))
                                                                    }
                                                                },
                                                            ),
                                                        contentAlignment = Alignment.TopEnd,
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(22.dp)
                                                                .clip(RoundedCornerShape(11.dp))
                                                                .background(p.err),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Text(
                                                                text = "×",
                                                                style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                                                                color = Color.White,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } else if (item.kind == "preset") {
                                            Box(
                                                modifier = Modifier
                                                    .offset(x = x, y = y)
                                                    .size(width = boxW, height = boxH),
                                            ) {
                                                PresetWidgetView(
                                                    presetId = item.presetId,
                                                    now = clockNow,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                                if (editing) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .size(44.dp)
                                                            .clickable(
                                                                interactionSource = remember { MutableInteractionSource() },
                                                                onClick = {
                                                                    scope.launch {
                                                                        report(launcher.removeItem(page.id, key))
                                                                    }
                                                                },
                                                            ),
                                                        contentAlignment = Alignment.TopEnd,
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(22.dp)
                                                                .clip(RoundedCornerShape(11.dp))
                                                                .background(p.err),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Text(
                                                                text = "×",
                                                                style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                                                                color = Color.White,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            val entity = if (item.kind == "app") null else entities[item.entityId]
                                            Box(
                                                modifier = Modifier
                                                    .offset(x = x, y = y)
                                                    .size(width = cellW, height = boxH),
                                            ) {
                                                LauncherIcon(
                                                    key = key,
                                                    appId = item.appId,
                                                    entity = entity,
                                                    cellWidth = cellW,
                                                    cellHeight = boxH,
                                                    editing = editing,
                                                    wobbleDeg = if (editing) {
                                                        sin(((wobblePhase + index * 0.06f) * 2.0 * PI).toFloat()) * m.wobbleDeg
                                                    } else 0f,
                                                    dragPx = dragDelta[page.id to key] ?: Offset.Zero,
                                                    onCenter = { k, c -> centers[page.id to k] = c - stageOrigin },
                                                    onTap = { k ->
                                                        drawerKey = k
                                                        drawerPageId = page.id
                                                        drawerClosing = false
                                                    },
                                                    onOpenApp = onOpenApp,
                                                    onEnterEdit = { editing = true },
                                                    onRemove = { k ->
                                                        scope.launch { report(launcher.removeItem(page.id, k)) }
                                                    },
                                                    onDrag = { k, amount ->
                                                        val dragKey = page.id to k
                                                        dragDelta[dragKey] = (dragDelta[dragKey] ?: Offset.Zero) + amount
                                                        Log.d("LauncherDrag", "onDrag k=$k amount=$amount total=${dragDelta[dragKey]}")
                                                    },
                                                    onDragEnd = { k ->
                                                        val origin = centers[page.id to k]
                                                        val now = origin?.let { it + (dragDelta[page.id to k] ?: Offset.Zero) }
                                                        if (now != null && (dragDelta[page.id to k] ?: Offset.Zero).getDistanceSquared() > 900f) {
                                                            // 落点在底部 dock 行：按 x 坐标算插入位置（放哪算哪），拖进常驻条
                                                            val rootNow = now + stageOrigin
                                                            if (editing && dockWidth > 0f && rootNow.y >= dockTop) {
                                                                val insertAt = dockXs.count { it < rootNow.x }
                                                                scope.launch { report(launcher.moveItemToDock(page.id, k, insertAt)) }
                                                            } else {
                                                                val target = page.items.asSequence()
                                                                    .map(::itemKey)
                                                                    .filter { it != k }
                                                                    .mapNotNull { candidate ->
                                                                        centers[page.id to candidate]?.let { candidate to it }
                                                                    }
                                                                    .minByOrNull { (_, center) -> (center - now).getDistanceSquared() }
                                                                    ?.first
                                                                if (target != null) {
                                                                    scope.launch {
                                                                        report(launcher.moveItem(page.id, k, target, widgetSizes))
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        dragDelta[page.id to k] = Offset.Zero
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

            }

            // 卡片布局读取失败时明确提示：此时写入会被阻止，避免用空布局覆盖后端数据
            if (cardLayout.error != null) {
                Text(
                    text = "卡片布局读取失败：${cardLayout.error}",
                    style = t.fontXS.copy(color = p.err),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = t.space3, end = t.space3, bottom = t.space1),
                )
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

            // 底部固定 dock 行（跨页常驻、最多 5 个、数量自适应间距、可拖入拖出）
            val dockSlots = launcher.layout?.dock.orEmpty()
            DockBar(
                slots = dockSlots,
                entities = entities,
                now = clockNow,
                canvas = canvas,
                cardOf = { id -> cardOf(cardLayout, id) },
                editing = editing,
                wobblePhase = wobblePhase,
                onOpenApp = onOpenApp,
                onOpenDrawer = { k ->
                    drawerKey = k
                    drawerPageId = pages.firstOrNull()?.id.orEmpty()
                    drawerClosing = false
                },
                onEditCard = { cid -> onEditCard(pages.firstOrNull()?.id.orEmpty(), cid) },
                onRemove = { slot -> scope.launch { report(launcher.removeFromDock(slot)) } },
                onDragOut = { slot ->
                    val curId = pages.firstOrNull()?.id.orEmpty()
                    scope.launch { report(launcher.moveItemFromDock(curId, slot)) }
                },
                onReleaseOrder = { items ->
                    val cur = launcher.dockItems.map(::itemKey)
                    if (cur != items.map(::itemKey)) {
                        scope.launch { report(launcher.setDockOrder(items)) }
                    }
                },
                onCellXs = { xs -> dockXs = xs },
                onRecordRect = { top, w -> dockTop = top; dockWidth = w },
            )

        }

        // 编辑模式悬浮操作区：独立于网格绘制，桌面已通过底部预留区缩小，不会遮挡元素。
        if (editing) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = t.space3, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = t.minTouch)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { editing = false; resetPending() },
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", style = t.fontSM.copy(fontWeight = FontWeight.Medium), color = p.textMid)
                }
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
                Box(
                    modifier = Modifier
                        .heightIn(min = t.minTouch)
                        .clip(RoundedCornerShape(t.radiusPill))
                        .background(p.accent, RoundedCornerShape(t.radiusPill))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { editing = false; resetPending() },
                        )
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("完成", style = t.fontSM.copy(fontWeight = FontWeight.SemiBold), color = p.onAccent)
                }
            }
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
                // 抽屉改为相对整屏定位，锚点补偿舞台原点，落点与原来一致
                anchorPx = (centers[drawerPageId to key] ?: Offset.Zero) + stageOrigin,
                areaPx = if (rootSize == IntSize.Zero) stageSize else rootSize,
                closing = drawerClosing,
                onAction = { svc, data ->
                    val id = entity?.entityId ?: return@DeviceDrawer
                    scope.launch {
                        actions.invoke(id, svc, data)?.let { snackbar.showSnackbar("执行失败：$it") }
                    }
                },
                onClose = { closeDrawer() },
                onClosed = {
                    drawerKey = null
                    drawerPageId = ""
                    drawerClosing = false
                },
            )
        }

        if (showAdd) {
            AddSheet(
                entities = entities,
                cards = cardLayout.layout?.pages?.flatMap { it.cards }.orEmpty(),
                existingItems = pages.getOrNull(pagerState.currentPage)?.items.orEmpty(),
                target = if (pendingSlot >= 0) "插入到长按的空白格" else "追加到仪表盘末尾",
                initialTab = addTab,
                onAdd = { item ->
                    val curId = pages.getOrNull(pagerState.currentPage)?.id.orEmpty()
                    val index = pendingIndex
                    val slot = pendingSlot
                    scope.launch {
                        // 当前页已满一屏：先开一页，新图标放到新页首格，并滑到新页
                        if (pageFull[curId] == true) {
                            val newId = launcher.addPage()
                            if (newId != null) {
                                val err = launcher.addItem(newId, item.copy(slot = 0), 0)
                                if (err != null) snackbar.showSnackbar("保存失败：$err")
                                else {
                                    resetPending()
                                    val targetIndex = launcher.layout?.pages?.indexOfFirst { it.id == newId } ?: 0
                                    pagerState.scrollToPage(targetIndex.coerceIn(0, (launcher.layout?.pages?.size ?: 1) - 1))
                                }
                                return@launch
                            }
                        }
                        val err = launcher.addItem(curId, item.copy(slot = slot), index)
                        if (err != null) snackbar.showSnackbar("保存失败：$err")
                        else resetPending()
                    }
                },
                onDismiss = {
                    showAdd = false
                    resetPending()
                },
            )
        }
    }
}

private fun cardOf(store: CardLayoutStore, cardId: String): NativeCard? =
    store.layout?.pages?.flatMap { it.cards }?.firstOrNull { it.id == cardId }

@Composable
private fun LauncherHomeHeader(
    pageName: String,
    itemCount: Int,
    now: Long,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.radiusCard)
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) { SimpleDateFormat("M月d日 E", Locale.CHINA).format(Date(now)) }

    Row(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(p.accentPale, p.bgGlass2)), shape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pageName,
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = p.textMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = time,
                    style = TextStyle(fontSize = 38.sp, fontWeight = FontWeight.Light),
                    color = p.textHi,
                    maxLines = 1,
                )
                Text(
                    text = date,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                    color = p.textMid,
                    modifier = Modifier.weight(1f).padding(start = 10.dp, bottom = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = itemCount.toString(),
                style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Medium),
                color = p.accentInk,
            )
            Text(
                text = "桌面项目",
                style = TextStyle(fontSize = 11.sp),
                color = p.textLow,
            )
        }
    }
}

@Composable
private fun AddSheet(
    entities: Map<String, DisplayEntity>,
    cards: List<NativeCard>,
    existingItems: List<LauncherItem>,
    target: String,
    initialTab: Int,
    onAdd: (LauncherItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    var which by remember { mutableStateOf(initialTab) }
    var q by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    val existingKeys = remember(existingItems) { existingItems.map(::itemKey).toSet() }

    GlassSheet(title = "添加到仪表盘", onDismissRequest = onDismiss, scrollableContent = true) {
        Text(
            text = target,
            style = t.fontXS.copy(color = p.textLow),
            modifier = Modifier.padding(bottom = t.space1),
        )

        SegmentedControl(
            options = listOf("设备", "小组件", "功能"),
            selectedIndex = which,
            onSelect = { which = it },
            modifier = Modifier.fillMaxWidth(),
        )

        SearchField(
            value = q,
            onValueChange = { q = it },
            placeholder = "搜索名称或 entity_id",
            modifier = Modifier.padding(top = t.space2),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = t.space1),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Chip(
                "全部",
                domain.isEmpty(),
                { domain = "" },
                modifier = Modifier.heightIn(min = t.minTouch),
            )
            LAUNCHER_DOMAINS.forEach { d ->
                Chip(
                    domainLabel(d),
                    domain == d,
                    { domain = d },
                    modifier = Modifier.heightIn(min = t.minTouch),
                    tone = ChipTone.Accent,
                )
            }
        }

        val list = if (which == 0) {
            entities.values
                .filter { LAUNCHER_DOMAINS.contains(it.domain) }
                .filter { domain.isEmpty() || it.domain == domain }
                .filter { q.isBlank() || displayName(it).lowercase().contains(q.lowercase()) || it.entityId.lowercase().contains(q.lowercase()) }
                .sortedBy { displayName(it) }
                .map { LauncherItem(kind = "icon", entityId = it.entityId) }
                .filterNot { itemKey(it) in existingKeys }
                .take(12)
        } else if (which == 1) {
            cards.map { normalizeCard(it) }
                .filter { q.isBlank() || it.title.lowercase().contains(q.lowercase()) }
                .map { LauncherItem(kind = "widget", cardId = it.id, w = it.w, h = it.h) }
                .filterNot { itemKey(it) in existingKeys }
                .take(12)
        } else {
            APP_ENTRIES.map { LauncherItem(kind = "app", appId = it.appId) }
                .filterNot { itemKey(it) in existingKeys }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space2)
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            if (list.isEmpty()) {
                Text(
                    text = when {
                        which == 0 && entities.values.none { LAUNCHER_DOMAINS.contains(it.domain) } -> "没有可添加的设备实体"
                        which == 0 -> "没有可添加的设备"
                        which == 1 && cards.isEmpty() -> "还没有卡片，先去卡片编辑器新建"
                        which == 1 -> "没有可添加的小组件"
                        else -> "功能入口已全部添加"
                    },
                    style = t.fontMD.copy(color = p.textMid),
                )
            } else {
                list.forEach { item ->
                    val label = when (item.kind) {
                        "icon" -> entities[item.entityId]?.let { displayName(it) } ?: item.entityId
                        "app" -> APP_ENTRIES.firstOrNull { it.appId == item.appId }?.label ?: item.appId
                        else -> cards.firstOrNull { it.id == item.cardId }?.title.orEmpty().ifBlank { item.cardId }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = t.minTouch)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                onClick = { onAdd(item) },
                            )
                            .padding(vertical = t.space1),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label.orEmpty(),
                            style = t.fontMD.copy(color = p.textHi),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${item.w}×${item.h}",
                            style = t.fontXS.copy(color = p.textLow),
                        )
                    }
                }
            }
        }
    }
}
