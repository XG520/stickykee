package cn.stickykee.nativeapp.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bed
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material.icons.outlined.EmojiObjects
import androidx.compose.material.icons.outlined.Garage
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 内置字形集（要求②「图标资源替换 + 单图标自定义」）。
 *
 * 全部是 Compose 自带矢量（material-icons-extended），随包编译进 dex：
 *  - 换图标零文件 IO、零解码，主题切换当帧生效（要求④无性能损耗）；
 *  - 用户可对单个应用/设备域指定任意内置字形（ThemeConfig.iconGlyphOverrides），
 *    语义等同小米主题的「单图标替换」，但不需要导入图片资源。
 * 需要位图图标时走 IconPackSpec.overrides（主题包 icons/ 资源）。
 */
object ThemeGlyphs {

    data class Item(val key: String, val label: String, val icon: ImageVector)

    val ALL: List<Item> = listOf(
        Item("bulb", "灯泡", Icons.Outlined.Lightbulb),
        Item("power", "电源", Icons.Outlined.PowerSettingsNew),
        Item("air", "风扇", Icons.Outlined.Air),
        Item("thermo", "温控", Icons.Outlined.Thermostat),
        Item("water", "水滴", Icons.Outlined.WaterDrop),
        Item("humidity", "湿度", Icons.Outlined.Opacity),
        Item("lock", "门锁", Icons.Outlined.Lock),
        Item("sensor", "传感器", Icons.Outlined.Sensors),
        Item("sun", "阳光", Icons.Outlined.WbSunny),
        Item("snow", "制冷", Icons.Outlined.AcUnit),
        Item("bolt", "电力", Icons.Outlined.Bolt),
        Item("shield", "安防", Icons.Outlined.Shield),
        Item("wifi", "网络", Icons.Outlined.Wifi),
        Item("router", "路由", Icons.Outlined.Router),
        Item("tv", "影音", Icons.Outlined.Tv),
        Item("speaker", "音箱", Icons.Outlined.Speaker),
        Item("plug", "插座", Icons.Outlined.ElectricalServices),
        Item("garage", "车库", Icons.Outlined.Garage),
        Item("home", "住宅", Icons.Outlined.Home),
        Item("kitchen", "厨房", Icons.Outlined.Kitchen),
        Item("coffee", "咖啡", Icons.Outlined.Coffee),
        Item("clean", "清洁", Icons.Outlined.CleaningServices),
        Item("bed", "卧室", Icons.Outlined.Bed),
        Item("chair", "客厅", Icons.Outlined.Chair),
        Item("idea", "灵感", Icons.Outlined.EmojiObjects),
    )

    private val byKey: Map<String, Item> = ALL.associateBy { it.key }

    fun of(name: String?): ImageVector? = name?.let { byKey[it]?.icon }

    fun has(name: String?): Boolean = name != null && byKey.containsKey(name)

    fun label(name: String): String = byKey[name]?.label ?: name
}
