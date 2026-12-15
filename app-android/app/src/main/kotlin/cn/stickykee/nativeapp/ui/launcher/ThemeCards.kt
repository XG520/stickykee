package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * 主题专属卡：每套内置主题配一张能一眼认出这套主题的卡片。
 *
 * 设计原则（沿用「主题 = 一整套视觉语言」的前提，而不是简单换色）：
 * 1. 卡片的主信息全部是真实数据（时间 / 日期 / 实体统计 / 温湿度 / 时辰 / 月相 / 节气），
 *    图形只是它的表达方式，不做纯装饰的空卡；
 * 2. 图形母题固定（极光带、波纹、脉冲、点阵、星空、日弧、墨晕、花瓣、纸纹），
 *    但底色与文字色取当前主题的小组件配色 —— 换主题后卡片仍然协调，不会突兀；
 * 3. 尺寸按卡宽等比缩放，桌面大卡与添加面板预览卡都不会溢出或糊成一团。
 */
internal enum class Sig {
    FNOS, HYPER, HYPER_DARK, AURORA, PAPER, GRID, DUSK, WAVES, STAR, SAKURA, NEON, INK, GENERIC,
}

internal data class ThemeCardSpec(
    val presetId: String,
    val themeId: String,
    val label: String,
    val sig: Sig,
)

/** 主题专属卡在添加面板里的分组名。 */
internal const val THEME_CARD_GROUP = "主题专属"

/** 主题专属卡的统一尺寸：4 列 × 2 行，够放下图形母题 + 一行主数值。 */
internal const val THEME_CARD_W = 4
internal const val THEME_CARD_H = 2

internal val THEME_CARDS = listOf(
    ThemeCardSpec("sig_fnos", "fnos-default", "飞牛 · 系统概览", Sig.FNOS),
    ThemeCardSpec("sig_hyperos", "hyperos-default", "HyperOS · 大时钟", Sig.HYPER),
    ThemeCardSpec("sig_hyperos_dark", "hyperos-dark", "HyperOS · 深夜时钟", Sig.HYPER_DARK),
    ThemeCardSpec("sig_aurora", "builtin-aurora", "极光 · 环境", Sig.AURORA),
    ThemeCardSpec("sig_paper", "builtin-paper", "纸感 · 今日", Sig.PAPER),
    ThemeCardSpec("sig_grid", "builtin-grid", "网格 · 矩阵", Sig.GRID),
    ThemeCardSpec("sig_dusk", "builtin-dusk", "暮色 · 日弧", Sig.DUSK),
    ThemeCardSpec("sig_waves", "builtin-waves", "海浪 · 潮汐", Sig.WAVES),
    ThemeCardSpec("sig_starlight", "builtin-starlight", "星河 · 月相", Sig.STAR),
    ThemeCardSpec("sig_sakura", "builtin-sakura", "樱花 · 花信", Sig.SAKURA),
    ThemeCardSpec("sig_neon", "builtin-neon", "霓虹 · 脉冲", Sig.NEON),
    ThemeCardSpec("sig_ink", "builtin-ink", "水墨 · 时辰", Sig.INK),
)

/** 自定义 / 在线主题没有专属母题时的兜底卡：沿用当前主题配色，只留时间与日期。 */
internal val GENERIC_THEME_CARD = ThemeCardSpec("sig_generic", "", "主题卡", Sig.GENERIC)

/** 当前主题对应的那一张卡（未知主题回退通用卡）。 */
internal fun themeCardFor(themeId: String): ThemeCardSpec =
    THEME_CARDS.firstOrNull { it.themeId == themeId } ?: GENERIC_THEME_CARD

/** presetId → 主题卡定义（渲染入口用，未知 id 回退通用卡）。 */
internal fun themeCardSpec(presetId: String): ThemeCardSpec =
    THEME_CARDS.firstOrNull { it.presetId == presetId } ?: GENERIC_THEME_CARD

// ---------------------------------------------------------------------------
// 渲染入口
// ---------------------------------------------------------------------------

@Composable
internal fun PresetThemeCard(
    presetId: String,
    now: Long,
    entities: Map<String, DisplayEntity>,
    modifier: Modifier,
) {
    val spec = themeCardSpec(presetId)
    val phase = signaturePhase()
    val wv = ThemeRuntime.view.resources.widget
    val radius = DesignTokens.radiusCard * wv.radiusScale.toFloat()
    BoxWithConstraints(modifier) {
        // 卡宽 336dp 视为「标准尺寸」；桌面大卡与面板预览卡都按同一比例排版
        val k = (maxWidth.value / 336f).coerceIn(0.42f, 1.15f)
        when (spec.sig) {
            Sig.FNOS -> FnosCard(now, entities, radius, k, phase)
            Sig.HYPER -> HyperCard(now, entities, radius, k, dark = false)
            Sig.HYPER_DARK -> HyperCard(now, entities, radius, k, dark = true)
            Sig.AURORA -> AuroraCard(now, entities, radius, k, phase)
            Sig.PAPER -> PaperCard(now, radius, k)
            Sig.GRID -> GridCard(now, entities, radius, k)
            Sig.DUSK -> DuskCard(now, radius, k)
            Sig.WAVES -> WavesCard(now, entities, radius, k, phase)
            Sig.STAR -> StarCard(now, radius, k, phase)
            Sig.SAKURA -> SakuraCard(now, radius, k, phase)
            Sig.NEON -> NeonCard(now, radius, k, phase)
            Sig.INK -> InkCard(now, radius, k)
            Sig.GENERIC -> GenericCard(now, radius, k, spec)
        }
    }
}

/** 12 秒一轮的相位：极光、波纹、脉冲、星点共用，节奏统一。 */
@Composable
private fun signaturePhase(periodMs: Int = 12000): Float {
    val tr = rememberInfiniteTransition(label = "sig")
    val v by tr.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart),
        label = "sigPhase",
    )
    return v
}

// ---------------------------------------------------------------------------
// 通用壳
// ---------------------------------------------------------------------------

@Composable
private fun SigSurface(
    modifier: Modifier = Modifier,
    radius: Dp,
    brush: Brush,
    border: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(brush, shape)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier),
        content = content,
    )
}

@Composable
private fun Tag(text: String, color: Color, k: Float, spacing: Float = 0.6f) {
    Text(
        text = text,
        style = TextStyle(
            fontSize = (10.5f * k).sp,
            fontFamily = DesignTokens.fontFamily,
            fontWeight = FontWeight.Medium,
            letterSpacing = (spacing * k).sp,
            color = color,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Big(text: String, color: Color, size: Float, k: Float, weight: FontWeight = FontWeight.Light) {
    Text(
        text = text,
        style = TextStyle(
            fontSize = (size * k).sp,
            fontFamily = DesignTokens.fontFamily,
            fontWeight = weight,
            letterSpacing = (0.5f * k).sp,
            color = color,
        ),
        maxLines = 1,
    )
}

@Composable
private fun Sub(text: String, color: Color, k: Float, align: TextAlign = TextAlign.Start, serif: Boolean = false) {
    Text(
        text = text,
        style = TextStyle(
            fontSize = (11f * k).sp,
            fontFamily = if (serif) FontFamily.Serif else DesignTokens.fontFamily,
            fontWeight = FontWeight.Normal,
            color = color,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = align,
    )
}

// ---------------------------------------------------------------------------
// 1. 飞牛 · 系统概览：极简白卡 + 三列统计（克制就是它的语言）
// ---------------------------------------------------------------------------

@Composable
private fun FnosCard(now: Long, entities: Map<String, DisplayEntity>, radius: Dp, k: Float, phase: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val bg = wv.bg ?: p.bgGlass1
    val text = wv.text ?: p.textHi
    val accent = wv.accent ?: p.accentInk
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.66f)
    val stats = remember(entities) { overviewStats(entities) }

    SigSurface(
        modifier = Modifier.fillMaxSize(),
        radius = radius,
        brush = Brush.linearGradient(listOf(bg, p.bgGlass2)),
        border = p.hairline,
    ) {
        // 右上角一枚极细进度环：把「已开启占比」变成可读的形状
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.13f
            val c = Offset(size.width - r - size.height * 0.16f, size.height * 0.3f)
            drawCircle(p.hairline, radius = r, center = c, style = Stroke(width = 1.6f))
            val frac = if (stats.total > 0) stats.active.toFloat() / stats.total else 0f
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * frac.coerceIn(0.02f, 1f),
                useCenter = false,
                topLeft = Offset(c.x - r, c.y - r),
                size = Size(r * 2, r * 2),
                style = Stroke(width = 2.6f, cap = StrokeCap.Round),
            )
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("飞牛 · 系统概览", sub, k, spacing = 1.4f)
            Row(verticalAlignment = Alignment.Bottom) {
                Big(hhmm(now), text, 34f, k, FontWeight.Light)
                Spacer(Modifier.width(14.dp * k))
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp * k)) {
                        FnosStat("设备", stats.total.toString(), text, sub, accent, k)
                        FnosStat("开启", stats.active.toString(), text, sub, accent, k)
                        FnosStat("类型", stats.domains.toString(), text, sub, accent, k)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(1.dp).width(18.dp * k).background(p.hairline))
                Sub("  ${weekText(now)} · ${mdText(now)}", sub, k)
            }
        }
    }
}

@Composable
private fun FnosStat(label: String, value: String, text: Color, sub: Color, accent: Color, k: Float) {
    Column {
        Text(
            text = value,
            style = TextStyle(
                fontSize = (17f * k).sp,
                fontFamily = DesignTokens.fontFamily,
                fontWeight = FontWeight.Medium,
                color = if (label == "开启") accent else text,
            ),
            maxLines = 1,
        )
        Text(
            text = label,
            style = TextStyle(
                fontSize = (9.5f * k).sp,
                fontFamily = DesignTokens.fontFamily,
                color = sub,
                letterSpacing = (0.8f * k).sp,
            ),
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// 2/3. HyperOS：超大超轻时间 + 琥珀光晕（浅 / 深两版同一骨架）
// ---------------------------------------------------------------------------

@Composable
private fun HyperCard(now: Long, entities: Map<String, DisplayEntity>, radius: Dp, k: Float, dark: Boolean) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val amber = wv.accent ?: Color(0xFFFFB020)
    val base = wv.bg ?: (if (dark) p.bgGlass1 else p.cardBg)
    val text = wv.text ?: p.textHi
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.7f)
    val temp = remember(entities) { indoorTemp(entities) }

    SigSurface(
        modifier = Modifier.fillMaxSize(),
        radius = radius,
        brush = Brush.linearGradient(
            listOf(base, if (dark) base else p.bgGlass2),
        ),
    ) {
        // 右上角琥珀光晕 + 一枚极细同心环：HyperOS 的「大圆角 + 单一光源」
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width * 0.86f, size.height * 0.2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(amber.copy(alpha = if (dark) 0.34f else 0.22f), Color.Transparent),
                    center = c,
                    radius = size.minDimension * 1.05f,
                ),
                radius = size.minDimension * 1.05f,
                center = c,
            )
            drawCircle(amber.copy(alpha = 0.26f), radius = size.height * 0.42f, center = c, style = Stroke(1.2f))
            drawCircle(amber.copy(alpha = 0.14f), radius = size.height * 0.62f, center = c, style = Stroke(1f))
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Tag(weekText(now), sub, k, spacing = 1.2f)
            }
            Big(hhmm(now), if (dark) amber else text, 46f, k, FontWeight.Thin)
            Sub(
                buildString {
                    append(mdText(now))
                    append(" · ")
                    append(if (temp != null) "室内 ${temp.toInt()}°" else "夜间自动调光")
                },
                sub, k,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 4. 极光 · 环境：三条流动极光带 + 温湿度
// ---------------------------------------------------------------------------

@Composable
private fun AuroraCard(now: Long, entities: Map<String, DisplayEntity>, radius: Dp, k: Float, phase: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: p.bgGlass1
    val text = wv.text ?: p.textHi
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.7f)
    val temp = remember(entities) { indoorTemp(entities) }
    val hum = remember(entities) { indoorHumidity(entities) }
    val aurora = listOf(Color(0xFF6FE7C8), Color(0xFF7BB8FF), Color(0xFF9B7BFF))

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.verticalGradient(listOf(base, p.bgGlass2)),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (i in 0 until 3) {
                val y0 = size.height * (0.16f + i * 0.17f)
                val amp = size.height * (0.11f + i * 0.02f)
                val path = Path()
                path.moveTo(0f, y0)
                var x = 0f
                val step = size.width / 28f
                while (x <= size.width) {
                    val t = x / size.width
                    val y = y0 + sin((t * 2.4f + phase + i * 0.28f) * 2f * PI.toFloat()) * amp
                    path.lineTo(x, y)
                    x += step
                }
                val c = aurora[i]
                // 宽而淡的一层当光晕，窄而亮的一层当芯：不用模糊也有柔光感
                drawPath(
                    path,
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, c.copy(alpha = 0.18f), c.copy(alpha = 0.10f), Color.Transparent),
                    ),
                    style = Stroke(width = size.height * 0.3f, cap = StrokeCap.Round),
                )
                drawPath(
                    path,
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, c.copy(alpha = 0.85f), Color.Transparent),
                    ),
                    style = Stroke(width = size.height * 0.032f, cap = StrokeCap.Round),
                )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Tag("极光 · 环境", sub, k, spacing = 1.4f)
                Tag("夜间", Color(0xFF6FE7C8).copy(alpha = 0.9f), k, spacing = 1.4f)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Big(if (temp != null) "${temp.toInt()}°" else "--°", text, 34f, k, FontWeight.Light)
                Spacer(Modifier.width(10.dp * k))
                Sub(
                    buildString {
                        if (hum != null) append("湿度 ${hum.toInt()}%")
                        if (hum == null) append("极光带平稳")
                        append("  ·  ${hhmm(now)}")
                    },
                    sub, k, align = TextAlign.Start,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 5. 纸感 · 今日：纸纹 + 衬线大日期 + 节气
// ---------------------------------------------------------------------------

@Composable
private fun PaperCard(now: Long, radius: Dp, k: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFFFFFDF7)
    val ink = wv.text ?: Color(0xFF2A2419)
    val sub = ink.copy(alpha = 0.55f)
    val accent = wv.accent ?: Color(0xFFA84C08)
    val term = remember(now) { solarTerm(now) }

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.verticalGradient(listOf(base, blend(base, ink, 0.04f))),
    ) {
        // 纸纹：等距细横线，很淡，只在侧光里看得出来
        Canvas(Modifier.fillMaxSize()) {
            var y = 0f
            while (y < size.height) {
                drawLine(ink.copy(alpha = 0.035f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += size.height / 22f
            }
            drawLine(
                ink.copy(alpha = 0.18f),
                Offset(size.width * 0.74f, size.height * 0.22f),
                Offset(size.width * 0.74f, size.height * 0.78f),
                strokeWidth = 1.2f,
            )
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 18.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("纸感 · 今日", sub, k, spacing = 1.6f)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = mdText(now),
                    style = TextStyle(
                        fontSize = (28f * k).sp,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Normal,
                        color = ink,
                        letterSpacing = (0.5f * k).sp,
                    ),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = weekText(now),
                    style = TextStyle(
                        fontSize = (12f * k).sp,
                        fontFamily = FontFamily.Serif,
                        color = sub,
                    ),
                    maxLines = 1,
                )
                Spacer(Modifier.width(12.dp * k))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(1.dp).width(22.dp * k).background(accent.copy(alpha = 0.5f)))
                Sub("  ${term}", sub, k, serif = true)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 6. 几何网格 · 矩阵：直角 + 网格线 + 按日进度点亮的点阵
// ---------------------------------------------------------------------------

@Composable
private fun GridCard(now: Long, entities: Map<String, DisplayEntity>, radius: Dp, k: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFF101821)
    val text = wv.text ?: Color(0xFFDCE8FA)
    val accent = wv.accent ?: Color(0xFF5B8DEF)
    val sub = text.copy(alpha = 0.55f)
    val stats = remember(entities) { overviewStats(entities) }
    val dayFrac = dayProgress(now)

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.verticalGradient(listOf(base, blend(base, Color.Black, 0.25f))),
        border = accent.copy(alpha = 0.22f),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            var x = 0f
            while (x < size.width) {
                drawLine(accent.copy(alpha = 0.05f), Offset(x, 0f), Offset(x, size.height), 1f)
                x += size.height / 6f
            }
            var y = 0f
            while (y < size.height) {
                drawLine(accent.copy(alpha = 0.05f), Offset(0f, y), Offset(size.width, y), 1f)
                y += size.height / 6f
            }
            // 一天 24 格：走过的格子填成强调色，剩下的是空心方点
            val cols = 12
            val rows = 2
            val cellW = size.width * 0.34f / cols
            val cellH = size.height * 0.32f / rows
            val originX = size.width * 0.60f
            val originY = size.height * 0.46f
            val lit = floor(dayFrac * (cols * rows)).toInt()
            var idx = 0
            for (r in 0 until rows) for (c in 0 until cols) {
                val left = originX + c * cellW
                val top = originY + r * cellH
                val s = minOf(cellW, cellH) * 0.46f
                if (idx < lit) {
                    drawRect(accent.copy(alpha = 0.85f), Offset(left, top), Size(s, s))
                } else {
                    drawRect(accent.copy(alpha = 0.18f), Offset(left, top), Size(s, s), style = Stroke(1f))
                }
                idx++
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("几何网格 · 矩阵", sub, k, spacing = 2f)
            Big(hhmm(now), text, 32f, k, FontWeight.Normal)
            Sub("${stats.total} 个实体 · ${stats.active} 个在开启", sub, k)
        }
    }
}

// ---------------------------------------------------------------------------
// 7. 暮色 · 日弧：半圆弧 + 太阳按当前时刻落位
// ---------------------------------------------------------------------------

@Composable
private fun DuskCard(now: Long, radius: Dp, k: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFFF6DCC4)
    val ink = wv.text ?: Color(0xFF3A2114)
    val accent = wv.accent ?: Color(0xFFB05A1B)
    val sub = ink.copy(alpha = 0.6f)
    val frac = dayProgress(now).coerceIn(0f, 1f)

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.linearGradient(listOf(base, blend(base, accent, 0.16f))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val arcW = size.width * 0.52f
            val arcH = size.height * 0.92f
            val topLeft = Offset(size.width - arcW - size.width * 0.05f, size.height * 0.1f)
            drawArc(
                color = accent.copy(alpha = 0.22f),
                startAngle = 180f, sweepAngle = 180f, useCenter = false,
                topLeft = topLeft, size = Size(arcW, arcH),
                style = Stroke(width = size.height * 0.055f, cap = StrokeCap.Round),
            )
            drawArc(
                color = accent.copy(alpha = 0.75f),
                startAngle = 180f, sweepAngle = 180f * frac, useCenter = false,
                topLeft = topLeft, size = Size(arcW, arcH),
                style = Stroke(width = size.height * 0.055f, cap = StrokeCap.Round),
            )
            // 太阳：在半圆上按进度取点（180° → 360°）
            val ang = (180f + 180f * frac) * PI.toFloat() / 180f
            val cx = topLeft.x + arcW / 2f + cos(ang) * (arcW / 2f)
            val cy = topLeft.y + arcH / 2f + sin(ang) * (arcH / 2f)
            drawCircle(accent.copy(alpha = 0.18f), radius = size.height * 0.13f, center = Offset(cx, cy))
            drawCircle(accent, radius = size.height * 0.065f, center = Offset(cx, cy))
            // 地平线
            drawLine(
                ink.copy(alpha = 0.18f),
                Offset(size.width * 0.55f, topLeft.y + arcH / 2f),
                Offset(size.width * 0.97f, topLeft.y + arcH / 2f),
                strokeWidth = 1.2f,
            )
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 18.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("暮色 · 日弧", sub, k, spacing = 1.6f)
            Big(dayPeriodWord(now), ink, 26f, k, FontWeight.Normal)
            Sub("${hhmm(now)} · 白昼 ${(frac * 100).toInt()}%", sub, k)
        }
    }
}

// ---------------------------------------------------------------------------
// 8. 海浪 · 潮汐：三层正弦波 + 时间 / 湿度
// ---------------------------------------------------------------------------

@Composable
private fun WavesCard(now: Long, entities: Map<String, DisplayEntity>, radius: Dp, k: Float, phase: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFF122A2C)
    val text = wv.text ?: Color(0xFFE4F6F2)
    val accent = wv.accent ?: Color(0xFF5EC4B0)
    val sub = text.copy(alpha = 0.6f)
    val hum = remember(entities) { indoorHumidity(entities) }

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.verticalGradient(listOf(base, blend(base, accent, 0.18f))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (i in 0 until 3) {
                val y0 = size.height * (0.55f + i * 0.14f)
                val amp = size.height * (0.07f + i * 0.015f)
                val path = Path()
                path.moveTo(0f, size.height)
                path.lineTo(0f, y0)
                var x = 0f
                val step = size.width / 30f
                while (x <= size.width) {
                    val t = x / size.width
                    val y = y0 + sin((t * 2.0f - phase * 1.0f + i * 0.35f) * 2f * PI.toFloat()) * amp
                    path.lineTo(x, y)
                    x += step
                }
                path.lineTo(size.width, size.height)
                path.close()
                drawPath(path, accent.copy(alpha = 0.16f - i * 0.04f))
            }
            drawPath(
                Path().apply {
                    moveTo(0f, size.height * 0.52f)
                    var x = 0f
                    val step = size.width / 30f
                    while (x <= size.width) {
                        val t = x / size.width
                        lineTo(x, size.height * 0.52f + sin((t * 2.0f - phase) * 2f * PI.toFloat()) * size.height * 0.035f)
                        x += step
                    }
                },
                accent.copy(alpha = 0.8f),
                style = Stroke(width = size.height * 0.014f, cap = StrokeCap.Round),
            )
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("海浪 · 潮汐", sub, k, spacing = 1.6f)
            Row(verticalAlignment = Alignment.Bottom) {
                Big(hhmm(now), text, 32f, k, FontWeight.Light)
                Spacer(Modifier.width(10.dp * k))
                Sub(if (hum != null) "湿度 ${hum.toInt()}%" else "潮水平稳", sub, k)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 9. 星河 · 月相：星点 + 月相（真实相位）+ 时间
// ---------------------------------------------------------------------------

@Composable
private fun StarCard(now: Long, radius: Dp, k: Float, phase: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFF060912)
    val text = wv.text ?: Color(0xFFE8EEFF)
    val accent = wv.accent ?: Color(0xFF8FB4FF)
    val sub = text.copy(alpha = 0.6f)
    val moon = remember(now) { moonPhase(now) }
    val cal = remember(now) { Calendar.getInstance().apply { timeInMillis = now } }
    val hour = cal.get(Calendar.HOUR_OF_DAY)
    // 与问候语同一口径：6–17 点为白天，其余为夜晚；白天不挂月亮
    val isDay = hour in 6..17

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.verticalGradient(listOf(base, blend(base, accent, 0.14f))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // 固定种子的伪随机星点：每帧稳定，不会闪；仅夜晚绘制
            if (!isDay) {
                var seed = 20261215L
                fun rnd(): Float {
                    seed = (seed * 1103515245L + 12345L) and 0x7FFFFFFF
                    return ((seed shr 8) % 1000).toFloat() / 1000f
                }
                repeat(34) {
                    val x = rnd() * size.width
                    val y = rnd() * size.height * 0.9f
                    val r = rnd() * size.height * 0.007f + 0.7f
                    val twinkle = 0.4f + 0.6f * ((sin((phase * 2f * PI.toFloat()) + it) + 1f) / 2f)
                    drawCircle(Color.White.copy(alpha = 0.12f + 0.5f * twinkle), radius = r, center = Offset(x, y))
                }
            }
            val r = size.height * 0.15f
            val c = Offset(size.width * 0.86f, size.height * 0.26f)
            if (isDay) {
                // 白昼日轮：柔暖光晕 + 暖白球体，替代夜空月亮
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color(0xFFFFE9B8).copy(alpha = 0.20f), Color(0xFFFFE9B8).copy(alpha = 0.06f), Color.Transparent),
                        center = c, radius = r * 1.85f,
                    ),
                    radius = r * 1.85f, center = c,
                )
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color(0xFFFFF8E6), Color(0xFFEFCF96)),
                        center = Offset(c.x - r * 0.25f, c.y - r * 0.25f),
                        radius = r * 1.15f,
                    ),
                    radius = r, center = c,
                )
            } else {
            // 月轮：柔光晕 + 径向渐变球体 + 陨石坑 + 柔边月相阴影
            // 外层柔光晕：径向渐变，外圈透明，不再是实心淡圆
            drawCircle(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.16f), accent.copy(alpha = 0.05f), Color.Transparent),
                    center = c, radius = r * 1.9f,
                ),
                radius = r * 1.9f, center = c,
            )
            // 月体：球心亮、边缘压暗的球体明暗，明暗对比拉开
            val lit = Color(0xFFF7FAFF)
            val shade = Color(0xFF93A6C8)
            drawCircle(
                Brush.radialGradient(
                    listOf(lit, shade),
                    center = Offset(c.x - r * 0.3f, c.y - r * 0.3f),
                    radius = r * 1.15f,
                ),
                radius = r, center = c,
            )
            // 陨石坑：固定分布的暗斑 + 少量亮斑，给出月表斑驳质感
            val darkCraters = listOf(
                Offset(-0.26f, -0.12f) to 0.15f,
                Offset(0.24f, 0.20f) to 0.11f,
                Offset(0.05f, -0.32f) to 0.09f,
                Offset(-0.05f, 0.28f) to 0.07f,
            )
            darkCraters.forEach { (d, cr) ->
                drawCircle(
                    shade.copy(alpha = 0.26f),
                    radius = r * cr,
                    center = Offset(c.x + d.x * r, c.y + d.y * r),
                )
            }
            val lightCraters = listOf(
                Offset(0.18f, -0.18f) to 0.07f,
                Offset(-0.16f, 0.18f) to 0.06f,
            )
            lightCraters.forEach { (d, cr) ->
                drawCircle(
                    lit.copy(alpha = 0.22f),
                    radius = r * cr,
                    center = Offset(c.x + d.x * r, c.y + d.y * r),
                )
            }
            // 月相阴影：略大于月体的柔边渐变圆偏移叠压，过渡带加宽，接缝融入暗面
            val frac = moon.second
            val offset = (if (frac < 0.5f) -(1f - frac * 2f) else (frac - 0.5f) * 2f) * r * 2f
            if (offset > 0.5f || offset < -0.5f) {
                drawCircle(
                    Brush.radialGradient(
                        listOf(base.copy(alpha = 0.97f), base.copy(alpha = 0.72f), Color.Transparent),
                        center = Offset(c.x + offset, c.y),
                        radius = r * 1.35f,
                    ),
                    radius = r * 1.1f, center = Offset(c.x + offset, c.y),
                )
            }
            // 月面轮廓：一圈极淡的细边，收住正圆边界
            drawCircle(
                Color.White.copy(alpha = 0.12f),
                radius = r, center = c,
                style = Stroke(width = 1.2f),
            )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag(if (isDay) "星河 · 白昼" else "星河 · 月相", sub, k, spacing = 1.6f)
            Row(verticalAlignment = Alignment.Bottom) {
                Big(if (isDay) "白昼" else moon.first, text, 26f, k, FontWeight.Light)
                Spacer(Modifier.width(10.dp * k))
                Sub(hhmm(now), sub, k)
            }
            Sub(mdText(now) + " · 星河漫游", sub, k)
        }
    }
}

// ---------------------------------------------------------------------------
// 10. 樱花 · 花信：飘落花瓣 + 日期 + 节气倒计时
// ---------------------------------------------------------------------------

@Composable
private fun SakuraCard(now: Long, radius: Dp, k: Float, phase: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFFFFF1F5)
    val ink = wv.text ?: Color(0xFF3A2029)
    val petal = Color(0xFFFFB7C9)
    val accent = wv.accent ?: Color(0xFFE0607F)
    val sub = ink.copy(alpha = 0.6f)
    val term = remember(now) { solarTerm(now) }

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.linearGradient(listOf(base, blend(base, petal, 0.35f))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cs = listOf(
                Triple(0.78f, 0.30f, 18f), Triple(0.88f, 0.62f, -22f), Triple(0.66f, 0.72f, 40f),
            )
            cs.forEachIndexed { i, (fx, fy, rot) ->
                val drift = (phase + i * 0.25f) % 1f
                val cx = size.width * fx + sin(drift * 2f * PI.toFloat()) * size.width * 0.025f
                val cy = size.height * fy + drift * size.height * 0.12f - size.height * 0.06f
                val rr = size.height * (0.055f - i * 0.008f)
                rotate(rot + drift * 30f, Offset(cx, cy)) {
                    // 一片花瓣：两条对称的贝塞尔弧
                    val path = Path().apply {
                        moveTo(cx, cy - rr)
                        cubicTo(cx + rr * 0.95f, cy - rr * 0.35f, cx + rr * 0.55f, cy + rr * 0.85f, cx, cy + rr)
                        cubicTo(cx - rr * 0.55f, cy + rr * 0.85f, cx - rr * 0.95f, cy - rr * 0.35f, cx, cy - rr)
                        close()
                    }
                    drawPath(
                        path,
                        Brush.linearGradient(
                            listOf(petal.copy(alpha = 0.95f), accent.copy(alpha = 0.55f)),
                            start = Offset(cx - rr, cy - rr), end = Offset(cx + rr, cy + rr),
                        ),
                    )
                }
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("樱花 · 花信", sub, k, spacing = 1.6f)
            Big(mdText(now), ink, 28f, k, FontWeight.Normal)
            Sub(term, sub, k)
        }
    }
}

// ---------------------------------------------------------------------------
// 11. 霓虹 · 脉冲：发光折线（ECG）+ 大时间
// ---------------------------------------------------------------------------

@Composable
private fun NeonCard(now: Long, radius: Dp, k: Float, phase: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFF06050D)
    val text = wv.text ?: Color(0xFFF0EAFF)
    val neonA = Color(0xFFB23BFF)
    val neonB = Color(0xFF35E6FF)
    val sub = text.copy(alpha = 0.55f)

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.verticalGradient(listOf(base, blend(base, neonA, 0.2f))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // 背景透视网格
            var y = size.height * 0.55f
            while (y < size.height) {
                drawLine(neonA.copy(alpha = 0.10f), Offset(0f, y), Offset(size.width, y), 1f)
                y += size.height * 0.12f
            }
            // 脉冲：一个周期内从左往右扫，形成「有生命」的节奏
            val baseY = size.height * 0.74f
            val pts = listOf(
                0f to 0f, 0.18f to 0f, 0.24f to -0.10f, 0.29f to 0.34f,
                0.34f to -0.52f, 0.39f to 0.16f, 0.46f to 0f, 1f to 0f,
            )
            val path = Path()
            val shift = phase * size.width
            pts.forEachIndexed { i, (fx, fy) ->
                val x = fx * size.width + shift
                val y = baseY + fy * size.height
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            // 两段：本体 + 平移一份接在尾部，滚动时不断线
            val ghost = Path()
            pts.forEachIndexed { i, (fx, fy) ->
                val x = fx * size.width + shift - size.width
                val y = baseY + fy * size.height
                if (i == 0) ghost.moveTo(x, y) else ghost.lineTo(x, y)
            }
            val glow = Brush.horizontalGradient(
                listOf(Color.Transparent, neonB.copy(alpha = 0.9f), neonA.copy(alpha = 0.9f), Color.Transparent),
            )
            drawPath(path, glow, style = Stroke(width = size.height * 0.11f, cap = StrokeCap.Round))
            drawPath(path, Color.White.copy(alpha = 0.85f), style = Stroke(width = size.height * 0.018f))
            drawPath(ghost, glow, style = Stroke(width = size.height * 0.11f, cap = StrokeCap.Round))
            drawPath(ghost, Color.White.copy(alpha = 0.85f), style = Stroke(width = size.height * 0.018f))
            drawLine(
                neonB.copy(alpha = 0.35f), Offset(0f, size.height * 0.98f), Offset(size.width, size.height * 0.98f), 1f,
            )
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag("NEON · 脉冲", neonB.copy(alpha = 0.85f), k, spacing = 3.2f)
            Big(hhmm(now), text, 34f, k, FontWeight.Thin)
            Sub(weekText(now) + " · " + mdText(now), sub, k)
        }
    }
}

// ---------------------------------------------------------------------------
// 12. 水墨 · 时辰：宣纸 + 墨晕 + 时辰（衬线）
// ---------------------------------------------------------------------------

@Composable
private fun InkCard(now: Long, radius: Dp, k: Float) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: Color(0xFFF7F3EA)
    val ink = wv.text ?: Color(0xFF26221C)
    val accent = wv.accent ?: Color(0xFF8C6A3F)
    val sub = ink.copy(alpha = 0.55f)

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.linearGradient(listOf(base, blend(base, accent, 0.10f))),
        border = ink.copy(alpha = 0.10f),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // 墨晕：三层不同透明度的圆，错开叠出洇开的边缘
            val c = Offset(size.width * 0.80f, size.height * 0.5f)
            val r = size.height * 0.46f
            drawCircle(
                Brush.radialGradient(
                    listOf(ink.copy(alpha = 0.16f), ink.copy(alpha = 0.05f), Color.Transparent),
                    center = c, radius = r,
                ),
                radius = r, center = c,
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(ink.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(c.x - r * 0.35f, c.y - r * 0.2f), radius = r * 0.8f,
                ),
                radius = r * 0.8f, center = Offset(c.x - r * 0.35f, c.y - r * 0.2f),
            )
            drawCircle(ink.copy(alpha = 0.10f), radius = r * 0.62f, center = c, style = Stroke(1.1f))
            // 一道细细的「水痕」
            drawLine(
                ink.copy(alpha = 0.12f),
                Offset(size.width * 0.55f, size.height * 0.86f),
                Offset(size.width * 0.96f, size.height * 0.78f),
                strokeWidth = 1f,
            )
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 18.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "水墨 · 时辰",
                style = TextStyle(
                    fontSize = (10.5f * k).sp, fontFamily = FontFamily.Serif,
                    color = sub, letterSpacing = (1.6f * k).sp,
                ),
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = shichen(hourOf(now)),
                    style = TextStyle(
                        fontSize = (30f * k).sp, fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Normal, color = ink,
                    ),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = hhmm(now),
                    style = TextStyle(fontSize = (12f * k).sp, fontFamily = FontFamily.Serif, color = sub),
                    maxLines = 1,
                )
            }
            Text(
                text = solarTerm(now),
                style = TextStyle(fontSize = (11f * k).sp, fontFamily = FontFamily.Serif, color = sub),
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 13. 兜底：自定义 / 在线主题 —— 只留时间与日期，配色跟随当前主题
// ---------------------------------------------------------------------------

@Composable
private fun GenericCard(now: Long, radius: Dp, k: Float, spec: ThemeCardSpec) {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val base = wv.bg ?: p.cardBg
    val text = wv.text ?: p.textHi
    val accent = wv.accent ?: p.accentInk
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.68f)

    SigSurface(
        Modifier.fillMaxSize(), radius,
        Brush.linearGradient(listOf(base, blend(base, accent, 0.16f))),
        border = p.hairline,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(size.width * 0.9f, size.height * 0.15f),
                    radius = size.minDimension,
                ),
                radius = size.minDimension,
                center = Offset(size.width * 0.9f, size.height * 0.15f),
            )
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp * k, vertical = 12.dp * k),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Tag(spec.label, sub, k, spacing = 1.4f)
            Big(hhmm(now), text, 34f, k, FontWeight.Light)
            Sub("${weekText(now)} · ${mdText(now)}", sub, k)
        }
    }
}

// ---------------------------------------------------------------------------
// 绘制 / 数据助手
// ---------------------------------------------------------------------------

/** 颜色混合：把 b 以 t 的比例叠到 a 上（主题卡里做低强度染色，不引入新色板）。 */
private fun blend(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = 1f,
)

private fun hhmm(now: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))

private fun mdText(now: Long): String =
    SimpleDateFormat("M月d日", Locale.CHINA).format(Date(now))

private fun weekText(now: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    return "周" + "日一二三四五六"[cal.get(Calendar.DAY_OF_WEEK) - 1]
}

private fun hourOf(now: Long): Int = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)

/** 白昼进度：06:30 起算、18:30 结束（0..1）。只用于弧线/点阵的视觉位置，不做天文承诺。 */
private fun dayProgress(now: Long): Float {
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val h = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60f
    return ((h - 6.5f) / 12f).coerceIn(0f, 1f)
}

private fun dayPeriodWord(now: Long): String = when (val h = hourOf(now)) {
    in 0..5 -> "深夜"
    in 6..8 -> "清晨"
    in 9..10 -> "上午"
    in 11..12 -> "正午"
    in 13..15 -> "午后"
    in 16..17 -> "黄昏"
    in 18..19 -> "入夜"
    else -> if (h >= 20) "夜色" else "深夜"
}

/** 时辰：23–1 子、1–3 丑 …… 一小时半一换。 */
private fun shichen(hour: Int): String {
    val names = listOf("子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥")
    return names[((hour + 1) / 2) % 12] + "时"
}

private val SOLAR_TERMS: List<Pair<String, Int>> = listOf(
    "小寒" to 106, "大寒" to 120, "立春" to 204, "雨水" to 219,
    "惊蛰" to 306, "春分" to 321, "清明" to 405, "谷雨" to 420,
    "立夏" to 506, "小满" to 521, "芒种" to 606, "夏至" to 621,
    "小暑" to 707, "大暑" to 723, "立秋" to 808, "处暑" to 823,
    "白露" to 908, "秋分" to 923, "寒露" to 1008, "霜降" to 1023,
    "立冬" to 1107, "小雪" to 1122, "大雪" to 1207, "冬至" to 1222,
)

/**
 * 节气文案：取「最近的一个节气」并给出还有几天。
 * 只用固定日期近似（每年 ±1 天），够做一行副文案，不做精确历法。
 */
private fun solarTerm(now: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val md = (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
    val next = SOLAR_TERMS.firstOrNull { it.second >= md } ?: SOLAR_TERMS.first()
    val prev = SOLAR_TERMS.lastOrNull { it.second <= md } ?: SOLAR_TERMS.last()
    // 今天正好是节气
    if (next.second == md) return "今日${next.first}"
    val daysToNext = approxDays(md, next.second)
    val daysFromPrev = approxDays(prev.second, md)
    return if (daysToNext <= daysFromPrev) {
        "距${next.first} ${daysToNext} 天"
    } else {
        "${prev.first}已过 ${daysFromPrev} 天"
    }
}

/** 两个 MMDD 之间的大致天数（跨年按加 365 处理）。 */
private fun approxDays(fromMd: Int, toMd: Int): Int {
    fun toDay(md: Int): Int {
        val m = md / 100
        val d = md % 100
        val cum = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        return cum[(m - 1).coerceIn(0, 11)] + d
    }
    var diff = toDay(toMd) - toDay(fromMd)
    if (diff < 0) diff += 365
    return diff
}

/**
 * 月相：以 2000-01-06 18:14 UTC 的新月为基准，朔望月 29.530588853 天。
 * 返回（相名, 0..1 的相位），相位用于画月牙的偏移量。
 */
private fun moonPhase(now: Long): Pair<String, Float> {
    val ref = 947182440000L
    val cycle = 29.530588853
    val days = ((now - ref) / 86_400_000.0) % cycle
    val frac = (days / cycle).toFloat()
    val name = when {
        frac < 0.0334f || frac >= 0.9666f -> "新月"
        frac < 0.2166f -> "娥眉月"
        frac < 0.2834f -> "上弦月"
        frac < 0.4666f -> "盈凸月"
        frac < 0.5334f -> "满月"
        frac < 0.7166f -> "亏凸月"
        frac < 0.7834f -> "下弦月"
        else -> "残月"
    }
    return name to frac
}