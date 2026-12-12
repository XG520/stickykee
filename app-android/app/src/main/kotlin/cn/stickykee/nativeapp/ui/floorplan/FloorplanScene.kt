package cn.stickykee.nativeapp.ui.floorplan

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** 贴地光斑（灯光氛围）：世界坐标中心 + 半径（米）+ 透明度。 */
data class FpGlowSpec(val cx: Float, val cz: Float, val radius: Float, val alpha: Float)

/**
 * 3D 场景绘制——移植原型 `render()`：
 * 房间色块 → 家具贴地阴影 → 灯光光斑（叠加）→ 面法线着色 + 画家算法排序 → 描边。
 *
 * 全部是 2D 多边形填充，不依赖 GPU 3D 管线；一次绘制约 200~400 个面，
 * 文档变更才重建几何，平时只在相机/设备状态变化时重绘。
 */
object FloorplanScene {

    private val LIGHT_DIR = V3(-0.4f, 0.87f, -0.3f).normalized()
    private val SHADOW_INK = Color(0xFF16181C)
    private val GLOW_WARM = Color(0xFFFFB05C)
    private val EDGE_INK = Color(0x2624262A)

    fun draw(
        scope: DrawScope,
        projector: Projector,
        faces: List<FpFace>,
        roomFaces: List<FpFace>,
        shadows: List<FpShadow>,
        glows: List<FpGlowSpec>,
        showShadows: Boolean = true,
        showGlow: Boolean = true,
        nightMode: Boolean = true,
    ) {
        val path = Path()

        // 1. 房间地面（先画，压在地板基座之上、墙体之下）
        roomFaces.forEach { face -> fillFace(scope, path, projector, face) }

        // 2. 家具贴地阴影
        if (showShadows) {
            shadows.forEach { s -> drawShadow(scope, projector, s) }
        }

        // 3. 灯光氛围光斑（叠加混合）
        if (showGlow) {
            glows.forEach { g ->
                val c = projector.project(V3(g.cx, 0.02f, g.cz)) ?: return@forEach
                val edge = projector.project(V3(g.cx + g.radius, 0.02f, g.cz)) ?: return@forEach
                val rpx = hypot(edge.x - c.x, edge.y - c.y)
                if (rpx < 2f) return@forEach
                scope.drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            GLOW_WARM.copy(alpha = min(1f, g.alpha * 1.1f)),
                            GLOW_WARM.copy(alpha = g.alpha * 0.32f),
                            Color.Transparent,
                        ),
                        center = Offset(c.x, c.y),
                        radius = rpx,
                    ),
                    radius = rpx,
                    center = Offset(c.x, c.y),
                )
            }
        }

        // 4. 面：剔除背面 → 远到近排序 → 逐面填充
        val cam = projector.camPosition()
        val visible = ArrayList<Pair<FpFace, Float>>(faces.size)
        faces.forEach { f ->
            var cx = 0f; var cy = 0f; var cz = 0f
            f.pts.forEach { p -> cx += p.x; cy += p.y; cz += p.z }
            val n = f.pts.size.toFloat()
            cx /= n; cy /= n; cz /= n
            val viewX = cam.x - cx
            val viewY = cam.y - cy
            val viewZ = cam.z - cz
            if (f.normal.x * viewX + f.normal.y * viewY + f.normal.z * viewZ <= 0.0001f) return@forEach
            visible += f to projector.depthOf(V3(cx, cy, cz))
        }
        visible.sortByDescending { it.second }

        visible.forEach { (face, _) ->
            val shadeK = shadeFactor(face.normal, nightMode)
            fillFace(scope, path, projector, face, shadeK)
            if (face.edge) {
                scope.drawPath(
                    path,
                    color = EDGE_INK,
                    style = Stroke(width = 0.7f),
                )
            }
        }
    }

    private fun fillFace(
        scope: DrawScope,
        path: Path,
        projector: Projector,
        face: FpFace,
        shadeK: Float = 1f,
    ) {
        path.reset()
        var ok = true
        face.pts.forEachIndexed { i, p ->
            val q = projector.project(p)
            if (q == null) {
                ok = false
                return@forEachIndexed
            }
            if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
        }
        if (!ok) return
        path.close()
        scope.drawPath(path, color = shaded(face.rgb, shadeK, face.alpha))
    }

    private fun drawShadow(scope: DrawScope, projector: Projector, s: FpShadow) {
        val cx = s.cx + 0.09f
        val cz = s.cz + 0.11f
        val hw = s.w / 2f
        val hd = s.d / 2f
        val q = listOf(
            V3(cx - hw, 0.012f, cz - hd),
            V3(cx + hw, 0.012f, cz - hd),
            V3(cx + hw, 0.012f, cz + hd),
            V3(cx - hw, 0.012f, cz + hd),
        ).map { projector.project(it) ?: return }
        val path = Path()
        path.moveTo(q[0].x, q[0].y)
        for (i in 1 until q.size) path.lineTo(q[i].x, q[i].y)
        path.close()
        val center = Offset((q[0].x + q[2].x) / 2f, (q[0].y + q[2].y) / 2f)
        val radius = max(4f, hypot(q[1].x - center.x, q[1].y - center.y))
        scope.drawPath(
            path,
            brush = Brush.radialGradient(
                colors = listOf(
                    SHADOW_INK.copy(alpha = 0.34f),
                    SHADOW_INK.copy(alpha = 0.14f),
                    Color.Transparent,
                ),
                center = center,
                radius = radius,
            ),
        )
    }

    /** 法线着色：环境 0.62 + 直射 0.38（深色主题整体压 6%，与原型一致）。 */
    private fun shadeFactor(normal: V3, nightMode: Boolean): Float {
        val lam = max(0f, normal.dot(LIGHT_DIR))
        return (0.62f + 0.38f * lam) * if (nightMode) 0.94f else 1f
    }

    private fun shaded(rgb: Int, k: Float, alpha: Float): Color {
        val r = min(255, (((rgb shr 16) and 0xFF) * k).toInt())
        val g = min(255, (((rgb shr 8) and 0xFF) * k).toInt())
        val b = min(255, ((rgb and 0xFF) * k).toInt())
        return Color(r, g, b, (alpha.coerceIn(0f, 1f) * 255).toInt())
    }
}
