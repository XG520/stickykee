package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.card.CardElement
import cn.stickykee.nativeapp.common.card.CardPackageSpec
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.theme.ColorHex
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Palette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 卡片包字形白名单：包内只能引用这里的内置图标，避免任意资源加载。 */
internal object CardIcons {
    fun of(name: String): ImageVector = when (name.trim().lowercase()) {
        "sensors", "sensor" -> Icons.Outlined.Sensors
        "schedule", "clock" -> Icons.Outlined.Schedule
        "speed", "gauge" -> Icons.Outlined.Speed
        "lightbulb", "light" -> Icons.Outlined.Lightbulb
        "power", "switch" -> Icons.Outlined.PowerSettingsNew
        "thermostat", "climate" -> Icons.Outlined.Thermostat
        "water", "humidifier" -> Icons.Outlined.WaterDrop
        "wifi" -> Icons.Outlined.Wifi
        "bolt", "energy" -> Icons.Outlined.Bolt
        "home" -> Icons.Outlined.Home
        "star" -> Icons.Outlined.Star
        "lock" -> Icons.Outlined.Lock
        "tv", "media" -> Icons.Outlined.Tv
        "air", "fan" -> Icons.Outlined.Air
        "calendar" -> Icons.Outlined.CalendarMonth
        "check" -> Icons.Outlined.CheckCircle
        "weather", "sun" -> Icons.Outlined.WbSunny
        "person" -> Icons.Outlined.Person
        "devices", "overview" -> Icons.Outlined.Devices
        "actions", "play" -> Icons.Outlined.PlayCircle
        else -> Icons.Outlined.Widgets
    }
}

/** 卡片包渲染上下文：变量来自绑定实体 + 当前时间。 */
private data class PluginCardData(
    val name: String,
    val state: String,
    val unit: String,
    val time: String,
    val date: String,
    val weekday: String,
    val area: String,
    val domain: String,
    val entityId: String,
    val entity: DisplayEntity?,
)

/** 渲染期颜色解析（主题 token + hex）。 */
private class PluginColors(
    val palette: Palette,
    val widgetText: Color?,
    val widgetAccent: Color?,
    val accent: Color,
    val primary: Color,
    val secondary: Color,
    val muted: Color,
) {
    fun resolve(value: String, fallback: Color): Color {
        val v = value.trim()
        if (v.isEmpty()) return fallback
        val token = when (v) {
            "accent" -> accent
            "text" -> primary
            "textHi" -> primary
            "textMid" -> secondary
            "textLow" -> muted
            "ok" -> palette.ok
            "warn" -> palette.warn
            "err" -> palette.err
            else -> ColorHex.parse(v)?.let { Color(it) } ?: fallback
        }
        return token
    }
}

@Composable
private fun rememberPluginColors(spec: CardPackageSpec): PluginColors {
    val p = LocalPalette.current
    val wv = ThemeRuntime.view.resources.widget
    val widgetText = wv.text
    val widgetAccent = wv.accent
    val accent = if (spec.accent.isBlank()) {
        widgetAccent ?: p.accentInk
    } else {
        PluginColors(
            palette = p, widgetText = widgetText, widgetAccent = widgetAccent,
            accent = widgetAccent ?: p.accentInk, primary = widgetText ?: p.textHi,
            secondary = widgetText?.copy(alpha = 0.72f) ?: p.textMid,
            muted = widgetText?.copy(alpha = 0.45f) ?: p.textLow,
        ).resolve(spec.accent, widgetAccent ?: p.accentInk)
    }
    return remember(p, widgetText, widgetAccent, accent) {
        PluginColors(
            palette = p,
            widgetText = widgetText,
            widgetAccent = widgetAccent,
            accent = accent,
            primary = widgetText ?: p.textHi,
            secondary = widgetText?.copy(alpha = 0.72f) ?: p.textMid,
            muted = widgetText?.copy(alpha = 0.45f) ?: p.textLow,
        )
    }
}

/**
 * 声明式卡片包渲染器：根据 CardPackageSpec 的 elements 树绘制卡片。
 * 未绑定实体（添加面板预览）时状态显示 "--"，绑定后实时显示实体状态与单位。
 */
@Composable
fun PluginCardView(
    spec: CardPackageSpec,
    entity: DisplayEntity?,
    now: Long,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val colors = rememberPluginColors(spec)
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = RoundedCornerShape(radius)

    val data = remember(entity, now, spec.name) {
        val fmtTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        val fmtDate = SimpleDateFormat("M月d日", Locale.CHINA).format(Date(now))
        val fmtWeek = SimpleDateFormat("E", Locale.CHINA).format(Date(now))
        PluginCardData(
            name = entity?.let(::displayName) ?: spec.name,
            state = entity?.let(::pluginStateText) ?: "--",
            unit = entity?.unit.orEmpty(),
            time = fmtTime,
            date = fmtDate,
            weekday = fmtWeek,
            area = entity?.area.orEmpty(),
            domain = entity?.domain ?: "",
            entityId = entity?.entityId ?: "",
            entity = entity,
        )
    }

    val rootBrush: Brush = if (spec.background.isEmpty()) {
        val bg = wv.bg ?: p.accentPale
        val bgEnd = wv.bg ?: p.bgGlass2
        if (bg == bgEnd) SolidColor(bg) else Brush.linearGradient(listOf(bg, bgEnd))
    } else {
        val list = spec.background.map { colors.resolve(it, p.accentPale) }
        if (list.size == 1) SolidColor(list[0]) else Brush.linearGradient(list)
    }

    val bgImage = remember(spec.id, spec.backgroundImage) {
        if (spec.backgroundImage.isBlank()) null else CardAssetCache.load(spec.id, spec.backgroundImage)
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(rootBrush, shape),
    ) {
        if (bgImage != null) {
            Image(
                bitmap = bgImage,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (spec.scrim.isNotBlank()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(colors.resolve(spec.scrim, Color.Transparent)),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = presetPadH(wv), vertical = presetPadV(wv)),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            spec.elements.forEach { el ->
                val childMod = if (el.weight > 0f) {
                    Modifier.weight(el.weight).fillMaxWidth()
                } else {
                    Modifier.fillMaxWidth()
                }
                PluginNode(el, data, colors, childMod, spec.id)
            }
        }
    }
}

/** 状态短文本（与桌面实体卡保持一致，但不拼单位，单位由 {unit} 单独提供）。 */
private fun pluginStateText(e: DisplayEntity): String = when (e.state) {
    "" -> "—"
    "on" -> "开"
    "off" -> "关"
    "open" -> "开"
    "opening" -> "开启中"
    "closed" -> "合"
    "closing" -> "关闭中"
    "locked" -> "上锁"
    "unlocked" -> "解锁"
    "locking" -> "上锁中"
    "unlocking" -> "解锁中"
    "jammed" -> "故障"
    "playing" -> "播放中"
    "paused" -> "已暂停"
    "idle" -> "空闲"
    "standby" -> "待机"
    "unavailable" -> "离线"
    "unknown" -> "未知"
    else -> e.state
}

private val ATTR_RE = Regex("\\{attr:([A-Za-z0-9_]+)\\}")

private fun resolveTemplate(template: String, data: PluginCardData): String {
    if (template.indexOf('{') < 0) return template
    var out = template
        .replace("{name}", data.name)
        .replace("{state}", data.state)
        .replace("{unit}", data.unit)
        .replace("{time}", data.time)
        .replace("{date}", data.date)
        .replace("{weekday}", data.weekday)
        .replace("{area}", data.area)
        .replace("{domain}", data.domain)
        .replace("{entity_id}", data.entityId)
    if (out.contains("{attr:")) {
        val e = data.entity
        out = ATTR_RE.replace(out) { m -> e?.let { attrString(it, m.groupValues[1]) }.orEmpty() }
    }
    return out
}

private fun boxAlignment(align: String, valign: String): Alignment {
    val h = when (align.trim().lowercase()) { "center" -> 'c'; "end" -> 'e'; else -> 's' }
    val v = when (valign.trim().lowercase()) { "start" -> 't'; "end" -> 'b'; else -> 'c' }
    return when ("$h$v") {
        "st" -> Alignment.TopStart
        "sc" -> Alignment.TopCenter
        "se" -> Alignment.TopEnd
        "ct" -> Alignment.CenterStart
        "cc" -> Alignment.Center
        "ce" -> Alignment.CenterEnd
        "et" -> Alignment.BottomStart
        "ec" -> Alignment.BottomCenter
        else -> Alignment.BottomEnd
    }
}

private fun Modifier.elementStyle(el: CardElement, colors: PluginColors, fallback: Color = Color.Transparent): Modifier {
    var m = this
    if (el.background.isNotEmpty()) {
        val list = el.background.map { colors.resolve(it, fallback) }
        val r = (el.radius ?: 0f).dp
        val shape = RoundedCornerShape(r)
        m = if (list.size == 1) m.background(list[0], shape) else m.background(Brush.linearGradient(list), shape)
    }
    if (el.padding > 0f) m = m.padding(el.padding.dp)
    return m
}

@Composable
private fun PluginNode(
    el: CardElement,
    data: PluginCardData,
    colors: PluginColors,
    modifier: Modifier = Modifier,
    pkgId: String = "",
) {
    when (el.type) {
        "row" -> {
            val st = modifier.elementStyle(el, colors)
            Row(
                modifier = st,
                horizontalArrangement = when (el.align) {
                    "center" -> Arrangement.Center
                    "end" -> Arrangement.End
                    "space_between" -> Arrangement.SpaceBetween
                    else -> Arrangement.Start
                },
                verticalAlignment = when (el.valign) {
                    "start" -> Alignment.Top
                    "end" -> Alignment.Bottom
                    else -> Alignment.CenterVertically
                },
            ) {
                if (el.children.isNotEmpty()) {
                    el.children.forEachIndexed { index, child ->
                        if (index > 0 && el.gap > 0f) Spacer(Modifier.width(el.gap.dp))
                        val cm = if (child.weight > 0f) Modifier.weight(child.weight) else Modifier
                        PluginNode(child, data, colors, cm, pkgId)
                    }
                }
            }
        }

        "column" -> {
            val st = modifier.elementStyle(el, colors)
            Column(
                modifier = st,
                verticalArrangement = when (el.align) {
                    "center" -> Arrangement.Center
                    "end" -> Arrangement.Bottom
                    "space_between" -> Arrangement.SpaceBetween
                    else -> Arrangement.Top
                },
                horizontalAlignment = when (el.valign) {
                    "center" -> Alignment.CenterHorizontally
                    "end" -> Alignment.End
                    else -> Alignment.Start
                },
            ) {
                if (el.children.isNotEmpty()) {
                    el.children.forEachIndexed { index, child ->
                        if (index > 0 && el.gap > 0f) Spacer(Modifier.height(el.gap.dp))
                        val cm = if (child.weight > 0f) Modifier.weight(child.weight) else Modifier
                        PluginNode(child, data, colors, cm, pkgId)
                    }
                }
            }
        }

        "box" -> {
            val st = modifier.elementStyle(el, colors)
            Box(modifier = st, contentAlignment = boxAlignment(el.align, el.valign)) {
                el.children.forEach { child ->
                    PluginNode(child, data, colors, Modifier, pkgId)
                }
            }
        }

        "text" -> {
            val st = modifier.elementStyle(el, colors)
            val txt = resolveTemplate(el.text, data)
            val fsize = if (el.size > 0f) el.size.sp else 14.sp
            val fw = when (el.fontWeight) {
                0, 400 -> FontWeight.Normal
                300 -> FontWeight.Light
                500 -> FontWeight.Medium
                600 -> FontWeight.SemiBold
                700 -> FontWeight.Bold
                else -> FontWeight(el.fontWeight.coerceIn(100, 900))
            }
            Text(
                text = txt,
                modifier = st,
                color = colors.resolve(el.color, colors.primary),
                fontSize = fsize,
                fontWeight = fw,
                fontFamily = DesignTokens.fontFamily,
                maxLines = el.maxLines.coerceIn(1, 4),
                overflow = TextOverflow.Ellipsis,
                textAlign = when (el.align) {
                    "center" -> TextAlign.Center
                    "end" -> TextAlign.End
                    else -> TextAlign.Start
                },
            )
        }

        "icon" -> {
            val sizeDp = (if (el.size > 0f) el.size else 20f).dp
            val st = modifier.elementStyle(el, colors, colors.accent)
            Box(modifier = st, contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = CardIcons.of(el.icon),
                    contentDescription = null,
                    tint = colors.resolve(el.color, colors.accent),
                    modifier = Modifier.size(sizeDp),
                )
            }
        }

        "image" -> {
            val st = modifier.elementStyle(el, colors)
            var m = st
            if (el.width > 0f) m = m.width(el.width.dp)
            if (el.height > 0f) m = m.height(el.height.dp)
            if (el.width <= 0f && el.height <= 0f && el.weight <= 0f) {
                m = m.size((if (el.size > 0f) el.size else 48f).dp)
            }
            val bmp = remember(pkgId, el.src) { CardAssetCache.load(pkgId, el.src) }
            Box(modifier = m, contentAlignment = Alignment.Center) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = when (el.fit) {
                            "contain" -> ContentScale.Fit
                            "fill" -> ContentScale.FillBounds
                            else -> ContentScale.Crop
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape((el.radius ?: 0f).dp)),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Widgets,
                        contentDescription = null,
                        tint = colors.muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        "progress" -> {
            val st = modifier.elementStyle(el, colors)
            val raw = if (el.value.isNotBlank()) resolveTemplate(el.value, data) else data.state
            val num = raw.trim().toFloatOrNull()
            val fraction = if (num == null) 0f else ((num - el.min) / (el.max - el.min)).coerceIn(0f, 1f)
            val barH = (if (el.height > 0f) el.height else 6f).dp
            val barShape = RoundedCornerShape(barH / 2)
            val fg = colors.resolve(el.color, colors.accent)
            Box(
                modifier = st
                    .height(barH)
                    .clip(barShape)
                    .background(colors.muted.copy(alpha = 0.22f)),
            ) {
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .clip(barShape)
                            .background(fg),
                    )
                }
            }
        }

        "divider" -> {
            val st = modifier.elementStyle(el, colors)
            val lineH = (if (el.height > 0f) el.height else 1f).dp
            Box(
                modifier = st
                    .fillMaxWidth()
                    .height(lineH)
                    .background(colors.resolve(el.color, colors.muted.copy(alpha = 0.25f))),
            )
        }

        "spacer" -> {
            val h = if (el.height > 0f) el.height.dp else 0.dp
            val w = if (el.size > 0f) el.size.dp else 0.dp
            Spacer(modifier.then(Modifier.height(h)).then(if (w > 0.dp) Modifier.width(w) else Modifier))
        }

        else -> {
            // 解析阶段已拦截未知类型；这里兜底渲染为一段文本，避免整卡空白。
            Text(
                text = resolveTemplate(el.text, data),
                modifier = modifier,
                color = colors.primary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 卡片包在桌面上的占位保险：包被删除后仍引用该 presetId 时显示提示而不是崩溃。 */
@Composable
fun PluginMissingCard(label: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val shape = RoundedCornerShape(t.radiusCard * wv.radiusScale.toFloat())
    Box(
        modifier = modifier.clip(shape).background(wv.bg ?: p.bgGlass1).padding(t.space2),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "${label.ifBlank { "卡片包" }} 已卸载",
            style = t.fontXS,
            color = p.textMid,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}