package cn.stickykee.nativeapp.band

/**
 * 从「小米运动健康」导出/落盘的日志中解析手环认证密钥。
 *
 * 8 Pro（lchz.watch.m67）与 9 Pro（miwear.watch.n67cn）日志里 `authKey` 字段可能为空，
 * 可用于直连的是 `encryptKey`，与 `token` 同值；解析时优先取 `encryptKey`，缺失时再退回 `token`。
 * 仅识别与手环型号上下文匹配的 32 位十六进制密钥，避免把其他设备的 UUID/哈希误当密钥。
 */
data class MiBandImportedKey(
    val authKeyHex: String,
    val sourceField: String,
    val name: String,
    val model: String,
    val deviceId: String,
)

object MiBandLogKeyImporter {
    private val MODEL_REGEX = Regex("\"model\"\\s*:\\s*\"([^\"]+)\"")
    private val NAME_REGEX = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"")
    private val DEVICE_ID_REGEX = Regex("\"(?:did|identifier)\"\\s*:\\s*\"?([0-9]{6,})\"?")
    private val KEY_REGEX = Regex(
        """(?<![A-Za-z0-9_])(encryptKey|token)["']?\s*[:=]\s*["']([0-9a-fA-F]{32})""",
        RegexOption.IGNORE_CASE,
    )
    private val BAND_HINTS = listOf(
        "m67", "8 pro", "小米手环8", "lchz.watch.m67",
        "n67", "9 pro", "小米手环9", "miwear.watch.n67",
    )

    private data class Match(
        val key: String,
        val source: String,
        val model: String,
        val name: String,
        val deviceId: String,
        val position: Int,
    )

    fun parse(text: String?): MiBandImportedKey? {
        if (text.isNullOrBlank()) return null

        val models = MODEL_REGEX.findAll(text).toList()
        val names = NAME_REGEX.findAll(text).toList()
        val deviceIds = DEVICE_ID_REGEX.findAll(text).toList()
        val candidates = ArrayList<Match>()
        for (m in KEY_REGEX.findAll(text)) {
            val key = m.groupValues[2].lowercase()
            if (key.length != 32) continue
            val pos = m.range.first
            // 取离密钥最近的 model/name，避免一份日志里多台设备时串台。
            val modelMatch = models.minByOrNull { kotlin.math.abs(it.range.first - pos) } ?: continue
            if (kotlin.math.abs(modelMatch.range.first - pos) > 6000) continue
            val nameMatch = names.minByOrNull { kotlin.math.abs(it.range.first - pos) }
            val model = modelMatch.groupValues[1].trim()
            val name = nameMatch?.let { if (kotlin.math.abs(it.range.first - pos) <= 6000) it.groupValues[1].trim() else "" }.orEmpty()
            val context = "$model $name".lowercase()
            if (BAND_HINTS.none { context.contains(it) }) continue
            val deviceId = deviceIds.minByOrNull { kotlin.math.abs(it.range.first - pos) }
                ?.takeIf { kotlin.math.abs(it.range.first - pos) <= 6000 }
                ?.groupValues?.getOrNull(1).orEmpty()
            candidates.add(
                Match(
                    key = key,
                    source = m.groupValues[1].let { if (it.equals("encryptKey", true)) "encryptKey" else "token" },
                    model = model,
                    name = name,
                    deviceId = deviceId,
                    position = pos,
                ),
            )
        }
        if (candidates.isEmpty()) return null
        // 同一设备 encryptKey 与 token 同值时优先 encryptKey；取日志里最后一条有效记录（最新状态）。
        val preferred = candidates.filter { it.source == "encryptKey" }.ifEmpty { candidates }.maxByOrNull { it.position } ?: return null
        return MiBandImportedKey(
            authKeyHex = preferred.key,
            sourceField = preferred.source,
            name = preferred.name,
            model = preferred.model,
            deviceId = preferred.deviceId,
        )
    }
}