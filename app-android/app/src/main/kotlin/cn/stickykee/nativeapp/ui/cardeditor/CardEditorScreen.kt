package cn.stickykee.nativeapp.ui.cardeditor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.CARD_LABELS
import cn.stickykee.nativeapp.common.model.CARD_GLYPHS
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.card.CardCanvas
import cn.stickykee.nativeapp.ui.card.CardView
import cn.stickykee.nativeapp.ui.card.CARD_CELL_HEIGHT
import cn.stickykee.nativeapp.ui.card.REMOTE_SERVICE_OPTIONS
import cn.stickykee.nativeapp.ui.card.cardCanvas
import cn.stickykee.nativeapp.ui.card.evalWhen
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.io.File

/**
 * 原生卡片编辑器（照搬 docs/apk-card-designer-prototype.html）：
 * 顶栏（返回 / 撤销 / 更多 / 保存）+ 实时预览 stage + inspector（卡片设置 / 卡片内容 /
 * 编辑内容 / 高级设置）+ 元素抽屉 + 高级 JSON 面板。
 * 渲染复用 ui/card/CardView + CardRuntime，保证「预览所见 = 主页所得」。
 */

@Composable
fun CardEditorScreen(
    cardApi: CardApi,
    entityApi: EntityApi,
    store: EntityStateStore,
    card: NativeCard,
    onSave: (NativeCard) -> Unit,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val entities by store.states.collectAsState()

    val state = remember(card) { CardEditorState(card) }

    // 预览缩放（仅影响查看，不改卡片格数）
    var zoom by remember { mutableStateOf(1f) }

    // 进页面拉一次全量实体：编辑器预览与主页共用同一实时数据源
    LaunchedEffect(entityApi) {
        runCatching { entityApi.listEntities() }.onSuccess { store.applyReplace(it) }
    }

    // 原型 toast：由 SnackbarHost 承载
    LaunchedEffect(state.toastTick) {
        if (state.toastTick > 0) snackbar.showSnackbar(state.toastMessage)
    }

    // 原型 Esc：手机上映射为系统返回 —— 优先关闭浮层，其次返回
    BackHandler {
        when {
            state.moreMenuOpen -> state.moreMenuOpen = false
            state.jsonOpen -> state.jsonOpen = false
            state.drawerOpen -> state.drawerOpen = false
            else -> onBack()
        }
    }

    // cardApi 保留在签名里（保存由调用方写回布局），编辑器只负责 toast
    val canvas = cardCanvas(p, state.previewTheme == "dark")
    val values = state.values(entities)

    fun copyJson() {
        clipboard.setText(AnnotatedString(state.encodeCard()))
        state.toast("卡片 JSON 已复制到剪贴板")
        state.moreMenuOpen = false
    }

    fun exportJson() {
        val dir = context.getExternalFilesDir(null) ?: context.cacheDir
        val file = File(dir, "${state.card.id.ifBlank { "card" }}.json")
        runCatching { file.writeText(state.encodeCard()) }
            .onSuccess { state.toast("已导出 ${file.absolutePath}") }
            .onFailure { state.toast("导出失败：${it.message.orEmpty()}") }
        state.moreMenuOpen = false
    }

    fun save() {
        onSave(normalizeCard(state.card))
        state.toast("卡片已保存")
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SkTopBar(
                    title = state.card.title.ifBlank { "编辑卡片" },
                    onBack = onBack,
                    actions = {
                        SkIconButton(
                            icon = Icons.Rounded.Undo,
                            contentDescription = "撤销",
                            onClick = { if (state.canUndo()) state.undo() },
                            tint = if (state.canUndo()) p.textHi else p.textLow,
                        )
                        SkIconButton(
                            icon = Icons.Rounded.MoreVert,
                            contentDescription = "更多",
                            onClick = { state.moreMenuOpen = !state.moreMenuOpen },
                        )
                        Spacer(Modifier.width(4.dp))
                        Box(
                            modifier = Modifier
                                .height(38.dp)
                                .background(p.accent, CircleShape)
                                .clip(CircleShape)
                                .clickable { save() }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "保存",
                                style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
                                color = p.onAccent,
                            )
                        }
                    },
                )
            },
        ) { padding ->
            val activeNode = state.currentNode
            val nodeSelected = state.selectedIndex in state.card.nodes.indices

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                // 主角舞台：卡片本体实时预览，可缩放；点元素选中，点空白回到卡片级
                Box(Modifier.weight(0.72f).fillMaxWidth()) {
                    StagePreview(
                        state = state,
                        canvas = canvas,
                        values = values,
                        zoom = zoom,
                        onZoom = { zoom = it },
                        onPickNode = { state.selectNode(it) },
                        onClearSelection = { state.selectedIndex = -1 },
                    )
                }

                // 底部上下文面板：圆角上提，只围绕当前选中对象（卡片 / 元素 / 遥控器）
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = t.radiusSheet, topEnd = t.radiusSheet))
                        .background(p.bgGlass1),
                ) {
                    EditorContextBar(
                        state = state,
                        entities = entities,
                        nodeSelected = nodeSelected,
                        onAddNode = { state.drawerOpen = true },
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(t.space2),
                    ) {
                        when {
                            state.card.type == "remote" -> RemoteKeysSection(state, entities)
                            nodeSelected && activeNode != null -> NodeInspector(state, entities)
                            else -> CardInspector(state)
                        }
                        AdvancedCard(state, entities)
                        Spacer(Modifier.height(t.space3))
                    }
                }
            }
        }

        // 元素抽屉（原型 .library.open + backdrop，点遮罩关闭）
        if (state.drawerOpen) {
            GlassSheet(title = "添加内容", onDismissRequest = { state.drawerOpen = false }) {
                Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    NODE_GROUPS.forEach { group ->
                        if (group.collapsible && !state.moreTypesOpen) return@forEach
                        Text(group.title, style = t.fontXS.copy(color = p.textMid))
                        group.items.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightInMinTouch()
                                    .clickable { state.addNode(item.type) }
                                    .padding(vertical = t.space1),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(t.space2),
                            ) {
                                Text(item.glyph, style = t.fontLG.copy(color = p.accentInk))
                                Column {
                                    Text(item.label, style = t.fontMD.copy(color = p.textHi))
                                    Text(item.hint, style = t.fontXS.copy(color = p.textLow))
                                }
                            }
                        }
                    }
                    EditorButton("更多内容类型", onClick = { state.moreTypesOpen = !state.moreTypesOpen })
                    Text("点选即可添加，预览会同步更新。", style = t.fontXS.copy(color = p.textLow))
                }
            }
        }

        // 高级 JSON 面板（仅 open 时显示）
        if (state.jsonOpen) {
            GlassSheet(title = "高级编辑 · 卡片 JSON", onDismissRequest = { state.jsonOpen = false }) {
                Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    FieldTextArea("卡片 JSON", state.jsonText, { state.updateJsonText(it) }, lines = 10)
                    if (state.jsonError.isNotEmpty()) {
                        Text(state.jsonError, style = t.fontSM.copy(color = p.err))
                    }
                    EditorButton("应用 JSON", onClick = { state.applyJson() }, primary = true)
                    Text("示例值仅用于预览，不会写入 JSON。", style = t.fontXS.copy(color = p.textLow))
                }
            }
        }

        // ⋮ 更多菜单：点外部关闭
        if (state.moreMenuOpen) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { state.moreMenuOpen = false },
                        ),
                )
                GlassCard(modifier = Modifier.align(Alignment.TopEnd).padding(t.space2)) {
                    Column(verticalArrangement = Arrangement.spacedBy(t.space0)) {
                        MenuAction("恢复示例卡片", onClick = { state.restoreDemo(); state.moreMenuOpen = false })
                        MenuAction("复制卡片 JSON", onClick = { copyJson() })
                        MenuAction("导出 JSON 文件", onClick = { exportJson() })
                        MenuAction("高级 JSON", onClick = { state.jsonOpen = true; state.moreMenuOpen = false })
                    }
                }
            }
        }
        // 状态栏下方抽屉：滑出后自动收回，纯浮层不挤压编辑区
        AppSnackbarHost(snackbar)
    }
}

// ---------- 实时预览主角 ----------


@Composable
private fun StagePreview(
    state: CardEditorState,
    canvas: CardCanvas,
    values: Map<String, String>,
    zoom: Float,
    onZoom: (Float) -> Unit,
    onPickNode: (Int) -> Unit,
    onClearSelection: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val card = state.card
    val columns = if (state.previewMode == "wall") 4 else 2
    val zoomSteps = listOf(0.75f, 1f, 1.25f, 1.5f)
    val zoomIndex = zoomSteps.indexOfFirst { kotlin.math.abs(it - zoom) < 0.01f }.coerceAtLeast(0)

    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            SegmentedControl(
                options = listOf("浅色", "深色"),
                selectedIndex = if (state.previewTheme == "dark") 1 else 0,
                onSelect = { state.previewTheme = if (it == 1) "dark" else "light" },
                modifier = Modifier.width(110.dp),
            )
        }

        // 预览画布：点空白取消元素选中；卡片本体缩放查看
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(canvas.bg, RoundedCornerShape(t.radiusCard))
                .border(t.strokeWidth, canvas.line, RoundedCornerShape(t.radiusCard))
                .padding(t.space2),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("我的家", style = t.fontSM.copy(color = canvas.mid), modifier = Modifier.weight(1f))
                    Text(if (state.previewMode == "wall") "面板布局" else "手机布局", style = t.fontXS.copy(color = canvas.quiet))
                }
                val span = card.w.coerceIn(1, columns)
                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    Box(
                        modifier = Modifier
                            .weight(span.toFloat())
                            .height(CARD_CELL_HEIGHT * card.h.coerceIn(1, 4))
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClearSelection),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom }) {
                            CardView(
                                card = card,
                                canvas = canvas,
                                values = values,
                                selectedNodeIndex = state.selectedIndex,
                                onNodeClick = onPickNode,
                                onNodeAction = { node ->
                                    val target = node.svc.ifBlank { node.link }
                                    if (target.isNotEmpty()) state.toast("预览动作：$target")
                                },
                                highlightSelected = true,
                                emptyMessage = "点「添加元素」开始搭建",
                            )
                        }
                    }
                    if (span < columns) {
                        Box(modifier = Modifier.weight((columns - span).toFloat()).height(CARD_CELL_HEIGHT * card.h.coerceIn(1, 4)))
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            SegmentedControl(
                options = listOf("手机 · 2 列", "面板 · 4 列"),
                selectedIndex = if (state.previewMode == "wall") 1 else 0,
                onSelect = { state.previewMode = if (it == 1) "wall" else "phone" },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(t.space1))
            ZoomStepper(
                value = zoom,
                canDec = zoomIndex > 0,
                canInc = zoomIndex < zoomSteps.size - 1,
                onDec = { onZoom(zoomSteps[(zoomIndex - 1).coerceAtLeast(0)]) },
                onInc = { onZoom(zoomSteps[(zoomIndex + 1).coerceAtMost(zoomSteps.size - 1)]) },
                label = "${(zoom * 100).toInt()}%",
            )
        }
    }
}

@Composable
private fun ZoomStepper(
    value: Float,
    canDec: Boolean,
    canInc: Boolean,
    onDec: () -> Unit,
    onInc: () -> Unit,
    label: String,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space1)) {
        StepButton(Icons.Outlined.Remove, enabled = canDec, onClick = onDec)
        Text(label, style = t.fontXS.copy(color = p.textMid), modifier = Modifier.width(44.dp), textAlign = TextAlign.Center)
        StepButton(Icons.Outlined.Add, enabled = canInc, onClick = onInc)
    }
}

// ---------- inspector ----------

@Composable
private fun EditorContextBar(
    state: CardEditorState,
    entities: Map<String, DisplayEntity>,
    nodeSelected: Boolean,
    onAddNode: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val card = state.card
    val isRemote = card.type == "remote"
    val index = state.selectedIndex
    val last = card.nodes.size - 1
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = t.space2, vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(t.space0)) {
            when {
                isRemote -> {
                    Text("遥控器 · ${card.keys.size} 键", style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold))
                    Text("为每个按键绑定可控实体与命令", style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                }
                nodeSelected && state.currentNode != null -> {
                    val node = state.currentNode!!
                    Text(CARD_LABELS[node.t] ?: node.t, style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold))
                    Text(state.summaryFor(node, entities), style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                }
                else -> {
                    val hiddenCount = card.nodes.count { !evalWhen(it.whenExpr, state.values(entities)) }
                    val summary = buildString {
                        append("${card.w} × ${card.h} 格 · ${card.nodes.size} 项")
                        if (hiddenCount > 0) append(" · 隐藏 $hiddenCount")
                    }
                    Text("卡片", style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold))
                    Text(summary, style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                }
            }
        }
        when {
            isRemote -> Unit
            nodeSelected && state.currentNode != null -> {
                StepButton(Icons.Outlined.ArrowUpward, enabled = index > 0, onClick = { state.moveNode(index, index - 1) })
                StepButton(Icons.Outlined.ArrowDownward, enabled = index < last, onClick = { state.moveNode(index, index + 1) })
                StepButton(Icons.Outlined.ContentCopy, enabled = true, onClick = { state.duplicateNode() })
                StepButton(Icons.Outlined.Delete, enabled = true, onClick = { state.removeNode(index) }, tint = p.err)
            }
            else -> EditorButton("添加元素", onClick = onAddNode, primary = true)
        }
    }
}

@Composable
private fun CardInspector(state: CardEditorState) {
    val p = LocalPalette.current
    val t = DesignTokens
    val card = state.card

    GlassCard(modifier = Modifier.padding(horizontal = t.space2)) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
            FieldLine("卡片名称", card.title, { state.updateCardField("title", it) })

            Text("图标", style = t.fontXS.copy(color = p.textMid))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                ICON_OPTIONS.forEach { (key, _) ->
                    IconChip(
                        glyph = CARD_GLYPHS[key] ?: "◈",
                        selected = card.icon == key,
                        onClick = { state.updateCardField("icon", key) },
                    )
                }
            }

            Text("强调色", style = t.fontXS.copy(color = p.textMid))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                CARD_COLOR_OPTIONS.forEach { (key, name) ->
                    ColorDot(key, name, card.color == key) { state.updateCardField("color", key) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SizeStepper(
                    label = "宽度",
                    value = card.w,
                    onDec = { state.updateCardField("w", (card.w - 1).coerceIn(1, 4).toString()) },
                    onInc = { state.updateCardField("w", (card.w + 1).coerceIn(1, 4).toString()) },
                    modifier = Modifier.weight(1f),
                )
                SizeStepper(
                    label = "高度",
                    value = card.h,
                    onDec = { state.updateCardField("h", (card.h - 1).coerceIn(1, 4).toString()) },
                    onInc = { state.updateCardField("h", (card.h + 1).coerceIn(1, 4).toString()) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun IconChip(
    glyph: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(shape)
            .background(if (selected) p.accentPale else p.bgGlass2, shape)
            .border(t.strokeWidth, if (selected) p.accent else p.hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = t.fontMD.copy(color = if (selected) p.accentInk else p.textHi))
    }
}

@Composable
private fun ColorDot(
    key: String,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val color = when (key) {
        "ok" -> p.ok
        "warn" -> p.warn
        "err" -> p.err
        "info" -> p.info
        else -> p.accent
    }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(color)
            .border(t.strokeWidth, if (selected) p.textHi else Color.Transparent, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Text("✓", style = t.fontSM.copy(color = p.onAccent))
    }
}

@Composable
private fun SizeStepper(
    label: String,
    value: Int,
    onDec: () -> Unit,
    onInc: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(t.space0)) {
        Text(label, style = t.fontXS.copy(color = p.textMid))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space1)) {
            StepButton(Icons.Outlined.Remove, enabled = value > 1, onClick = onDec, modifier = Modifier.weight(1f))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("$value 格", style = t.fontMD.copy(color = p.textHi))
            }
            StepButton(Icons.Outlined.Add, enabled = value < 4, onClick = onInc, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun StepButton(
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(shape)
            .background(p.bgGlass1, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint ?: if (enabled) p.textMid else p.textLow, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun NodeInspector(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens
    val node = state.currentNode ?: return
    val hidden = !evalWhen(node.whenExpr, state.values(entities))
    val bindingIndex = state.referencedBindingIndex(node)
    val binding = state.card.bindings.getOrNull(bindingIndex)

    GlassCard(modifier = Modifier.padding(horizontal = t.space2)) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
            if (hidden) {
                Text("当前条件下该元素会被隐藏", style = t.fontXS.copy(color = p.err))
            }

            when (node.t) {
                "list" -> FieldTextArea("列表内容（每行一项）", node.items.joinToString("\n"), { state.updateNodeField("items", it) }, lines = 4)
                "sparkline" -> FieldTextArea("数据序列（逗号分隔）", node.points.joinToString(", "), { state.updateNodeField("points", it) }, lines = 2)
                "pie" -> FieldTextArea(
                    "分段（每行 标签=数值）",
                    node.segments.joinToString("\n") { "${it.label}=${it.value}" },
                    { state.updateNodeField("segments", it) },
                    lines = 4,
                )
                else -> FieldLine("显示内容", node.text, { state.updateNodeField("text", it) })
            }

            // 数据来源：就近绑定实体（真实实体 + 示例实体）
            if (node.t == "value" || node.t == "bar" || node.t == "gauge") {
                if (binding != null) {
                    val options = buildList {
                        entities.forEach { (id, e) -> add(id to e.friendlyName.ifBlank { id }) }
                        DEMO_ENTITIES.forEach { add(it.entity to it.name) }
                        if (binding.entity.isNotBlank() && none { it.first == binding.entity }) {
                            add(binding.entity to "当前设备")
                        }
                    }.distinctBy { it.first }
                    OptionRow("数据来源", options, binding.entity) { entity ->
                        val demo = DEMO_ENTITIES.firstOrNull { it.entity == entity }
                        if (demo != null) state.selectEntity(bindingIndex, demo)
                        else state.updateBinding(bindingIndex, "entity", entity)
                    }
                } else {
                    Text("该元素引用的变量还没绑定实体，可在下方「数据绑定」里添加。", style = t.fontXS.copy(color = p.textLow))
                }
            }
            if (node.t == "button") FieldLine("HA 服务（svc）", node.svc, { state.updateNodeField("svc", it) })

            if (node.t == "bar" || node.t == "gauge") {
                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    FieldLine("最小值", node.min.toString(), { state.updateNodeField("min", it) }, modifier = Modifier.weight(1f))
                    FieldLine("最大值", node.max.toString(), { state.updateNodeField("max", it) }, modifier = Modifier.weight(1f))
                }
            }

            if (node.t in STYLED_TYPES) OptionRow("样式", STYLE_OPTIONS, node.style) { state.updateNodeField("style", it) }
            if (node.t in TONED_TYPES) OptionRow("色调", TONE_OPTIONS, node.tone) { state.updateNodeField("tone", it) }

            FieldLine("显示条件（可选，{{变量}} 或 {{变量}} == 值）", node.whenExpr, { state.updateNodeField("when", it) })
        }
    }
}

@Composable
private fun RemoteKeysSection(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
        SectionHeader("按键绑定", actionContent = {
            Text("${state.card.keys.size} 键", style = t.fontXS.copy(color = p.textMid))
        })
        state.card.keys.forEachIndexed { index, key ->
            RemoteKeyRow(index, key, entities, state)
        }
    }
}

@Composable
private fun RemoteKeyRow(
    index: Int,
    key: RemoteKey,
    entities: Map<String, DisplayEntity>,
    state: CardEditorState,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val def = remoteKeyDef(key.key)
    GlassCard {
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                Icon(def.icon, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp))
                Text(
                    key.label.ifBlank { def.label },
                    style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold),
                )
            }
            RemoteEntityPicker(key.entity, entities) { state.updateKey(index, "entity", it) }
            OptionRow("服务", REMOTE_SERVICE_OPTIONS, key.service) { state.updateKey(index, "service", it) }
            if (key.service == "send_command") {
                FieldLine("命令名", key.command, { state.updateKey(index, "command", it) })
            }
        }
    }
}

/** 遥控器按键优先列出的可控域，其余域排在后面。 */
private val REMOTE_PRIORITY_DOMAINS = listOf(
    "remote", "media_player", "switch", "plug", "valve", "light",
    "climate", "cover", "fan", "humidifier", "siren", "group", "script", "scene",
)

@Composable
private fun RemoteEntityPicker(
    selected: String,
    entities: Map<String, DisplayEntity>,
    onPick: (String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var sheetOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val label = entities[selected]?.friendlyName?.takeIf { it.isNotBlank() }
        ?: selected.ifBlank { "未绑定" }

    Column(verticalArrangement = Arrangement.spacedBy(t.space0)) {
        Text("绑定实体", style = t.fontXS.copy(color = p.textMid))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.radiusChip))
                .background(p.bgGlass1)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusChip))
                .clickable { sheetOpen = true }
                .padding(t.space2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            Text(
                label,
                style = t.fontMD.copy(color = if (selected.isBlank()) p.textLow else p.textHi),
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, tint = p.textMid)
        }
    }

    if (sheetOpen) {
        val q = query.trim().lowercase()
        val ordered = entities.values.sortedWith { a, b ->
            val pa = REMOTE_PRIORITY_DOMAINS.indexOf(a.domain).let { if (it < 0) REMOTE_PRIORITY_DOMAINS.size else it }
            val pb = REMOTE_PRIORITY_DOMAINS.indexOf(b.domain).let { if (it < 0) REMOTE_PRIORITY_DOMAINS.size else it }
            if (pa != pb) pa.compareTo(pb) else a.friendlyName.compareTo(b.friendlyName, true)
        }
        val filtered = ordered.filter {
            q.isBlank() ||
                it.friendlyName.lowercase().contains(q) ||
                it.entityId.lowercase().contains(q)
        }
        GlassSheet(title = "绑定实体", onDismissRequest = { sheetOpen = false }, scrollableContent = true) {
            GlassField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索实体名称或 ID",
                imeAction = androidx.compose.ui.text.input.ImeAction.Done,
            )
            Spacer(Modifier.height(t.space1))
            EntitySheetRow(
                title = "未绑定",
                subtitle = "不发送实体指令",
                selected = selected.isBlank(),
                onClick = { onPick(""); sheetOpen = false },
            )
            if (filtered.isEmpty()) {
                Text(
                    if (entities.isEmpty()) "当前还没有可用实体" else "没有匹配的实体",
                    style = t.fontSM.copy(color = p.textLow),
                    modifier = Modifier.padding(vertical = t.space2),
                )
            } else {
                filtered.forEach { e ->
                    EntitySheetRow(
                        title = e.friendlyName.ifBlank { e.entityId },
                        subtitle = e.entityId,
                        selected = e.entityId == selected,
                        onClick = { onPick(e.entityId); sheetOpen = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun EntitySheetRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightInMinTouch()
            .clip(RoundedCornerShape(t.radiusChip))
            .background(if (selected) p.accentPale else p.bgGlass1)
            .clickable(onClick = onClick)
            .padding(horizontal = t.space2, vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(t.space0)) {
            Text(title, style = t.fontMD.copy(color = if (selected) p.accentInk else p.textHi), maxLines = 1)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = t.fontXS.copy(color = p.textLow), maxLines = 1)
            }
        }
        if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = "已选", tint = p.accentInk, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun AdvancedCard(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens

    GlassCard(modifier = Modifier.padding(horizontal = t.space2)) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            SectionHeader("高级设置", actionContent = { EditorButton(if (state.advancedOpen) "收起" else "展开", onClick = { state.advancedOpen = !state.advancedOpen }) })
            if (!state.advancedOpen) return@GlassCard

        // 数据绑定（上限 4）
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            Text(
                "数据绑定（最多 4 个，当前 ${state.card.bindings.size} 个）",
                style = t.fontSM.copy(color = p.textHi),
            )
            state.card.bindings.forEachIndexed { index, binding ->
                Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        Text("绑定 ${index + 1}", style = t.fontSM.copy(color = p.textMid), modifier = Modifier.weight(1f))
                        TopAction("×", enabled = state.card.bindings.size > 1, onClick = { state.removeBinding(index) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        FieldLine("变量名 as", binding.alias, { state.updateBinding(index, "as", it) }, modifier = Modifier.weight(1f))
                        FieldLine("单位 unit", binding.unit, { state.updateBinding(index, "unit", it) }, modifier = Modifier.weight(1f))
                    }
                    FieldLine("实体 entity", binding.entity, { state.updateBinding(index, "entity", it) })
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        FieldLine("小数位 0-6", binding.precision.toString(), { state.updateBinding(index, "precision", it) }, keyboardNumber = true, modifier = Modifier.weight(1f))
                        FieldLine("示例值（仅预览）", state.samples[binding.alias].orEmpty(), { state.setSample(binding.alias, it) }, modifier = Modifier.weight(1f))
                    }
                    FieldLine("状态映射（key=value，逗号分隔）", binding.map.entries.joinToString(", ") { "${it.key}=${it.value}" }, { state.updateBinding(index, "map", it) })
                }
            }
            EditorButton("添加绑定", onClick = { state.addBinding() }, enabled = state.card.bindings.size < 4)
        }

        EditorButton("清空所有内容", onClick = { state.clearNodes() })

        // 交互动作
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            Text("交互动作（${state.card.actions.size} 个）", style = t.fontSM.copy(color = p.textHi))
            state.card.actions.forEachIndexed { index, action ->
                Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        Text("动作 ${index + 1}", style = t.fontSM.copy(color = p.textMid), modifier = Modifier.weight(1f))
                        TopAction("×", enabled = true, onClick = { state.removeAction(index) })
                    }
                    OptionRow("触发", ACTION_ON_OPTIONS, action.on) { state.updateAction(index, "on", it) }
                    FieldLine("服务 svc（与 link 互斥）", action.svc, { state.updateAction(index, "svc", it) })
                    FieldLine("跳转 link（与 svc 互斥）", action.link, { state.updateAction(index, "link", it) })
                }
            }
            EditorButton("添加动作", onClick = { state.addAction() })
        }

        // 检查
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            Text("检查", style = t.fontSM.copy(color = p.textHi))
            val issues = state.issues()
            if (issues.isEmpty()) {
                Text("未发现问题，可导出。", style = t.fontSM.copy(color = p.ok))
            } else {
                issues.take(6).forEach { Text(it, style = t.fontSM.copy(color = p.err)) }
            }
        }
    }
    }
}

// ---------- 小工具组件 ----------

private val STYLED_TYPES = setOf("value", "label", "icon", "chip", "toggle", "button", "list", "sparkline", "gauge", "pie")
private val TONED_TYPES = setOf("value", "label", "icon", "chip", "toggle", "button", "bar", "sparkline", "gauge", "pie")

private fun chipTone(value: String): ChipTone = when (value) {
    "primary" -> ChipTone.Accent
    "ok" -> ChipTone.Ok
    "warn" -> ChipTone.Warn
    "err" -> ChipTone.Err
    else -> ChipTone.Neutral
}

@Composable
private fun TopAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Text(
        text = text,
        style = t.fontLG.copy(color = if (enabled) p.textHi else p.textLow),
        modifier = Modifier
            .height(t.minTouch)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = t.space1),
    )
}

@Composable
private fun EditorButton(text: String, onClick: () -> Unit, enabled: Boolean = true, primary: Boolean = false) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusPill)
    Row(
        modifier = Modifier
            .heightInMinTouch()
            .background(if (primary) p.accent else p.bgGlass2, shape)
            .border(t.strokeWidth, if (primary) p.accent else p.hairline, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = t.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = t.fontSM.copy(color = if (primary) p.onAccent else if (enabled) p.textHi else p.textLow),
        )
    }
}

@Composable
private fun MenuAction(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Text(
        text = text,
        style = t.fontSM.copy(color = p.textHi),
        modifier = Modifier
            .fillMaxWidth()
            .heightInMinTouch()
            .clickable(onClick = onClick)
            .padding(horizontal = t.space2),
    )
}

@Composable
private fun FieldLine(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    keyboardNumber: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(t.space0)) {
        Text(label, style = t.fontXS.copy(color = p.textMid))
        GlassField(
            value = value,
            onValueChange = onChange,
            placeholder = label,
            keyboardType = if (keyboardNumber) KeyboardType.Number else KeyboardType.Text,
        )
    }
}

@Composable
private fun FieldTextArea(label: String, value: String, onChange: (String) -> Unit, lines: Int) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)
    Column(verticalArrangement = Arrangement.spacedBy(t.space0)) {
        Text(label, style = t.fontXS.copy(color = p.textMid))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier
                .fillMaxWidth()
                .height((lines * 22).dp)
                .background(p.bgGlass1, shape)
                .border(t.strokeWidth, p.hairline, shape)
                .padding(t.space2),
            textStyle = t.fontMD.copy(color = p.textHi),
        )
    }
}

@Composable
private fun OptionRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(t.space0)) {
        Text(label, style = t.fontXS.copy(color = p.textMid))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            options.forEach { (key, name) ->
                Chip(name, selected == key, { onPick(key) }, tone = chipTone(key))
            }
        }
    }
}

private fun Modifier.heightInMinTouch(): Modifier {
    val t = DesignTokens
    return this.height(t.minTouch)
}
