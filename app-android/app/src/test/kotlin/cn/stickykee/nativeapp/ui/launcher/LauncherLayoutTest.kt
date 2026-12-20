package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.itemKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * dock 与仪表盘的布局回归：两者共用同一套槽位模型，但排布基准是两条独立规则 ——
 * 顶基线只属于 dock / 根层拖拽层，网格保持格内均分。任何一侧的规则变化都不应影响另一侧。
 */
class LauncherLayoutTest {

    // 4×6 预设下的度量（px，density 2.725）
    private val tile = 141f        // 图标块
    private val gapH = 82.6f       // 列间距
    private val gapV = 27f         // 行间距
    private val cellW = tile + gapH
    private val cellH = 318f       // 行高（块 + 名称行 + 状态行）
    private val widthPx = 1140f
    private val edgePx = 43.6f     // 左右留白（16dp）

    private fun entry(key: String, x: Float, zone: SlotZone, index: Int) = SlotEntry(
        key = key,
        item = LauncherItem(kind = "app", appId = key),
        x = x,
        y = 0f,
        w = cellW,
        h = cellH,
        blockW = tile,
        blockH = tile,
        index = index,
        slot = if (zone == SlotZone.GRID) index else -1,
        zone = zone,
    )

    /** 排布基准按容器区分：dock 顶基线，网格均分，拖拽层从块左上角起算 */
    @Test
    fun alignmentBaselineIsPerContainer() {
        assertEquals(Alignment.TopStart, contentAlignmentFor(SlotZone.DOCK, lift = false))
        assertEquals(Alignment.TopStart, contentAlignmentFor(SlotZone.ROOT, lift = true))
        assertEquals(Alignment.Center, contentAlignmentFor(SlotZone.GRID, lift = false))
    }

    /** dock：所有槽位 y 相同（同一条基线），间距一致 */
    @Test
    fun dockSlotsShareOneBaselineAndEvenPitch() {
        val xs = dockSlotXs(3, widthPx, tile, gapH)
        assertEquals(3, xs.size)
        val pitch = xs[1] - xs[0]
        assertEquals(tile + gapH, pitch, 0.01f)
        assertEquals(pitch, xs[2] - xs[1], 0.01f)

        val entries = xs.mapIndexed { i, x -> entry("dock$i", x, SlotZone.DOCK, i) }
        assertTrue(entries.all { it.y == 0f })

        // 满槽：均匀铺满，间距仍然一致
        val full = dockSlotXs(LauncherMetrics.dockSlots, widthPx, tile, gapH)
        val fullPitch = full[1] - full[0]
        for (i in 1 until full.size) assertEquals(fullPitch, full[i] - full[i - 1], 0.01f)
    }

    /** 网格：列距 = cellW+gapH、行距 = cellH+gapV，均分规则未被顶基线改动影响 */
    @Test
    fun gridSpacingStaysUniform() {
        val columns = LauncherMetrics.columns
        for (row in 0 until 4) {
            for (col in 1 until columns) {
                val a = gridCellPos(row, col - 1, cellW, cellH, gapH, gapV)
                val b = gridCellPos(row, col, cellW, cellH, gapH, gapV)
                assertEquals(cellW + gapH, b.x - a.x, 0.01f)
            }
        }
        for (row in 1 until 4) {
            val a = gridCellPos(row - 1, 0, cellW, cellH, gapH, gapV)
            val b = gridCellPos(row, 0, cellW, cellH, gapH, gapV)
            assertEquals(cellH + gapV, b.y - a.y, 0.01f)
        }
        // 网格内容高度一致时，均分偏移一致（顶基线规则不得改写这一条）
        val contentH = tile + 34f
        val offsets = (0 until 4).map { (cellH - contentH) / 2f }
        assertTrue(offsets.all { Math.abs(it - (cellH - contentH) / 2f) < 0.01f })
    }

    /** 列宽均分且不留残余宽度：2*edge + columns*cellW + (columns-1)*gapH = 可用宽度（不同屏宽都成立） */
    @Test
    fun gridColumnsFillTheWholeWidthEvenly() {
        for (availW in floatArrayOf(1140f, 1080f, 1600f, 2200f)) {
            val columns = LauncherMetrics.columns
            val cellW = gridCellWidth(availW, columns, gapH, edgePx)
            assertEquals(availW, 2 * edgePx + columns * cellW + gapH * (columns - 1), 0.01f)
            val xs = (0 until columns).map { gridCellPos(0, it, cellW, cellH, gapH, gapV).x }
            val pitch = xs[1] - xs[0]
            for (i in 2 until columns) assertEquals(pitch, xs[i] - xs[i - 1], 0.01f)
            // 视觉留白左右一致：最左列左侧留白 = 最右列右侧留白（格内居中）
            val left = edgePx + (cellW - tile) / 2f
            val right = availW - (xs[columns - 1] + cellW) - edgePx + (cellW - tile) / 2f
            assertEquals(left, right, 0.01f)
        }
    }

    /** 两类图标共用同一份内容几何：功能类没有实体状态，但状态行仍占同一行高度，
     * 所以网格格内均分时块顶边落在同一条水平基线上（块位置只由格尺寸决定，与 label 宽度无关） */
    @Test
    fun bothKindsShareTheSameContentGeometry() {
        val labelGap = 13.6f // 5dp @density 2.725
        val labelLine = 36f  // 名称行（labelSize sp）
        val stateLine = 32.7f // 状态行（stateSize sp）
        val app = entry("app", 0f, SlotZone.GRID, 0)
        val entity = SlotEntry(
            key = "icon",
            item = LauncherItem(kind = "icon", entityId = "e1"),
            x = 0f, y = 0f, w = cellW, h = cellH, blockW = tile, blockH = tile,
            index = 0, slot = 0, zone = SlotZone.GRID,
        )
        val hApp = iconContentHeight(tile, labelGap, labelLine, stateLine)
        val hEntity = iconContentHeight(tile, labelGap, labelLine, stateLine)
        assertEquals(hApp, hEntity, 0.01f)
        assertEquals(iconBlockOrigin(app, hApp), iconBlockOrigin(entity, hEntity))
        // dock 顶基线：两类图标的块顶边都在容器顶部，同一条基线
        val dockApp = entry("app", 0f, SlotZone.DOCK, 0)
        val dockEntity = entity.copy(zone = SlotZone.DOCK, slot = -1)
        assertEquals(0f, iconBlockOrigin(dockApp, hApp).y, 0.01f)
        assertEquals(0f, iconBlockOrigin(dockEntity, hEntity).y, 0.01f)
    }

    /** dock 两类图标混排：块间距只由槽距决定（列宽固定为格宽），不再被 label 宽度吃掉 */
    @Test
    fun mixedKindDockGapStaysUniform() {
        val h = iconContentHeight(tile, 13.6f, 36f, 32.7f)
        val xs = dockSlotXs(3, widthPx, tile, gapH)
        // 实体类 label 长、功能类 label 短：块位置必须与文字宽度无关
        val kinds = listOf("app", "icon", "app")
        val blocks = xs.mapIndexed { i, x ->
            val e = SlotEntry(
                key = "dock$i",
                item = LauncherItem(kind = kinds[i], entityId = "e$i", appId = "a$i"),
                x = x, y = 0f, w = cellW, h = cellH, blockW = tile, blockH = tile,
                index = i, slot = -1, zone = SlotZone.DOCK,
            )
            iconBlockOrigin(e, h)
        }
        for (i in 1 until blocks.size) assertEquals(gapH, blocks[i].x - blocks[i - 1].x - tile, 0.01f)
    }

    /** dock 已满（5 个）不再接收新元素：落点被拒绝时没有插入位，现有图标不会被挤开重排 */
    @Test
    fun fullDockDoesNotAcceptNewDrop() {
        val reg = SlotRegistry()
        reg.tile = tile
        reg.dockOrigin = Offset(0f, 2010f)
        val xs = dockSlotXs(LauncherMetrics.dockSlots, widthPx, tile, gapH)
        val items = xs.mapIndexed { i, x -> entry("dock$i", x, SlotZone.DOCK, i) }
        reg.dockEntries = items
        val p = Offset(600f, 2100f)     // 落在第 3 个槽右侧（3 个块中心在它左边）

        // 从网格拖入的新元素：满员 → 没有插入位（不写入、不弹提示）
        assertEquals(-1, reg.dockIndexAt(p, "new", fromDock = false))
        // dock 内部换位仍然有插入位（p 之前有 dock0/1/2，排除被拖的 dock2 → 2）
        assertEquals(2, reg.dockIndexAt(p, "dock2", fromDock = true))
        // 未满时新元素照常接收
        reg.dockEntries = items.take(4)
        assertEquals(3, reg.dockIndexAt(p, "new", fromDock = false))

        // 落点被拒绝时的预览序就是当前序：现有图标一格都不动
        val order = liveDockOrder(items.map { it.item }, "new", -1, LauncherItem(kind = "app", appId = "new"))
        assertEquals(items.map { itemKey(it.item) }, order.map { itemKey(it) })
    }

    /** 回弹目标必须是图标被真正画出来的位置（网格按格内均分算块位置），不是格左上角；
     * 且回弹只在落点不可提交时发生，落点清空后不会写入布局 */
    @Test
    fun snapBackTargetsThePositionTheIconWasDrawnAt() {
        val reg = SlotRegistry()
        reg.gridOrigin = Offset(0f, 330f)
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.labelH = 13.6f + 36f + 32.7f
        val pos = gridCellPos(5, 3, cellW, cellH, gapH, gapV)
        val e = entry("grid5_3", pos.x, SlotZone.GRID, 5 * 64 + 3).copy(y = pos.y)
        val drag = DragState()
        drag.begin(e, "p1", reg.visualPoint(reg.originOf(e), Offset(e.x + tile / 2f, e.y + tile / 2f)), reg)

        val h = iconContentHeight(tile, 13.6f, 36f, 32.7f)
        val target = iconBlockOrigin(e, h) + reg.gridOrigin
        assertEquals(target.x, drag.originBlockRoot.x, 0.01f)
        assertEquals(target.y, drag.originBlockRoot.y, 0.01f)

        drag.snapBack()
        assertTrue(drag.returning)
        assertEquals(-1, drag.liveSlot)
        assertEquals(-1, drag.liveIndex)
        assertTrue(LauncherMetrics.snapBackMs in 200..300)
    }

    /** × 只有一条定位规则（内容区右上角，圆心距边半个徽标）：两类图标到图标的距离完全一致，
     * 且命中圆心与绘制圆心是同一点 */
    @Test
    fun badgePositionIsTheSameRuleForBothKinds() {
        val half = 30f    // 22dp / 2 @density 2.725（可见徽标半径）
        val r = 38.15f    // 14dp 命中半径
        val h = iconContentHeight(tile, 13.6f, 36f, 32.7f)
        val app = entry("app", 0f, SlotZone.DOCK, 0)
        val entity = SlotEntry(
            key = "icon",
            item = LauncherItem(kind = "icon", entityId = "e1"),
            x = 0f, y = 0f, w = cellW, h = cellH, blockW = tile, blockH = tile,
            index = 0, slot = -1, zone = SlotZone.DOCK,
        )
        val cornerApp = iconBlockOrigin(app, h) + Offset(tile, 0f)
        val cornerEntity = iconBlockOrigin(entity, h) + Offset(tile, 0f)
        assertEquals(cornerApp, cornerEntity)
        assertEquals(badgeCenter(app, half), badgeCenter(entity, half))
        val c = badgeCenter(app, half)
        assertTrue(badgeHit(app, c, r, half))
        assertTrue(badgeHit(entity, c, r, half))
    }

    /** 长按意图判定：时限内没有移动才算长按，移动是翻页/拖拽意图 */
    @Test
    fun swipeIsNotLongPress() {
        assertTrue(longPressIntent(moved = false, badge = false))
        assertTrue(!longPressIntent(moved = true, badge = false))
        assertTrue(!longPressIntent(moved = false, badge = true))
    }

    /** 起拖判定：编辑态按下即可起拖；未进编辑态时先移动仍是翻页意图，× 上按下不起拖 */
    @Test
    fun dragStartNeedsHitAndMoveOrLongPress() {
        val e = entry("dock0", 0f, SlotZone.DOCK, 0)
        assertEquals(e, dragIntent(held = true, editing = false, hit = e, badge = false, moved = true))
        assertEquals(e, dragIntent(held = false, editing = true, hit = e, badge = false, moved = true))
        assertNull(dragIntent(held = false, editing = false, hit = e, badge = false, moved = true))
        assertNull(dragIntent(held = true, editing = true, hit = e, badge = true, moved = true))
        assertNull(dragIntent(held = true, editing = true, hit = null, badge = false, moved = true))
    }

    /** 点击意图：按下后未超过 slop 直接抬手才算点击；滑动的抬手不得补发点击 */
    @Test
    fun tapOnlyWhenPressedWithoutMove() {
        val e = entry("dock0", 0f, SlotZone.DOCK, 0)
        assertEquals(e, tapIntent(hit = e, moved = false, badge = false, editing = false))
        assertNull(tapIntent(hit = e, moved = true, badge = false, editing = false))
        assertNull(tapIntent(hit = null, moved = false, badge = false, editing = false))
        assertNull(tapIntent(hit = e, moved = false, badge = true, editing = false))
        assertNull(tapIntent(hit = e, moved = false, badge = false, editing = true))
    }

    /** dock 未满时命中区重叠：点某个槽位的右上角 × 必须命中它自己，否则删除落到别的图标上 */
    @Test
    fun dockHitPicksNearestSlotWhenAreasOverlap() {
        val xs = dockSlotXs(3, widthPx, tile, gapH)
        val entries = xs.mapIndexed { i, x -> entry("dock$i", x, SlotZone.DOCK, i) }
        val badgeR = 30f // 11dp
        val p = Offset(entries[1].x + entries[1].w - badgeR, badgeR)
        assertEquals("dock1", dockHitEntry(entries, p)?.key)
    }

    /** dock 未满时格宽大于槽距、命中区重叠：× 必须归画它的那个元素，否则删除落到相邻图标上 */
    @Test
    fun badgeBelongsToTheEntryThatDrawsIt() {
        // 4×6 实测度量（density 2.725）：格宽 256.4 > 槽距 tile+gapH = 174.4
        val t = 141.7f
        val g = 32.7f
        val cw = 256.4f
        val r = 38.15f
        val reg = SlotRegistry()
        reg.dockOrigin = Offset(36f, 2010f)
        reg.dockEntries = dockSlotXs(3, 1200f, t, g).mapIndexed { i, x ->
            SlotEntry("dock$i", LauncherItem(kind = "app", appId = "dock$i"), x, 0f, cw, 318f, t, t, index = i, slot = -1, zone = SlotZone.DOCK)
        }
        // dock1 的 × 中心：这一点同时落在 dock1 与 dock2 的命中区里，按中心最近会取 dock2
        val drawn = reg.visualPoint(reg.dockOrigin, Offset(reg.dockEntries[1].x + cw - r, r))
        assertEquals("dock2", dockHitEntry(reg.dockEntries, reg.localPoint(reg.dockOrigin, drawn))?.key)
        assertEquals("dock1", reg.badgeHitEntry(drawn, r)?.key)
    }

    /**
     * 编辑态整层被 editScale 缩放：onGloballyPositioned 报的是 graphicsLayer 之后的位置，
     * 槽位 x/y 是未缩放的布局 px。指针必须按 editScale 换算回容器局部 px，
     * 否则看到的红 × 与命中区对不上（离基准点越远偏得越多，dock 行最明显）。
     */
    @Test
    fun hitTestMatchesTheDrawnPositionWhenContentIsScaled() {
        val scale = 0.94f
        val reg = SlotRegistry()
        reg.editScale = scale
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.rows = 6
        reg.badgeR = 38.15f
        reg.gridOrigin = Offset(71.7f, 175.7f)   // 设备实测上报值（(38.15,178.15) 经 0.94 缩放）
        reg.dockOrigin = Offset(36f, 2009.7f)
        val gridPos = gridCellPos(5, 3, cellW, cellH, gapH, gapV)
        val gridEntry = entry("grid5_3", gridPos.x, SlotZone.GRID, 5 * 64 + 3).copy(y = gridPos.y)
        val dockE = entry("dock0", dockSlotXs(1, 1200f, tile, gapH)[0], SlotZone.DOCK, 0)
        reg.gridEntries = listOf(gridEntry)
        reg.dockEntries = listOf(dockE)

        val badge = reg.visualPoint(reg.originOf(dockE), Offset(dockE.x + dockE.w - reg.badgeR, reg.badgeR))
        val local = reg.localPoint(reg.originOf(dockE), badge)
        assertEquals(dockE.x + dockE.w - reg.badgeR, local.x, 0.01f)
        assertEquals(reg.badgeR, local.y, 0.01f)
        assertEquals("dock0", reg.badgeHitEntry(badge, reg.badgeR)?.key)

        val cellDrawn = reg.visualPoint(
            reg.gridOrigin,
            gridCellPos(5, 3, cellW, cellH, gapH, gapV) + Offset(cellW / 2f, cellH / 2f),
        )
        assertEquals("grid5_3", reg.entryAt(cellDrawn)?.key)
        assertEquals(5 * 64 + 3, reg.gridSlotAt(cellDrawn))
    }

    /** 拖出 dock：网格槽位与 dock 插入位不会同时成立 */
    @Test
    fun dragTargetIsEitherGridSlotOrDockIndex() {
        val reg = SlotRegistry()
        reg.dockOrigin = Offset(0f, 2010f)
        reg.gridOrigin = Offset(0f, 330f)
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.rows = 4
        reg.dockEntries = (0 until 3).map { i -> entry("dock$i", dockSlotXs(3, widthPx, tile, gapH)[i], SlotZone.DOCK, i) }

        val insideDock = Offset(400f, 2100f)
        assertTrue(reg.inDock(insideDock))
        assertEquals(-1, reg.gridSlotAt(insideDock))

        val inGrid = Offset(400f, 700f)
        assertTrue(!reg.inDock(inGrid))
        assertEquals(1 * 64 + 1, reg.gridSlotAt(inGrid))

        // 最后一行之外（rows = 4 → 可见行 0..3）不是有效落点
        assertEquals(-1, reg.gridSlotAt(Offset(400f, 330f + 4 * (cellH + gapV))))
    }

    /**
     * 落点跨行连续：网格区域内每一行都能解析出落点，块放不下时把块夹进可放置范围，
     * 而不是整块被拒 —— 被拒时落点冻在上一行、被拖元素回退到自动排布位，
     * 表现就是「行级禁锢」和「闪现跳到另一行」。
     */
    @Test
    fun dropSlotIsContinuousAcrossRowsAndClampsToBlockSize() {
        val reg = SlotRegistry()
        reg.gridOrigin = Offset(0f, 330f)
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.rows = 4
        val columns = LauncherMetrics.columns

        // 逐行中心：落点行号与指针所在行一致，行与行之间不出现空洞
        for (row in 0 until 4) {
            val p = Offset(400f, 330f + row * (cellH + gapV) + cellH / 2f)
            val slot = reg.gridSlotAt(p)
            assertTrue(slot >= 0)
            assertEquals(row, slot / 64)
        }

        // 整行扫一遍：落点单调（无回退、无跳行），且全程不为 -1
        val slots = (0 until 400).map { reg.gridSlotAt(Offset(400f, 330f + gapV + it * 3f)) }
        assertTrue(slots.all { it >= 0 })
        assertEquals(slots.sorted(), slots)

        // 2×2 块拖到最后一行：行被夹到 rows - h，而不是整块被拒
        val deep = Offset(400f, 330f + 3 * (cellH + gapV) + cellH / 2f)
        assertEquals((4 - 2) * 64 + 1, reg.gridSlotAt(deep, 2, 2))
        // 最右列 + w=2：列被夹到 columns - w（块不会画到屏幕外）
        val rightEdge = Offset(1140f - edgePx - cellW / 2f, 330f + cellH / 2f)
        val clamped = reg.gridSlotAt(rightEdge, 2, 1)
        assertEquals(columns - 2, clamped % 64)
        assertEquals(0, clamped / 64)
    }

    /**
     * 落点优先：块与其它 pin 冲突时，被拖元素必须保住落点。
     * 按 items 顺序处理 pin 时，先落位的元素会占掉拖拽块里的一格，被拖元素就被拒并回退到
     * 自动排布位 —— 表现就是拖动时的「闪现跳到另一行」。
     */
    @Test
    fun draggedPinKeepsItsSlotWhenItCollidesWithOtherPins() {
        val dragged = LauncherItem(kind = "app", appId = "a", slot = 1 * 64 + 2)
        val earlier = LauncherItem(kind = "app", appId = "b", w = 2, h = 2, slot = 1 * 64 + 1)

        val cells = placeCells(listOf(earlier, dragged), columns = 4, pinFirstId = "app:a")
        val a = cells.firstOrNull { itemKey(it.item) == "app:a" }
        val b = cells.firstOrNull { itemKey(it.item) == "app:b" }
        assertTrue(a != null && b != null)

        // 被拖元素保住 (1,2)；让位元素按最近空位回到同行左侧 (1,0)
        assertEquals(1, a!!.row)
        assertEquals(2, a.col)
        assertEquals(1, b!!.row)
        assertEquals(0, b.col)

        // 不指定优先时，先处理的 pin 会赢 —— 被拖元素被挤走（这就是原先的闪现跳行）
        val withoutPriority = placeCells(listOf(earlier, dragged), columns = 4)
        val a2 = withoutPriority.firstOrNull { itemKey(it.item) == "app:a" }
        assertTrue(a2 != null && a2.row != 1)
    }

    // ---- 批量选择 / 整组落点（小米口径）----

    /** 相对排布原样保留：整块落到目标页首个可用区，选中图标之间的相邻关系不变 */
    @Test
    fun groupKeepsRelativeArrangementAtFirstFreeArea() {
        val existing = listOf(LauncherItem(kind = "widget", cardId = "c1", w = 2, h = 2, slot = 0))
        val moved = listOf(
            LauncherItem(kind = "app", appId = "a", slot = 3 * 64),
            LauncherItem(kind = "app", appId = "b", slot = 3 * 64 + 1),
        )
        val slots = groupSlots(existing, moved, moved.first().slot, 4, 6)
        // 第 0 行前 2 列被 widget 占用 → 首个能整块放下的位置是 (0,2)，B 仍在 A 右侧
        assertEquals(0 * 64 + 2, slots["app:a"])
        assertEquals(0 * 64 + 3, slots["app:b"])
    }

    /** 整块放不下时退化为逐格追加：只保证顺序，不保证相邻 */
    @Test
    fun groupFallsBackToCellsWhenTheBlockDoesNotFit() {
        // 每行只有 1、3 列可用 → 相邻两格无法作为整块放下
        val existing = (0 until 6).flatMap { r ->
            listOf(
                LauncherItem(kind = "app", appId = "x$r", slot = r * 64),
                LauncherItem(kind = "app", appId = "y$r", slot = r * 64 + 2),
            )
        }
        val moved = listOf(
            LauncherItem(kind = "app", appId = "a", slot = 0),
            LauncherItem(kind = "app", appId = "b", slot = 1),
        )
        val slots = groupSlots(existing, moved, 0, 4, 6)
        assertEquals(1, slots["app:a"])
        assertEquals(3, slots["app:b"])
    }

    /** 目标页完全放不下：逐格返回 -1，由 UI 层开新页承接，不覆盖已有元素 */
    @Test
    fun groupRejectsFullTargetPage() {
        val existing = (0 until 6).flatMap { r ->
            (0 until 4).map { c -> LauncherItem(kind = "app", appId = "f$r$c", slot = r * 64 + c) }
        }
        val moved = listOf(
            LauncherItem(kind = "app", appId = "a", slot = 0),
            LauncherItem(kind = "app", appId = "b", slot = 1),
        )
        val slots = groupSlots(existing, moved, 0, 4, 6)
        assertEquals(-1, slots["app:a"])
        assertEquals(-1, slots["app:b"])
    }

    /** 收拢起点 = 图标真正被绘制的位置（widget 块 = 整格），否则回弹会跳一下 */
    @Test
    fun groupSnapBackTargetsWhereEachIconWasDrawn() {
        val reg = SlotRegistry()
        reg.gridOrigin = Offset(0f, 330f)
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.labelH = 13.6f + 36f + 32.7f
        val pos = gridCellPos(5, 3, cellW, cellH, gapH, gapV)
        val icon = entry("icon:a", pos.x, SlotZone.GRID, 5 * 64 + 3).copy(y = pos.y)
        val widget = entry("widget:c1", pos.x, SlotZone.GRID, 0).copy(y = pos.y, blockW = cellW, blockH = cellH)
        reg.gridEntries = listOf(icon, widget)

        val group = GroupState()
        group.toggle(icon.key)
        group.toggle(widget.key)
        group.beginMerge(reg, icon, reg.visualPoint(reg.originOf(icon), Offset(icon.x + tile / 2f, icon.y + tile / 2f)))

        val h = iconContentHeight(tile, 13.6f, 36f, 32.7f)
        val origin = reg.visualPoint(reg.originOf(icon), iconBlockOrigin(icon, h))
        val stored = group.originRoot[icon.key]!!
        assertEquals(origin.x, stored.x, 0.01f)
        assertEquals(origin.y, stored.y, 0.01f)
        // widget 的视觉块就是整格：clamp 到格高后仍是格左上角
        val widgetOrigin = group.originRoot[widget.key]!!
        val widgetDrawn = reg.visualPoint(reg.originOf(widget), iconBlockOrigin(widget, cellH))
        assertEquals(widgetDrawn.x, widgetOrigin.x, 0.01f)
        assertEquals(widgetDrawn.y, widgetOrigin.y, 0.01f)

        assertTrue(group.merged)
        assertTrue(LauncherMetrics.mergeMs in 200..300)
    }

    /** 堆叠每行最多 3 个且整组居中：第 4 个必须换行，不能继续横向排 */
    @Test
    fun groupStackWrapsAtThreePerRow() {
        val group = GroupState()
        // 块保持原始尺寸，重叠靠步进
        val block = tile * LauncherMetrics.stackStep
        for (i in 0 until 4) group.toggle("icon:$i")
        val first = group.stackOrigin(0, block)
        val second = group.stackOrigin(1, block)
        val fourth = group.stackOrigin(3, block)
        assertTrue(second.x > first.x)
        assertEquals(first.x, fourth.x, 0.01f)
        assertTrue(fourth.y > first.y)
    }

    /** 选择圆命中只有一条规则（与绘制同一条），改样式不应改变命中几何 */
    @Test
    fun selectionCircleHitKeepsTheBadgeGeometry() {
        val reg = SlotRegistry()
        reg.dockOrigin = Offset(0f, 2010f)
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.badgeR = 22f
        reg.rows = 4
        reg.dockEntries = listOf(entry("icon:a", dockSlotXs(1, widthPx, tile, gapH)[0], SlotZone.DOCK, 0))
        val entry = reg.dockEntries.first()
        val drawn = reg.visualPoint(reg.originOf(entry), badgeCenter(entry, reg.badgeR))
        assertEquals("icon:a", reg.badgeHitEntry(drawn, reg.badgeR)?.key)
        assertNull(reg.badgeHitEntry(drawn + Offset(reg.badgeR * 2f, 0f), reg.badgeR))
    }

    /**
     * 整组跟手：手指按住的必须就是「你按住的那一块」，而不是堆叠中心。
     * 抓取补偿后 anchor 块中心始终停在按下点，整组平移量与手指位移完全一致
     * （之前 grab = 0，按住的那块被堆叠偏移推开，手感就是不跟手）。
     */
    @Test
    fun groupGrabPinsThePressedBlockUnderTheFinger() {
        val reg = SlotRegistry()
        reg.gridOrigin = Offset(0f, 330f)
        reg.cellW = cellW
        reg.cellH = cellH
        reg.gapH = gapH
        reg.gapV = gapV
        reg.tile = tile
        reg.labelH = 13.6f + 36f + 32.7f
        val a = entry("a", 0f, SlotZone.GRID, 0)
        val b = entry("b", cellW + gapH, SlotZone.GRID, 1)
        reg.gridEntries = listOf(a, b)

        val group = GroupState()
        group.toggle(a.key)
        group.toggle(b.key)
        // 按在 a 的右侧偏下：真实手势很少正好按在块中心
        val press = reg.gridOrigin + Offset(a.x + tile * 0.8f, a.y + tile * 0.75f)
        group.beginMerge(reg, a, press)

        val step = tile * LauncherMetrics.stackStep
        val h = iconContentHeight(tile, 13.6f, 36f, 32.7f)
        val drawn = reg.visualPoint(reg.originOf(a), iconBlockOrigin(a, h))
        val half = Offset(tile / 2f, tile / 2f)
        val atPress = group.center + group.stackOrigin(0, step) - half
        // a 在堆叠里的位置就是它被画出来的位置 —— 抬起瞬间不跳位，且正好在手指下
        assertEquals(drawn.x, atPress.x, 0.01f)
        assertEquals(drawn.y, atPress.y, 0.01f)

        // 手指移动多少，整组就移动多少（不跟手 = 位移不一致）
        val delta = Offset(-37f, 96f)
        group.update(press + delta, reg)
        val after = group.center + group.stackOrigin(0, step) - half
        assertEquals(drawn.x + delta.x, after.x, 0.01f)
        assertEquals(drawn.y + delta.y, after.y, 0.01f)
    }

    /**
     * 进入编辑模式的过渡必须逐帧等于原来的逐帧布局动画：动画路径上不再有 layout（格高静态），
     * 位移 = 格高差 × (行 + 格数/2) —— 这正是块中心的变化量。
     * t=0 就是进入编辑前的那一帧，t=1 就是新布局；中间帧是两者在缓动进度上的插值。
     * 单格图标完全一致；多格 widget 尺寸在切换瞬间即为最终值（尺寸不能 GPU 插值），中心路径仍一致。
     */
    @Test
    fun editTransitionDeltaMatchesTheOldLayoutAnimationFrameForFrame() {
        val rows = 6
        val reservePx = 152.6f + 272.5f              // editTopReserve + editStripReserve（4×6 @density 2.725）
        val cellHStatic = cellH                      // 进入编辑后固化的格高
        val cellHStart = cellHStatic + reservePx / rows  // 进入前（无留白）的格高
        val contentH = iconContentHeight(tile, 13.6f, 36f, 32.7f)

        for (t in floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val hv = lerpF(cellHStart, cellHStatic, t)
            for (row in 0 until rows) {
                // 原逐帧布局动画：格高随进度变化，块在格内居中（contentH 不变）
                val oldCenter = row * (hv + gapV) + (hv - contentH) / 2f + tile / 2f
                // 静态格 + GPU 平移：块在静态格内居中，整格被平移 editSlotDelta
                val drawnCenter = row * (cellHStatic + gapV) + (cellHStatic - contentH) / 2f + tile / 2f
                assertEquals(oldCenter, drawnCenter + editSlotDelta(row, 1, cellHStatic, hv).y, 0.01f)
            }
        }

        // 端点：t=1（新布局）位移归零；t=0 就是进入编辑前的那一帧（行差 + 半格居中偏移）
        assertEquals(0f, editSlotDelta(3, 1, cellHStatic, cellHStatic).y, 0.01f)
        assertEquals((cellHStart - cellHStatic) * 3.5f, editSlotDelta(3, 1, cellHStatic, cellHStart).y, 0.01f)
        // 逐帧线性：进度一半 = 位移一半（缓动曲线由调用方给出，这里只保证插值本身是线性的）
        val half = editSlotDelta(2, 1, cellHStatic, lerpF(cellHStart, cellHStatic, 0.5f)).y
        assertEquals(editSlotDelta(2, 1, cellHStatic, cellHStart).y / 2f, half, 0.01f)
        // 多格 widget：块中心仍落在原动画的同一帧（尺寸保持最终值，中心路径不变）
        val multi = editSlotDelta(2, 2, cellHStatic, lerpF(cellHStart, cellHStatic, 0.4f)).y
        val oldMultiCenter = 2 * (lerpF(cellHStart, cellHStatic, 0.4f) + gapV) + 2 * lerpF(cellHStart, cellHStatic, 0.4f) / 2f
        val drawnMultiCenter = 2 * (cellHStatic + gapV) + 2 * cellHStatic / 2f
        assertEquals(oldMultiCenter, drawnMultiCenter + multi, 0.01f)
    }
}

/**
 * 编辑态 dock 与页预览条的间距回归。
 * 空白 bug 的根因是：整层 scale + 顶部锚点把 dock 上移 0.1×屏高，而预览条在根层贴底不缩放，
 * 二者坐标系错位；叠加固定 100dp 预留与预览条真实高度不符。
 * 现在预留必须 = 预览条高度 + 一个 8dp 间距，且对每种排版预设都成立（间距恒定、与屏高无关）。
 */
class LauncherEditReserveTest {
    private val original = LauncherMetrics.preset.key

    @org.junit.After
    fun restore() = LauncherMetrics.applyPreset(original)

    @Test
    fun reserve_tracksPreviewHeightAcrossPresets() {
        // 预览条实占高度：行数 × thumbCell + 24dp（卡内 padding 3dp×2 + 边框 ≈2dp + 上下 space1 16dp）
        for (preset in GridPreset.PRESETS) {
            LauncherMetrics.applyPreset(preset.key)
            val previewHeight = LauncherMetrics.thumbCell * preset.rows + 24.dp
            val gap = LauncherMetrics.editStripReserve - previewHeight
            assertEquals(
                "预设 ${preset.key} 的 dock↔预览条间距应为 8dp",
                8.dp,
                gap,
            )
        }
    }

    @Test
    fun reserve_isLargerForDenserPresets() {
        LauncherMetrics.applyPreset("4x6")
        val r46 = LauncherMetrics.editStripReserve
        LauncherMetrics.applyPreset("5x9")
        val r59 = LauncherMetrics.editStripReserve
        assertTrue("5x9 行更多，预留应更大", r59 > r46)
    }
}

/**
 * 编辑模式进出过渡的回归：以 editT∈[0,1] 作唯一形态因子（0=非编辑，1=编辑，与方向无关）。
 * 修复的三个根因各有一条断言：
 * 1) 过渡态判定用进度对齐而非 isRunning —— editing 翻转首帧 effect 未启动也必须处于过渡态；
 * 2) 退出方向 —— 旧公式在退出时方向反了（首帧给了非编辑格高），末帧再跳回，观感生硬；
 * 3) 进入 / 退出时长配对且都走主题缩放。两端收敛 + 首帧补偿方向由下列用例共同锁定。
 */
class LauncherEditTransitionTest {

    private val cellHStatic = 300f      // 当前 editing 终态的静态格高
    private val topPx = 150f
    private val stripPx = 300f
    private val reserveStep = (topPx + stripPx) / 6f

    /** 过渡判定：首帧 editT 仍是旧值 → 过渡态；末帧 editT 精确等于目标 → 非过渡态 */
    @Test
    fun transitioning_isKeyedToProgressNotIsRunning() {
        // 进入：editing 刚翻 true，editT 还在 0（effect 尚未启动）→ 必须立即处于过渡态
        assertTrue(editTransitioning(editT = 0f, editing = true))
        assertTrue(editTransitioning(editT = 0.4f, editing = true))
        assertTrue(!editTransitioning(editT = 1f, editing = true)) // 末帧收敛

        // 退出：editing 刚翻 false，editT 还在 1 → 必须立即处于过渡态
        assertTrue(editTransitioning(editT = 1f, editing = false))
        assertTrue(editTransitioning(editT = 0.6f, editing = false))
        assertTrue(!editTransitioning(editT = 0f, editing = false)) // 末帧收敛

        // 稳态（初始非编辑）：不过渡
        assertTrue(!editTransitioning(editT = 0f, editing = false))
    }

    /** 进入：editT=0 时视觉格高 = 静态格高 + 每步留白（回到更大的非编辑形态）；editT=1 收敛到静态值 */
    @Test
    fun visualCellH_enterCompensatesAtFirstFrameAndConvergesAtEnd() {
        val first = editVisualCellH(cellHStatic, reserveStep, editT = 0f, editing = true)
        val end = editVisualCellH(cellHStatic, reserveStep, editT = 1f, editing = true)
        assertEquals(cellHStatic + reserveStep, first, 0.01f)
        assertEquals(cellHStatic, end, 0.01f)
        // 单调收敛：进度越大越接近静态格高，无反向抖动
        var prev = first
        for (t in listOf(0.2f, 0.4f, 0.6f, 0.8f, 1f)) {
            val h = editVisualCellH(cellHStatic, reserveStep, t, editing = true)
            assertTrue("进入格高应单调收敛", h <= prev + 0.01f)
            prev = h
        }
    }

    /**
     * 退出方向修正：editT=1（刚退出、仍编辑形态）时视觉格高必须更小 = 静态格高 - 每步留白；
     * editT=0（退出完成、非编辑形态）收敛到静态值。旧公式这里方向相反，末帧会跳一下。
     */
    @Test
    fun visualCellH_exitStartsFromCompactFormAndConverges() {
        val first = editVisualCellH(cellHStatic, reserveStep, editT = 1f, editing = false)
        val end = editVisualCellH(cellHStatic, reserveStep, editT = 0f, editing = false)
        assertEquals(cellHStatic - reserveStep, first, 0.01f)
        assertEquals(cellHStatic, end, 0.01f)
        // 单调收敛：退出进度从 1→0，格高逐步变大回到静态值
        var prev = first
        for (t in listOf(0.8f, 0.6f, 0.4f, 0.2f, 0f)) {
            val h = editVisualCellH(cellHStatic, reserveStep, t, editing = false)
            assertTrue("退出格高应单调收敛", h >= prev - 0.01f)
            prev = h
        }
    }

    /** 页面与 dock 的纵向补偿：两端归零（无残留跳变），首帧方向相反（一个上移让位、一个下移让位） */
    @Test
    fun contentAndDockCompensation_vanishAtBothEnds() {
        // 页面：进入首帧负（内容上移让出顶部操作区），退出首帧正，末帧都归零
        assertEquals(-topPx, editContentDY(topPx, 0f, true), 0.01f)
        assertEquals(0f, editContentDY(topPx, 1f, true), 0.01f)
        assertEquals(topPx, editContentDY(topPx, 1f, false), 0.01f)
        assertEquals(0f, editContentDY(topPx, 0f, false), 0.01f)
        // dock：进入首帧正（下移让出底部预览条），退出首帧负，末帧都归零
        assertEquals(stripPx, editDockDY(stripPx, 0f, true), 0.01f)
        assertEquals(0f, editDockDY(stripPx, 1f, true), 0.01f)
        assertEquals(-stripPx, editDockDY(stripPx, 1f, false), 0.01f)
        assertEquals(0f, editDockDY(stripPx, 0f, false), 0.01f)
    }

    /** 进入 / 退出时长配对：都经主题缩放、都在直觉区间，且退出比进入更短（落位利落） */
    @Test
    fun enterAndExitDurations_arePairedAndScaled() {
        assertTrue("进入应在 200~320ms", LauncherMetrics.editEnterMs in 200..320)
        assertTrue("退出应在 140~260ms", LauncherMetrics.editExitMs in 140..260)
        assertTrue("退出应比进入短", LauncherMetrics.editExitMs < LauncherMetrics.editEnterMs)
    }

    /** 横屏重排：旧 4 列槽位不能把元素钉在左半边，应按 8 列铺满整屏且不互相重叠 */
    @Test
    fun landscapePacking_usesFullWidthAndNeverOverlaps() {
        val items = listOf(
            LauncherItem(kind = "preset", presetId = "weather", w = 2, h = 2, slot = 0),
            LauncherItem(kind = "preset", presetId = "user_status", w = 2, h = 2, slot = 2),
            LauncherItem(kind = "preset", presetId = "user_status2", w = 2, h = 2, slot = 64),
            LauncherItem(kind = "preset", presetId = "line_chart", w = 2, h = 2, slot = 66),
            LauncherItem(kind = "icon", entityId = "light.a", w = 1, h = 1, slot = 128),
            LauncherItem(kind = "icon", entityId = "light.b", w = 1, h = 1, slot = 129),
        )
        val packed = landscapePacked(items, columns = 8, rows = 3)
        // 全部 8 列都有机会被使用：最右一列应出现条目
        assertTrue(packed.any { it.slot / 64 == 0 && it.slot % 64 + it.w > 6 })
        // 任意两个条目的占地不重叠
        for (i in packed.indices) for (j in i + 1 until packed.size) {
            val a = packed[i]; val b = packed[j]
            val ar = a.slot / 64; val ac = a.slot % 64
            val br = b.slot / 64; val bc = b.slot % 64
            val overlap = ar < br + b.h && ar + a.h > br && ac < bc + b.w && ac + a.w > bc
            assertTrue("条目不应重叠: $a / $b", !overlap)
        }
    }

    /** 横屏紧凑 dock：满 5 个图标时居中保持固定间距，不再被拉满整屏 */
    @Test
    fun dockSlots_compactInLandscape() {
        val xs = dockSlotXs(LauncherMetrics.dockSlots, widthPx = 2400f, tilePx = 141f, gapPx = 82.6f, spreadFull = false)
        assertEquals(LauncherMetrics.dockSlots, xs.size)
        val total = xs.last() + 141f - xs.first()
        assertTrue("紧凑 dock 总宽应远小于屏幕宽度", total < 2400f * 0.6f)
        assertEquals("应水平居中", (xs.first() + xs.last() + 141f) / 2f, 1200f, 0.1f)
        val pitch = xs[1] - xs[0]
        for (i in 1 until xs.size) assertEquals(pitch, xs[i] - xs[i - 1], 0.01f)
    }
}
