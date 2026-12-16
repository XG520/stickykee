package cn.stickykee.nativeapp.ui.weather

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import cn.stickykee.nativeapp.common.weather.WeatherOrb
import cn.stickykee.nativeapp.common.weather.WeatherPrecipitation
import cn.stickykee.nativeapp.common.weather.WeatherTheme
import cn.stickykee.nativeapp.common.weather.WeatherThemeResolver
import cn.stickykee.nativeapp.common.weather.lerpWeatherTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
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

private class WeatherParticles(budget: cn.stickykee.nativeapp.common.weather.WeatherParticleBudget) {
    val stars: List<StarSeed> = List(budget.stars) {
        val rnd = Random(20261216 + it)
        StarSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat() * 0.72f,
            radius = 0.7f + rnd.nextFloat() * 1.5f,
            phase = rnd.nextFloat() * 6.283f,
            speed = 0.5f + rnd.nextFloat() * 1.8f,
        )
    }
    val clouds: List<CloudSeed> = List(budget.clouds) { index ->
        val rnd = Random(8817 + index)
        val puffs = List(6) { k ->
            CloudPuff(
                dx = -0.9f + k * 0.36f + rnd.nextFloat() * 0.18f,
                dy = if (k % 2 == 0) 0.10f + rnd.nextFloat() * 0.14f else -0.06f + rnd.nextFloat() * 0.10f,
                r = 0.42f + rnd.nextFloat() * 0.34f,
            )
        }
        CloudSeed(
            x = index.toFloat() / budget.clouds + rnd.nextFloat() * 0.16f,
            y = 0.12f + rnd.nextFloat() * 0.30f,
            scale = 0.55f + rnd.nextFloat() * 0.55f,
            speed = 0.004f + rnd.nextFloat() * 0.007f,
            alpha = 0.55f + rnd.nextFloat() * 0.35f,
            puffs = puffs,
        )
    }
    val rain: List<RainSeed> = List(budget.rain) {
        val rnd = Random(4102 + it)
        RainSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = 0.9f + rnd.nextFloat() * 0.65f,
            length = 12f + rnd.nextFloat() * 16f,
            width = 0.8f + rnd.nextFloat() * 0.9f,
            alpha = 0.35f + rnd.nextFloat() * 0.45f,
        )
    }
    val snow: List<SnowSeed> = List(budget.snow) {
        val rnd = Random(7301 + it)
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
    val fogBands: Int = budget.fogBands
}

private val standardParticles: WeatherParticles by lazy { WeatherParticles(WeatherThemeResolver.budgetFor(false)) }
private val lowEndParticles: WeatherParticles by lazy { WeatherParticles(WeatherThemeResolver.budgetFor(true)) }

/**
 * 天气主题切换过渡：450ms 内对整套配色与场景参数做插值，避免闪烁。
 * 阅读时在绘制阶段读取 [progress]，只触发重绘不触发重组。
 */
class WeatherThemeTransitionState internal constructor(
    private val from: State<WeatherTheme>,
    private val to: State<WeatherTheme>,
    private val progress: () -> Float,
) {
    /** 当前插值主题（在 DrawScope 中调用，读取进度只注册绘制阶段订阅） */
    fun current(): WeatherTheme = lerpWeatherTheme(from.value, to.value, progress())
}

@Composable
fun rememberWeatherThemeTransition(target: WeatherTheme): WeatherThemeTransitionState {
    val from = remember { mutableStateOf(target) }
    val to = remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target != to.value) {
            from.value = lerpWeatherTheme(from.value, to.value, progress.value)
            to.value = target
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = WeatherThemeResolver.TRANSITION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }
    return remember(from, to, progress) {
        WeatherThemeTransitionState(from, to) { progress.value }
    }
}

/** 绘制一帧天气场景（纯矢量、零图片资源、零分配粒子位置由时间实时计算）。 */
fun DrawScope.drawWeatherTheme(theme: WeatherTheme, t: Float) {
    val particles = if (theme.lowEnd) lowEndParticles else standardParticles
    val p = theme.palette

    // 1) 天空渐变
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(p.skyTop), Color(p.skyMid), Color(p.skyBottom)),
            startY = 0f,
            endY = size.height,
        ),
        size = size,
    )

    // 2) 星空
    if (theme.starAmount > 0.02f) drawStars(particles.stars, theme, t)
    // 3) 日 / 月
    if (theme.orbAlpha > 0.02f) drawOrb(theme)
    // 4) 云层
    if (theme.cloudAmount > 0.02f) drawClouds(particles.clouds, theme, t)
    // 5) 降水
    when (theme.precipitation) {
        WeatherPrecipitation.RAIN -> if (theme.precipAmount > 0.02f) drawRain(particles.rain, theme, t)
        WeatherPrecipitation.SNOW -> if (theme.precipAmount > 0.02f) drawSnow(particles.snow, theme, t)
        WeatherPrecipitation.NONE -> Unit
    }
    // 6) 雾带
    if (theme.fogAmount > 0.02f) drawFog(theme, t, particles.fogBands)
    // 7) 雷暴闪电
    if (theme.lightning) drawLightning(theme, t)
}

private fun DrawScope.drawStars(stars: List<StarSeed>, theme: WeatherTheme, t: Float) {
    if (stars.isEmpty()) return
    val w = size.width
    val h = size.height
    val visible = ceil(stars.size * theme.starAmount.coerceIn(0f, 1f)).toInt().coerceIn(0, stars.size)
    val base = Color(theme.palette.star)
    for (i in 0 until visible) {
        val s = stars[i]
        val twinkle = 0.35f + 0.65f * abs(sin(t * s.speed + s.phase))
        drawCircle(
            color = base.copy(alpha = twinkle * theme.starAmount * 0.85f),
            radius = s.radius * density,
            center = Offset(s.x * w, s.y * h),
        )
    }
}

private fun DrawScope.drawOrb(theme: WeatherTheme) {
    val w = size.width
    val h = size.height
    val p = theme.orbProgress.coerceIn(0f, 1f)
    val minDim = min(w, h)
    val radius = minDim * 0.055f
    val center = Offset(
        x = w * (0.10f + 0.80f * p),
        y = h * (0.62f - 0.40f * sin(PI.toFloat() * p)),
    )
    val alpha = theme.orbAlpha
    val glow = Color(theme.palette.orbGlow)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(glow.copy(alpha = 0.50f * alpha), glow.copy(alpha = 0.16f * alpha), Color.Transparent),
            center = center,
            radius = radius * 3.6f,
        ),
        radius = radius * 3.6f,
        center = center,
    )
    val orbColor = Color(theme.palette.orb)
    drawCircle(color = orbColor.copy(alpha = alpha), radius = radius, center = center)
    if (theme.orb == WeatherOrb.MOON) {
        val shade = Color(0xFF9AA6C4)
        drawCircle(shade.copy(alpha = 0.28f * alpha), radius, Offset(center.x + radius * 0.32f, center.y - radius * 0.16f))
        drawCircle(shade.copy(alpha = 0.20f * alpha), radius * 0.20f, Offset(center.x - radius * 0.28f, center.y + radius * 0.22f))
        drawCircle(shade.copy(alpha = 0.16f * alpha), radius * 0.14f, Offset(center.x - radius * 0.05f, center.y - radius * 0.32f))
    } else {
        drawCircle(Color(0xFFFFFDE7).copy(alpha = 0.55f * alpha), radius * 0.55f, center)
    }
}

private fun DrawScope.drawClouds(clouds: List<CloudSeed>, theme: WeatherTheme, t: Float) {
    if (clouds.isEmpty()) return
    val w = size.width
    val h = size.height
    val dense = theme.cloudAmount.coerceIn(0f, 1f)
    val total = clouds.size
    val baseCloud = Color(theme.palette.cloud)
    val minDim = min(w, h)

    for (i in 0 until total) {
        val visible = (dense * total - i).coerceIn(0f, 1f)
        if (visible <= 0.01f) continue
        val c = clouds[i]
        val span = 1.45f
        val cx = (((c.x - t * c.speed) % span) + span) % span * w - 0.20f * w
        val cy = c.y * h
        val scale = c.scale * minDim * 0.20f
        val topLight = Color.White.copy(alpha = 0.10f * visible * dense)
        val bodyAlpha = 0.22f * c.alpha * visible * dense
        for (puff in c.puffs) {
            val px = cx + puff.dx * scale * 1.9f
            val py = cy + puff.dy * scale
            val pr = puff.r * scale
            drawCircle(baseCloud.copy(alpha = bodyAlpha), pr, Offset(px, py))
            drawCircle(topLight, pr * 0.62f, Offset(px - pr * 0.08f, py - pr * 0.28f))
        }
    }
}

private fun DrawScope.drawRain(rain: List<RainSeed>, theme: WeatherTheme, t: Float) {
    if (rain.isEmpty()) return
    val w = size.width
    val h = size.height
    val amount = theme.precipAmount.coerceIn(0f, 1f)
    val active = ceil(rain.size * amount).toInt().coerceIn(0, rain.size)
    val base = Color(theme.palette.precip)
    val minDim = min(w, h)
    for (i in 0 until active) {
        val r = rain[i]
        val fade = ((rain.size * amount) - i).coerceIn(0f, 1f)
        val yNorm = ((r.y + t * r.speed * 1.15f) % 1.12f) - 0.06f
        val xNorm = (r.x + yNorm * 0.06f) % 1.02f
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

private fun DrawScope.drawSnow(snow: List<SnowSeed>, theme: WeatherTheme, t: Float) {
    if (snow.isEmpty()) return
    val w = size.width
    val h = size.height
    val amount = theme.precipAmount.coerceIn(0f, 1f)
    val active = ceil(snow.size * amount).toInt().coerceIn(0, snow.size)
    val base = Color(theme.palette.precip)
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

private fun DrawScope.drawFog(theme: WeatherTheme, t: Float, bands: Int) {
    val w = size.width
    val h = size.height
    val fog = theme.fogAmount.coerceIn(0f, 1f)
    val color = Color(theme.palette.cloud)
    for (i in 0 until bands) {
        val yBase = 0.34f + i * (0.56f / bands)
        val y = yBase * h + sin(t * 0.08f + i * 1.3f) * h * 0.018f
        val bandHeight = h * 0.19f
        val shift = ((t * (0.015f + i * 0.004f) + i * 0.27f) % 1f) * w
        val alpha = fog * (0.15f - i * 0.012f).coerceAtLeast(0.07f)
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.Transparent,
                    color.copy(alpha = alpha),
                    color.copy(alpha = alpha * 0.85f),
                    Color.Transparent,
                ),
                start = Offset(shift - w * 0.7f, y),
                end = Offset(shift + w * 0.7f, y + bandHeight * 0.4f),
            ),
            topLeft = Offset(0f, y),
            size = Size(w, bandHeight),
        )
    }
}

private fun DrawScope.drawLightning(theme: WeatherTheme, t: Float) {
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
    drawRect(color = Color.White.copy(alpha = 0.26f * flash), size = size)

    val rnd = Random(seed * 7919 + 17)
    val startX = w * (0.18f + rnd.nextFloat() * 0.64f)
    val path = Path().apply {
        moveTo(startX, 0f)
        var x = startX
        var y = 0f
        for (k in 1..6) {
            x += (rnd.nextFloat() - 0.5f) * w * 0.09f
            y = h * 0.06f * k + rnd.nextFloat() * h * 0.02f
            lineTo(x, y)
        }
    }
    drawPath(path, Color(0xFFEAF4FF).copy(alpha = 0.95f * flash), style = Stroke(width = 2.4f * density, cap = StrokeCap.Round))
    drawPath(path, Color(0xFFBFE0FF).copy(alpha = 0.28f * flash), style = Stroke(width = 9f * density, cap = StrokeCap.Round))
}
