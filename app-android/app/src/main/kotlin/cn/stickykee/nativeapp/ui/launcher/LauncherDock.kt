package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.ui.card.CardCanvas
import cn.stickykee.nativeapp.ui.card.CardView
import cn.stickykee.nativeapp.ui.card.cardValues
import java.lang.Math

/**
 * 底部固定 dock 行（小米 HyperOS 桌面式，跨页常驻、不随左右翻页移动）：
 *  - 最多 5 个图标，紧凑列表（顺序即显示顺序）
 *  - 间距随数量自适应：满 5 个时均匀铺满整行；不满时固定间距、整体居中对齐
 *  - 编辑态与网格图标同逻辑：整排轻微摆动；长按水平拖动时相邻图标实时让位换位（放哪算哪）
 *  - 编辑态上拉拖出 → 移回网格；右上角 × 删除
 *  - 网格图标/小组件拖到 dock 区松手 → 按 x 坐标插入对应位置（满 5 个时保持原位不收）
 *  整体透明无背景白块，与网格背景无缝衔接。
 */
@Composable
fun DockBar(
    slots: List<LauncherItem>,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    wobblePhase: Float,
    onOpenApp: (String) -> Unit,
    onOpenDrawer: (String) -> Unit,
    onEditCard: (String) -> Unit,
    onRemove: (Int) -> Unit,
    onDragOut: (Int) -> Unit,
    onReleaseOrder: (List<LauncherItem>) -> Unit,
    onCellXs: (List<Float>) -> Unit = {},
    onRecordRect: (top: Float, width: Float) -> Unit = { _, _ -> },
) {
    val p = cn.stickykee.nativeapp.ui.theme.LocalPalette.current
    val m = LauncherMetrics

    // 本地实时顺序：拖动越线即与相邻互换（图标实时让位），松手统一提交
    val order = remember { mutableStateListOf<LauncherItem>() }
    LaunchedEffect(slots) {
        val curKeys = order.map(::itemKey).toSet()
        val newKeys = slots.map(::itemKey).toSet()
        if (curKeys != newKeys || order.size != slots.size) {
            order.clear()
            order.addAll(slots)
        }
    }

    // 每个已渲染单元格的根坐标 x 中心（snapshot state，供网格拖放计算插入位置）
    val xs = remember { mutableStateOf<List<Float>>(emptyList()) }
    fun reportX(index: Int, x: Float) {
        val cur = xs.value.toMutableList()
        while (cur.size < index + 1) cur.add(0f)
        if (cur[index] != x) {
            cur[index] = x
            xs.value = cur
        }
    }

    // 实时换位阈值：半个图标 + 半个间距（px），拖过即越线让位
    val density = LocalDensity.current
    val liveThresholdPx = with(density) { (m.tile * 0.5f + m.dockGap * 0.5f).toPx() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(m.dockHeight)
            .padding(horizontal = m.edge)
            .onGloballyPositioned { coords ->
                onRecordRect(coords.positionInRoot().y, coords.size.width.toFloat())
            },
        // 数量少时居中紧凑；满 5 个时均匀铺满整行
        horizontalArrangement = if (order.size >= m.dockSlots) {
            Arrangement.SpaceEvenly
        } else {
            Arrangement.spacedBy(m.dockGap, Alignment.CenterHorizontally)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        order.forEachIndexed { fi, item ->
            DockCell(
                item = item,
                position = fi,
                count = order.size,
                entity = entities[item.entityId],
                entities = entities,
                now = now,
                canvas = canvas,
                cardOf = cardOf,
                editing = editing,
                wobblePhase = wobblePhase,
                liveThresholdPx = liveThresholdPx,
                onLiveSwap = { a, b ->
                    val tmp = order[a]
                    order[a] = order[b]
                    order[b] = tmp
                },
                onOpenApp = onOpenApp,
                onOpenDrawer = onOpenDrawer,
                onEditCard = onEditCard,
                onRemove = onRemove,
                onDragOut = onDragOut,
                onReleased = { onReleaseOrder(order.toList()) },
                onCellCenter = { x -> reportX(fi, x) },
            )
        }
    }

    // 回报每个 dock 单元格 x 中心（拖放插入位置用）
    onCellXs(xs.value)
}

@Composable
private fun DockCell(
    item: LauncherItem,
    position: Int,
    count: Int,
    entity: DisplayEntity?,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    wobblePhase: Float,
    liveThresholdPx: Float,
    onLiveSwap: (Int, Int) -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenDrawer: (String) -> Unit,
    onEditCard: (String) -> Unit,
    onRemove: (Int) -> Unit,
    onDragOut: (Int) -> Unit,
    onReleased: () -> Unit,
    onCellCenter: (Float) -> Unit,
) {
    val p = cn.stickykee.nativeapp.ui.theme.LocalPalette.current
    val m = LauncherMetrics
    val key = itemKey(item)

    // 编辑态自由拖拽位移（水平实时换位 + 上拉拖出）
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    val app = APP_ENTRIES.firstOrNull { it.appId == item.appId }
    val glyph: androidx.compose.ui.graphics.vector.ImageVector? = when (item.kind) {
        "app" -> app?.glyph
        "icon" -> launcherImage(entity?.domain.orEmpty())
        else -> PRESET_GLYPHS[item.presetId]
    }
    val tint = when (item.kind) {
        "app" -> p.accentInk
        "icon" -> launcherTint(entity?.domain.orEmpty(), p)
        else -> p.accentInk
    }
    val label: String? = when (item.kind) {
        "app" -> app?.label
        "icon" -> entity?.let(::displayName)
        "preset" -> PRESET_ENTRIES.firstOrNull { it.presetId == item.presetId }?.label
        else -> null
    }

    // 与网格图标同相位的小米式摆动（编辑态）
    val wobble: Float = if (editing) {
        kotlin.math.sin((wobblePhase + position * 0.06f) * 2.0 * Math.PI).toFloat() * m.wobbleDeg
    } else 0f

    Box(
        modifier = Modifier
            .size(m.tile)
            .onGloballyPositioned { coords ->
                onCellCenter(coords.boundsInRoot().center.x)
            }
            .clip(RoundedCornerShape(m.radius))
            .background(tint.copy(alpha = 0.12f), RoundedCornerShape(m.radius))
            .border(1.dp, tint.copy(alpha = 0.24f), RoundedCornerShape(m.radius))
            .graphicsLayer {
                translationX = dragX
                translationY = dragY
                rotationZ = wobble
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            }
            .zIndex(if (dragX != 0f || dragY != 0f) 4f else 0f)
            .then(
                if (editing) {
                    Modifier.pointerInput(position) {
                        detectDragGesturesAfterLongPress(
                            onDrag = { change, amount ->
                                change.consume()
                                var nx = dragX + amount.x
                                // 水平越线：相邻图标实时让位（放哪算哪），位移回卷到相邻格残量
                                val gap = liveThresholdPx / 2f
                                if (nx > gap && position < count - 1) {
                                    onLiveSwap(position, position + 1)
                                    nx -= gap
                                } else if (nx < -gap && position > 0) {
                                    onLiveSwap(position, position - 1)
                                    nx += gap
                                }
                                dragX = nx.coerceIn(-gap, gap)
                                dragY = (dragY + amount.y).coerceAtMost(0f)
                            },
                            onDragEnd = {
                                if (dragY < -60f) {
                                    // 上拉拖出：移回网格
                                    onDragOut(position)
                                } else {
                                    onReleased()
                                }
                                dragX = 0f
                                dragY = 0f
                            },
                            onDragCancel = {
                                onReleased()
                                dragX = 0f
                                dragY = 0f
                            },
                        )
                    }
                } else {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            when (item.kind) {
                                "app" -> onOpenApp(item.appId)
                                "icon" -> onOpenDrawer(key)
                                "widget" -> onEditCard(item.cardId)
                                else -> {}
                            }
                        },
                    )
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (item.kind) {
            "widget" -> {
                val card = item.cardId.takeIf { it.isNotBlank() }?.let(cardOf)
                if (card != null) {
                    CardView(
                        card = normalizeCard(card),
                        canvas = canvas,
                        values = cardValues(normalizeCard(card), entities),
                        modifier = Modifier
                            .size(m.tile - 8.dp)
                            .padding(2.dp),
                        emptyMessage = "—",
                        compactEmpty = true,
                    )
                } else {
                    Text("卡", style = TextStyle(fontSize = 12.sp), color = p.textMid)
                }
            }
            "preset" -> {
                if (item.presetId == "clock") {
                    Text(
                        text = remember(now) {
                            java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                .format(java.util.Date(now))
                        },
                        style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = p.textHi,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Icon(
                        imageVector = glyph ?: APP_ENTRIES.first().glyph,
                        contentDescription = label,
                        tint = tint,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            else -> {
                Icon(
                    imageVector = glyph ?: APP_ENTRIES.first().glyph,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        // 编辑态右上角 ×（删除该 dock 元素）
        if (editing) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(p.err)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onRemove(position) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("×", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Color.White)
            }
        }
    }
}
