package cn.stickykee.nativeapp.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 动态壁纸绘制层（主题维度 wallpaper.preset ∈ [WallpaperSpec.ANIMATED_PRESETS]）。
 *
 * 两层分工（对齐小米动态壁纸口径）：
 *  - **素材底图**：由生成式出图压缩进 assets/wallpaper/，承担自然形态、远山、城市、极光、
 *    竹林等主体质感；[bg] 为 null 时回退纯程序渐变/几何，绝不出现空白；
 *  - **前景动效**：花瓣雨、星点、流星、光斑、飞鸟、扫描线等由 Canvas 实时绘制，
 *    只在绘制阶段读帧时钟 [t]，不触发重组，列表滚动不重复测量布局。
 *
 * 时长参数 [t] 为秒；帧率由上层 AppBackground 的时钟节流（约 60fps）。
 */
internal fun DrawScope.drawAnimatedPreset(key: String, p: Palette, t: Float, bg: ImageBitmap? = null) {
    when (key) {
        "starlight" -> drawStarlight(p, t, bg)
        "sakura" -> drawSakura(p, t, bg)
        "neon" -> drawNeon(p, t, bg)
        "ink" -> drawInk(p, t, bg)
        "sunrise" -> drawSunrise(p, t, bg)
        "bamboo" -> drawBamboo(p, t, bg)
        "bokeh" -> drawBokeh(p, t, bg)
        "aurora-flow" -> drawAuroraFlow(p, t, bg)
        "sky" -> drawSky(p, t, bg)
    }
}

/** 确定性伪随机：同一 index 永远得到同一 [0,1) 值 */
private fun rnd(i: Int, salt: Int = 0): Float {
    val x = sin((i * 12.9898 + salt * 78.233) * 1.0) * 43758.5453
    return (x - kotlin.math.floor(x)).toFloat()
}

/** 素材底图铺底；缺图时执行 [fallback] 画程序兜底背景 */
private fun DrawScope.basePlate(bg: ImageBitmap?, t: Float, fallback: DrawScope.() -> Unit) {
    if (bg != null) {
        val pulse = 1f + 0.018f * sin(t * 0.08f)
        drawAssetCover(bg, pulse)

    } else {
        fallback()
    }
}

/** 四角压暗：把注意力收到画面中心，也顺便保证顶部状态栏文字可读 */
private fun DrawScope.vignette(strength: Float = 0.42f) {
    drawRect(
        Brush.radialGradient(
            listOf(Color.Transparent, Color.Black.copy(alpha = strength)),
            center = Offset(size.width * 0.5f, size.height * 0.44f),
            radius = size.maxDimension * 0.78f,
        )
    )
}

/* ============================ 星河漫游 ============================ */

private fun DrawScope.drawStarlight(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF05060F), Color(0xFF0C1530), Color(0xFF101B38), Color(0xFF06070F)),
                startY = 0f, endY = h,
            )
        )
        // 银河带：三层不同宽度的柔雾描边
        val galaxyShift = sin(t * 0.06f) * h * 0.02f
        listOf(0.16f to 0.10f, 0.09f to 0.16f, 0.035f to 0.28f).forEachIndexed { i, (widthF, alphaF) ->
            val path = Path().apply {
                moveTo(-w * 0.1f, h * 0.30f + galaxyShift)
                var x = -w * 0.1f
                while (x <= w * 1.1f) {
                    val k = x / w
                    lineTo(x, h * (0.30f + 0.55f * k) + galaxyShift + sin(k * 5.2f + t * 0.12f) * h * 0.035f)
                    x += 14f
                }
            }
            drawPath(
                path,
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF9FB6FF).copy(alpha = 0f), Color(0xFFBCD0FF).copy(alpha = alphaF), Color(0xFF6E8CFF).copy(alpha = 0f)),
                    startY = h * 0.20f, endY = h * 0.95f,
                ),
                style = Stroke(width = h * widthF),
            )
        }
        val breath = 0.5f + 0.5f * sin(t * 0.18f)
        drawCircle(
            Brush.radialGradient(
                listOf(p.accent.copy(alpha = 0.20f + 0.07f * breath), Color.Transparent),
                center = Offset(w * 0.26f, h * 0.20f), radius = w * 0.75f,
            ),
            radius = w * 0.75f, center = Offset(w * 0.26f, h * 0.20f),
        )
    }
    // 前景：星点闪烁（三层视差）+ 流星
    for (layer in 0..2) {
        repeat(56) { i ->
            val seed = layer * 1000 + i
            val x = rnd(seed, 1) * w
            val baseY = rnd(seed, 2) * h
            val y = (baseY + t * (0.004f + layer * 0.009f) * h) % h
            val twinkle = 0.5f + 0.5f * sin(t * (0.8f + rnd(seed, 3) * 1.4f) + seed)
            val alpha = (0.18f + 0.62f * twinkle) * (0.5f + layer * 0.25f)
            val r = (1.1f + layer * 0.9f) * (0.7f + rnd(seed, 4) * 0.8f)
            val tint = when {
                rnd(seed, 5) > 0.86f -> Color(0xFFFFE6B8)
                rnd(seed, 5) > 0.70f -> Color(0xFFBED4FF)
                else -> Color.White
            }
            if (layer == 2 && twinkle > 0.72f) {
                drawCircle(tint.copy(alpha = alpha * 0.18f), radius = r * 3.4f, center = Offset(x, y))
            }
            drawCircle(tint.copy(alpha = alpha.coerceIn(0f, 0.95f)), radius = r, center = Offset(x, y))
        }
    }
    listOf(7.5f to 0.0f, 13f to 4.1f).forEach { (period, offset) ->
        val phase = ((t + offset) % period) / period
        if (phase < 0.16f) {
            val k = phase / 0.16f
            val sx = w * (-0.05f + 0.85f * k)
            val sy = h * (0.10f + 0.26f * k)
            val tailX = sx - w * 0.16f
            val tailY = sy - h * 0.075f
            drawLine(
                brush = Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.9f * (1f - k))),
                    start = Offset(tailX, tailY), end = Offset(sx, sy),
                ),
                start = Offset(tailX, tailY), end = Offset(sx, sy),
                strokeWidth = 2.4f,
            )
            drawCircle(Color.White.copy(alpha = 0.9f * (1f - k)), radius = 2.6f, center = Offset(sx, sy))
        }
    }
    vignette(0.5f)
}

/* ============================ 樱花微风 ============================ */

private fun DrawScope.drawSakura(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFFFFFBF7), Color(0xFFFFF0F4), Color(0xFFFBE2EC), Color(0xFFF6D6E4)),
                startY = 0f, endY = h,
            )
        )
        val bloom = 0.5f + 0.5f * sin(t * 0.22f)
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFFFE1C4).copy(alpha = 0.55f + 0.10f * bloom), Color.Transparent),
                center = Offset(w * 0.86f, h * 0.10f), radius = w * 0.85f,
            ),
            radius = w * 0.85f, center = Offset(w * 0.86f, h * 0.10f),
        )
        listOf(0.0f to 0.78f, 1.0f to 0.86f).forEachIndexed { layer, (phase, baseF) ->
            val shift = sin(t * (0.05f + layer * 0.02f) + phase) * w * 0.03f
            val alpha = if (layer == 0) 0.30f else 0.5f
            val color = if (layer == 0) Color(0xFFF6CBDD) else Color(0xFFF0BBD1)
            val path = Path().apply {
                moveTo(-w * 0.1f, h * baseF)
                var x = -w * 0.1f
                while (x <= w * 1.1f) {
                    val k = (x + shift) / w
                    lineTo(x + shift, h * baseF - (sin(k * 3.1f) * 0.5f + sin(k * 1.4f + 1.2f)) * h * 0.045f)
                    x += 14f
                }
                lineTo(w * 1.1f, h)
                lineTo(-w * 0.1f, h)
                close()
            }
            drawPath(path, color.copy(alpha = alpha))
        }
    }
    // 前景：花瓣雨（三档景深，同一阵风）
    val gust = 0.55f + 0.45f * sin(t * 0.32f) + 0.22f * sin(t * 0.83f + 1.1f)
    repeat(48) { i ->
        val depth = when {
            i % 7 == 0 -> 2
            i % 3 == 0 -> 0
            else -> 1
        }
        val life = (7.5f - depth * 1.2f) + rnd(i, 1) * 4.5f
        val prog = (((i + rnd(i, 2) * 0.8f) / 48f) + t / life) % 1f
        val y = -h * 0.06f + prog * h * 1.16f
        val drift = t * (0.010f + depth * 0.006f) * w
        val sway = sin(t * (0.55f + rnd(i, 3) * 0.75f) + i * 1.7f) * w * (0.035f + depth * 0.02f)
        val x = ((rnd(i, 4) * w + drift * gust + sway) % (w * 1.15f)) - w * 0.075f
        val base = when (depth) {
            0 -> 5.5f + rnd(i, 5) * 3.5f
            2 -> 13f + rnd(i, 5) * 6f
            else -> 8.5f + rnd(i, 5) * 4.5f
        }
        val alpha = ((0.30f + 0.36f * rnd(i, 6)) + (1f - prog) * 0.12f) *
            (if (depth == 2) 0.72f else if (depth == 0) 0.50f else 0.86f)
        val color = when (i % 4) {
            0 -> Color(0xFFFF8FB2)
            1 -> Color(0xFFFFAEC6)
            2 -> Color(0xFFFFC8D8)
            else -> Color(0xFFFFDCE6)
        }
        val spin = t * (22f + rnd(i, 7) * 70f) + i * 23f
        rotate(degrees = spin, pivot = Offset(x, y)) {
            val petal = Path().apply {
                moveTo(x - base, y)
                quadraticBezierTo(x - base * 0.45f, y - base * 0.62f, x + base * 0.62f, y - base * 0.30f)
                quadraticBezierTo(x + base * 0.86f, y, x + base * 0.62f, y + base * 0.30f)
                quadraticBezierTo(x - base * 0.45f, y + base * 0.62f, x - base, y)
                close()
            }
            drawPath(petal, color.copy(alpha = alpha.coerceIn(0f, 0.88f)))
        }
    }
    // 前景：少量逆光柔光斑
    repeat(6) { i ->
        val x = w * (0.12f + rnd(i, 20) * 0.8f) + sin(t * 0.20f + i) * w * 0.02f
        val y = h * (0.10f + rnd(i, 21) * 0.55f) + cos(t * 0.17f + i) * h * 0.015f
        val r = w * (0.02f + rnd(i, 22) * 0.035f)
        val a = 0.10f + 0.08f * (0.5f + 0.5f * sin(t * 0.6f + i))
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFFFD9A8).copy(alpha = a), Color.Transparent),
                center = Offset(x, y), radius = r,
            ),
            radius = r, center = Offset(x, y),
        )
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFFFF8FB).copy(alpha = 0.30f), Color(0xFFFFFBFC).copy(alpha = 0.72f)),
            startY = h * 0.52f, endY = h,
        )
    )
}

/* ============================ 霓虹脉冲 ============================ */

private fun DrawScope.drawNeon(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    val horizon = h * 0.60f
    basePlate(bg, t) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF05040C), Color(0xFF0E0A20), Color(0xFF160E2E), Color(0xFF06040E)),
                startY = 0f, endY = h,
            )
        )
        val glow = 0.5f + 0.5f * sin(t * 0.9f)
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFB14BFF).copy(alpha = 0.22f + 0.12f * glow), Color.Transparent),
                center = Offset(w * 0.5f, horizon), radius = w * 0.85f,
            ),
            radius = w * 0.85f, center = Offset(w * 0.5f, horizon),
        )
        listOf(
            Triple(0.22f, 0xFF29E7FF, 0.0f),
            Triple(0.74f, 0xFFFF4FD8, 1.7f),
        ).forEach { (fx, color, phase) ->
            val pulse = 0.40f + 0.60f * (0.5f + 0.5f * sin(t * 1.25f + phase))
            listOf(14f to 0.05f, 6f to 0.12f, 2.2f to 0.55f).forEach { (sw, a) ->
                drawLine(
                    brush = Brush.verticalGradient(
                        listOf(Color.Transparent, Color(color).copy(alpha = a * pulse), Color.Transparent),
                        startY = horizon * 0.10f, endY = h,
                    ),
                    start = Offset(w * fx, horizon * 0.10f),
                    end = Offset(w * fx, h),
                    strokeWidth = sw,
                )
            }
        }
    }
    // 前景：地面透视网格 + 扫描线 + 漂浮浮尘
    val lineColor = Color(0xFF7A5CFF).copy(alpha = 0.26f)
    for (i in -7..7) {
        val xBottom = w * 0.5f + i * w * 0.155f
        drawLine(lineColor, Offset(w * 0.5f, horizon), Offset(xBottom, h * 1.02f), strokeWidth = 1.3f)
    }
    val rows = 14
    val flow = (t * 0.26f) % 1f
    repeat(rows) { i ->
        val k = ((i + flow) / rows)
        val y = horizon + (h - horizon) * k * k * 1.05f
        val a = (0.06f + 0.30f * k).coerceIn(0f, 0.36f)
        drawLine(lineColor.copy(alpha = a), Offset(0f, y), Offset(w, y), strokeWidth = 1f + 1.6f * k)
    }
    val scanProg = (t * 0.12f) % 1f
    val scanY = horizon + (h - horizon) * scanProg
    drawLine(
        brush = Brush.horizontalGradient(
            listOf(Color.Transparent, Color(0xFF29E7FF).copy(alpha = 0.55f), Color.Transparent),
        ),
        start = Offset(0f, scanY), end = Offset(w, scanY), strokeWidth = 2f,
    )
    repeat(26) { i ->
        val x = ((rnd(i, 31) * w + t * (4f + rnd(i, 32) * 12f)) % w)
        val y = h * (0.08f + rnd(i, 33) * 0.9f) + sin(t * 0.5f + i) * 6f
        val a = 0.08f + 0.28f * (0.5f + 0.5f * sin(t * 1.6f + i * 1.7f))
        drawCircle(Color(0xFFBFEAFF).copy(alpha = a.coerceIn(0f, 0.4f)), radius = 1.3f, center = Offset(x, y))
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF06040E).copy(alpha = 0.55f)),
            startY = horizon, endY = h,
        )
    )
    vignette(0.45f)
}

/* ============================ 水墨远山 ============================ */

private fun DrawScope.drawInk(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(Color(0xFFF7F3EA))
        val fiber = Color(0xFF9A8F7D).copy(alpha = 0.035f)
        var fy = 0f
        while (fy < h) {
            drawLine(fiber, Offset(0f, fy), Offset(w, fy), strokeWidth = 1f)
            fy += 11f
        }
        val blobs = listOf(
            Triple(0.28f, 0.20f, 0xFF33302A),
            Triple(0.72f, 0.40f, 0xFF4A4238),
            Triple(0.46f, 0.66f, 0xFF322C26),
        )
        blobs.forEachIndexed { i, (fx, fy2, color) ->
            val breath = 0.5f + 0.5f * sin(t * (0.14f + i * 0.045f) + i * 2.1f)
            val r = w * (0.40f + 0.14f * breath)
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(color).copy(alpha = 0.13f + 0.09f * breath), Color.Transparent),
                    center = Offset(w * fx, h * fy2), radius = r,
                ),
                radius = r, center = Offset(w * fx, h * fy2),
            )
        }
        val layers = listOf(
            Triple(0.052f, 0.66f, 0.10f),
            Triple(0.075f, 0.74f, 0.17f),
            Triple(0.10f, 0.84f, 0.26f),
        )
        layers.forEachIndexed { layer, (amp, baseF, alpha) ->
            val shift = sin(t * (0.055f + layer * 0.02f) + layer * 1.3f) * w * (0.012f + layer * 0.008f)
            val baseY = h * baseF
            val path = Path().apply {
                moveTo(-w * 0.12f, baseY)
                var x = -w * 0.12f
                while (x <= w * 1.12f) {
                    val k = ((x + shift) / w) * PI.toFloat()
                    val y = baseY - (sin(k * 1.05f + layer) + sin(k * 2.35f + layer * 0.7f) * 0.45f) * h * amp
                    lineTo(x + shift, y)
                    x += 13f
                }
                lineTo(w * 1.12f, h)
                lineTo(-w * 0.12f, h)
                close()
            }
            drawPath(path, Color(0xFF2A2620).copy(alpha = alpha))
        }
    }
    // 前景：山脚水波细横线 + 飞鸟
    repeat(5) { i ->
        val baseY = h * (0.88f + i * 0.022f)
        val path = Path().apply {
            moveTo(0f, baseY)
            var x = 0f
            while (x <= w) {
                lineTo(x, baseY + sin(x / w * 3.4f * PI.toFloat() + t * 0.5f + i) * 2.4f)
                x += 16f
            }
        }
        drawPath(path, Color(0xFF4A4238).copy(alpha = 0.10f - i * 0.012f), style = Stroke(width = 1.4f))
    }
    repeat(3) { i ->
        val prog = ((t * (0.012f + rnd(i, 41) * 0.008f) + rnd(i, 42)) % 1f)
        val x = w * (-0.05f + prog * 1.1f)
        val y = h * (0.20f + rnd(i, 43) * 0.16f) + sin(t * 0.6f + i) * 4f
        val s = 5f + rnd(i, 44) * 3f
        val wing = sin(t * 3.2f + i * 1.4f) * 0.5f + 0.5f
        val path = Path().apply {
            moveTo(x - s, y + wing * 2f)
            quadraticBezierTo(x, y - s * 0.7f, x + s, y + wing * 2f)
        }
        drawPath(path, Color(0xFF3A342C).copy(alpha = 0.34f), style = Stroke(width = 1.6f))
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFF7F3EA).copy(alpha = 0.60f)),
            startY = h * 0.60f, endY = h,
        )
    )
}

/* ============================ 熔金朝霞 ============================ */

private fun DrawScope.drawSunrise(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        val warm = 0.5f + 0.5f * sin(t * 0.10f)
        drawRect(
            Brush.verticalGradient(
                listOf(
                    Color(0xFF241634),
                    Color(0xFF5B2E52),
                    Color(0xFFB05A62),
                    Color(0xFFE5895E),
                    Color(0xFFF8C98C),
                ),
                startY = 0f, endY = h,
            )
        )
        val sunY = h * (0.66f - 0.03f * warm)
        val sunR = w * 0.20f
        drawCircle(
            Brush.radialGradient(
                listOf(
                    Color(0xFFFFF3D0).copy(alpha = 0.85f),
                    Color(0xFFFFC98A).copy(alpha = 0.42f),
                    Color(0xFFF79B62).copy(alpha = 0.12f),
                    Color.Transparent,
                ),
                center = Offset(w * 0.52f, sunY), radius = sunR * 3.6f,
            ),
            radius = sunR * 3.6f, center = Offset(w * 0.52f, sunY),
        )
        drawCircle(Color(0xFFFFF8E2).copy(alpha = 0.90f), radius = sunR * 0.60f, center = Offset(w * 0.52f, sunY))
        repeat(4) { i ->
            val y = h * (0.34f + i * 0.11f)
            val dx = sin(t * (0.05f + i * 0.02f) + i) * w * 0.06f
            drawOval(
                color = Color(0xFFFFE9C9).copy(alpha = 0.14f + 0.06f * i),
                topLeft = Offset(w * 0.06f + dx, y),
                size = Size(w * (0.72f - i * 0.10f), h * 0.035f),
            )
        }
        listOf(0.79f to 0.30f, 0.86f to 0.5f).forEachIndexed { layer, (baseF, alpha) ->
            val shift = sin(t * (0.03f + layer * 0.02f)) * w * 0.01f
            val path = Path().apply {
                moveTo(-w * 0.1f, h * baseF)
                var x = -w * 0.1f
                while (x <= w * 1.1f) {
                    val k = ((x + shift) / w) * PI.toFloat()
                    lineTo(x + shift, h * baseF - (sin(k * 1.7f + layer) + sin(k * 3.9f) * 0.35f) * h * 0.035f)
                    x += 14f
                }
                lineTo(w * 1.1f, h)
                lineTo(-w * 0.1f, h)
                close()
            }
            drawPath(path, Color(0xFF3A2033).copy(alpha = alpha))
        }
    }
    // 前景：光束慢摆 + 归鸟
    val sunX = w * (0.52f + 0.02f * sin(t * 0.05f))
    val sunY = h * 0.62f
    repeat(6) { i ->
        val angle = -PI.toFloat() * 0.92f + i * (PI.toFloat() * 0.24f) + sin(t * 0.10f + i) * 0.02f
        val len = h * (0.55f + rnd(i, 51) * 0.45f)
        drawLine(
            brush = Brush.linearGradient(
                listOf(Color(0xFFFFE9C0).copy(alpha = 0.12f), Color.Transparent),
                start = Offset(sunX, sunY),
                end = Offset(sunX + cos(angle) * len, sunY + sin(angle) * len),
            ),
            start = Offset(sunX, sunY),
            end = Offset(sunX + cos(angle) * len, sunY + sin(angle) * len),
            strokeWidth = 16f + rnd(i, 52) * 22f,
        )
    }
    repeat(4) { i ->
        val prog = ((t * (0.010f + rnd(i, 61) * 0.008f) + rnd(i, 62)) % 1f)
        val x = w * (1.05f - prog * 1.25f)
        val y = h * (0.16f + rnd(i, 63) * 0.14f) + sin(t * 0.5f + i * 2f) * 5f
        val s = 5f + rnd(i, 64) * 3.5f
        val wing = sin(t * 3.6f + i) * 0.5f + 0.5f
        val path = Path().apply {
            moveTo(x - s, y + wing * 2.4f)
            quadraticBezierTo(x, y - s * 0.8f, x + s, y + wing * 2.4f)
        }
        drawPath(path, Color(0xFF2E1826).copy(alpha = 0.5f), style = Stroke(width = 1.7f))
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF241634).copy(alpha = 0.30f)),
            startY = h * 0.55f, endY = h,
        )
    )
}

/* ============================ 青竹幽径 ============================ */

private fun DrawScope.drawBamboo(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFFF2F7EC), Color(0xFFE6F0DC), Color(0xFFD8E8CE), Color(0xFFCEE0C4)),
                startY = 0f, endY = h,
            )
        )
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFFFF6D8).copy(alpha = 0.60f), Color.Transparent),
                center = Offset(w * 0.16f, h * 0.02f), radius = w * 0.95f,
            ),
            radius = w * 0.95f, center = Offset(w * 0.16f, h * 0.02f),
        )
        val stalks = listOf(
            Triple(0.14f, 1.0f, 9.5f),
            Triple(0.33f, 0.72f, 7f),
            Triple(0.88f, 0.86f, 8f),
        )
        stalks.forEachIndexed { idx, (fx, alphaMul, thick) ->
            val sway = sin(t * (0.42f + idx * 0.12f) + idx * 1.7f) * w * 0.012f
            val baseX = w * fx
            val path = Path().apply {
                moveTo(baseX, h * 1.02f)
                cubicTo(
                    baseX - sway * 0.25f, h * 0.72f,
                    baseX + sway * 0.6f, h * 0.34f,
                    baseX + sway, -h * 0.02f,
                )
            }
            drawPath(
                path,
                color = Color(0xFF3E6B45).copy(alpha = 0.16f * alphaMul),
                style = Stroke(width = thick, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
            repeat(6) { leaf ->
                val k = 0.06f + leaf * 0.13f
                val ly = h * k
                val lx = baseX + sway * (1f - k)
                val dir = if ((idx + leaf) % 2 == 0) 1f else -1f
                val len = w * (0.075f + 0.03f * rnd(idx * 20 + leaf, 1))
                val angle = sin(t * 0.85f + leaf + idx) * 12f + (if (dir > 0) 26f else 154f)
                rotate(degrees = angle, pivot = Offset(lx, ly)) {
                    drawLine(
                        Color(0xFF3E7B4A).copy(alpha = 0.16f * alphaMul),
                        Offset(lx, ly), Offset(lx + len * dir, ly - len * 0.32f),
                        strokeWidth = 3.2f,
                    )
                }
            }
        }
    }
    // 前景：穿过竹叶的暖色散景光斑（缓慢呼吸漂移）
    repeat(9) { i ->
        val x = w * (0.10f + rnd(i, 71) * 0.85f) + sin(t * 0.22f + i * 1.3f) * w * 0.018f
        val y = h * (0.06f + rnd(i, 72) * 0.72f) + cos(t * 0.19f + i) * h * 0.012f
        val r = w * (0.018f + rnd(i, 73) * 0.030f)
        val a = 0.10f + 0.14f * (0.5f + 0.5f * sin(t * 0.75f + i * 1.6f))
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFFFF0C0).copy(alpha = a), Color.Transparent),
                center = Offset(x, y), radius = r,
            ),
            radius = r, center = Offset(x, y),
        )
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFE9F2E1).copy(alpha = 0.36f), Color(0xFFDCEBD4).copy(alpha = 0.70f)),
            startY = h * 0.48f, endY = h,
        )
    )
}

/* ============================ 微光森林 ============================ */

private fun DrawScope.drawBokeh(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(
            Brush.linearGradient(
                listOf(Color(0xFF04100C), Color(0xFF0B2620), Color(0xFF103129), Color(0xFF040E0B)),
                start = Offset.Zero, end = Offset(w, h),
            )
        )
        drawCircle(
            Brush.radialGradient(
                listOf(p.accent.copy(alpha = 0.18f), Color.Transparent),
                center = Offset(w * 0.5f, h * 0.30f), radius = w,
            ),
            radius = w, center = Offset(w * 0.5f, h * 0.30f),
        )
        listOf(0.06f to 0.10f, 0.34f to 0.07f, 0.72f to 0.09f, 0.94f to 0.11f).forEachIndexed { i, (fx, a) ->
            val sway = sin(t * 0.16f + i) * 2f
            drawRect(
                color = Color(0xFF02100A).copy(alpha = a * 6f),
                topLeft = Offset(w * fx + sway, -h * 0.05f),
                size = Size(w * (0.035f + rnd(i, 81) * 0.035f), h * 1.1f),
            )
        }
    }
    // 前景：柔焦光斑上浮 + 呼吸；漂浮微粒
    repeat(18) { i ->
        val depth = i % 4
        val speed = 0.004f + depth * 0.004f + rnd(i, 1) * 0.004f
        val prog = ((t * speed + rnd(i, 2)) % 1f)
        val y = h * (1.08f - prog * 1.24f)
        val x = w * rnd(i, 3) + sin(t * (0.18f + rnd(i, 4) * 0.35f) + i * 1.3f) * w * 0.035f
        val r = w * (0.022f + depth * 0.024f + rnd(i, 5) * 0.045f)
        val flicker = 0.5f + 0.5f * sin(t * (0.6f + rnd(i, 6) * 0.7f) + i)
        val alpha = (0.08f + 0.20f * flicker) * (1f - prog * 0.35f) * (0.7f + depth * 0.18f)
        val tint = when (i % 5) {
            0 -> Color(0xFF9BFFD8)
            1 -> Color(0xFFFFE7A8)
            2 -> Color(0xFF7BF0C8)
            else -> p.accent
        }
        drawCircle(
            Brush.radialGradient(
                listOf(
                    tint.copy(alpha = alpha.coerceIn(0f, 0.42f)),
                    tint.copy(alpha = alpha * 0.35f),
                    Color.Transparent,
                ),
                center = Offset(x, y), radius = r,
            ),
            radius = r, center = Offset(x, y),
        )
    }
    repeat(30) { i ->
        val x = ((rnd(i, 91) * w + t * (3f + rnd(i, 92) * 9f)) % w)
        val y = h * (0.1f + rnd(i, 93) * 0.88f) + sin(t * 0.4f + i) * 5f
        val a = 0.06f + 0.24f * (0.5f + 0.5f * sin(t * 1.1f + i * 1.9f))
        drawCircle(Color(0xFFE6FFF4).copy(alpha = a.coerceIn(0f, 0.32f)), radius = 1.1f, center = Offset(x, y))
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF03100B).copy(alpha = 0.50f)),
            startY = h * 0.42f, endY = h,
        )
    )
    vignette(0.55f)
}

/* ============================ 极光流韵 ============================ */

private fun DrawScope.drawAuroraFlow(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF060913), Color(0xFF0C1226), Color(0xFF101A34), Color(0xFF05070E)),
                startY = 0f, endY = h,
            )
        )
        val bands = listOf(
            Triple(0xFF6B4EF5, 0.30f, 0.0f),
            Triple(0xFF2AD3C8, 0.42f, 1.9f),
            Triple(0xFFB24BF0, 0.55f, 3.4f),
            Triple(0xFF4BE0A8, 0.66f, 5.1f),
        )
        bands.forEachIndexed { idx, (color, baseF, phase) ->
            val amp = h * (0.045f + idx * 0.012f)
            val baseY = h * baseF + sin(t * 0.20f + phase) * h * 0.035f
            val path = Path().apply {
                moveTo(-w * 0.12f, baseY)
                var x = -w * 0.12f
                while (x <= w * 1.12f) {
                    val k = (x / w) * 2f * PI.toFloat()
                    val y = baseY +
                        sin(k * 1.25f + t * (0.55f + idx * 0.06f) + phase) * amp +
                        sin(k * 2.65f - t * 0.32f + phase) * amp * 0.42f
                    lineTo(x, y)
                    x += 11f
                }
            }
            val core = (0.34f + 0.10f * sin(t * 0.7f + phase)).coerceIn(0.14f, 0.5f)
            listOf(
                (h * 0.075f) to (core * 0.14f),
                (h * 0.040f) to (core * 0.34f),
                (h * 0.014f) to (core * 0.85f),
            ).forEach { (sw, a) ->
                drawPath(
                    path,
                    brush = Brush.verticalGradient(
                        listOf(Color(color).copy(alpha = 0f), Color(color).copy(alpha = a), Color(color).copy(alpha = 0f)),
                        startY = baseY - amp * 2.0f, endY = baseY + amp * 2.4f,
                    ),
                    style = Stroke(width = sw),
                )
            }
        }
        listOf(0.80f to 0.42f, 0.86f to 0.66f).forEachIndexed { layer, (baseF, alpha) ->
            val path = Path().apply {
                moveTo(-w * 0.1f, h * baseF)
                var x = -w * 0.1f
                while (x <= w * 1.1f) {
                    val k = (x / w) * PI.toFloat()
                    lineTo(x, h * baseF - (sin(k * 2.1f + layer * 1.4f) + sin(k * 4.7f) * 0.3f) * h * 0.055f)
                    x += 13f
                }
                lineTo(w * 1.1f, h)
                lineTo(-w * 0.1f, h)
                close()
            }
            drawPath(path, Color(0xFF03060D).copy(alpha = alpha))
        }
    }
    // 前景：稀疏星尘闪烁
    repeat(40) { i ->
        val x = rnd(i, 111) * w
        val y = h * (0.40f + rnd(i, 112) * 0.58f) + sin(t * 0.28f + i) * 5f
        val alpha = 0.10f + 0.32f * (0.5f + 0.5f * sin(t * 1.1f + i * 1.3f))
        drawCircle(Color.White.copy(alpha = alpha.coerceIn(0f, 0.45f)), radius = 1.3f, center = Offset(x, y))
    }
    vignette(0.4f)
}

/* ============================ 晴空云境（天气主题） ============================ */

/**
 * 晴空壁纸：天顶湛蓝 → 近地泛白的晴空渐变，右上暖白太阳柔光（缓慢呼吸），
 * 三层云带以不同速度横向漂移形成视差，底部薄雾衔接 dock。
 * 纯 Canvas 绘制，与天气卡（PresetCards.kt 的 WeatherSky）保持同一套暖阳/白云/蓝天色系。
 */
private fun DrawScope.drawSky(p: Palette, t: Float, bg: ImageBitmap?) {
    val w = size.width
    val h = size.height
    basePlate(bg, t) {
        drawRect(
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFF6FB1EE),
                    0.38f to Color(0xFF9BCBF7),
                    0.72f to Color(0xFFCBE6FF),
                    1.00f to Color(0xFFEFF8FF),
                ),
                startY = 0f, endY = h,
            )
        )
    }

    // 太阳：右上角暖白柔光，缓慢呼吸（固定暖色系，不随主题强调色变化）
    val sunX = w * 0.79f
    val sunY = h * 0.155f
    val pulse = 0.92f + 0.08f * sin(t * 0.55f)
    val glowR = w * 0.62f * pulse
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color(0xFFFFF6D8).copy(alpha = 0.85f),
                0.22f to Color(0xFFFFE9A8).copy(alpha = 0.40f),
                0.55f to Color(0xFFFFE9A8).copy(alpha = 0.10f),
                1.00f to Color.Transparent,
            ),
            center = Offset(sunX, sunY), radius = glowR,
        ),
        radius = glowR, center = Offset(sunX, sunY),
    )
    val coreR = w * 0.085f
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color(0xFFFFFDF2).copy(alpha = 0.98f),
                0.55f to Color(0xFFFFF1BE).copy(alpha = 0.90f),
                1.00f to Color(0xFFFFDE84).copy(alpha = 0f),
            ),
            center = Offset(sunX, sunY), radius = coreR,
        ),
        radius = coreR, center = Offset(sunX, sunY),
    )

    // 三层云带：不同高度 / 速度 / 尺度横向漂移（远慢近快）
    val layers = listOf(
        Triple(0.30f, 0.018f, 0.52f),
        Triple(0.46f, 0.026f, 0.62f),
        Triple(0.64f, 0.038f, 0.72f),
    )
    layers.forEachIndexed { layer, (yFrac, speed, alpha) ->
        val period = 1.40f // 云带循环周期（相对屏宽的行程）
        for (i in 0 until 4) {
            val seed = layer * 7 + i * 13
            val baseX = rnd(seed, 1) * period
            val rawX = baseX - t * speed
            val x = (((rawX % period) + period) % period - 0.28f) * w
            val y = h * yFrac + rnd(seed, 2) * h * 0.035f
            val cw = w * (0.30f + rnd(seed, 3) * 0.16f)
            val ch = cw * 0.34f
            drawCloudBand(x, y, cw, ch, 0.55f + 0.45f * rnd(seed, 4), alpha)
        }
    }

    // 近地薄雾：底部淡白渐变，让壁纸与底部 dock / 卡片自然衔接
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = 0.60f)),
            startY = h * 0.80f, endY = h,
        )
    )
}

/** 一团柔光云：多个重叠椭圆组成，下层淡蓝灰阴影 + 上层白云受光体积，边缘径向渐隐。 */
private fun DrawScope.drawCloudBand(cx: Float, cy: Float, w: Float, h: Float, bright: Float, alpha: Float) {
    val puffs = listOf(
        floatArrayOf(-0.28f, 0.06f, 0.46f, 0.55f),
        floatArrayOf(0.02f, -0.12f, 0.52f, 0.68f),
        floatArrayOf(0.30f, 0.08f, 0.42f, 0.50f),
        floatArrayOf(0.52f, 0.16f, 0.30f, 0.38f),
    )
    // 下层：淡蓝灰阴影，托出云的体积
    puffs.forEach { q ->
        val rx = w * q[2]
        val ry = h * q[3]
        val px = cx + w * q[0]
        val py = cy + h * q[1] + h * 0.10f
        drawOval(
            brush = Brush.radialGradient(
                listOf(Color(0xFFB7D2EF).copy(alpha = 0.30f * alpha), Color.Transparent),
                center = Offset(px, py), radius = rx,
            ),
            topLeft = Offset(px - rx, py - ry),
            size = Size(rx * 2f, ry * 2f),
        )
    }
    // 上层：白色受光云体
    puffs.forEach { q ->
        val rx = w * q[2]
        val ry = h * q[3]
        val px = cx + w * q[0]
        val py = cy + h * q[1]
        drawOval(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = 0.92f * alpha * bright),
                    0.55f to Color(0xFFF4FAFF).copy(alpha = 0.60f * alpha * bright),
                    1.00f to Color(0xFFE3F1FF).copy(alpha = 0f),
                ),
                center = Offset(px, py), radius = rx,
            ),
            topLeft = Offset(px - rx, py - ry),
            size = Size(rx * 2f, ry * 2f),
        )
    }
}
