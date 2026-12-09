package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.itemKey

/**
 * 底部固定 dock 行（小米式，跨页常驻、不随左右翻页移动）：
 *  - 最多 5 个图标，紧凑列表（顺序即显示顺序）
 *  - 间距随数量自适应：≤4 个时固定间距居中排列；5 个（满）时均匀铺满整行
 *  - 非编辑态点击：实体→设备抽屉；功能→打开页面；小组件→卡片编辑器
 *  - 编辑态：右上角 × 删除；长按上拉拖出 → 移回网格；长按水平拖动 → 与相邻换位
 *  - 网格元素拖到 dock 区松手 → 按 x 坐标计算插入位置（见 [LauncherScreen]）
 *  整体透明无背景白块，与网格背景无缝衔接。
 */
@Composable
fun DockBar(
    slots: List<LauncherItem>,
    entities: Map<String, DisplayEntity>,
    now: Long,
    editing: Boolean,
    onOpenApp: (String) -> Unit,
    onOpenDrawer: (String) -> Unit,
    onEditCard: (String) -> Unit,
    onRemove: (Int) -> Unit,
    onDragOut: (Int) -> Unit,
    onSwap: (from: Int, to: Int) -> Unit,
    onCellXs: (List<Float>) -> Unit = {},
    onRecordRect: (top: Float, width: Float) -> Unit = { _, _ -> },
) {
    val p = cn.stickykee.nativeapp.ui.theme.LocalPalette.current
    val m = LauncherMetrics

    val filled = slots.mapIndexed { i, item -> i to item }
        .filter { (_, item) ->
            item.entityId.isNotBlank() || item.appId.isNotBlank() ||
                item.cardId.isNotBlank() || item.presetId.isNotBlank()
        }

    // 记录每个非空槽的根坐标 x 中心，供网格→dock 拖放计算插入位置
    val xs = remember { mutableStateListOf<Float>() }
    xs.clear()
    xs.addAll(List(filled.size) { 0f })

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = m.edge, vertical = 4.dp)
            .onGloballyPositioned { coords ->
                onRecordRect(coords.positionInRoot().y, coords.size.width.toFloat())
            },
        // 数量少时居中紧凑；5 个（满）时均匀铺满整行
        horizontalArrangement = if (filled.size >= m.dockSlots) {
            Arrangement.SpaceEvenly
        } else {
            Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        filled.forEach { (slot, item) ->
            DockCell(
                item = item,
                slot = slot,
                entity = entities[item.entityId],
                entities = entities,
                now = now,
                editing = editing,
                onOpenApp = onOpenApp,
                onOpenDrawer = onOpenDrawer,
                onEditCard = onEditCard,
                onRemove = onRemove,
                onDragOut = onDragOut,
                onSwap = onSwap,
                onCellCenter = { x -> if (slot < xs.size) xs[slot] = x },
            )
        }
    }

    // 把每个 dock 槽的根坐标 x 中心回报给调用方（用于网格拖放插入位置）
    onCellXs(xs.toList())
}

@Composable
private fun DockCell(
    item: LauncherItem,
    slot: Int,
    entity: DisplayEntity?,
    entities: Map<String, DisplayEntity>,
    now: Long,
    editing: Boolean,
    onOpenApp: (String) -> Unit,
    onOpenDrawer: (String) -> Unit,
    onEditCard: (String) -> Unit,
    onRemove: (Int) -> Unit,
    onDragOut: (Int) -> Unit,
    onSwap: (from: Int, to: Int) -> Unit,
    onCellCenter: (Float) -> Unit,
) {
    val p = cn.stickykee.nativeapp.ui.theme.LocalPalette.current
    val m = LauncherMetrics
    val key = itemKey(item)

    // 编辑态自由拖拽位移（水平换位 + 上拉拖出）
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

    Box(
        modifier = Modifier
            .size(m.tile)
            .onGloballyPositioned { coords ->
                onCellCenter(coords.boundsInRoot().center.x)
            }
            .graphicsLayer {
                translationX = dragX
                translationY = dragY
            }
            .then(
                if (editing) {
                    Modifier.pointerInput(slot) {
                        detectDragGesturesAfterLongPress(
                            onDrag = { change, amount ->
                                change.consume()
                                dragX += amount.x
                                dragY = (dragY + amount.y).coerceAtMost(0f)
                            },
                            onDragEnd = {
                                if (dragY < -60f) {
                                    // 上拉拖出：移回网格
                                    onDragOut(slot)
                                } else if (kotlin.math.abs(dragX) > 36f) {
                                    // 水平拖动：与相邻换位（拖过半个格即交换）
                                    val target = if (dragX > 0) (slot + 1).coerceAtMost(m.dockSlots - 1)
                                    else (slot - 1).coerceAtLeast(0)
                                    if (target != slot) onSwap(slot, target)
                                }
                                dragX = 0f
                                dragY = 0f
                            },
                            onDragCancel = {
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
                        onClick = { onRemove(slot) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("×", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Color.White)
            }
        }
    }
}
