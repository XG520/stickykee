package cn.stickykee.nativeapp.ui.design

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import cn.stickykee.nativeapp.common.theme.ColorHex
import cn.stickykee.nativeapp.common.theme.IconPackSpec
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime

/**
 * 图标层：主题图标包（IconPackSpec）在这里统一生效，页面不再直接 import 具体字形。
 *
 * 一个主题能改到图标的三件事（对应「像小米主题那样细到图标」）：
 *  1. 字形风格 glyphStyle：outlined / filled 两套字形真实切换（不再是只改缩放）；
 *  2. 统一染色 tint：整包图标改成主题主色；
 *  3. 单键覆盖 overrides[key]（key = 实体域 domain 或应用 appId，value = #RRGGBB）。
 * 未配置时回落到语义域色（由调色板派生），旧主题观感不变。
 */
object SkIcons {

    private val filled get() = ThemeRuntime.view.resources.iconPack.glyphStyle == IconPackSpec.GLYPH_FILLED
    private val rounded get() = ThemeRuntime.view.resources.iconPack.glyphStyle == IconPackSpec.GLYPH_ROUNDED

    private fun pick(outlined: ImageVector, solid: ImageVector): ImageVector =
        if (filled || (rounded && ThemeRuntime.view.resources.iconPack.id.isNotBlank())) solid else outlined

    // ---- 实体域 ----
    fun domain(domain: String): ImageVector = when (domain) {
        "light" -> pick(Icons.Outlined.Lightbulb, Icons.Filled.Lightbulb)
        "switch", "input_boolean" -> pick(Icons.Outlined.PowerSettingsNew, Icons.Filled.PowerSettingsNew)
        "fan" -> pick(Icons.Outlined.Air, Icons.Filled.Air)
        "climate", "water_heater" -> pick(Icons.Outlined.Thermostat, Icons.Filled.Thermostat)
        "cover", "valve" -> pick(Icons.Outlined.Devices, Icons.Filled.Devices)
        "media_player" -> pick(Icons.Outlined.PlayCircle, Icons.Filled.PlayCircle)
        "camera" -> pick(Icons.Outlined.Videocam, Icons.Filled.Videocam)
        "lock" -> pick(Icons.Outlined.Lock, Icons.Filled.Lock)
        "humidifier" -> pick(Icons.Outlined.WaterDrop, Icons.Filled.WaterDrop)
        "sensor", "binary_sensor" -> pick(Icons.Outlined.Sensors, Icons.Filled.Sensors)
        "automation", "scene", "script" -> pick(Icons.Outlined.AutoAwesome, Icons.Filled.AutoAwesome)
        "person" -> pick(Icons.Outlined.Person, Icons.Filled.Person)
        "weather" -> pick(Icons.Outlined.WbSunny, Icons.Filled.WbSunny)
        else -> pick(Icons.Outlined.Home, Icons.Filled.Home)
    }

    // ---- 应用入口 ----
    fun app(appId: String): ImageVector = when (appId) {
        "floorplan" -> pick(Icons.Outlined.Layers, Icons.Filled.Layers)
        "devices" -> pick(Icons.Outlined.Devices, Icons.Filled.Devices)
        "messages" -> pick(Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble)
        "life" -> pick(Icons.Outlined.Home, Icons.Filled.Home)
        "settings" -> pick(Icons.Outlined.Settings, Icons.Filled.Settings)
        "map" -> pick(Icons.Outlined.Map, Icons.Filled.Map)
        "stock" -> pick(Icons.Outlined.Inventory2, Icons.Filled.Inventory2)
        "shopping" -> pick(Icons.Outlined.ShoppingCart, Icons.Filled.ShoppingCart)
        "media" -> pick(Icons.Outlined.MusicNote, Icons.Filled.MusicNote)
        else -> pick(Icons.Outlined.Home, Icons.Filled.Home)
    }

    /** 主题未指定颜色时的语义域色（只从调色板取，明暗/主题都跟着走） */
    @Composable
    fun domainTone(domain: String): Color {
        val p = LocalPalette.current
        packColor(domain)?.let { return it }
        return when (domain) {
            "light", "lock", "siren" -> p.warn
            "switch", "input_boolean", "automation", "scene", "script", "media_player" -> p.accentInk
            "fan", "climate", "water_heater", "humidifier", "sensor", "binary_sensor", "camera" -> p.info
            "cover", "valve", "vacuum", "person" -> p.ok
            "weather" -> p.info
            else -> p.textMid
        }
    }

    @Composable
    fun appTone(appId: String): Color {
        val p = LocalPalette.current
        packColor(appId)?.let { return it }
        ThemeRuntime.view.resources.iconPack.tint?.let { return it }
        return when (appId) {
            "messages" -> p.ok
            "map" -> p.info
            "floorplan" -> p.accentInk
            "stock" -> p.warn
            "shopping" -> p.ok
            "settings" -> p.textMid
            else -> p.accentInk
        }
    }

    /** 主题图标包的颜色覆盖（合法 hex 才算） */
    @Composable
    private fun packColor(key: String): Color? {
        val pack = ThemeRuntime.view.resources.iconPack
        pack.overrides[key]?.let { hex -> ColorHex.parse(hex)?.let { return Color(it) } }
        return pack.tint
    }
}
