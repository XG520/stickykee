package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import cn.stickykee.nativeapp.common.theme.WidgetStyleSpec
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import cn.stickykee.nativeapp.ui.theme.WidgetView
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------
// 数据工具（口径对齐 Web 端 cards/data.js）
// ---------------------------------------------------------------------------

private fun objOf(e: DisplayEntity): JsonObject? = e.attributes as? JsonObject

private fun numAttr(e: DisplayEntity, key: String): Double? {
    val v = objOf(e)?.get(key) ?: return null
    return runCatching { v.jsonPrimitive.content.toDoubleOrNull() }.getOrNull()
}

private fun strAttr(e: DisplayEntity, key: String): String? {
    val v = objOf(e)?.get(key) ?: return null
    return runCatching { v.jsonPrimitive.content }.getOrNull()
}

/** 室内温度：空调当前温度优先，其次 temperature 类传感器状态。 */
internal fun indoorTemp(entities: Map<String, DisplayEntity>): Double? {
    val climate = entities.values.firstOrNull { it.domain == "climate" }
    climate?.let { numAttr(it, "current_temperature")?.let { v -> return v } }
    val sensor = entities.values.firstOrNull {
        (it.deviceClass ?: "").contains("temperature") && it.state.toDoubleOrNull() != null
    }
    return sensor?.state?.toDoubleOrNull()
}

/** 室内湿度：humidity 类传感器状态。 */
internal fun indoorHumidity(entities: Map<String, DisplayEntity>): Double? =
    entities.values.firstOrNull {
        (it.deviceClass ?: "").contains("humidity") && it.state.toDoubleOrNull() != null
    }?.state?.toDoubleOrNull()

private fun weatherEntity(entities: Map<String, DisplayEntity>): DisplayEntity? =
    entities.values.firstOrNull { it.domain == "weather" }

/** 概览统计：总数 / 开启中 / 已关闭 / 灯光开启 / 设备类型数。 */
internal data class OverviewStats(
    val total: Int, val active: Int, val offline: Int, val lightsOn: Int, val domains: Int,
)

internal fun overviewStats(entities: Map<String, DisplayEntity>): OverviewStats {
    val devs = entities.values.toList()
    val active = devs.count { isOn(it) }
    val lightsOn = devs.count { it.domain == "light" && it.state == "on" }
    val domains = devs.map { it.domain }.filter { it.isNotBlank() }.toSet().size
    return OverviewStats(devs.size, active, devs.size - active, lightsOn, domains)
}

private fun greetingFor(hour: Int): String = when {
    hour < 6 -> "夜深了"
    hour < 9 -> "早上好"
    hour < 12 -> "上午好"
    hour < 14 -> "中午好"
    hour < 18 -> "下午好"
    hour < 23 -> "晚上好"
    else -> "夜深了"
}

private fun weatherCond(state: String): String = when (state.lowercase()) {
    "clear", "sunny" -> "晴"
    "clear_night" -> "晴夜"
    "partlycloudy", "partly_cloudy" -> "多云"
    "cloudy", "mostlycloudy", "overcast" -> "阴"
    "fog", "haze", "foggy" -> "雾"
    "rain", "raining", "rainy", "drizzle" -> "雨"
    "snow", "snowy" -> "雪"
    "thunderstorm", "thunder", "storm", "lightning" -> "雷"
    "unknown", "unavailable" -> "暂无数据"
    else -> state
}

// ---------------------------------------------------------------------------
// 卡片通用壳：主题小组件配色 / 圆角 / 密度统一出口
// ---------------------------------------------------------------------------

internal fun presetPadH(wv: WidgetView): androidx.compose.ui.unit.Dp = when (wv.density) {
    WidgetStyleSpec.DENSITY_COMPACT -> 12.dp
    WidgetStyleSpec.DENSITY_RELAXED -> 24.dp
    else -> 18.dp
}

internal fun presetPadV(wv: WidgetView): androidx.compose.ui.unit.Dp = when (wv.density) {
    WidgetStyleSpec.DENSITY_COMPACT -> 6.dp
    WidgetStyleSpec.DENSITY_RELAXED -> 10.dp
    else -> 8.dp
}

@Composable
private fun PresetCardShell(
    modifier: Modifier,
    padH: androidx.compose.ui.unit.Dp? = null,
    padV: androidx.compose.ui.unit.Dp? = null,
    bgAlpha: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = RoundedCornerShape(radius)
    val bg = (wv.bg ?: p.accentPale).copy(alpha = bgAlpha)
    val bgEnd = (wv.bg ?: p.bgGlass2).copy(alpha = bgAlpha)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape)
            .padding(horizontal = padH ?: presetPadH(wv), vertical = padV ?: presetPadV(wv)),
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

@Composable
private fun shellColors(): ShellColors {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    return ShellColors(
        text = wv.text ?: p.textHi,
        sub = (wv.text ?: p.textMid).copy(alpha = 0.72f),
        accent = wv.accent ?: p.accentInk,
        ok = p.ok,
        warn = p.warn,
        info = p.info,
        glass2 = p.bgGlass2,
        plate = wv.bg ?: p.bgGlass2,
        hairline = p.hairline,
    )
}

private data class ShellColors(
    val text: Color, val sub: Color, val accent: Color,
    val ok: Color, val warn: Color, val info: Color,
    val glass2: Color, val plate: Color, val hairline: Color,
)

// ---------------------------------------------------------------------------
// 问候卡（greeting）：时段问候 + 室内温湿度 + 时间
// ---------------------------------------------------------------------------

@Composable
internal fun PresetGreetingView(now: Long, entities: Map<String, DisplayEntity>, modifier: Modifier) {
    val c = shellColors()
    val cal = remember(now) { Date(now) }
    val hour = remember(now) { SimpleDateFormat("HH", Locale.getDefault()).format(cal).toInt() }
    val temp = indoorTemp(entities)
    val hum = indoorHumidity(entities)
    val envLine = when {
        temp == null -> "设备运行正常"
        hum != null -> "${temp.toInt()}° · 湿${hum.toInt()}%"
        else -> "室内${temp.toInt()}°C"
    }

    PresetCardShell(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Outlined.Home, contentDescription = null, tint = c.accent)
            Text("家庭控制中心", style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
            Text(
                greetingFor(hour),
                style = DesignTokens.fontLG.copy(fontWeight = FontWeight.SemiBold, color = c.text),
                maxLines = 1,
            )
            Text(envLine, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp), textAlign = TextAlign.End)
        }
    }
}

// ---------------------------------------------------------------------------
// 日期卡（date）：年月 + 大日 + 星期
// ---------------------------------------------------------------------------

@Composable
internal fun PresetDateView(now: Long, modifier: Modifier) {
    val c = shellColors()
    val cal = remember(now) { Calendar.getInstance().apply { timeInMillis = now } }
    val day = remember(now) { SimpleDateFormat("dd", Locale.getDefault()).format(cal.time) }
    val week = remember(now) { "周" + listOf("日", "一", "二", "三", "四", "五", "六")[cal.get(Calendar.DAY_OF_WEEK) - 1] }

    PresetCardShell(modifier) {
        Text(
            day,
            style = DesignTokens.fontXL.copy(fontWeight = FontWeight.SemiBold, color = c.text),
            maxLines = 1,
        )
        Text(week, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
            modifier = Modifier.padding(top = 1.dp))
    }
}

// ---------------------------------------------------------------------------
// 设备概览卡（overview）：总数 / 开启中 / 已关闭 / 灯光开启 / 类型
// ---------------------------------------------------------------------------

@Composable
internal fun PresetOverviewView(entities: Map<String, DisplayEntity>, modifier: Modifier) {
    val c = shellColors()
    val s = remember(entities) { overviewStats(entities) }

    PresetCardShell(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Outlined.Devices, contentDescription = null, tint = c.ok)
            Text("设备概览", style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = c.text))
            Text("总 开 关 灯 类", style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
                modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OverviewCell(s.total.toString(), c.text, Modifier.weight(1f))
            OverviewCell(s.active.toString(), c.ok, Modifier.weight(1f))
            OverviewCell(s.offline.toString(), c.sub, Modifier.weight(1f))
            OverviewCell(s.lightsOn.toString(), c.accent, Modifier.weight(1f))
            OverviewCell(s.domains.toString(), c.info, Modifier.weight(1f))
        }
    }
}

@Composable
private fun OverviewCell(value: String, valueColor: Color, modifier: Modifier) {
    val c = shellColors()
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.glass2.copy(alpha = 0.6f))
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(value, style = DesignTokens.fontMD.copy(fontWeight = FontWeight.SemiBold, color = valueColor), maxLines = 1)
    }
}

// ---------------------------------------------------------------------------
// 翻页时钟卡（flipclock）：分瓣数字牌 HH:mm:ss
// ---------------------------------------------------------------------------

@Composable
internal fun PresetFlipClockView(now: Long, modifier: Modifier) {
    val c = shellColors()
    val cal = remember(now) { Calendar.getInstance().apply { timeInMillis = now } }
    val hh = remember(now) { SimpleDateFormat("HH", Locale.getDefault()).format(cal.time) }
    val mm = remember(now) { SimpleDateFormat("mm", Locale.getDefault()).format(cal.time) }
    val ss = remember(now) { SimpleDateFormat("ss", Locale.getDefault()).format(cal.time) }
    val dateLine = remember(now) { SimpleDateFormat("M.d", Locale.getDefault()).format(cal.time) + " · " + listOf("日", "一", "二", "三", "四", "五", "六")[cal.get(Calendar.DAY_OF_WEEK) - 1] }
    val period = if (cal.get(Calendar.HOUR_OF_DAY) < 12) "上午" else "下午"

    // 两格窄卡：内边距跟随主题密度，七位牌按可用宽度等分（weight），不写死牌宽；
    // 卡片底色半透明透出壁纸，避免整块实底压住动态背景
    PresetCardShell(modifier, bgAlpha = 0.60f) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(dateLine, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(period, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlipDigit(hh[0], c, Modifier.weight(1f))
            FlipDigit(hh[1], c, Modifier.weight(1f))
            FlipColon(c)
            FlipDigit(mm[0], c, Modifier.weight(1f))
            FlipDigit(mm[1], c, Modifier.weight(1f))
            FlipColon(c)
            FlipDigit(ss[0], c, Modifier.weight(1f))
            FlipDigit(ss[1], c, Modifier.weight(1f))
        }
    }
}

/** 翻页牌尺寸档：牌高 / 字号(sp) / 行高(sp)，跟随主题密度 */
@Composable
private fun flipMetrics(): Triple<androidx.compose.ui.unit.Dp, Float, Float> {
    val wv = ThemeRuntime.view.resources.widget
    return when (wv.density) {
        WidgetStyleSpec.DENSITY_COMPACT -> Triple(28.dp, 14f, 17f)
        WidgetStyleSpec.DENSITY_RELAXED -> Triple(35.dp, 17f, 20f)
        else -> Triple(32.dp, 16f, 19f)
    }
}

@Composable
private fun FlipDigit(ch: Char, c: ShellColors, modifier: Modifier = Modifier) {
    val wv = ThemeRuntime.view.resources.widget
    val (cardH, fs, lh) = flipMetrics()
    val corner = (6.dp * wv.radiusScale.toFloat())
    // 四瓣机械翻页（对齐 web tplFlipClock）：静止上瓣立即新值、静止下瓣保持旧值，
    // 翻板绕中缝 0→-180°，前脸旧值翻走、后脸新值翻入。
    // 帧循环自驱动：桌面这一层每秒只重组一次，靠 Animatable/LaunchedEffect 的事件式动画
    // 无法稳定拿到中间帧（实测直接落到 1.0），所以这里用 withFrameNanos 自己积分进度。
    val chNow = rememberUpdatedState(ch)
    val shown = remember { mutableStateOf(ch) }
    val oldFace = remember { mutableStateOf(ch) }
    val nextFace = remember { mutableStateOf(ch) }
    val progress = remember { mutableStateOf(1f) }
    LaunchedEffect(Unit) {
        var last = shown.value
        var startNs = 0L
        while (true) {
            val ns = withFrameNanos { it }
            val target = chNow.value
            if (target != last) {
                oldFace.value = last
                nextFace.value = target
                shown.value = target
                last = target
                startNs = ns
                progress.value = 0f
            } else if (progress.value < 1f) {
                val t = ((ns - startNs) / 1_000_000f / FLIP_MS).coerceIn(0f, 1f)
                // ease-in-out（smoothstep）：机械翻牌是匀加速匀减速，不用强调曲线
                val np = t * t * (3f - 2f * t)
                progress.value = np
                // 落定后下瓣立即同步新值，否则静止态下半会残留上一位数字
                if (np >= 1f) oldFace.value = nextFace.value
            }
        }
    }
    val p = progress.value
    val rotX = -180f * p
    val halfT = (p / 0.5f).coerceIn(0f, 1f)
    val frontA = if (p < 0.5f) 1f else 0f
    val backA = if (p < 0.5f) 0f else 1f
    val flipped = p < 1f
    // 受光：翻走的一瓣逐渐压暗，翻入的一瓣从暗回亮（真实翻牌只有受光面才亮）
    val frontShade = 0.55f * halfT
    val backShade = 0.55f * (1f - ((p - 0.5f) / 0.5f).coerceIn(0f, 1f))
    val numStyle = DesignTokens.fontSM.copy(
        fontSize = fs.sp,
        lineHeight = lh.sp,
        fontWeight = FontWeight.Bold,
        color = c.text,
        textAlign = TextAlign.Center,
    )

    Box(
        modifier = modifier
            .height(cardH)
            .clip(RoundedCornerShape(corner))
            .border(1.dp, c.hairline.copy(alpha = 0.30f), RoundedCornerShape(corner)),
    ) {
        // 静止上瓣立即新值：翻板翻走后露出的就是它，翻页感全靠这层「新旧分离」
        HalfDigit(shown.value, numStyle, true, 1f, plate = c.plate)
        // 静止下瓣在落定前保持旧值
        HalfDigit(oldFace.value, numStyle, false, 1f, plate = c.plate)
        if (flipped) {
            // 翻板：绕牌中线 0 → -180°，90° 处前后脸硬切换（等价 backface-visibility:hidden）
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        rotationX = rotX
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                        // 相机距离取 3 倍牌高：足够近才有明显翻折透视，又不至于穿模
                        cameraDistance = 3f * cardH.toPx()
                    },
            ) {
                HalfDigit(oldFace.value, numStyle, true, frontA, shade = frontShade, plate = c.plate)
                HalfDigit(nextFace.value, numStyle, false, backA, shade = backShade, backFace = true, plate = c.plate)
            }
        }
        // 中缝：压在最上层，翻折时牌面一分为二的机械感
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val y = size.height / 2f
                    drawLine(
                        color = Color.Black.copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                },
        )
    }
}

/** 单次翻页时长：与 web 端 .5s ease-in-out 对齐 */
private const val FLIP_MS = 500f

/** 半页字形：Canvas 直接绘制全字并裁剪到上/下半页矩形，避开 Compose 布局裁字。
 *  每瓣自绘不透明牌面（上瓣略亮、下瓣略暗），这样翻板翻走时能真正露出底下的新值。 */
@Composable
private fun HalfDigit(
    text: Char,
    style: TextStyle,
    isTop: Boolean,
    alpha: Float,
    shade: Float = 0f,
    backFace: Boolean = false,
    plate: Color = Color.Black,
) {
    val measurer = rememberTextMeasurer()
    val textLayout = remember(text, style) {
        measurer.measure(
            text = text.toString(),
            style = style,
            maxLines = 1,
            softWrap = false,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha
                if (backFace) rotationX = 180f
            }
            .drawWithContent {
                val half = size.height / 2f
                val y0 = if (isTop) 0f else half
                clipRect(0f, y0, size.width, y0 + half) {
                    // 牌面：上瓣受顶光更亮，下瓣在阴影里更暗
                    drawRect(
                        color = plate.copy(alpha = 0.94f),
                        topLeft = Offset(0f, y0),
                        size = androidx.compose.ui.geometry.Size(size.width, half),
                    )
                    drawRect(
                        color = if (isTop) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.10f),
                        topLeft = Offset(0f, y0),
                        size = androidx.compose.ui.geometry.Size(size.width, half),
                    )
                    if (shade > 0f) {
                        drawRect(
                            color = Color.Black.copy(alpha = shade),
                            topLeft = Offset(0f, y0),
                            size = androidx.compose.ui.geometry.Size(size.width, half),
                        )
                    }
                    drawText(
                        textLayoutResult = textLayout,
                        topLeft = Offset(
                            (size.width - textLayout.size.width) / 2f,
                            (size.height - textLayout.size.height) / 2f,
                        ),
                    )
                }
            },
    )
}

@Composable
private fun FlipColon(c: ShellColors) {
    // 与牌同高，两点居中排布，使两点中心正好落在上/下半牌中心；高度跟随主题密度档
    val (cardH, _, _) = flipMetrics()
    Column(
        modifier = Modifier.width(5.dp).height(cardH),
        verticalArrangement = Arrangement.spacedBy(cardH * 0.38f, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Dot(c.accent)
        Dot(c.accent)
    }
}

@Composable
private fun Dot(color: Color) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(4.dp)
            .clip(RoundedCornerShape(50))
            .background(color),
    )
}

// ---------------------------------------------------------------------------
/** 按 sRGB 相对亮度判断基底是否为深色（<0.5 视为深底）。 */
private fun Color.isDarkBase(): Boolean {
    val l = 0.2126f * red + 0.7152f * green + 0.0722f * blue
    return l < 0.5f
}

// 天气卡（weather）：动态天空，对齐 web 端 tplWeather / 小米天气动画
// 天幕渐变按场景切换，云层缓慢漂移，日月光晕呼吸，雨雪粒子、雷闪、雾带全程原生 Canvas 绘制
// ---------------------------------------------------------------------------

private enum class WxScene { SUNNY, NIGHT, PARTLY, CLOUDY, RAIN, SNOW, THUNDER, FOG }

private fun wxSceneOf(state: String): WxScene {
    val s = state.lowercase()
    return when {
        s.contains("thunder") || s.contains("lightning") -> WxScene.THUNDER
        s.contains("rain") || s.contains("drizzle") || s.contains("shower") -> WxScene.RAIN
        s.contains("snow") || s.contains("sleet") -> WxScene.SNOW
        s.contains("fog") || s.contains("haze") || s.contains("mist") -> WxScene.FOG
        s.contains("partly") -> WxScene.PARTLY
        s.contains("cloud") || s.contains("overcast") -> WxScene.CLOUDY
        s.contains("night") -> WxScene.NIGHT
        s.contains("clear") || s.contains("sunny") -> WxScene.SUNNY
        else -> WxScene.CLOUDY
    }
}


@Composable
private fun WeatherSky(
    scene: WxScene,
    modifier: Modifier,
    fore: Color,
    darkBase: Boolean,
    baseBrush: Brush,
    accent: Color,
    accentSoft: Color,
) {
    val clock = remember { mutableStateOf(0L) }
    // 帧循环自驱（桌面每秒只重组一次，事件式动画取不到中间帧），限流到 ~30fps 控制功耗
    LaunchedEffect(Unit) {
        var lastBucket = -1L
        while (true) {
            val ns = withFrameNanos { it }
            val bucket = ns / 33_000_000L
            if (bucket != lastBucket) {
                lastBucket = bucket
                clock.value = ns / 1_000_000L
            }
        }
    }

    val seed = remember { java.util.Random(20261213L) }
    val stars = remember { List(26) { floatArrayOf(seed.nextFloat(), seed.nextFloat() * 0.62f, seed.nextFloat() * 6.28f) } }
    val drops = remember { List(46) { floatArrayOf(seed.nextFloat(), 0.55f + seed.nextFloat() * 0.8f, 0.09f + seed.nextFloat() * 0.08f, seed.nextFloat()) } }
    val flakes = remember { List(30) { floatArrayOf(seed.nextFloat(), 0.05f + seed.nextFloat() * 0.06f, seed.nextFloat() * 6.28f, 0.7f + seed.nextFloat() * 0.6f) } }

    Canvas(modifier) {
        val t = clock.value / 1000f
        val w = size.width
        val h = size.height

        // 主题卡片基底：与其它卡片同一套渐变，保证任何主题下材质、色调一致
        drawRect(baseBrush)

        // 程序化柔云（低透明，颜色取主题强调柔底/前景），不引入固定天气蓝
        drawSceneClouds(t, w, h, scene, accentSoft, fore)

        // 夜间星点（跟随前景色）
        if (scene == WxScene.NIGHT) {
            stars.forEach { s ->
                val a = 0.25f + 0.55f * ((kotlin.math.sin(t * 1.5f + s[2]) + 1f) / 2f)
                drawCircle(fore.copy(alpha = a), radius = 1.1.dp.toPx(), center = Offset(s[0] * w, s[1] * h))
            }
        }

        // 日/月柔和光斑，右上，轻微呼吸；日光斑取主题强调色，月盘取前景色
        when (scene) {
            WxScene.NIGHT -> drawMoon(Offset(w * 0.76f, h * 0.22f), 11.dp.toPx(), t, fore)
            WxScene.SUNNY, WxScene.PARTLY -> drawSun(Offset(w * 0.78f, h * 0.20f), 12.dp.toPx(), t, accent)
            else -> Unit
        }

        if (scene == WxScene.FOG) drawFogBand(t, w, h, fore, darkBase)

        if (scene == WxScene.RAIN) {
            drops.forEach { d ->
                val y = ((t * d[1] * 0.55f + d[3]) % 1f) * (h + 60.dp.toPx()) - 30.dp.toPx()
                val x = d[0] * w
                val len = h * d[2]
                drawLine(
                    color = fore.copy(alpha = if (darkBase) 0.32f else 0.26f),
                    start = Offset(x, y),
                    end = Offset(x - 2.4.dp.toPx(), y + len),
                    strokeWidth = 0.9.dp.toPx(),
                )
            }
        }
        if (scene == WxScene.SNOW) {
            flakes.forEach { f ->
                val y = ((t * f[1] + f[2] / 6.28f) % 1f) * h
                val x = f[0] * w + kotlin.math.sin(t * 0.9f + f[2]) * 5.dp.toPx()
                drawCircle(fore.copy(alpha = if (darkBase) 0.85f else 0.5f), radius = (1.0 + f[3] * 0.9).dp.toPx(), center = Offset(x, y))
            }
        }
        if (scene == WxScene.THUNDER) {
            val cyc = t / 4.4f
            val frac = cyc - kotlin.math.floor(cyc)
            if (frac < 0.05f) drawRect(fore.copy(alpha = 0.5f * (1f - frac / 0.05f)))
        }
    }
}

/** 场景柔云：按天气疏密画几条横向柔椭圆，颜色取自主题，缓慢漂移。 */
private fun DrawScope.drawSceneClouds(
    t: Float, w: Float, h: Float, scene: WxScene, cloudTint: Color, fore: Color,
) {
    val count = when (scene) {
        WxScene.SUNNY, WxScene.NIGHT -> 1
        WxScene.PARTLY -> 2
        else -> 3
    }
    repeat(count) { i ->
        val cy = h * (0.16f + i * 0.20f)
        val dx = ((t * (4f + i * 3f)) % (w * 1.4f)) - w * 0.2f
        val tint = if (scene == WxScene.RAIN || scene == WxScene.THUNDER)
            fore.copy(alpha = 0.07f + 0.04f * i)
        else cloudTint.copy(alpha = 0.16f + 0.05f * i)
        drawOval(
            brush = Brush.radialGradient(
                listOf(tint, Color.Transparent),
                center = Offset(dx + w * 0.3f, cy), radius = w * 0.34f,
            ),
            topLeft = Offset(dx, cy - h * 0.06f),
            size = Size(w * 0.6f, h * 0.12f),
        )
    }
}

private fun DrawScope.drawSun(center: Offset, r: Float, t: Float, accent: Color) {
    val pulse = 0.95f + 0.05f * kotlin.math.sin(t * 1.1f)
    val glowR = r * 2.8f * pulse
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to accent.copy(alpha = 0.95f),
                0.32f to accent.copy(alpha = 0.5f),
                1f to Color.Transparent,
            ),
            center = center, radius = glowR,
        ),
        radius = glowR, center = center,
    )
}

private fun DrawScope.drawMoon(center: Offset, r: Float, t: Float, fore: Color) {
    val pulse = 0.96f + 0.04f * kotlin.math.sin(t * 0.8f)
    val glowR = r * 3.0f * pulse
    drawCircle(
        brush = Brush.radialGradient(
            listOf(fore.copy(alpha = 0.30f), Color.Transparent),
            center = center, radius = glowR,
        ),
        radius = glowR, center = center,
    )
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to fore.copy(alpha = 0.95f),
                0.8f to fore.copy(alpha = 0.70f),
                1f to fore.copy(alpha = 0f),
            ),
            center = center, radius = r,
        ),
        radius = r, center = center,
    )
}

private fun DrawScope.drawFogBand(t: Float, w: Float, h: Float, fore: Color, darkBase: Boolean) {
    val fogAlpha = if (darkBase) 0.34f else 0.26f
    for (i in 0 until 3) {
        val y = h * (0.32f + i * 0.19f)
        val dx = ((t * (6f + i * 4f)) % (w * 1.5f)) - w * 0.25f
        drawOval(
            brush = Brush.radialGradient(
                listOf(fore.copy(alpha = fogAlpha), Color.Transparent),
                center = Offset(dx + w * 0.5f, y), radius = w * 0.72f,
            ),
            topLeft = Offset(dx, y - h * 0.09f),
            size = Size(w * 1.2f, h * 0.19f),
        )
    }
}

@Composable
internal fun PresetWeatherView(entities: Map<String, DisplayEntity>, modifier: Modifier) {
    val w = weatherEntity(entities)
    val t = DesignTokens
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = RoundedCornerShape(radius)
    val scene = wxSceneOf(w?.state ?: "")
    // 跟随主题：前景文字取主题 textHi（可被 widget.text 覆盖），基底取主题卡片渐变；
    // 云/光斑/粒子取主题强调色，整卡与其它卡片同一套材质与配色。
    val fore = wv.text ?: p.textHi
    val darkBase = p.bgBase.isDarkBase()
    val accent = wv.accent ?: p.accentInk
    val baseBrush = Brush.linearGradient(listOf(wv.bg ?: p.cardBg, p.bgGlass2))
    val cellBg = p.bgGlass1.copy(alpha = if (darkBase) 0.32f else 0.5f)

    Box(modifier.clip(shape)) {
        WeatherSky(scene, Modifier.matchParentSize(), fore, darkBase, baseBrush, accent, p.accentSoft)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Outlined.Place, contentDescription = null, tint = fore.copy(alpha = 0.82f), modifier = Modifier.size(11.dp))
                Text("天气预报", style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = fore.copy(alpha = 0.92f)), maxLines = 1)
            }

            Spacer(Modifier.weight(1f))

            if (w == null) {
                Text("暂无天气数据", style = t.fontMD.copy(color = fore.copy(alpha = 0.9f)))
                return@Column
            }

            val temp = numAttr(w, "temperature")?.toInt()?.toString() ?: "—"
            val condition = weatherCond(w.state)
            val hum = numAttr(w, "humidity")?.toInt()?.toString() ?: "—"
            val wind = numAttr(w, "wind_speed")?.toInt()?.toString() ?: "—"
            val feels = numAttr(w, "apparent_temperature") ?: numAttr(w, "feels_like") ?: numAttr(w, "temperature")

            Row(verticalAlignment = Alignment.Bottom) {
                OutlineText(
                    temp,
                    style = t.fontXL.copy(
                        fontSize = 44.sp,
                        lineHeight = 46.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.Transparent,
                    ),
                    outline = fore.copy(alpha = 0.95f),
                )
                Text(
                    "°",
                    style = t.fontXL.copy(fontSize = 22.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium, color = fore.copy(alpha = 0.88f)),
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    condition,
                    style = t.fontSM.copy(fontWeight = FontWeight.Medium, color = fore.copy(alpha = 0.92f)),
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                WxMetaCell("湿度", "$hum%", Modifier.weight(1f), fore, cellBg)
                WxMetaCell("风速", wind, Modifier.weight(1f), fore, cellBg)
                WxMetaCell("体感", if (feels != null) "${feels.toInt()}°" else "—", Modifier.weight(1f), fore, cellBg)
            }
        }
    }
}

/** 空心描边大字：字心透出天幕背景，浅描边，对齐小米天气温度数字 */
@Composable
private fun OutlineText(
    text: String,
    style: TextStyle,
    outline: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 1.1.dp,
) {
    val measurer = rememberTextMeasurer()
    val layout = remember(text, style, measurer) { measurer.measure(text, style) }
    val density = LocalDensity.current
    Box(
        modifier.size(
            with(density) { layout.size.width.toDp() },
            with(density) { layout.size.height.toDp() },
        ),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawText(
                textLayoutResult = layout,
                color = outline,
                drawStyle = Stroke(strokeWidth.toPx()),
            )
        }
    }
}

@Composable
private fun WxMetaCell(label: String, value: String, modifier: Modifier, fore: Color, cellBg: Color) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(cellBg)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            value,
            style = DesignTokens.fontXS.copy(fontWeight = FontWeight.SemiBold, color = fore),
            maxLines = 1,
        )
        Text(
            label,
            style = DesignTokens.fontXS.copy(color = fore.copy(alpha = 0.72f)),
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// 实体类卡片：按控件类型归并，读取绑定实体，点击回调服务名
// ---------------------------------------------------------------------------

private fun domainIcon(domain: String): ImageVector = when (domain) {
    "light" -> Icons.Outlined.Lightbulb
    "switch", "plug", "valve", "remote", "siren", "group" -> Icons.Outlined.PowerSettingsNew
    "fan", "humidifier" -> Icons.Outlined.Sensors
    "sensor", "number", "input_number", "counter" -> Icons.Outlined.Sensors
    "binary_sensor" -> Icons.Outlined.CheckCircle
    "climate", "water_heater" -> Icons.Outlined.Thermostat
    "cover" -> Icons.Outlined.Sensors
    "media_player" -> Icons.Outlined.Tv
    "lock" -> Icons.Outlined.Lock
    "scene", "script", "automation", "button", "input_button" -> Icons.Outlined.PlayCircle
    else -> Icons.Outlined.Devices
}

/** 实体卡轻壳：激活态用强调淡底，否则玻璃底；圆角/内边距跟主题小组件规格。 */
@Composable
private fun EntityShell(
    active: Boolean,
    modifier: Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = shellColors()
    val wv = ThemeRuntime.view.resources.widget
    val radius = DesignTokens.radiusCard * wv.radiusScale.toFloat()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "shellScale",
    )
    val bg = when {
        pressed -> c.accent.copy(alpha = 0.26f)
        active -> c.accent.copy(alpha = 0.16f)
        else -> c.glass2.copy(alpha = 0.6f)
    }
    var m = modifier
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .fillMaxWidth()
        .clip(RoundedCornerShape(radius))
        .background(bg, RoundedCornerShape(radius))
        .padding(horizontal = presetPadH(wv), vertical = presetPadV(wv))
    if (onClick != null) m = m.clickable(interactionSource = interaction, indication = null) { onClick() }
    Column(modifier = m.fillMaxWidth(), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally, content = content)
}

@Composable
private fun EmptyEntityCard(modifier: Modifier) {
    val c = shellColors()
    EntityShell(active = false, modifier) {
        Icon(Icons.Outlined.Devices, contentDescription = null, tint = c.sub)
        Text("未绑定设备", style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1)
    }
}

/** 实体卡正文：row 主题图标居左、文字右列；其余主题竖排 图标→状态→名称，居中排布。 */
@Composable
private fun EntityCompactBody(
    e: DisplayEntity, c: ShellColors, active: Boolean,
    value: String, valueColor: Color,
) {
    val wv = ThemeRuntime.view.resources.widget
    val name = displayName(e).ifBlank { e.entityId.substringAfter('.') }
    val iconTint = if (active) c.accent else c.sub
    if (wv.layout == WidgetStyleSpec.LAYOUT_ROW) {
        // row 主题：图标居左，状态与名称右列排布，贴合紧凑横排母题
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(domainIcon(e.domain), contentDescription = null, tint = iconTint,
                modifier = Modifier.size(18.dp))
            Column(horizontalAlignment = Alignment.Start) {
                Text(value, style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = valueColor),
                    maxLines = 1)
                Text(name, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    Icon(domainIcon(e.domain), contentDescription = null, tint = if (active) c.accent else c.sub,
        modifier = Modifier.size(18.dp))
    Text(
        value,
        style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = valueColor),
        maxLines = 1, modifier = Modifier.padding(top = 2.dp),
    )
    Text(
        name,
        style = DesignTokens.fontXS.copy(color = c.sub),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 1.dp),
    )
}

/** 开关类：灯光 / 开关 / 风扇 / 加湿器，点击 toggle。compact=1×1 时只留图标按钮。 */
@Composable
internal fun PresetEntityToggleCard(
    e: DisplayEntity?,
    modifier: Modifier,
    onAction: (String) -> Unit,
    compact: Boolean = false,
) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val on = isOn(e)
    EntityShell(active = on, modifier, onClick = { onAction("toggle") }) {
        if (compact) {
            Icon(domainIcon(e.domain), contentDescription = null,
                tint = if (on) c.accent else c.sub, modifier = Modifier.size(22.dp))
            Text(
                displayName(e).ifBlank { e.entityId.substringAfter('.') },
                style = DesignTokens.fontXS.copy(color = c.sub),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
        } else {
            EntityCompactBody(e, c, on, if (on) "开" else "关", if (on) c.accent else c.text)
        }
    }
}

/** 数值传感器：大数值 + 单位。compact=1×1 时压缩为小字号数值 + 名称。 */
@Composable
internal fun PresetEntitySensorCard(e: DisplayEntity?, modifier: Modifier, compact: Boolean = false) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val value = e.state.ifBlank { "—" } + e.unit.orEmpty()
    EntityShell(active = false, modifier) {
        if (compact) {
            Icon(domainIcon(e.domain), contentDescription = null, tint = c.sub,
                modifier = Modifier.size(18.dp))
            Text(
                value,
                style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = c.text),
                maxLines = 1, modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                displayName(e).ifBlank { e.entityId.substringAfter('.') },
                style = DesignTokens.fontXS.copy(color = c.sub),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 1.dp),
            )
        } else {
            EntityCompactBody(e, c, false, value, c.text)
        }
    }
}

/** 二值传感器：探测 / 正常 状态。 */
@Composable
internal fun PresetEntityBinaryCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val on = isOn(e)
    EntityShell(active = on, modifier) {
        EntityCompactBody(e, c, on, stateText(e), if (on) c.warn else c.text)
    }
}

/** 空调 / 恒温：当前温度 + 目标温度 + 运行状态。 */
@Composable
internal fun PresetEntityClimateCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val current = numAttr(e, "current_temperature") ?: e.state.toDoubleOrNull()
    val target = numAttr(e, "temperature")
    val action = strAttr(e, "hvac_action") ?: stateText(e)
    EntityShell(active = isOn(e), modifier) {
        Icon(domainIcon(e.domain), contentDescription = null, tint = c.accent,
            modifier = Modifier.size(18.dp))
        Text(
            current?.let { "${it.toInt()}°" } ?: "—",
            style = DesignTokens.fontXL.copy(fontWeight = FontWeight.SemiBold, color = c.text),
            maxLines = 1, modifier = Modifier.padding(top = 4.dp),
        )
        if (target != null) Text(
            "目标 ${target.toInt()}°",
            style = DesignTokens.fontXS.copy(color = c.sub),
            maxLines = 1, modifier = Modifier.padding(top = 2.dp),
        )
        Text(action, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
            modifier = Modifier.padding(top = 2.dp))
        Text(
            displayName(e).ifBlank { e.entityId.substringAfter('.') },
            style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 窗帘：开合状态 + 位置进度。 */
@Composable
internal fun PresetEntityCoverCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val position = numAttr(e, "position")
    val open = e.state == "open" || e.state == "opening"
    EntityShell(active = open, modifier) {
        EntityCompactBody(e, c, open, stateText(e), c.text)
        if (position != null) {
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(c.glass2),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(position.toFloat().coerceIn(0f, 100f) / 100f)
                        .clip(RoundedCornerShape(50))
                        .background(c.accent)
                        .padding(vertical = 3.dp),
                )
            }
        }
    }
}

/** 媒体播放：状态 + 曲目标题。 */
@Composable
internal fun PresetEntityMediaCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val playing = e.state == "playing"
    val title = strAttr(e, "media_title") ?: strAttr(e, "media_artist") ?: stateText(e)
    EntityShell(active = playing, modifier) {
        Icon(domainIcon(e.domain), contentDescription = null, tint = if (playing) c.accent else c.sub,
            modifier = Modifier.size(18.dp))
        Text(
            if (playing) "播放中" else "已暂停",
            style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = if (playing) c.accent else c.text),
            maxLines = 1, modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            title,
            style = DesignTokens.fontSM.copy(fontWeight = FontWeight.Medium, color = c.text),
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 3.dp),
        )
        Text(
            displayName(e).ifBlank { e.entityId.substringAfter('.') },
            style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 门锁：上锁 / 解锁。 */
@Composable
internal fun PresetEntityLockCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val locked = e.state == "locked"
    EntityShell(active = locked, modifier) {
        EntityCompactBody(e, c, locked, stateText(e), if (locked) c.ok else c.warn)
    }
}

/** 场景 / 脚本：点击触发 turn_on。 */
@Composable
internal fun PresetEntityActionCard(
    e: DisplayEntity?,
    modifier: Modifier,
    onAction: (String) -> Unit,
) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    EntityShell(active = true, modifier, onClick = { onAction("turn_on") }) {
        EntityCompactBody(e, c, true, "点击执行", c.accent)
    }
}

/** 通用兜底：名称 + 状态文本。 */
@Composable
internal fun PresetEntityGenericCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    EntityShell(active = isOn(e), modifier) {
        EntityCompactBody(e, c, isOn(e), stateText(e), c.text)
    }
}

/**
 * 遥控器预设卡：卡内直接铺按键（无二级面板）。点按由根层手势按按钮命中区触发；
 * 每个按钮的根坐标矩形回写注册表，长按该键由根层弹单键绑定配置。
 */
@Composable
internal fun PresetRemotePad(
    keys: List<RemoteKey>,
    entryKey: String,
    onKey: (RemoteKey) -> Unit,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    modifier: Modifier,
) {
    val c = shellColors()
    fun keyOf(id: String): RemoteKey =
        keys.firstOrNull { it.key == id }
            ?: RemoteKey(key = id, label = remoteKeyDef(id).label, service = remoteKeyDef(id).defaultService, command = remoteKeyDef(id).defaultCommand)

    EntityShell(active = false, modifier) {
        // 顶行：电源 / 控制中心 / 语音助手 / 静音
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("power", "center", "focus", "mute").forEach { id ->
                RemotePadKey(
                    def = remoteKeyDef(id),
                    bound = keyOf(id).entity.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    entryKey = entryKey, keyId = id,
                    registerRect = registerRect,
                    onClick = { onKey(keyOf(id)) },
                )
            }
        }
        // 中部：亮度列 / 方向键 / 音量列
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                listOf("brightness_up", "brightness_down").forEach { id ->
                    RemotePadKey(remoteKeyDef(id), keyOf(id).entity.isNotBlank(), Modifier.fillMaxWidth(),
                        entryKey, id, registerRect) { onKey(keyOf(id)) }
                }
            }
            Column(modifier = Modifier.weight(1.3f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PadArrow("up", keyOf("up"), entryKey, registerRect, onKey)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    PadArrow("left", keyOf("left"), entryKey, registerRect, onKey)
                    RemotePadKey(remoteKeyDef("ok"), keyOf("ok").entity.isNotBlank(), Modifier.size(42.dp),
                        entryKey, "ok", registerRect, accent = true) { onKey(keyOf("ok")) }
                    PadArrow("right", keyOf("right"), entryKey, registerRect, onKey)
                }
                PadArrow("down", keyOf("down"), entryKey, registerRect, onKey)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                listOf("volume_up", "volume_down").forEach { id ->
                    RemotePadKey(remoteKeyDef(id), keyOf(id).entity.isNotBlank(), Modifier.fillMaxWidth(),
                        entryKey, id, registerRect) { onKey(keyOf(id)) }
                }
            }
        }
        // 底行：菜单 / 多任务 / 返回 / 主页
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("menu", "tasks", "back", "home").forEach { id ->
                RemotePadKey(remoteKeyDef(id), keyOf(id).entity.isNotBlank(), Modifier.weight(1f),
                    entryKey, id, registerRect) { onKey(keyOf(id)) }
            }
        }
    }
}

@Composable
private fun PadArrow(
    id: String,
    key: RemoteKey,
    entryKey: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    onKey: (RemoteKey) -> Unit,
) {
    val def = remoteKeyDef(id)
    RemotePadKey(def, key.entity.isNotBlank(), Modifier.size(36.dp), entryKey, id, registerRect) { onKey(key) }
}

@Composable
private fun RemotePadKey(
    def: cn.stickykee.nativeapp.ui.card.RemoteKeyDef,
    bound: Boolean,
    modifier: Modifier,
    entryKey: String,
    keyId: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.85f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "remoteKeyScale",
    )
    val bg = when {
        pressed -> p.accent.copy(alpha = 0.42f)
        accent -> p.accent.copy(alpha = 0.22f)
        bound -> p.accent.copy(alpha = 0.12f)
        else -> p.bgGlass2
    }
    val tint = if (pressed || accent) p.accentInk else p.textHi
    Box(
        modifier = modifier
            .clickable(interactionSource = interaction, indication = null, onClick = {})
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, p.accent.copy(alpha = if (pressed) 0.6f else if (accent || bound) 0.35f else 0.18f), RoundedCornerShape(12.dp))
            .onGloballyPositioned { registerRect(entryKey, keyId, it.boundsInRoot()) }
            .padding(vertical = 11.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(def.icon, contentDescription = def.label, tint = tint,
            modifier = Modifier.size(20.dp))
    }
}
