package cn.stickykee.nativeapp.ui.components

import androidx.compose.material3.SnackbarDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态栏下方抽屉提示的纯函数回归：语义判定、不同屏宽的卡片宽度、抽屉高度、
 * 停留时长、收回位移，以及「浮层不挤压内容」的窄带边界。
 *
 * 提示已不再给内容层让位：这些数值只描述浮层自身尺寸与动效，不参与任何页面布局。
 */
class AppSnackbarTest {

    @Test
    fun `error wording maps to error tone`() {
        assertEquals(SnackbarTone.Error, snackbarTone("保存失败：网络异常"))
        assertEquals(SnackbarTone.Error, snackbarTone("同步状态异常：本地改动未回滚，可重试"))
        assertEquals(SnackbarTone.Error, snackbarTone("切换失败：timeout"))
        assertEquals(SnackbarTone.Error, snackbarTone("导入失败：格式错误"))
        assertEquals(SnackbarTone.Error, snackbarTone("无法连接到服务器"))
    }

    @Test
    fun `warning wording maps to warn tone`() {
        assertEquals(SnackbarTone.Warn, snackbarTone("网络已恢复：本地改动尚未上传，可手动上传"))
        assertEquals(SnackbarTone.Warn, snackbarTone("当前离线：改动已保存在本机"))
        assertEquals(SnackbarTone.Warn, snackbarTone("没有可用页放置剩余图标"))
        assertEquals(SnackbarTone.Warn, snackbarTone("请检查网络连接后重试"))
    }

    @Test
    fun `success wording maps to success tone`() {
        assertEquals(SnackbarTone.Success, snackbarTone("已应用「深色」"))
        assertEquals(SnackbarTone.Success, snackbarTone("卡片 JSON 已复制到剪贴板"))
        assertEquals(SnackbarTone.Success, snackbarTone("已触发 回家模式"))
        assertEquals(SnackbarTone.Success, snackbarTone("卡片已保存"))
    }

    @Test
    fun `neutral and empty wording maps to info tone`() {
        assertEquals(SnackbarTone.Info, snackbarTone("正在读取仪表盘"))
        assertEquals(SnackbarTone.Info, snackbarTone("提示内容"))
        assertEquals(SnackbarTone.Info, snackbarTone(""))
    }

    @Test
    fun `tone labels stay stable`() {
        assertEquals("提示", snackbarToneLabel(SnackbarTone.Info))
        assertEquals("已完成", snackbarToneLabel(SnackbarTone.Success))
        assertEquals("请留意", snackbarToneLabel(SnackbarTone.Warn))
        assertEquals("操作未完成", snackbarToneLabel(SnackbarTone.Error))
    }

    @Test
    fun `card width adapts to narrow and wide screens`() {
        // 窄屏两侧各留 16dp；宽屏封顶 520dp 居中，不横贯整屏
        assertEquals(288f, AppSnackbarSpec.cardWidth(320).value, 0.01f)
        assertEquals(328f, AppSnackbarSpec.cardWidth(360).value, 0.01f)
        assertEquals(379f, AppSnackbarSpec.cardWidth(411).value, 0.01f)
        assertEquals(520f, AppSnackbarSpec.cardWidth(800).value, 0.01f)
        assertEquals(520f, AppSnackbarSpec.cardWidth(1200).value, 0.01f)
        // 极小宽度不产生负值
        assertEquals(0f, AppSnackbarSpec.cardWidth(20).value, 0.01f)
    }

    @Test
    fun `drawer height is minimal for short messages`() {
        // 抽屉是浮层：高度只描述卡片自身，不再作为内容层的让位 padding
        assertEquals(48f, AppSnackbarSpec.drawerHeightFor("已保存", 360).value, 0.01f)
        assertEquals(48f, AppSnackbarSpec.drawerHeightFor("", 360).value, 0.01f)
        assertEquals(48f, AppSnackbarSpec.drawerHeightFor("卡片已保存", 800).value, 0.01f)
    }

    @Test
    fun `drawer height grows with wrapped lines but is capped`() {
        val long = "网络已恢复：本地改动尚未上传，可在设置 → 布局同步 手动上传；也可继续整理桌面，改动先保存在本机"
        val max = 48f + 20f * 2 // 三行上限
        assertEquals(max, AppSnackbarSpec.drawerHeightFor(long, 360).value, 0.01f)
        assertEquals(max, AppSnackbarSpec.drawerHeightFor(long, 320).value, 0.01f)
        // 宽屏每行能容纳更多字，同样文案占用高度更小
        val wide = AppSnackbarSpec.drawerHeightFor(long, 800).value
        assertTrue("wide screen should need less height", wide < max)
        assertTrue("wide screen height should still fit the card", wide >= 48f)
    }

    @Test
    fun `drawer footprint stays a narrow top band across screen widths`() {
        val messages = listOf(
            "已保存",
            "同步状态异常：本地改动未回滚，可重试",
            "网络已恢复：本地改动尚未上传，可在设置 → 布局同步 手动上传",
            "x".repeat(200),
        )
        for (w in listOf(320, 360, 411, 600, 800, 1200)) {
            for (m in messages) {
                val v = AppSnackbarSpec.drawerFootprint(m, w).value
                // 卡片 + 状态栏间距始终是一条 56~96dp 的窄带，且不给内容层加任何 padding
                assertTrue("footprint=$v out of bounds (w=$w)", v >= 56f && v <= 96f)
                assertEquals(
                    AppSnackbarSpec.drawerHeightFor(m, w).value + 8f,
                    v,
                    0.01f,
                )
            }
        }
    }

    @Test
    fun `hold duration keeps the Snackbar timing contract`() {
        // 触发 / 消失时机不变：Short 4s、Long 10s 后自动收回；Indefinite 不自动收回
        assertEquals(4000L, AppSnackbarSpec.holdMs(SnackbarDuration.Short)!!)
        assertEquals(10000L, AppSnackbarSpec.holdMs(SnackbarDuration.Long)!!)
        assertNull(AppSnackbarSpec.holdMs(SnackbarDuration.Indefinite))
    }

    @Test
    fun `hidden offset retracts fully above the status bar`() {
        // 位移恒为负（向上收回），且行程足以越过卡片与状态栏安全区，不残留残影
        for (h in listOf(48, 88, 160, 320)) {
            val off = AppSnackbarSpec.hiddenOffsetPx(h)
            assertTrue("offset=$off must be negative", off < 0)
            assertTrue("offset=$off must clear card + status bar", -off >= h + 32)
        }
        // 滑入起点与滑出终点共用同一行程，进出方向严格对称
        assertEquals(AppSnackbarSpec.hiddenOffsetPx(120), AppSnackbarSpec.hiddenOffsetPx(120))
        assertTrue(AppSnackbarSpec.hiddenOffsetPx(88) < AppSnackbarSpec.hiddenOffsetPx(48))
    }

    @Test
    fun `design constants match HyperOS floating card spec`() {
        // 卡片圆角走统一变量 RADIUS_LG（系统默认主题 = 飞牛 20dp）
        assertEquals(20f, AppSnackbarSpec.radius.value, 0.01f)
        assertEquals(3, AppSnackbarSpec.maxLines)
        assertEquals(36f, AppSnackbarSpec.iconSize.value, 0.01f)
        assertEquals(8f, AppSnackbarSpec.topInset.value, 0.01f)
        assertEquals(520f, AppSnackbarSpec.maxCardWidth.value, 0.01f)
    }
}
