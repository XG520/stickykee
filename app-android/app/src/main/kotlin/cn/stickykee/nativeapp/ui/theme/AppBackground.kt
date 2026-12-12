package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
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
@Composable
fun Modifier.appBackground(palette: Palette): Modifier {
    val wallpaper = ThemeRuntime.view.resources.wallpaper
    val bitmap = ThemeRuntime.wallpaperBitmap
    val bgfx = ThemeRuntime.view.bgfx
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
            if (!wallpaper.active) Modifier
            else Modifier.wallpaperLayer(wallpaper, bitmap, palette)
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

/** 壁纸绘制层：DrawScope 内不读 state（值已在上层组合期捕获），保证只在主题变化时重组一次 */
private fun Modifier.wallpaperLayer(
    wp: WallpaperView,
    bitmap: androidx.compose.ui.graphics.ImageBitmap?,
    palette: Palette,
): Modifier = Modifier.drawBehind {
    when {
        wp.isImage && bitmap != null -> drawImage(
            bitmap,
            dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
        )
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
