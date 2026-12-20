package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.ui.card.CardCanvas
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkPickerAction
import cn.stickykee.nativeapp.ui.design.SkPickerCard
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 小米桌面式图标组展开面板：居中磨砂卡片，4 列图标网格。
 * 常态点击图标直接执行（开应用 / 控制实体 / 开抽屉）；编辑态右上角「−」把图标移回桌面。
 */
@Composable
internal fun FolderPanel(
    folder: LauncherItem,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    onToggleEdit: () -> Unit,
    onRename: () -> Unit,
    onAdd: () -> Unit,
    onRemoveChild: (String) -> Unit,
    onTapChild: (LauncherItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val d = LocalDensity.current
    val shape = RoundedCornerShape(28.dp)
    val kids = folder.children

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(p.scrim.copy(alpha = 0.36f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
            val cardW = (maxWidth - 32.dp).coerceAtMost(430.dp)
            // 横屏/小屏时按可用高度收缩网格，避免下半部分被卡片裁掉还无法滚动
            val gridMaxH = (maxHeight - 196.dp).coerceIn(120.dp, 380.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(cardW)
                    .heightIn(max = (maxHeight - 48.dp).coerceAtLeast(220.dp))
                    .clip(shape)
                    .background(Sk.surface())
                    .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = folder.name.ifBlank { "图标组" },
                            style = SkType.title,
                            color = p.textHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${kids.size} 个图标",
                            style = SkType.sub,
                            color = p.textMid,
                            maxLines = 1,
                        )
                    }
                    FolderHeaderIcon(Icons.Outlined.Add, "添加图标", p.textHi, onAdd)
                    FolderHeaderIcon(Icons.Outlined.Edit, "重命名图标组", p.textHi, onRename)
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(t.radiusPill))
                            .background(if (editing) p.accent else Sk.surfaceHigh())
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onToggleEdit,
                            )
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (editing) "完成" else "编辑",
                            style = SkType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                            color = if (editing) p.onAccent else p.textHi,
                            maxLines = 1,
                        )
                    }
                    FolderHeaderIcon(Icons.Outlined.Close, "关闭图标组", p.textMid, onDismiss)
                }

                Spacer(Modifier.height(12.dp))

                val cellPx = with(d) { 54.dp.toPx() }
                if (kids.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("图标组还是空的", style = SkType.body, color = p.textMid)
                        Spacer(Modifier.height(6.dp))
                        Text("点右上角「＋」把设备或应用放进来", style = SkType.sub, color = p.textLow)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.fillMaxWidth().heightIn(max = gridMaxH),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(kids, key = { itemKey(it) }) { child ->
                            val childKey = itemKey(child)
                            val childEntity = entities[itemEntityId(child)]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(
                                        enabled = !editing,
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { onTapChild(child) },
                                    )
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    IconVisual(
                                        item = child,
                                        entity = childEntity,
                                        entities = entities,
                                        blockW = cellPx,
                                        blockH = cellPx,
                                        now = now,
                                        canvas = canvas,
                                        cardOf = cardOf,
                                        entryKey = childKey,
                                    )
                                    if (editing) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(p.err, CircleShape)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = { onRemoveChild(childKey) },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "−",
                                                style = SkType.body.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 15.sp,
                                                    lineHeight = 15.sp,
                                                ),
                                                color = Color.White,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = iconLabel(child, childEntity, childKey),
                                    style = SkType.sub.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp),
                                    color = p.textHi,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                if (editing && kids.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "点图标右上角「−」移出到桌面",
                        style = SkType.sub,
                        color = p.textLow,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderHeaderIcon(
    glyph: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Sk.surfaceHigh())
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, contentDescription = description, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/**
 * 长按桌面图标 →「移入图标组」后选择目标组（或新建）。
 * 列表列出所有页上的图标组，点击即可原子迁移，不要求源图标与目标组在同一页。
 */
@Composable
internal fun FolderPickerSheet(
    sourceLabel: String,
    folders: List<LauncherItem>,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    onNew: () -> Unit,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    SkPickerCard(
        title = "移入图标组",
        onDismiss = onDismiss,
        footer = {
            SkPickerAction("取消", onClick = onDismiss, modifier = Modifier.weight(1f))
        },
    ) {
        Text(
            text = "把「$sourceLabel」放进：",
            style = SkType.sub,
            color = p.textMid,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FolderPickerRow(
                glyph = Icons.Outlined.Add,
                title = "新建图标组",
                subtitle = "创建新组并放入该图标",
                shape = shape,
                onClick = onNew,
            )
            folders.forEach { folder ->
                val key = itemKey(folder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(Sk.surfaceHigh(), shape)
                        .border(1.dp, p.hairline, shape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onPick(key) },
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FolderVisual(
                        item = folder,
                        entities = entities,
                        now = now,
                        canvas = canvas,
                        cardOf = cardOf,
                        size = 42.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = folder.name.ifBlank { "图标组" },
                            style = SkType.body.copy(fontWeight = FontWeight.Medium),
                            color = p.textHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${folder.children.size} 个图标",
                            style = SkType.sub,
                            color = p.textMid,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderPickerRow(
    glyph: ImageVector,
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.accentPale, shape)
            .border(1.dp, p.accent.copy(alpha = 0.45f), shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(p.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(glyph, contentDescription = null, tint = p.onAccent, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = SkType.body.copy(fontWeight = FontWeight.SemiBold), color = p.accentInk, maxLines = 1)
            Text(subtitle, style = SkType.sub, color = p.textMid, maxLines = 1)
        }
    }
}