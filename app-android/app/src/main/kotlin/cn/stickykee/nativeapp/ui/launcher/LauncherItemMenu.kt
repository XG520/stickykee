package cn.stickykee.nativeapp.ui.launcher

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkPickerAction
import cn.stickykee.nativeapp.ui.design.SkPickerCard
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeGlyphs
import kotlin.math.roundToInt

/**
 * 长按图标的动作菜单（对齐小米 / iOS 的「长按图标」浮层）。
 *
 * 结构照搬 iOS：顶上一排两枚圆形图标键（编辑 / 信息），下面是一组「圆底图标 + 文字」的
 * 动作项。整体是浮在桌面上的独立玻璃卡片，背景桌面由调用方负责模糊，这里只铺一层遮罩。
 *
 * 位置：以长按点为中心，优先向上展开；上方放不下才落到下方，并夹在安全边距内。
 * 高度要等一次测量才知道，所以第一帧先不出（alpha = 0），量到高度再淡入 —— 否则会看到
 * 菜单先出现在错误位置再跳一下。
 */
@Composable
internal fun LauncherItemMenu(
    item: LauncherItem,
    anchor: Offset,
    inDock: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onChangeIcon: () -> Unit,
    onInfo: () -> Unit,
    onMoveToDesktop: () -> Unit,
    onRebind: (() -> Unit)? = null,
    onRemoteConfig: (() -> Unit)? = null,
    onTapMode: (() -> Unit)? = null,
    tapModeLabel: String = "",
    onMoveToFolder: (() -> Unit)? = null,
    onOpenFolder: (() -> Unit)? = null,
    deleteLabel: String = "删除",
    onDelete: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val d = LocalDensity.current
    val shape = Sk.shape(26.dp)
    val menuW = 238.dp
    val gap = 14.dp

    var menuH by remember { mutableStateOf(0) }
    val visible = menuH > 0
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(120), label = "menuAlpha")
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.88f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 700f),
        label = "menuScale",
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenW = with(d) { maxWidth.toPx() }
        val screenH = with(d) { maxHeight.toPx() }
        val wPx = with(d) { menuW.toPx() }
        val gapPx = with(d) { gap.toPx() }
        val edge = with(d) { 12.dp.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(p.scrim.copy(alpha = 0.26f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )

        val x = (anchor.x - wPx / 2f).coerceIn(edge, (screenW - wPx - edge).coerceAtLeast(edge))
        val up = anchor.y - menuH - gapPx
        val y = if (menuH > 0 && up >= edge) up else (anchor.y + gapPx).coerceAtMost((screenH - menuH - edge).coerceAtLeast(edge))

        Column(
            modifier = Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .width(menuW)
                .graphicsLayer {
                    this.alpha = alpha
                    scaleX = scale
                    scaleY = scale
                }
                .onGloballyPositioned { menuH = it.size.height }
                .shadow(22.dp, shape, clip = false)
                .clip(shape)
                .background(Sk.surface())
                .border(1.dp, Color.White.copy(alpha = 0.07f), shape)
                .padding(vertical = 12.dp),
        ) {
            // 顶排：编辑 / 信息（iOS 的同款位置）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MenuRoundButton(Icons.Outlined.Edit, "重命名", p.textHi, onRename)
                MenuRoundButton(Icons.Outlined.Info, "查看信息", p.textHi, onInfo)
            }
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(p.hairline.copy(alpha = 0.6f)),
            )
            Spacer(Modifier.height(6.dp))

            if (onOpenFolder != null) MenuRow(Icons.Outlined.Folder, "打开图标组", p.accentInk, onClick = { onOpenFolder!!() })
            if (item.kind != "folder") MenuRow(Icons.Outlined.Palette, "更换图标或图片", p.accentInk, onClick = onChangeIcon)
            if (onRebind != null && item.kind != "folder") MenuRow(Icons.Outlined.Devices, "更换绑定设备", p.textMid, onClick = { onRebind!!() })
            if (onRemoteConfig != null) MenuRow(Icons.Outlined.Tune, "配置遥控器按键", p.textMid, onClick = { onRemoteConfig!!() })
            if (onTapMode != null && item.kind != "folder") MenuRow(Icons.Outlined.TouchApp, tapModeLabel, p.textMid, onClick = { onTapMode!!() })
            if (onMoveToFolder != null) MenuRow(Icons.Outlined.Folder, "移入图标组", p.textMid, onClick = { onMoveToFolder!!() })
            MenuRow(Icons.Outlined.Info, "查看信息", p.textMid, onClick = onInfo)
            if (inDock) MenuRow(Icons.Outlined.AddToHomeScreen, "移到桌面", p.textMid, onClick = onMoveToDesktop)
            if (onDelete != null) {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(1.dp)
                        .background(p.hairline.copy(alpha = 0.6f)),
                )
                MenuRow(Icons.Outlined.Delete, deleteLabel, p.err, labelColor = p.err, onClick = { onDelete!!() })
            }
            Spacer(Modifier.height(2.dp))
        }
    }
    }
}

@Composable
private fun MenuRoundButton(glyph: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    val p = LocalPalette.current
    val act by rememberUpdatedState(onClick)
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(Sk.surfaceHigh())
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { act() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun MenuRow(
    glyph: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    labelColor: Color = Color.Unspecified,
) {
    val p = LocalPalette.current
    val act by rememberUpdatedState(onClick)
    val textColor = if (labelColor != Color.Unspecified) labelColor else p.textHi
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { act() }
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Sk.surfaceHigh()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(glyph, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        }
        Text(
            text = label,
            style = SkType.body,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 重命名：留空即恢复默认名称。 */
@Composable
internal fun ItemRenameDialog(
    current: String,
    hint: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val p = LocalPalette.current
    var value by remember { mutableStateOf(current) }
    SkPickerCard(
        title = "重命名",
        onDismiss = onDismiss,
        footer = {
            SkPickerAction("恢复默认", onClick = { onConfirm("") }, modifier = Modifier.weight(1f))
            SkPickerAction("保存", onClick = { onConfirm(value.trim()) }, modifier = Modifier.weight(1f), primary = true)
        },
    ) {
        Text("显示在图标下方的名称", style = SkType.sub, color = p.textMid)
        Spacer(Modifier.height(10.dp))
        SkField(
            value = value,
            onValueChange = { if (it.length <= 24) value = it },
            placeholder = hint,
            label = null,
        )
    }
}

/**
 * 更换图标：内置字形（零 IO，跟主题走）或相册图片（拷贝进私有目录）。
 * 图片优先于字形，二者互斥，所以这里是两个独立入口而不是混在一张网格里。
 */
@Composable
internal fun ItemIconDialog(
    currentGlyph: String,
    hasImage: Boolean,
    onDismiss: () -> Unit,
    onPickGlyph: (String) -> Unit,
    onPickImage: (Uri) -> Unit,
    onReset: () -> Unit,
) {
    val p = LocalPalette.current
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onPickImage(uri) }

    SkPickerCard(
        title = "更换图标",
        onDismiss = onDismiss,
        footer = {
            SkPickerAction(
                text = "从相册选图片",
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.weight(1f),
                primary = !hasImage,
            )
            SkPickerAction("恢复默认", onClick = onReset, modifier = Modifier.weight(1f))
        },
    ) {
        Text(
            if (hasImage) "当前使用自定义图片，选一个字形会替换掉它" else "挑一个内置字形，或用自己的图片",
            style = SkType.sub,
            color = p.textMid,
        )
        Spacer(Modifier.height(12.dp))
        Box(modifier = Modifier.heightIn(340.dp).verticalScroll(rememberScrollState())) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemeGlyphs.ALL.chunked(5).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { glyph ->
                            GlyphCell(
                                glyph = glyph,
                                selected = !hasImage && currentGlyph == glyph.key,
                                modifier = Modifier.weight(1f),
                                onClick = { onPickGlyph(glyph.key) },
                            )
                        }
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlyphCell(
    glyph: ThemeGlyphs.Item,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(Sk.shape(15.dp))
                .background(if (selected) p.accent else Sk.surfaceHigh())
                .skPressable(scaleTo = 0.9f, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = glyph.icon,
                contentDescription = glyph.label,
                tint = if (selected) p.onAccent else p.accentInk,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = glyph.label,
            style = SkType.sub,
            color = if (selected) p.textHi else p.textLow,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** 查看信息：只读一行一条，不做任何操作入口。 */
@Composable
internal fun ItemInfoDialog(
    title: String,
    rows: List<Pair<String, String>>,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    SkPickerCard(
        title = "信息",
        onDismiss = onDismiss,
        footer = { SkPickerAction("关闭", onClick = onDismiss, modifier = Modifier.weight(1f), primary = true) },
    ) {
        Text(title, style = SkType.title, color = p.textHi, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { (k, v) ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        k,
                        style = SkType.sub,
                        color = p.textLow,
                        modifier = Modifier.widthIn(min = 76.dp, max = 96.dp),
                    )
                    Text(
                        v.ifBlank { "—" },
                        style = SkType.body,
                        color = p.textHi,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
