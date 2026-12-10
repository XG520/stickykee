package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

// 与桌面磨玻璃动画共用同一条曲线
/** pop 曲线跟随主题缓动（不再硬编曲线） */
internal fun popEasing() = Motion.easing

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/**
 * 二级抽屉：从图标位置弹出——起点是图标中心，终点是夹在可视区内的目标位，
 * 位移 / 缩放 / 透明度共用一条 220ms 曲线，关闭时反向 180ms 后由父层卸载。
 *
 * 内容：名称、entity_id、当前状态、电量·信号·区域·更新时间、控制入口、响应耗时。
 */
@Composable
fun DeviceDrawer(
    entity: DisplayEntity?,
    info: DeviceInfo,
    actions: List<String>,
    busy: Boolean,
    lastLatencyMs: Long,
    anchorPx: Offset,
    areaPx: IntSize,
    closing: Boolean,
    onAction: (String, Map<String, JsonElement>) -> Unit,
    onClose: () -> Unit,
    onClosed: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val m = LauncherMetrics
    val density = LocalDensity.current

    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { open = true }

    val progress = animateFloatAsState(
        targetValue = if (closing) 0f else if (open) 1f else 0f,
        animationSpec = tween(if (closing) m.dismissMs else m.popMs, easing = popEasing()),
    ).value

    LaunchedEffect(progress) {
        if (closing && progress == 0f) onClosed()
    }

    // 面板尺寸首帧用估计值定位，量到实际值后自然收敛（动画期间只调整一次）
    var panelSize by remember { mutableStateOf(IntSize.Zero) }
    val wpx = if (panelSize == IntSize.Zero) with(density) { m.panelWidth.toPx() } else panelSize.width.toFloat()
    val hpx = if (panelSize == IntSize.Zero) with(density) { 210.dp.toPx() } else panelSize.height.toFloat()
    val padPx = with(density) { m.panelPad.toPx() }

    val minCx = padPx + wpx / 2f
    val minCy = padPx + hpx / 2f
    val targetCx = anchorPx.x.coerceIn(minCx, maxOf(minCx, areaPx.width - padPx - wpx / 2f))
    val targetCy = anchorPx.y.coerceIn(minCy, maxOf(minCy, areaPx.height - padPx - hpx / 2f))

    val cx = lerp(anchorPx.x, targetCx, progress)
    val cy = lerp(anchorPx.y, targetCy, progress)
    val scale = m.entryScale + (1f - m.entryScale) * progress

    Box(modifier = Modifier.fillMaxSize()) {
        // 遮罩：点击关闭；面板本体消费触摸，避免空白穿透误关
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(p.scrim.copy(alpha = 0.45f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose,
                ),
        )

        val panelShape = RoundedCornerShape(16.dp)

        Box(
            modifier = Modifier
                .offset { IntOffset((cx - wpx / 2f).toInt(), (cy - hpx / 2f).toInt()) }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = progress
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .width(m.panelWidth)
                .onGloballyPositioned { coords -> panelSize = coords.size }
                .clip(panelShape)
                .background(p.bgGlass2, panelShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(14.dp),
        ) {
            if (entity == null) {
                Text(text = "实体已不在缓存中", style = t.fontMD.copy(color = p.textMid))
                return@Box
            }

            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = displayName(entity),
                        style = t.fontLG.copy(color = p.textHi),
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stateText(entity),
                        style = t.fontSM.copy(color = if (isOn(entity)) p.ok else p.textLow),
                    )
                }

                Text(
                    text = entity.entityId,
                    style = t.fontXS.copy(color = p.textLow),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    InfoCell("电量", info.battery ?: "—", Modifier.weight(1f))
                    InfoCell("信号", info.signal ?: "—", Modifier.weight(1f))
                    InfoCell("区域", info.area ?: "—", Modifier.weight(1f))
                    InfoCell("更新", info.updated, Modifier.weight(1f))
                }

                val svcList = actions
                if (svcList.isEmpty()) {
                    Text(
                        text = "只读实体，无可执行服务",
                        style = t.fontMD.copy(color = p.textMid),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        svcList.forEach { svc ->
                            val btnShape = RoundedCornerShape(DesignTokens.radiusChip)
                            val primary = svc == "turn_on" || svc == "lock" || svc == "open_cover"
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(btnShape)
                                    .background(if (primary) p.accent else p.bgGlass1, btnShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { onAction(svc, emptyMap()) },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = svc,
                                    style = t.fontSM.copy(color = if (primary) p.onAccent else p.textHi),
                                )
                            }
                        }
                    }
                }

                // 精细控制：亮度滑条（仅 light 且带 brightness 属性）
                val brightness = attrString(entity, "brightness")?.toIntOrNull()
                if (entity.domain == "light" && brightness != null) {
                    val frac = (brightness.coerceIn(1, 255) - 1) / 254f
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp)
                                .clip(RoundedCornerShape(DesignTokens.radiusChip))
                                .background(p.bgGlass1)
                                .pointerInput(busy) {
                                    detectTapGestures(onPress = {
                                        if (!busy) emitBrightness(size, it.x, onAction)
                                    })
                                }
                                .pointerInput(busy) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            if (!busy) emitBrightness(size, start.x, onAction)
                                        },
                                        onDrag = { change, _ ->
                                            if (!busy) emitBrightness(size, change.position.x, onAction)
                                        },
                                    )
                                },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac)
                                    .height(24.dp)
                                    .background(p.accentSoft),
                            )
                        }
                        Text(
                            text = "亮度 $brightness",
                            style = t.fontXS.copy(color = p.textLow),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "响应 ${lastLatencyMs}ms",
                        style = t.fontXS.copy(color = if (lastLatencyMs > 100L) p.warn else p.ok),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (busy) "执行中" else "点图标打开 · 点内嵌开关直接执行",
                        style = t.fontXS.copy(color = p.textLow),
                    )
                }
            }
        }
    }
}

private fun brightnessValue(fraction: Float): Int =
    (1 + fraction.coerceIn(0f, 1f) * 254f).toInt()

private fun emitBrightness(
    area: IntSize,
    x: Float,
    onAction: (String, Map<String, JsonElement>) -> Unit,
) {
    val ratio = (x / area.width.toFloat()).coerceIn(0f, 1f)
    onAction("turn_on", mapOf("brightness" to JsonPrimitive(brightnessValue(ratio))))
}

@Composable
private fun InfoCell(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens

    Column(modifier = modifier) {
        Text(text = label, style = t.fontXS.copy(color = p.textLow), maxLines = 1)
        Text(
            text = value,
            style = t.fontSM.copy(color = p.textHi),
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
