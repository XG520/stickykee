package cn.stickykee.nativeapp.ui.telecom

import cn.stickykee.nativeapp.common.model.DisplayEntity
import java.util.Locale

/**
 * 话费 / 流量 / 语音 / 短信套餐指标。
 *
 * 常见集成会为同一个手机号生成一组 `sensor.<carrier>_<phone>_<metric>` 实体。
 * 用户只需选择其中一个账户锚点，卡片按手机号 / 集成前缀聚合全部传感器，
 * 不需要逐项绑定。名称匹配仅作为 entity_id 变化时的兜底。
 */
enum class TelecomMetric(
    val label: String,
    val sensorKey: String,
    val section: String,
    val unit: TelecomUnit,
    val decimals: Int = 2,
    vararg aliases: String,
) {
    MONTH_FEE("本月话费", "real_fee", "账单与余额", TelecomUnit.CNY),
    BALANCE("账户余额", "balance", "账单与余额", TelecomUnit.CNY),
    OWED("账户欠费", "total_owed", "账单与余额", TelecomUnit.CNY),
    LAST_MONTH_BALANCE("上月结余话费", "can_use_value", "账单与余额", TelecomUnit.CNY),

    DATA_RATIO("流量使用比例", "data_ratio", "流量", TelecomUnit.PERCENT),
    DATA_USED("已用流量(合计)", "data_usage", "流量", TelecomUnit.GB),
    DATA_TOTAL("流量总量(合计)", "data_total", "流量", TelecomUnit.GB, aliases = arrayOf("流量总量")),
    DATA_AVAILABLE("剩余流量(合计)", "data_available", "流量", TelecomUnit.GB, aliases = arrayOf("剩余流量")),
    DATA_EXCEED("超支流量", "data_exceed", "流量", TelecomUnit.GB),
    DATA_CARRIED_OVER("上月转接流量", "data_carried_over", "流量", TelecomUnit.GB),

    DATA_USED_GENERAL("已用流量(通用)", "data_usage_general", "流量分类", TelecomUnit.GB),
    DATA_TOTAL_GENERAL("流量总量(通用)", "data_total_general", "流量分类", TelecomUnit.GB),
    DATA_AVAILABLE_GENERAL("剩余流量(通用)", "data_available_general", "流量分类", TelecomUnit.GB),
    DATA_USED_EXCLUSIVE("已用流量(专属)", "data_usage_exclusive", "流量分类", TelecomUnit.GB),
    DATA_TOTAL_EXCLUSIVE("流量总量(专属)", "data_total_exclusive", "流量分类", TelecomUnit.GB),
    DATA_AVAILABLE_EXCLUSIVE("剩余流量(专属)", "data_available_exclusive", "流量分类", TelecomUnit.GB),
    DATA_USED_OTHER("已用流量(其他)", "data_usage_other", "流量分类", TelecomUnit.GB),
    DATA_TOTAL_OTHER("流量总量(其他)", "data_total_other", "流量分类", TelecomUnit.GB),
    DATA_AVAILABLE_OTHER("剩余流量(其他)", "data_available_other", "流量分类", TelecomUnit.GB),

    VOICE_RATIO("语音使用比例", "voice_ratio", "语音与短信", TelecomUnit.PERCENT),
    VOICE_USED("已用语音", "voice_usage", "语音与短信", TelecomUnit.MINUTE, 0),
    VOICE_TOTAL("语音总量", "voice_total", "语音与短信", TelecomUnit.MINUTE, 0),
    VOICE_AVAILABLE("剩余语音", "voice_available", "语音与短信", TelecomUnit.MINUTE, 0),

    SMS_RATIO("短信使用比例", "sms_ratio", "语音与短信", TelecomUnit.PERCENT),
    SMS_USED("已用短信", "sms_usage", "语音与短信", TelecomUnit.COUNT, 0),
    SMS_TOTAL("短信总量", "sms_total", "语音与短信", TelecomUnit.COUNT, 0),
    SMS_AVAILABLE("剩余短信", "sms_available", "语音与短信", TelecomUnit.COUNT, 0);

    val nameAliases: List<String> = aliases.toList()

    companion object {
        fun fromEntity(e: DisplayEntity): TelecomMetric? {
            val id = e.entityId.lowercase()
            // 必须精确到实体后缀；不能用 contains，否则 data_total 会误匹配 data_total_general。
            values().firstOrNull { metric -> id.endsWith("_${metric.sensorKey}") }
                ?.let { return it }

            val name = normalizeLabel(e.friendlyName)
            return values().firstOrNull { metric ->
                name == metric.label || metric.nameAliases.any { name == normalizeLabel(it) } ||
                    name.endsWith(metric.label) || metric.nameAliases.any { name.endsWith(normalizeLabel(it)) }
            }
        }

        private fun normalizeLabel(value: String): String =
            value.trim().replace('（', '(').replace('）', ')')
    }
}

enum class TelecomUnit { CNY, GB, PERCENT, MINUTE, COUNT }

data class TelecomReading(
    val metric: TelecomMetric,
    val entity: DisplayEntity?,
    val rawState: String,
) {
    val value: Double? = rawState.trim().toDoubleOrNull()
    val numeric: Double get() = value ?: 0.0
    val isKnown: Boolean get() = value != null

    val display: String = formatTelecomState(rawState, metric)

    /** 大字号数字；货币保留两位，其余按指标精度。 */
    fun numberText(): String {
        val v = value ?: return display
        return String.format(Locale.US, "%.${metric.decimals}f", v)
    }

    fun unitText(): String = when (metric.unit) {
        TelecomUnit.CNY -> ""
        TelecomUnit.GB -> "GB"
        TelecomUnit.PERCENT -> "%"
        TelecomUnit.MINUTE -> "分钟"
        TelecomUnit.COUNT -> "条"
    }
}

data class TelecomAccount(
    val key: String,
    val title: String,
    val carrier: String,
    val phone: String,
    val accountSuffix: String,
    val anchorEntityId: String,
    val readings: Map<TelecomMetric, TelecomReading>,
    val sensorCount: Int,
) {
    operator fun get(metric: TelecomMetric): TelecomReading =
        readings[metric] ?: TelecomReading(metric, null, "")

    fun value(metric: TelecomMetric): Double? = get(metric).value
    fun display(metric: TelecomMetric): String = get(metric).display

    val monthFeeDisplay: String get() = get(TelecomMetric.MONTH_FEE).display
    val balanceDisplay: String get() = get(TelecomMetric.BALANCE).display

    /** 添加/更换设备列表右侧优先展示本月话费，其次余额。 */
    val summaryDisplay: String
        get() = when {
            get(TelecomMetric.MONTH_FEE).entity != null -> monthFeeDisplay
            get(TelecomMetric.BALANCE).entity != null -> balanceDisplay
            else -> "—"
        }

    val updatedTime: String
        get() {
            val raw = readings.values.mapNotNull { it.entity?.lastUpdated }.maxOrNull().orEmpty()
            val time = raw.substringAfter('T', raw).take(5)
            return if (time.length == 5 && time.contains(':')) time else "—"
        }

    fun usageFraction(
        ratioMetric: TelecomMetric,
        usedMetric: TelecomMetric,
        totalMetric: TelecomMetric,
    ): Float? {
        value(ratioMetric)?.let { ratio ->
            val normalized = when {
                ratio in 0.0..1.0 -> ratio
                ratio in 1.0..100.0 -> ratio / 100.0
                else -> null
            }
            if (normalized != null) return normalized.toFloat().coerceIn(0f, 1f)
        }
        val used = value(usedMetric)
        val total = value(totalMetric)
        if (used != null && total != null && total > 0.0) {
            return (used / total).toFloat().coerceIn(0f, 1f)
        }
        return null
    }
}

private val PHONE_REGEX = Regex("1[3-9]\\d{9}")

fun telecomPhoneOf(e: DisplayEntity): String? =
    PHONE_REGEX.find(e.friendlyName)?.value ?: PHONE_REGEX.find(e.entityId)?.value

fun telecomCarrierOf(e: DisplayEntity): String {
    val text = "${e.entityId} ${e.friendlyName}".lowercase()
    return when {
        text.contains("unicom") || text.contains("liantong") || text.contains("cu_") || text.contains("联通") -> "中国联通"
        text.contains("mobile") || text.contains("yidong") || text.contains("cmcc") || text.contains("移动") -> "中国移动"
        text.contains("telecom") || text.contains("dianxin") || text.contains("ctcc") || text.contains("电信") -> "中国电信"
        else -> ""
    }
}

/** 仅识别带手机号或运营商特征、且能匹配套餐指标的传感器，避免把通用“余额”误纳入。 */
fun isTelecomSensor(e: DisplayEntity): Boolean {
    if (e.domain != "sensor") return false
    if (TelecomMetric.fromEntity(e) == null) return false
    return telecomPhoneOf(e) != null || telecomCarrierOf(e).isNotBlank()
}

private fun accountKey(e: DisplayEntity, metric: TelecomMetric?): String {
    telecomPhoneOf(e)?.let { return "phone:$it" }
    val id = e.entityId.substringAfter('.')
    if (metric != null) {
        val suffixes = listOf("_${metric.sensorKey}", "_${metric.sensorKey}_")
        val stripped = suffixes.firstNotNullOfOrNull { marker ->
            val idx = id.indexOf(marker)
            if (idx > 0) id.substring(0, idx) else null
        }
        if (!stripped.isNullOrBlank()) return "prefix:$stripped"
    }
    return "entity:${e.entityId}"
}

private fun cleanliness(e: DisplayEntity): Int {
    val name = e.friendlyName.trim()
    val ugly = name.isEmpty() || name.contains(':') || name.contains('_')
    return (if (ugly) 10_000 else 0) + name.length
}

private fun maskPhone(phone: String): String =
    if (phone.length == 11) "${phone.take(3)}****${phone.takeLast(4)}" else phone

private fun buildAccount(key: String, list: List<DisplayEntity>): TelecomAccount {
    val readings = LinkedHashMap<TelecomMetric, TelecomReading>()
    TelecomMetric.values().forEach { metric ->
        val chosen = list.filter { TelecomMetric.fromEntity(it) == metric }.minByOrNull(::cleanliness)
        if (chosen != null) readings[metric] = TelecomReading(metric, chosen, chosen.state)
    }
    val sample = readings.values.firstOrNull()?.entity ?: list.first()
    val phone = list.firstNotNullOfOrNull(::telecomPhoneOf).orEmpty()
    val carrier = list.firstNotNullOfOrNull { telecomCarrierOf(it).ifBlank { null } }.orEmpty()
    val suffix = phone.takeLast(4).ifBlank {
        key.substringAfterLast('_').takeIf { it.length in 3..8 } ?: "套餐"
    }
    val title = when {
        carrier.isNotBlank() && phone.isNotBlank() -> "$carrier · ${maskPhone(phone)}"
        carrier.isNotBlank() -> carrier
        phone.isNotBlank() -> "话费流量 · ${maskPhone(phone)}"
        else -> "话费流量"
    }
    val anchor = readings[TelecomMetric.MONTH_FEE]?.entity?.entityId
        ?: readings[TelecomMetric.BALANCE]?.entity?.entityId
        ?: readings[TelecomMetric.DATA_USED]?.entity?.entityId
        ?: readings.values.firstOrNull()?.entity?.entityId
        ?: list.first().entityId
    return TelecomAccount(
        key = key,
        title = title,
        carrier = carrier,
        phone = phone,
        accountSuffix = suffix,
        anchorEntityId = anchor,
        readings = readings,
        sensorCount = readings.size,
    )
}

fun telecomAccounts(entities: Map<String, DisplayEntity>): List<TelecomAccount> {
    val sensors = entities.values.filter(::isTelecomSensor)
    if (sensors.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<DisplayEntity>>()
    sensors.forEach { e ->
        val metric = TelecomMetric.fromEntity(e)
        grouped.getOrPut(accountKey(e, metric)) { mutableListOf() }.add(e)
    }
    return grouped.map { (key, list) -> buildAccount(key, list) }
        .sortedWith(compareBy({ it.carrier }, { it.phone }, { it.key }))
}

fun resolveTelecomAccount(anchorEntityId: String, entities: Map<String, DisplayEntity>): TelecomAccount? {
    if (anchorEntityId.isBlank() || entities.isEmpty()) return null
    val accounts = telecomAccounts(entities)
    if (accounts.isEmpty()) return null

    val anchor = entities[anchorEntityId]
    if (anchor != null && isTelecomSensor(anchor)) {
        val metric = TelecomMetric.fromEntity(anchor)
        val key = accountKey(anchor, metric)
        accounts.firstOrNull { it.key == key }?.let { return it }
        val phone = telecomPhoneOf(anchor)
        if (!phone.isNullOrBlank()) {
            accounts.firstOrNull { it.phone == phone }?.let { return it }
        }
    }
    accounts.firstOrNull { it.anchorEntityId == anchorEntityId }?.let { return it }
    return accounts.singleOrNull()
}

fun formatTelecomState(state: String?, metric: TelecomMetric): String {
    val raw = state?.trim().orEmpty()
    if (raw.isEmpty() || raw.equals("unavailable", ignoreCase = true)) return "—"
    if (raw.equals("unknown", ignoreCase = true)) return "未知"
    val v = raw.toDoubleOrNull() ?: return raw
    val num = String.format(Locale.US, "%.${metric.decimals}f", v)
    return when (metric.unit) {
        TelecomUnit.CNY -> "¥$num"
        TelecomUnit.GB -> "$num GB"
        TelecomUnit.PERCENT -> "$num%"
        TelecomUnit.MINUTE -> "${if (metric.decimals == 0) num else num} 分钟"
        TelecomUnit.COUNT -> "$num 条"
    }
}

val TELECOM_SECTION_ORDER = listOf("账单与余额", "流量", "流量分类", "语音与短信")
