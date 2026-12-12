package cn.stickykee.nativeapp.ui.floorplan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlin.math.roundToInt

/**
 * 设备浮标层：40dp 方块（圆角 14dp）+ 域图标，叠在 3D 画布上，按投影坐标定位。
 *
 * 命中不靠射线拾取——直接用浮标屏幕坐标比距离（浮标本身就是 Compose 覆盖层），
 * 单击选中、长按直接在模型上开关（原型核心手感）。
 */
@Composable
fun DevicePodLayer(
    devices: List<FpDeviceState>,
    anchorOf: (FpDeviceState) -> V3,
    projector: Projector,
    selectedId: String?,
    focusRoomId: String?,
    onSelect: (FpDeviceState) -> Unit,
    onToggle: (FpDeviceState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val podPx = with(density) { 40.dp.toPx() }

    Box(modifier = modifier.fillMaxSize()) {
        devices.forEach { d ->
            val sp = projector.project(anchorOf(d))
            if (sp == null) return@forEach
            val dimmed = (focusRoomId != null && d.doc.roomId != focusRoomId)
            val alpha = when {
                dimmed -> 0.32f
                !d.available -> 0.4f
                else -> 1f
            }
            DevicePod(
                d = d,
                selected = d.doc.id == selectedId,
                alpha = alpha,
                onClick = { onSelect(d) },
                onLongPress = { onToggle(d) },
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (sp.x - podPx / 2f).roundToInt(),
                            (sp.y - podPx / 2f).roundToInt(),
                        )
                    },
            )
        }
    }
}

/**
 * 设备浮标层（web 3D 模式）：位置由 web 回传的屏幕坐标给出（CSS px == dp），
 * 不再依赖本地投影，因此浮标能精确贴在 web 渲染出来的设备图标上。
 */
@Composable
fun DevicePodLayerByAnchor(
    devices: List<FpDeviceState>,
    anchorsPx: Map<String, Pair<Float, Float>>,
    selectedId: String?,
    onSelect: (FpDeviceState) -> Unit,
    onToggle: (FpDeviceState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val podPx = with(density) { 40.dp.toPx() }

    Box(modifier = modifier.fillMaxSize()) {
        devices.forEach { d ->
            val anchor = anchorsPx[d.doc.id] ?: return@forEach
            DevicePod(
                d = d,
                selected = d.doc.id == selectedId,
                alpha = if (d.available) 1f else 0.4f,
                onClick = { onSelect(d) },
                onLongPress = { onToggle(d) },
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (anchor.first - podPx / 2f).roundToInt(),
                            (anchor.second - podPx / 2f).roundToInt(),
                        )
                    },
            )
        }
    }
}

@Composable
private fun DevicePod(
    d: FpDeviceState,
    selected: Boolean,
    alpha: Float,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val tint = FpTint.domain(d.domain)
    val shape = HyperStyle.shape(14.dp)

    Box(modifier = modifier.alpha(alpha), contentAlignment = Alignment.TopCenter) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(shape)
                .background(
                    if (d.on) Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.72f)))
                    else Brush.linearGradient(listOf(p.bgGlass2, p.bgGlass2)),
                )
                .border(
                    BorderStroke(
                        if (selected) 2.dp else 1.dp,
                        when {
                            selected -> tint
                            d.on -> Color.White.copy(alpha = 0.5f)
                            else -> p.hairline
                        },
                    ),
                    shape,
                )
                .pointerInput(d.entityId, d.on) {
                    detectTapGestures(
                        onTap = { onClick() },
                        onLongPress = { onLongPress() },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = FpIcons.domain(d.domain),
                contentDescription = d.name,
                tint = if (d.on) Color(0xFF0B0D10) else p.textMid,
                modifier = Modifier.size(18.dp),
            )
        }

        if (selected) {
            Row(
                modifier = Modifier
                    .offset(y = 44.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.94f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = d.badge,
                    style = t.fontXS.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = Color(0xFF0B0D10),
                )
            }
        }
    }
}
