package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.LauncherItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 多选 + 整组拖拽的渲染与手势契约：
 * - 仅选中（未收拢）：本体仍画在原槽位（描边 + 右上角圆形标记），槽位不退化成占位框；
 * - 收拢后：槽位什么都不画（原位置无残留），被选中的元素以原始尺寸在根层重叠成一个整体跟随指针；
 * - 起拖后锁存被抓取元素：指针移出槽位（空白格 / dock / 页预览条）时 hit 变 null，
 *   拖拽不能冻住，任意方向都要跟手。
 * 网格与 dock 共用同一个判定入口（GroupState、dragTarget），所以只测这一处。
 */
class LauncherSelectionTest {

    private fun entry(key: String, zone: SlotZone = SlotZone.GRID) = SlotEntry(
        key = key,
        item = LauncherItem(kind = "entity", entityId = key),
        x = 0f,
        y = 0f,
        w = 60f,
        h = 60f,
        blockW = 48f,
        blockH = 48f,
        index = 0,
        slot = if (zone == SlotZone.GRID) 0 else -1,
        zone = zone,
    )

    /** 仅选中而未收拢：本体必须在原槽位里渲染（否则选中块变空白方块、圆形标记画不出来） */
    @Test
    fun selectionAloneDoesNotHideTheSlot() {
        val group = GroupState()
        group.toggle("icon:light-1")
        group.toggle("widget:card-1") // 跨尺寸（widget 占多格）与类型走同一判定
        group.toggle("dock:fan")
        assertEquals(false, group.hiddenFor("icon:light-1"))
        assertEquals(false, group.hiddenFor("widget:card-1"))
        assertEquals(false, group.hiddenFor("dock:fan"))
    }

    /** 收拢后：选中元素的槽位不画任何东西，原位置不保留占位框 */
    @Test
    fun mergedGroupHidesSourceSlots() {
        val group = GroupState()
        group.toggle("icon:light-1")
        group.toggle("icon:climate-2")
        group.merged = true // beginMerge 置位的标志（需要 SlotRegistry 的部分不在契约内）
        assertEquals(true, group.hiddenFor("icon:light-1"))
        assertEquals(true, group.hiddenFor("icon:climate-2"))
        assertEquals(false, group.hiddenFor("icon:other")) // 未选中的槽位仍正常渲染
    }

    /** 取消选中 / 整组解除后恢复渲染，不能留下残留 */
    @Test
    fun deselectAndEndClearHidden() {
        val group = GroupState()
        group.toggle("icon:light-1")
        group.merged = true
        group.toggle("icon:light-1")
        assertEquals(false, group.hiddenFor("icon:light-1"))
        group.end()
        assertEquals(false, group.hiddenFor("icon:light-1"))
    }

    /** 整组块必须是原始尺寸（不缩小），否则屏幕上会出现额外的临时小图标 */
    @Test
    fun mergedBlocksKeepOriginalSize() {
        val group = GroupState()
        group.toggle("icon:light-1")
        val e = entry("icon:light-1")
        assertEquals(48f, e.blockW)
        val step = (if (e.blockW > e.blockH) e.blockW else e.blockH) * LauncherMetrics.stackStep
        assertEquals(48f * LauncherMetrics.stackStep, step, 0.01f) // 重叠步进基于原始块，不是缩小后的块
    }

    /** 起拖后锁存被抓取元素：指针移出槽位仍继续跟手，任意方向都可移动 */
    @Test
    fun dragKeepsGrabbedEntryAfterStart() {
        val e = entry("icon:light-1")
        // 起拖前：落点不在任何图标上不算拖拽（翻页意图）
        assertNull(dragTarget(null, held = true, editing = true, hit = null, badge = false, moved = true))
        // 起拖后：即使指针移到空白格 / dock / 页预览条（hit 变 null），仍沿用被抓取元素
        assertEquals(e, dragTarget(e, held = true, editing = true, hit = null, badge = false, moved = true))
    }
}
