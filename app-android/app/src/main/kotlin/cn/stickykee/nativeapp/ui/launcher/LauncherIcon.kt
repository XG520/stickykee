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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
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
 *  - 点图标主体 → 唤起二级抽屉
 *  - 图标内嵌 mini 开关 / 长按图标 → 直接执行快捷操作（turn_on / turn_off）
 *  - 编辑模式 → 长按拖拽重排 + 右上角删除徽标
 * 按下缩放 0.90、拖拽抬起 1.06；中心坐标上报父层用于抽屉弹出定位。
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
    quick: Boolean,
    busy: Boolean,
    onCenter: (String, Offset) -> Unit,
    onTap: (String) -> Unit,
    onQuick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDrag: (String, Offset) -> Unit,
    onDragEnd: (String) -> Unit,
) {
    val p = LocalPalette.current
    val m = LauncherMetrics

    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState().value
    val scale = if (dragPx != Offset.Zero) 1.06f else if (pressed) m.pressScale else 1f

    val name = if (entity != null) displayName(entity) else key
    val on = entity != null && isOn(entity)
    val glyphText = DOMAIN_GLYPHS[entity?.domain] ?: "◈"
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
            onLongClick = if (quick) { { onQuick(key) } } else null,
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
                    .background(if (on) p.accentSoft else p.bgGlass1)
                    .border(1.dp, if (on) p.accent else p.hairline, shape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = glyphText,
                    style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    color = if (on) p.accentInk else p.textMid,
                )

                // 图标内嵌快捷开关：点它直接执行（命中区小于 44dp 规范，属桌面图标的有意取舍）
                if (quick && entity != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                            .size(22.dp, 12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (busy) p.warn else if (on) p.accent else p.hairlineHi)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onQuick(key) },
                            ),
                    )
                }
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
                if (quick && entity != null) {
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
                    .size(18.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(p.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onRemove(key) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "×",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    color = p.textHi,
                )
            }
        }
    }
}
