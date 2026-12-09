package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 桌面图标格（小米桌面交互语义）：
 *  - 点图标主体 → 唤起二级抽屉；长按图标 → 进入整理模式
 *  - 编辑模式 → 长按拖拽重排 + 右上角删除徽标
 * 用 Material 线性图标与柔和色底区分设备类型；不在主图标上叠放快捷开关。
 */
@Composable
fun LauncherIcon(
    key: String,
    entity: DisplayEntity?,
    cellWidth: Dp,
    cellHeight: Dp,
    editing: Boolean,
    wobbleDeg: Float,
    dragPx: Offset,
    onCenter: (String, Offset) -> Unit,
    onTap: (String) -> Unit,
    onEnterEdit: () -> Unit,
    onRemove: (String) -> Unit,
    onDrag: (String, Offset) -> Unit,
    onDragEnd: (String) -> Unit,
) {
    val p = LocalPalette.current
    val m = LauncherMetrics

    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState().value
    val scale = if (dragPx != Offset.Zero) 1.02f else if (pressed) 0.96f else 1f

    val name = entity?.let(::displayName) ?: key.removePrefix("icon:")
    val on = entity != null && isOn(entity)
    val domain = entity?.domain.orEmpty()
    val highlightActive = domain in CONTROL_DOMAINS && on
    val glyph = launcherImage(domain)
    val tint = launcherTint(domain, p)
    val shape = RoundedCornerShape(m.radius)

    val inputModifier = if (editing) {
        Modifier.pointerInput(key) {
            detectDragGesturesAfterLongPress(
                onDrag = { _, amount -> onDrag(key, amount) },
                onDragEnd = { onDragEnd(key) },
                onDragCancel = { onDragEnd(key) },
            )
        }
    } else {
        Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            onClick = { onTap(key) },
            onLongClick = onEnterEdit,
        )
    }

    Box(
        modifier = Modifier
            .size(width = cellWidth, height = cellHeight)
            .onGloballyPositioned { coords ->
                // 上报不含拖拽位移的中心：拖拽时目标格判定需要稳定参照
                onCenter(key, coords.boundsInRoot().center - dragPx)
            }
            .zIndex(if (dragPx != Offset.Zero) 4f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = if (editing) wobbleDeg else 0f
                translationX = dragPx.x
                translationY = dragPx.y
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            }
            .then(inputModifier),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(m.tile)
                    .clip(shape)
                    .background(tint.copy(alpha = if (highlightActive) 0.22f else 0.12f), shape)
                    .border(1.dp, tint.copy(alpha = if (highlightActive) 0.55f else 0.24f), shape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = glyph,
                    contentDescription = name,
                    modifier = Modifier.size(27.dp),
                    tint = tint,
                )
            }

            Column(modifier = Modifier.padding(top = m.labelGap)) {
                Text(
                    text = name,
                    style = TextStyle(fontSize = m.labelSize.sp, fontWeight = FontWeight.Medium),
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (entity != null) {
                    Text(
                        text = stateText(entity),
                        style = TextStyle(fontSize = m.stateSize.sp),
                        color = if (on) p.ok else p.textLow,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (editing) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(44.dp)
                    .zIndex(2f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = { onRemove(key) },
                    ),
                contentAlignment = Alignment.TopEnd,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(p.err),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "×",
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = Color.White,
                    )
                }
            }
        }
    }
}

private fun launcherImage(domain: String) = when (domain) {
    "light" -> Icons.Outlined.Lightbulb
    "switch" -> Icons.Outlined.PowerSettingsNew
    "fan" -> Icons.Outlined.Air
    "climate" -> Icons.Outlined.Thermostat
    "humidifier" -> Icons.Outlined.WaterDrop
    "lock" -> Icons.Outlined.Lock
    "binary_sensor", "sensor" -> Icons.Outlined.Sensors
    "weather" -> Icons.Outlined.WbSunny
    "cover" -> Icons.Outlined.Devices
    else -> Icons.Outlined.Home
}

private fun launcherTint(domain: String, palette: cn.stickykee.nativeapp.ui.theme.Palette) = when (domain) {
    "light" -> Color(0xFFE4A21A)
    "switch" -> Color(0xFF7663D6)
    "fan", "climate" -> Color(0xFF4C91D8)
    "humidifier" -> Color(0xFF249C9B)
    "lock" -> Color(0xFF8C6BBE)
    "binary_sensor" -> Color(0xFF4B9A71)
    "sensor" -> Color(0xFF438FA7)
    "weather" -> Color(0xFF4F8CCB)
    "cover" -> Color(0xFF4C9F95)
    else -> palette.accentInk
}
