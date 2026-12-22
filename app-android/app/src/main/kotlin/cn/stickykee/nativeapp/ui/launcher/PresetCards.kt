package cn.stickykee.nativeapp.ui.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.ui.card.heaterKeysWithDefaults
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import cn.stickykee.nativeapp.common.theme.WidgetStyleSpec
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.im.avatarColor
import cn.stickykee.nativeapp.ui.im.weChatPalette
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import cn.stickykee.nativeapp.ui.theme.WidgetView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
// 用户状态卡（user_status）：头像 + 姓名 + 状态胶囊 + 信息槽位
// 槽位先留占位，后续按槽位分别配置实体（位置 / 状态 / 最近活动等）填数据。
// ---------------------------------------------------------------------------

/**
 * 人员卡片（user_status）：大头像 + 在线状态点 + 姓名/状态胶囊 + 位置与最近活动。
 * 头像优先级：用户资料里关联该实体的自定义头像（data URL）→ HA entity_picture（后端图片代理）→ 首字底色兜底。
 */
@Composable
internal fun PresetUserStatusCard(
    entity: DisplayEntity?,
    entities: Map<String, DisplayEntity>,
    now: Long,
    modifier: Modifier,
) {
    val c = shellColors()
    val bound = entity != null
    val name = entity?.let(::displayName) ?: "家庭成员"
    val state = entity?.state.orEmpty().lowercase()
    val domain = entity?.domain.orEmpty()
    // person / device_tracker 的在家判定只读 HA 原生 state（home）；
    // binary_sensor 是开关语义，on 才表示在家。
    val home = if (domain == "binary_sensor") state == "on" else state == "home"
    val available = bound && state !in setOf("unknown", "unavailable", "")
    val stateShort = when {
        entity == null -> "未绑定"
        state in setOf("unknown", "unavailable", "") -> "未知"
        home -> "在家"
        entity.domain == "binary_sensor" && state == "off" -> "外出"
        state == "not_home" || state == "away" -> "外出"
        else -> stateText(entity)
    }
    val pillFg = when {
        !bound || !available -> c.sub
        home -> c.ok
        else -> c.accent
    }
    val pillBg = when {
        !bound || !available -> c.glass2.copy(alpha = 0.62f)
        home -> c.ok.copy(alpha = 0.18f)
        else -> c.accent.copy(alpha = 0.14f)
    }
    // 位置：优先 HA 区域 / 定位器地理地址（解析到区县或区域名），再回退到 location_name 与
    // 在家/外出推断；实体不可用时不再展示过期坐标推断，避免误导。
    // 位置只取区域/地理地址，不解析电量与信号（人员卡不展示这两项）。
    val area = remember(entity?.entityId, entity?.state, entity?.lastUpdated, entities) {
        entity?.let { resolveArea(it, entities) }
    }
    val location = when {
        entity == null || !available -> "—"
        !area.isNullOrBlank() -> area!!.take(4)
        !strAttr(entity, "location_name").isNullOrBlank() ->
            shortAreaName(strAttr(entity, "location_name")!!).take(4).ifBlank { "已定位" }
        home -> "家中"
        domain == "binary_sensor" || state == "not_home" || state == "away" -> "外出中"
        else -> entity.state.trim().take(4).ifBlank { "—" }
    }
    val lastActive = remember(entity?.lastUpdated, now) {
        relativeUpdated(entity?.lastUpdated.orEmpty(), now)
    }

    PresetCardShell(modifier, padH = 14.dp, padV = 10.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserStatusAvatar(entity, name, home, available, c, size = 46.dp)
            Column(
                modifier = Modifier
                    .padding(start = 10.dp)
                    .weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    name,
                    style = DesignTokens.fontMD.copy(fontWeight = FontWeight.SemiBold, color = c.text),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(pillBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(pillFg),
                    )
                    Text(
                        stateShort,
                        modifier = Modifier.padding(start = 4.dp),
                        style = DesignTokens.fontXS.copy(fontWeight = FontWeight.Medium, color = pillFg),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            UserStatusInfoTile("位置", location, c, Modifier.weight(1f))
            UserStatusInfoTile("最近更新", lastActive, c, Modifier.weight(1f))
        }
    }
}

/** 将 HA RFC3339 时间戳转成「刚刚 / N分钟前 / N小时前 / 昨天 / N天前 / MM-dd」。 */
private fun relativeUpdated(raw: String, now: Long): String {
    val s = raw.trim()
    if (s.isBlank()) return "—"
    val ts = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        .recoverCatching { java.time.Instant.parse(s).toEpochMilli() }
        .recoverCatching {
            java.time.LocalDateTime.parse(s.take(19))
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        .getOrNull() ?: return "—"
    val diff = now - ts
    if (diff < 60_000L) return "刚刚"
    val minutes = diff / 60_000L
    return when {
        minutes < 60L -> if (minutes < 10L) "${minutes}分钟前" else "${minutes}分前"
        minutes < 24L * 60L -> {
            val h = minutes / 60L
            if (h < 10L) "${h}小时前" else "${h}时前"
        }
        minutes < 48L * 60L -> "昨天"
        minutes < 7L * 24L * 60L -> "${minutes / (24L * 60L)}天前"
        else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
    }
}

@Composable
private fun UserStatusAvatar(
    entity: DisplayEntity?,
    name: String,
    home: Boolean,
    available: Boolean,
    c: ShellColors,
    size: Dp,
) {
    val entityId = entity?.entityId.orEmpty()
    val avatars by AvatarRepository.avatars.collectAsState()
    val linkedAvatar = remember(entityId, avatars) {
        if (entityId.isBlank()) "" else AvatarRepository.avatarForEntity(entityId)
    }
    var bitmap by remember(entityId, linkedAvatar) {
        mutableStateOf(
            when {
                linkedAvatar.isNotEmpty() -> AvatarRepository.decodeIfCached(linkedAvatar)
                entityId.isNotEmpty() -> AvatarRepository.cachedEntityPicture(entityId)
                else -> null
            }
        )
    }
    LaunchedEffect(entityId, linkedAvatar) {
        // 关联了账号头像用自定义头像，否则拉 HA 的 entity_picture；失败/未绑定显示首字或人形图标。
        val loaded = withContext(Dispatchers.IO) {
            when {
                linkedAvatar.isNotEmpty() -> AvatarRepository.decode(linkedAvatar)
                entityId.isNotEmpty() -> AvatarRepository.loadEntityPicture(entityId)
                else -> null
            }
        }
        bitmap = loaded
    }

    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(c.plate),
            contentAlignment = Alignment.Center,
        ) {
            val bm = bitmap
            when {
                bm != null -> Image(
                    bitmap = bm.asImageBitmap(),
                    contentDescription = "$name 头像",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                entity != null -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(avatarColor(entityId.ifBlank { name }, weChatPalette())),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name.trim().take(1).ifEmpty { "人" },
                        style = DesignTokens.fontMD.copy(fontWeight = FontWeight.SemiBold, color = Color.White),
                        maxLines = 1,
                    )
                }
                else -> Icon(
                    Icons.Outlined.Person,
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(size * 0.46f),
                )
            }
        }
        // 头像外圈：在家用主题 ok 色高亮，外出用强调色描边，离线/未知弱化
        val ringColor = when {
            entity == null || !available -> c.sub.copy(alpha = 0.35f)
            home -> c.ok.copy(alpha = 0.80f)
            else -> c.accent.copy(alpha = 0.55f)
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .border(1.8.dp, ringColor, CircleShape),
        )
        // 右下角在线/在家状态点
        if (entity != null) {
            val dotColor = when {
                !available -> c.sub.copy(alpha = 0.55f)
                home -> c.ok
                else -> c.accent
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(size * 0.28f)
                    .clip(CircleShape)
                    .background(c.plate)
                    .padding(size * 0.045f)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
    }
}

@Composable
private fun UserStatusInfoTile(
    label: String,
    value: String,
    c: ShellColors,
    modifier: Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(c.glass2.copy(alpha = 0.50f))
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = DesignTokens.fontXS.copy(color = c.sub),
            maxLines = 1,
        )
        Text(
            value,
            modifier = Modifier.padding(top = 1.dp),
            style = DesignTokens.fontXS.copy(fontWeight = FontWeight.Medium, color = c.text),
            maxLines = 1,
        )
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

/** 场景对应 Material 天气图标（与天幕场景一致）。 */
private fun wxIcon(scene: WxScene): androidx.compose.ui.graphics.vector.ImageVector = when (scene) {
    WxScene.SUNNY -> Icons.Outlined.WbSunny
    WxScene.NIGHT -> Icons.Outlined.NightsStay
    WxScene.PARTLY -> Icons.Outlined.WbCloudy
    WxScene.CLOUDY -> Icons.Outlined.CloudQueue
    WxScene.RAIN -> Icons.Outlined.Cloud
    WxScene.SNOW -> Icons.Outlined.AcUnit
    WxScene.THUNDER -> Icons.Outlined.Thunderstorm
    WxScene.FOG -> Icons.Outlined.CloudQueue
}


// ---------------------------------------------------------------------------
// 天气动画引擎：移植自 web-weather（https://weather.anhejin.cn / greywen/web-weather）
//  - 云层：三层真实云纹理（assets/weather/clouds_1..3.png）按全景式 repeat-x 视差滚动，
//    透明度随云量变化（对齐 CloudOverlay.tsx 的 LAYERS / CSS opacity 规则）
//  - 太阳：大范围柔光 + 暖黄日盘 + 沿「太阳→屏幕中心」连线的镜头光斑 + 地平线暖光
//    （对齐 WeatherCanvas.tsx 的 SunEffect），太阳位置随本机时间在天空划过
//  - 雨：分档透明度的斜向雨丝 + 落到底部时溅起的水花粒子池
//  - 雷暴：递归分叉闪电（亮芯 + 外晕两遍绘制）+ 全屏闪白
//  - 雪：带横向摆动与风漂的雪花 + 底部积雪堆（随时间极慢融化）
//  - 雾：灰雾蒙版 + 多层缓慢横移的柔光雾团
// 维持既有约束：不跟随主题强调色（太阳/云均为固定自然色系），云与粒子明暗主题各一套协调参数。
// ---------------------------------------------------------------------------

/** 天气贴图加载缓存：assets/weather/<name>.png → ImageBitmap（缺失时返回 null，自动降级为无云纹理）。 */
private object WxCloudAssets {
    private val cache = HashMap<String, ImageBitmap>()

    fun get(context: Context, name: String): ImageBitmap? {
        cache[name]?.let { return it }
        val bytes = runCatching { context.assets.open("weather/$name.png").use { it.readBytes() } }.getOrNull()
            ?: return null
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        val img = bmp.asImageBitmap()
        cache[name] = img
        return img
    }
}

/**
 * 天气粒子状态机（全部使用归一化坐标：x ∈ 卡片宽、y ∈ 卡片高，速度单位为「每秒跨越多少个卡片高/宽」）。
 * 由 [WeatherSky] 的 ~30fps 帧循环调用 [advance] 推进；渲染时按实际像素宽高换算，适配任意卡片尺寸/分辨率。
 */
private class WxWeatherState {
    private val rnd = java.util.Random(20261216L)
    private var inited = false

    // ---- 雨 ----
    val rainN = 46
    val rainX = FloatArray(rainN)
    val rainY = FloatArray(rainN)
    val rainSpd = FloatArray(rainN)
    val rainLen = FloatArray(rainN)
    val rainOp = FloatArray(rainN)

    // ---- 雨溅水花粒子池 ----
    val splashX = FloatArray(28)
    val splashY = FloatArray(28)
    val splashVx = FloatArray(28)
    val splashVy = FloatArray(28)
    val splashLife = FloatArray(28)
    var splashCount = 0

    // ---- 雪 ----
    val snowN = 34
    val snowX = FloatArray(snowN)
    val snowY = FloatArray(snowN)
    val snowR = FloatArray(snowN)
    val snowSpd = FloatArray(snowN)
    val snowDrift = FloatArray(snowN)
    val snowAngle = FloatArray(snowN)
    val snowOp = FloatArray(snowN)

    // ---- 积雪堆 ----
    val pileX = FloatArray(72)
    val pileS = FloatArray(72)
    val pileLife = FloatArray(72)
    var pileCount = 0

    // ---- 闪电 ----
    var flash = 0f
    var boltLife = 0f
    var boltTimer = 1.6f
    val bolts = ArrayList<FloatArray>()

    private fun ensureInit() {
        if (inited) return
        inited = true
        for (i in 0 until rainN) resetRain(i, initial = true)
        for (i in 0 until snowN) {
            snowX[i] = rnd.nextFloat()
            snowY[i] = rnd.nextFloat()
            snowR[i] = 0.0045f + rnd.nextFloat() * 0.0080f
            snowSpd[i] = 0.045f + rnd.nextFloat() * 0.065f
            snowDrift[i] = (rnd.nextFloat() - 0.5f) * 0.030f
            snowAngle[i] = rnd.nextFloat() * 6.283f
            snowOp[i] = 0.25f + rnd.nextFloat() * 0.60f
        }
    }

    private fun resetRain(i: Int, initial: Boolean) {
        rainX[i] = if (initial) rnd.nextFloat() else rnd.nextFloat() * 1.20f - 0.10f
        rainY[i] = if (initial) rnd.nextFloat() else -(rnd.nextFloat() * 0.12f + 0.02f)
        rainSpd[i] = 0.60f + rnd.nextFloat() * 0.55f
        rainLen[i] = 0.070f + rnd.nextFloat() * 0.090f
        rainOp[i] = 0.12f + rnd.nextFloat() * 0.40f
    }

    private fun spawnSplash(x: Float, y: Float) {
        if (splashCount >= 28) return
        val i = splashCount++
        splashX[i] = x
        splashY[i] = y
        splashVx[i] = (rnd.nextFloat() - 0.5f) * 0.14f
        splashVy[i] = -(0.12f + rnd.nextFloat() * 0.10f)
        splashLife[i] = 1f
    }

    private fun resetSnow(i: Int) {
        snowX[i] = rnd.nextFloat()
        snowY[i] = -(0.02f + rnd.nextFloat() * 0.04f)
        snowR[i] = 0.0045f + rnd.nextFloat() * 0.0080f
        snowSpd[i] = 0.045f + rnd.nextFloat() * 0.065f
        snowDrift[i] = (rnd.nextFloat() - 0.5f) * 0.030f
        snowOp[i] = 0.25f + rnd.nextFloat() * 0.60f
    }

    private fun addPile(x: Float) {
        if (pileCount >= pileX.size) {
            for (j in 0 until pileX.size - 1) {
                pileX[j] = pileX[j + 1]
                pileS[j] = pileS[j + 1]
                pileLife[j] = pileLife[j + 1]
            }
            pileCount = pileX.size - 1
        }
        val j = pileCount++
        pileX[j] = x.coerceIn(0f, 1f)
        pileS[j] = 0.010f + rnd.nextFloat() * 0.008f
        pileLife[j] = 1f
    }

    fun advance(dt: Float, scene: WxScene) {
        ensureInit()
        if (dt <= 0f) return
        when (scene) {
            WxScene.RAIN -> updateRain(dt)
            WxScene.THUNDER -> {
                updateRain(dt)
                updateLightning(dt)
            }
            WxScene.SNOW -> updateSnow(dt)
            else -> Unit
        }
    }

    private fun updateRain(dt: Float) {
        val ground = 0.86f
        for (i in 0 until rainN) {
            val before = rainY[i]
            rainY[i] += rainSpd[i] * dt
            rainX[i] -= 0.045f * dt
            if (before <= ground && rainY[i] > ground) {
                spawnSplash(rainX[i], ground)
                resetRain(i, initial = false)
            } else if (rainY[i] > 1.12f || rainX[i] < -0.15f) {
                resetRain(i, initial = false)
            }
        }
        var i = 0
        while (i < splashCount) {
            splashVy[i] += 0.85f * dt
            splashX[i] += splashVx[i] * dt
            splashY[i] += splashVy[i] * dt
            splashLife[i] -= dt * 2.9f
            if (splashLife[i] <= 0f) {
                val last = splashCount - 1
                if (i < last) {
                    splashX[i] = splashX[last]
                    splashY[i] = splashY[last]
                    splashVx[i] = splashVx[last]
                    splashVy[i] = splashVy[last]
                    splashLife[i] = splashLife[last]
                }
                splashCount--
            } else {
                i++
            }
        }
    }

    private fun updateSnow(dt: Float) {
        val ground = 0.935f
        for (i in 0 until snowN) {
            snowAngle[i] += dt * 2.2f
            snowY[i] += snowSpd[i] * dt
            snowX[i] += (snowDrift[i] + kotlin.math.sin(snowAngle[i]) * 0.05f) * dt
            if (snowY[i] >= ground) {
                addPile(snowX[i])
                resetSnow(i)
            } else if (snowX[i] < -0.05f) {
                snowX[i] = 1.05f
            } else if (snowX[i] > 1.05f) {
                snowX[i] = -0.05f
            }
        }
        // 积雪极缓慢消融，保持时间久了不糊成一条白边
        var j = 0
        while (j < pileCount) {
            pileLife[j] -= dt * 0.0012f
            if (pileLife[j] <= 0f) {
                val last = pileCount - 1
                if (j < last) {
                    pileX[j] = pileX[last]
                    pileS[j] = pileS[last]
                    pileLife[j] = pileLife[last]
                }
                pileCount--
            } else {
                j++
            }
        }
    }

    private fun updateLightning(dt: Float) {
        if (boltLife > 0f) boltLife -= dt
        if (flash > 0f) flash = (flash - dt * 2.8f).coerceAtLeast(0f)
        boltTimer -= dt
        if (boltTimer <= 0f && boltLife <= 0f) {
            boltTimer = 3.2f + rnd.nextFloat() * 3.2f
            boltLife = 0.30f
            flash = 0.85f
            bolts.clear()
            val main = buildBolt(0.15f + rnd.nextFloat() * 0.70f, 0f, 0.88f, 0.12f)
            bolts.add(main)
            val n = main.size / 2
            if (n > 4) {
                repeat(2) {
                    if (rnd.nextFloat() < 0.75f) {
                        val idx = 2 + rnd.nextInt(n - 3)
                        val bx = main[idx * 2]
                        val by = main[idx * 2 + 1]
                        bolts.add(buildBolt(bx, by, (by + 0.18f + rnd.nextFloat() * 0.20f).coerceAtMost(0.88f), 0.09f))
                    }
                }
            }
        }
    }

    private fun buildBolt(startX: Float, startY: Float, endY: Float, maxOff: Float): FloatArray {
        val pts = ArrayList<Float>()
        var x = startX
        var y = startY
        pts.add(x)
        pts.add(y)
        while (y < endY) {
            y = (y + 0.06f + rnd.nextFloat() * 0.07f).coerceAtMost(endY)
            x += (rnd.nextFloat() - 0.5f) * maxOff
            pts.add(x)
            pts.add(y)
        }
        return pts.toFloatArray()
    }
}

@Composable
private fun WeatherSky(
    scene: WxScene,
    modifier: Modifier,
    fore: Color,
    darkBase: Boolean,
    baseBrush: Brush,
) {
    val context = LocalContext.current
    // 图层顺序：clouds_1（深色厚重云体垫底）→ clouds_2（白色受光云顶叠在其上，形成明暗体积）→ clouds_3（高层细碎云丝）
    val cloudImgs = remember {
        listOf("clouds_1", "clouds_2", "clouds_3").map { WxCloudAssets.get(context.applicationContext, it) }
    }
    val state = remember { WxWeatherState() }

    val clock = remember { mutableStateOf(0L) }
    // 本机时间（小时，含分钟小数）：帧循环里每分钟刷新一次，太阳位置与昼夜判定随真实时间实时推进
    val hourState = remember {
        mutableStateOf(Calendar.getInstance().let { c -> c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f })
    }
    // 帧循环自驱（桌面每秒只重组一次，事件式动画取不到中间帧），限流到 ~30fps 控制功耗
    LaunchedEffect(scene) {
        var lastNs = 0L
        var lastBucket = -1L
        var lastMinute = -1L
        while (true) {
            val ns = withFrameNanos { it }
            val bucket = ns / 33_000_000L
            if (bucket != lastBucket) {
                val dt = if (lastNs == 0L) 0f else ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.08f)
                lastNs = ns
                lastBucket = bucket
                state.advance(dt, scene)
                clock.value = ns / 1_000_000L
                val minute = System.currentTimeMillis() / 60_000L
                if (minute != lastMinute) {
                    lastMinute = minute
                    val c = Calendar.getInstance()
                    hourState.value = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
                }
            }
        }
    }

    // 太阳位置/昼夜判定取本机时间（与参照站一致：6:00 日出 → 18:00 日落）
    val hour = hourState.value
    val isDay = hour in 6f..18f
    val dayScene = scene == WxScene.SUNNY || scene == WxScene.PARTLY
    val showSun = dayScene && isDay
    val showNightSky = scene == WxScene.NIGHT || (dayScene && !isDay)
    val cover = when (scene) {
        WxScene.CLOUDY -> 0.90f
        WxScene.RAIN -> 0.95f
        WxScene.THUNDER -> 1.00f
        WxScene.SNOW -> 0.85f
        WxScene.FOG -> 0.55f
        WxScene.PARTLY -> if (isDay) 0.45f else 0.55f
        WxScene.NIGHT -> 0.25f
        WxScene.SUNNY -> if (isDay) 0f else 0.22f
    }

    val seed = remember { java.util.Random(20261213L) }
    val stars = remember { List(26) { floatArrayOf(seed.nextFloat(), seed.nextFloat() * 0.62f, seed.nextFloat() * 6.28f) } }

    Canvas(modifier) {
        val t = clock.value / 1000f
        val w = size.width
        val h = size.height

        // 主题卡片基底：与其它卡片同一套渐变，保证任何主题下材质、色调一致
        drawRect(baseBrush)

        // 阴雨/多云氛围：先压一层极轻的冷灰，让云层有“天色”可依附
        if (scene == WxScene.CLOUDY || scene == WxScene.RAIN || scene == WxScene.THUNDER) {
            val veil = if (darkBase) Color(0xFF0B1420) else Color(0xFF8EA3BC)
            drawRect(veil.copy(alpha = if (darkBase) 0.18f else 0.10f))
        }

        // 夜空：星点 + 月亮（月亮取前景色，与主题文字同色）
        if (showNightSky) {
            stars.forEach { s ->
                val a = 0.25f + 0.55f * ((kotlin.math.sin(t * 1.5f + s[2]) + 1f) / 2f)
                drawCircle(fore.copy(alpha = a * if (scene == WxScene.NIGHT) 1f else 0.7f), radius = 1.1.dp.toPx(), center = Offset(s[0] * w, s[1] * h))
            }
            drawMoon(Offset(w * 0.76f, h * 0.22f), 11.dp.toPx(), t, fore)
        }

        // 太阳（web-weather SunEffect）：柔光 + 暖黄日盘 + 镜头光斑 + 底部地平线暖光
        if (showSun) drawWebSun(t, w, h, hour)

        // 真实云纹理层：随云量决定透明度，三层不同速度视差滚动
        if (cover > 0.01f) drawCloudLayers(cloudImgs, t, w, h, cover, darkBase)

        when (scene) {
            WxScene.FOG -> drawWebFog(t, w, h)
            WxScene.RAIN -> drawWebRain(state, w, h, darkBase)
            WxScene.THUNDER -> {
                drawWebRain(state, w, h, darkBase)
                drawWebLightning(state, w, h, darkBase)
            }
            WxScene.SNOW -> drawWebSnow(state, w, h, darkBase)
            else -> Unit
        }
    }
}

/** 参照站 SunEffect：太阳随本机时间划弧（6:00→18:00），固定暖色系，不取主题色。 */
private fun DrawScope.drawWebSun(t: Float, w: Float, h: Float, hour: Float) {
    val progress = ((hour - 6f) / 12f).coerceIn(0f, 1f)
    val sunX = w * (0.10f + progress * 0.80f)
    val e = kotlin.math.abs(progress - 0.5f) * 2f
    val sunY = h * 0.15f + (e * e) * (h * 0.30f)
    val cycle = kotlin.math.sin(progress * Math.PI.toFloat()) * 0.7f + 0.3f
    val intensity = (cycle * (0.9f + 0.05f * kotlin.math.sin(t * 0.9f))).coerceIn(0f, 1f)

    // 1) 大范围柔光：先叠一层普通混合的暖色光晕（浅色底也能看到暖光），再叠 screen 提亮的白色强光
    val haloR = minOf(w, h) * 0.30f
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color(0xFFFFE7A0).copy(alpha = 0.38f * intensity),
                0.45f to Color(0xFFFFD978).copy(alpha = 0.14f * intensity),
                1.00f to Color.Transparent,
            ),
            center = Offset(sunX, sunY), radius = haloR,
        ),
        radius = haloR, center = Offset(sunX, sunY),
    )
    val glowR = maxOf(w, h) * (0.42f + intensity * 0.36f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color.White.copy(alpha = 0.58f * intensity),
                0.10f to Color.White.copy(alpha = 0.18f * intensity),
                0.50f to Color.White.copy(alpha = 0.05f * intensity),
                1.00f to Color.Transparent,
            ),
            center = Offset(sunX, sunY), radius = glowR,
        ),
        radius = glowR, center = Offset(sunX, sunY),
        blendMode = BlendMode.Screen,
    )

    // 2) 暖黄日盘（固定暖色 #FFFDF2 → #F5D35A → #FFBE3A，任何主题下都不会变绿/变主题色）
    val coreR = minOf(w, h) * 0.074f
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to Color(0xFFFFFDF3).copy(alpha = 0.99f),
                0.34f to Color(0xFFFFF0B8).copy(alpha = 0.97f),
                0.68f to Color(0xFFFFD65A).copy(alpha = 0.88f),
                0.90f to Color(0xFFFFBE3A).copy(alpha = 0.42f),
                1.00f to Color(0xFFFFB52E).copy(alpha = 0f),
            ),
            center = Offset(sunX, sunY), radius = coreR * 1.5f,
        ),
        radius = coreR * 1.5f, center = Offset(sunX, sunY),
    )

    // 3) 镜头光斑：沿 太阳 → 屏幕中心 → 对侧 的连线分布（screen 混合，低透明度）
    val cx = w / 2f
    val cy = h / 2f
    val flareScale = w / 420f
    val flares = arrayOf(
        floatArrayOf(-0.2f, 60f, 0.060f),
        floatArrayOf(0.4f, 30f, 0.035f),
        floatArrayOf(1.0f, 80f, 0.080f),
        floatArrayOf(1.5f, 50f, 0.080f),
        floatArrayOf(2.0f, 100f, 0.100f),
    )
    val flareColors = arrayOf(
        Color(255, 255, 255), Color(200, 240, 255), Color(255, 245, 220), Color(255, 250, 230), Color(255, 240, 200),
    )
    for (i in flares.indices) {
        val f = flares[i]
        val fx = cx + (cx - sunX) * f[0]
        val fy = cy + (cy - sunY) * f[0]
        val op = (f[2] * (0.7f + intensity * 0.3f)).coerceAtMost(0.12f)
        val r = f[1] * (0.9f + intensity * 0.1f) * flareScale
        drawCircle(
            color = flareColors[i].copy(alpha = op),
            radius = r, center = Offset(fx, fy),
            blendMode = BlendMode.Screen,
        )
    }

    // 4) 底部地平线暖光：水平拉长的暖白光斑，横向位置跟随太阳投影
    val baseR = w * 0.15f * (0.6f + intensity * 0.4f)
    withTransform({
        translate(sunX, h * 0.985f)
        scale(2.5f, 0.32f, pivot = Offset.Zero)
    }) {
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = 0.32f * intensity),
                    0.35f to Color(255, 250, 230).copy(alpha = 0.11f * intensity),
                    1.00f to Color.Transparent,
                ),
                center = Offset.Zero, radius = baseR,
            ),
            radius = baseR, center = Offset.Zero,
            blendMode = BlendMode.Screen,
        )
    }
}

/**
 * 云纹理图层滚动（对齐 CloudOverlay.tsx / globals.css）：
 *  layer1 clouds_2（白、高层柔云，20s 一整幅）
 *  layer2 clouds_1（深色厚重云体，15s 一整幅）
 *  layer3 clouds_3（细碎云丝，17s 一整幅）
 * 有效透明度 = 容器透明度(0.08+cover*0.35) × 层透明度(基准+cover*k) × 主题增亮系数。
 */
private fun DrawScope.drawCloudLayers(
    imgs: List<ImageBitmap?>,
    t: Float, w: Float, h: Float, cover: Float, darkBase: Boolean,
) {
    val container = 0.08f + cover * 0.35f
    val boost = if (darkBase) 2.05f else 2.05f

    // 层1：厚重云体垫底（浅色主题染成自然石板蓝灰，避免纯黑生硬；深色主题提亮避免隐进深底）
    drawCloudLayer(
        img = imgs.getOrNull(0), w = w, h = h, t = t,
        tileH = h * 1.0f, top = -h * 0.03f, duration = 15f,
        alpha = ((0.05f + cover * 0.20f) * container * boost * (if (darkBase) 1.45f else 2.00f)).coerceAtMost(0.9f),
        tint = if (darkBase) Color(0xFF7C90AB) else Color(0xFF60758F),
    )
    // 层2：白色受光云顶（叠在深色云体上形成明暗层次，慢速视差）
    drawCloudLayer(
        img = imgs.getOrNull(1), w = w, h = h, t = t,
        tileH = h * 0.98f, top = -h * 0.02f, duration = 20f,
        alpha = ((0.04f + cover * 0.18f) * container * boost * (if (darkBase) 1.75f else 1.55f)).coerceAtMost(0.9f),
        tint = null,
    )
    // 层3：细碎云丝
    drawCloudLayer(
        img = imgs.getOrNull(2), w = w, h = h, t = t,
        tileH = h * 0.85f, top = -h * 0.02f, duration = 17f,
        alpha = ((0.04f + cover * 0.15f) * container * boost * (if (darkBase) 1.35f else 1.15f)).coerceAtMost(0.9f),
        tint = if (darkBase) Color(0xFFA2B6CF) else null,
    )
}

private fun DrawScope.drawCloudLayer(
    img: ImageBitmap?, w: Float, h: Float, t: Float,
    tileH: Float, top: Float, duration: Float, alpha: Float, tint: Color?,
) {
    if (img == null || alpha <= 0.004f) return
    val tileW = tileH * img.width / img.height
    // 整数宽度平铺：避免非整数步进在瓦片交界处留下 1px 缝隙/重叠线
    val dw = tileW.toInt().coerceAtLeast(1)
    val shift = ((((t / duration) % 1f + 1f) % 1f) * dw).toInt()
    val filter = tint?.let { ColorFilter.tint(it, BlendMode.SrcIn) }
    val dh = tileH.toInt().coerceAtLeast(1)
    val topPx = top.toInt()
    clipRect(0f, 0f, w, h) {
        var x = -shift
        while (x < w) {
            drawImage(
                image = img,
                dstOffset = androidx.compose.ui.unit.IntOffset(x, topPx),
                dstSize = androidx.compose.ui.unit.IntSize(dw, dh),
                alpha = alpha,
                colorFilter = filter,
                filterQuality = FilterQuality.Low,
            )
            x += dw
        }
    }
}

/** 雨：斜向雨丝（按落点前后顺序分层）+ 底部溅起的水花小点。 */
private fun DrawScope.drawWebRain(state: WxWeatherState, w: Float, h: Float, darkBase: Boolean) {
    val dropBase = if (darkBase) Color(180, 200, 235) else Color(110, 133, 168)
    val slantPx = w * 0.045f
    val stroke = 1.1.dp.toPx()
    for (i in 0 until state.rainN) {
        val x = state.rainX[i] * w
        val y = state.rainY[i] * h
        val len = state.rainLen[i] * h
        val a = (state.rainOp[i] * if (darkBase) 0.95f else 1.15f).coerceAtMost(0.65f)
        drawLine(
            color = dropBase.copy(alpha = a),
            start = Offset(x, y),
            end = Offset(x - slantPx, y + len),
            strokeWidth = stroke,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
    val splashColor = if (darkBase) Color(200, 220, 255) else Color(126, 150, 184)
    for (i in 0 until state.splashCount) {
        val life = state.splashLife[i].coerceIn(0f, 1f)
        drawCircle(
            color = splashColor.copy(alpha = 0.20f + 0.45f * life),
            radius = 1.0.dp.toPx(),
            center = Offset(state.splashX[i] * w, state.splashY[i] * h),
        )
    }
}

/** 雪：缓慢飘落的雪花 + 底部逐片堆积的积雪小丘。 */
private fun DrawScope.drawWebSnow(state: WxWeatherState, w: Float, h: Float, darkBase: Boolean) {
    val groundY = 0.935f * h
    val pileColor = if (darkBase) Color(244, 250, 255) else Color(206, 222, 240)
    for (j in 0 until state.pileCount) {
        val life = state.pileLife[j].coerceIn(0f, 1f)
        val s = state.pileS[j] * h * (0.55f + 0.45f * life)
        val cx = state.pileX[j] * w
        drawOval(
            color = pileColor.copy(alpha = (if (darkBase) 0.85f else 0.52f) * life),
            topLeft = Offset(cx - s * 1.1f, groundY - s * 0.55f),
            size = Size(s * 2.2f, s * 1.1f),
        )
    }
    val flakeColor = if (darkBase) Color.White else Color(148, 172, 202)
    for (i in 0 until state.snowN) {
        drawCircle(
            color = flakeColor.copy(alpha = state.snowOp[i] * (if (darkBase) 0.95f else 0.80f)),
            radius = state.snowR[i] * h,
            center = Offset(state.snowX[i] * w, state.snowY[i] * h),
        )
    }
}

/** 雷暴：分叉闪电（外晕 + 亮芯两遍）+ 全屏闪白。 */
private fun DrawScope.drawWebLightning(state: WxWeatherState, w: Float, h: Float, darkBase: Boolean) {
    val a = (state.boltLife / 0.30f).coerceIn(0f, 1f)
    if (a > 0.01f) {
        state.bolts.forEach { pts ->
            if (pts.size >= 4) {
                val path = Path()
                path.moveTo(pts[0] * w, pts[1] * h)
                var i = 2
                while (i + 1 < pts.size) {
                    path.lineTo(pts[i] * w, pts[i + 1] * h)
                    i += 2
                }
                drawPath(
                    path = path,
                    color = (if (darkBase) Color(191, 216, 255) else Color(86, 126, 186)).copy(alpha = (if (darkBase) 0.38f else 0.42f) * a),
                    style = Stroke(width = (if (darkBase) 3.4.dp else 4.2.dp).toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                )
                drawPath(
                    path = path,
                    color = Color.White.copy(alpha = 0.95f * a),
                    style = Stroke(width = 1.1.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                )
            }
        }
    }
    if (state.flash > 0.01f) {
        drawRect(Color.White.copy(alpha = (state.flash * 0.55f).coerceAtMost(0.55f)))
    }
}

/** 雾：整体灰雾蒙版 + 多层横向缓慢漂移的柔光雾团。 */
private fun DrawScope.drawWebFog(t: Float, w: Float, h: Float) {
    drawRect(Color(180, 195, 210).copy(alpha = 0.20f))
    for (i in 0 until 5) {
        val y = h * (0.24f + i * 0.15f)
        val speed = 0.020f + i * 0.007f
        val phase = ((t * speed + i * 0.23f) % 1.5f) - 0.25f
        val cx = phase * w
        val rx = w * 0.44f
        val ry = h * 0.17f
        val edge = (1f - kotlin.math.abs(phase - 0.5f)).coerceIn(0f, 1f)
        drawOval(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0f to Color(236, 243, 249).copy(alpha = 0.50f * edge),
                    0.55f to Color(225, 235, 243).copy(alpha = 0.22f * edge),
                    1f to Color.Transparent,
                ),
                center = Offset(cx, y), radius = rx,
            ),
            topLeft = Offset(cx - rx, y - ry),
            size = Size(rx * 2f, ry * 2f),
        )
    }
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
    // 天幕云/日/月/粒子为原生绘制，太阳固定暖黄，云取中性白/灰，整卡与其它卡片同一套材质。
    val fore = wv.text ?: p.textHi
    val darkBase = p.bgBase.isDarkBase()
    val baseBrush = Brush.linearGradient(listOf(wv.bg ?: p.cardBg, p.bgGlass2))

    Box(modifier.clip(shape)) {
        WeatherSky(scene, Modifier.matchParentSize(), fore, darkBase, baseBrush)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            // 顶部：定位 + 城市名
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Outlined.Place, contentDescription = null, tint = fore.copy(alpha = 0.82f), modifier = Modifier.size(11.dp))
                Text(
                    cityName(w),
                    style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = fore.copy(alpha = 0.92f)),
                    maxLines = 1,
                )
            }

            if (w == null) {
                Spacer(Modifier.weight(1f))
                Text("暂无天气数据", style = t.fontMD.copy(color = fore.copy(alpha = 0.9f)))
                return@Column
            }

            val temp = numAttr(w, "temperature") ?: w.state.toDoubleOrNull()
            val condition = weatherCond(w.state)
            val hum = numAttr(w, "humidity")
            val wind = numAttr(w, "wind_speed")
            val feels = numAttr(w, "apparent_temperature") ?: numAttr(w, "feels_like") ?: temp
            val high = numAttr(w, "temperature_high") ?: numAttr(w, "forecast_high")
            val low = numAttr(w, "temperature_low") ?: numAttr(w, "forecast_low")
            val pressure = numAttr(w, "pressure")

            Spacer(Modifier.weight(1f))

            // 主温区：左侧实心大温度，右侧状况图标 + 文案
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        temp?.toInt()?.toString() ?: "—",
                        style = t.fontXL.copy(
                            fontSize = 40.sp,
                            lineHeight = 42.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = fore.copy(alpha = 0.95f),
                        ),
                    )
                    Text(
                        "°",
                        style = t.fontXL.copy(fontSize = 20.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium, color = fore.copy(alpha = 0.88f)),
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Bottom) {
                    Icon(wxIcon(scene), contentDescription = condition, tint = fore.copy(alpha = 0.9f), modifier = Modifier.size(18.dp))
                    Text(condition, style = t.fontSM.copy(fontWeight = FontWeight.Medium, color = fore.copy(alpha = 0.92f)), maxLines = 1)
                }
            }

            // 高低温副行（有数据才显示）
            if (high != null || low != null) {
                Text(
                    "最高 ${high?.toInt() ?: "—"}°  最低 ${low?.toInt() ?: "—"}°",
                    style = t.fontXS.copy(color = fore.copy(alpha = 0.72f)),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }

            Spacer(Modifier.weight(1f))

            // 底部指标：四列平铺，无底色小块
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WxMetaCell("湿度", hum?.let { "${it.toInt()}%" } ?: "—", Modifier.weight(1f), fore)
                WxMetaCell("风速", wind?.let { it.toInt().toString() } ?: "—", Modifier.weight(1f), fore)
                WxMetaCell("体感", feels?.let { "${it.toInt()}°" } ?: "—", Modifier.weight(1f), fore)
                WxMetaCell("气压", pressure?.let { it.toInt().toString() } ?: "—", Modifier.weight(1f), fore)
            }
        }
    }
}

/** 天气卡顶部城市名：优先实体位置属性，其次友好名称；取首段并限长，避免空格后留孤字。 */
private fun cityName(w: DisplayEntity?): String {
    if (w == null) return "天气预报"
    val raw = strAttr(w, "native_location_name") ?: strAttr(w, "name")
        ?: w.friendlyName?.takeIf { it.isNotBlank() } ?: return "天气预报"
    val first = raw.trim().split(Regex("[\\s·/\\-—]")).firstOrNull { it.isNotBlank() } ?: raw.trim()
    return first.take(8)
}

@Composable
private fun WxMetaCell(label: String, value: String, modifier: Modifier, fore: Color) {
    Column(
        modifier = modifier,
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
    "switch", "input_boolean", "plug", "valve", "remote", "siren", "group" -> Icons.Outlined.PowerSettingsNew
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
    Column(modifier = m.fillMaxWidth().fillMaxHeight(), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally, content = content)
}

@Composable
private fun EmptyEntityCard(modifier: Modifier, placeholderDomain: String = "") {
    val c = shellColors()
    val sample = when (placeholderDomain) {
        "light", "switch", "input_boolean", "fan", "humidifier", "plug", "valve" -> "关"
        "sensor", "number", "input_number", "counter" -> "23"
        "binary_sensor" -> "正常"
        "climate", "water_heater" -> "24°"
        "cover" -> "开"
        "media_player" -> "未播放"
        "lock" -> "上锁"
        "scene", "script", "automation", "button", "input_button" -> "点击执行"
        else -> "未绑定"
    }
    EntityShell(active = false, modifier) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(c.accent.copy(alpha = 0.14f))
                .border(1.dp, c.accent.copy(alpha = 0.20f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(domainIcon(placeholderDomain), contentDescription = null, tint = c.sub,
                modifier = Modifier.size(18.dp))
        }
        Text(sample, style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = c.text),
            maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        Text("长按绑定设备", style = DesignTokens.fontXS.copy(color = c.sub.copy(alpha = 0.6f)),
            maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 1.dp))
    }
}

/**
 * 未知 / 遗留 presetId 的主题兜底壳：占格不塌陷、不渲染空白透明盒。
 * 旧版本残留的卡片类型找不到新渲染器时，至少显示主题一致的占位外观。
 */
@Composable
internal fun PresetFallbackCard(label: String?, modifier: Modifier) {
    val c = shellColors()
    EntityShell(active = false, modifier) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(c.accent.copy(alpha = 0.14f))
                .border(1.dp, c.accent.copy(alpha = 0.20f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Devices, contentDescription = null, tint = c.sub,
                modifier = Modifier.size(18.dp))
        }
        Text(
            label?.takeIf { it.isNotBlank() } ?: "小组件",
            style = DesignTokens.fontXS.copy(color = c.sub),
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** 实体卡正文：row 主题图标居左、文字右列；其余主题竖排 图标→状态→名称，居中排布。 */
@Composable
private fun EntityCompactBody(
    e: DisplayEntity, c: ShellColors, active: Boolean,
    value: String, valueColor: Color,
    compact: Boolean = false,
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
                if (!compact) Text(name, style = DesignTokens.fontXS.copy(color = c.sub), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    Icon(domainIcon(e.domain), contentDescription = null, tint = if (active) c.accent else c.sub,
        modifier = Modifier.size(if (compact) 20.dp else 18.dp))
    Text(
        value,
        style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold, color = valueColor),
        maxLines = 1, modifier = Modifier.padding(top = 2.dp),
    )
    if (!compact) {
        Text(
            name,
            style = DesignTokens.fontXS.copy(color = c.sub),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

/** 开关类：灯光 / 开关 / 风扇 / 加湿器，点击 toggle。compact=1×1 时只留图标按钮。 */
@Composable
internal fun PresetEntityToggleCard(
    e: DisplayEntity?,
    modifier: Modifier,
    onAction: (String) -> Unit,
    compact: Boolean = false,
    placeholderDomain: String = "",
) {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val on = isOn(e) && !offline
    val stateLabel = if (offline) "离线" else if (on) "开" else "关"
    val stateColor = when { offline -> c.sub; on -> c.accent; else -> c.text }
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
            EntityCompactBody(e, c, on, stateLabel, stateColor)
        }
    }
}

/** 数值传感器：大数值 + 单位。compact=1×1 时压缩为小字号数值 + 名称。 */
@Composable
internal fun PresetEntitySensorCard(e: DisplayEntity?, modifier: Modifier, compact: Boolean = false, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val value = if (offline) "—" else e.state + e.unit.orEmpty()
    val valueColor = if (offline) c.sub else c.text
    EntityShell(active = false, modifier) {
        if (compact) {
            Icon(domainIcon(e.domain), contentDescription = null, tint = c.sub,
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
        } else {
            EntityCompactBody(e, c, false, value, valueColor)
        }
    }
}

/** 二值传感器：探测 / 正常 状态。 */
@Composable
internal fun PresetEntityBinaryCard(e: DisplayEntity?, modifier: Modifier, compact: Boolean = false, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val on = isOn(e)
    val stateColor = when { offline -> c.sub; on -> c.warn; else -> c.text }
    EntityShell(active = on && !offline, modifier) {
        EntityCompactBody(e, c, on, stateText(e), stateColor, compact = compact)
    }
}

/** 空调 / 恒温：当前温度 + 目标温度 + 运行状态。 */
@Composable
internal fun PresetEntityClimateCard(e: DisplayEntity?, modifier: Modifier, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val current = numAttr(e, "current_temperature") ?: e.state.toDoubleOrNull()
    val target = if (offline) null else numAttr(e, "temperature")
    val action = strAttr(e, "hvac_action")?.takeIf { it.isNotBlank() } ?: stateText(e)
    EntityShell(active = isOn(e), modifier) {
        Icon(domainIcon(e.domain), contentDescription = null, tint = c.accent,
            modifier = Modifier.size(18.dp))
        Text(
            current?.let { "${it.toInt()}°" } ?: "—",
            style = DesignTokens.fontXL.copy(fontWeight = FontWeight.SemiBold,
                color = if (offline) c.sub else c.text),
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
internal fun PresetEntityCoverCard(e: DisplayEntity?, modifier: Modifier, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val position = if (offline) null else numAttr(e, "position")
    val open = e.state == "open" || e.state == "opening"
    EntityShell(active = open, modifier) {
        EntityCompactBody(e, c, open, stateText(e), if (offline) c.sub else c.text)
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
internal fun PresetEntityMediaCard(e: DisplayEntity?, modifier: Modifier, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val playing = e.state == "playing"
    val title = strAttr(e, "media_title") ?: strAttr(e, "media_artist")
        ?: strAttr(e, "media_album_name")
    val titleText = title?.takeIf { it.isNotBlank() } ?: "—"
    EntityShell(active = playing, modifier) {
        Icon(domainIcon(e.domain), contentDescription = null, tint = if (playing) c.accent else c.sub,
            modifier = Modifier.size(18.dp))
        Text(
            stateText(e),
            style = DesignTokens.fontSM.copy(fontWeight = FontWeight.SemiBold,
                color = when { playing -> c.accent; offline -> c.sub; else -> c.text }),
            maxLines = 1, modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            titleText,
            style = DesignTokens.fontSM.copy(fontWeight = FontWeight.Medium,
                color = if (offline) c.sub else c.text),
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
internal fun PresetEntityLockCard(e: DisplayEntity?, modifier: Modifier, compact: Boolean = false, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val locked = e.state == "locked"
    val jammed = e.state == "jammed"
    val stateColor = when { jammed -> c.warn; locked -> c.ok; else -> c.text }
    EntityShell(active = locked, modifier) {
        EntityCompactBody(e, c, locked, stateText(e), stateColor, compact = compact)
    }
}

/** 场景 / 脚本：点击触发 turn_on。 */
@Composable
internal fun PresetEntityActionCard(
    e: DisplayEntity?,
    modifier: Modifier,
    onAction: (String) -> Unit,
    compact: Boolean = false,
    placeholderDomain: String = "",
) {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    EntityShell(active = true, modifier, onClick = { onAction("turn_on") }) {
        EntityCompactBody(e, c, true, "点击执行", c.accent, compact = compact)
    }
}

/** 通用兜底：名称 + 状态文本。 */
@Composable
internal fun PresetEntityGenericCard(e: DisplayEntity?, modifier: Modifier, compact: Boolean = false, placeholderDomain: String = "") {
    if (e == null) { EmptyEntityCard(modifier, placeholderDomain); return }
    val c = shellColors()
    val offline = isOffline(e)
    val on = isOn(e) && !offline
    EntityShell(active = on, modifier) {
        EntityCompactBody(e, c, on, stateText(e), if (offline) c.sub else c.text, compact = compact)
    }
}

/**
 * 遥控器预设卡：卡内直接铺按键（无二级面板）。点按由根层手势按按钮命中区触发；
 * 每个按钮的根坐标矩形回写注册表，长按该键由根层弹单键绑定配置。
 */
@Composable
internal fun PresetRemotePad(
    keys: List<RemoteKey>,
    onlineSensor: String,
    entities: Map<String, DisplayEntity>,
    entryKey: String,
    onKey: (RemoteKey) -> Unit,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    modifier: Modifier,
) {
    val keyOf: (String) -> RemoteKey = { id ->
        keys.firstOrNull { it.key == id }
            ?: RemoteKey(key = id, label = remoteKeyDef(id).label, service = remoteKeyDef(id).defaultService, command = remoteKeyDef(id).defaultCommand)
    }
    // 在线状态：解析电视状态传感器；离线时按键置灰且所有触发入口都不执行（避免调用返回 502）
    val onlineInfo = remember(onlineSensor, keys, entities) { resolveRemoteOnline(onlineSensor, keys, entities) }
    val offline = onlineInfo.online == false
    val guardedKey: (RemoteKey) -> Unit = { key -> if (!offline) onKey(key) }

    // 统一布局参数：所有圆形功能键同径 d，长条略矮于圆键，侧键列与转盘间距 gap
    val d = 50.dp
    val stripH = 44.dp
    val gap = 12.dp

    Box(modifier = modifier) {
        EntityShell(active = false, Modifier.fillMaxSize()) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f).alpha(if (offline) 0.34f else 1f),
            ) {
                // 转盘宽度 = 可用宽度 - 左右两列圆键 - 两处间距；高度按转盘原比例 1.08 推出，转盘与 OK 样式不变
                val dpadW = (maxWidth - d * 2 - gap * 2).coerceAtLeast(140.dp)
                val dpadH = dpadW / 1.08f

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 行1：电源 | 音量长条（- 静音 +）| 菜单
                    Row(
                        modifier = Modifier.fillMaxWidth().height(d),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            RemoteRoundBtn("power", keyOf("power"), entryKey, registerRect, guardedKey, Modifier.size(d), accent = true)
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            RemoteStrip(listOf("volume_down", "mute", "volume_up"), keyOf, entryKey, registerRect, guardedKey,
                                Modifier.width(d * 2.3f).height(stripH))
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            RemoteRoundBtn("menu", keyOf("menu"), entryKey, registerRect, guardedKey, Modifier.size(d))
                        }
                    }
                    // 中部：左侧 设置(控制中心) / 麦克风，中间 十字转盘，右侧 主页 / 返回
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(gap),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            RemoteRoundBtn("center", keyOf("center"), entryKey, registerRect, guardedKey, Modifier.size(d))
                            RemoteRoundBtn("focus", keyOf("focus"), entryKey, registerRect, guardedKey, Modifier.size(d))
                        }
                        Spacer(Modifier.width(gap))
                        // 十字转盘（样式不变）：上 / 左 OK 右 / 下
                        RemoteDPad(keyOf, entryKey, registerRect, guardedKey, Modifier.width(dpadW).height(dpadH))
                        Spacer(Modifier.width(gap))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(gap),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            RemoteRoundBtn("home", keyOf("home"), entryKey, registerRect, guardedKey, Modifier.size(d))
                            RemoteRoundBtn("back", keyOf("back"), entryKey, registerRect, guardedKey, Modifier.size(d))
                        }
                    }
                    // 底部行：亮度- | 多任务 | 亮度+
                    Row(
                        modifier = Modifier.fillMaxWidth().height(d),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            RemoteRoundBtn("brightness_down", keyOf("brightness_down"), entryKey, registerRect, guardedKey, Modifier.size(d))
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            RemoteRoundBtn("tasks", keyOf("tasks"), entryKey, registerRect, guardedKey, Modifier.size(d))
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            RemoteRoundBtn("brightness_up", keyOf("brightness_up"), entryKey, registerRect, guardedKey, Modifier.size(d))
                        }
                    }
                }
            }
        }
        // 右上角在线提示灯：绿=在线，红=离线；传感器配置入口在「配置遥控器按键」页
        RemoteOnlineLamp(onlineInfo, Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 9.dp))
    }
}

/** 遥控卡右上角在线提示灯：外圈柔光 + 内圆亮点；null 状态显示灰灯。 */
@Composable
private fun RemoteOnlineLamp(info: RemoteOnlineInfo, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val color = when (info.online) {
        true -> p.ok
        false -> p.err
        null -> p.textLow
    }
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.20f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
}

/** 圆形功能键：正圆、统一直径，点击触发，长按由根层弹绑定配置。 */
@Composable
private fun RemoteRoundBtn(
    id: String,
    key: RemoteKey,
    entryKey: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier,
    accent: Boolean = false,
) {
    val p = LocalPalette.current
    val def = remoteKeyDef(id)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "roundBtn",
    )
    val bg = when {
        pressed -> p.accent.copy(alpha = 0.42f)
        accent -> p.accent.copy(alpha = 0.22f)
        key.entity.isNotBlank() -> p.accent.copy(alpha = 0.12f)
        else -> p.bgGlass2
    }
    val tint = if (pressed || accent) p.accentInk else p.textHi
    Box(
        modifier = modifier
            .aspectRatio(1f)
            // 点击实际触发由根层手势按命中区统一执行；这里只保留按压缩放/配色反馈
            .clickable(interactionSource = interaction, indication = null, onClick = {})
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bg)
            .onGloballyPositioned { registerRect(entryKey, id, it.boundsInRoot()) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(def.icon, contentDescription = def.label, tint = tint, modifier = Modifier.size(19.dp))
    }
}

/** 长条胶囊：音量 / 语音，内部按键按权重均分。 */
@Composable
private fun RemoteStrip(
    ids: List<String>,
    keyOf: (String) -> RemoteKey,
    entryKey: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(p.bgGlass2),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            ids.forEach { id ->
                val key = keyOf(id)
                val def = remoteKeyDef(id)
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .onGloballyPositioned { registerRect(entryKey, id, it.boundsInRoot()) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(def.icon, contentDescription = def.label, tint = p.textHi, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** 十字转盘：近方形圆角底盘居中，四向箭头围绕 OK 大圆对称分布，不被拉成扁宽横条。 */
@Composable
private fun RemoteDPad(
    keyOf: (String) -> RemoteKey,
    entryKey: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(1.08f)
                .clip(RoundedCornerShape(26.dp))
                .background(p.bgGlass2),
        ) {
            ArrowBtn("up", keyOf("up"), entryKey, registerRect, onKey,
                Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
            ArrowBtn("down", keyOf("down"), entryKey, registerRect, onKey,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            ArrowBtn("left", keyOf("left"), entryKey, registerRect, onKey,
                Modifier.align(Alignment.CenterStart).padding(start = 12.dp))
            ArrowBtn("right", keyOf("right"), entryKey, registerRect, onKey,
                Modifier.align(Alignment.CenterEnd).padding(end = 12.dp))
            RemoteRoundBtn("ok", keyOf("ok"), entryKey, registerRect, onKey,
                Modifier.align(Alignment.Center).size(50.dp), accent = true)
        }
    }
}

/** 转盘方向箭头：四向统一 30dp 圆形命中区、17dp 箭头图标，围绕 OK 圆对称。 */
@Composable
private fun ArrowBtn(
    id: String,
    key: RemoteKey,
    entryKey: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val def = remoteKeyDef(id)
    Box(
        modifier = modifier
            .size(30.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .clip(CircleShape)
            .onGloballyPositioned { registerRect(entryKey, id, it.boundsInRoot()) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(def.icon, contentDescription = def.label, tint = p.textHi, modifier = Modifier.size(17.dp))
    }
}

/** 浴霸遥控预设卡：2 列 3 行功能键 + 右上角可绑定状态灯；点按触发，长按该键绑定实体。 */
@Composable
internal fun PresetHeaterPad(
    keys: List<RemoteKey>,
    entities: Map<String, DisplayEntity>,
    entryKey: String,
    onKey: (RemoteKey) -> Unit,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    modifier: Modifier,
) {
    val resolvedKeys = heaterKeysWithDefaults(keys)
    fun keyOf(id: String): RemoteKey =
        resolvedKeys.firstOrNull { it.key == id }
            ?: RemoteKey(key = id, label = remoteKeyDef(id).label, service = remoteKeyDef(id).defaultService, command = remoteKeyDef(id).defaultCommand)

    val statusKey = keyOf("status")
    val statusEntity = entities[statusKey.entity]
    val statusOn = statusEntity != null && !isOffline(statusEntity) && isOn(statusEntity)
    val ids = listOf("fan", "light", "vent", "shower", "warm_high", "warm_low")
    Box(modifier) {
        EntityShell(active = false, Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ids.chunked(2).forEach { rowIds ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowIds.forEach { id ->
                            val def = remoteKeyDef(id)
                            HeaterPadKey(
                                def = def,
                                bound = keyOf(id).entity.isNotBlank(),
                                accent = def.accent,
                                modifier = Modifier.weight(1f),
                                entryKey = entryKey, keyId = id,
                                registerRect = registerRect,
                                onClick = { onKey(keyOf(id)) },
                            )
                        }
                    }
                }
            }
        }
        HeaterStatusLamp(
            entity = statusEntity,
            on = statusOn,
            key = statusKey,
            entryKey = entryKey,
            registerRect = registerRect,
            onKey = onKey,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 7.dp),
        )
    }
}

@Composable
private fun HeaterPadKey(
    def: cn.stickykee.nativeapp.ui.card.RemoteKeyDef,
    bound: Boolean,
    accent: Boolean,
    modifier: Modifier,
    entryKey: String,
    keyId: String,
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "heaterKeyScale",
    )
    val bg = when {
        pressed -> p.accent.copy(alpha = 0.42f)
        accent -> p.accent.copy(alpha = 0.22f)
        bound -> p.accent.copy(alpha = 0.12f)
        else -> p.bgGlass2
    }
    val tint = if (pressed || accent) p.accentInk else p.textHi
    Column(
        modifier = modifier
            .clickable(interactionSource = interaction, indication = null, onClick = {})
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, p.accent.copy(alpha = if (pressed) 0.6f else if (accent || bound) 0.35f else 0.18f), RoundedCornerShape(14.dp))
            .onGloballyPositioned { registerRect(entryKey, keyId, it.boundsInRoot()) }
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(def.icon, contentDescription = def.label, tint = tint, modifier = Modifier.size(22.dp))
        Text(
            def.label,
            style = DesignTokens.fontXS.copy(color = tint, fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
    }
}

/** 浴霸状态灯：绑定实体后按开/关亮灭；单击切换，长按进入绑定配置。 */
@Composable
private fun HeaterStatusLamp(
    entity: DisplayEntity?,
    on: Boolean,
    key: RemoteKey,
    entryKey: String,
    registerRect: (String, String, Rect) -> Unit,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val color = if (entity != null && on) p.ok else p.textLow
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(CircleShape)
            // 点击实际触发由根层手势按命中区统一执行；这里只保留按压反馈与命中区
            .clickable(interactionSource = interaction, indication = null, onClick = {})
            .onGloballyPositioned { registerRect(entryKey, key.key, it.boundsInRoot()) }
            .background(color.copy(alpha = if (pressed) 0.32f else 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
}
