package cn.stickykee.nativeapp.ui.card

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.BrightnessLow
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VolumeDown
import androidx.compose.material.icons.outlined.VolumeMute
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.ui.graphics.vector.ImageVector
import cn.stickykee.nativeapp.common.model.RemoteKey

/**
 * 电视遥控器键位元数据：键位 id、文案、原生矢量图标、默认服务 / 命令。
 * 纯 Compose 矢量渲染，不依赖任何 Web 资源。
 */
data class RemoteKeyDef(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val defaultService: String,
    val defaultCommand: String = "",
    val accent: Boolean = false,
)

/** 遥控器出厂默认键位（17 键）。实体留空，由卡片编辑器逐键绑定。 */
val REMOTE_KEY_DEFS: List<RemoteKeyDef> = listOf(
    RemoteKeyDef("power", "电源", Icons.Outlined.Power, "toggle", accent = true),
    RemoteKeyDef("menu", "菜单", Icons.Outlined.Menu, "send_command", "MENU"),
    RemoteKeyDef("tasks", "多任务", Icons.Outlined.Apps, "send_command", "TASK"),
    RemoteKeyDef("back", "返回", Icons.Outlined.ArrowBack, "send_command", "BACK"),
    RemoteKeyDef("home", "主页", Icons.Outlined.Home, "send_command", "HOME"),
    RemoteKeyDef("center", "控制中心", Icons.Outlined.Tune, "send_command", "SETTINGS"),
    RemoteKeyDef("up", "上", Icons.Outlined.KeyboardArrowUp, "send_command", "UP"),
    RemoteKeyDef("left", "左", Icons.Outlined.KeyboardArrowLeft, "send_command", "LEFT"),
    RemoteKeyDef("ok", "确定", Icons.Outlined.Done, "send_command", "OK", accent = true),
    RemoteKeyDef("right", "右", Icons.Outlined.KeyboardArrowRight, "send_command", "RIGHT"),
    RemoteKeyDef("down", "下", Icons.Outlined.KeyboardArrowDown, "send_command", "DOWN"),
    RemoteKeyDef("brightness_down", "亮度-", Icons.Outlined.BrightnessLow, "send_command", "BRIGHTNESS_DOWN"),
    RemoteKeyDef("brightness_up", "亮度+", Icons.Outlined.BrightnessHigh, "send_command", "BRIGHTNESS_UP"),
    RemoteKeyDef("volume_down", "音量-", Icons.Outlined.VolumeDown, "send_command", "VOLUME_DOWN"),
    RemoteKeyDef("volume_up", "音量+", Icons.Outlined.VolumeUp, "send_command", "VOLUME_UP"),
    RemoteKeyDef("mute", "静音", Icons.Outlined.VolumeMute, "send_command", "MUTE"),
    RemoteKeyDef("focus", "语音助手", Icons.Outlined.Mic, "send_command", "VOICE"),
)

val REMOTE_KEY_DEF_MAP: Map<String, RemoteKeyDef> = REMOTE_KEY_DEFS.associateBy { it.key }

/** 浴霸出厂默认键位：状态灯 + 6 个功能键。实体留空，逐键绑定。 */
val HEATER_KEY_DEFS: List<RemoteKeyDef> = listOf(
    RemoteKeyDef("status", "状态灯", Icons.Outlined.Lightbulb, "toggle", accent = true),
    RemoteKeyDef("fan", "吹风", Icons.Outlined.Air, "press"),
    RemoteKeyDef("light", "灯光", Icons.Outlined.Lightbulb, "press"),
    RemoteKeyDef("vent", "换气", Icons.Outlined.Refresh, "press"),
    RemoteKeyDef("shower", "沐浴", Icons.Outlined.WaterDrop, "press"),
    RemoteKeyDef("warm_high", "强暖", Icons.Outlined.Bolt, "press"),
    RemoteKeyDef("warm_low", "弱暖", Icons.Outlined.Thermostat, "press"),
)

val HEATER_KEY_DEF_MAP: Map<String, RemoteKeyDef> = HEATER_KEY_DEFS.associateBy { it.key }

/** 键位元数据兜底：先查电视遥控，再查浴霸，未知键回退确定键。 */
fun remoteKeyDef(key: String): RemoteKeyDef =
    REMOTE_KEY_DEF_MAP[key] ?: HEATER_KEY_DEF_MAP[key] ?: REMOTE_KEY_DEFS.first { it.key == "ok" }

/** 生成出厂默认按键列表（实体未绑定）。 */
fun defaultRemoteKeys(): List<RemoteKey> = REMOTE_KEY_DEFS.map { def ->
    RemoteKey(
        key = def.key,
        label = def.label,
        entity = "",
        service = def.defaultService,
        command = def.defaultCommand,
    )
}

/** 浴霸出厂默认按键列表（实体未绑定）。 */
fun defaultHeaterKeys(): List<RemoteKey> = HEATER_KEY_DEFS.map { def ->
    RemoteKey(
        key = def.key,
        label = def.label,
        entity = "",
        service = def.defaultService,
        command = def.defaultCommand,
    )
}

/** 旧布局恢复时可能缺少新默认键：以出厂默认键为骨架，回填已保存绑定。 */
fun heaterKeysWithDefaults(keys: List<RemoteKey>): List<RemoteKey> =
    defaultHeaterKeys().map { def -> keys.firstOrNull { it.key == def.key } ?: def }


/**
 * 按目标实体域自适应按键服务：出厂默认服务（toggle / send_command…）未必被该域支持
 * （例如 button 域只有 press，没有 toggle / send_command）。绑定时按域校正到可调用的服务，
 * 运行时再兜底一次；无法判断的域沿用 [fallback]。
 */
fun remoteServiceForDomain(domain: String, fallback: String): String = when (domain) {
    "button", "input_button" -> "press"
    "scene", "script", "automation" -> "turn_on"
    "light", "switch", "plug", "valve", "group", "input_boolean", "siren",
    "fan", "humidifier", "lock", "climate", "water_heater", "cover" -> "toggle"
    // remote / media_player 等保留出厂的 send_command / 媒体控制服务
    else -> fallback
}

/** 遥控器常用服务（编辑器下拉；可写全限定 domain.service）。 */
val REMOTE_SERVICE_OPTIONS = listOf(
    "press" to "按下",
    "toggle" to "开关",
    "turn_on" to "打开",
    "turn_off" to "关闭",
    "send_command" to "发送命令",
    "select" to "确定",
    "home" to "主页",
    "back" to "返回",
    "volume_up" to "音量+",
    "volume_down" to "音量-",
    "brightness_up" to "亮度+",
    "brightness_down" to "亮度-",
    "mute_volume" to "静音",
)
