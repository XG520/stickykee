package cn.stickykee.weathertheme.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import cn.stickykee.weathertheme.theme.OrbKind
import cn.stickykee.weathertheme.theme.Precipitation
import cn.stickykee.weathertheme.theme.ThemeResolver
import cn.stickykee.weathertheme.theme.ThemeSpec
import cn.stickykee.weathertheme.theme.lerpSpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private data class StarSeed(val x: Float, val y: Float, val radius: Float, val phase: Float, val speed: Float)

private data class CloudPuff(val dx: Float, val dy: Float, val r: Float)
private data class CloudSeed(
    val x: Float,
    val y: Float,
    val scale: Float,
    val speed: Float,
    val alpha: Float,
    val puffs: List<CloudPuff>,
)

private data class RainSeed(val x: Float, val y: Float, val speed: Float, val length: Float, val width: Float, val alpha: Float)

private data class SnowSeed(val x: Float, val y: Float, val speed: Float, val size: Float, val sway: Float, val phase: Float, val alpha: Float)

/**
 * 动态天气场景：单张 Canvas 矢量绘制，所有元素由时间驱动，主题切换使用 450ms 平滑插值。
 * 通过把逐帧状态读取放在绘制阶段，避免 60fps 下的重组开销。
 */
@Composable
fun WeatherScene(
    target: ThemeSpec,
    timeNanos: State<Long>,
    modifier: Modifier = Modifier,
) {
    val fromSpec = remember { mutableStateOf(target) }
    val toSpec = remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(target) {
        if (target != toSpec.value) {
            fromSpec.value = lerpSpec(fromSpec.value, toSpec.value, progress.value)
            toSpec.value = target
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = ThemeResolver.TRANSITION_MS, easing = FastOutSlowInEasing),
            )
        }
    }

    val budget = remember { ThemeResolver.budgetFor(target.lowEnd) }
    val stars = remember(budget) { generateStars(budget.stars) }
    val clouds = remember(budget) { generateClouds(budget.clouds) }
    val rain = remember(budget) { generateRain(budget.rain) }
    val snow = remember(budget) { generateSnow(budget.snow) }

    Canvas(modifier) {
        val t = (timeNanos.value % 86_400_000_000_000L) / 1_000_000_000f
        // 只在绘制阶段读取动画状态：只触发重绘，不触发重组
        val spec = lerpSpec(fromSpec.value, toSpec.value, progress.value)
        val p = spec.palette

        // 1) 天空渐变
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(p.skyTop), Color(p.skyMid), Color(p.skyBottom)),
                startY = 0f,
                endY = size.height,
            ),
            size = size,
        )

        // 2) 星空（夜晚 / 清晨 / 傍晚）
        if (spec.starAmount > 0.02f) {
            drawStars(stars, spec, t)
        }

        // 3) 日 / 月
        if (spec.orbAlpha > 0.02f) {
            drawOrb(spec)
        }

        // 4) 云层
        if (spec.cloudAmount > 0.02f) {
            drawClouds(clouds, spec, t)
        }

        // 5) 降水：雨 / 雪
        when (spec.precipitation) {
            Precipitation.RAIN -> if (spec.precipAmount > 0.02f) drawRain(rain, spec, t)
            Precipitation.SNOW -> if (spec.precipAmount > 0.02f) drawSnow(snow, spec, t)
            Precipitation.NONE -> Unit
        }

        // 6) 雾带
        if (spec.fogAmount > 0.02f) {
            drawFog(spec, t, budget.fogBands)
        }

        // 7) 雷暴：闪电与全屏闪光
        if (spec.lightning) {
            drawLightning(spec, t)
        }
    }
}

// ---------------------------------------------------------------------------
// 粒子种子（只生成一次，绘制时按时间计算位置，零分配）
// ---------------------------------------------------------------------------

private fun generateStars(count: Int): List<StarSeed> {
    val rnd = Random(20261216)
    return List(count) {
        StarSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat() * 0.72f,
            radius = 0.7f + rnd.nextFloat() * 1.5f,
            phase = rnd.nextFloat() * 6.283f,
            speed = 0.5f + rnd.nextFloat() * 1.8f,
        )
    }
}

private fun generateClouds(count: Int): List<CloudSeed> {
    val rnd = Random(8817)
    return List(count) { index ->
        val puffs = List(6) { k ->
            CloudPuff(
                dx = -0.9f + k * 0.36f + rnd.nextFloat() * 0.18f,
                dy = if (k % 2 == 0) 0.10f + rnd.nextFloat() * 0.14f else -0.06f + rnd.nextFloat() * 0.10f,
                r = 0.42f + rnd.nextFloat() * 0.34f,
            )
        }
        CloudSeed(
            x = index.toFloat() / count + rnd.nextFloat() * 0.16f,
            y = 0.12f + rnd.nextFloat() * 0.30f,
            scale = 0.55f + rnd.nextFloat() * 0.55f,
            speed = 0.004f + rnd.nextFloat() * 0.007f,
            alpha = 0.55f + rnd.nextFloat() * 0.35f,
            puffs = puffs,
        )
    }
}

private fun generateRain(count: Int): List<RainSeed> {
    val rnd = Random(4102)
    return List(count) {
        RainSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = 0.9f + rnd.nextFloat() * 0.65f,
            length = 12f + rnd.nextFloat() * 16f,
            width = 0.8f + rnd.nextFloat() * 0.9f,
            alpha = 0.35f + rnd.nextFloat() * 0.45f,
        )
    }
}

private fun generateSnow(count: Int): List<SnowSeed> {
    val rnd = Random(7301)
    return List(count) {
        SnowSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = 0.10f + rnd.nextFloat() * 0.12f,
            size = 1.4f + rnd.nextFloat() * 2.2f,
            sway = 0.45f + rnd.nextFloat() * 0.8f,
            phase = rnd.nextFloat() * 6.283f,
            alpha = 0.45f + rnd.nextFloat() * 0.45f,
        )
    }
}

// ---------------------------------------------------------------------------
// 各元素绘制
// ---------------------------------------------------------------------------

private fun DrawScope.drawStars(stars: List<StarSeed>, spec: ThemeSpec, t: Float) {
    val w = size.width
    val h = size.height
    val visible = ceil(stars.size * spec.starAmount.coerceIn(0f, 1f)).toInt().coerceIn(0, stars.size)
    val base = Color(spec.palette.star)
    for (i in 0 until visible) {
        val s = stars[i]
        val twinkle = 0.35f + 0.65f * abs(sin(t * s.speed + s.phase))
        val alpha = twinkle * spec.starAmount * 0.85f
        drawCircle(
            color = base.copy(alpha = alpha),
            radius = s.radius * density,
            center = Offset(s.x * w, s.y * h),
        )
    }
}

private fun DrawScope.drawOrb(spec: ThemeSpec) {
    val w = size.width
    val h = size.height
    val p = spec.orbProgress.coerceIn(0f, 1f)
    val minDim = min(w, h)
    val radius = minDim * 0.055f
    val center = Offset(
        x = w * (0.10f + 0.80f * p),
        y = h * (0.62f - 0.40f * sin(PI.toFloat() * p)),
    )
    val alpha = spec.orbAlpha
    val glow = Color(spec.palette.orbGlow)
    // 光晕
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(glow.copy(alpha = 0.50f * alpha), glow.copy(alpha = 0.16f * alpha), Color.Transparent),
            center = center,
            radius = radius * 3.6f,
        ),
        radius = radius * 3.6f,
        center = center,
    )
    val orbColor = Color(spec.palette.orb)
    drawCircle(color = orbColor.copy(alpha = alpha), radius = radius, center = center)
    if (spec.orbKind == OrbKind.MOON) {
        // 月面阴影与环形山
        val shade = Color(0xFF9AA6C4)
        drawCircle(
            color = shade.copy(alpha = 0.28f * alpha),
            radius = radius,
            center = Offset(center.x + radius * 0.32f, center.y - radius * 0.16f),
        )
        drawCircle(
            color = shade.copy(alpha = 0.20f * alpha),
            radius = radius * 0.20f,
            center = Offset(center.x - radius * 0.28f, center.y + radius * 0.22f),
        )
        drawCircle(
            color = shade.copy(alpha = 0.16f * alpha),
            radius = radius * 0.14f,
            center = Offset(center.x - radius * 0.05f, center.y - radius * 0.32f),
        )
    } else {
        // 太阳内芯提亮
        drawCircle(
            color = Color(0xFFFFFDE7).copy(alpha = 0.55f * alpha),
            radius = radius * 0.55f,
            center = center,
        )
    }
}

private fun DrawScope.drawClouds(clouds: List<CloudSeed>, spec: ThemeSpec, t: Float) {
    val w = size.width
    val h = size.height
    val dense = spec.cloudAmount.coerceIn(0f, 1f)
    val total = clouds.size
    val baseCloud = Color(spec.palette.cloud)
    val minDim = min(w, h)

    for (i in 0 until total) {
        // 云量不足时末尾的云平滑淡入到可见
        val visible = (dense * total - i).coerceIn(0f, 1f)
        if (visible <= 0.01f) continue
        val c = clouds[i]
        val span = 1.45f
        val cx = (((c.x - t * c.speed) % span) + span) % span * w - 0.20f * w
        val cy = c.y * h
        val scale = c.scale * minDim * 0.20f
        // 顶部受光更亮、底部略暗，形成层次
        val topLight = Color.White.copy(alpha = 0.10f * visible * dense)
        val bodyAlpha = 0.22f * c.alpha * visible * dense
        for (puff in c.puffs) {
            val px = cx + puff.dx * scale * 1.9f
            val py = cy + puff.dy * scale
            val pr = puff.r * scale
            drawCircle(
                color = baseCloud.copy(alpha = bodyAlpha),
                radius = pr,
                center = Offset(px, py),
            )
            drawCircle(
                color = topLight,
                radius = pr * 0.62f,
                center = Offset(px - pr * 0.08f, py - pr * 0.28f),
            )
        }
    }
}

private fun DrawScope.drawRain(rain: List<RainSeed>, spec: ThemeSpec, t: Float) {
    val w = size.width
    val h = size.height
    val amount = spec.precipAmount.coerceIn(0f, 1f)
    val active = ceil(rain.size * amount).toInt().coerceIn(0, rain.size)
    val base = Color(spec.palette.precip)
    val minDim = min(w, h)
    for (i in 0 until active) {
        val r = rain[i]
        val fade = ((rain.size * amount) - i).coerceIn(0f, 1f)
        val yNorm = ((r.y + t * r.speed * 1.15f) % 1.12f) - 0.06f
        val xNorm = ((r.x + yNorm * 0.06f) % 1.02f)
        val x = xNorm * w
        val y = yNorm * h
        val len = r.length * minDim / 360f
        drawLine(
            color = base.copy(alpha = r.alpha * fade * 0.78f),
            start = Offset(x, y),
            end = Offset(x - len * 0.22f, y + len),
            strokeWidth = r.width * density,
            cap = StrokeCap.Round,
        )
    }
}

private fun DrawScope.drawSnow(snow: List<SnowSeed>, spec: ThemeSpec, t: Float) {
    val w = size.width
    val h = size.height
    val amount = spec.precipAmount.coerceIn(0f, 1f)
    val active = ceil(snow.size * amount).toInt().coerceIn(0, snow.size)
    val base = Color(spec.palette.precip)
    for (i in 0 until active) {
        val s = snow[i]
        val fade = ((snow.size * amount) - i).coerceIn(0f, 1f)
        val yNorm = ((s.y + t * s.speed * 0.16f) % 1.06f) - 0.03f
        val xNorm = (((s.x + sin(t * s.sway + s.phase) * 0.028f + t * 0.006f) % 1.02f) + 1.02f) % 1.02f
        drawCircle(
            color = base.copy(alpha = s.alpha * fade * 0.9f),
            radius = s.size * density,
            center = Offset(xNorm * w, yNorm * h),
        )
    }
}

private fun DrawScope.drawFog(spec: ThemeSpec, t: Float, bands: Int) {
    val w = size.width
    val h = size.height
    val fog = spec.fogAmount.coerceIn(0f, 1f)
    val color = Color(spec.palette.cloud)
    for (i in 0 until bands) {
        val yBase = 0.34f + i * (0.56f / bands)
        val y = yBase * h + sin(t * 0.08f + i * 1.3f) * h * 0.018f
        val bandHeight = h * 0.19f
        val shift = ((t * (0.015f + i * 0.004f) + i * 0.27f) % 1f) * w
        val alpha = fog * (0.15f - i * 0.012f).coerceAtLeast(0.07f)
        val brush = Brush.linearGradient(
            colors = listOf(
                Color.Transparent,
                color.copy(alpha = alpha),
                color.copy(alpha = alpha * 0.85f),
                Color.Transparent,
            ),
            start = Offset(shift - w * 0.7f, y),
            end = Offset(shift + w * 0.7f, y + bandHeight * 0.4f),
        )
        drawRect(
            brush = brush,
            topLeft = Offset(0f, y),
            size = Size(w, bandHeight),
        )
    }
}

private fun DrawScope.drawLightning(spec: ThemeSpec, t: Float) {
    val cycle = 6.5f
    val seed = floor(t / cycle).toInt()
    val local = t - seed * cycle
    val flash = when {
        local < 0.09f -> 1f - local / 0.09f
        local in 0.16f..0.24f -> (0.24f - local) / 0.08f * 0.65f
        else -> 0f
    }
    if (flash <= 0.01f) return

    val w = size.width
    val h = size.height
    // 全屏闪光
    drawRect(color = Color.White.copy(alpha = 0.26f * flash), size = size)

    // 折线闪电
    val rnd = Random(seed * 7919 + 17)
    val startX = w * (0.18f + rnd.nextFloat() * 0.64f)
    val path = Path().apply {
        moveTo(startX, 0f)
        var x = startX
        var y = 0f
        val segments = 6
        for (k in 1..segments) {
            x += (rnd.nextFloat() - 0.5f) * w * 0.09f
            y = h * 0.06f * k + rnd.nextFloat() * h * 0.02f
            lineTo(x, y)
        }
    }
    drawPath(path = path, color = Color(0xFFEAF4FF).copy(alpha = 0.95f * flash), style = Stroke(width = 2.4f * density, cap = StrokeCap.Round))
    drawPath(path = path, color = Color(0xFFBFE0FF).copy(alpha = 0.28f * flash), style = Stroke(width = 9f * density, cap = StrokeCap.Round))
}
