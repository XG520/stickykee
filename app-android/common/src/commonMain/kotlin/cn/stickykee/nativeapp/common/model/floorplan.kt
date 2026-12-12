package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * 户型图文档（`user_prefs.floorplan_doc`，JSON 字符串）解析与域推导。
 *
 * 与 Web 端 `app/src/utils/floorplanDoc.js` 同构：画布坐标单位 **cm**（默认 1000×800），
 * 墙高 / 墙厚 / 洞口尺寸单位 **米**，家具 `w/d/h` 为 cm，`elev` 为 cm。
 * 原生端只读该文档（编辑仍走 Web `/apk/floorplan`），因此解析后立即归一化为可直接渲染的模型。
 */

/** 画布平面点（cm，y 轴向下，与 Web 画布一致）。 */
data class FpPoint(val x: Float, val y: Float)

/** 墙体中心线：`pts` 折线 + 墙高（米）+ 墙厚（米）。 */
data class FpWall(
    val id: String,
    val pts: List<FpPoint>,
    val height: Float,
    val thickness: Float,
)

/** 门窗洞口：沿所属墙的偏移 `offset`（米）与宽高（米）。 */
data class FpOpening(
    val id: String,
    val wallId: String,
    val offset: Float,
    val width: Float,
    val height: Float,
    val kind: String, // door / window
)

/** 家具盒体：`x/y` 为平面中心（cm），`w/d/h` 尺寸（cm），`rotation` 为绕 Y 轴角度（度）。 */
data class FpFurniture(
    val id: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val d: Float,
    val h: Float,
    val rotation: Float,
    val elev: Float,
    val name: String,
    /** 家具主色（web `color`，如 `#e8e2d8`）。 */
    val color: String? = null,
    val opacity: Float = 1f,
)

/** 房间：`poly` 为平面多边形（cm），`area` 单位 ㎡。 */
data class FpRoom(
    val id: String,
    val name: String,
    val area: Float,
    val poly: List<FpPoint>,
    val color: String?,
)

/** 设备落点：`x/y` 为浮标锚点（cm），`size` 为图标大小（画布单位）。 */
data class FpDevice(
    val id: String,
    val entityId: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val roomId: String?,
    val name: String,
)

/** 灯光点位：可作氛围光斑（`range` 为半径 cm）。 */
data class FpLight(
    val id: String,
    val name: String,
    val x: Float,
    val y: Float,
    val color: String?,
    val intensity: Float,
    val range: Float,
)

/** 单楼层。本期只渲染第 0 层。 */
data class FpFloor(
    val name: String,
    val walls: List<FpWall>,
    val openings: List<FpOpening>,
    val furniture: List<FpFurniture>,
    val rooms: List<FpRoom>,
    val devices: List<FpDevice>,
    val lights: List<FpLight>,
    /** 墙体透明度（web `wallOpacity`，0.08~1）：0.4 时墙体像磨砂玻璃，能看进每一间。 */
    val wallOpacity: Float = 0.4f,
    /** 墙体调色（web `wallColor`，空串表示用默认白）。 */
    val wallColor: String? = null,
    /** 地板轮廓（web `floorPoly`，cm）；为空时按整块画布铺地。 */
    val floorPoly: List<FpPoint> = emptyList(),
    val floorEnabled: Boolean = true,
    /** 地板厚度（cm，web `floorThickness` 默认 10）。 */
    val floorThickness: Float = 10f,
    val floorColor: String? = null,
) {
    /** 真实墙高（米）：文档里最高的那面墙，缺省 2.8。 */
    val maxWallHeight: Float
        get() = walls.maxOfOrNull { it.height } ?: 2.8f
}

/** 整份户型文档。 */
data class FloorplanDoc(
    val canvasW: Float,
    val canvasH: Float,
    val floor: FpFloor,
) {
    /** 是否具备可渲染几何：有墙或房间或家具即成立。 */
    val hasGeometry: Boolean
        get() = floor.walls.isNotEmpty() || floor.rooms.isNotEmpty() || floor.furniture.isNotEmpty()
}

/** 域色板 / 标签 / 主实体优先级（与 Web `PRIMARY_DOMAINS` 对齐）。 */
object FloorplanDomains {

    /** 主实体优先级：一个设备挂多实体时按此顺序取主实体。 */
    val PRIMARY_DOMAINS = listOf(
        "light", "climate", "cover", "fan", "switch", "plug", "media_player", "lock",
    )

    /** 可控域（支持下发服务）。 */
    private val CONTROLLABLE = setOf(
        "light", "climate", "cover", "fan", "switch", "plug", "media_player", "lock", "input_boolean",
    )

    fun isControllable(domain: String): Boolean = domain in CONTROLLABLE

    fun label(domain: String): String = when (domain) {
        "light" -> "灯光"
        "climate" -> "空调"
        "cover" -> "窗帘"
        "media_player" -> "影音"
        "switch", "plug" -> "插座"
        "fan" -> "风扇"
        "lock" -> "门锁"
        "sensor", "binary_sensor" -> "传感器"
        else -> domain
    }

    /** 域主色（`0xRRGGBB`），浮标底色 / 图标 / 面板强调色同源。 */
    fun color(domain: String): Int = when (domain) {
        "light" -> 0xFFB46B
        "climate" -> 0x6EB6FF
        "cover" -> 0xA0B2D0
        "media_player" -> 0x7EE0C0
        "switch", "plug" -> 0xFFD166
        "fan" -> 0x7FD1E8
        "lock" -> 0xFF9E9E
        else -> 0xB0C6D6
    }

    /**
     * 从实体列表挑主实体：按 [PRIMARY_DOMAINS] 顺序取首个，否则取第一个。
     * 单实体设备（最常见）直接返回自身。
     */
    fun pickPrimary(entityIds: List<String>): String? {
        val ids = entityIds.filter { it.isNotBlank() }
        if (ids.isEmpty()) return null
        for (domain in PRIMARY_DOMAINS) {
            ids.firstOrNull { DomainOf(it) == domain }?.let { return it }
        }
        return ids.firstOrNull { DomainOf(it) != "sensor" && DomainOf(it) != "binary_sensor" } ?: ids.first()
    }

    /** 开关类语义：「开」状态集合（覆盖各域常见 state 取值）。 */
    fun isActive(domain: String, state: String): Boolean = when (domain) {
        "cover" -> state == "open" || state == "opening"
        "media_player" -> state == "playing" || state == "buffering"
        "lock" -> state == "unlocked"
        "sensor", "binary_sensor" -> false
        else -> state == "on" || state == "auto" || state == "heat" || state == "cool" ||
            state == "heat_cool" || state == "dry" || state == "fan_only"
    }

    /** 只读语义：传感器等不提供开关。 */
    fun isReadOnly(domain: String): Boolean = !isControllable(domain)
}

/** `floorplan_doc` 解析入口：失败 / 空文档返回 null，由页面走空态。 */
object FloorplanDocParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String?): FloorplanDoc? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val canvas = root.obj("canvas")
        val canvasW = canvas?.num("w")?.takeIf { it > 0f } ?: 1000f
        val canvasH = canvas?.num("h")?.takeIf { it > 0f } ?: 800f
        val floors = root.arr("floors") ?: return null
        val first = floors.firstOrNull()?.asObject() ?: return null

        val wallRecords = first.arr("walls").orEmpty().mapNotNull { el ->
            val o = el.asObject() ?: return@mapNotNull null
            val pts = o.arr("pts").orEmpty().mapNotNull { parsePoint(it) }
            if (pts.size < 2) return@mapNotNull null
            FpWall(
                id = o.str("id").orEmpty(),
                pts = pts,
                // 墙高缺省 2.7m；0 或负值视为缺省
                height = (o.num("h") ?: 2.7f).takeIf { it > 0.2f } ?: 2.7f,
                thickness = normalizeThickness(o.num("t")),
            )
        }

        val openings = first.arr("openings").orEmpty().mapNotNull { el ->
            val o = el.asObject() ?: return@mapNotNull null
            val wallId = o.str("wallId") ?: return@mapNotNull null
            FpOpening(
                id = o.str("id").orEmpty(),
                wallId = wallId,
                // 洞口尺寸与偏移在 web 文档里是 cm，几何层统一按米用
                offset = normalizeMeters(o.num("offset") ?: 0f),
                width = normalizeMeters(o.num("width") ?: 90f).coerceAtLeast(0.05f),
                height = normalizeMeters(o.num("height") ?: 200f).coerceAtLeast(0.05f),
                kind = o.str("kind") ?: "door",
            )
        }

        val furniture = first.arr("furniture").orEmpty().mapNotNull { el ->
            val o = el.asObject() ?: return@mapNotNull null
            FpFurniture(
                id = o.str("id").orEmpty(),
                x = o.num("x") ?: 0f,
                y = o.num("y") ?: 0f,
                w = normalizeCm(o.num("w"), 60f),
                d = normalizeCm(o.num("d"), 60f),
                h = normalizeCm(o.num("h"), 60f),
                rotation = o.num("rotation") ?: 0f,
                elev = o.num("elev") ?: 0f,
                name = o.str("name").orEmpty(),
                color = o.str("color")?.takeIf { it.startsWith("#") },
                opacity = (o.num("opacity") ?: 1f).coerceIn(0.2f, 1f),
            )
        }

        val rooms = first.arr("rooms").orEmpty().mapNotNull { el ->
            val o = el.asObject() ?: return@mapNotNull null
            val poly = o.arr("poly").orEmpty().mapNotNull { parsePoint(it) }
            if (poly.size < 3) return@mapNotNull null
            FpRoom(
                id = o.str("id").orEmpty(),
                name = o.str("name") ?: "房间",
                area = o.num("area") ?: 0f,
                poly = poly,
                color = o.str("color")?.takeIf { it.startsWith("#") },
            )
        }

        val devices = first.arr("devices").orEmpty().mapNotNull { el ->
            val o = el.asObject() ?: return@mapNotNull null
            val entityId = o.str("entityId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            FpDevice(
                id = o.str("id") ?: entityId,
                entityId = entityId,
                x = o.num("x") ?: 0f,
                y = o.num("y") ?: 0f,
                size = o.num("size") ?: 26f,
                roomId = o.str("roomId"),
                name = o.str("name")?.takeIf { it.isNotBlank() } ?: entityId.substringAfter('.'),
            )
        }

        val lights = first.arr("lights").orEmpty().mapNotNull { el ->
            val o = el.asObject() ?: return@mapNotNull null
            FpLight(
                id = o.str("id").orEmpty(),
                name = o.str("name").orEmpty(),
                x = o.num("x") ?: 0f,
                y = o.num("y") ?: 0f,
                color = o.str("color")?.takeIf { it.startsWith("#") },
                intensity = o.num("intensity") ?: 1f,
                range = o.num("range") ?: 200f,
            )
        }

        val floor = FpFloor(
            name = first.str("name") ?: "一层",
            walls = wallRecords,
            openings = openings,
            furniture = furniture,
            rooms = rooms,
            devices = devices,
            lights = lights,
            wallOpacity = (first.num("wallOpacity") ?: 0.4f).coerceIn(0.08f, 1f),
            wallColor = first.str("wallColor")?.takeIf { it.startsWith("#") },
            floorPoly = first.arr("floorPoly").orEmpty().mapNotNull { parsePoint(it) },
            floorEnabled = first.bool("floorEnabled") ?: true,
            floorThickness = normalizeMeters(first.num("floorThickness") ?: 10f).coerceIn(0.02f, 1f),
            floorColor = first.str("floorColor")?.takeIf { it.startsWith("#") },
        )
        return FloorplanDoc(canvasW = canvasW, canvasH = canvasH, floor = floor)
    }

    /** 墙厚：<=0.5 视为米，>0.5 视为 cm（旧文档有写 12 的）。 */
    private fun normalizeThickness(t: Float?): Float {
        val v = t ?: 0.12f
        val meters = if (v > 0.5f) v / 100f else v
        return meters.coerceIn(0.04f, 0.6f)
    }

    /** 洞口尺寸 / 偏移：web 文档写 cm（90、200），兼容已写成米的旧文档。 */
    private fun normalizeMeters(v: Float): Float = if (v > 5f) v / 100f else v

    /** 点位：兼容 `[x,y]` 数组（web 文档）与 `{x,y}` 对象（旧文档），单位 cm。 */
    private fun parsePoint(el: JsonElement): FpPoint? = when (el) {
        is JsonArray -> {
            val x = (el.getOrNull(0) as? JsonPrimitive)?.content?.toFloatOrNull()
            val y = (el.getOrNull(1) as? JsonPrimitive)?.content?.toFloatOrNull()
            if (x != null && y != null) FpPoint(x, y) else null
        }
        is JsonObject -> FpPoint(el.num("x") ?: 0f, el.num("y") ?: 0f)
        else -> null
    }

    /** 家具尺寸：<=5 视为米（旧文档混用），否则按 cm。 */
    private fun normalizeCm(v: Float?, fallback: Float): Float {
        val raw = v ?: fallback
        val cm = if (raw in 0.001f..5f) raw * 100f else raw
        return cm.coerceIn(4f, 800f)
    }
}

// ---------- JSON 读取小工具（避免在业务代码里散落类型判断） ----------

private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

private fun JsonObject.obj(key: String): JsonObject? = (this[key] as? JsonObject)

private fun JsonObject.arr(key: String): JsonArray? = (this[key] as? JsonArray)

private fun JsonArray.asObjects(): List<JsonObject> = mapNotNull { it as? JsonObject }

private fun JsonObject.str(key: String): String? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is kotlinx.serialization.json.JsonNull) return null
    return p.content.takeIf { it.isNotEmpty() && it != "null" }
}

private fun JsonObject.num(key: String): Float? = str(key)?.toFloatOrNull()

private fun JsonObject.bool(key: String): Boolean? = when (str(key)?.lowercase()) {
    "true", "1" -> true
    "false", "0" -> false
    else -> null
}
