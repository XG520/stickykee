package cn.stickykee.nativeapp.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
 * 设计口径（对齐小米主题商城的动态壁纸）：
 *  - 全部是 Canvas 纯绘制：无图片、无视频、无 WebView、无离屏缓冲，主题包体积为零；
 *  - 只在绘制阶段读帧时钟（[drawAnimatedPreset] 的 t 参数），不触发重组，
 *    因此列表滚动时也不会每帧重算布局；
 *  - 数量与层数刻意收敛，单帧绘制量固定（星点 96 / 花瓣 24 / 光斑 16 …），
 *    中端机也能稳定 60fps；
 *  - 所有位置由确定性伪随机生成，同一主题每次进入画面完全一致（不会「每次都不一样」）。
 *
 * 时长参数 [t] 为秒；帧率由上层 AppBackground 的时钟节流（约 60fps）。
 */
internal fun DrawScope.drawAnimatedPreset(key: String, p: Palette, t: Float) {
    when (key) {
        "starlight" -> drawStarlight(p, t)
        "sakura" -> drawSakura(p, t)
        "neon" -> drawNeon(p, t)
        "ink" -> drawInk(p, t)
        "sunrise" -> drawSunrise(p, t)
        "bamboo" -> drawBamboo(p, t)
        "bokeh" -> drawBokeh(p, t)
        "aurora-flow" -> drawAuroraFlow(p, t)
    }
}

/** 确定性伪随机：同一 index 永远得到同一 [0,1) 值 */
private fun rnd(i: Int, salt: Int = 0): Float {
    val x = sin((i * 12.9898 + salt * 78.233) * 1.0) * 43758.5453
    return (x - kotlin.math.floor(x)).toFloat()
}

private fun DrawScope.drawStarlight(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xFF070B18), Color(0xFF101A33), Color(0xFF070A14)),
            startY = 0f, endY = h,
        )
    )
    // 两团星云缓慢呼吸
    val breath = 0.5f + 0.5f * sin(t * 0.18f)
    drawRect(
        Brush.radialGradient(
            listOf(p.accent.copy(alpha = 0.16f + 0.06f * breath), Color.Transparent),
            center = Offset(w * 0.24f, h * 0.18f), radius = w * 0.95f,
        )
    )
    drawRect(
        Brush.radialGradient(
            listOf(p.info.copy(alpha = 0.12f + 0.05f * (1f - breath)), Color.Transparent),
            center = Offset(w * 0.82f, h * 0.62f), radius = w * 0.8f,
        )
    )
    // 星点：三层视差，越近越快越亮
    for (layer in 0..2) {
        val count = 32
        val speed = 0.006f + layer * 0.011f
        val radiusBase = 1.7f + layer * 0.9f
        repeat(count) { i ->
            val seed = layer * 100 + i
            val x = rnd(seed, 1) * w
            val baseY = rnd(seed, 2) * h
            val y = (baseY + t * speed * h) % h
            val twinkle = 0.45f + 0.55f * (0.5f + 0.5f * sin(t * (0.9f + rnd(seed, 3)) + seed))
            val alpha = (0.26f + 0.60f * twinkle) * (0.55f + layer * 0.22f)
            drawCircle(
                color = Color.White.copy(alpha = alpha.coerceIn(0f, 0.9f)),
                radius = radiusBase + rnd(seed, 4) * 0.9f,
                center = Offset(x, y),
            )
        }
    }
    // 流星：每 9 秒一颗
    val period = 9f
    val phase = (t % period) / period
    if (phase < 0.22f) {
        val k = phase / 0.22f
        val sx = w * (0.1f + 0.55f * k)
        val sy = h * (0.16f + 0.14f * k)
        drawLine(
            brush = Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.85f * (1f - k))),
                start = Offset(sx - w * 0.10f, sy - h * 0.03f), end = Offset(sx, sy),
            ),
            start = Offset(sx - w * 0.10f, sy - h * 0.03f), end = Offset(sx, sy),
            strokeWidth = 2.2f,
        )
    }
}

private fun DrawScope.drawSakura(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xFFFFF4F6), Color(0xFFFDE7EE), Color(0xFFF7DCE8)),
            startY = 0f, endY = h,
        )
    )
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xFFFFC9DC).copy(alpha = 0.55f), Color.Transparent),
            center = Offset(w * 0.78f, h * 0.12f), radius = w * 0.95f,
        )
    )
    // 远处山影（静态），给画面一个地平层
    val hill = Path().apply {
        moveTo(0f, h * 0.80f)
        var x = 0f
        while (x <= w) {
            lineTo(x, h * 0.80f - sin((x / w) * PI.toFloat() * 1.6f) * h * 0.05f)
            x += 16f
        }
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(hill, Color(0xFFF3CBDA).copy(alpha = 0.55f))
    // 花瓣：下落 + 横向摆 + 自转
    repeat(38) { i ->
        val life = 6f + rnd(i, 1) * 5f
        val prog = ((t / life + rnd(i, 2)) % 1f)
        val y = -h * 0.05f + prog * h * 1.12f
        val sway = sin(t * (0.6f + rnd(i, 3) * 0.7f) + i) * w * 0.05f
        val x = rnd(i, 4) * w + sway
        val sizePx = 8f + rnd(i, 5) * 9f
        val alpha = (0.45f + 0.45f * rnd(i, 6)) * (1f - prog * 0.30f)
        val color = if (i % 3 == 0) Color(0xFFFF9EBC) else Color(0xFFFFC2D4)
        rotate(degrees = t * (30f + rnd(i, 7) * 50f) + i * 17f, pivot = Offset(x, y)) {
            drawOval(
                color = color.copy(alpha = alpha.coerceIn(0f, 0.85f)),
                topLeft = Offset(x - sizePx, y - sizePx * 0.55f),
                size = Size(sizePx * 2f, sizePx * 1.1f),
            )
        }
    }
    // 底部雾化提亮，保证文字与卡片可读
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFFFF7FA).copy(alpha = 0.55f)),
            startY = h * 0.55f, endY = h,
        )
    )
}

private fun DrawScope.drawNeon(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xFF07060F), Color(0xFF120C24), Color(0xFF0A0714)),
            startY = 0f, endY = h,
        )
    )
    val horizon = h * 0.58f
    // 地平线辉光：呼吸
    val glow = 0.5f + 0.5f * sin(t * 0.9f)
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xFFB14BFF).copy(alpha = 0.20f + 0.10f * glow), Color.Transparent),
            center = Offset(w * 0.5f, horizon), radius = w * 0.9f,
        )
    )
    // 透视网格：竖线 + 横线向下流动
    val lineColor = Color(0xFF7A5CFF).copy(alpha = 0.30f)
    for (i in -6..6) {
        val xBottom = w * 0.5f + i * w * 0.16f
        drawLine(
            lineColor, Offset(w * 0.5f, horizon), Offset(xBottom, h),
            strokeWidth = 1.4f,
        )
    }
    val rows = 12
    val flow = (t * 0.22f) % 1f
    repeat(rows) { i ->
        val k = ((i + flow) / rows)
        val y = horizon + (h - horizon) * k * k
        drawLine(
            lineColor.copy(alpha = 0.10f + 0.28f * k), Offset(0f, y), Offset(w, y),
            strokeWidth = 1.2f,
        )
    }
    // 霓虹光带：两道竖向脉冲，交错明灭
    listOf(
        Triple(0.22f, 0xFF29E7FF, 0.0f),
        Triple(0.74f, 0xFFFF4FD8, 1.7f),
    ).forEach { (fx, color, phase) ->
        val pulse = 0.45f + 0.55f * (0.5f + 0.5f * sin(t * 1.4f + phase))
        drawLine(
            brush = Brush.verticalGradient(
                listOf(Color.Transparent, Color(color).copy(alpha = 0.55f * pulse), Color.Transparent),
                startY = horizon * 0.15f, endY = h * 0.98f,
            ),
            start = Offset(w * fx, horizon * 0.15f),
            end = Offset(w * fx, h * 0.98f),
            strokeWidth = 2.4f,
        )
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF0A0714).copy(alpha = 0.55f)),
            startY = horizon, endY = h,
        )
    )
}

private fun DrawScope.drawInk(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(Color(0xFFF7F3EA))
    // 三团墨晕：半径与透明度缓慢呼吸，模拟宣纸洇墨
    val blobs = listOf(
        Triple(0.30f, 0.24f, 0xFF2E2A24),
        Triple(0.72f, 0.42f, 0xFF4A4238),
        Triple(0.46f, 0.72f, 0xFF322C26),
    )
    blobs.forEachIndexed { i, (fx, fy, color) ->
        val breath = 0.5f + 0.5f * sin(t * (0.16f + i * 0.05f) + i * 2.1f)
        val r = w * (0.42f + 0.12f * breath)
        drawCircle(
            Brush.radialGradient(
                listOf(Color(color).copy(alpha = 0.14f + 0.08f * breath), Color.Transparent),
                center = Offset(w * fx, h * fy), radius = r,
            ),
            radius = r, center = Offset(w * fx, h * fy),
        )
    }
    // 远山：两层，轻微横向漂移
    listOf(0.03f, 0.055f).forEachIndexed { layer, amp ->
        val shift = sin(t * 0.08f + layer) * w * 0.02f
        val baseY = h * (0.70f + layer * 0.08f)
        val path = Path().apply {
            moveTo(-w * 0.1f + shift, baseY)
            var x = -w * 0.1f
            while (x <= w * 1.1f) {
                val k = ((x + shift) / w) * PI.toFloat()
                lineTo(x + shift, baseY - (sin(k * 1.1f) + sin(k * 2.3f) * 0.45f) * h * amp)
                x += 14f
            }
            lineTo(w * 1.1f, h)
            lineTo(-w * 0.1f, h)
            close()
        }
        drawPath(path, Color(0xFF2A2620).copy(alpha = if (layer == 0) 0.10f else 0.16f))
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFF7F3EA).copy(alpha = 0.65f)),
            startY = h * 0.62f, endY = h,
        )
    )
}

private fun DrawScope.drawSunrise(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    // 天色：整屏色温缓慢推移（日出过程）
    val warm = 0.5f + 0.5f * sin(t * 0.10f)
    drawRect(
        Brush.verticalGradient(
            listOf(
                Color(0xFF2C1B3D),
                Color(0xFF8A4A62),
                Color(0xFFE08A5C).copy(alpha = 0.96f),
                Color(0xFFF7C98B).copy(alpha = 0.92f),
            ),
            startY = 0f, endY = h,
        )
    )
    val sunY = h * (0.66f - 0.03f * warm)
    val sunR = w * 0.22f
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xFFFFF3D0), Color(0xFFFFD08A).copy(alpha = 0.55f), Color.Transparent),
            center = Offset(w * 0.52f, sunY), radius = sunR * 2.4f,
        ),
        radius = sunR * 2.4f, center = Offset(w * 0.52f, sunY),
    )
    drawCircle(Color(0xFFFFF6DC).copy(alpha = 0.90f), radius = sunR * 0.62f, center = Offset(w * 0.52f, sunY))
    // 横向云带：缓慢横向漂移
    repeat(4) { i ->
        val y = h * (0.34f + i * 0.11f)
        val dx = sin(t * (0.05f + i * 0.02f) + i) * w * 0.06f
        drawOval(
            color = Color(0xFFFFE9C9).copy(alpha = 0.14f + 0.06f * i),
            topLeft = Offset(w * 0.06f + dx, y),
            size = Size(w * (0.72f - i * 0.10f), h * 0.035f),
        )
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF2C1B3D).copy(alpha = 0.42f)),
            startY = h * 0.55f, endY = h,
        )
    )
}

private fun DrawScope.drawBamboo(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xFFEFF5EA), Color(0xFFE2EDDA), Color(0xFFD6E6CE)),
            startY = 0f, endY = h,
        )
    )
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xFFBFE0AE).copy(alpha = 0.55f), Color.Transparent),
            center = Offset(w * 0.2f, h * 0.1f), radius = w * 0.9f,
        )
    )
    // 竹影：三根侧逆光竹竿 + 摇摆的竹叶
    val stalks = listOf(0.14f to 1.0f, 0.33f to 0.72f, 0.88f to 0.86f)
    stalks.forEachIndexed { idx, (fx, alphaMul) ->
        val sway = sin(t * (0.5f + idx * 0.12f) + idx * 1.7f)
        val x = w * fx + sway * w * 0.012f
        val color = Color(0xFF3E6B45).copy(alpha = 0.16f * alphaMul)
        drawLine(color, Offset(x, 0f), Offset(x + sway * w * 0.01f, h), strokeWidth = 9f * alphaMul)
        // 竹节
        var y = h * 0.10f
        while (y < h) {
            drawLine(
                Color(0xFF2F5738).copy(alpha = 0.16f * alphaMul),
                Offset(x - 6f, y), Offset(x + 6f, y), strokeWidth = 1.6f,
            )
            y += h * 0.15f
        }
        // 竹叶
        repeat(6) { leaf ->
            val ly = h * (0.08f + leaf * 0.16f)
            val dir = if (leaf % 2 == 0) 1f else -1f
            val len = w * (0.10f + 0.03f * rnd(idx * 10 + leaf, 1))
            val angle = sin(t * 0.7f + leaf + idx) * 12f + (if (dir > 0) 28f else 152f)
            rotate(degrees = angle, pivot = Offset(x, ly)) {
                drawLine(
                    Color(0xFF3E7B4A).copy(alpha = 0.20f * alphaMul),
                    Offset(x, ly), Offset(x + len * dir, ly - len * 0.32f),
                    strokeWidth = 3.2f,
                )
            }
        }
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFDCEBD4).copy(alpha = 0.62f)),
            startY = h * 0.5f, endY = h,
        )
    )
}

private fun DrawScope.drawBokeh(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.linearGradient(
            listOf(Color(0xFF07130F), Color(0xFF0D2A24), Color(0xFF07100E)),
            start = Offset.Zero, end = Offset(w, h),
        )
    )
    drawRect(
        Brush.radialGradient(
            listOf(p.accent.copy(alpha = 0.18f), Color.Transparent),
            center = Offset(w * 0.5f, h * 0.35f), radius = w * 1.0f,
        )
    )
    // 光斑：缓慢上浮 + 呼吸
    repeat(16) { i ->
        val speed = 0.006f + rnd(i, 1) * 0.010f
        val prog = ((t * speed + rnd(i, 2)) % 1f)
        val y = h * (1.05f - prog * 1.2f)
        val x = w * rnd(i, 3) + sin(t * (0.25f + rnd(i, 4) * 0.4f) + i) * w * 0.03f
        val r = w * (0.035f + rnd(i, 5) * 0.075f)
        val alpha = (0.10f + 0.22f * (0.5f + 0.5f * sin(t * 0.8f + i))) * (1f - prog * 0.4f)
        val tint = if (i % 3 == 0) Color(0xFF7BF0C8) else p.accent
        drawCircle(
            Brush.radialGradient(
                listOf(tint.copy(alpha = alpha), tint.copy(alpha = alpha * 0.35f), Color.Transparent),
                center = Offset(x, y), radius = r,
            ),
            radius = r, center = Offset(x, y),
        )
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF06100D).copy(alpha = 0.55f)),
            startY = h * 0.45f, endY = h,
        )
    )
}

private fun DrawScope.drawAuroraFlow(p: Palette, t: Float) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xFF080B1A), Color(0xFF0E1730), Color(0xFF07080F)),
            startY = 0f, endY = h,
        )
    )
    // 三道流动极光带：正弦相位错开，上下漂移
    val bands = listOf(
        Triple(0xFF6B4EF5, 0.30f, 0.0f),
        Triple(0xFF2AD3C8, 0.44f, 1.9f),
        Triple(0xFFB24BF0, 0.56f, 3.4f),
    )
    bands.forEachIndexed { idx, (color, baseF, phase) ->
        val amp = h * (0.05f + idx * 0.015f)
        val baseY = h * baseF + sin(t * 0.22f + phase) * h * 0.03f
        val path = Path().apply {
            moveTo(-w * 0.1f, baseY)
            var x = -w * 0.1f
            while (x <= w * 1.1f) {
                val k = (x / w) * 2f * PI.toFloat()
                val y = baseY + sin(k * 1.3f + t * 0.6f + phase) * amp +
                    sin(k * 2.7f + t * 0.35f + phase) * amp * 0.45f
                lineTo(x, y)
                x += 12f
            }
        }
        drawPath(
            path,
            brush = Brush.verticalGradient(
                listOf(
                    Color(color).copy(alpha = 0f),
                    Color(color).copy(alpha = 0.26f),
                    Color(color).copy(alpha = 0.06f),
                ),
                startY = baseY - amp * 1.6f, endY = baseY + amp * 2.0f,
            ),
            style = Stroke(width = h * 0.055f),
        )
    }
    // 底部星尘
    repeat(36) { i ->
        val x = rnd(i, 11) * w
        val y = h * (0.45f + rnd(i, 12) * 0.55f) + sin(t * 0.3f + i) * 4f
        val alpha = 0.10f + 0.35f * (0.5f + 0.5f * sin(t * 1.2f + i * 1.3f))
        drawCircle(Color.White.copy(alpha = alpha.coerceIn(0f, 0.5f)), radius = 1.4f, center = Offset(x, y))
    }
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF06070F).copy(alpha = 0.5f)),
            startY = h * 0.5f, endY = h,
        )
    )
}
