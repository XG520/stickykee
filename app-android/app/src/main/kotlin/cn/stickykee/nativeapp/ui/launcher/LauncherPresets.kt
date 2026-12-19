package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AvTimer
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.card.CardPackageParser
import cn.stickykee.nativeapp.common.card.CardPackageSpec
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.common.theme.WidgetStyleSpec
import cn.stickykee.nativeapp.ui.energy.PresetGridEnergyCard
import cn.stickykee.nativeapp.ui.mining.PresetLineChartCard
import cn.stickykee.nativeapp.ui.telecom.PresetTelecomUsageCard
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 预设小组件：内置于桌面系统、可像图标一样自由添加/删除/排布的小组件（非卡片编辑器产物）。 */
data class PresetEntry(
    val presetId: String,
    val label: String,
    val w: Int,
    val h: Int,
    /** 归并渲染器：多个同类实体条目共用一张卡片实现。 */
    val renderer: String = presetId,
    /** 是否需要绑定一个 HA 实体。 */
    val needEntity: Boolean = false,
    /** 可选域；空表表示不限制（通用兜底）。 */
    val domains: List<String> = emptyList(),
    val group: String = "基础仪表盘",
)

/**
 * 内置预设小组件注册表（对齐 Web 端卡片类型）。
 * 基础卡无需实体；实体类按控件类型归并渲染器，添加时再绑定具体实体。
 */
val PRESET_ENTRIES = listOf(
    // ---- 基础仪表盘 ----
    // 宽卡两行内容由收紧后的卡内间距容纳；天气与实体窄卡占两行高，避免副行/名称被裁。
    PresetEntry("clock", "时钟", 4, 1, group = "基础仪表盘"),
    PresetEntry("greeting", "问候", 2, 1, group = "基础仪表盘"),
    PresetEntry("date", "日期", 1, 1, group = "基础仪表盘"),
    PresetEntry("overview", "设备概览", 4, 1, group = "基础仪表盘"),
    PresetEntry("flipclock", "翻页时钟", 2, 1, group = "基础仪表盘"),
    PresetEntry("weather", "天气", 2, 2, group = "基础仪表盘"),
    PresetEntry("almanac", "日历", 4, 4, group = "基础仪表盘"),
    // ---- 用户状态（绑定人员 / 定位 / 在家状态实体；槽位随实体数据填充）----
    PresetEntry("user_status", "用户状态", 2, 2, renderer = "user_status", needEntity = true,
        domains = listOf("person", "device_tracker", "binary_sensor"), group = "用户状态"),
    // ---- 开关设备（1×1 图标按钮，单击直控）----
    PresetEntry("ent_light", "灯光", 1, 1, renderer = "toggle", needEntity = true,
        domains = listOf("light"), group = "开关设备"),
    PresetEntry("ent_switch", "开关", 1, 1, renderer = "toggle", needEntity = true,
        domains = listOf("switch", "input_boolean", "plug", "valve", "remote", "siren", "group"), group = "开关设备"),
    PresetEntry("ent_fan", "风扇", 1, 1, renderer = "toggle", needEntity = true,
        domains = listOf("fan", "humidifier"), group = "开关设备"),
    // ---- 传感器（1×1 数值块，点击弹折线图）----
    PresetEntry("ent_sensor", "传感器", 1, 1, renderer = "sensor", needEntity = true,
        domains = listOf("sensor", "number", "input_number", "counter"), group = "传感器"),
    PresetEntry("ent_binary", "二值传感器", 1, 1, renderer = "binary", needEntity = true,
        domains = listOf("binary_sensor"), group = "传感器"),
    // ---- 环境气候（1×2 保留温度/目标/状态多行信息）----
    PresetEntry("ent_climate", "空调/恒温", 1, 2, renderer = "climate", needEntity = true,
        domains = listOf("climate", "water_heater"), group = "环境气候"),
    PresetEntry("ent_cover", "窗帘", 1, 2, renderer = "cover", needEntity = true,
        domains = listOf("cover"), group = "门窗窗帘"),
    // ---- 影音媒体（1×2 保留标题两行）----
    PresetEntry("ent_media", "媒体播放", 1, 2, renderer = "media", needEntity = true,
        domains = listOf("media_player"), group = "影音媒体"),
    // ---- 安防（1×1 状态按钮）----
    PresetEntry("ent_lock", "门锁", 1, 1, renderer = "lock", needEntity = true,
        domains = listOf("lock"), group = "安防"),
    // ---- 场景动作（1×1 触发按钮）----
    PresetEntry("ent_action", "场景/脚本", 1, 1, renderer = "action", needEntity = true,
        domains = listOf("scene", "script", "automation", "button", "input_button"), group = "场景"),
    // ---- 通用兜底（1×1）----
    PresetEntry("ent_generic", "通用卡片", 1, 1, renderer = "generic", needEntity = true,
        domains = emptyList(), group = "通用"),
    // ---- 能源（国家电网：选中国家电网设备即自动绑定该账户全部 sgcc_power 传感器）----
    PresetEntry("grid_energy", "国家电网能源", 4, 3, renderer = "grid_energy", needEntity = true,
        domains = listOf("sensor"), group = "能源"),
    // ---- 话费流量（选择手机号账户后自动聚合该组套餐传感器）----
    PresetEntry("telecom_usage", "话费流量", 4, 3, renderer = "telecom_usage", needEntity = true,
        domains = listOf("sensor"), group = "生活服务"),
    // ---- 数据分析（折线图卡片：可先以模拟数据添加，长按卡片可绑定数值传感器）----
    PresetEntry("line_chart", "折线图", 2, 2, renderer = "line_chart", needEntity = false,
        domains = listOf("sensor", "number", "input_number", "counter"), group = "数据分析"),
    // ---- 遥控器 ----
    PresetEntry("ent_remote", "电视遥控器", 4, 4, renderer = "remote", needEntity = false,
        domains = listOf("remote"), group = "遥控器"),
    PresetEntry("ent_heater", "浴霸遥控", 2, 3, renderer = "heater_remote", needEntity = false,
        group = "遥控器"),
    // ---- 主题专属（每套内置主题一张，见 ThemeCards.kt）----
) + THEME_CARDS.map {
    PresetEntry(it.presetId, it.label, THEME_CARD_W, THEME_CARD_H, renderer = "signature", group = THEME_CARD_GROUP)
} + PresetEntry(
    GENERIC_THEME_CARD.presetId, GENERIC_THEME_CARD.label,
    THEME_CARD_W, THEME_CARD_H, renderer = "signature", group = THEME_CARD_GROUP,
)

/**
 * 添加面板要列出的预设条目。
 *
 * 主题专属卡只列「当前主题」那一张：13 张全铺开会把面板变成主题目录，
 * 而且其它主题的卡在当前配色下也只能算"半对不对"。当前主题没有专属母题
 * （自定义 / 在线主题）时给一张跟随配色的通用主题卡。
 */
internal fun presetEntriesFor(themeId: String): List<PresetEntry> {
    val own = themeCardFor(themeId)
    val base = PRESET_ENTRIES.filter { e ->
        if (e.group != THEME_CARD_GROUP) true else e.presetId == own.presetId
    }
    // 集成卡片包：由 CardPluginRegistry 动态提供（导入/卸载即时生效，无需改源码）
    return base + pluginPresetEntries()
}

/** 卡片包对应的添加面板分组名。 */
internal const val PLUGIN_CARD_GROUP = "集成卡片"

internal fun pluginEntryOf(spec: CardPackageSpec): PresetEntry = PresetEntry(
    presetId = CardPackageParser.presetIdOf(spec.id),
    label = spec.name,
    w = spec.w,
    h = spec.h,
    renderer = "plugin",
    needEntity = spec.needEntity,
    domains = spec.domains,
    group = PLUGIN_CARD_GROUP,
)

internal fun pluginPresetEntries(): List<PresetEntry> =
    CardPluginRegistry.packages().map(::pluginEntryOf)

val PRESET_GLYPHS: Map<String, ImageVector> = mapOf(
    "clock" to Icons.Outlined.Schedule,
    "greeting" to Icons.Outlined.Home,
    "date" to Icons.Outlined.CalendarMonth,
    "overview" to Icons.Outlined.Devices,
    "flipclock" to Icons.Outlined.AvTimer,
    "weather" to Icons.Outlined.WbSunny,
    "almanac" to Icons.Outlined.CalendarMonth,
    "user_status" to Icons.Outlined.Person,
    "ent_light" to Icons.Outlined.Lightbulb,
    "ent_switch" to Icons.Outlined.PowerSettingsNew,
    "ent_fan" to Icons.Outlined.Sensors,
    "ent_sensor" to Icons.Outlined.Sensors,
    "ent_binary" to Icons.Outlined.CheckCircle,
    "ent_climate" to Icons.Outlined.Thermostat,
    "ent_cover" to Icons.Outlined.Sensors,
    "ent_media" to Icons.Outlined.Tv,
    "ent_lock" to Icons.Outlined.Lock,
    "ent_action" to Icons.Outlined.PlayCircle,
    "ent_generic" to Icons.Outlined.Widgets,
    "grid_energy" to Icons.Outlined.Bolt,
    "telecom_usage" to Icons.Outlined.PhoneIphone,
    "line_chart" to Icons.Outlined.ShowChart,
    "ent_remote" to Icons.Outlined.Tv,
    "ent_heater" to Icons.Outlined.WaterDrop,
) + (THEME_CARDS.map { it.presetId } + GENERIC_THEME_CARD.presetId)
    .associateWith { Icons.Outlined.Widgets }

fun presetItem(presetId: String): LauncherItem? =
    presetEntry(presetId)
        ?.let { LauncherItem(kind = "preset", presetId = it.presetId, w = it.w, h = it.h) }

/**
 * 只有显示时间/日期/主题动效的卡片需要跟随秒级 tick；
 * 其余卡片收到固定时间戳后可被 Compose 跳过重组，避免一屏卡片每秒全部刷新。
 */
internal fun itemNeedsLiveNow(item: LauncherItem): Boolean {
    if (item.kind != "preset") return false
    val entry = presetEntry(item.presetId) ?: return false
    return entry.renderer == "signature" || item.presetId in setOf(
        "clock", "greeting", "date", "flipclock", "weather", "almanac", "user_status",
    )
}

/** 按 presetId 取注册表条目（内置 preset 或已加载的卡片包；未知 id 返回 null）。 */
internal fun presetEntry(presetId: String): PresetEntry? =
    PRESET_ENTRIES.firstOrNull { it.presetId == presetId }
        ?: CardPluginRegistry.specForPreset(presetId)?.let(::pluginEntryOf)

/** 预设卡片字形：内置卡查表，卡片包用包内声明的内置字形名。 */
internal fun presetGlyph(presetId: String): ImageVector? =
    PRESET_GLYPHS[presetId]
        ?: CardPluginRegistry.specForPreset(presetId)?.let { CardIcons.of(it.icon) }

/** 该预设卡是否需要绑定实体（决定长按菜单是否给「更换绑定设备」）。 */
internal fun presetNeedEntity(presetId: String): Boolean = presetEntry(presetId)?.needEntity == true

/**
 * 条目是否可在长按菜单里更换绑定实体：
 * - 需实体的预设卡；
 * - 已带实体的实体图标 / 遗留卡片（不限制域）。
 */
internal fun rebindableItem(item: LauncherItem): Boolean = when (item.kind) {
    "preset" -> presetNeedEntity(item.presetId) || item.presetId == "line_chart"
    "icon", "widget" -> item.entityId.isNotBlank()
    else -> false
}

/**
 * 预设小组件渲染入口：按 presetId / 渲染器分发到对应卡片实现。
 * 基础卡无需实体；实体卡读取 [entity]，点击回调 [onAction]（服务名 + 数据）。
 * 所有卡片走当前主题的小组件配色/圆角/密度，纯 Compose 渲染，无 Web 依赖。
 */
@Composable
fun PresetWidgetView(
    presetId: String,
    now: Long,
    entities: Map<String, DisplayEntity>,
    entity: DisplayEntity?,
    modifier: Modifier = Modifier,
    onAction: (String) -> Unit = {},
    w: Int = 1,
    h: Int = 2,
    remoteKeys: List<RemoteKey> = emptyList(),
    onlineSensor: String = "",
    entryKey: String = "",
    onKey: (RemoteKey) -> Unit = {},
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit = { _, _, _ -> },
) {
    val entry = presetEntry(presetId)
    val compact = w == 1 && h == 1
    when (entry?.renderer ?: presetId) {
        "clock" -> PresetClockView(now, modifier)
        "greeting" -> PresetGreetingView(now, entities, modifier)
        "date" -> PresetDateView(now, modifier)
        "overview" -> PresetOverviewView(entities, modifier)
        "user_status" -> PresetUserStatusCard(entity, entities, now, modifier)
        "grid_energy" -> PresetGridEnergyCard(entity, entities, modifier)
        "telecom_usage" -> PresetTelecomUsageCard(entity, entities, modifier)
        "line_chart" -> PresetLineChartCard(entity, modifier)
        "flipclock" -> PresetFlipClockView(now, modifier)
        "weather" -> PresetWeatherView(entities, modifier)
        "almanac" -> PresetAlmanacView(now, modifier)
        "toggle" -> PresetEntityToggleCard(entity, modifier, onAction, compact = compact,
            placeholderDomain = when (presetId) { "ent_light" -> "light"; "ent_fan" -> "fan"; else -> "switch" })
        "sensor" -> PresetEntitySensorCard(entity, modifier, compact = compact, placeholderDomain = "sensor")
        "binary" -> PresetEntityBinaryCard(entity, modifier, compact = compact, placeholderDomain = "binary_sensor")
        "climate" -> PresetEntityClimateCard(entity, modifier, placeholderDomain = "climate")
        "cover" -> PresetEntityCoverCard(entity, modifier, placeholderDomain = "cover")
        "media" -> PresetEntityMediaCard(entity, modifier, placeholderDomain = "media_player")
        "lock" -> PresetEntityLockCard(entity, modifier, compact = compact, placeholderDomain = "lock")
        "action" -> PresetEntityActionCard(entity, modifier, onAction, compact = compact, placeholderDomain = "scene")
        "generic" -> PresetEntityGenericCard(entity, modifier, compact = compact)
        "remote" -> PresetRemotePad(remoteKeys, onlineSensor, entities, entryKey, onKey, registerRect, modifier)
        "heater_remote" -> PresetHeaterPad(remoteKeys, entities, entryKey, onKey, registerRect, modifier)
        "signature" -> PresetThemeCard(presetId, now, entities, modifier)
        "plugin" -> {
            val spec = CardPluginRegistry.specForPreset(presetId)
            if (spec != null) PluginCardView(spec, entity, now, modifier)
            else PluginMissingCard(entry?.label.orEmpty(), modifier)
        }
        else -> if (presetId.startsWith(CardPackageParser.PRESET_PREFIX)) {
            PluginMissingCard("卡片包", modifier)
        } else {
            PresetFallbackCard(entry?.label, modifier)
        }
    }
}

/** 时钟卡：大时间 + 日期（沿用原顶部信息卡样式）。 */
@Composable
private fun PresetClockView(now: Long, modifier: Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(radius)
    val bg = wv.bg ?: p.accentPale
    val bgEnd = wv.bg ?: p.bgGlass2
    val text = wv.text ?: p.textHi
    val sub = wv.text?.copy(alpha = 0.72f) ?: p.textMid
    val accent = wv.accent ?: p.accentInk
    val padH = presetPadH(wv)
    val padV = presetPadV(wv)
    val isStack = wv.layout == WidgetStyleSpec.LAYOUT_STACK
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) { SimpleDateFormat("M月d日 E", Locale.CHINA).format(Date(now)) }

    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape)
            .padding(horizontal = padH, vertical = padV),
        verticalArrangement = Arrangement.Center,
    ) {
        if (isStack) {
            Text(
                text = time,
                style = androidx.compose.ui.text.TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Light, fontFamily = DesignTokens.fontFamily),
                color = accent, maxLines = 1,
            )
            Text(
                text = date,
                style = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal, fontFamily = DesignTokens.fontFamily),
                color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        } else {
            Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
                Text(
                    text = time,
                    style = androidx.compose.ui.text.TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Light, fontFamily = DesignTokens.fontFamily),
                    color = text, maxLines = 1,
                )
                Text(
                    text = date,
                    style = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal, fontFamily = DesignTokens.fontFamily),
                    color = sub,
                    modifier = Modifier.weight(1f).padding(start = 10.dp, bottom = 4.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                )
            }
        }
    }
}
