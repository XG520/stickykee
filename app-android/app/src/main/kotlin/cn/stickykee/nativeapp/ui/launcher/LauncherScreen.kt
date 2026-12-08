package cn.stickykee.nativeapp.ui.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * 小米式桌面：4 列网格 + 左右滑动分页 + 抖动编辑模式（长按拖拽重排、删除徽标）。
 * 点图标开二级抽屉（从图标位置弹出）；图标内嵌开关或长按图标直接执行 turn_on / turn_off。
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
    onEditCard: (String, String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val m = LauncherMetrics
    val scope = rememberCoroutineScope()

    val entities by store.states.collectAsState()
    val actions = remember(entityApi, store) { LauncherActions(entityApi, store) }

    val dark = theme.mode == "dark" || (theme.mode == "system" && isSystemInDarkTheme())
    val canvas = remember(p, dark) { cardCanvas(p, dark) }

    var editing by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    // 长按空白格时记录插入位置（-1 表示追加到队尾）
    var pendingIndex by remember { mutableStateOf(-1) }
    var pendingSlot by remember { mutableStateOf(-1) }

    // 图标格中心（相对舞台）：抽屉弹出定位与拖拽落点判定都依赖它
    val centers = remember { mutableStateMapOf<String, Offset>() }
    val dragDelta = remember { mutableStateMapOf<String, Offset>() }

    var drawerKey by remember { mutableStateOf<String?>(null) }
    var drawerClosing by remember { mutableStateOf(false) }
    var stageOrigin by remember { mutableStateOf(Offset.Zero) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(launcher) {
        if (launcher.layout == null) launcher.reload()
    }

    val pages = launcher.layout?.pages.orEmpty()
    val pagerState = rememberPagerState(pageCount = { pages.size })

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

    fun resetPending() {
        pendingIndex = -1
        pendingSlot = -1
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

    fun runQuick(entityId: String, service: String) {
        scope.launch {
            actions.invoke(entityId, service)?.let { snackbar.showSnackbar("执行失败：$it") }
        }
    }

    fun quickFor(key: String) {
        val entity = entities[key] ?: return
        runQuick(entity.entityId, if (isOn(entity)) "turn_off" else "turn_on")
    }

    fun pageId() = pages.getOrNull(pagerState.currentPage)?.id.orEmpty()

    fun report(err: String?) {
        if (err == null) return
        scope.launch { snackbar.showSnackbar("保存失败：$err") }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "桌面",
                actionsContent = {
                    // 编辑模式不显示笔图标：入口是长按空白处，退出用「完成」文本
                    if (editing) {
                        Box(
                            modifier = Modifier
                                .size(t.minTouch)
                                .clip(RoundedCornerShape(t.radiusChip))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        editing = false
                                        resetPending()
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "完成",
                                style = t.fontMD.copy(color = p.accent),
                                maxLines = 1,
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (pages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(editing) {
                            detectTapGestures(onLongPress = {
                                if (editing) {
                                    pendingIndex = 0
                                    pendingSlot = 0
                                    showAdd = true
                                } else {
                                    editing = true
                                }
                            })
                        },
                ) {
                    EmptyState(
                        title = if (launcher.loading) "正在读取桌面" else (launcher.error ?: "桌面是空的"),
                        hint = "编辑模式长按空白格添加图标，或把已有卡片作为小组件放上来",
                        actionLabel = "添加图标",
                        onAction = { showAdd = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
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
                            val cells = placeCells(page.items, m.columns)
                            // 可见行数取「实际占用行」与「屏内可容纳行」的较大值，保证空白处也能长按
                            val visibleRows = floor(
                                ((maxHeight - m.edge * 2 + m.gapV) / (m.cellHeight + m.gapV)).toDouble(),
                            ).toInt().coerceAtLeast(1)
                            val rows = maxOf(maxRow(cells) + 1, visibleRows)
                            val cellW = (maxWidth - m.edge * 2 - m.gapH * (m.columns - 1)) / m.columns
                            val scroll = rememberScrollState()

                            // 长按空白格：编辑模式下把新元素插到这一格，非编辑模式下进入编辑模式
                            val onBlank: (Int, Int) -> Unit = { r, c ->
                                if (editing) {
                                    pendingIndex = cells.count { it.row < r || (it.row == r && it.col < c) }
                                    pendingSlot = r * 64 + c
                                    showAdd = true
                                } else {
                                    editing = true
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scroll),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = m.edge, vertical = m.edge)
                                        .height(m.cellHeight * rows + m.gapV * (rows - 1)),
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
                                                        x = m.edge + cellW * c + m.gapH * c,
                                                        y = m.edge + m.cellHeight * r + m.gapV * r,
                                                    )
                                                    .size(width = cellW, height = m.cellHeight)
                                                    .pointerInput(r, c, editing) {
                                                        detectTapGestures(onLongPress = { onBlank(r, c) })
                                                    },
                                            )
                                        }
                                    }

                                    cells.forEachIndexed { index, cell ->
                                        val item = cell.item
                                        val key = itemKey(item)
                                        val x = m.edge + cellW * cell.col + m.gapH * cell.col
                                        val y = m.edge + m.cellHeight * cell.row + m.gapV * cell.row
                                        val boxW = cellW * item.w + m.gapH * (item.w - 1)
                                        val boxH = m.cellHeight * item.h

                                        if (item.kind == "widget") {
                                            val card = cardOf(cardLayout, item.cardId)
                                            Box(
                                                modifier = Modifier
                                                    .offset(x = x, y = y)
                                                    .size(width = boxW, height = boxH)
                                                    .clickable(
                                                        interactionSource = remember { MutableInteractionSource() },
                                                        indication = null,
                                                        onClick = { onEditCard(page.id, item.cardId) },
                                                    ),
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
                                                    )
                                                }
                                            }
                                        } else {
                                            val entity = entities[key]
                                            LauncherIcon(
                                                key = key,
                                                entity = entity,
                                                cellWidth = cellW,
                                                cellHeight = boxH,
                                                editing = editing,
                                                wobbleDeg = if (editing) {
                                                    sin(((wobblePhase + index * 0.06f) * 2.0 * PI).toFloat()) * m.wobbleDeg
                                                } else 0f,
                                                dragPx = dragDelta[key] ?: Offset.Zero,
                                                quick = QUICK_DOMAINS.contains(entity?.domain),
                                                busy = actions.busyEntity == key,
                                                onCenter = { k, c -> centers[k] = c - stageOrigin },
                                                onTap = { k ->
                                                    drawerKey = k
                                                    drawerClosing = false
                                                },
                                                onQuick = { k -> quickFor(k) },
                                                onRemove = { k ->
                                                    scope.launch { report(launcher.removeItem(pageId(), k)) }
                                                },
                                                onDrag = { k, amount ->
                                                    dragDelta[k] = (dragDelta[k] ?: Offset.Zero) + amount
                                                },
                                                onDragEnd = { k ->
                                                    val now = centers[k]
                                                    if (now != null) {
                                                        val target = centers.keys
                                                            .filter { it != k }
                                                            .minByOrNull { (centers[it]!! - now).getDistanceSquared() }
                                                        if (target != null) {
                                                            scope.launch { report(launcher.moveItem(pageId(), k, target)) }
                                                        }
                                                    }
                                                    dragDelta[k] = Offset.Zero
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 二级抽屉：从图标位置弹出
                    val key = drawerKey
                    if (key != null) {
                        val entity = entities[key]
                        DeviceDrawer(
                            entity = entity,
                            info = if (entity != null) deviceInfo(entity, entities) else DeviceInfo(null, null, null, ""),
                            actions = if (entity != null) actionsFor(entity.domain) else emptyList(),
                            busy = actions.busyEntity == entity?.entityId,
                            lastLatencyMs = actions.lastLatencyMs,
                            anchorPx = centers[key] ?: Offset.Zero,
                            areaPx = stageSize,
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
                                drawerClosing = false
                            },
                        )
                    }
                }

                if (editing) {
                    Text(
                        text = "长按空白格添加 · 拖图标重排 · 返回键完成",
                        style = t.fontXS.copy(color = p.textLow),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3),
                    )
                }

                // 页指示点（Xiaomi 桌面分页）
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = t.space2),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    pages.forEachIndexed { i, page ->
                        val active = pagerState.currentPage == i
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .size(m.pageDot)
                                .clip(RoundedCornerShape(m.pageDot / 2))
                                .background(if (active) p.accent else p.hairlineHi),
                        )
                        if (pages.size == 1) {
                            Text(
                                text = page.name.ifBlank { "桌面" },
                                style = t.fontXS.copy(color = p.textLow),
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        if (showAdd) {
            AddSheet(
                entities = entities,
                cards = cardLayout.layout?.pages?.flatMap { it.cards }.orEmpty(),
                target = if (pendingSlot >= 0) "插入到长按的空白格" else "追加到桌面末尾",
                onAdd = { item ->
                    val pageId = pages.getOrNull(pagerState.currentPage)?.id.orEmpty()
                    val index = pendingIndex
                    val slot = pendingSlot
                    scope.launch {
                        val err = launcher.addItem(pageId, item.copy(slot = slot), index)
                        if (err != null) snackbar.showSnackbar("保存失败：$err")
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
private fun AddSheet(
    entities: Map<String, DisplayEntity>,
    cards: List<NativeCard>,
    target: String,
    onAdd: (LauncherItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    var which by remember { mutableStateOf(0) }
    var q by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }

    GlassSheet(title = "添加到桌面", onDismissRequest = onDismiss) {
        Text(
            text = target,
            style = t.fontXS.copy(color = p.textLow),
            modifier = Modifier.padding(bottom = t.space1),
        )

        SegmentedControl(
            options = listOf("设备", "小组件"),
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
            modifier = Modifier.fillMaxWidth().padding(top = t.space1),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            Chip("全部", domain.isEmpty(), { domain = "" })
            LAUNCHER_DOMAINS.take(5).forEach { d ->
                Chip(d, domain == d, { domain = d }, tone = ChipTone.Accent)
            }
        }

        val list = if (which == 0) {
            entities.values
                .filter { LAUNCHER_DOMAINS.contains(it.domain) }
                .filter { domain.isEmpty() || it.domain == domain }
                .filter { q.isBlank() || displayName(it).lowercase().contains(q.lowercase()) || it.entityId.lowercase().contains(q.lowercase()) }
                .sortedBy { displayName(it) }
                .take(12)
                .map { LauncherItem(kind = "icon", entityId = it.entityId) }
        } else {
            cards.map { normalizeCard(it) }
                .filter { q.isBlank() || it.title.lowercase().contains(q.lowercase()) }
                .take(12)
                .map { LauncherItem(kind = "widget", cardId = it.id, w = it.w, h = it.h) }
        }

        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).padding(top = t.space2),
            verticalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            if (list.isEmpty()) {
                Text(
                    text = if (which == 0) "没有匹配的实体" else "还没有卡片，先去卡片编辑器新建",
                    style = t.fontMD.copy(color = p.textMid),
                )
            } else {
                list.forEach { item ->
                    val label = if (item.kind == "icon") {
                        entities[item.entityId]?.let { displayName(it) } ?: item.entityId
                    } else {
                        cards.firstOrNull { it.id == item.cardId }?.title.orEmpty().ifBlank { item.cardId }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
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
