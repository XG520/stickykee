package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.snap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.ui.card.CardCanvas
import cn.stickykee.nativeapp.ui.theme.Motion
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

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
    /** 可见 × 的半径（badgeSize / 2）：命中圆心必须与绘制圆心是同一点 */
    var badgeHalf = 0f
    var dockBandUp = 0f
    /**
     * label 区高度（labelGap + 名称行 + 状态行，px）：块 + label = 内容高度。
     * 回弹落点必须按这条规则算块位置 —— 网格是格内均分，块顶边不在格顶边，
     * 用格左上角当回弹目标会在松手瞬间跳一下。
     */
    var labelH = 0f
    // 编辑态坐标系缩放系数：>1 时 onGloballyPositioned 报的 positionInRoot 含 graphicsLayer
    // 变换（屏幕上看到的位置），而槽位 x/y 是未缩放的布局 px，命中判定需按此系数换算回局部 px。
    // 当前编辑态已取消整层 scale（改为纯 padding 让位，dock 与页预览条不再坐标系错位），
    // 故该值恒为 1、换算走恒等分支；保留字段与换算以兼容未来重新引入缩放的场景。
    var editScale = 1f

    /** 根坐标（手指按在屏幕上的位置）→ 容器局部 px（与槽位 x/y 同一坐标系） */
    fun localPoint(origin: Offset, pRoot: Offset): Offset {
        val v = pRoot - origin
        if (editScale == 1f) return v
        return Offset(v.x / editScale, v.y / editScale)
    }

    /** 容器局部 px → 根坐标：根层拖拽层不受 editScale 影响，按屏幕位置绘制 */
    fun visualPoint(origin: Offset, local: Offset): Offset {
        if (editScale == 1f) return origin + local
        return origin + Offset(local.x * editScale, local.y * editScale)
    }

    fun originOf(e: SlotEntry): Offset = when (e.zone) {
        SlotZone.DOCK -> dockOrigin
        SlotZone.ROOT -> rootOrigin
        else -> gridOrigin
    }

    /**
     * 根坐标命中元素：dock 优先（dock 是最后一行，交接区与网格重叠时以 dock 为准）。
     * dock 未满时槽位间距小于格宽，命中区会重叠：取中心最近的那个，否则点第 2 个的右上角 ×
     * 会命中第 3 个元素（删除落到别的元素上）。
     */
    fun entryAt(pRoot: Offset): SlotEntry? {
        dockHitEntry(dockEntries, localPoint(dockOrigin, pRoot))?.let { return it }
        val p = localPoint(gridOrigin, pRoot)
        return gridEntries.firstOrNull { inside(it, p) }
    }

    /**
     * 编辑态删除徽标（格右上角）命中。× 是按元素自己画出来的，所以要按「谁画了这个 ×」判定：
     * dock 未满时命中区重叠，entryAt 的中心最近规则会把 × 归到相邻图标，删除就落到别的图标上。
     */
    fun badgeHitEntry(pRoot: Offset, r: Float): SlotEntry? =
        (dockEntries + gridEntries).firstOrNull {
            badgeHit(it, localPoint(originOf(it), pRoot), r, if (badgeHalf > 0f) badgeHalf else r)
        }

    /** 根坐标 → 网格槽位（行优先）；落在网格范围外返回 -1 */
    /**
     * 网格落点格：落点在网格区域内就取最近格位，并把块自身尺寸（w×h）夹进可放置范围。
     * 之前块放不下时整块被拒（row + h > rows 或 col + w > columns）—— 落点冻在上一行、
     * 被拖元素回退到自动排布位，表现就是「行级禁锢」和「闪现跳到另一行」。
     * 现在跨行连续跟随；区域外（dock、页预览条）仍返回 -1，由调用方按 dock / 预览条规则处理。
     */
    fun gridSlotAt(pRoot: Offset, w: Int = 1, h: Int = 1): Int {
        if (cellW <= 0f || cellH <= 0f || rows <= 0) return -1
        val p = localPoint(gridOrigin, pRoot)
        if (p.x < -gapH || p.y < -gapV) return -1
        val col = floor((p.x + gapH / 2f) / (cellW + gapH)).toInt()
        val row = floor((p.y + gapV / 2f) / (cellH + gapV)).toInt()
        if (col < 0 || col >= columns || row < 0 || row >= rows) return -1
        val maxRow = min(rows, LauncherMetrics.ROWS_PER_PAGE)
        val c = min(col, maxOf(0, columns - w))
        val r = min(row, maxOf(0, maxRow - h))
        return r * 64 + c
    }

    /**
     * 根坐标 → dock 插入位置（排在它之前的元素个数）。
     * 已满时不接收新元素（返回 -1 = 这次落点不提交）：只有 dock 内部换位仍有插入位，
     * 所以现有图标不会被新图标挤开、重排。
     */
    fun dockIndexAt(pRoot: Offset, exclude: String?, fromDock: Boolean): Int {
        if (tile <= 0f) return -1
        if (!fromDock && dockEntries.size >= LauncherMetrics.dockSlots) return -1
        val lx = localPoint(dockOrigin, pRoot).x
        return dockEntries.count { it.key != exclude && it.x + it.blockW / 2f < lx }
    }

    /** 是否落在 dock 行（含上拉带：从 dock 行向上多算一段，拖出 dock 不会立刻掉回网格） */
    fun inDock(pRoot: Offset): Boolean {
        if (dockOrigin.y <= 0f) return false
        return localPoint(dockOrigin, pRoot).y >= -dockBandUp
    }

    /** 按 key 找槽位：聚合前要逐块记下各自的绘制位置（收拢起点 = 回弹落点） */
    fun entryForKey(key: String): SlotEntry? =
        dockEntries.firstOrNull { it.key == key } ?: gridEntries.firstOrNull { it.key == key }

    /**
     * 底部页预览条（根坐标矩形）：整组拖拽的唯一落点。
     * 编辑态下部留出的空间渲染所有页的缩小预览图，拖到某个预览图上松手 = 批量放到那一页。
     */
    val previewRects = mutableStateMapOf<String, Rect>()

    /** 页预览格登记（根坐标）：整组拖拽时由页预览条逐页写入，手势层只读 */
    fun registerPreview(pageId: String, origin: Offset, w: Int, h: Int) {
        previewRects[pageId] = Rect(origin.x, origin.y, origin.x + w, origin.y + h)
    }

    /** 卡片内按键命中区（根坐标）：entryKey -> (keyId -> rect)，由按键按钮 onGloballyPositioned 回写 */
    val keyRects = mutableStateMapOf<String, MutableMap<String, Rect>>()

    fun setKeyRect(entryKey: String, keyId: String, rect: Rect) {
        val m = keyRects.getOrPut(entryKey) { mutableMapOf() }
        if (rect.width <= 0f || rect.height <= 0f) m.remove(keyId) else m[keyId] = rect
    }

    /** 根坐标先命中元素，再在其按键区内定位具体键；返回 (entry, keyId)。 */
    fun keyAt(pRoot: Offset): Pair<SlotEntry, String>? {
        val e = entryAt(pRoot) ?: return null
        val m = keyRects[e.key] ?: return null
        val k = m.entries.firstOrNull { it.value.contains(pRoot) }?.key ?: return null
        return e to k
    }

    fun previewPageAt(pRoot: Offset): String =
        previewRects.entries.firstOrNull { it.value.contains(pRoot) }?.key.orEmpty()

    /** 抽屉锚点：元素视觉块中心（根坐标） */
    fun anchorFor(key: String): Offset {
        val e = dockEntries.firstOrNull { it.key == key } ?: gridEntries.firstOrNull { it.key == key }
        if (e == null) return Offset.Zero
        return visualPoint(originOf(e), Offset(e.x + e.blockW / 2f, e.y + e.blockH / 2f))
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
    // 落点被拒绝（dock 已满 / 落在网格与 dock 之外）：图标从松手位置回弹到拖拽前的原位
    var returning by mutableStateOf(false)
    /** 拖拽前图标实际绘制位置（块左上角，根坐标）= 回弹目标 */
    var originBlockRoot by mutableStateOf(Offset.Zero)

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
        center = reg.visualPoint(
            reg.originOf(entry),
            Offset(entry.x + entry.blockW / 2f, entry.y + entry.blockH / 2f),
        )
        grab = center - pressRoot
        liveSlot = entry.slot
        liveIndex = entry.index
        // 回弹目标按「这个元素被画在哪里」算：网格是格内均分，dock 是顶基线
        originBlockRoot = reg.visualPoint(
            reg.originOf(entry),
            iconBlockOrigin(entry, entry.blockH + reg.labelH),
        )
    }

    /** 跟手：位置直接取指针点 + 抓取偏移（不做动画，完全跟手） */
    fun update(pressRoot: Offset, reg: SlotRegistry) {
        center = pressRoot + grab
        if (reg.inDock(pressRoot)) {
            liveSlot = -1
            liveIndex = reg.dockIndexAt(pressRoot, key, fromDock)
        } else {
            // 网格落点跟随被拖元素的视觉中心，而不是手指坐标。用户可能按在图标边缘或标签上，
            // 直接用手指判行会让元素中心还在上一行时占位先跳到下一行，跨行时尤其像被卡住。
            liveSlot = reg.gridSlotAt(center, item?.w ?: 1, item?.h ?: 1)
            liveIndex = -1
        }
    }

    /** 被拖块的左上角（根坐标）：跟手阶段的动画目标就是它 */
    fun blockTopLeft(): Offset = center - Offset(blockW / 2f, blockH / 2f)

    /** 落点不可提交：进入回弹阶段，不写入布局 */
    fun snapBack() {
        liveSlot = -1
        liveIndex = -1
        returning = true
    }

    /** 根层悬浮层：被拖物体在根容器中的左上角（px） */
    fun overlayEntry(reg: SlotRegistry): SlotEntry {
        val i = item ?: return SlotEntry("", LauncherItem(), 0f, 0f, 0f, 0f, 0f, 0f, index = 0)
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
        returning = false
        originBlockRoot = Offset.Zero
    }
}

private fun inside(e: SlotEntry, p: Offset) =
    p.x >= e.x && p.x <= e.x + e.w && p.y >= e.y && p.y <= e.y + e.h

/**
 * 选择圆（原 ×）的圆心（容器局部 px）：内容块（blockW×blockH）的右上角，距块右/上边各半个徽标。
 * 关键：块在槽位里是「水平居中」的（见 iconBlockOrigin 的 (e.w - e.blockW)/2），
 * 槽位（命中区）通常比块宽几十 px，所以圆心必须按块宽算，不能按槽右边缘算 ——
 * 之前按 e.w 算会让理论圆心整体右偏 (e.w-blockW)/2，与绘制出来的圆错开半个命中半径，
 * 表现就是「点圆偶尔能选中、多数点不中」。
 */
internal fun badgeCenter(e: SlotEntry, half: Float): Offset {
    val bw = if (e.blockW > 0f) e.blockW else e.w
    val bh = if (e.blockH > 0f) e.blockH else e.h
    // 编辑态卡片按 editK 围绕中心等比缩放（GPU，不改布局）：圆心必须跟着视觉块收回去，
    // 否则命中点留在未缩放的槽位右上角，与画出来的圆错位。
    val k = if (e.editK > 0f) e.editK else 1f
    return Offset(e.x + (e.w + bw * k) / 2f - half, e.y + half + bh * (1f - k) / 2f)
}

/**
 * 选择圆命中（容器局部 px）：圆心用块坐标，半径略大于可见圆（指尖容忍），
 * 另外兜一小块「块右上角矩形」—— 网格的块垂直居中会让圆心在 y 上略偏，
 * 矩形区保证点在圆附近都能选中。矩形刻意只占块右上角一角，
 * 保证点图标中部 / 长按图标仍然是拖拽与菜单，不会被选择区抢走。
 */
internal fun badgeHit(e: SlotEntry, local: Offset, r: Float, half: Float = r): Boolean {
    // 兜底：注册表还没写入半径（编辑态首帧）时按块宽比例给一个，避免命中区退化成 0
    val h = if (half > 0f) half else if (e.blockW > 0f) e.blockW * 0.09f else 30f
    val rr = if (r > 0f) r else h * 1.3f
    val c = badgeCenter(e, h)
    val reach = kotlin.math.max(rr, h) * 1.15f
    val dx = local.x - c.x
    val dy = local.y - c.y
    if (dx * dx + dy * dy <= reach * reach) return true
    val bw = if (e.blockW > 0f) e.blockW else e.w
    val bh = if (e.blockH > 0f) e.blockH else e.h
    val k = if (e.editK > 0f) e.editK else 1f
    // 矩形兜底同样按缩放后的视觉块：卡片编辑态收进去后，卡片外的那块空白不应该再算命中，
    // 否则点卡片右侧空白也会误选（命中点与画出来的圆不同源）。
    val right = e.x + (e.w + bw * k) / 2f
    val top = e.y + bh * (1f - k) / 2f
    return local.x >= right - h * 1.6f && local.x <= right + h * 0.7f &&
        local.y >= top - h * 0.5f && local.y <= top + h * 2.1f
}

/**
 * 图标内容高度（px）：块 + labelGap + 名称行 + 状态行。
 * 两类图标（功能类 / 实体类）都固定两行 label，功能类的状态行是空文本但占同一行高度，
 * 所以内容高度只由块尺寸决定 —— 网格居分时块顶边落在同一条水平基线上。
 */
internal fun iconContentHeight(blockH: Float, labelGapPx: Float, labelLinePx: Float, stateLinePx: Float): Float =
    blockH + labelGapPx + labelLinePx + stateLinePx

/**
 * 图标块在格内的绘制位置（容器局部 px）：列宽固定为格宽 → 块水平居中在格中心，
 * 位置不再随 label 宽度变化；垂直位置由容器排布基准决定（dock / 拖拽层顶基线，网格均分）。
 */
internal fun iconBlockOrigin(e: SlotEntry, contentH: Float): Offset {
    val top = if (contentAlignmentFor(e.zone, false) == Alignment.TopStart) 0f else (e.h - contentH) / 2f
    return Offset(e.x + (e.w - e.blockW) / 2f, e.y + top)
}

/**
 * 格内容排布基准 —— 两个组件的规则互不干扰：
 * - dock 与根层拖拽层：顶基线一致（块顶边在同一条线上，拖拽层块中心落在指针上）
 * - 网格：保持原有的上下均分（格内居中），行距/列距由 cellH+gapV、cellW+gapH 决定
 * 之前把顶基线规则应用到全部容器，网格内容比格高、从顶部排布后行间距被内容吃掉，
 * 表现就是「仪表盘图标排列紊乱、间距不均匀」。
 */
internal fun contentAlignmentFor(zone: SlotZone, lift: Boolean): Alignment =
    if (zone == SlotZone.GRID && !lift) Alignment.Center else Alignment.TopStart

/** 列宽（px）：可用宽度扣除左右 edge 边距与列间距后均分（列距 = cellW + gapH，左右对称） */
internal fun gridCellWidth(availW: Float, columns: Int, gapH: Float, edge: Float): Float =
    (availW - 2f * edge - gapH * (columns - 1)) / columns

/** 网格格位（px）：行优先均分，列距 = cellW+gapH，行距 = cellH+gapV。 */
internal fun gridCellPos(row: Int, col: Int, cellW: Float, cellH: Float, gapH: Float, gapV: Float): Offset =
    Offset(col * (cellW + gapH), row * (cellH + gapV))

/** 长按意图：时限内没有移动才算长按（移动就是翻页/拖拽意图，不应进入编辑模式） */
internal fun longPressIntent(moved: Boolean, badge: Boolean): Boolean = !moved && !badge

/**
 * 拖拽意图判定：未进编辑态时，时限内的移动是翻页意图，只有长按起拖才算拖拽；
 * 已在编辑态则按下即可起拖（否则「按住 dock 图标拖出去」永远等不到起拖）。
 * 按在 × 上、或落点不在任何图标上，都不算拖拽。返回 null 表示这次移动不是拖拽。
 */
internal fun dragIntent(held: Boolean, editing: Boolean, hit: SlotEntry?, badge: Boolean, moved: Boolean): SlotEntry? =
    if (moved && !badge && hit != null && (held || editing)) hit else null

/**
 * 拖拽意图 + 锁存：起拖后沿用首次被抓取的元素（grabbed）。指针移到空白格、dock 或页预览条
 * 一带时 hit 变 null，若每帧重新命中，整组会在半路冻住、无法向下移动 —— 锁存后任意方向都跟手。
 */
internal fun dragTarget(
    grabbed: SlotEntry?,
    held: Boolean,
    editing: Boolean,
    hit: SlotEntry?,
    badge: Boolean,
    moved: Boolean,
): SlotEntry? = grabbed ?: dragIntent(held, editing, hit, badge, moved)

/**
 * 点击意图判定：按下后没有超过触摸阈值（slop）就直接抬手才算点击。
 * 一旦判定为滑动（超过 slop），抬手不再补发点击 —— 那次手势属于翻页/拖拽意图，
 * 与小米桌面一致：移动超过阈值后不会补发 click。
 * 按在 × 上、落点不在任何图标上、或已在编辑模式，都不算图标点击。
 */
internal fun tapIntent(hit: SlotEntry?, moved: Boolean, badge: Boolean, editing: Boolean): SlotEntry? =
    if (hit != null && !moved && !badge && !editing) hit else null

/** dock 命中（dock 坐标系内）：命中区重叠时取中心最近的槽位 */
internal fun dockHitEntry(entries: List<SlotEntry>, p: Offset): SlotEntry? =
    entries.filter { inside(it, p) }.minByOrNull { abs(p.x - (it.x + it.w / 2f)) }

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

    // base 占用表：判断被挤走的元素能否回到原槽（原槽已被别的块占住就不回退，交给自动排布）
    val baseOcc = HashSet<Long>()
    base.forEach { c ->
        for (r in c.row until c.row + c.item.h) for (cc in c.col until c.col + c.item.w)
            baseOcc.add(r * 64L + cc)
    }
    fun originFree(item: LauncherItem): Boolean {
        if (originSlot < 0) return false
        val row = originSlot / 64
        val col = originSlot % 64
        return blockFits(baseOcc, row, col, item.w, item.h, columns)
    }

    val pinned = ArrayList<LauncherItem>(base.size + 1)
    pinned += dragItem.copy(slot = liveSlot)
    base.forEach { cell ->
        val backToOrigin = occupant != null &&
            itemKey(cell.item) == itemKey(occupant.item) && originFree(cell.item)
        val slot = if (backToOrigin) originSlot else cell.row * 64 + cell.col
        pinned += cell.item.copy(slot = slot)
    }
    return placeCells(pinned, columns, pinFirstId = dragKey)
}

private fun covers(cell: LauncherCell, slot: Int): Boolean {
    val row = slot / 64
    val col = slot % 64
    return row in cell.row until cell.row + cell.item.h && col in cell.col until cell.col + cell.item.w
}

/**
 * 批量选择与聚合（编辑态，小米口径）：点空心圆 = 选中该图标；长按任意已选中图标 = 整组收拢
 * 成一个可拖动整体。收拢用 240ms ease-out，跑完后整组完全跟手（跟手阶段不过动画）；
 * 落点是底部页预览条，落点无效时整组用同一条曲线回到收拢前的原位。
 */
class GroupState {
    val selected = mutableStateListOf<String>()
    /** key → 收拢前该块的左上角（根坐标）：收拢起点，也是回弹落点 */
    val originRoot = mutableMapOf<String, Offset>()
    /** key → 元素本体（已按实际尺寸算过 w/h），聚合后只画块 */
    val items = mutableMapOf<String, LauncherItem>()
    var merged by mutableStateOf(false)
    /** 收拢动画跑完：此后整组完全跟手 */
    var mergeDone by mutableStateOf(false)
    /** 落点无效（没放到页预览条上）：整组回到收拢前的原位 */
    var returning by mutableStateOf(false)
    /** 组中心（根坐标）：收拢阶段停在收拢点，之后跟手 */
    var center by mutableStateOf(Offset.Zero)
    var grab by mutableStateOf(Offset.Zero)
    var anchorKey by mutableStateOf("")
    var anchorSlot by mutableStateOf(-1)
    /** 实时落点：当前指针所在预览图的页 id（空 = 无落点） */
    var targetPage by mutableStateOf("")

    fun toggle(key: String) {
        if (key in selected) selected.remove(key) else selected.add(key)
    }

    /**
     * 收拢后该槽位不再画任何东西：本体由根层整组接管（同一个 IconVisual、原始尺寸），
     * 原位置不保留落点轮廓或占位框。仅选中而未收拢时本体仍画在原槽位里（描边 + 圆形标记）。
     */
    fun hiddenFor(key: String): Boolean = merged && key in selected

    /**
     * 收拢：逐块记录当前绘制位置（与回弹同一口径 —— 网格是格内均分，块顶边不在格顶边），
     * 组中心从长按点起算，所以抬起瞬间整组不跳位。
     */
    fun beginMerge(reg: SlotRegistry, anchorEntry: SlotEntry, pressRoot: Offset) {
        var maxBlock = 0f
        for (k in selected) {
            val e = reg.entryForKey(k) ?: continue
            originRoot[k] = reg.visualPoint(
                reg.originOf(e),
                iconBlockOrigin(e, min(e.blockH + reg.labelH, e.h)),
            )
            items[k] = e.item
            maxBlock = max(maxBlock, if (e.blockW > e.blockH) e.blockW else e.blockH)
        }
        anchorKey = anchorEntry.key
        anchorSlot = anchorEntry.slot
        merged = true
        // 抓取补偿：跟手时定位的是「堆叠中心」，而手指按住的是其中某一块。
        // 若 grab 为 0，被按住的那块被堆叠偏移推开（越靠边缘按偏得越多）—— 表现就是
        // 手指动了、手里那块图标却不在手指下面，即「不跟手」。这里把 anchor 块中心对齐到按下点，
        // 整组跟随时就始终以你按住的那个图标为把手。
        val step = maxBlock * LauncherMetrics.stackStep
        val idx = selected.indexOf(anchorEntry.key).coerceAtLeast(0)
        // 以「实际绘制位置」为准：网格是格内居中，块中心并不在格中心
        val anchorTopLeft = originRoot[anchorEntry.key] ?: reg.visualPoint(
            reg.originOf(anchorEntry),
            iconBlockOrigin(anchorEntry, min(anchorEntry.blockH + reg.labelH, anchorEntry.h)),
        )
        val anchorCenter = anchorTopLeft + Offset(anchorEntry.blockW / 2f, anchorEntry.blockH / 2f)
        grab = anchorCenter - pressRoot - stackOrigin(idx, step)
        center = pressRoot + grab
    }

    /** 堆叠位置：第 i 个块相对组中心的偏移（紧凑重叠，最多 3 列） */
    fun stackOrigin(i: Int, blockPx: Float): Offset {
        val n = selected.size
        val per = min(3, n)
        val stackRows = ceil(n / 3.0).toInt()
        val step = blockPx * 0.66f
        val col = i % 3
        val row = i / 3
        return Offset((col - (per - 1) / 2f) * step, (row - (stackRows - 1) / 2f) * step)
    }

    fun update(pressRoot: Offset, reg: SlotRegistry) {
        center = pressRoot + grab
        targetPage = reg.previewPageAt(pressRoot)
    }

    /** 落点无效：进入回弹阶段，不写入布局 */
    fun snapBack() {
        targetPage = ""
        returning = true
    }

    fun end() {
        merged = false
        mergeDone = false
        returning = false
        center = Offset.Zero
        grab = Offset.Zero
        anchorKey = ""
        anchorSlot = -1
        targetPage = ""
        originRoot.clear()
        items.clear()
    }

    fun clearSelection() {
        selected.clear()
        originRoot.clear()
        items.clear()
    }
}

/**
 * 整组落点（小米口径）：保留选中元素之间的相对排布，落到目标页首个可用区；
 * 整块放不下时按行优先逐格填首个可用区，完全没空间返回 -1（调用方新建页）。
 * [existing] 为目标页已有内容（不含被移动元素），[moved] 已按实际尺寸算过 w/h。
 */
internal fun groupSlots(
    existing: List<LauncherItem>,
    moved: List<LauncherItem>,
    anchorSlot: Int,
    columns: Int,
    rows: Int,
): Map<String, Int> {
    if (moved.isEmpty()) return emptyMap()
    val used = Array(rows) { BooleanArray(columns) }
    existing.forEach { if (it.slot >= 0) markCells(used, it, columns, rows) }
    val rel = moved.map { itemKey(it) to Pair(it.slot / 64 - anchorSlot / 64, it.slot % 64 - anchorSlot % 64) }
    val minR = rel.minOf { it.second.first }
    val minC = rel.minOf { it.second.second }
    // 首个能整块放下的位置（行优先）：相对排布原样保留
    for (r0 in 0 until rows) {
        for (c0 in 0 until columns) {
            if (rel.all { p -> fits(used, p.second.first - minR + r0, p.second.second - minC + c0, byKey(moved, p.first), columns, rows) }) {
                return rel.associate { p ->
                    val item = byKey(moved, p.first)
                    val rr = p.second.first - minR + r0
                    val cc = p.second.second - minC + c0
                    itemKey(item) to rr * 64 + cc
                }
            }
        }
    }
    // 整块放不下（目标页已有内容挡住）：逐格填首个可用区
    return moved.map { item ->
        val slot = firstFree(used, item, columns, rows)
        if (slot >= 0) markCells(used, item.copy(slot = slot), columns, rows)
        itemKey(item) to slot
    }.toMap()
}

private fun byKey(items: List<LauncherItem>, key: String): LauncherItem =
    items.first { itemKey(it) == key }

private fun markCells(used: Array<BooleanArray>, item: LauncherItem, columns: Int, rows: Int) {
    val r = item.slot / 64
    val c = item.slot % 64
    for (rr in r until min(r + item.h, rows)) for (cc in c until min(c + item.w, columns)) used[rr][cc] = true
}

private fun fits(used: Array<BooleanArray>, r: Int, c: Int, item: LauncherItem, columns: Int, rows: Int): Boolean {
    if (r < 0 || c < 0 || r + item.h > rows || c + item.w > columns) return false
    for (rr in r until r + item.h) for (cc in c until c + item.w) if (used[rr][cc]) return false
    return true
}

private fun firstFree(used: Array<BooleanArray>, item: LauncherItem, columns: Int, rows: Int): Int {
    for (r in 0 until rows) for (c in 0 until columns) {
        if (fits(used, r, c, item, columns, rows)) return r * 64 + c
    }
    return -1
}
/** 回弹曲线跟随主题缓动 —— 回弹只要减速收尾，不弹过头 */
internal fun snapBackEasing() = Motion.easing

/**
 * 编辑态进入曲线：MD3 emphasized-decelerating（快起稳收）。
 * 状态层切换 / 转场用它，起步干脆、收尾稳，比 STANDARD 的慢起步更贴合桌面整理手感。
 */
internal fun editEnterEasing(): Easing = Motion.emphasized

/**
 * 编辑态退出曲线：MD3 decelerate（稳起稳收、更快落位）。
 * 退出要利落，不用 emphasized 的强起步，避免「完成」后仍有拖尾感。
 */
internal fun editExitEasing(): Easing = Motion.decelerate

/** 线性插值：过渡期间位置按缓动进度插值，与逐帧布局动画逐帧等价 */
internal fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/**
 * 编辑态过渡是否进行中 —— 以「进度是否到达目标」判定，不能用 Animatable.isRunning：
 * editing 翻转的那一帧 animateTo 还没启动（isRunning 仍为 false），若据此关闭补偿，
 * padding 已瞬间切换而视觉没跟上 → 图标先跳到终点、下一帧又弹回起点 = 闪烁。
 * editT 首帧仍是旧值、末帧精确等于目标（Animatable 保证），因此这个判定首帧即进入过渡、
 * 末帧即退出过渡，与 effect 调度时序无关。
 */
internal fun editTransitioning(editT: Float, editing: Boolean): Boolean =
    editT != (if (editing) 1f else 0f)

/**
 * 编辑态视觉格高（GPU 插值，不触发 layout）：静态格高 [cellHpx] 是 editing 终态的固化值
 * （padding 在翻转瞬间切换一次），[reserveStep] 是上下留白摊到每行的高度差。
 * 以 editT∈[0,1] 作唯一形态因子（0=非编辑形态，1=编辑形态，与进出方向无关）：
 * - 进入（editing=true）：cellHEdit=cellHpx，editT=0 时回退到更大的非编辑格高，=1 收敛到静态值；
 * - 退出（editing=false）：cellHpx 已是非编辑格高，cellHEdit=cellHpx-reserveStep，
 *   editT=1 时呈现更小的编辑格高，=0 收敛到静态值。
 * 两端都精确等于 cellHpx（delta=0），无需额外门控，首帧即正确补偿。
 */
internal fun editVisualCellH(cellHpx: Float, reserveStep: Float, editT: Float, editing: Boolean): Float {
    val cellHEdit = if (editing) cellHpx else cellHpx - reserveStep
    return cellHEdit + reserveStep * (1f - editT)
}

/** 页面内容纵向补偿：抵消顶部 padding 的瞬间切换。进入 -topPx×(1-editT)，退出 +topPx×editT，两端归零 */
internal fun editContentDY(topPx: Float, editT: Float, editing: Boolean): Float =
    if (editing) -topPx * (1f - editT) else topPx * editT

/** dock 行纵向补偿：抵消底部留白的瞬间切换。进入 +stripPx×(1-editT)，退出 -stripPx×editT，两端归零 */
internal fun editDockDY(stripPx: Float, editT: Float, editing: Boolean): Float =
    if (editing) stripPx * (1f - editT) else -stripPx * editT

/**
 * 编辑模式过渡的槽位位移（GPU 平移）：格高不能逐帧变化（那是 layout），所以按块中心表达 ——
 * 块中心 = 格中心 + 行距变化，与原来的逐帧布局动画逐帧等价（t=0 就是进入编辑前的那一帧，
 * t=1 就是新布局）。块尺寸保持固化值：多格 widget 的尺寸在切换瞬间即为最终值（尺寸无法 GPU
 * 插值），但中心路径逐帧一致；单格图标完全一致。
 */
fun editSlotDelta(row: Int, cells: Int, cellHStatic: Float, cellHVisual: Float): Offset =
    Offset(0f, (cellHVisual - cellHStatic) * (row + cells / 2f))

/** 单个槽位：同一个图标组件 + 让位动画（跨槽平滑移动，松手即落位，不回弹） */
@Composable
internal fun AnimatedSlot(
    entry: SlotEntry,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    selected: Boolean = false,
    transitioning: Boolean = false,
    onRemoteKey: (cn.stickykee.nativeapp.common.model.RemoteKey) -> Unit = {},
    onRegisterRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit = { _, _, _ -> },
) {
    val m = LauncherMetrics
    // spec 必须 remember：每次重组都新建 spring 实例，逐帧重组时是纯分配压力
    val spec = remember { spring<Float>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.3f) }
    // 过渡阶段用 snap：弹簧不再逐帧追逐逐帧变化的目标（慢半拍 + 每帧重启动），
    // 位置就是传进来的视觉槽位值；过渡结束切回 spring 时值已在目标上，收尾无跳变
    val holdSpec = remember { snap<Float>() }
    key(entry.key) {
        val ax by animateFloatAsState(entry.x, if (transitioning) holdSpec else spec, label = "slotX")
        val ay by animateFloatAsState(entry.y, if (transitioning) holdSpec else spec, label = "slotY")
        val pos = Offset(ax, ay)
        LauncherIcon(entry, entities, now, canvas, cardOf, editing, 0f, pos, selected = selected, onRemoteKey = onRemoteKey, onRegisterRect = onRegisterRect)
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
    dockDelta: Float,
    transitioning: Boolean,
    dragKey: String?,
    group: GroupState,
    onRemoteKey: (cn.stickykee.nativeapp.common.model.RemoteKey) -> Unit = {},
) {
    val m = LauncherMetrics
    val d = LocalDensity.current
    // Dock 使用自身固定行高，不能读取网格 cellH：网格可用高度又依赖 Dock 高度，
    // 二者互相读取会在返回首页时形成组合期反馈，导致 Dock 上下跳动并停在错位状态。
    val cellHpx = with(d) { m.dockHeight.toPx() }
    val tilePx = if (reg.tile > 0f) reg.tile else with(d) { m.tile.toPx() }
    val gapPx = if (reg.gapH > 0f) reg.gapH else with(d) { m.gapH.toPx() }
    // dockSlotXs 已按图标块均分并居中；槽宽若再套网格 cellW，LauncherIcon 会在宽槽内
    // 二次居中，使整排右移 (cellW - tile) / 2。槽宽与图标块同宽，视觉中心和拖拽中心才一致。
    val hitW = tilePx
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
                // 单图标拖拽：原槽位留落点轮廓；整组：原槽位什么都不画（本体由根层整组接管）
                ghost = key == dragKey,
                hidden = group.hiddenFor(key),
            )
        }
        reg.dockEntries = entries
        // v2：dock 底板（纯绘制，不参与命中/布局/拖拽落点）—— 一排图标浮在一块柔光板上，
        // 与网格区分「常驻区 / 可拖放区」，视觉上不再是一排悬空图标。
        val palette = LocalPalette.current
        val boardPad = with(d) { 10.dp.toPx() }
        val boardLeft = (xs.minOrNull() ?: 0f) - boardPad
        val boardRight = (xs.maxOrNull() ?: 0f) + tilePx + boardPad
        val boardH = cellHpx - with(d) { 6.dp.toPx() }
        val boardTop = with(d) { 3.dp.toPx() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                // dock 行过渡只走 GPU 平移（dock 高度是固定值，整行位置随进度线性插值）
                .graphicsLayer { translationY = dockDelta }
                .drawBehind {
                    if (entries.isNotEmpty() && boardRight > boardLeft) {
                        drawRoundRect(
                            color = palette.cardBg.copy(alpha = 0.42f),
                            topLeft = Offset(boardLeft, boardTop),
                            size = Size(boardRight - boardLeft, boardH),
                            cornerRadius = CornerRadius(boardH / 2f),
                        )
                    }
                }
                .onGloballyPositioned { coords -> reg.dockOrigin = coords.positionInRoot() },
            contentAlignment = Alignment.TopStart,
        ) {
            entries.forEach { AnimatedSlot(it, entities, now, canvas, cardOf, editing, it.key in group.selected, transitioning = transitioning, onRemoteKey = onRemoteKey) }
        }
    }
}
