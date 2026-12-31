package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.ui.graphics.vector.ImageVector

/** [quick] = 细分快捷功能（如记一笔），只在「功能」面板列出，不随首次默认布局自动铺到桌面。 */
data class AppEntry(val appId: String, val label: String, val glyph: ImageVector, val quick: Boolean = false)

val APP_ENTRIES = listOf(
    // 快捷功能：可单独添加到桌面，点击直达对应页面
    AppEntry("add_tx", "记一笔", Icons.Outlined.Add, quick = true),
    AppEntry("scan_stock", "扫码入库", Icons.Outlined.QrCodeScanner, quick = true),
    AppEntry("stocktake", "盘点", Icons.AutoMirrored.Outlined.FactCheck, quick = true),
    AppEntry("add_shopping", "加购物项", Icons.Outlined.AddShoppingCart, quick = true),
    AppEntry("schedule", "日程", Icons.Outlined.Event, quick = true),
    // 应用入口
    AppEntry("map", "地图", Icons.Outlined.Map),
    AppEntry("floorplan", "户型图", Icons.Outlined.Layers),
    AppEntry("devices", "设备·场景", Icons.Outlined.Devices),
    AppEntry("messages", "消息", Icons.Outlined.Sms),
    AppEntry("life", "生活", Icons.Outlined.Home),
    AppEntry("data_mining", "数据分析", Icons.Outlined.ShowChart),
    AppEntry("creator_center", "创作中心", Icons.Outlined.Edit),
    AppEntry("mi_band", "手环", Icons.Outlined.Watch, quick = true),
    AppEntry("settings", "设置", Icons.Outlined.Settings),
)

