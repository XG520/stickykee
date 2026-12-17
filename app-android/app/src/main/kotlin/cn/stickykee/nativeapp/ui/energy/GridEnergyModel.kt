package cn.stickykee.nativeapp.ui.energy

import cn.stickykee.nativeapp.common.model.DisplayEntity
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToLong

/**
 * 国家电网（sgcc_power 集成）能源指标。
 * 一个账户下会生成 20 个同级传感器；用户只需要在卡片绑定里选中「国家电网设备」，
 * 卡片按账户自动聚合这些传感器，无需逐个绑定。
 */
enum class GridMetric(
    val label: String,
    val unit: String,
    val sensorKey: String,
    val section: String,
    val decimals: Int = 2,
) {
    YEAR_CHARGE("本年累计电费", "CNY", "current_year_charge", "年度累计"),
    YEAR_USAGE("本年累计电量", "kWh", "current_year_usage", "年度累计"),
    MONTH_COST("本月电费", "CNY", "current_month_cost", "本月"),
    MONTH_PEAK("本月峰时电量", "kWh", "current_month_peak_usage", "本月"),
    MONTH_VALLEY("本月谷时电量", "kWh", "current_month_valley_usage", "本月"),
    MONTH_TIP("本月尖峰电量", "kWh", "current_month_tip_usage", "本月"),
    MONTH_FLAT("本月平段电量", "kWh", "current_month_flat_usage", "本月"),
    MONTH_USAGE("本月用电量", "kWh", "current_month_usage", "本月"),
    HISTORY_OWE("历史欠费", "CNY", "history_owe", "账户与结算"),
    LAST_SETTLED_CHARGE("上一结算月电费", "CNY", "last_settled_month_charge", "账户与结算"),
    LAST_SETTLED_USAGE("上一结算月电量", "kWh", "last_settled_month_usage", "账户与结算"),
    LAST_METER_READING("上月抄表读数", "", "last_month_meter_reading", "账户与结算"),
    STALE_DAYS("数据滞后天数", "天", "data_staleness_days", "账户与结算", decimals = 0),
    AMOUNT_DUE("应交金额", "CNY", "amount_due", "账户与结算"),
    ACCOUNT_BALANCE("账户余额", "CNY", "account_balance", "账户与结算"),
    DAILY_PEAK("昨日峰时电量", "kWh", "latest_daily_peak_usage", "昨日"),
    DAILY_VALLEY("昨日谷时电量", "kWh", "latest_daily_valley_usage", "昨日"),
    DAILY_TIP("昨日尖峰电量", "kWh", "latest_daily_tip_usage", "昨日"),
    DAILY_FLAT("昨日平段电量", "kWh", "latest_daily_flat_usage", "昨日"),
    DAILY_USAGE("昨日用电量", "kWh", "latest_daily_usage", "昨日");

    companion object {
        /** 按 entity_id 后缀或友好名称后缀识别指标（兼容同一账户的重复实体）。 */
        fun fromEntity(e: DisplayEntity): GridMetric? {
            val id = e.entityId
            values().firstOrNull { id.endsWith("_${it.sensorKey}") }?.let { return it }
            val name = e.friendlyName.trim()
            return values().firstOrNull { name.endsWith(it.label) }
        }
    }
}

/** 把 HA 原始状态格式化成卡片/详情展示文本。 */
fun formatGridState(state: String?, metric: GridMetric): String {
    val raw = state?.trim().orEmpty()
    if (raw.isEmpty() || raw.equals("unavailable", ignoreCase = true)) return "—"
    if (raw.equals("unknown", ignoreCase = true)) return "未知"
    val v = raw.toDoubleOrNull() ?: return raw
    if (metric == GridMetric.STALE_DAYS) {
        val n = if (v == v.roundToLong().toDouble()) v.roundToLong().toString() else String.format(Locale.US, "%.1f", v)
        return "$n 天"
    }
    val num = String.format(Locale.US, "%.${metric.decimals}f", v)
    return when (metric.unit) {
        "CNY" -> "¥$num"
        "kWh" -> "$num kWh"
        "" -> num
        else -> "$num ${metric.unit}"
    }
}

/** 单个指标的读数；entity 为空表示当前账户没有该传感器。 */
data class GridReading(
    val metric: GridMetric,
    val entity: DisplayEntity?,
    val rawState: String,
) {
    val value: Double? = rawState.trim().toDoubleOrNull()
    val display: String = formatGridState(rawState, metric)
    val isKnown: Boolean get() = value != null
    val numeric: Double get() = value ?: 0.0

    /** 只保留数字（不带单位），用于卡片大字号展示。 */
    fun numberText(): String {
        val v = value ?: return display
        return String.format(Locale.US, "%.${metric.decimals}f", v)
    }
}

/** 国家电网设备（一个户号/账户）聚合后的数据。 */
data class GridEnergyAccount(
    val key: String,
    val title: String,
    val region: String,
    val accountSuffix: String,
    val anchorEntityId: String,
    val readings: Map<GridMetric, GridReading>,
    val sensorCount: Int,
) {
    operator fun get(metric: GridMetric): GridReading =
        readings[metric] ?: GridReading(metric, null, "")

    fun value(metric: GridMetric): Double? = get(metric).value

    fun display(metric: GridMetric): String = get(metric).display

    /** 绑定列表右侧展示的摘要：优先账户余额，其次本年累计电费。 */
    val balanceDisplay: String
        get() = when {
            get(GridMetric.ACCOUNT_BALANCE).entity != null -> get(GridMetric.ACCOUNT_BALANCE).display
            get(GridMetric.YEAR_CHARGE).entity != null -> get(GridMetric.YEAR_CHARGE).display
            else -> "—"
        }

    val staleDays: Long? get() = value(GridMetric.STALE_DAYS)?.roundToLong()

    /** 最近一次有效更新时间文本 HH:mm。 */
    val updatedTime: String
        get() {
            val raw = readings.values.mapNotNull { it.entity?.lastUpdated }.maxOrNull().orEmpty()
            val t = raw.substringAfter('T', raw).take(5)
            return if (t.length == 5 && t.contains(':')) t else "—"
        }
}

private fun attrString(e: DisplayEntity, key: String): String? {
    val obj = e.attributes as? JsonObject ?: return null
    val v = obj[key] as? JsonPrimitive ?: return null
    return runCatching { v.jsonPrimitive.content }.getOrNull()
}

/** 是否是 sgcc_power 集成产出的传感器（带账户属性，且能匹配到已知指标）。 */
fun isStateGridSensor(e: DisplayEntity): Boolean {
    if (e.domain != "sensor") return false
    val obj = e.attributes as? JsonObject ?: return false
    if (!obj.containsKey("account_suffix") && !obj.containsKey("address")) return false
    return GridMetric.fromEntity(e) != null
}

private fun accountKey(e: DisplayEntity): String {
    val address = attrString(e, "address")?.trim().orEmpty()
    if (address.isNotEmpty()) return address
    val suffix = attrString(e, "account_suffix")?.trim().orEmpty()
    if (suffix.isNotEmpty()) return "suffix:$suffix"
    return e.entityId
}

/** 同一指标存在多个实体时，优先用友好名称短、可读的（如「资阳 账户余额」而不是长 ID）。 */
private fun cleanliness(e: DisplayEntity): Int {
    val n = e.friendlyName.trim()
    val ugly = n.isEmpty() || n.any { it.isDigit() } || n.contains(':')
    return (if (ugly) 10_000 else 0) + n.length
}

private fun regionFromName(name: String, metric: GridMetric): String {
    val trimmed = name.trim()
    if (!trimmed.endsWith(metric.label)) return ""
    val prefix = trimmed.dropLast(metric.label.length).trim()
    return prefix.takeIf { it.isNotBlank() && it.length <= 8 && it.none { ch -> ch.isDigit() } }.orEmpty()
}

private fun deriveSuffix(e: DisplayEntity): String {
    attrString(e, "account_suffix")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val m = Regex("_(\\d{4,})_[a-z0-9_]+$").find(e.entityId)
    return m?.groupValues?.getOrNull(1) ?: "账户"
}

private fun buildAccount(key: String, list: List<DisplayEntity>): GridEnergyAccount {
    val readings = LinkedHashMap<GridMetric, GridReading>()
    var region = ""
    GridMetric.values().forEach { metric ->
        val chosen = list.filter { GridMetric.fromEntity(it) == metric }.minByOrNull(::cleanliness)
        if (chosen != null) {
            readings[metric] = GridReading(metric, chosen, chosen.state)
            if (region.isEmpty()) region = regionFromName(chosen.friendlyName, metric)
        }
    }
    val sample = readings.values.firstOrNull()?.entity ?: list.first()
    val anchor = readings[GridMetric.ACCOUNT_BALANCE]?.entity?.entityId
        ?: readings[GridMetric.YEAR_CHARGE]?.entity?.entityId
        ?: readings.values.firstOrNull()?.entity?.entityId
        ?: list.first().entityId
    return GridEnergyAccount(
        key = key,
        title = if (region.isNotBlank()) "国家电网 · $region" else "国家电网",
        region = region,
        accountSuffix = deriveSuffix(sample),
        anchorEntityId = anchor,
        readings = readings,
        sensorCount = readings.size,
    )
}

/** 扫描全部实体，返回去重后的国家电网设备（按账户分组）。 */
fun gridEnergyAccounts(entities: Map<String, DisplayEntity>): List<GridEnergyAccount> {
    val sg = entities.values.filter(::isStateGridSensor)
    if (sg.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<DisplayEntity>>()
    sg.forEach { e -> grouped.getOrPut(accountKey(e)) { mutableListOf() }.add(e) }
    return grouped.map { (key, list) -> buildAccount(key, list) }
        .sortedWith(compareBy({ it.region.ifBlank { it.accountSuffix } }, { it.accountSuffix }))
}

/**
 * 通过卡片保存的锚点实体（任一国家电网传感器）找回其所属的完整账户。
 * 集成重载 / 实体 ID 变更时，只要同账户还有其他传感器仍能解析。
 */
fun resolveGridEnergy(anchorEntityId: String, entities: Map<String, DisplayEntity>): GridEnergyAccount? {
    if (anchorEntityId.isBlank() || entities.isEmpty()) return null
    val anchor = entities[anchorEntityId]
    val accounts = gridEnergyAccounts(entities)
    if (accounts.isEmpty()) return null
    if (anchor != null && isStateGridSensor(anchor)) {
        val key = accountKey(anchor)
        accounts.firstOrNull { it.key == key }?.let { return it }
    }
    if (anchor != null) {
        val metric = GridMetric.fromEntity(anchor)
        val suffix = attrString(anchor, "account_suffix")?.trim()
        if (metric != null && !suffix.isNullOrEmpty()) {
            accounts.firstOrNull { acc ->
                acc.sensorCount > 0 && acc.accountSuffix == suffix && acc.readings[metric] != null
            }?.let { return it }
        }
    }
    // 兜底：按账户后缀唯一匹配；多账户时不猜。
    val suffix = anchor?.let { attrString(it, "account_suffix") }?.trim().orEmpty()
    if (suffix.isNotEmpty()) {
        accounts.firstOrNull { it.accountSuffix == suffix }?.let { return it }
    }
    return accounts.singleOrNull()
}

/** 分时指标集合：尖峰 / 峰 / 平 / 谷（固定顺序与配色一一对应）。 */
val MONTH_BREAKDOWN_METRICS = listOf(
    GridMetric.MONTH_TIP,
    GridMetric.MONTH_PEAK,
    GridMetric.MONTH_FLAT,
    GridMetric.MONTH_VALLEY,
)

val DAILY_BREAKDOWN_METRICS = listOf(
    GridMetric.DAILY_TIP,
    GridMetric.DAILY_PEAK,
    GridMetric.DAILY_FLAT,
    GridMetric.DAILY_VALLEY,
)

val GRID_BREAKDOWN_LABELS = listOf("尖峰", "峰", "平", "谷")