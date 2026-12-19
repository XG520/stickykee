package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.app.Activity
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
import cn.stickykee.nativeapp.ui.weather.WeatherSceneAssets
import cn.stickykee.nativeapp.ui.weather.WeatherThemeRuntime
import cn.stickykee.nativeapp.ui.weather.WeatherThemeTransitionState
import cn.stickykee.nativeapp.ui.weather.drawWeatherThemeTransition
import cn.stickykee.nativeapp.ui.weather.rememberWeatherSceneAssets
import cn.stickykee.nativeapp.ui.weather.rememberWeatherThemeTransition
import kotlin.math.PI
import kotlin.math.sin

/**
 * 全 app 统一背景（要求②：全局背景色 / 背景图，主题切换即时生效）。
 *
 * 三层叠加，顺序固定：
 *  1. 底色 —— 主题配色渐变（washTop → washBottom），永远是兜底；
 *  2. 壁纸 —— WallpaperView：none 无、preset 程序化绘制（无网络/无 IO、切换零延迟）、
 *     image 用资源缓存预解码的位图铺满；color 指定时用纯色覆盖；
 *  3. 遮罩 —— overlay 保证内容文字在任何壁纸上都可读（小米主题同款「壁纸压暗」口径）。
 *
 * 约定：外壳在外层 Box 上铺一次 [appBackground]，各页 Scaffold 的 containerColor
 * 必须为透明（Color.Transparent），否则背景会被页面底色盖掉。
 *
 * 本函数是 @Composable 且读取 [ThemeRuntime.view]（snapshot state）：
 * 主题切换后读取即订阅 → 整 app 背景立即重组刷新，无需重启、调用点不用改。
 */
/**
 * 状态栏 / 导航栏图标明暗跟随主题背景亮度。
 *
 * 背景现在可能是深色动态壁纸（星河、霓虹、极光），也可能是浅色背景（樱花、水墨），
 * 只按「亮/暗模式」判断会出现「深色壁纸 + 深色图标」这种读不清的组合，
 * 因此这里直接用当前调色板底色 [Palette.bgBase] 的亮度决定图标明暗。
 * 主题切换后 SideEffect 立刻生效，不需要重建 Activity。
 */
@Composable
fun SystemBarsForCurrentTheme(palette: Palette) {
    val view = LocalView.current
    val lightBackground = palette.bgBase.luminance() > 0.5f
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBackground
            isAppearanceLightNavigationBars = lightBackground
        }
    }
}

@Composable
fun Modifier.appBackground(palette: Palette): Modifier {
    val wallpaper = ThemeRuntime.view.resources.wallpaper
    val bitmap = ThemeRuntime.wallpaperBitmap
    val bgfx = ThemeRuntime.view.bgfx
    // 天气动态背景（默认关闭）：启用时替换壁纸层，读取运行时主题并做 450ms 平滑切换。
    val weatherEnabled = WeatherThemeRuntime.enabled
    val weatherTheme = if (weatherEnabled) WeatherThemeRuntime.theme else null
    val weatherTransition = if (weatherTheme != null) rememberWeatherThemeTransition(weatherTheme) else null
    // 仅在启用天气背景时才解码开源云层/烟雾纹理，关闭时不占用额外内存
    val weatherAssets = if (weatherTheme != null) rememberWeatherSceneAssets() else null
    // 可读性蒙层随当前天气场景亮度自适应：晴天/多云/雪地等亮天空压得更深（白字、浅色图标依然清晰），
    // 雨夜/深夜等本身够暗的场景只做轻压暗，保留天气氛围。天气主题启用时界面固定为深色玻璃配色。
    val weatherScrim = if (weatherTheme != null) {
        val topLum = androidx.compose.ui.graphics.Color(weatherTheme.skyTop).luminance()
        val bottomLum = androidx.compose.ui.graphics.Color(weatherTheme.skyBottom).luminance()
        val skyLum = (topLum * 0.4f + bottomLum * 0.6f).coerceIn(0f, 1f)
        Color.Black.copy(alpha = (0.16f + 0.34f * skyLum).coerceIn(0.16f, 0.48f))
    } else if (palette.textHi.luminance() < 0.5f) {
        palette.flatBackground.copy(alpha = 0.62f)
    } else {
        Color.Black.copy(alpha = 0.18f)
    }
    // 动态壁纸时钟：只在「主题选了动态图案 + 主题动效未被关掉」时运转。
    // 时钟写进 MutableState 后仅由绘制阶段读取（drawBehind 内），因此每秒 60 帧
    // 只重绘背景这一层，不触发任何 Composable 重组 —— 滚动列表时不会重复测量布局。
    val animateWallpaper = !weatherEnabled &&
        wallpaper.active &&
        wallpaper.mode == WallpaperSpec.MODE_PRESET &&
        wallpaper.preset in WallpaperSpec.ANIMATED_PRESETS &&
        ThemeRuntime.view.motion.scale > 0.0
    val animateWeather = weatherEnabled && ThemeRuntime.view.motion.scale > 0.0
    // 主题动效缩放是时长系数：>1 表示更慢、<1 表示更快。背景相位按系数反推推进速度，
    // 与 Compose 补间时长口径保持一致，避免同一主题下转场变慢、壁纸反而变快。
    val clock = remember { mutableFloatStateOf(0f) }
    val motionScale = ThemeRuntime.view.motion.scale.toFloat().coerceIn(0.2f, 2f)
    val backgroundClock = {
        val speedScale = motionScale.coerceAtLeast(0.2f)
        val t = clock.floatValue / speedScale
        if (t.isFinite()) t.coerceAtLeast(0f) else 0f
    }
    // 动态 preset 的素材底图（assets 内置）；缺图/解码失败时绘制层回退纯程序绘制
    val context = LocalContext.current
    val assetBitmap = remember(wallpaper.preset, context) {
        if (wallpaper.mode == WallpaperSpec.MODE_PRESET &&
            wallpaper.preset in WallpaperSpec.ANIMATED_PRESETS
        ) WallpaperAssets.get(context, wallpaper.preset) else null
    }
    LaunchedEffect(animateWallpaper, animateWeather) {
        if (!animateWallpaper && !animateWeather) return@LaunchedEffect
        val start = withFrameNanos { it }
        var lastTick = 0L
        while (true) {
            withFrameNanos { now ->
                // 节流到约 60fps：高刷屏 120Hz 下也不做双倍绘制
                if (now - lastTick >= 16_000_000L) {
                    lastTick = now
                    val elapsed = (now - start) / 1_000_000_000f
                    clock.floatValue = if (elapsed.isFinite()) elapsed.coerceAtLeast(0f) else 0f
                }
            }
        }
    }
    return this
        .fillMaxSize()
        .background(
            Brush.linearGradient(
                colors = listOf(palette.washTop, palette.washBottom),
                start = Offset.Zero,
                end = Offset.Infinite,
            )
        )
        .then(
            when {
                weatherTransition != null && weatherAssets != null -> Modifier.weatherLayer(weatherTransition, weatherAssets, weatherScrim) {
                    if (animateWeather) backgroundClock() else -1f
                }
                !wallpaper.active -> Modifier
                else -> Modifier.wallpaperLayer(wallpaper, bitmap, palette, assetBitmap) {
                    if (animateWallpaper) backgroundClock() else -1f
                }
            }
        )
        .then(if (bgfx.active) Modifier.bgfxLayer(bgfx, palette) else Modifier)
}

/**
 * 背景特效层（主题维度 bgfx）：叠在壁纸之上、内容之下，全部是纯绘制，无模糊半径渲染、
 * 无离屏缓冲 —— 滑动列表时不会每帧重算，因此「主题改动实时生效且无性能损耗」成立。
 *  - tint：整屏强调色薄纱（低饱和主题靠它统一色调）
 *  - gradient：自上而下的强调色光晕（突出顶部标题区）
 *  - blur：磨砂玻璃近似（大色块玻璃色 + 顶部柔光），不做真实高斯模糊
 */
private fun Modifier.bgfxLayer(bgfx: BgfxView, palette: Palette): Modifier = Modifier.drawBehind {
    val a = bgfx.alpha.coerceIn(0f, 1f)
    when (bgfx.effect) {
        "tint" -> drawRect(palette.accent.copy(alpha = 0.28f * a))
        "gradient" -> drawRect(
            Brush.verticalGradient(
                listOf(palette.accent.copy(alpha = 0.42f * a), Color.Transparent),
                startY = 0f,
                endY = size.height * 0.75f,
            )
        )
        "blur" -> {
            drawRect(palette.bgGlass1.copy(alpha = 0.55f * a))
            drawRect(
                Brush.radialGradient(
                    listOf(palette.accent.copy(alpha = 0.22f * a), Color.Transparent),
                    center = Offset(size.width * 0.5f, 0f),
                    radius = size.width * 1.1f,
                )
            )
        }
    }
}

/**
 * 天气主题背景层：纯 Canvas 绘制（与预览页同一套绘制函数），逐帧重绘不触发重组。
 * 叠一层 18% 压暗，与动态壁纸 overlay 同口径，保证前景卡片和文字可读。
 */
private fun Modifier.weatherLayer(
    transition: WeatherThemeTransitionState,
    assets: WeatherSceneAssets,
    scrim: Color,
    animSeconds: () -> Float,
): Modifier = Modifier.drawBehind {
    val t = animSeconds()
    drawWeatherThemeTransition(transition, if (t < 0f) 0f else t, assets, scrim)
}

/** 壁纸绘制层：DrawScope 内不读 state（值已在上层组合期捕获），保证只在主题变化时重组一次 */
private fun Modifier.wallpaperLayer(
    wp: WallpaperView,
    bitmap: androidx.compose.ui.graphics.ImageBitmap?,
    palette: Palette,
    assetBitmap: androidx.compose.ui.graphics.ImageBitmap? = null,
    animSeconds: () -> Float,
): Modifier = Modifier.drawBehind {
    when {
        wp.isImage && bitmap != null -> drawImage(
            bitmap,
            dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
        )
        wp.mode == WallpaperSpec.MODE_PRESET && wp.preset in WallpaperSpec.ANIMATED_PRESETS -> {
            // 动态图案：t < 0 表示动效关闭/未启用，取首帧静态画面
            val t = animSeconds()
            drawAnimatedPreset(wp.preset, palette, if (t < 0f) 0f else t, assetBitmap)
        }
        wp.mode == WallpaperSpec.MODE_PRESET -> drawPreset(wp.preset, palette)
        wp.color != null -> drawRect(wp.color)
        else -> { /* none / 数据未就绪：保留配色渐变兜底 */ }
    }
    if (wp.overlay > 0f) {
        drawRect(palette.flatBackground.copy(alpha = wp.overlay.coerceIn(0f, 0.8f)))
    }
}

/**
 * 内置程序化壁纸（WallpaperSpec.PRESETS）：
 * 全部用渐变/几何绘制，不占主题包体积、不需要网络，因此「资源预加载」对它们等价于
 * 常量初始化 —— 切换主题时零解码、零卡顿（要求④）。
 */
private fun DrawScope.drawPreset(key: String, p: Palette) {
    val w = size.width
    val h = size.height
    when (key) {
        "aurora" -> {
            drawRect(
                Brush.linearGradient(
                    listOf(Color(0xFF10243A), Color(0xFF1E3A5F), Color(0xFF0E1B2A)),
                    start = Offset.Zero, end = Offset(w, h),
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(p.accent.copy(alpha = 0.42f), Color.Transparent),
                    center = Offset(w * 0.28f, h * 0.24f), radius = w * 0.9f,
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(p.info.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(w * 0.82f, h * 0.72f), radius = w * 0.75f,
                )
            )
        }
        "dusk" -> {
            drawRect(
                Brush.verticalGradient(
                    listOf(Color(0xFF2A1836), Color(0xFF6B3B52), Color(0xFFC8785C), Color(0xFFF0B27A)),
                    startY = 0f, endY = h,
                )
            )
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFFFFE7B0), Color.Transparent)),
                radius = w * 0.28f, center = Offset(w * 0.72f, h * 0.66f),
            )
        }
        "grid" -> {
            drawRect(
                Brush.verticalGradient(listOf(p.bgBase, p.bgGlass2)),
            )
            val step = w / 9f
            val line = p.hairlineHi.copy(alpha = 0.55f)
            var x = step
            while (x < w) {
                drawLine(line, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f)
                x += step
            }
            var y = step
            while (y < h) {
                drawLine(line, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
                y += step
            }
            drawRect(
                Brush.radialGradient(
                    listOf(p.accent.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.42f), radius = w,
                )
            )
        }
        "paper" -> {
            drawRect(p.accentPale)
            // 低对比横向纹理，模拟纸感（不引入噪点资源）
            val line = p.hairline.copy(alpha = 0.35f)
            var y = 0f
            while (y < h) {
                drawLine(line, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                y += 14f
            }
            drawRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, p.bgGlass1.copy(alpha = 0.5f)),
                    start = Offset.Zero, end = Offset(w, h),
                )
            )
        }
        "waves" -> {
            drawRect(Brush.verticalGradient(listOf(p.bgBase, p.bgGlass2)))
            val wave = p.accent.copy(alpha = 0.22f)
            for (i in 0..5) {
                val baseY = h * (0.35f + i * 0.12f)
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(0f, baseY)
                    var px = 0f
                    while (px <= w) {
                        val py = baseY + (sin((px / w) * 2f * PI.toFloat() + i) * h * 0.035f)
                        lineTo(px, py)
                        px += 12f
                    }
                }
                drawPath(path, color = wave, style = Stroke(width = 3f))
            }
        }
        else -> {
            // 未知 preset：退化为强调色淡渐变，绝不出现空白
            drawRect(
                Brush.linearGradient(
                    listOf(p.accentPale, p.bgGlass2), start = Offset.Zero, end = Offset(w, h),
                )
            )
        }
    }
}
