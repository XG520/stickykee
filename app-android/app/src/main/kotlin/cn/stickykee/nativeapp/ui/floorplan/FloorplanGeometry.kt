package cn.stickykee.nativeapp.ui.floorplan

import cn.stickykee.nativeapp.common.model.FloorplanDoc
import cn.stickykee.nativeapp.common.model.FpPoint
import cn.stickykee.nativeapp.common.model.FpRoom
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 世界坐标（米，Y 向上；平面 x→世界 X，平面 y→世界 Z）。 */
data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun scale(k: Float) = V3(x * k, y * k, z * k)
    fun length() = hypot(hypot(x, y), z)
    fun normalized(): V3 {
        val l = length()
        return if (l < 1e-5f) V3(0f, 1f, 0f) else V3(x / l, y / l, z / l)
    }
}

/** 一个待绘制的平面多边形（统一按 4 边处理，超出的用前 4 点）。 */
data class FpFace(
    val pts: List<V3>,
    val rgb: Int,
    val normal: V3,
    val alpha: Float = 1f,
    val edge: Boolean = false,
)

/** 家具 / 器件贴地阴影（世界坐标中心 + 尺寸，米）。 */
data class FpShadow(val cx: Float, val cz: Float, val w: Float, val d: Float)

/** 房间名锚点（世界坐标，画在几何之上）。 */
data class FpRoomLabel(
    val id: String,
    val name: String,
    val area: Float,
    val x: Float,
    val z: Float,
)

/** 几何包围盒（世界坐标，米）。 */
data class SceneBounds(
    val minX: Float, val maxX: Float,
    val minZ: Float, val maxZ: Float,
    val maxY: Float,
)

/** 构建完成的静态几何：文档变化时重建一次，相机/状态变化只重绘。 */
data class FloorplanScene3D(
    val faces: List<FpFace>,
    /** 家具盒体面：图层可整体隐藏。 */
    val furnitureFaces: List<FpFace>,
    /** 房间地面色块：单独成列，需在阴影/光斑之前绘制。 */
    val roomFaces: List<FpFace>,
    val shadows: List<FpShadow>,
    val labels: List<FpRoomLabel>,
    val bounds: SceneBounds,
    /** 平面（2D）模式下的俯视几何：把墙压到 0.16m。 */
    val flatFaces: List<FpFace>,
    val flatFurnitureFaces: List<FpFace>,
    val flatRoomFaces: List<FpFace>,
    val flatShadows: List<FpShadow>,
)

/**
 * 把 `floorplan_doc` 转成可绘制的面列表——移植 `docs/native-floorplan-prototype.html` 的
 * `buildWalls / boxFaces` 口径：墙按洞口切分（门留空、窗留台+玻璃）、家具按旋转盒体、房间画色块。
 *
 * 关键常量与原型一致：墙高默认 0.72m（能看进每一间）、窗台 0.5m、地板厚度 0.16m。
 */
object FloorplanGeometry {

    private const val CM = 0.01f
    private const val WALL_RGB = 0xF8F6F2
    private const val GLASS_RGB = 0xA8D0E4
    private const val SLAB_RGB = 0xDEDAD1
    private const val FLOOR_RGB = 0xEFEBE2
    private const val FURN_RGB = 0xD6CFC1
    private const val ROOM_RGB = 0xE6E1D7

    fun build(doc: FloorplanDoc, wallHeight: Float = 0.72f): FloorplanScene3D {
        val cx = doc.canvasW / 2f
        val cz = doc.canvasH / 2f
        val floor = doc.floor

        fun wx(x: Float) = (x - cx) * CM
        fun wz(y: Float) = (y - cz) * CM

        val faces = ArrayList<FpFace>(512)
        val roomFaces = ArrayList<FpFace>(8)
        val furnitureFaces = ArrayList<FpFace>(192)
        val shadows = ArrayList<FpShadow>(64)

        // 1. 地板：优先用 web 的 `floorPoly`（用户画的地板轮廓），没有则整块画布铺地。
        //    与 web `FloorplanCanvas3D.buildArchitecture()` 同构：顶面在 y=0，厚度向下。
        val poly = when {
            floor.floorPoly.size >= 3 -> floor.floorPoly
            floor.floorEnabled -> listOf(
                FpPoint(0f, 0f), FpPoint(doc.canvasW, 0f),
                FpPoint(doc.canvasW, doc.canvasH), FpPoint(0f, doc.canvasH),
            )
            else -> emptyList()
        }
        val floorRgb = parseColor(floor.floorColor) ?: FLOOR_RGB
        val thick = floor.floorThickness.coerceIn(0.02f, 1f)
        if (poly.size >= 3) {
            addSlab(faces, poly.map { V3(wx(it.x), 0f, wz(it.y)) }, thick, floorRgb)
        }

        // 2. 房间地面色块（略高于基座，避免 z-fighting）
        val labels = ArrayList<FpRoomLabel>(8)
        floor.rooms.forEach { room ->
            val rgb = parseColor(room.color) ?: roomTint(room)
            addFlatPolygon(roomFaces, room.poly.map { V3(wx(it.x), 0.004f, wz(it.y)) }, rgb, alpha = 0.95f)
            val c = centroid(room.poly) ?: return@forEach
            labels += FpRoomLabel(
                id = room.id,
                name = room.name,
                area = if (room.area > 0f) room.area else polygonArea(room.poly) * CM * CM,
                x = wx(c.x),
                z = wz(c.y),
            )
        }

        // 3. 墙体（按洞口切分）：透明度取 web `wallOpacity`，室内看得进去；
        //    平面模式（压平到 0.16m）改回实心 + 描边，让墙线像图纸一样清楚。
        val flatMode = wallHeight <= 0.25f
        val wallRgb = parseColor(floor.wallColor) ?: WALL_RGB
        val wallAlpha = if (flatMode) 1f else floor.wallOpacity.coerceIn(0.08f, 1f)
        val wallEdge = wallAlpha > 0.75f
        val openingsByWall = floor.openings.groupBy { it.wallId }
        floor.walls.forEach { wall ->
            val ops = openingsByWall[wall.id].orEmpty()
                .sortedBy { it.offset }
                .map { Triple(it.offset, it.width, it.kind) }
            // 洞口 offset 沿整条墙（折线）累计，逐段时传入该段起点的累计长度
            var acc = 0f
            for (i in 0 until wall.pts.size - 1) {
                val a = wall.pts[i]
                val b = wall.pts[i + 1]
                val ax = wx(a.x); val az = wz(a.y)
                val bx = wx(b.x); val bz = wz(b.y)
                val dx = bx - ax; val dz = bz - az
                val len = hypot(dx, dz)
                if (len < 0.02f) continue
                val ux = dx / len; val uz = dz / len
                val thick = wall.thickness

                val pieces = splitByOpenings(len, ops, offsetBase = acc)
                acc += len
                pieces.forEach { piece ->
                    if (piece.end - piece.start <= 0.02f) return@forEach
                    val mid = (piece.start + piece.end) / 2f
                    val px = ax + ux * mid
                    val pz = az + uz * mid
                    val horiz = abs(ux) >= abs(uz)
                    val bw = if (horiz) piece.end - piece.start else thick
                    val bd = if (horiz) thick else piece.end - piece.start
                    when (piece.kind) {
                        null -> addBox(
                            faces, px, pz, bw, bd, wallHeight, 0f, wallRgb,
                            alpha = wallAlpha, edge = wallEdge,
                        )
                        "window" -> {
                            val sill = min(0.5f, wallHeight * 0.55f)
                            addBox(
                                faces, px, pz, bw, bd, sill, 0f, wallRgb,
                                alpha = wallAlpha, edge = wallEdge,
                            )
                            if (wallHeight > sill + 0.08f) {
                                addBox(
                                    faces, px, pz,
                                    if (horiz) bw else 0.05f,
                                    if (horiz) 0.05f else bd,
                                    wallHeight - sill, sill, GLASS_RGB, alpha = 0.42f,
                                )
                            }
                        }
                        else -> Unit // 门：留空（透视能看进去）
                    }
                }
            }
        }

        // 4. 家具盒体 + 贴地阴影
        floor.furniture.forEach { f ->
            val pw = f.w * CM
            val pd = f.d * CM
            val ph = max(0.02f, f.h * CM)
            val y0 = f.elev * CM
            addBox(
                furnitureFaces, wx(f.x), wz(f.y), pw, pd, ph, y0,
                parseColor(f.color) ?: tintFor(f.name, f.id),
                alpha = f.opacity.coerceIn(0.25f, 1f),
                rotDeg = f.rotation,
            )
            shadows += FpShadow(wx(f.x), wz(f.y), pw + 0.30f, pd + 0.30f)
        }

        // 包围盒按真实几何取（地板轮廓可能超出画布，墙体也可能画在画布外）
        val allPts = faces.flatMap { it.pts } + roomFaces.flatMap { it.pts } + furnitureFaces.flatMap { it.pts }
        val bounds = if (allPts.isEmpty()) {
            SceneBounds(-1f, 1f, -1f, 1f, max(wallHeight, 0.4f))
        } else {
            SceneBounds(
                minX = allPts.minOf { it.x },
                maxX = allPts.maxOf { it.x },
                minZ = allPts.minOf { it.z },
                maxZ = allPts.maxOf { it.z },
                maxY = max(wallHeight, 0.4f),
            )
        }

        // 平面模式：同一份几何按 0.16m 压平重算（仅文档/墙高变化时执行）
        val flatScene = if (wallHeight > 0.2f) build(doc, wallHeight = 0.16f) else null

        return FloorplanScene3D(
            faces = faces,
            furnitureFaces = furnitureFaces,
            roomFaces = roomFaces,
            shadows = shadows,
            labels = labels,
            bounds = bounds,
            flatFaces = flatScene?.faces ?: faces,
            flatFurnitureFaces = flatScene?.furnitureFaces ?: furnitureFaces,
            flatRoomFaces = flatScene?.roomFaces ?: roomFaces,
            flatShadows = flatScene?.shadows ?: shadows,
        )
    }

    /** 多边形地板：顶面 + 沿线厚度的侧壁（不支持挖洞，够用于户型轮廓）。 */
    private fun addSlab(out: MutableList<FpFace>, top: List<V3>, thickness: Float, rgb: Int) {
        if (top.size < 3) return
        out += FpFace(top, rgb, V3(0f, 1f, 0f))
        val n = top.size
        for (i in 0 until n) {
            val a = top[i]
            val b = top[(i + 1) % n]
            val fx = b.x - a.x
            val fz = b.z - a.z
            val len = hypot(fx, fz)
            if (len < 1e-4f) continue
            val nx = -fz / len
            val nz = fx / len
            val e = FpFace(
                pts = listOf(
                    V3(a.x, 0f, a.z),
                    V3(b.x, 0f, b.z),
                    V3(b.x, -thickness, b.z),
                    V3(a.x, -thickness, a.z),
                ),
                rgb = (rgb darken 0.82f),
                normal = V3(nx, 0f, nz),
                edge = false,
            )
            out += e
        }
    }

    private data class Piece(val start: Float, val end: Float, val kind: String?)

    /** 沿墙长度切分：实墙 / 洞口。洞口偏移以墙起点为原点（米）。 */
    private fun splitByOpenings(len: Float, ops: List<Triple<Float, Float, String>>, offsetBase: Float): List<Piece> {
        if (ops.isEmpty()) return listOf(Piece(0f, len, null))
        val out = ArrayList<Piece>(ops.size * 2 + 1)
        var cursor = 0f
        ops.forEach { (at, w, kind) ->
            val s = (at - offsetBase).coerceIn(0f, len)
            val e = (at - offsetBase + w).coerceIn(0f, len)
            if (s > cursor + 0.001f) out += Piece(cursor, s, null)
            if (e > s + 0.001f) out += Piece(s, e, kind)
            cursor = max(cursor, e)
        }
        if (cursor < len - 0.001f) out += Piece(cursor, len, null)
        return out
    }

    /** 盒体 → 顶面 + 4 个侧面（底面永不朝向相机）。 */
    private fun addBox(
        out: MutableList<FpFace>,
        cx: Float, cz: Float,
        w: Float, d: Float, h: Float,
        y0: Float,
        rgb: Int,
        alpha: Float = 1f,
        edge: Boolean = false,
        rotDeg: Float = 0f,
    ) {
        if (w <= 0.001f || d <= 0.001f) return
        val rad = Math.toRadians(rotDeg.toDouble()).toFloat()
        val cs = cos(rad); val sn = sin(rad)
        fun corner(sx: Float, sz: Float): Pair<Float, Float> {
            val lx = sx * w / 2f
            val lz = sz * d / 2f
            return (cx + lx * cs - lz * sn) to (cz + lx * sn + lz * cs)
        }
        val c00 = corner(-1f, -1f)
        val c10 = corner(1f, -1f)
        val c11 = corner(1f, 1f)
        val c01 = corner(-1f, 1f)
        val y1 = y0 + h
        val top = (rgb lighten 1.04f)
        if (h > 0.015f) {
            out += FpFace(
                listOf(V3(c00.first, y1, c00.second), V3(c10.first, y1, c10.second), V3(c11.first, y1, c11.second), V3(c01.first, y1, c01.second)),
                top, V3(0f, 1f, 0f), alpha, false,
            )
        }
        // 侧面法线由两条边叉积得出（旋转后的面仍然正确）
        fun side(p0: Pair<Float, Float>, p1: Pair<Float, Float>) {
            val fx = p1.first - p0.first
            val fz = p1.second - p0.second
            val n = V3(-fz, 0f, fx).normalized()
            out += FpFace(
                listOf(V3(p0.first, y0, p0.second), V3(p1.first, y0, p1.second), V3(p1.first, y1, p1.second), V3(p0.first, y1, p0.second)),
                rgb, n, alpha, edge,
            )
        }
        side(c00, c10)
        side(c10, c11)
        side(c11, c01)
        side(c01, c00)
    }

    /** 水平多边形（房间色块）：法线向上。 */
    private fun addFlatPolygon(out: MutableList<FpFace>, pts: List<V3>, rgb: Int, alpha: Float) {
        if (pts.size < 3) return
        out += FpFace(pts, rgb, V3(0f, 1f, 0f), alpha, false)
    }

    private fun centroid(poly: List<FpPoint>): FpPoint? {
        if (poly.isEmpty()) return null
        var sx = 0f; var sy = 0f
        poly.forEach { sx += it.x; sy += it.y }
        return FpPoint(sx / poly.size, sy / poly.size)
    }

    private fun polygonArea(poly: List<FpPoint>): Float {
        if (poly.size < 3) return 0f
        var acc = 0f
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            acc += a.x * b.y - b.x * a.y
        }
        return kotlin.math.abs(acc) / 2f
    }

    /** 房间默认色：按名称关键词给一个稳定的暖冷分区（与原型房间色调同源）。 */
    private fun roomTint(room: FpRoom): Int = when {
        room.name.contains("厨") -> 0xD8F0E4
        room.name.contains("餐") -> 0xF3E6C8
        room.name.contains("主") -> 0xDCE6F3
        room.name.contains("次") || room.name.contains("卧") -> 0xE2DEF2
        room.name.contains("客") -> 0xF1E4D5
        room.name.contains("卫") || room.name.contains("浴") -> 0xD9ECF4
        room.name.contains("阳") || room.name.contains("露") -> 0xDCEBDC
        else -> ROOM_RGB
    }

    private fun tintFor(name: String, id: String): Int {
        return when {
            name.contains("床") || name.contains("榻") -> 0xD9D3C6
            name.contains("沙发") -> 0xCFC7BA
            name.contains("桌") || name.contains("台") -> 0xD2C6B4
            name.contains("柜") || name.contains("架") -> 0xC9C2B4
            name.contains("椅") || name.contains("凳") -> 0xCEC6B8
            else -> {
                val k = (abs(id.hashCode()) % 4)
                (FURN_RGB - k * 0x030201)
            }
        }
    }

    private infix fun Int.lighten(k: Float): Int {
        val r = min(255, (((this shr 16) and 0xFF) * k).toInt())
        val g = min(255, (((this shr 8) and 0xFF) * k).toInt())
        val b = min(255, ((this and 0xFF) * k).toInt())
        return (r shl 16) or (g shl 8) or b
    }

    private infix fun Int.darken(k: Float): Int = this lighten k

    fun parseColor(hex: String?): Int? {
        if (hex == null || !hex.startsWith("#")) return null
        val s = hex.removePrefix("#")
        return runCatching {
            when (s.length) {
                6 -> s.toInt(16)
                3 -> {
                    val r = s[0]; val g = s[1]; val b = s[2]
                    "$r$r$g$g$b$b".toInt(16)
                }
                else -> null
            }
        }.getOrNull()
    }
}
