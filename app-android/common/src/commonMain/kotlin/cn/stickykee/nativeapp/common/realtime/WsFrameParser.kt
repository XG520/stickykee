package cn.stickykee.nativeapp.common.realtime

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.stickyJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.longOrNull

/**
 * 已归一化的一条 state 帧。
 *
 * 服务端 Go 的 nil slice 会序列化成 JSON null（例如 `removed:null`）；data/removed
 * 字段是否为真正的数组单独记录，避免把「字段为 null」误判成「空快照」而清掉本地数据。
 */
internal data class WsStateFrame(
    val entities: List<DisplayEntity>,
    val removed: List<String>,
    val seq: Long?,
    val stale: Boolean?,
    val hasDataArray: Boolean,
    val hasRemovedArray: Boolean,
)

/** WebSocket 文本帧解析：所有字段宽松读取，任何畸形字段都不能击穿读循环。 */
internal object WsFrameParser {
    fun frameType(raw: String): String? = jsonObject(raw)?.get("type")?.stringValue()

    fun keys(raw: String): List<String> {
        val obj = jsonObject(raw) ?: return emptyList()
        val values = (obj["keys"] as? JsonArray).orEmpty()
        val single = obj["key"]?.stringValue()
        return buildList {
            values.forEach { value -> value.stringValue()?.let(::add) }
            if (single != null && !contains(single)) add(single)
        }
    }

    fun state(raw: String): WsStateFrame? {
        val obj = jsonObject(raw) ?: return null
        if (frameType(raw) != "state") return null
        val dataElement = obj["data"]
        val removedElement = obj["removed"]
        return WsStateFrame(
            entities = (dataElement as? JsonArray).orEmpty().mapNotNull { element ->
                runCatching { stickyJson.decodeFromJsonElement<DisplayEntity>(element) }.getOrNull()
            },
            removed = (removedElement as? JsonArray).orEmpty().mapNotNull { it.stringValue() },
            seq = (obj["seq"] as? JsonPrimitive)?.longOrNull,
            stale = (obj["stale"] as? JsonPrimitive)?.booleanOrNull,
            hasDataArray = dataElement is JsonArray,
            hasRemovedArray = removedElement is JsonArray,
        )
    }

    private fun jsonObject(raw: String): JsonObject? =
        runCatching { stickyJson.parseToJsonElement(raw) }.getOrNull() as? JsonObject

    private fun JsonElement.stringValue(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive === JsonNull || !primitive.isString) return null
        return primitive.contentOrNull
    }

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
}
