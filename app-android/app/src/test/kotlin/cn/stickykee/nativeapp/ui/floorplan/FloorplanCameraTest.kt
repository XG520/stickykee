package cn.stickykee.nativeapp.ui.floorplan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 取景与相机：8 角点迭代求距离后，包围盒必须完整落在舞台内（设计 §11「平面图不越界」）。
 */
class FloorplanCameraTest {

    private val bounds = SceneBounds(
        minX = -5f, maxX = 5f,
        minZ = -4f, maxZ = 4f,
        maxY = 0.72f,
    )

    private fun corners(b: SceneBounds): List<V3> = buildList {
        for (x in floatArrayOf(b.minX, b.maxX)) {
            for (z in floatArrayOf(b.minZ, b.maxZ)) {
                for (y in floatArrayOf(0f, b.maxY)) add(V3(x, y, z))
            }
        }
    }

    private fun assertInside(w: Float, h: Float, fit: ViewFit) {
        val proj = Projector(
            width = w,
            height = h,
            yaw = FloorplanCamera.YAW_DEFAULT,
            pitch = FloorplanCamera.PITCH_DEFAULT,
            zoom = 1f,
            base = fit.base,
            target = fit.target,
            centerX = fit.centerX,
            centerY = fit.centerY,
        )
        corners(bounds).forEach { p ->
            val q = proj.project(p)
            assertTrue("角点投影为空", q != null)
            q!!
            assertTrue("x 越界：${q.x} / $w", q.x >= -1f && q.x <= w + 1f)
            assertTrue("y 越界：${q.y} / $h", q.y >= -1f && q.y <= h + 1f)
        }
    }

    @Test
    fun `竖屏取景包围盒不越界`() {
        val fit = FloorplanCamera.fit(bounds, width = 1080f, height = 1200f)
        assertTrue(fit.base > 0f)
        assertInside(1080f, 1200f, fit)
    }

    @Test
    fun `横屏与极窄舞台也不越界`() {
        assertInside(2200f, 900f, FloorplanCamera.fit(bounds, width = 2200f, height = 900f))
        assertInside(320f, 1400f, FloorplanCamera.fit(bounds, width = 320f, height = 1400f))
    }

    @Test
    fun `平面模式取景不越界`() {
        val fit = FloorplanCamera.fit(
            bounds,
            width = 1080f,
            height = 1200f,
            pitch = FloorplanCamera.FLAT_PITCH,
        )
        val proj = Projector(
            width = 1080f,
            height = 1200f,
            yaw = FloorplanCamera.YAW_DEFAULT,
            pitch = FloorplanCamera.FLAT_PITCH,
            zoom = 1f,
            base = fit.base,
            target = fit.target,
            centerX = fit.centerX,
            centerY = fit.centerY,
        )
        corners(bounds).forEach { p ->
            val q = proj.project(p)!!
            assertTrue(q.x >= -1f && q.x <= 1081f)
            assertTrue(q.y >= -1f && q.y <= 1201f)
        }
    }

    @Test
    fun `手势夹紧俯仰与缩放区间`() {
        // 向下拖（dy > 0）抬高俯仰，向上拖降低俯仰，两端夹紧
        val (_, highPitch) = FloorplanCamera.pan(0f, 1.4f, 0f, 500f)
        assertEquals(FloorplanCamera.PITCH_MAX, highPitch, 0.0001f)
        val (_, lowPitch) = FloorplanCamera.pan(0f, 0.3f, 0f, -500f)
        assertEquals(FloorplanCamera.PITCH_MIN, lowPitch, 0.0001f)
        assertEquals(FloorplanCamera.ZOOM_MAX, FloorplanCamera.zoomBy(2.7f, 4f), 0.0001f)
        assertEquals(FloorplanCamera.ZOOM_MIN, FloorplanCamera.zoomBy(0.8f, 0.1f), 0.0001f)
    }

    @Test
    fun `近裁剪面之内的点被剔除`() {
        val proj = Projector(
            width = 1000f,
            height = 1000f,
            yaw = 0f,
            pitch = 0.9f,
            zoom = 1f,
            base = 10f,
            target = V3(0f, 0f, 0f),
            centerX = 500f,
            centerY = 500f,
        )
        // 相机在 +Z 上方，目标点右侧 30m 处已落在相机后方
        assertEquals(null, proj.project(V3(0f, 0f, 60f)))
    }
}
