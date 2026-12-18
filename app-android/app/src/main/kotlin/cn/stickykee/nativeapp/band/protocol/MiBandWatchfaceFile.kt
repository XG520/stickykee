package cn.stickykee.nativeapp.band.protocol

/**
 * 小米表盘 BIN 文件头解析（与 Gadgetbridge XiaomiFWHelper 对齐）：
 * 偏移 0x00 为 5A A5 魔数，0x28 起以 NUL 结尾的十进制数字表盘 ID，0x68 起为表盘名称
 * （0x68..0x6B 全为 FF 表示名称可本地化，此时回退到文件名）。
 */
object MiBandWatchfaceFile {

    data class Meta(val id: String, val name: String)

    fun parse(bytes: ByteArray, fallbackName: String = ""): Meta? {
        if (bytes.size < 0x69) return null
        if (bytes[0] != 0x5A.toByte() || bytes[1] != 0xA5.toByte()) return null
        val id = cString(bytes, 0x28, 32) ?: return null
        if (id.isEmpty() || !id.all { it in '0'..'9' }) return null
        val localizableName = (0x68 until 0x6C).all { bytes[it] == 0xFF.toByte() }
        val rawName = if (localizableName) null else cString(bytes, 0x68, 96)
        val name = rawName?.takeIf { it.isNotBlank() } ?: fallbackName.trim().ifBlank { "表盘 $id" }
        return Meta(id, name)
    }

    private fun cString(bytes: ByteArray, offset: Int, maxLen: Int): String? {
        if (offset >= bytes.size) return null
        val limit = minOf(bytes.size, offset + maxLen)
        var end = offset
        while (end < limit && bytes[end] != 0.toByte()) end++
        if (end == offset) return ""
        return String(bytes, offset, end - offset, Charsets.UTF_8).trim()
    }
}
