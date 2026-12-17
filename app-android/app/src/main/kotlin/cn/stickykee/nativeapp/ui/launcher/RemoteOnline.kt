package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.RemoteKey

/**
 * 遥控器卡片在线状态：右上角提示灯（绿=开机/在线，红=关机/离线）。
 * 传感器状态按 开机=在线、关机=离线 判定；[online] 为 null 表示既未手动指定、也未能从绑定按键推断出传感器（此时不拦截按键）。
 */
data class RemoteOnlineInfo(
    val sensorId: String = "",
    val online: Boolean? = null,
    val stateText: String = "",
)

private val REMOTE_OFFLINE_WORDS = setOf(
    "", "unavailable", "unknown", "none", "null",
    "离线", "offline", "不可用", "断开", "已断开", "未连接", "连接断开", "断线", "网络断开", "不在线",
    // 电视状态传感器的关机态即视为不可控（传感器状态为 开机/关机 时，仅开机算在线）
    "关机", "已关机", "关闭", "关", "off", "poweroff", "power_off", "待机", "standby", "sleep",
)

/**
 * 从遥控器已绑定的按键实体推断电视状态传感器：
 * 例：button.ke_ting_dian_shi_dlnatou_ping_power → 去掉 button. 与 _power 得到共同前缀
 * ke_ting_dian_shi_dlnatou_ping，再优先匹配 sensor.<前缀>_zhuang_tai / _status 等状态实体。
 */
fun inferRemoteOnlineSensor(keys: List<RemoteKey>, entities: Map<String, DisplayEntity>): String {
    if (keys.isEmpty() || entities.isEmpty()) return ""
    val bases = keys.mapNotNull { k ->
        val eid = k.entity.trim()
        if (eid.isBlank()) return@mapNotNull null
        val rest = eid.substringAfter('.', eid)
        val suffix = if (k.key.isNotBlank()) "_${k.key}" else ""
        when {
            suffix.isNotEmpty() && rest.endsWith(suffix) -> rest.removeSuffix(suffix)
            else -> rest
        }.takeIf { it.length >= 4 }
    }
    if (bases.isEmpty()) return ""

    // 出现次数最多的前缀优先（个别键绑到别的设备时仍以主设备为准）
    val rankedBases = bases.groupingBy { it }.eachCount().entries
        .sortedByDescending { it.value }
        .map { it.key }

    data class Candidate(val id: String, val score: Int)
    val candidates = mutableListOf<Candidate>()
    for ((rank, base) in rankedBases.withIndex()) {
        val baseBonus = (rankedBases.size - rank) * 2
        entities.values.forEach { e ->
            val id = e.entityId
            if (id.isBlank() || !id.contains(base)) return@forEach
            val idLow = id.lowercase()
            val nameLow = (e.friendlyName + " " + (e.deviceClass ?: "")).lowercase()
            val score = when (e.domain) {
                "sensor" -> when {
                    idLow.endsWith("_zhuang_tai") || idLow.endsWith("_status") -> 120
                    nameLow.contains("在线") || nameLow.contains("online") -> 110
                    idLow.contains("online") || idLow.contains("zai_xian") -> 105
                    nameLow.contains("状态") || nameLow.contains("status") -> 95
                    idLow.endsWith("_state") -> 85
                    else -> 0
                }
                "binary_sensor" -> when {
                    e.deviceClass == "connectivity" -> 115
                    nameLow.contains("在线") || nameLow.contains("online") || nameLow.contains("connectivity") -> 110
                    idLow.contains("online") || idLow.contains("zai_xian") || idLow.contains("connect") || idLow.contains("ping") -> 95
                    else -> 0
                }
                "media_player" -> when {
                    id == "media_player.$base" -> 70
                    else -> 45
                }
                "device_tracker", "remote" -> if (id.endsWith(".$base")) 35 else 0
                else -> 0
            }
            if (score > 0) candidates += Candidate(id, score + baseBonus)
        }
        if (candidates.isNotEmpty()) break
    }
    return candidates.maxByOrNull { it.score }?.id ?: ""
}

/** 解析某张遥控器卡的在线传感器与在线状态。 */
fun resolveRemoteOnline(
    onlineSensor: String,
    keys: List<RemoteKey>,
    entities: Map<String, DisplayEntity>,
): RemoteOnlineInfo {
    val sensorId = onlineSensor.trim().ifBlank { inferRemoteOnlineSensor(keys, entities) }
    if (sensorId.isBlank()) return RemoteOnlineInfo()
    val e = entities[sensorId] ?: return RemoteOnlineInfo(sensorId, false, "离线")
    val raw = e.state.trim()
    val low = raw.lowercase()
    var online = low !in REMOTE_OFFLINE_WORDS
    if (online && e.domain == "binary_sensor") {
        val nameLow = (e.friendlyName + " " + sensorId + " " + (e.deviceClass ?: "")).lowercase()
        val connectivity = e.deviceClass == "connectivity" ||
            listOf("在线", "online", "连接", "connect", "联网", "网络", "ping").any { nameLow.contains(it) }
        if (connectivity && low in setOf("off", "false", "0")) online = false
    }
    return RemoteOnlineInfo(sensorId, online, raw)
}

fun resolveRemoteOnline(item: LauncherItem, entities: Map<String, DisplayEntity>): RemoteOnlineInfo =
    resolveRemoteOnline(item.onlineSensor, item.remoteKeys, entities)