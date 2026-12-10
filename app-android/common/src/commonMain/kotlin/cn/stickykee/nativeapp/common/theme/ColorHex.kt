package cn.stickykee.nativeapp.common.theme

/**
 * 主题配色 hex 工具：主题包里的颜色统一写成 `#RRGGBB` 或 `#AARRGGBB`，
 * 解析成 ARGB Long（与 Compose `Color(Long)` 的口径一致），不依赖 Compose 类型，便于单测。
 */
object ColorHex {

    /** 解析 hex；非法长度/非 hex 字符返回 null（调用方丢弃该条目，不影响其余颜色） */
    fun parse(raw: String): Long? {
        val s = raw.trim().removePrefix("#")
        if (s.length != 6 && s.length != 8) return null
        val v = s.toLongOrNull(16) ?: return null
        return if (s.length == 6) 0xFF000000L or v else v
    }

    /** 反写为 `#RRGGBB`（alpha=FF）或 `#AARRGGBB`（alpha≠FF），用于主题包导出 */
    fun format(argb: Long): String {
        val a = (argb ushr 24) and 0xFF
        val body = argb and 0xFFFFFF
        return if (a == 0xFFL) "#%06X".format(body) else "#%08X".format(argb)
    }

    fun alpha(argb: Long): Int = ((argb ushr 24) and 0xFF).toInt()
    fun red(argb: Long): Int = ((argb ushr 16) and 0xFF).toInt()
    fun green(argb: Long): Int = ((argb ushr 8) and 0xFF).toInt()
    fun blue(argb: Long): Int = (argb and 0xFF).toInt()
}
