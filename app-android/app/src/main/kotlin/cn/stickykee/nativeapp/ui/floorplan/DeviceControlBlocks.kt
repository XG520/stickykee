package cn.stickykee.nativeapp.ui.floorplan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Nightlight
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.HyperSlider
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** 控制回调集合：由页面注入（内部统一做乐观预写 + 服务调用）。 */
class FpControlActions(
    val toggle: (FpDeviceState) -> Unit = {},
    val brightness: (FpDeviceState, Int) -> Unit = { _, _ -> },
    val colorTemp: (FpDeviceState, Int) -> Unit = { _, _ -> },
    val temperature: (FpDeviceState, Float) -> Unit = { _, _ -> },
    val hvacMode: (FpDeviceState, String) -> Unit = { _, _ -> },
    val coverPos: (FpDeviceState, Int) -> Unit = { _, _ -> },
    val fanSpeed: (FpDeviceState, Int) -> Unit = { _, _ -> },
)

/** 设备面板：返回 + 52dp 色块图标 + 名称 + `房间 · 域 · 状态` + 开关，下方按域渲染控制块。 */
@Composable
fun FloorplanDeviceSheet(
    d: FpDeviceState,
    actions: FpControlActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val tint = FpTint.domain(d.domain)

    Column(modifier = modifier.padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .fpClick(onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回概览",
                    tint = p.textMid,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(HyperStyle.shape(17.dp))
                    .background(
                        if (d.on) Brush.linearGradient(
                            listOf(tint.copy(alpha = 0.95f), tint.copy(alpha = 0.58f)),
                        ) else Brush.linearGradient(listOf(p.bgGlass2, p.bgGlass2)),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = FpIcons.domain(d.domain),
                    contentDescription = null,
                    tint = if (d.on) Color(0xFF0B0D10) else p.textMid,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = d.name,
                    style = t.fontLG.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold),
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (d.on) tint else p.textLow),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = d.subtitle,
                        style = t.fontXS.copy(fontSize = 11.sp),
                        color = p.textMid,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (d.controllable) {
                GlassToggle(
                    checked = d.on,
                    enabled = d.available,
                    onCheckedChange = { actions.toggle(d) },
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        when (d.domain) {
            "light" -> LightBlock(d, actions)
            "climate" -> ClimateBlock(d, actions)
            "cover" -> CoverBlock(d, actions)
            "fan" -> FanBlock(d, actions)
            "switch", "plug" -> SwitchBlock(d)
            "media_player" -> MediaBlock(d, actions)
            "lock" -> LockBlock(d, actions)
            else -> ReadOnlyBlock(d)
        }
    }
}

/* ---------- 灯光 ---------- */

@Composable
private fun LightBlock(d: FpDeviceState, actions: FpControlActions) {
    val p = LocalPalette.current
    val t = DesignTokens
    var bright by remember(d.entityId) { mutableFloatStateOf(d.brightness.toFloat()) }
    var kelvin by remember(d.entityId) { mutableFloatStateOf(d.colorTemp.toFloat()) }

    // 拖动即预览、停手 220ms 才下发（避免每帧一次服务调用）
    LaunchedEffect(bright) {
        if (bright.roundToInt() != d.brightness) {
            delay(220)
            actions.brightness(d, bright.roundToInt())
        }
    }
    LaunchedEffect(kelvin) {
        if (kelvin.roundToInt() != d.colorTemp) {
            delay(220)
            actions.colorTemp(d, kelvin.roundToInt())
        }
    }

    Column {
        HyperSlider(
            value = bright,
            onValueChange = { bright = it },
            valueRange = 1f..100f,
            modifier = Modifier.fillMaxWidth(),
            label = "亮度",
            valueText = "${bright.roundToInt()}%",
        )
        Spacer(Modifier.height(6.dp))
        HyperSlider(
            value = kelvin,
            onValueChange = { kelvin = it },
            valueRange = 2200f..6500f,
            modifier = Modifier.fillMaxWidth(),
            label = "色温",
            valueText = "${kelvin.roundToInt()}K",
        )
        Spacer(Modifier.height(10.dp))

        val presets = listOf(
            Triple("全亮", Icons.Rounded.WbSunny, 100),
            Triple("明亮", Icons.Rounded.Lightbulb, 70),
            Triple("观影", Icons.Rounded.Movie, 25),
            Triple("夜灯", Icons.Rounded.Nightlight, 5),
        )
        val cur = d.brightness
        val nearest = presets.minByOrNull { abs(it.third - cur) }
        val nearestOk = nearest != null && abs(nearest.third - cur) <= 20

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { preset ->
                FpTile(
                    icon = preset.second,
                    label = preset.first,
                    selected = nearestOk && nearest?.first == preset.first,
                    tint = FpTint.domain("light"),
                    modifier = Modifier.weight(1f),
                ) {
                    bright = preset.third.toFloat()
                    actions.brightness(d, preset.third)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (d.available) "色温 ${d.colorTemp}K · 亮度跟随实物反馈" else "设备离线",
            style = t.fontXS.copy(fontSize = 10.5.sp),
            color = p.textLow,
        )
    }
}

/* ---------- 空调 ---------- */

@Composable
private fun ClimateBlock(d: FpDeviceState, actions: FpControlActions) {
    val p = LocalPalette.current
    val t = DesignTokens
    val tint = FpTint.domain("climate")

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "目标温度",
            style = t.fontSM.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = p.textHi,
        )
        Text(
            text = if (d.currentTemp > 0f) "室内 ${d.currentTemp}°C" else "—",
            style = t.fontXS.copy(fontSize = 11.sp),
            color = p.textMid,
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StepButton(icon = Icons.Rounded.Remove, enabled = d.available) {
            actions.temperature(d, d.temperature - 1f)
        }
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = d.temperature.roundToInt().toString(),
                style = t.fontXL.copy(fontSize = 40.sp, fontWeight = FontWeight.Bold),
                color = p.textHi,
            )
            Text(
                text = "°C",
                style = t.fontSM.copy(fontSize = 14.sp),
                color = p.textMid,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        StepButton(icon = Icons.Rounded.Add, enabled = d.available) {
            actions.temperature(d, d.temperature + 1f)
        }
    }

    Spacer(Modifier.height(12.dp))
    val modes = listOf(
        Triple("cool", "制冷", Icons.Rounded.AcUnit),
        Triple("heat", "制热", Icons.Rounded.WbSunny),
        Triple("fan", "送风", Icons.Rounded.Air),
        Triple("dry", "除湿", Icons.Rounded.WaterDrop),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        modes.forEach { m ->
            FpTile(
                icon = m.third,
                label = m.second,
                selected = d.mode == m.first,
                tint = tint,
                modifier = Modifier.weight(1f),
            ) { actions.hvacMode(d, m.first) }
        }
    }
}

@Composable
private fun StepButton(icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = HyperStyle.shape(13.dp)
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(shape)
            .background(p.bgGlass2)
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            .then(if (enabled) Modifier.fpClick(onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (enabled) p.textHi else p.textLow,
            modifier = Modifier.size(20.dp),
        )
    }
}

/* ---------- 窗帘 ---------- */

@Composable
private fun CoverBlock(d: FpDeviceState, actions: FpControlActions) {
    val p = LocalPalette.current
    val t = DesignTokens
    var pos by remember(d.entityId) { mutableFloatStateOf(d.position.toFloat()) }

    LaunchedEffect(pos) {
        if (pos.roundToInt() != d.position) {
            delay(220)
            actions.coverPos(d, pos.roundToInt())
        }
    }

    HyperSlider(
        value = pos,
        onValueChange = { pos = it },
        valueRange = 0f..100f,
        modifier = Modifier.fillMaxWidth(),
        label = "开合度",
        valueText = "${pos.roundToInt()}%",
    )
    Spacer(Modifier.height(12.dp))
    FpSegCtl(
        options = listOf("全关", "半开", "全开"),
        selectedIndex = when {
            abs(d.position) <= 2 -> 0
            abs(d.position - 50) <= 2 -> 1
            abs(d.position - 100) <= 2 -> 2
            else -> -1
        },
    ) { idx ->
        val target = when (idx) {
            0 -> 0
            1 -> 50
            else -> 100
        }
        pos = target.toFloat()
        actions.coverPos(d, target)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = "当前 ${d.position}% · HA 实物位置实时同步",
        style = t.fontXS.copy(fontSize = 10.5.sp),
        color = p.textLow,
    )
}

/* ---------- 风扇 ---------- */

@Composable
private fun FanBlock(d: FpDeviceState, actions: FpControlActions) {
    val p = LocalPalette.current
    val t = DesignTokens
    Text(
        text = "风速档位",
        style = t.fontSM.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        color = p.textHi,
    )
    Spacer(Modifier.height(8.dp))
    FpSegCtl(
        options = listOf("1 档", "2 档", "3 档"),
        selectedIndex = (d.speed - 1).coerceIn(0, 2),
    ) { idx -> actions.fanSpeed(d, idx + 1) }
    Spacer(Modifier.height(8.dp))
    Text(
        text = if (d.on) "运行中" else "已停止",
        style = t.fontXS.copy(fontSize = 10.5.sp),
        color = p.textLow,
    )
}

/* ---------- 插座 ---------- */

@Composable
private fun SwitchBlock(d: FpDeviceState) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatBox("当前功率", "${(d.power ?: 0f).roundToInt()} W", Modifier.weight(1f))
        StatBox("状态", if (d.on) "通电中" else "已断电", Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = "长按浮标可快速通断",
        style = t.fontXS.copy(fontSize = 10.5.sp),
        color = p.textLow,
    )
}

@Composable
private fun StatBox(title: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(p.bgGlass2)
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(title, style = t.fontXS.copy(fontSize = 10.5.sp), color = p.textLow)
        Spacer(Modifier.height(4.dp))
        Text(
            value,
            style = t.fontMD.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
            color = p.textHi,
        )
    }
}

/* ---------- 影音 ---------- */

@Composable
private fun MediaBlock(d: FpDeviceState, actions: FpControlActions) {
    val p = LocalPalette.current
    val t = DesignTokens
    FpSegCtl(
        options = listOf(if (d.on) "暂停" else "播放", "上一首", "下一首"),
        selectedIndex = 0,
    ) { idx ->
        if (idx == 0) actions.toggle(d)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = if (d.on) "播放中 · 音量跟随 HA" else "待机",
        style = t.fontXS.copy(fontSize = 10.5.sp),
        color = p.textLow,
    )
}

/* ---------- 门锁 ---------- */

@Composable
private fun LockBlock(d: FpDeviceState, actions: FpControlActions) {
    val p = LocalPalette.current
    val t = DesignTokens
    StatBox("门锁状态", if (d.on) "已开锁" else "已上锁", Modifier.fillMaxWidth())
    Spacer(Modifier.height(10.dp))
    Text(
        text = "点右上开关即开锁 / 上锁（HA lock 服务）",
        style = t.fontXS.copy(fontSize = 10.5.sp),
        color = p.textLow,
    )
}

/* ---------- 只读 ---------- */

@Composable
private fun ReadOnlyBlock(d: FpDeviceState) {
    val p = LocalPalette.current
    val t = DesignTokens
    StatBox("当前读数", d.badge, Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Text(
        text = if (d.available) "只读传感器：不提供开关" else "设备离线",
        style = t.fontXS.copy(fontSize = 10.5.sp),
        color = p.textLow,
    )
}

/* ---------- 通用小控件 ---------- */

/** 图标模式方块（原型 `.mode-tile`）。 */
@Composable
internal fun FpTile(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(14.dp)
    Column(
        modifier = modifier
            .height(56.dp)
            .clip(shape)
            .background(if (selected) tint.copy(alpha = 0.18f) else p.bgGlass2)
            .border(
                BorderStroke(1.dp, if (selected) tint.copy(alpha = 0.5f) else p.hairline),
                shape,
            )
            .fpClick(onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) tint else p.textMid,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = t.fontXS.copy(fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) p.textHi else p.textMid,
        )
    }
}

/** 分段控件（原型 `.seg-ctl`）：选中段为实心滑块。 */
@Composable
internal fun FpSegCtl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val track = HyperStyle.shape(13.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(track)
            .background(p.segmentTrack)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(HyperStyle.shape(10.dp))
                    .background(if (selected) p.textHi else Color.Transparent)
                    .fpClick { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = t.fontXS.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) p.cardBg else p.textMid,
                )
            }
        }
    }
}
