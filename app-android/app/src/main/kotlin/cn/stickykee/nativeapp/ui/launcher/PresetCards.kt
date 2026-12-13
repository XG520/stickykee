package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
private fun indoorTemp(entities: Map<String, DisplayEntity>): Double? {
    val climate = entities.values.firstOrNull { it.domain == "climate" }
    climate?.let { numAttr(it, "current_temperature")?.let { v -> return v } }
    val sensor = entities.values.firstOrNull {
        (it.deviceClass ?: "").contains("temperature") && it.state.toDoubleOrNull() != null
    }
    return sensor?.state?.toDoubleOrNull()
}

/** 室内湿度：humidity 类传感器状态。 */
private fun indoorHumidity(entities: Map<String, DisplayEntity>): Double? =
    entities.values.firstOrNull {
        (it.deviceClass ?: "").contains("humidity") && it.state.toDoubleOrNull() != null
    }?.state?.toDoubleOrNull()

private fun weatherEntity(entities: Map<String, DisplayEntity>): DisplayEntity? =
    entities.values.firstOrNull { it.domain == "weather" }

/** 概览统计：总数 / 开启中 / 已关闭 / 灯光开启 / 设备类型数。 */
private data class OverviewStats(
    val total: Int, val active: Int, val offline: Int, val lightsOn: Int, val domains: Int,
)

private fun overviewStats(entities: Map<String, DisplayEntity>): OverviewStats {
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
    "rain", "raining", "drizzle" -> "雨"
    "snow", "snowy" -> "雪"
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
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = RoundedCornerShape(radius)
    val bg = wv.bg ?: p.accentPale
    val bgEnd = wv.bg ?: p.bgGlass2
    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape)
            .padding(horizontal = presetPadH(wv), vertical = presetPadV(wv)),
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
        hairline = p.hairline,
    )
}

private data class ShellColors(
    val text: Color, val sub: Color, val accent: Color,
    val ok: Color, val warn: Color, val info: Color,
    val glass2: Color, val hairline: Color,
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

    PresetCardShell(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(dateLine, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(period, style = DesignTokens.fontXS.copy(color = c.sub))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlipDigit(hh[0], c)
            FlipDigit(hh[1], c)
            FlipColon(c)
            FlipDigit(mm[0], c)
            FlipDigit(mm[1], c)
            FlipColon(c)
            FlipDigit(ss[0], c)
            FlipDigit(ss[1], c)
        }
    }
}

@Composable
private fun FlipDigit(ch: Char, c: ShellColors) {
    val cardW = 26.dp
    val cardH = 36.dp
    // 四瓣机械翻页：shown=静止上下瓣；oldFace=翻板前脸旧值；nextFace=后脸新值
    val shown = remember { mutableStateOf(ch) }
    val oldFace = remember { mutableStateOf(ch) }
    val nextFace = remember { mutableStateOf(ch) }
    val settled = remember { mutableStateOf(true) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(ch) {
        if (shown.value != ch) {
            oldFace.value = shown.value
            nextFace.value = ch
            shown.value = ch
            settled.value = false
            progress.snapTo(0f)
            progress.animateTo(
                1f,
                tween(500, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)),
            )
            oldFace.value = ch
            nextFace.value = ch
            settled.value = true
        }
    }
    val p = progress.value
    val rotX = -180f * p
    val frontA = if (p < 0.5f) 1f else 0f
    val backA = if (p < 0.5f) 0f else 1f
    val flipAlpha = if (settled.value) 0f else 1f
    val numStyle = DesignTokens.fontSM.copy(
        fontSize = 20.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        color = c.text,
        textAlign = TextAlign.Center,
    )
    val shapeTop = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
    val shapeBottom = RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)

    Box(
        modifier = Modifier
            .padding(horizontal = 1.dp)
            .width(cardW)
            .height(cardH)
            .clip(RoundedCornerShape(6.dp))
            .background(c.glass2.copy(alpha = 0.7f))
            .drawBehind {
                val y = size.height / 2f
                drawLine(
                    color = c.hairline.copy(alpha = 0.35f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                )
            },
    ) {
        // 静止上瓣：翻页瞬间即新值；静止下瓣：落定前保持旧值
        HalfDigit(shown.value, numStyle, cardH, true, shapeTop, c, 1f)
        HalfDigit(oldFace.value, numStyle, cardH, false, shapeBottom, c, 1f)
        // 翻板：绕中缝 0 → -180°，前脸旧值翻走、后脸新值翻入
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    rotationX = rotX
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    cameraDistance = 60f
                    this.alpha = flipAlpha
                },
        ) {
            HalfDigit(oldFace.value, numStyle, cardH, true, shapeTop, c, frontA)
            HalfDigit(nextFace.value, numStyle, cardH, false, shapeBottom, c, backA, backFace = true)
        }
    }
}

@Composable
private fun HalfDigit(
    text: Char,
    style: TextStyle,
    fullH: Dp,
    isTop: Boolean,
    shape: RoundedCornerShape,
    c: ShellColors,
    alpha: Float,
    backFace: Boolean = false,
) {
    val align = if (isTop) Alignment.TopCenter else Alignment.BottomCenter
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
    Column(
        modifier = Modifier.height(36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
// 天气卡（weather）：取首个 weather 实体，无实体时占位
// ---------------------------------------------------------------------------

@Composable
internal fun PresetWeatherView(entities: Map<String, DisplayEntity>, modifier: Modifier) {
    val c = shellColors()
    val w = weatherEntity(entities)

    PresetCardShell(modifier) {
        if (w == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.WbSunny, contentDescription = null, tint = c.info)
                Text("暂无天气数据", style = DesignTokens.fontMD.copy(color = c.sub))
            }
            return@PresetCardShell
        }
        val temp = numAttr(w, "temperature")?.let { "${it.toInt()}°" } ?: "—"
        val condition = weatherCond(w.state)
        val hum = numAttr(w, "humidity")?.let { "${it.toInt()}%" } ?: "—"
        val wind = numAttr(w, "wind_speed")?.let { "${it.toInt()}" } ?: "—"
        val feels = numAttr(w, "apparent_temperature") ?: numAttr(w, "feels_like") ?: numAttr(w, "temperature")

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.WbSunny, contentDescription = null, tint = c.info)
            Text(temp, style = DesignTokens.fontXL.copy(fontWeight = FontWeight.SemiBold, color = c.text))
            Text(condition, style = DesignTokens.fontSM.copy(color = c.sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WeatherMetaCell("湿度", hum, c, Modifier.weight(1f))
            WeatherMetaCell("风速", wind, c, Modifier.weight(1f))
            if (feels != null) WeatherMetaCell("体感", "${feels.toInt()}°", c, Modifier.weight(1f))
        }
    }
}

@Composable
private fun WeatherMetaCell(label: String, value: String, c: ShellColors, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.glass2.copy(alpha = 0.6f))
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = c.text), maxLines = 1)
        Text(label, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1)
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
    val bg = if (active) c.accent.copy(alpha = 0.16f) else c.glass2.copy(alpha = 0.6f)
    var m = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(radius))
        .background(bg, RoundedCornerShape(radius))
        .padding(horizontal = 12.dp, vertical = presetPadV(wv))
    if (onClick != null) m = m.clickable { onClick() }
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

/** 窄卡（1×1）竖排：图标 → 状态大字 → 名称小字，居中排布，避免横排名称被压缩。 */
@Composable
private fun EntityCompactBody(
    e: DisplayEntity, c: ShellColors, active: Boolean,
    value: String, valueColor: Color,
) {
    Icon(domainIcon(e.domain), contentDescription = null, tint = if (active) c.accent else c.sub,
        modifier = Modifier.size(18.dp))
    Text(
        value,
        style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = valueColor),
        maxLines = 1, modifier = Modifier.padding(top = 2.dp),
    )
    Text(
        displayName(e).ifBlank { e.entityId.substringAfter('.') },
        style = DesignTokens.fontXS.copy(color = c.sub),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 1.dp),
    )
}

/** 开关类：灯光 / 开关 / 风扇 / 加湿器，点击 toggle。 */
@Composable
internal fun PresetEntityToggleCard(
    e: DisplayEntity?,
    modifier: Modifier,
    onAction: (String) -> Unit,
) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val on = isOn(e)
    EntityShell(active = on, modifier, onClick = { onAction("toggle") }) {
        EntityCompactBody(e, c, on, if (on) "开" else "关", if (on) c.accent else c.text)
    }
}

/** 数值传感器：大数值 + 单位。 */
@Composable
internal fun PresetEntitySensorCard(e: DisplayEntity?, modifier: Modifier) {
    if (e == null) { EmptyEntityCard(modifier); return }
    val c = shellColors()
    val value = e.state.ifBlank { "—" } + e.unit.orEmpty()
    EntityShell(active = false, modifier) {
        EntityCompactBody(e, c, false, value, c.text)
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
