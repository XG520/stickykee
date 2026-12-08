package cn.stickykee.nativeapp.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * 主题强调色选项（设置页可切换，与卡片 tone=primary 联动）。
 * light/dark 是「填充色」，inkLight/inkDark 是白底/深底上的前景文字色（保证对比度）。
 */
data class AccentOption(
    val key: String,
    val name: String,
    val light: Color,
    val dark: Color,
    val inkLight: Color,
    val inkDark: Color,
)

val ACCENTS = listOf(
    AccentOption("amber", "琥珀", Color(0xFFFFD84D), Color(0xFFFFD84D), Color(0xFFB07C00), Color(0xFFFFD84D)),
    AccentOption("gold", "鎏金", Color(0xFFF2C230), Color(0xFFE8B23A), Color(0xFFA27400), Color(0xFFE8B23A)),
    AccentOption("jade", "青碧", Color(0xFF4FBF9F), Color(0xFF5EC4B0), Color(0xFF1F7A63), Color(0xFF5EC4B0)),
    AccentOption("blue", "靛蓝", Color(0xFF6C9BE8), Color(0xFF5B8DEF), Color(0xFF2F5FA8), Color(0xFF5B8DEF)),
    AccentOption("violet", "紫电", Color(0xFF9C82E8), Color(0xFFA78BFA), Color(0xFF5B44A8), Color(0xFFA78BFA)),
    AccentOption("green", "苔绿", Color(0xFF5DBB7E), Color(0xFF4FB477), Color(0xFF2A7A48), Color(0xFF4FB477)),
    AccentOption("orange", "橘橙", Color(0xFFF5A15C), Color(0xFFE86A36), Color(0xFFB05A1B), Color(0xFFE86A36)),
    AccentOption("red", "朱砂", Color(0xFFEE7A70), Color(0xFFE85D4C), Color(0xFFB03A30), Color(0xFFE85D4C)),
)

fun accentOf(key: String): AccentOption = ACCENTS.firstOrNull { it.key == key } ?: ACCENTS.first()

/** 用强调色覆盖调色板（明暗两套字段不变，只换 accent 系列与页面渐变）。 */
fun paletteFor(base: Palette, accentKey: String, dark: Boolean): Palette {
    val option = accentOf(accentKey)
    val accent = if (dark) option.dark else option.light
    val ink = if (dark) option.inkDark else option.inkLight
    // 顶部渐变跟随强调色：亮色模式直接用强调色，暗色模式压暗后叠加到底色上
    val washTop = if (dark) accent.copy(alpha = 0.16f).compositeOver(base.bgBase) else accent
    val washMid = if (dark) {
        accent.copy(alpha = 0.06f).compositeOver(base.bgBase)
    } else {
        accent.copy(alpha = 0.30f).compositeOver(base.bgBase)
    }
    return base.copy(
        accent = accent,
        accentSoft = accent.copy(alpha = 0.18f),
        accentInk = ink,
        accentPale = accent.copy(alpha = 0.16f).compositeOver(base.bgGlass2),
        washTop = washTop,
        washMid = washMid,
    )
}
