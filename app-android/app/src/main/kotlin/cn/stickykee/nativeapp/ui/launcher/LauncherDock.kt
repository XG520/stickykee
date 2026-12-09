package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.ui.card.CardCanvas
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/** 槽位所属容器：命中判定要把根坐标换算回元素自己的坐标系 */
enum class SlotZone { GRID, DOCK, ROOT }

/**
 * 根层槽位登记：网格（当前页）、dock、根层拖拽层共用同一套槽位模型（px）。
 * 手势集中在根层，所以命中判定只依赖这份登记表 —— dock 就是最后一行图标。
 */
class SlotRegistry {
    var rootOrigin by mutableStateOf(Offset.Zero)
    var rootSize by mutableStateOf(IntSize.Zero)
    var gridOrigin by mutableStateOf(Offset.Zero)
    var dockOrigin by mutableStateOf(Offset.Zero)

    // 组合期派生（非快照）：由 LauncherScreen 每帧写入，手势层只读
    var gridEntries: List<SlotEntry> = emptyList()
    var dockEntries: List<SlotEntry> = emptyList()
    var rows = 0
    var columns = LauncherMetrics.columns
    var cellW = 0f
    var cellH = 0f
    var gapH = 0f
    var gapV = 0f
    var tile = 0f
    var badgeR = 0f
    var dockBandUp = 0f
    // 编辑态整层内容被 editScale 缩放：graphicsLayer 只改变绘制，onGloballyPositioned 仍是
    // 布局坐标。所以命中判定必须把根坐标换算回布局坐标，否则看到的红 × 与命中区对不上。
    var editScale = 1f
    var contentPivot = Offset.Zero

    /** 根坐标（手指按在屏幕上的位置）→ 内容的布局坐标 */
    fun layoutPoint(pRoot: Offset): Offset {
        if (editScale == 1f) return pRoot
        val v = pRoot - contentPivot
        return contentPivot + Offset(v.x / editScale, v.y / editScale)
    }

    /** 布局坐标 → 根坐标：根层拖拽层不受 editScale 影响，按屏幕位置绘制 */
    fun rootPoint(p: Offset): Offset {
        if (editScale == 1f) return p
        val v = p - contentPivot
        return contentPivot + Offset(v.x * editScale, v.y * editScale)
    }

    fun originOf(e: SlotEntry): Offset = when (e.zone) {
        SlotZone.DOCK -> dockOrigin
        SlotZone.ROOT -> rootOrigin
        else -> gridOrigin
    }

    /** 根坐标命中元素：dock 优先（dock 是最后一行，交接区与网格重叠时以 dock 为准） */
    fun entryAt(pRoot: Offset): SlotEntry? {
        val p = layoutPoint(pRoot)
        dockEntries.firstOrNull { inside(it, p - dockOrigin) }?.let { return it }
        return gridEntries.firstOrNull { inside(it, p - gridOrigin) }
    }

    /** 编辑态删除徽标（格右上角）命中 */
    fun badgeAt(e: SlotEntry, pRoot: Offset, r: Float): Boolean {
        val p = layoutPoint(pRoot) - originOf(e)
        val dx = p.x - (e.x + e.w - r)
        val dy = p.y - (e.y + r)
        return dx * dx + dy * dy <= r * r
    }

    /** 根坐标 → 网格槽位（行优先）；落在网格范围外返回 -1 */
    fun gridSlotAt(pRoot: Offset): Int {
        if (cellW <= 0f || cellH <= 0f || rows <= 0) return -1
        val p = layoutPoint(pRoot)
        val lx = p.x - gridOrigin.x
        val ly = p.y - gridOrigin.y
        if (lx < -gapH / 2f || ly < -gapV / 2f) return -1
        val col = floor((lx + gapH / 2f) / (cellW + gapH)).toInt()
        val row = floor((ly + gapV / 2f) / (cellH + gapV)).toInt()
        if (col < 0 || col >= columns || row < 0 || row > rows) return -1
        return row * 64 + col
    }

    /** 根坐标 → dock 插入位置（排在它之前的元素个数） */
    fun dockIndexAt(pRoot: Offset, exclude: String?): Int {
        if (tile <= 0f) return -1
        val lx = layoutPoint(pRoot).x - dockOrigin.x
        return dockEntries.count { it.key != exclude && it.x + it.blockW / 2f < lx }
    }

    /** 是否落在 dock 行（含上拉带：从 dock 行向上多算一段，拖出 dock 不会立刻掉回网格） */
    fun inDock(pRoot: Offset): Boolean {
        val p = layoutPoint(pRoot)
        return dockOrigin.y > 0f && p.y >= dockOrigin.y - dockBandUp
    }

    /** 抽屉锚点：元素视觉块中心（根坐标） */
    fun anchorFor(key: String): Offset {
        val e = dockEntries.firstOrNull { it.key == key } ?: gridEntries.firstOrNull { it.key == key }
        if (e == null) return Offset.Zero
        return rootPoint(originOf(e) + Offset(e.x + e.blockW / 2f, e.y + e.blockH / 2f))
    }
}

/** 拖拽状态（根坐标系）：被抬起的元素 + 跟手位置 + 实时落点 */
class DragState {
    var key by mutableStateOf<String?>(null)
    var item by mutableStateOf<LauncherItem?>(null)
    var pageId by mutableStateOf("")
    var center by mutableStateOf(Offset.Zero)   // 视觉块中心（跟手）
    var grab by mutableStateOf(Offset.Zero)      // 抓取点与块中心的偏移：图标不跳位
    var originSlot by mutableStateOf(-1)
    var originIndex by mutableStateOf(-1)
    var fromDock by mutableStateOf(false)
    var liveSlot by mutableStateOf(-1)
    var liveIndex by mutableStateOf(-1)
    var blockW by mutableStateOf(0f)
    var blockH by mutableStateOf(0f)

    /** 抓取：块中心与抓取点都用根坐标，保证抬起瞬间图标不跳位 */
    fun begin(entry: SlotEntry, pageId: String, pressRoot: Offset, reg: SlotRegistry) {
        key = entry.key
        item = entry.item
        this.pageId = pageId
        originSlot = entry.slot
        originIndex = if (entry.slot < 0) entry.index else -1
        fromDock = entry.slot < 0
        blockW = entry.blockW
        blockH = entry.blockH
        center = reg.rootPoint(reg.originOf(entry) + Offset(entry.x + entry.blockW / 2f, entry.y + entry.blockH / 2f))
        grab = center - pressRoot
        liveSlot = entry.slot
        liveIndex = entry.index
    }

    /** 跟手：位置直接取指针点 + 抓取偏移（不做动画，完全跟手） */
    fun update(pressRoot: Offset, reg: SlotRegistry) {
        center = pressRoot + grab
        if (reg.inDock(pressRoot)) {
            liveSlot = -1
            liveIndex = reg.dockIndexAt(pressRoot, key)
        } else {
            liveSlot = reg.gridSlotAt(pressRoot)
            liveIndex = -1
        }
    }

    /** 根层悬浮层：被拖物体在根容器中的左上角（px） */
    fun overlayEntry(reg: SlotRegistry): SlotEntry {
        val i = item ?: return SlotEntry("", LauncherItem(), 0f, 0f, 0f, 0f, 0f, 0f, 0)
        val origin = center - Offset(blockW / 2f, blockH / 2f) - reg.rootOrigin
        return SlotEntry(
            key = key.orEmpty(),
            item = i,
            x = origin.x,
            y = origin.y,
            w = blockW,
            h = blockH,
            blockW = blockW,
            blockH = blockH,
            index = 0,
            zone = SlotZone.ROOT,
        )
    }

    fun end() {
        key = null
        item = null
        pageId = ""
        center = Offset.Zero
        grab = Offset.Zero
        originSlot = -1
        originIndex = -1
        fromDock = false
        liveSlot = -1
        liveIndex = -1
        blockW = 0f
        blockH = 0f
    }
}

private fun inside(e: SlotEntry, p: Offset) =
    p.x >= e.x && p.x <= e.x + e.w && p.y >= e.y && p.y <= e.y + e.h

/**
 * dock 槽位 x（相对 dock 容器左上角）：满槽均匀铺满整行，不满时固定间距整体居中。
 * 图标块尺寸取网格同一个 tile —— dock 就是最后一行图标。
 */
internal fun dockSlotXs(count: Int, widthPx: Float, tilePx: Float, gapPx: Float): List<Float> {
    if (count <= 0 || widthPx <= 0f) return emptyList()
    if (count >= LauncherMetrics.dockSlots) {
        val step = (widthPx - count * tilePx) / (count + 1)
        return (0 until count).map { step + it * (tilePx + step) }
    }
    val total = count * tilePx + (count - 1) * gapPx
    val start = max(0f, (widthPx - total) / 2)
    return (0 until count).map { start + it * (tilePx + gapPx) }
}

/**
 * 拖拽预览序：被拖元素从原位抬起，在实时插入位留下落点，其余元素依次让位。
 * 网格与 dock 同一套语义 —— 换格 / 换序，松手后按这份预览序提交。
 */
internal fun liveDockOrder(
    items: List<LauncherItem>,
    dragKey: String?,
    insertAt: Int,
    dragItem: LauncherItem?,
): List<LauncherItem> {
    val others = items.filterNot { itemKey(it) == dragKey }
    if (dragKey == null || dragItem == null || insertAt < 0) return items
    val idx = insertAt.coerceIn(0, others.size)
    return others.take(idx) + dragItem + others.drop(idx)
}

/**
 * 网格拖拽预览：被拖元素钉在实时槽位，占据该格的元素换到原点槽，其余行优先填空。
 * 渲染与提交都走这份预览序 —— 松手落点与看到的让位完全一致，不存在回弹。
 */
internal fun liveGridCells(
    items: List<LauncherItem>,
    dragKey: String?,
    liveSlot: Int,
    originSlot: Int,
    columns: Int,
): List<LauncherCell> {
    if (dragKey == null || liveSlot < 0) return placeCells(items, columns)
    val others = items.filterNot { itemKey(it) == dragKey }
    val base = placeCells(others, columns)
    val occupant = base.firstOrNull { covers(it, liveSlot) }
    val dragItem = items.firstOrNull { itemKey(it) == dragKey } ?: return base
    val pinned = ArrayList<LauncherItem>(base.size + 1)
    pinned += dragItem.copy(slot = liveSlot)
    base.forEach { cell ->
        val slot = if (occupant != null && itemKey(cell.item) == itemKey(occupant.item) && originSlot >= 0) originSlot
        else cell.row * 64 + cell.col
        pinned += cell.item.copy(slot = slot)
    }
    return placeCells(pinned, columns)
}

private fun covers(cell: LauncherCell, slot: Int): Boolean {
    val row = slot / 64
    val col = slot % 64
    return row in cell.row until cell.row + cell.item.h && col in cell.col until cell.col + cell.item.w
}

/** 单个槽位：同一个图标组件 + 让位动画（跨槽平滑移动，松手即落位，不回弹） */
@Composable
internal fun AnimatedSlot(
    entry: SlotEntry,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    wobblePhase: Float,
) {
    val m = LauncherMetrics
    val spec = spring<Float>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.3f)
    key(entry.key) {
        val ax by animateFloatAsState(entry.x, spec, label = "slotX")
        val ay by animateFloatAsState(entry.y, spec, label = "slotY")
        val wobble = if (editing) sin((wobblePhase + entry.index * 0.06) * 2.0 * PI) * m.wobbleDeg else 0.0
        LauncherIcon(entry, entities, now, canvas, cardOf, editing, wobble.toFloat(), Offset(ax, ay))
    }
}

/** dock 行：与网格同一套槽位、同一个图标组件，只是常驻在屏幕底部 */
@Composable
internal fun DockBar(
    items: List<LauncherItem>,
    reg: SlotRegistry,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    wobblePhase: Float,
    dragKey: String?,
) {
    val m = LauncherMetrics
    val d = LocalDensity.current
    // 与网格同一套度量：行高 = 网格行高，图标块 = 网格 tile（同一个组件、同一个尺寸）
    val cellHpx = if (reg.cellH > 0f) reg.cellH else with(d) { m.dockHeight.toPx() }
    val tilePx = if (reg.tile > 0f) reg.tile else with(d) { m.tile.toPx() }
    val gapPx = if (reg.gapH > 0f) reg.gapH else with(d) { m.gapH.toPx() }
    val hitW = if (reg.cellW > 0f) reg.cellW else tilePx
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(with(d) { cellHpx.toDp() }),
    ) {
        val widthPx = with(d) { maxWidth.toPx() }
        val xs = dockSlotXs(items.size, widthPx, tilePx, gapPx)
        val entries = items.mapIndexed { i, item ->
            val key = itemKey(item)
            SlotEntry(
                key = key,
                item = item,
                x = xs.getOrElse(i) { 0f },
                y = 0f,
                w = hitW,
                h = cellHpx,
                blockW = tilePx,
                blockH = tilePx,
                index = i,
                slot = -1,
                zone = SlotZone.DOCK,
                ghost = key == dragKey,
            )
        }
        reg.dockEntries = entries
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords -> reg.dockOrigin = coords.positionInRoot() },
            contentAlignment = Alignment.TopStart,
        ) {
            entries.forEach { AnimatedSlot(it, entities, now, canvas, cardOf, editing, wobblePhase) }
        }
    }
}
