package cn.stickykee.nativeapp.ui.floorplan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** 屏幕投影点（像素，画布坐标系）。 */
data class ScreenPoint(val x: Float, val y: Float, val depth: Float)

/** 取景结果：相机距离 + 自动居中偏移 + 观察目标点。 */
data class ViewFit(val base: Float, val centerX: Float, val centerY: Float, val target: V3)

/**
 * 透视相机与取景——移植原型 `updateCamera / project / fitBase`。
 *
 * 口径与原型一致：FOV 40°、俯仰 0.22~1.42rad、缩放 0.7~2.8×、
 * 取景不用经验公式，而是投影包围盒 8 个角点迭代 5 次求距离，再把包围盒中心对到画布中心。
 */
class Projector(
    val width: Float,
    val height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
    base: Float,
    target: V3,
    private val centerX: Float,
    private val centerY: Float,
) {
    private val focal = (height * 0.5f) / tan(FloorplanCamera.FOV / 2f)
    private val camPos: V3
    private val right: V3
    private val up: V3
    private val fwd: V3

    init {
        val cp = cos(pitch)
        val sp = sin(pitch)
        val dir = V3(cp * sin(yaw), sp, cp * cos(yaw))
        val d = base / zoom
        camPos = target + dir.scale(d)
        fwd = dir.scale(-1f)
        val r = V3(-fwd.z, 0f, fwd.x).normalized()
        right = r
        up = V3(
            r.y * fwd.z - r.z * fwd.y,
            r.z * fwd.x - r.x * fwd.z,
            r.x * fwd.y - r.y * fwd.x,
        ).normalized()
    }

    fun project(p: V3): ScreenPoint? {
        val vx = p.x - camPos.x
        val vy = p.y - camPos.y
        val vz = p.z - camPos.z
        val depth = vx * fwd.x + vy * fwd.y + vz * fwd.z
        if (depth < 0.08f) return null
        val s = focal / depth
        return ScreenPoint(
            x = centerX + (vx * right.x + vy * right.y + vz * right.z) * s,
            y = centerY - (vx * up.x + vy * up.y + vz * up.z) * s,
            depth = depth,
        )
    }

    /** 深度（用于画家算法排序）。 */
    fun depthOf(p: V3): Float {
        val vx = p.x - camPos.x
        val vy = p.y - camPos.y
        val vz = p.z - camPos.z
        return vx * fwd.x + vy * fwd.y + vz * fwd.z
    }

    fun camPosition(): V3 = camPos
}

object FloorplanCamera {

    /** 40°（弧度），固定常量以免每帧重算。 */
    const val FOV = 0.6981317f
    const val PITCH_MIN = 0.22f
    const val PITCH_MAX = 1.42f
    const val ZOOM_MIN = 0.7f
    const val ZOOM_MAX = 2.8f
    const val YAW_DEFAULT = 0.42f
    const val PITCH_DEFAULT = 0.92f

    /** 8 个包围盒角点。 */
    private fun corners(b: SceneBounds): List<V3> {
        val out = ArrayList<V3>(8)
        val ys = floatArrayOf(0f, max(b.maxY, 0.3f))
        for (x in floatArrayOf(b.minX, b.maxX)) {
            for (z in floatArrayOf(b.minZ, b.maxZ)) {
                for (y in ys) out += V3(x, y, z)
            }
        }
        return out
    }

    private fun bboxOf(projector: Projector, pts: List<V3>): FloatArray? {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var any = false
        pts.forEach { p ->
            val q = projector.project(p) ?: return@forEach
            any = true
            if (q.x < minX) minX = q.x
            if (q.x > maxX) maxX = q.x
            if (q.y < minY) minY = q.y
            if (q.y > maxY) maxY = q.y
        }
        return if (any) floatArrayOf(minX, maxX, minY, maxY) else null
    }

    /**
     * 求 [width]×[height] 画布下的取景参数：迭代放大/缩小相机距离，再算居中偏移。
     * 传入固定 [zoom] 时按该缩放取景；用户手势缩放后再调用会得到贴边不越界的距离。
     */
    fun fit(
        bounds: SceneBounds,
        width: Float,
        height: Float,
        yaw: Float = YAW_DEFAULT,
        pitch: Float = PITCH_DEFAULT,
        zoom: Float = 1f,
        padX: Float = 0.94f,
        padY: Float = 0.90f,
    ): ViewFit {
        val w = max(width, 1f)
        val h = max(height, 1f)
        val target = V3(
            (bounds.minX + bounds.maxX) / 2f,
            max(bounds.maxY, 0.3f) * 0.42f,
            (bounds.minZ + bounds.maxZ) / 2f,
        )
        val pts = corners(bounds)
        var base = 26f
        var centerX = w / 2f
        var centerY = h / 2f
        repeat(5) {
            val proj = Projector(w, h, yaw, pitch, zoom, base, target, centerX, centerY)
            val b = bboxOf(proj, pts) ?: return@repeat
            val kx = (b[1] - b[0]) / (w * padX)
            val ky = (b[3] - b[2]) / (h * padY)
            val k = max(kx, ky)
            if (k.isFinite() && k > 0.01f) base = (base * k).coerceIn(4f, 200f)
        }
        // 居中：把包围盒中心挪到画布中心
        val proj = Projector(w, h, yaw, pitch, zoom, base, target, centerX, centerY)
        bboxOf(proj, pts)?.let { b ->
            centerX += w / 2f - (b[0] + b[1]) / 2f
            centerY += h / 2f - (b[2] + b[3]) / 2f
        }
        return ViewFit(base = base, centerX = centerX, centerY = centerY, target = target)
    }

    /** 手势：单指拖动改 yaw/pitch，捏合改 zoom。 */
    fun pan(yaw: Float, pitch: Float, dx: Float, dy: Float, sensitivity: Float = 0.008f): Pair<Float, Float> {
        val ny = yaw - dx * sensitivity
        val np = (pitch + dy * sensitivity * 0.8f).coerceIn(PITCH_MIN, PITCH_MAX)
        return ny to np
    }

    fun zoomBy(zoom: Float, factor: Float): Float = (zoom * factor).coerceIn(ZOOM_MIN, ZOOM_MAX)

    /** 平面模式：俯视 88°、固定 1×（避免压平后仍带透视拖影）。 */
    const val FLAT_PITCH = 1.535f

    fun clampPitch(v: Float) = min(PITCH_MAX, max(PITCH_MIN, v))

    fun isNearlyTop(v: Float) = abs(v - FLAT_PITCH) < 0.06f
}
