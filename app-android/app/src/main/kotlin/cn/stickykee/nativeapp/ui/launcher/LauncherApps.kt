package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.ui.graphics.vector.ImageVector

data class AppEntry(val appId: String, val label: String, val glyph: ImageVector)

val APP_ENTRIES = listOf(
    AppEntry("map", "地图", Icons.Outlined.Map),
    AppEntry("floorplan", "户型图", Icons.Outlined.Layers),
    AppEntry("devices", "设备·场景", Icons.Outlined.Devices),
    AppEntry("messages", "消息", Icons.Outlined.Sms),
    AppEntry("life", "生活", Icons.Outlined.Home),
    AppEntry("settings", "设置", Icons.Outlined.Settings),
)

