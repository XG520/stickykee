package cn.stickykee.nativeapp.ui.theme

import androidx.compose.ui.graphics.Color

/** 主题强调色选项（设置页可切换，与卡片 tone=primary 联动）。 */
data class AccentOption(
    val key: String,
    val name: String,
    val light: Color,
    val dark: Color,
)

val ACCENTS = listOf(
    AccentOption("amber", "琥珀", Color(0xFFE0911A), Color(0xFFF5A623)),
    AccentOption("gold", "鎏金", Color(0xFFC8961F), Color(0xFFE8B23A)),
    AccentOption("jade", "青碧", Color(0xFF3E8E7A), Color(0xFF5EC4B0)),
    AccentOption("blue", "靛蓝", Color(0xFF426FBA), Color(0xFF5B8DEF)),
    AccentOption("violet", "紫电", Color(0xFF7C5CD6), Color(0xFFA78BFA)),
    AccentOption("green", "苔绿", Color(0xFF328454), Color(0xFF4FB477)),
    AccentOption("orange", "橘橙", Color(0xFFD2691E), Color(0xFFE86A36)),
    AccentOption("red", "朱砂", Color(0xFFBD4034), Color(0xFFE85D4C)),
)

fun accentOf(key: String): AccentOption = ACCENTS.firstOrNull { it.key == key } ?: ACCENTS.first()

/** 用强调色覆盖调色板（明暗两套字段不变，只换 accent）。 */
fun paletteFor(base: Palette, accentKey: String, dark: Boolean): Palette {
    val option = accentOf(accentKey)
    val accent = if (dark) option.dark else option.light
    return base.copy(accent = accent, accentSoft = accent.copy(alpha = 0.20f))
}
