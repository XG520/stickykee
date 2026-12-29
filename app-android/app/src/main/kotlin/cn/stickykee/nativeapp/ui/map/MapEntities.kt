package cn.stickykee.nativeapp.ui.map

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.DomainOf
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 地图标记解析：把 HA 实体快照转成「人员位置」与「家/区域」两类标记。
 *
 * 纯 Kotlin 逻辑、不依赖 Android/高德 SDK，便于单测；口径与 Web 端
 * app/src/composables/useLive.js 的 usePersonMarkers / useZones 对齐：
 *  - 人员：person / device_tracker 且 attributes 含合法 latitude/longitude；
 *  - 区域：zone 且 attributes 含合法 latitude/longitude，radius 默认 100；
 *  - 在家/离家：personStateInfo(state)（home→在家，not_home/away→离家，其余原样）；
 *  - 头像：优先用户资料中关联该实体的自定义头像，其次 HA entity_picture。
 *
 * attributes 是自由 JSON，服务端可能给 null/字符串/缺字段，一律宽松解析，
 * 单个实体解析失败不能影响其余标记。
 */
data class PersonMark(
    val entityId: String,
    val name: String,
    val domain: String,
    val lat: Double,
    val lng: Double,
    val home: Boolean,
    val stateLabel: String,
    /** 用户资料里关联该实体的自定义头像（data URL），为空表示未关联。 */
    val avatar: String,
    /** HA 实体图片 entity_picture（通常是 /api/... 相对路径），为空表示没有。 */
    val picture: String,
    /** 位置描述：location_name / source / state 依次兜底。 */
    val location: String,
    /** HA person 实体指向的定位源（通常是 device_tracker.xxx），用于关联设备定位历史。 */
    val source: String = "",
    /** GPS 精度（米），无则 null。 */
    val accuracy: Double?,
    /** 实体最后更新时间（HA RFC3339 字符串），用于信息卡片展示。 */
    val lastUpdated: String = "",
)

data class ZoneMark(
    val entityId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radius: Double,
    val isHome: Boolean,
)

/**
 * 轨迹数据源。
 *
 * 设备实际把定位历史写在**设备下的「所在位置」传感器**里
 * （geocoded_location，例如 sensor.xiao_mi_15_3_suo_zai_wei_zhi_2），
 * 其 attributes 带 latitude/longitude（Web 上报）或 lat/lng（原生上报）；
 * 官方 device_tracker 的历史状态常常只有 home/not_home，坐标点很少。
 * 因此传感器源优先，device_tracker / person 作为兼容兜底。
 * 后端 /history/track 按 entity 查 HA /api/history/period 并抽经纬度。
 */
data class TrackSource(
    val entityId: String,
    val name: String,
    val isDevice: Boolean,
    /** 是否为设备下「所在位置」传感器（定位历史的主要载体）。 */
    val isLocationSensor: Boolean = false,
    /** 传感器归属的设备名（从 friendly_name 剥离「所在位置」得到），用于关联人员头像。 */
    val deviceName: String = "",
)

object MapEntities {

    /** 人员状态解析，对齐 Web 端 personStateInfo。 */
    fun personStateInfo(state: String): Pair<Boolean, String> = when (state.lowercase()) {
        "home" -> true to "在家"
        "away", "not_home" -> false to "离家"
        else -> false to (state.ifBlank { "未知" })
    }

    fun parsePersons(
        entities: Collection<DisplayEntity>,
        avatarForEntity: (String) -> String = { "" },
    ): List<PersonMark> = entities.mapNotNull { e ->
        val domain = e.domain.ifBlank { DomainOf(e.entityId) }
        // 位置状态只认 HA 原生 person / device_tracker：
        // 所在位置传感器（geocoded_location）只作为历史轨迹数据源，不参与在家/离家判定。
        if (domain != "person" && domain != "device_tracker") return@mapNotNull null
        val a = attrs(e.attributes) ?: return@mapNotNull null
        val (lat, lng) = geo(a) ?: return@mapNotNull null
        val (home, label) = personStateInfo(e.state)
        PersonMark(
            entityId = e.entityId,
            name = e.friendlyName.ifBlank { e.entityId },
            domain = domain,
            lat = lat,
            lng = lng,
            home = home,
            stateLabel = label,
            avatar = runCatching { avatarForEntity(e.entityId) }.getOrDefault(""),
            picture = str(a, "entity_picture"),
            location = str(a, "location_name").ifBlank { str(a, "source") }
                .ifBlank { e.state },
            source = str(a, "source"),
            accuracy = num(a, "gps_accuracy") ?: num(a, "accuracy"),
            lastUpdated = e.lastUpdated,
        )
    }.sortedBy { it.name.lowercase() }

    fun parseZones(entities: Collection<DisplayEntity>): List<ZoneMark> = entities.mapNotNull { e ->
        val domain = e.domain.ifBlank { DomainOf(e.entityId) }
        if (domain != "zone") return@mapNotNull null
        val a = attrs(e.attributes) ?: return@mapNotNull null
        val lat = num(a, "latitude") ?: return@mapNotNull null
        val lng = num(a, "longitude") ?: return@mapNotNull null
        if (!lat.isFinite() || !lng.isFinite() || (lat == 0.0 && lng == 0.0)) return@mapNotNull null
        val radius = num(a, "radius")?.takeIf { it > 0 } ?: 100.0
        ZoneMark(
            entityId = e.entityId,
            name = e.friendlyName.ifBlank { e.entityId },
            lat = lat,
            lng = lng,
            radius = radius,
            isHome = e.entityId == "zone.home",
        )
    }.sortedWith(compareByDescending<ZoneMark> { it.isHome }.thenBy { it.name.lowercase() })

    /**
     * 轨迹可选来源：优先「位置传感器」（设备下的 geocoded_location / 所在位置），
     * 再登记 device_tracker，并把 person 经 attributes.source 映射到它的 device_tracker。
     * 按 entityId 去重，传感器排前、其余按名称排序。
     * 不要求当前 attributes 带经纬度——设备可能只在历史里上报过定位。
     */
    fun trackSources(entities: Collection<DisplayEntity>): List<TrackSource> {
        val sensors = linkedMapOf<String, TrackSource>()
        val out = linkedMapOf<String, TrackSource>()
        val persons = mutableListOf<Pair<DisplayEntity, Map<String, JsonElement>?>>()
        entities.forEach { e ->
            val domain = e.domain.ifBlank { DomainOf(e.entityId) }
            when {
                domain == "sensor" && isLocationSensor(e, attrs(e.attributes)) -> {
                    val name = e.friendlyName.ifBlank { e.entityId }
                    sensors[e.entityId] = TrackSource(
                        entityId = e.entityId,
                        name = name,
                        isDevice = false,
                        isLocationSensor = true,
                        deviceName = deviceNameOf(e),
                    )
                }
                domain == "device_tracker" -> out[e.entityId] = TrackSource(
                    e.entityId, e.friendlyName.ifBlank { e.entityId }, true,
                )
                domain == "person" -> persons.add(e to attrs(e.attributes))
            }
        }
        persons.forEach { (e, a) ->
            val name = e.friendlyName.ifBlank { e.entityId }
            val src = a?.let { str(it, "source") }.orEmpty()
            if (src.startsWith("device_tracker.")) {
                out.putIfAbsent(src, TrackSource(src, name, true))
            } else if (a != null && num(a, "latitude") != null) {
                // 没有 source 的兜底：person 自身带经纬度时仍可用（HA 历史可能记录了坐标）
                out.putIfAbsent(e.entityId, TrackSource(e.entityId, name, false))
            }
        }
        // 位置传感器是定位历史的真正载体，放在列表最前，默认选中它
        return sensors.values + out.values.sortedBy { it.name.lowercase() }
    }

    /** 设备下「所在位置」传感器识别：中文名 / entity_id 拼音 / 长名经纬度属性。 */
    private fun isLocationSensor(e: DisplayEntity, a: Map<String, JsonElement>?): Boolean {
        val id = e.entityId.substringAfter('.').lowercase()
        val name = e.friendlyName
        if (name.contains("所在位置") || name.contains("地理位置") ||
            id.contains("suo_zai_wei_zhi") || id.contains("geocoded_location")
        ) return true
        // 兜底：名称/ID 带「位置」且当前 attributes 有坐标（Web 长名 / 原生短名均可）。
        // 车速、GPS 精度等同源 GPS 组传感器也带 lat/lng，但名称不含「位置」，不会被误收。
        val hasGeo = a != null && (
            (num(a, "latitude") != null && num(a, "longitude") != null) ||
                (num(a, "lat") != null && num(a, "lng") != null)
            )
        return hasGeo && (name.contains("位置") || id.contains("location"))
    }

    /** 「小米15-3 所在位置 2」→「小米15-3」，用于把传感器关联回设备/人员。 */
    private fun deviceNameOf(e: DisplayEntity): String {
        val name = e.friendlyName.trim()
        val idx = name.indexOf("所在位置")
        if (idx > 0) return name.substring(0, idx).trim().trimEnd('-', ' ', '_', '·')
        return ""
    }

    /** 家的区域：优先 zone.home，没有时退回第一个 zone（与 Web 端 homeZone 一致）。 */
    fun homeZone(zones: List<ZoneMark>): ZoneMark? = zones.firstOrNull { it.isHome } ?: zones.firstOrNull()

    /** 在家人数 / 总人数，用于地图顶部摘要。 */
    fun homeCount(persons: List<PersonMark>): Int = persons.count { it.home }

    private fun attrs(el: JsonElement?): Map<String, JsonElement>? =
        runCatching { el?.jsonObject }.getOrNull()

    /** 读取坐标：优先 latitude/longitude，兼容原生上报的 lat/lng；过滤 0,0 与非有限值。 */
    private fun geo(a: Map<String, JsonElement>): Pair<Double, Double>? {
        val lat = num(a, "latitude") ?: num(a, "lat") ?: return null
        val lng = num(a, "longitude") ?: num(a, "lng") ?: return null
        if (!lat.isFinite() || !lng.isFinite() || (lat == 0.0 && lng == 0.0)) return null
        return lat to lng
    }

    private fun num(a: Map<String, JsonElement>, key: String): Double? =
        runCatching { a[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

    private fun str(a: Map<String, JsonElement>, key: String): String =
        runCatching { a[key]?.jsonPrimitive?.content }.getOrDefault(null).orEmpty()
}
