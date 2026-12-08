package cn.stickykee.nativeapp.ui.card

import androidx.compose.ui.graphics.Color
import cn.stickykee.nativeapp.ui.theme.Palette

/**
 * 卡片画布令牌（对齐原型 --pv-* 两套主题）。
 * accent / 状态色跟随当前主题调色板，其余为画布固定值。
 */
data class CardCanvas(
    val bg: Color,
    val card: Color,
    val cardLine: Color,
    val ghost: Color,
    val track: Color,
    val ink: Color,
    val mid: Color,
    val quiet: Color,
    val head: Color,
    val iconBg: Color,
    val iconInk: Color,
    val line: Color,
    val accent: Color,
    val ok: Color,
    val warn: Color,
    val err: Color,
    val info: Color,
)

private val lightCanvasBase = CardCanvas(
    bg = Color(0xFFF8F7F3),
    card = Color(0xFFFFFFFF),
    cardLine = Color(0xFFE6BB77),
    ghost = Color(0xB3FFFFFF),
    track = Color(0xFFECEAE4),
    ink = Color(0xFF14161A),
    mid = Color(0xFF5A5F66),
    quiet = Color(0xFF8B9098),
    head = Color(0xFF4D5157),
    iconBg = Color(0xFFF6F2E9),
    iconInk = Color(0xFF9A762E),
    line = Color(0xFFE2E0DA),
    accent = Color(0xFFE0911A),
    ok = Color(0xFF328454),
    warn = Color(0xFFA66B05),
    err = Color(0xFFBD4034),
    info = Color(0xFF426FBA),
)

private val darkCanvasBase = CardCanvas(
    bg = Color(0xFF12151A),
    card = Color(0xFF1B2027),
    cardLine = Color(0xFF3D4B5C),
    ghost = Color(0x0DFFFFFF),
    track = Color(0xFF2A3038),
    ink = Color(0xFFEEF1F5),
    mid = Color(0xFFA5ABB3),
    quiet = Color(0xFF767D86),
    head = Color(0xFFC6CCD4),
    iconBg = Color(0xFF242A33),
    iconInk = Color(0xFFE0B061),
    line = Color(0xFF2D333C),
    accent = Color(0xFFE0911A),
    ok = Color(0xFF328454),
    warn = Color(0xFFA66B05),
    err = Color(0xFFBD4034),
    info = Color(0xFF426FBA),
)

/** 画布令牌：以原型 pv 令牌为基线，状态色跟随当前主题。 */
fun cardCanvas(palette: Palette, dark: Boolean): CardCanvas {
    val base = if (dark) darkCanvasBase else lightCanvasBase
    return base.copy(
        accent = palette.accent,
        ok = base.ok,
        warn = base.warn,
        err = base.err,
        info = base.info,
    )
}

/** 元素色调 → 画布颜色（neutral 落到 mid，对齐原型 toneColor / toneHex）。 */
fun canvasTone(c: CardCanvas, tone: String, cardColor: String): Color =
    when (if (tone.isBlank()) cardColor else tone) {
        "primary" -> c.accent
        "ok" -> c.ok
        "warn" -> c.warn
        "err" -> c.err
        "info" -> c.info
        else -> c.mid
    }
