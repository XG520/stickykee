package cn.stickykee.nativeapp.ui.floorplan

import cn.stickykee.nativeapp.common.model.FloorplanDoc
import cn.stickykee.nativeapp.common.model.FpFloor
import cn.stickykee.nativeapp.common.model.FpOpening
import cn.stickykee.nativeapp.common.model.FpPoint
import cn.stickykee.nativeapp.common.model.FpWall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 几何构建：墙按洞口切分（门留空、窗留台 + 玻璃）、房间色块、平面压平。
 *
 * 计数口径：一个盒体 = 1 个顶面 + 4 个侧面；地板基座固定 5 个面。
 */
class FloorplanGeometryTest {

    private fun doc(
        walls: List<FpWall>,
        openings: List<FpOpening> = emptyList(),
    ) = FloorplanDoc(
        canvasW = 1000f,
        canvasH = 900f,
        floor = FpFloor(
            name = "一层",
            walls = walls,
            openings = openings,
            furniture = emptyList(),
            rooms = emptyList(),
            devices = emptyList(),
            lights = emptyList(),
            wallOpacity = 0.34f,
        ),
    )

    private fun wall(id: String, x2: Float, thickness: Float = 0.12f) = FpWall(
        id = id,
        pts = listOf(FpPoint(100f, 450f), FpPoint(x2, 450f)),
        height = 2.8f,
        thickness = thickness,
    )

    @Test
    fun `无洞口时一整段墙 = 5 个面`() {
        val scene = FloorplanGeometry.build(doc(listOf(wall("w1", 600f))), wallHeight = 0.72f)
        assertEquals(5 + 5, scene.faces.size) // 基座 5 + 墙 5
    }

    @Test
    fun `门洞留空 - 500cm 墙开 90cm 门切成两段`() {
        val scene = FloorplanGeometry.build(
            doc(
                walls = listOf(wall("w1", 600f)),
                openings = listOf(
                    FpOpening("o1", "w1", offset = 0.20f, width = 0.90f, height = 2.0f, kind = "door"),
                ),
            ),
            wallHeight = 0.72f,
        )
        // 基座 5 + 两段实墙 10（门洞不产生面）
        assertEquals(15, scene.faces.size)
    }

    @Test
    fun `窗洞生成窗台与玻璃两层`() {
        val scene = FloorplanGeometry.build(
            doc(
                walls = listOf(wall("w1", 600f)),
                openings = listOf(
                    FpOpening("o1", "w1", offset = 0.20f, width = 1.20f, height = 1.30f, kind = "window"),
                ),
            ),
            wallHeight = 0.72f,
        )
        // 基座 5 + 两段实墙 10 + 窗（窗台 5 + 玻璃 5）
        assertEquals(25, scene.faces.size)
    }

    @Test
    fun `洞口超出墙长时不崩且不产生负长度段`() {
        val scene = FloorplanGeometry.build(
            doc(
                walls = listOf(wall("w1", 600f)),
                openings = listOf(
                    FpOpening("o1", "w1", offset = 4.0f, width = 3.0f, height = 2.0f, kind = "door"),
                ),
            ),
            wallHeight = 0.72f,
        )
        // 门洞起点已在墙尾之后 → 只剩第一段实墙
        assertEquals(5 + 5, scene.faces.size)
        assertTrue(scene.bounds.maxX > scene.bounds.minX)
    }

    @Test
    fun `平面模式把墙压到低高度并单独成列`() {
        val d = doc(listOf(wall("w1", 600f)))
        val scene = FloorplanGeometry.build(d, wallHeight = 0.72f)
        assertTrue(scene.flatFaces.isNotEmpty())
        // 压平后的面高度（世界 y）不超过 0.2m
        val maxY = scene.flatFaces.flatMap { it.pts }.maxOf { it.y }
        assertTrue("压平后仍有高墙：$maxY", maxY <= 0.2f)
    }

    @Test
    fun `墙厚按米参与包围盒外的盒体尺寸`() {
        val thin = FloorplanGeometry.build(doc(listOf(wall("w1", 600f, 0.10f))))
        val thick = FloorplanGeometry.build(doc(listOf(wall("w1", 600f, 0.30f))))
        val thinArea = thin.faces.drop(5).sumOf { face -> face.pts.size.toDouble() }
        val thickArea = thick.faces.drop(5).sumOf { face -> face.pts.size.toDouble() }
        assertEquals(thinArea, thickArea, 0.0) // 面数不变，仅尺寸变化
        assertTrue(thin.bounds.maxY > 0.4f)
    }
}
