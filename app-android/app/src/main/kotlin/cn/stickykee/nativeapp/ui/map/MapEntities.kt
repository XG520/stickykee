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
    /** GPS 精度（米），无则 null。 */
    val accuracy: Double?,
)

data class ZoneMark(
    val entityId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radius: Double,
    val isHome: Boolean,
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
        if (domain != "person" && domain != "device_tracker") return@mapNotNull null
        val a = attrs(e.attributes) ?: return@mapNotNull null
        val lat = num(a, "latitude") ?: return@mapNotNull null
        val lng = num(a, "longitude") ?: return@mapNotNull null
        if (!lat.isFinite() || !lng.isFinite() || (lat == 0.0 && lng == 0.0)) return@mapNotNull null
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
            accuracy = num(a, "gps_accuracy"),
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

    /** 家的区域：优先 zone.home，没有时退回第一个 zone（与 Web 端 homeZone 一致）。 */
    fun homeZone(zones: List<ZoneMark>): ZoneMark? = zones.firstOrNull { it.isHome } ?: zones.firstOrNull()

    /** 在家人数 / 总人数，用于地图顶部摘要。 */
    fun homeCount(persons: List<PersonMark>): Int = persons.count { it.home }

    private fun attrs(el: JsonElement?): Map<String, JsonElement>? =
        runCatching { el?.jsonObject }.getOrNull()

    private fun num(a: Map<String, JsonElement>, key: String): Double? =
        runCatching { a[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

    private fun str(a: Map<String, JsonElement>, key: String): String =
        runCatching { a[key]?.jsonPrimitive?.content }.getOrDefault(null).orEmpty()
}
