package cn.stickykee.nativeapp.band

/**
 * 从「小米运动健康」导出/落盘的日志中解析手环认证密钥。
 *
 * 9 Pro 日志里 `authKey` 字段可能为空，可用于直连的是 `encryptKey`，与 `token` 同值；
 * 解析时优先取 `encryptKey`，缺失时再退回 `token`。仅识别 32 位十六进制密钥，避免把 UUID/其他哈希误当密钥。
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
    private val NINE_PRO_HINTS = listOf("n67", "band 9 pro", "小米手环9 Pro", "miwear.watch.n67cn")

    private fun keyRegex(key: String) = Regex(
        """(?<![A-Za-z0-9_])$key["']?\s*[:=]\s*["']([0-9a-fA-F]{32})""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String?): MiBandImportedKey? {
        if (text.isNullOrBlank()) return null

        val lowerText = text.lowercase()
        val matchedByHint = NINE_PRO_HINTS.any { lowerText.contains(it.lowercase()) }
        val modelMatch = MODEL_REGEX.findAll(text).lastOrNull()
        val nameMatch = NAME_REGEX.findAll(text).lastOrNull()
        val modelHit = modelMatch?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
            .let { value -> NINE_PRO_HINTS.any { value.contains(it.lowercase()) } }
        if (!matchedByHint && !modelHit) return null

        val encryptMatch = keyRegex("encryptKey").findAll(text).lastOrNull()
        val tokenMatch = keyRegex("token").findAll(text).lastOrNull()
        val keyMatch = encryptMatch ?: tokenMatch ?: return null
        val key = keyMatch.groupValues[1].lowercase().takeIf { it.length == 32 } ?: return null

        val sourceField = when {
            encryptMatch != null -> "encryptKey"
            else -> "token"
        }
        val model = modelMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val name = nameMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val deviceId = DEVICE_ID_REGEX.find(text)?.groupValues?.getOrNull(1).orEmpty()

        return MiBandImportedKey(
            authKeyHex = key,
            sourceField = sourceField,
            name = name,
            model = model,
            deviceId = deviceId,
        )
    }
}
