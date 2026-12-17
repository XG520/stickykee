package cn.stickykee.nativeapp.ui.weather

import android.content.res.Resources
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import cn.stickykee.nativeapp.R
import cn.stickykee.nativeapp.common.weather.Season
import cn.stickykee.nativeapp.common.weather.WeatherFamily
import cn.stickykee.nativeapp.common.weather.WeatherKind
import cn.stickykee.nativeapp.common.weather.WeatherSimConfig
import cn.stickykee.nativeapp.common.weather.WeatherSimulation
import cn.stickykee.nativeapp.common.weather.WeatherTheme
import cn.stickykee.nativeapp.common.weather.lerpWeatherTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 天气场景绘制引擎：移植自开源项目 greywen/web-weather（MIT）的 Canvas 2D 粒子系统与 CSS 叠加层。
 * 素材：clouds_1/2/3.png（云层视差）、smoke_1.jpg / smoke_2.png（雾层与漂浮烟雾）。
 *
 * 实现要点：
 *  - 全部效果为时间的纯函数（无状态、零每帧分配），同一帧多处绘制结果一致；
 *  - 1 CSS px 当作 1dp 换算，保证不同分辨率/密度下视觉比例与 Web 端一致；
 *  - 粒子数量由 WeatherSimConfig 控制，低端机已在配置层减半；
 *  - 天气切换使用 450ms 交叉淡入淡出（对应开源项目 transition 交叉过渡）。
 */

class WeatherSceneAssets(
    val clouds1: ImageBitmap,
    val clouds2: ImageBitmap,
    val clouds3: ImageBitmap,
    val smoke1: ImageBitmap,
    val smoke2: ImageBitmap,
)

@Composable
fun rememberWeatherSceneAssets(): WeatherSceneAssets {
    val resources = LocalContext.current.resources
    return remember(resources) { loadWeatherSceneAssets(resources) }
}

private fun loadWeatherSceneAssets(resources: Resources): WeatherSceneAssets {
    val opts = android.graphics.BitmapFactory.Options().apply { inScaled = false }
    fun load(id: Int): ImageBitmap =
        android.graphics.BitmapFactory.decodeResource(resources, id, opts).asImageBitmap()
    return WeatherSceneAssets(
        clouds1 = load(R.drawable.weather_clouds_1),
        clouds2 = load(R.drawable.weather_clouds_2),
        clouds3 = load(R.drawable.weather_clouds_3),
        smoke1 = load(R.drawable.weather_smoke_1),
        smoke2 = load(R.drawable.weather_smoke_2),
    )
}

// ---------------------------------------------------------------------------
// 过渡状态
// ---------------------------------------------------------------------------

/**
 * 天气主题切换过渡：450ms 内对整套主题参数插值，并对天气类型变化做交叉淡入淡出。
 * 阅读进度只在绘制阶段进行，只触发重绘不触发重组。
 */
class WeatherThemeTransitionState internal constructor(
    private val from: State<WeatherTheme>,
    private val to: State<WeatherTheme>,
    private val progress: () -> Float,
) {
    fun fromTheme(): WeatherTheme = from.value
    fun toTheme(): WeatherTheme = to.value
    fun progressValue(): Float = progress()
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
                    durationMillis = WeatherSimulation.TRANSITION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }
    return remember(from, to, progress) {
        WeatherThemeTransitionState(from, to) { progress.value }
    }
}

/** 绘制带交叉淡入淡出过渡的天气场景，末尾叠加可读性蒙层。 */
fun DrawScope.drawWeatherThemeTransition(
    state: WeatherThemeTransitionState,
    timeSeconds: Float,
    assets: WeatherSceneAssets,
    scrim: Color = Color.Transparent,
) {
    val p = state.progressValue().coerceIn(0f, 1f)
    val from = state.fromTheme()
    val to = state.toTheme()
    if (p >= 1f || from == to) {
        drawWeatherScene(to, timeSeconds, assets)
    } else {
        drawWeatherScene(from, timeSeconds, assets)
        val paint = Paint().apply { alpha = p }
        val bounds = Rect(0f, 0f, size.width, size.height)
        drawContext.canvas.saveLayer(bounds, paint)
        drawWeatherScene(to, timeSeconds, assets)
        drawContext.canvas.restore()
    }
    if (scrim.alpha > 0f) drawRect(color = scrim)
}

// ---------------------------------------------------------------------------
// 确定性粒子种子（只生成一次）
// ---------------------------------------------------------------------------

private data class RainSeed(val x: Float, val y: Float, val speed: Float, val length: Float, val opacity: Float)
private data class SnowSeed(val x: Float, val y: Float, val speed: Float, val radius: Float, val offset: Float, val opacity: Float)
private data class HailSeed(val x: Float, val y: Float, val speed: Float, val size: Float, val shape: Int)
private data class PuffSeed(val x: Float, val y: Float, val z: Float, val opacity: Float, val phase: Float, val drift: Float)
private data class SandSeed(val x: Float, val y: Float, val speed: Float, val size: Float, val opacity: Float, val phase: Float, val amp: Float, val color: Int, val shape: Int, val rotSpeed: Float)
private data class DebrisSeed(val x: Float, val y: Float, val speed: Float, val size: Float, val phase: Float, val amp: Float, val type: Int, val rotSpeed: Float, val opacity: Float)
private data class CloudLayerSpec(
    val image: ImageBitmap,
    val durationSec: Float,
    val baseOpacity: Float,
    val coverFactor: Float,
)

private val RAIN_SEEDS: List<RainSeed> by lazy {
    val rnd = Random(4102)
    List(600) {
        RainSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = rnd.nextFloat() * 15f + 15f,
            length = rnd.nextFloat() * 20f + 20f,
            opacity = rnd.nextFloat() * 0.4f + 0.1f,
        )
    }
}

private val SNOW_SEEDS: List<SnowSeed> by lazy {
    val rnd = Random(7301)
    List(400) {
        SnowSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = rnd.nextFloat() * 1.5f + 0.5f,
            radius = rnd.nextFloat() * 3f + 1f,
            offset = rnd.nextFloat() * (PI.toFloat() * 2f),
            opacity = rnd.nextFloat() * 0.6f + 0.2f,
        )
    }
}

private val HAIL_SEEDS: List<HailSeed> by lazy {
    val rnd = Random(9127)
    List(150) {
        HailSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = rnd.nextFloat() * 6f + 14f,
            size = rnd.nextFloat() * 5f + 4f,
            shape = rnd.nextInt(6),
        )
    }
}

private val PUFF_SEEDS: List<PuffSeed> by lazy {
    val rnd = Random(5531)
    List(10) {
        PuffSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            z = rnd.nextFloat(),
            opacity = rnd.nextFloat() * 0.12f + 0.05f,
            phase = rnd.nextFloat() * (PI.toFloat() * 2f),
            drift = if (rnd.nextFloat() > 0.5f) 1f else -1f,
        )
    }
}

private val SAND_SEEDS: List<SandSeed> by lazy {
    val rnd = Random(3311)
    List(350) {
        SandSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = rnd.nextFloat() * 5f + 2f,
            size = rnd.nextFloat() * 2.5f + 1f,
            opacity = rnd.nextFloat() * 0.4f + 0.15f,
            phase = rnd.nextFloat() * (PI.toFloat() * 2f),
            amp = rnd.nextFloat() * 0.8f + 0.2f,
            color = rnd.nextInt(3),
            shape = rnd.nextInt(12),
            rotSpeed = (rnd.nextFloat() - 0.5f) * 0.08f,
        )
    }
}

private val DEBRIS_SEEDS: List<DebrisSeed> by lazy {
    val rnd = Random(8821)
    List(25) {
        DebrisSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat(),
            speed = rnd.nextFloat() * 3f + 3f,
            size = rnd.nextFloat() * 8f + 4f,
            phase = rnd.nextFloat() * (PI.toFloat() * 2f),
            amp = rnd.nextFloat() * 2f + 1f,
            type = rnd.nextInt(5),
            rotSpeed = (rnd.nextFloat() - 0.5f) * 0.15f,
            opacity = rnd.nextFloat() * 0.3f + 0.2f,
        )
    }
}

private val GRAIN_SHAPES: List<FloatArray> by lazy {
    val rnd = Random(6677)
    List(12) {
        val sides = 3 + rnd.nextInt(4)
        FloatArray(sides * 2) { idx ->
            val v = idx / 2
            val angle = (v.toFloat() / sides) * PI.toFloat() * 2f + (rnd.nextFloat() - 0.5f) * 0.6f
            val dist = 0.5f + rnd.nextFloat() * 0.5f
            if (idx % 2 == 0) cos(angle) * dist else sin(angle) * dist
        }
    }
}

// ---------------------------------------------------------------------------
// 主绘制入口
// ---------------------------------------------------------------------------

/** 绘制一帧天气场景（纯矢量 + 开源纹理素材，时间纯函数驱动）。 */
fun DrawScope.drawWeatherScene(theme: WeatherTheme, t: Float, assets: WeatherSceneAssets) {
    val u = density
    val w = size.width
    val h = size.height
    val logicalW = w / u
    val logicalH = h / u
    val cfg = theme.config
    val time = t.coerceAtLeast(0f)

    // 1) 天空渐变（开源项目各天气类型的 Tailwind 渐变）
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(theme.skyTop), Color(theme.skyBottom)),
            startY = 0f,
            endY = h,
        ),
        size = size,
    )

    // 2) 夜晚压暗层（对齐 WeatherCanvas darkness）
    if (theme.darkness > 0.01f) {
        drawRect(color = Color(5, 5, 20).copy(alpha = theme.darkness.coerceIn(0f, 1f)), size = size)
    }

    // 2.5) 夜空：星点 + 月亮（按当前时间与月相计算弧线轨迹；云/雨/雾等天气会自然遮挡或减淡）
    drawNightSky(theme, time, u, w, h)

    // 3) 视差云层（多云 / 阴天 / 各类雨雪 / 冰雹）
    if (theme.kind.family == WeatherFamily.CLOUDY || theme.kind.family == WeatherFamily.RAIN ||
        theme.kind.family == WeatherFamily.HAIL || theme.kind.family == WeatherFamily.SNOW
    ) {
        drawCloudOverlay(theme, time, u, w, assets)
    }

    // 4) 各天气类型的 Canvas 粒子系统（同大类细分类共享引擎，强度由配置参数区分）
    when (theme.kind.family) {
        WeatherFamily.SUNNY -> drawSunny(cfg, time, u, w, h, logicalW, logicalH)
        WeatherFamily.RAIN -> drawRainScene(cfg, time, u, logicalW, logicalH, isHail = false)
        WeatherFamily.SNOW -> drawSnowScene(cfg, time, u, logicalW, logicalH)
        WeatherFamily.FOG -> drawFoggy(cfg, time, u, w, h, logicalW, logicalH, assets)
        WeatherFamily.HAIL -> drawRainScene(cfg, time, u, logicalW, logicalH, isHail = true)
        WeatherFamily.SAND -> drawSandstorm(cfg, time, u, w, h, logicalW, logicalH)
        WeatherFamily.CLOUDY, WeatherFamily.ICY -> Unit
    }

    // 4.5) 四季 / 节气氛围层（春花瓣 / 夏夜萤火 / 秋落叶 / 冬霜絮）
    drawSeasonAmbience(theme, time, u, w, h)

    // 5) 雾天叠加层（FogOverlay：渐变洗底 + smoke_1 / smoke_2 漂浮）
    if (theme.kind == WeatherKind.FOGGY) {
        drawFogTextures(cfg, time, u, w, h, assets)
    }
}

// ---------------------------------------------------------------------------
// 云层视差（CloudOverlay：3 层 PNG 水平循环，速度 20s/15s/17s）
// ---------------------------------------------------------------------------

/** 原项目 CloudOverlay：三层云带固定贴在屏幕上部 500 CSS px 内，素材按原始尺寸横向 repeat-x 滚动。 */
private const val CLOUD_BAND_CSS_PX = 500f

private fun DrawScope.drawCloudOverlay(
    theme: WeatherTheme,
    t: Float,
    u: Float,
    w: Float,
    assets: WeatherSceneAssets,
) {
    val cfg = theme.config
    val cc = cfg.cloudCover.coerceIn(0f, 1f)
    if (cc <= 0.001f) return
    // 原项目：playbackRate = max(0.2, config.speed)，三层动画时长 20s / 15s / 17s
    val speed = max(0.2f, cfg.speed)
    val bandH = (CLOUD_BAND_CSS_PX * u).coerceAtMost(size.height)
    if (bandH <= 1f) return

    // 叠放顺序与原项目 DOM 一致（从后到前）：
    // clouds-1 = clouds_2.png（远层白云）→ clouds-2 = clouds_1.png（中层暗云）→ clouds-3 = clouds_3.png（近层云丝）
    // 透明度直接取原公式：0.04 + cc*0.18 / 0.05 + cc*0.20 / 0.04 + cc*0.15，素材自身颜色不做叠色。
    val layers = listOf(
        CloudLayerSpec(assets.clouds2, 20f, 0.04f, 0.18f),
        CloudLayerSpec(assets.clouds1, 15f, 0.05f, 0.20f),
        CloudLayerSpec(assets.clouds3, 17f, 0.04f, 0.15f),
    )
    clipRect(0f, 0f, w, bandH) {
        for (layer in layers) {
            val alpha = (layer.baseOpacity + cc * layer.coverFactor).coerceIn(0f, 1f)
            if (alpha <= 0.005f) continue
            val img = layer.image
            // CSS background-size: auto → 素材原始像素即 1:1 逻辑像素（px→dp）
            val tileW = img.width * u
            if (tileW <= 1f) continue
            val tileH = (img.height * u).coerceAtMost(bandH)
            val dstW = tileW.roundToInt().coerceAtLeast(1)
            // background-position 从 0 0 匀速走到 -tileW 0（线性循环）
            val phase = ((t * speed / layer.durationSec) % 1f + 1f) % 1f
            val offset = phase * tileW
            var x = -offset
            while (x < w) {
                if (x + tileW > 0f) {
                    drawImage(
                        image = img,
                        dstOffset = IntOffset(x.roundToInt(), 0),
                        dstSize = IntSize(dstW, tileH.roundToInt().coerceAtLeast(1)),
                        alpha = alpha,
                        filterQuality = FilterQuality.Low,
                    )
                }
                x += tileW
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 四季 / 节气氛围层：春花瓣、夏夜萤火、秋落叶、冬霜絮（随当前季节与节气自动切换）
// ---------------------------------------------------------------------------

private data class SeasonSeed(
    val x: Float,
    val y: Float,
    val speed: Float,
    val size: Float,
    val phase: Float,
    val drift: Float,
    val tone: Int,
    val rot: Float,
    /** 景深 0..1：越大越"近"，尺寸更大、更快、更清晰 */
    val depth: Float,
)

private val PETAL_SEEDS: List<SeasonSeed> by lazy {
    val rnd = Random(3107)
    List(26) {
        SeasonSeed(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat() * 22f + 14f, rnd.nextFloat() * 2.4f + 4.0f,
            rnd.nextFloat() * 6.28f, rnd.nextFloat() * 2f - 1f, rnd.nextInt(4), rnd.nextFloat() * 6.28f, rnd.nextFloat())
    }
}

private val LEAF_SEEDS: List<SeasonSeed> by lazy {
    val rnd = Random(4203)
    List(18) {
        SeasonSeed(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat() * 30f + 18f, rnd.nextFloat() * 3.0f + 4.6f,
            rnd.nextFloat() * 6.28f, rnd.nextFloat() * 2f - 1f, rnd.nextInt(4), rnd.nextFloat() * 6.28f, rnd.nextFloat())
    }
}

private val FIREFLY_SEEDS: List<SeasonSeed> by lazy {
    val rnd = Random(5309)
    List(16) {
        SeasonSeed(rnd.nextFloat(), rnd.nextFloat() * 0.66f + 0.10f, rnd.nextFloat() * 0.9f + 0.5f,
            rnd.nextFloat() * 1.5f + 1.3f, rnd.nextFloat() * 6.28f, rnd.nextFloat() * 2f - 1f, 0, rnd.nextFloat() * 6.28f, rnd.nextFloat())
    }
}

private val FROST_SEEDS: List<SeasonSeed> by lazy {
    val rnd = Random(6401)
    List(42) {
        SeasonSeed(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat() * 10f + 5f, rnd.nextFloat() * 1.5f + 0.7f,
            rnd.nextFloat() * 6.28f, rnd.nextFloat() * 2f - 1f, 0, rnd.nextFloat() * 6.28f, rnd.nextFloat())
    }
}

/** 樱花/桃花花瓣单位路径：瓣基在 (0,1)，瓣尖带缺口位于 y≈-0.92，x∈[-0.95,0.95]。 */
private val PETAL_UNIT: Path by lazy {
    Path().apply {
        moveTo(0f, 1f)
        cubicTo(-0.55f, 0.65f, -0.95f, -0.15f, -0.42f, -0.92f)
        lineTo(0f, -0.55f)
        lineTo(0.42f, -0.92f)
        cubicTo(0.95f, -0.15f, 0.55f, 0.65f, 0f, 1f)
        close()
    }
}

/** 银杏叶单位路径（成都秋日代表性树种）：叶柄端在 (0,0.55)，扇形叶面向上展开，顶缘中央有浅裂。 */
private val GINKGO_UNIT: Path by lazy {
    Path().apply {
        moveTo(0f, 0.55f)
        cubicTo(1.15f, 0.18f, 1.22f, -0.72f, 0.46f, -0.95f)
        quadraticTo(0.14f, -0.74f, 0f, -0.40f)
        quadraticTo(-0.14f, -0.74f, -0.46f, -0.95f)
        cubicTo(-1.22f, -0.72f, -1.15f, 0.18f, 0f, 0.55f)
        close()
    }
}

private fun DrawScope.drawSeasonAmbience(theme: WeatherTheme, t: Float, u: Float, w: Float, h: Float) {
    val kind = theme.kind
    // 雾天/沙尘暴本身遮蔽视野，冰雹交由天气场景，不再叠加季节粒子
    if (kind.family == WeatherFamily.FOG || kind.family == WeatherFamily.SAND || kind == WeatherKind.HAIL) return
    val wind = theme.config.wind
    val dim = theme.darkness.coerceIn(0f, 0.85f)
    when (theme.season) {
        Season.SPRING -> drawPetals(t, u, w, h, wind, 1f - dim * 0.5f)
        Season.SUMMER -> {
            val hour = ((theme.hour % 24f) + 24f) % 24f
            val nightFactor = when {
                hour >= 19f -> ((hour - 19f) / 3f).coerceIn(0f, 1f)
                hour < 5f -> ((5f - hour) / 3f).coerceIn(0f, 1f)
                else -> 0f
            }
            // 夏夜萤火：仅在晴/多云/阴天夜晚出现，雨雪天不出没
            if (nightFactor > 0.05f && kind.family != WeatherFamily.RAIN && kind.family != WeatherFamily.SNOW) {
                drawFireflies(t, u, w, h, nightFactor)
            }
        }
        Season.AUTUMN -> drawLeaves(t, u, w, h, wind, 1f - dim * 0.4f)
        Season.WINTER -> drawFrostMotes(t, u, w, h, wind, 1f - dim * 0.4f)
    }
}

/** 春：带缺口的花瓣，随风侧飘并做 3D 翻面（横向压扁模拟翻转），近大远小。 */
private fun DrawScope.drawPetals(t: Float, u: Float, w: Float, h: Float, wind: Float, alphaScale: Float) {
    val span = h + 100f * u
    // 樱粉 / 梨白 / 桃粉 / 海棠
    val tones = listOf(
        Color(255, 205, 224) to Color(255, 236, 244),
        Color(255, 244, 248) to Color(255, 224, 236),
        Color(250, 176, 204) to Color(255, 214, 228),
        Color(246, 158, 186) to Color(255, 196, 214),
    )
    for (s in PETAL_SEEDS) {
        val near = 0.55f + s.depth * 0.75f
        val y = ((s.y * span + t * s.speed * near * u) % span) - 50f * u
        val sway = sin(t * (1.0f + s.depth * 0.7f) + s.phase) * 34f * u * near
        val x = (((s.x * w + t * wind * 30f * u * near * (1f + s.drift * 0.35f) + sway) % w) + w) % w
        // 3D 翻面：cos 越小越接近侧立
        val flip = 0.28f + 0.72f * abs(cos(t * (1.5f + s.depth) + s.phase))
        val ang = t * (48f + s.depth * 30f) * (if (s.drift >= 0f) 1f else -1f) + s.rot * 57.3f
        val fade = 0.78f + 0.22f * sin(t * 0.9f + s.phase * 1.7f)
        val alpha = (0.40f + 0.38f * s.depth) * fade * alphaScale
        if (alpha <= 0.02f) continue
        val (tip, base) = tones[s.tone % tones.size]
        val sizePx = s.size * near * u
        withTransform({
            translate(x, y)
            rotate(ang, pivot = Offset.Zero)
            scale(scaleX = flip, scaleY = 1f, pivot = Offset.Zero)
        }) {
            // 实色填充 + 内层高光（变换块内的渐变着色器在部分机型上不生效，改用纯色叠加保证各机型一致）
            drawPath(
                path = PETAL_UNIT,
                color = tip.copy(alpha = alpha),
                style = androidx.compose.ui.graphics.drawscope.Fill,
            )
            drawOval(
                color = base.copy(alpha = alpha * 0.55f),
                topLeft = Offset(-0.34f * sizePx, -0.62f * sizePx),
                size = Size(0.68f * sizePx, 1.0f * sizePx),
            )
        }
    }
}

/** 秋：银杏扇形叶，金色渐变 + 放射叶脉 + 叶柄，翻面旋转飘落。 */
private fun DrawScope.drawLeaves(t: Float, u: Float, w: Float, h: Float, wind: Float, alphaScale: Float) {
    val span = h + 110f * u
    // 金黄 / 琥珀 / 橙金 / 褐黄（枯萎程度递增）
    val tones = listOf(
        Color(247, 198, 82) to Color(232, 162, 46),
        Color(240, 176, 66) to Color(206, 126, 38),
        Color(232, 152, 58) to Color(188, 104, 40),
        Color(206, 164, 68) to Color(150, 116, 52),
    )
    for (s in LEAF_SEEDS) {
        val near = 0.55f + s.depth * 0.75f
        val y = ((s.y * span + t * s.speed * near * u) % span) - 55f * u
        // 落叶摆动更慢、幅度更大，像被气流托着左右荡
        val swing = sin(t * (0.9f + s.depth * 0.4f) + s.phase) * 52f * u * near
        val x = (((s.x * w + t * wind * 40f * u * near * (1f + s.drift * 0.35f) + swing) % w) + w) % w
        val flip = 0.32f + 0.68f * abs(cos(t * (1.2f + s.depth * 0.8f) + s.phase))
        val ang = t * (62f + s.depth * 34f) * (if (s.drift >= 0f) 1f else -1f) + s.rot * 57.3f
        val alpha = (0.42f + 0.40f * s.depth) * alphaScale
        if (alpha <= 0.02f) continue
        val (light, dark) = tones[s.tone % tones.size]
        val sizePx = s.size * near * u
        withTransform({
            translate(x, y)
            rotate(ang, pivot = Offset.Zero)
            scale(scaleX = flip, scaleY = 1f, pivot = Offset.Zero)
        }) {
            drawPath(
                path = GINKGO_UNIT,
                color = light.copy(alpha = alpha),
                style = androidx.compose.ui.graphics.drawscope.Fill,
            )
            // 叶面下缘叠一层暗部，形成受光过渡
            drawOval(
                color = dark.copy(alpha = alpha * 0.38f),
                topLeft = Offset(-0.55f * sizePx, -0.15f * sizePx),
                size = Size(1.1f * sizePx, 0.72f * sizePx),
            )
            // 放射叶脉（3 条，从叶基向叶缘）
            val vein = dark.copy(alpha = alpha * 0.38f)
            drawLine(vein, Offset(0f, 0.5f * sizePx), Offset(0f, -0.7f * sizePx), strokeWidth = 0.55f * u * near, cap = StrokeCap.Round)
            drawLine(vein, Offset(0f, 0.45f * sizePx), Offset(0.78f * sizePx, -0.52f * sizePx), strokeWidth = 0.5f * u * near, cap = StrokeCap.Round)
            drawLine(vein, Offset(0f, 0.45f * sizePx), Offset(-0.78f * sizePx, -0.52f * sizePx), strokeWidth = 0.5f * u * near, cap = StrokeCap.Round)
            // 叶柄
            drawLine(dark.copy(alpha = alpha * 0.8f), Offset(0f, 0.5f * sizePx), Offset(0.05f * sizePx, 1.25f * sizePx), strokeWidth = 0.85f * u * near, cap = StrokeCap.Round)
        }
    }
}

/** 夏夜：萤火虫——低空缓慢游走，双频呼吸闪烁，内核 + 柔光两层叠加。 */
private fun DrawScope.drawFireflies(t: Float, u: Float, w: Float, h: Float, nightFactor: Float) {
    for (s in FIREFLY_SEEDS) {
        val sp = s.speed
        // 双轴异频漂移，轨迹更接近真实昆虫的无规则盘旋
        val x = (((s.x * w + sin(t * sp * 0.7f + s.phase) * 46f * u + sin(t * sp * 1.9f + s.phase * 2.3f) * 16f * u + t * s.drift * 5f * u) % w) + w) % w
        val y = (s.y * h + cos(t * sp * 0.55f + s.phase * 1.7f) * 30f * u + sin(t * sp * 1.3f + s.phase) * 10f * u)
            .coerceIn(h * 0.06f, h * 0.96f)
        // 呼吸：长暗短亮，三阶幂让亮峰更突兀
        val breath = 0.5f + 0.5f * sin(t * sp * 2.1f + s.phase * 3f)
        val pulse = breath * breath * breath
        val alpha = (0.04f + 0.9f * pulse) * nightFactor
        if (alpha <= 0.02f) continue
        val r = s.size * (0.7f + 0.5f * s.depth) * u
        val glowR = r * 5.2f
        drawCircle(
            color = Color(214, 240, 130).copy(alpha = 0.16f * alpha),
            radius = glowR,
            center = Offset(x, y),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = Color(232, 250, 160).copy(alpha = 0.30f * alpha),
            radius = r * 2.1f,
            center = Offset(x, y),
            blendMode = BlendMode.Screen,
        )
        drawCircle(color = Color(250, 255, 210).copy(alpha = alpha), radius = r, center = Offset(x, y))
    }
}

/** 冬：钻石尘般的细碎冰晶（柔光点 + 少量六芒冰晶反光），底部与两角结霜。 */
private fun DrawScope.drawFrostMotes(t: Float, u: Float, w: Float, h: Float, wind: Float, alphaScale: Float) {
    val span = h + 60f * u
    // 底部结霜：从底边向上淡出的冷白霜雾
    drawRect(
        brush = Brush.verticalGradient(
            0f to Color.Transparent,
            0.55f to Color(214, 232, 250).copy(alpha = 0.07f * alphaScale),
            1f to Color(226, 240, 255).copy(alpha = 0.18f * alphaScale),
            startY = h * 0.72f,
            endY = h,
        ),
        topLeft = Offset(0f, h * 0.72f),
        size = Size(w, h * 0.28f),
    )
    // 左右下角霜花：径向冷光晕，模拟窗玻璃边缘凝霜
    val frostR = min(w * 0.62f, 460f * u)
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(232, 243, 255).copy(alpha = 0.20f * alphaScale),
            0.45f to Color(222, 238, 255).copy(alpha = 0.08f * alphaScale),
            1f to Color(220, 236, 255).copy(alpha = 0f),
            center = Offset(0f, h),
            radius = frostR,
        ),
        radius = frostR,
        center = Offset(0f, h),
    )
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(232, 243, 255).copy(alpha = 0.20f * alphaScale),
            0.45f to Color(222, 238, 255).copy(alpha = 0.08f * alphaScale),
            1f to Color(220, 236, 255).copy(alpha = 0f),
            center = Offset(w, h),
            radius = frostR,
        ),
        radius = frostR,
        center = Offset(w, h),
    )

    for (s in FROST_SEEDS) {
        val near = 0.45f + s.depth * 0.85f
        val y = ((s.y * span + t * s.speed * near * u) % span) - 30f * u
        // 冰晶随风几乎水平缓漂，只带轻微下沉摆动
        val x = (((s.x * w + t * wind * 18f * u * near + sin(t * 0.7f + s.phase) * 14f * u * near) % w) + w) % w
        // 闪烁是短暂的反光点：快闪慢灭
        val glint = sin(t * (1.1f + s.depth * 1.6f) + s.phase)
        val twinkle = if (glint > 0f) glint * glint else 0f
        val alpha = (0.10f + 0.55f * twinkle) * (0.55f + 0.45f * s.depth) * alphaScale
        if (alpha <= 0.015f) continue
        val r = s.size * near * u
        // 柔光晕（只给较近的晶粒，避免满屏光斑）
        if (s.depth > 0.55f) {
            drawCircle(
                color = Color(206, 228, 250).copy(alpha = alpha * 0.22f),
                radius = r * 2.8f,
                center = Offset(x, y),
            )
        }
        drawCircle(color = Color(238, 247, 255).copy(alpha = alpha), radius = r, center = Offset(x, y))
        // 少量较大晶粒呈现六芒冰晶反光（3 条 60° 交叉细线）
        if (s.depth > 0.72f && twinkle > 0.3f) {
            val rayAlpha = alpha * 0.5f * twinkle
            val len = r * 3.1f
            for (k in 0..2) {
                val a = (k * 60f + s.rot * 57.3f) * (PI.toFloat() / 180f)
                val dx = cos(a) * len
                val dy = sin(a) * len
                drawLine(
                    color = Color(240, 249, 255).copy(alpha = rayAlpha),
                    start = Offset(x - dx, y - dy),
                    end = Offset(x + dx, y + dy),
                    strokeWidth = 0.45f * u,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 晴天：太阳光晕 + 镜头光斑 + 地面反光（SunEffect）
// ---------------------------------------------------------------------------

private fun DrawScope.drawSunny(cfg: WeatherSimConfig, t: Float, u: Float, w: Float, h: Float, logicalW: Float, logicalH: Float) {
    val time = cfg.timeHours
    // 夜晚（18:00 后 / 06:00 前）不绘制太阳本体、光晕与镜头光斑：
    // 这些天体元素只由夜空层（月亮）呈现，避免夜晚月亮与残留太阳圆/光晕叠加成两个天体。
    if (time < 6f || time >= 18f) return
    val progress = (time - 6f) / 12f
    val sunX = w * (0.1f + progress * 0.8f)
    val sunY = h * 0.15f + abs(progress - 0.5f).times(2f).pow(2f) * (h * 0.3f)
    val clamped = progress.coerceIn(0f, 1f)
    val sunCycle = sin(clamped * PI.toFloat()) * 0.7f + 0.3f
    val intensity = (sunCycle * cfg.intensity).coerceIn(0f, 3f)
    if (intensity <= 0.01f) return

    // 1. 太阳大光晕（screen 混合）
    val glowRadius = max(w, h) * (0.4f + intensity * 0.4f)
    val baseOpacity = (0.6f * intensity).coerceAtMost(0.85f)
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color.White.copy(alpha = baseOpacity),
            0.1f to Color.White.copy(alpha = baseOpacity * 0.3f),
            0.5f to Color.White.copy(alpha = baseOpacity * 0.08f),
            1f to Color.White.copy(alpha = 0f),
            center = Offset(sunX, sunY),
            radius = glowRadius,
        ),
        radius = glowRadius,
        center = Offset(sunX, sunY),
        blendMode = BlendMode.Screen,
    )

    // 2. 镜头光斑（SunEffect.drawFlares）
    val flares = listOf(
        Flare(-0.2f, 60f, 0.06f, 255, 255, 255),
        Flare(0.4f, 30f, 0.035f, 200, 240, 255),
        Flare(1.0f, 80f, 0.08f, 255, 245, 220),
        Flare(1.5f, 50f, 0.08f, 255, 250, 230),
        Flare(2.0f, 100f, 0.1f, 255, 240, 200),
    )
    val cx = w / 2f
    val cy = h / 2f
    val intensityScale = 0.7f + intensity * 0.3f
    for (f in flares) {
        val realX = cx + (cx - sunX) * f.distRatio
        val realY = cy + (cy - sunY) * f.distRatio
        val alpha = min(f.opacity * intensityScale, 0.12f)
        val radius = f.size * u * (0.9f + intensity * 0.1f)
        drawCircle(
            color = Color(f.r, f.g, f.b, 255).copy(alpha = alpha),
            radius = radius,
            center = Offset(realX, realY),
            blendMode = BlendMode.Screen,
        )
    }

    // 3. 底部地面反光（SunEffect.drawBottomGlow）
    val sunRatio = (sunX / w).coerceIn(0f, 1f)
    val glowX = sunRatio * w
    val baseRadius = max(60f * u, w * 0.15f)
    val bottomRadius = baseRadius * (0.6f + intensity * 0.4f)
    val glowY = h - 30f * u
    withTransform({
        translate(glowX, glowY)
        scale(2.5f, 0.3f, pivot = Offset.Zero)
    }) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.35f * intensity),
                0.35f to Color(255, 250, 230, 255).copy(alpha = 0.12f * intensity),
                1f to Color.White.copy(alpha = 0f),
                center = Offset.Zero,
                radius = bottomRadius,
            ),
            radius = bottomRadius,
            center = Offset.Zero,
            blendMode = BlendMode.Screen,
        )
    }
}

private data class Flare(val distRatio: Float, val size: Float, val opacity: Float, val r: Int, val g: Int, val b: Int)

// ---------------------------------------------------------------------------
// 雨天 / 冰雹：雨丝 + 地面水花 + 分叉闪电 + 冰雹与地面积冰
// ---------------------------------------------------------------------------

private fun DrawScope.drawRainScene(
    cfg: WeatherSimConfig,
    t: Float,
    u: Float,
    logicalW: Float,
    logicalH: Float,
    isHail: Boolean,
) {
    val ground = logicalH - 10f

    // 雷暴：全屏闪光 + 分叉闪电（随机但可重现的周期脉冲）
    if (cfg.thunder) {
        drawLightning(cfg, t, u, logicalW, logicalH)
    }

    // 雨丝数量：雨天 = particleCount（上限为种子数 600，低端机已在配置层减半）；冰雹 = 背景雨 min(particleCount, 30)
    val rawCount = if (isHail) min(cfg.particleCount, 30) else cfg.particleCount
    val rainCount = min(rawCount, RAIN_SEEDS.size).coerceAtLeast(0)
    val rainSpeedMult = if (isHail) cfg.speed * 0.6f else cfg.speed
    val wind = cfg.wind
    if (rainCount > 0) {
        val logicalSpan = logicalH + 40f
        // 雨强：细雨丝更短更淡，暴雨更粗更亮（intensity 0.2..1）
        val rainIntensity = cfg.intensity.coerceIn(0.2f, 1f)
        val lenScale = 0.55f + 0.45f * rainIntensity
        val alphaScale = 0.55f + 0.45f * rainIntensity
        val strokeW = (0.85f + 0.5f * rainIntensity) * u
        for (i in 0 until min(rainCount, RAIN_SEEDS.size)) {
            val s = RAIN_SEEDS[i]
            val y = ((s.y * logicalH + t * s.speed * rainSpeedMult * 60f) % logicalSpan) - 30f
            val x = (((s.x * (logicalW + 200f) + t * wind * 60f) % (logicalW + 200f)) + (logicalW + 200f)) % (logicalW + 200f) - 100f
            val dropLen = s.length * lenScale
            val endY = y + dropLen
            // 雨丝（细线，带风向偏移）
            drawLine(
                color = Color(180, 200, 235).copy(alpha = (s.opacity * alphaScale).coerceIn(0f, 1f)),
                start = Offset(x * u, y * u),
                end = Offset((x + wind * 2f) * u, endY * u),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
        }
    }

    // 底部撞击：雨丝/冰雹落到地面后产生水冠、重力反弹小水滴、水洼涟漪与底部湿痕
    drawGroundImpact(cfg, t, u, logicalW, logicalH, ground, isHail)

    if (isHail) {
        drawHail(cfg, t, u, logicalW, logicalH, ground)
    }
}

// ---------------------------------------------------------------------------
// 夜空：星点 + 月亮（跟踪夜晚时间弧线 / 月相 / 天气可见度）
// ---------------------------------------------------------------------------

private data class StarSeed(val x: Float, val y: Float, val size: Float, val phase: Float, val speed: Float)

private val STAR_SEEDS: List<StarSeed> by lazy {
    val rnd = Random(8053)
    List(90) {
        StarSeed(
            x = rnd.nextFloat(),
            y = rnd.nextFloat() * 0.58f,
            size = rnd.nextFloat() * 0.7f + 0.35f,
            phase = rnd.nextFloat() * (PI.toFloat() * 2f),
            speed = rnd.nextFloat() * 1.6f + 0.9f,
        )
    }
}

private fun DrawScope.drawNightSky(theme: WeatherTheme, t: Float, u: Float, w: Float, h: Float) {
    val hour = ((theme.hour % 24f) + 24f) % 24f
    // 夜晚系数：18:00 入夜 → 0:00 最深 → 6:00 天亮
    val night = when {
        hour >= 18f -> ((hour - 18f) / 6f).coerceIn(0f, 1f)
        hour < 6f -> ((6f - hour) / 6f).coerceIn(0f, 1f)
        else -> 0f
    }
    if (night <= 0.02f) return

    // 各天气对月亮的可见度：晴/冰冻最清晰，云/雨/雪逐渐被云层遮淡，雾/沙尘几乎看不见
    val kind = theme.kind
    // 云量遮挡：云层越厚，月亮与星星被遮得越暗（与上方视差云层同步）
    val cc = theme.config.cloudCover.coerceIn(0f, 1f)
    val occlude = (1f - cc * 0.68f).coerceIn(0f, 1f)
    val visibility = when (kind) {
        WeatherKind.SUNNY -> 1f
        WeatherKind.ICY -> 0.95f
        WeatherKind.CLOUDY -> 0.58f
        WeatherKind.OVERCAST -> 0.38f
        WeatherKind.DRIZZLE -> 0.40f
        WeatherKind.RAINY -> 0.24f
        WeatherKind.MODERATE_RAIN -> 0.20f
        WeatherKind.HEAVY_RAIN -> 0.16f
        WeatherKind.STORM -> 0.12f
        WeatherKind.THUNDERSTORM -> 0.14f
        WeatherKind.LIGHT_SNOW -> 0.42f
        WeatherKind.SNOWY -> 0.34f
        WeatherKind.HEAVY_SNOW -> 0.26f
        WeatherKind.FOGGY -> 0.16f
        WeatherKind.HAIL -> 0.18f
        WeatherKind.SANDSTORM -> 0.06f
    } * night * occlude

    // 星点（晴天/冰冻多，阴雨雪少；随夜深逐渐显现并柔和闪烁）
    val starAmount = when (kind) {
        WeatherKind.SUNNY -> 1f
        WeatherKind.ICY -> 1f
        WeatherKind.CLOUDY -> 0.32f
        WeatherKind.OVERCAST -> 0.16f
        WeatherKind.DRIZZLE -> 0.18f
        WeatherKind.RAINY -> 0.10f
        WeatherKind.MODERATE_RAIN -> 0.07f
        WeatherKind.HEAVY_RAIN -> 0.04f
        WeatherKind.STORM -> 0.02f
        WeatherKind.THUNDERSTORM -> 0.03f
        WeatherKind.LIGHT_SNOW -> 0.24f
        WeatherKind.SNOWY -> 0.22f
        WeatherKind.HEAVY_SNOW -> 0.14f
        WeatherKind.FOGGY -> 0.06f
        WeatherKind.HAIL -> 0.08f
        WeatherKind.SANDSTORM -> 0f
    }
    val starCount = (STAR_SEEDS.size * starAmount * night * occlude).toInt().coerceIn(0, STAR_SEEDS.size)
    for (i in 0 until starCount) {
        val s = STAR_SEEDS[i]
        val twinkle = 0.5f + 0.5f * abs(sin(t * s.speed + s.phase))
        val starAlpha = (twinkle * 0.6f * night * occlude).coerceIn(0f, 0.55f)
        // 多数星星偏冷白，少量带暖黄，避免清一色发光点
        val starColor = if ((i % 7) == 0) Color(255, 246, 224) else Color(228, 236, 255)
        drawCircle(
            color = starColor.copy(alpha = starAlpha),
            radius = s.size * u * (0.7f + 0.3f * twinkle),
            center = Offset(s.x * w, s.y * h),
        )
    }

    if (visibility <= 0.01f) return

    // 月亮轨迹：18:00 从左侧升起，0:00 位于高空，6:00 从右侧落下；
    // 轨迹偏右上避开左上角天气卡片与常用图标区域，保证夜晚月亮始终可见
    val np = if (hour >= 18f) (hour - 18f) / 12f else (hour + 6f) / 12f
    val mx = w * (0.32f + np * 0.52f)
    val arc = sin(np.coerceIn(0f, 1f) * PI.toFloat())
    val my = h * (0.30f - 0.19f * arc)
    val moonRadius = max(18f * u, min(w, h) * 0.055f)
    val center = Offset(mx, my)
    val alpha = visibility.coerceIn(0f, 1f)

    // 月晕：大范围柔光，边缘自然衰减，不画硬轮廓
    val haloR = moonRadius * 4.6f
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(220, 230, 250).copy(alpha = 0.26f * alpha),
            0.25f to Color(205, 218, 245).copy(alpha = 0.12f * alpha),
            0.6f to Color(185, 205, 240).copy(alpha = 0.04f * alpha),
            1f to Color(185, 205, 240).copy(alpha = 0f),
            center = center,
            radius = haloR,
        ),
        radius = haloR,
        center = center,
        blendMode = BlendMode.Screen,
    )

    // 月相：按当前日期做 29.53 天朔望周期近似（0=朔，0.5=望）
    val epochDay = java.time.LocalDate.now().toEpochDay().toFloat()
    val phase = (((epochDay - 6f) % 29.53f + 29.53f) % 29.53f) / 29.53f
    val distFactor = (1f - abs(phase * 2f - 1f)).coerceIn(0f, 1f)
    val shadowDx = (if (phase < 0.5f) -1f else 1f) * moonRadius * 2f * distFactor

    val disc = Path().apply {
        addOval(Rect(center.x - moonRadius, center.y - moonRadius, center.x + moonRadius, center.y + moonRadius))
    }
    val litPath = if (distFactor < 0.98f) {
        val shadow = Path().apply {
            val cx = center.x + shadowDx
            addOval(Rect(cx - moonRadius * 1.02f, center.y - moonRadius * 1.02f, cx + moonRadius * 1.02f, center.y + moonRadius * 1.02f))
        }
        Path().apply { op(disc, shadow, androidx.compose.ui.graphics.PathOperation.Difference) }
    } else disc

    // 月盘：暖象牙白，中心略亮、边缘柔和压暗（固定色，不随主题强调色变化）
    drawPath(
        path = litPath,
        brush = Brush.radialGradient(
            0f to Color(252, 250, 240).copy(alpha = 0.92f * alpha),
            0.55f to Color(238, 237, 226).copy(alpha = 0.86f * alpha),
            1f to Color(208, 214, 228).copy(alpha = 0.70f * alpha),
            center = Offset(center.x - moonRadius * 0.24f, center.y - moonRadius * 0.26f),
            radius = moonRadius * 1.55f,
        ),
    )

    // 月面暗斑/环形山：低对比、小尺寸，仅做质感层次
    val craters = listOf(
        Triple(-0.32f, -0.18f, 0.18f),
        Triple(0.22f, 0.12f, 0.14f),
        Triple(-0.05f, 0.36f, 0.11f),
        Triple(0.34f, -0.30f, 0.09f),
        Triple(-0.42f, 0.24f, 0.08f),
    )
    for ((cx, cy, cr) in craters) {
        drawCircle(
            color = Color(158, 166, 182).copy(alpha = 0.13f * alpha),
            radius = moonRadius * cr,
            center = Offset(center.x + moonRadius * cx, center.y + moonRadius * cy),
        )
    }
}

// ---------------------------------------------------------------------------
// 地面撞击溅射：雨滴/冰雹落到底部地面 → 水冠 + 重力反弹小水滴 + 水洼涟漪/湿痕
// ---------------------------------------------------------------------------

private data class GroundSplashSeed(
    val x: Float,       // 撞击点横向 0..1
    val phase: Float,   // 相位偏移（秒）
    val size: Float,    // 撞击基准半径（逻辑 px）
    val dir: Float,     // 初速度方向 ±1
    val vx: Float,      // 水平初速度（逻辑 px/s）
    val vy: Float,      // 竖直初速度（逻辑 px/s，向上为正）
    val ripple: Float,  // 周期扰动
)

private val GROUND_SPLASH_SEEDS: List<GroundSplashSeed> by lazy {
    val rnd = Random(5512)
    List(40) {
        GroundSplashSeed(
            x = rnd.nextFloat(),
            phase = rnd.nextFloat() * 3f,
            size = 1.0f + rnd.nextFloat() * 1.6f,
            dir = if (rnd.nextBoolean()) 1f else -1f,
            vx = 12f + rnd.nextFloat() * 18f,
            vy = 24f + rnd.nextFloat() * 24f,
            ripple = rnd.nextFloat(),
        )
    }
}

private fun DrawScope.drawGroundImpact(
    cfg: WeatherSimConfig,
    t: Float,
    u: Float,
    logicalW: Float,
    logicalH: Float,
    ground: Float,
    isHail: Boolean,
) {
    val intensity = cfg.intensity.coerceIn(0.15f, 1f)
    val count = (if (isHail) 16 else 18 + 20 * intensity).toInt()
        .coerceIn(10, GROUND_SPLASH_SEEDS.size)
    val splashDur = if (isHail) 0.50f else 0.42f
    val gravity = 140f
    val gy = ground * u

    // 底部水洼：湿痕渐变层
    val bandH = logicalH * 0.10f
    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(150, 185, 225).copy(alpha = 0.05f),
            1f to Color(150, 185, 225).copy(alpha = if (isHail) 0.14f else 0.10f),
            startY = (ground - bandH) * u,
            endY = logicalH * u,
        ),
        topLeft = Offset(0f, (ground - bandH) * u),
        size = Size(logicalW * u, bandH * u),
    )

    for (i in 0 until count) {
        val s = GROUND_SPLASH_SEEDS[i]
        val hitX = s.x * logicalW
        val period = 1.4f + s.ripple * 1.3f
        val local = ((t + s.phase) % period + period) % period

        if (local < splashDur) {
            // 撞击溅散：水冠 + 重力反弹水滴
            val age = local
            val fade = (1f - age / splashDur).coerceIn(0f, 1f)
            val crownW = s.size * (if (isHail) 3.8f else 3.2f)
            val crownPath = Path().apply {
                moveTo((hitX - crownW) * u, gy)
                quadraticTo(
                    hitX * u,
                    (ground - s.size * 1.5f) * u,
                    (hitX + crownW) * u,
                    gy,
                )
            }
            drawPath(
                crownPath,
                color = Color(220, 236, 255).copy(alpha = 0.50f * fade),
                style = Stroke(width = max(0.8f * u, s.size * 0.20f)),
            )
            // 反弹小水滴（左右交替）
            val drops = 6
            for (j in 0 until drops) {
                val jDir = if (j % 2 == 0) -1f else 1f
                val ratio = j.toFloat() / drops
                val vx = s.dir * jDir * s.vx * (0.45f + ratio * 0.95f)
                val vy = s.vy * (0.75f + 0.25f * ((j * 7) % 5) / 4f)
                val px = (hitX + vx * age) * u
                var py = (ground - vy * age + 0.5f * gravity * age * age) * u
                if (py > gy) py = gy
                val rad = (s.size * (0.62f - 0.20f * ratio)).coerceAtLeast(0.3f) * u
                drawCircle(
                    color = Color(225, 240, 255).copy(alpha = 0.60f * fade),
                    radius = rad,
                    center = Offset(px, py),
                )
            }
            // 撞击点水膜亮点
            drawCircle(
                color = Color(235, 247, 255).copy(alpha = 0.35f * fade),
                radius = s.size * u * 0.55f,
                center = Offset(hitX * u, gy - 0.5f * u),
            )
        } else {
            // 落地后的扩散涟漪（椭圆）
            val rp = (local - splashDur) / (period - splashDur)
            val ringR = s.size * (2.6f + rp * (if (isHail) 10f else 8f))
            drawOval(
                color = Color(210, 230, 255).copy(alpha = (1f - rp) * 0.16f),
                topLeft = Offset((hitX - ringR) * u, gy - ringR * 0.32f),
                size = Size(ringR * 2f * u, ringR * 0.64f * u),
                style = Stroke(width = 0.8f * u),
            )
        }
    }
}

private fun DrawScope.drawLightning(cfg: WeatherSimConfig, t: Float, u: Float, logicalW: Float, logicalH: Float) {
    val cycleLen = 5.5f
    val cycleIndex = floor(t / cycleLen).toInt()
    val local = t - cycleIndex * cycleLen
    if (local > 0.8f) return
    val rnd = Random(cycleIndex * 7919 + 17)
    val flashBase = 0.65f + rnd.nextFloat() * 0.35f
    // 两次快速闪烁（对齐开源项目 lightning 的强烈闪烁感）
    val flash = when {
        local < 0.14f -> flashBase * (1f - local / 0.14f)
        local in 0.22f..0.38f -> flashBase * 0.75f * (1f - (local - 0.22f) / 0.16f)
        else -> 0f
    }
    if (flash > 0.01f) {
        drawRect(color = Color.White.copy(alpha = flash.coerceIn(0f, 0.9f)), size = size)
    }
    if (local > 0.6f) return
    val drawAlpha = (1f - local / 0.6f).coerceIn(0f, 1f)
    if (rnd.nextFloat() > 0.7f) return // 偶尔暗帧，模拟闪烁

    // 主闪电 + 最多 3 条分支（对齐 Lightning.createBolt）
    val mainPath = Path()
    val branchPaths = mutableListOf<Path>()
    var cx = logicalW * (0.15f + rnd.nextFloat() * 0.7f)
    var cy = 0f
    mainPath.moveTo(cx * u, 0f)
    val maxOffset = 100f * (logicalW / 390f).coerceIn(0.6f, 2.2f)
    var branches = 0
    while (cy < logicalH) {
        val stepY = rnd.nextFloat() * 40f + 20f
        cy += stepY
        cx += (rnd.nextFloat() - 0.5f) * maxOffset
        mainPath.lineTo(cx * u, cy * u)
        if (branches < 3 && rnd.nextFloat() < 0.30f && logicalH - cy > 140f) {
            val bp = Path()
            var bx = cx
            var by = cy
            bp.moveTo(bx * u, by * u)
            val branchEnd = min(logicalH, cy + rnd.nextFloat() * 220f + 90f)
            while (by < branchEnd) {
                by += rnd.nextFloat() * 35f + 15f
                bx += (rnd.nextFloat() - 0.5f) * maxOffset * 0.6f
                bp.lineTo(bx * u, min(by, branchEnd) * u)
            }
            branchPaths.add(bp)
            branches++
        }
    }

    val glowColor = Color(180, 210, 255).copy(alpha = drawAlpha * 0.38f)
    val coreColor = Color(235, 248, 255).copy(alpha = drawAlpha)
    drawPath(mainPath, glowColor, style = Stroke(width = 10f * u, cap = StrokeCap.Round))
    for (p in branchPaths) drawPath(p, glowColor, style = Stroke(width = 5f * u, cap = StrokeCap.Round))
    drawPath(mainPath, coreColor, style = Stroke(width = 2.6f * u, cap = StrokeCap.Round))
    for (p in branchPaths) drawPath(p, coreColor, style = Stroke(width = 1.1f * u, cap = StrokeCap.Round))
}

private fun DrawScope.drawHail(
    cfg: WeatherSimConfig,
    t: Float,
    u: Float,
    logicalW: Float,
    logicalH: Float,
    ground: Float,
) {
    val count = cfg.hailCount.coerceIn(0, 150)
    // 地面积冰（GroundIce：随冰雹积累，缓慢融化）
    if (count > 0) {
        val iceCount = min(120, count * 2)
        val rnd = Random(4466)
        for (i in 0 until iceCount) {
            val x = rnd.nextFloat() * logicalW
            val size = rnd.nextFloat() * 5f + 3f
            val life = 0.55f + 0.45f * abs(sin(t * 0.12f + i * 0.7f))
            drawOval(
                color = Color(225, 242, 255).copy(alpha = (life * 0.65f).coerceIn(0f, 0.65f)),
                topLeft = Offset((x - size) * u, ground * u - size * 0.4f * u),
                size = Size(size * 2f * u, size * 0.9f * u),
            )
        }
    }
    // 冰雹颗粒（预渲染纹理的矢量近似：渐变冰球 + 高光）
    for (i in 0 until count) {
        val s = HAIL_SEEDS[i]
        val span = logicalH + 300f
        val y = ((s.y * span + t * s.speed * cfg.speed * 60f * 1.1f) % span) - 40f
        val x = (((s.x * (logicalW + 200f) + t * cfg.wind * 18f) % (logicalW + 200f)) + (logicalW + 200f)) % (logicalW + 200f) - 100f
        val radius = s.size * u
        val center = Offset(x * u, y * u)
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color(240, 248, 255).copy(alpha = 0.85f),
                0.45f to Color(200, 220, 245).copy(alpha = 0.65f),
                1f to Color(160, 190, 220).copy(alpha = 0.35f),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.5f),
            radius = radius * 0.28f,
            center = Offset(center.x - radius * 0.28f, center.y - radius * 0.3f),
        )
        // 触地弹跳碎屑
        if (y > ground - 14f && y < ground + 8f) {
            val k = 1f - abs(y - (ground - 3f)) / 11f
            val alpha = (k.coerceIn(0f, 1f) * 0.45f)
            drawCircle(Color(210, 230, 255).copy(alpha = alpha), radius * 0.35f, Offset(center.x + radius * 0.9f, center.y - radius * 0.7f))
            drawCircle(Color(210, 230, 255).copy(alpha = alpha * 0.8f), radius * 0.28f, Offset(center.x - radius * 0.8f, center.y - radius * 1.1f))
        }
    }
}

// ---------------------------------------------------------------------------
// 雪天：飘雪 + 积雪（温度决定融化速度 / 冰蓝色）
// ---------------------------------------------------------------------------

private fun DrawScope.drawSnowScene(cfg: WeatherSimConfig, t: Float, u: Float, logicalW: Float, logicalH: Float) {
    val count = min(cfg.particleCount, if (cfg.particleCount > 0) 340 else 0).coerceAtLeast(0)
    val ground = logicalH - 4f
    val temp = cfg.temperature

    // 飘雪
    for (i in 0 until min(count, SNOW_SEEDS.size)) {
        val s = SNOW_SEEDS[i]
        val span = logicalH + 30f
        val fall = (s.y * logicalH + t * s.speed * cfg.speed * 60f * 1.1f) % span
        val y = fall - 12f
        val x = (((s.x * logicalW + sin(s.offset + t * 2.6f) * 14f + t * cfg.wind * 12f) % logicalW) + logicalW) % logicalW
        drawCircle(
            color = Color.White.copy(alpha = s.opacity),
            radius = s.radius * u,
            center = Offset(x * u, y * u),
        )
    }

    // 积雪（SnowPile）：高温加速融化，≤ -5℃ 变冰蓝并出现更厚覆盖
    val freeze = if (temp > 0f) (1f - temp / 12f).coerceIn(0.12f, 1f) else 1f
    val pileTotal = 260
    val pileVisible = (pileTotal * freeze).toInt()
    val deepFreeze = temp <= -5f
    val pileColor = if (deepFreeze) Color(200, 235, 255) else Color.White
    val rnd = Random(2255)
    for (i in 0 until pileTotal) {
        val x = rnd.nextFloat() * logicalW
        val size = rnd.nextFloat() * 4f + 3f
        // 积雪随时间轻微起伏，模拟融化/冻结
        val wobble = 0.85f + 0.15f * sin(t * 0.5f + i * 0.3f)
        if (i < pileVisible) {
            val alpha = if (deepFreeze) 0.9f else 0.9f * freeze + 0.1f
            drawOval(
                color = pileColor.copy(alpha = alpha.coerceIn(0f, 0.95f)),
                topLeft = Offset((x - size) * u, (ground - size * 0.5f) * u),
                size = Size(size * 2f * u, size * wobble * 1.6f * u),
            )
        }
    }
    if (deepFreeze && pileVisible > 150) {
        val coverage = ((pileVisible - 150) / 110f).coerceIn(0f, 1f)
        drawRect(
            color = Color.White.copy(alpha = 0.15f + coverage * 0.45f),
            topLeft = Offset(0f, (logicalH - 6f - coverage * 24f) * u),
            size = Size(size.width, (6f + coverage * 24f) * u),
        )
    }
}

// ---------------------------------------------------------------------------
// 雾天：基础雾 + 雾团 + FogOverlay 纹理层
// ---------------------------------------------------------------------------

private fun DrawScope.drawFoggy(
    cfg: WeatherSimConfig,
    t: Float,
    u: Float,
    w: Float,
    h: Float,
    logicalW: Float,
    logicalH: Float,
    assets: WeatherSceneAssets,
) {
    val density = cfg.fogDensity.coerceIn(0f, 1f)
    if (density > 0.05f) {
        drawRect(color = Color(180, 195, 210).copy(alpha = density * 0.5f), size = size)
    }
    val minDim = min(logicalW, logicalH)
    for (i in PUFF_SEEDS.indices) {
        val p = PUFF_SEEDS[i]
        val baseRadius = min(minDim * (0.2f + p.z * 0.5f), 400f)
        val span = logicalW + 400f + baseRadius * 2f
        val x = (((p.x * logicalW + t * (0.2f + p.z * 0.5f) * p.drift * 60f * 0.2f + t * cfg.wind * 180f) % span) + span) % span - 200f - baseRadius
        val y = (p.y * (logicalH + 200f) - 100f) + sin(t * 0.8f + p.phase) * 15f
        val alpha = p.opacity * (0.6f + density * 0.8f)
        if (alpha <= 0.01f) continue
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color(225, 235, 240).copy(alpha = alpha),
                0.4f to Color(215, 225, 235).copy(alpha = alpha * 0.8f),
                0.7f to Color(205, 220, 235).copy(alpha = alpha * 0.3f),
                1f to Color(205, 220, 235).copy(alpha = 0f),
                center = Offset(x * u, y * u),
                radius = baseRadius * u,
            ),
            radius = baseRadius * u,
            center = Offset(x * u, y * u),
        )
    }
    @Suppress("UNUSED_VARIABLE") val unused = assets
}

private fun DrawScope.drawFogTextures(
    cfg: WeatherSimConfig,
    t: Float,
    u: Float,
    w: Float,
    h: Float,
    assets: WeatherSceneAssets,
) {
    val density = cfg.fogDensity.coerceIn(0f, 1f)
    // fog-tint：径向渐变洗底
    val tintAlpha = (0.55f + density * 0.4f).coerceIn(0f, 1f)
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(220, 225, 230).copy(alpha = 0.95f),
                Color(200, 208, 216).copy(alpha = 0.7f),
                Color(180, 190, 200).copy(alpha = 0.5f),
            ),
            center = Offset(w * 0.5f, h * 0.6f),
            radius = max(w, h) * 0.75f,
        ),
        size = size,
        alpha = tintAlpha,
    )
    // fog-depth：底部更浓
    val depthAlpha = (0.3f + density * 0.5f).coerceIn(0f, 1f)
    drawRect(
        brush = Brush.verticalGradient(
            0f to Color.Transparent,
            0.15f to Color(215, 222, 228).copy(alpha = 0.2f),
            0.7f to Color(225, 230, 235).copy(alpha = 0.5f),
            1f to Color(230, 235, 240).copy(alpha = 0.9f),
            startY = 0f,
            endY = h,
        ),
        size = size,
        alpha = depthAlpha,
    )

    // smoke_1.jpg：静态纹理底
    drawCover(assets.smoke1, w, h, alpha = (0.06f + density * 0.1f).coerceIn(0f, 0.3f))
    // smoke_2.png：缓慢漂浮的两层
    val driftX1 = sin(t * (2f * PI.toFloat() / 60f)) * 36f * u
    val driftY1 = cos(t * (2f * PI.toFloat() / 60f)) * 10f * u
    drawCover(assets.smoke2, w, h, alpha = (0.04f + density * 0.08f).coerceIn(0f, 0.3f), dx = driftX1, dy = driftY1)
    val driftX2 = -sin(t * (2f * PI.toFloat() / 90f)) * 28f * u
    val driftY2 = -cos(t * (2f * PI.toFloat() / 90f)) * 8f * u
    drawCover(assets.smoke2, w, h, alpha = (0.03f + density * 0.07f).coerceIn(0f, 0.3f), dx = driftX2, dy = driftY2)
}

/** 等价 CSS background-size: cover + overscan，用于烟雾纹理铺满全屏并漂移。 */
private fun DrawScope.drawCover(image: ImageBitmap, w: Float, h: Float, alpha: Float, dx: Float = 0f, dy: Float = 0f) {
    if (alpha <= 0.003f) return
    val overscan = 140f * density
    val targetW = w + overscan * 2f
    val targetH = h + overscan * 2f
    val iw = image.width.toFloat().coerceAtLeast(1f)
    val ih = image.height.toFloat().coerceAtLeast(1f)
    val scale = max(targetW / iw, targetH / ih)
    val dw = (iw * scale).roundToInt().coerceAtLeast(1)
    val dh = (ih * scale).roundToInt().coerceAtLeast(1)
    val left = ((targetW - dw) / 2f - overscan + dx).roundToInt()
    val top = ((targetH - dh) / 2f - overscan + dy).roundToInt()
    drawImage(
        image = image,
        dstOffset = IntOffset(left, top),
        dstSize = IntSize(dw, dh),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
    )
}

// ---------------------------------------------------------------------------
// 沙尘暴：沙粒 + 旋转碎屑 + 地面扬沙 + 上下沙尘带
// ---------------------------------------------------------------------------

private fun DrawScope.drawSandstorm(
    cfg: WeatherSimConfig,
    t: Float,
    u: Float,
    w: Float,
    h: Float,
    logicalW: Float,
    logicalH: Float,
) {
    val density = cfg.sandDensity.coerceIn(0f, 1f)
    // 沙尘色调覆盖
    val tintAlpha = density * 0.25f
    if (tintAlpha > 0.01f) {
        drawRect(color = Color(180, 140, 70).copy(alpha = tintAlpha), size = size)
    }

    val dir = if (cfg.wind >= 0f) 1f else -1f
    val absWind = abs(cfg.wind)
    val grainCount = min(350, (cfg.particleCount * 1.5f).toInt()).coerceAtLeast(0)
    val toneColors = listOf(Color(180, 155, 100), Color(160, 135, 85), Color(195, 170, 120))
    val grainPath = Path()
    for (i in 0 until min(grainCount, SAND_SEEDS.size)) {
        val s = SAND_SEEDS[i]
        val span = logicalW + 300f
        val x = (((s.x * span + t * (s.speed + absWind * 2f) * 60f * dir) % span) + span) % span - 150f
        val y = s.y * logicalH + sin(t * 2.4f + s.phase) * s.amp * 4f
        val color = toneColors[s.color].copy(alpha = s.opacity)
        val sz = s.size
        val verts = GRAIN_SHAPES[s.shape]
        grainPath.reset()
        for (v in 0 until verts.size / 2) {
            val vx = x * u + verts[v * 2] * sz * u
            val vy = y * u + verts[v * 2 + 1] * sz * u
            if (v == 0) grainPath.moveTo(vx, vy) else grainPath.lineTo(vx, vy)
        }
        grainPath.close()
        drawPath(grainPath, color)
    }

    // 飞散碎屑（树枝/叶子/石块/碎片/土块）
    val debrisCount = min(25, (cfg.particleCount * 0.12f).toInt()).coerceAtLeast(0)
    for (i in 0 until min(debrisCount, DEBRIS_SEEDS.size)) {
        val d = DEBRIS_SEEDS[i]
        val span = logicalW + 500f
        val x = (((d.x * span + t * (d.speed + absWind * 1.5f) * 60f * dir) % span) + span) % span - 250f
        val y = d.y * logicalH + sin(t * 1.6f + d.phase) * d.amp * 4f
        val sz = d.size
        val color = when (d.type) {
            0 -> Color(100, 75, 40)
            1 -> Color(130, 110, 60)
            2 -> Color(120, 100, 75)
            3 -> Color(170, 160, 140).copy(alpha = 0.6f)
            else -> Color(140, 115, 75)
        }.copy(alpha = d.opacity)
        withTransform({
            translate(x * u, y * u)
            rotate((t * d.rotSpeed * 60f) % 360f, pivot = Offset.Zero)
        }) {
            when (d.type) {
                0 -> {
                    drawLine(color, Offset(-sz * 1.5f * u, 0f), Offset(sz * 1.5f * u, 0f), strokeWidth = 1.2f * u)
                    drawLine(color, Offset(sz * 0.3f * u, 0f), Offset(sz * 0.8f * u, -sz * 0.5f * u), strokeWidth = 1.2f * u)
                }
                1 -> drawOval(color, Offset(-sz * 0.5f * u, -sz * 0.7f * u), Size(sz * u, sz * 1.4f * u))
                2 -> {
                    val p = Path().apply {
                        moveTo(-sz * 0.3f * u, -sz * 0.4f * u)
                        lineTo(sz * 0.4f * u, -sz * 0.3f * u)
                        lineTo(sz * 0.5f * u, sz * 0.2f * u)
                        lineTo(sz * 0.1f * u, sz * 0.4f * u)
                        lineTo(-sz * 0.4f * u, sz * 0.3f * u)
                        close()
                    }
                    drawPath(p, color)
                }
                3 -> drawRect(color, Offset(-sz * 0.6f * u, -sz * 0.35f * u), Size(sz * 1.1f * u, sz * 0.7f * u))
                else -> {
                    drawCircle(color, sz * 0.3f * u, Offset.Zero)
                    drawCircle(color, sz * 0.2f * u, Offset(sz * 0.25f * u, sz * 0.15f * u))
                    drawCircle(color, sz * 0.18f * u, Offset(-sz * 0.2f * u, -sz * 0.1f * u))
                }
            }
        }
    }

    // 地面滚动扬沙
    val groundSandColor = Color(160, 130, 80)
    for (i in 0 until 18) {
        val phase = ((i * 0.11f + t * 0.03f) % 1f)
        val x = (((i * 0.37f * logicalW + t * (3f + absWind * 2f) * 60f * dir) % logicalW) + logicalW) % logicalW
        val radius = (4f + i % 4 * 2f) * u
        val y = (logicalH - 4f - 6f - (i % 3) * 5f) * u
        drawOval(
            color = groundSandColor.copy(alpha = 0.12f * (1f - phase)),
            topLeft = Offset(x * u - radius, y),
            size = Size(radius * 2f, radius * 0.6f),
        )
    }

    // 顶部/底部沙尘带（sandDensity ≥ 0.3 时出现）
    if (density >= 0.3f) {
        val bandStrength = (density - 0.3f) / 0.7f
        val bandAlpha = 0.12f + bandStrength * 0.35f
        val bandH = (80f + bandStrength * 120f) * u
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color(120, 90, 40).copy(alpha = bandAlpha),
                0.2f to Color(130, 100, 48).copy(alpha = bandAlpha * 0.7f),
                0.5f to Color(140, 110, 55).copy(alpha = bandAlpha * 0.3f),
                0.8f to Color(145, 115, 60).copy(alpha = bandAlpha * 0.08f),
                1f to Color(145, 115, 60).copy(alpha = 0f),
                startY = 0f,
                endY = bandH,
            ),
            topLeft = Offset.Zero,
            size = Size(w, bandH),
        )
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color(155, 120, 55).copy(alpha = 0f),
                0.2f to Color(155, 120, 55).copy(alpha = bandAlpha * 0.08f),
                0.5f to Color(150, 115, 50).copy(alpha = bandAlpha * 0.3f),
                0.8f to Color(145, 108, 42).copy(alpha = bandAlpha * 0.7f),
                1f to Color(140, 100, 35).copy(alpha = bandAlpha),
                startY = h - bandH,
                endY = h,
            ),
            topLeft = Offset(0f, h - bandH),
            size = Size(w, bandH),
        )
    }
}
