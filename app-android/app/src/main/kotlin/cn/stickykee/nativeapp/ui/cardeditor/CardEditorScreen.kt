package cn.stickykee.nativeapp.ui.cardeditor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.CARD_LABELS
import cn.stickykee.nativeapp.common.model.CardNode
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.card.CardCanvas
import cn.stickykee.nativeapp.ui.card.CardView
import cn.stickykee.nativeapp.ui.card.CARD_CELL_HEIGHT
import cn.stickykee.nativeapp.ui.card.cardCanvas
import cn.stickykee.nativeapp.ui.card.evalWhen
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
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
                    title = "编辑卡片",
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
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                StagePanel(state, canvas, values, entities)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = t.space2, vertical = t.space1),
                    verticalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    // content / appearance 两个标签（原型 .editor-tabs）
                    SegmentedControl(
                        options = listOf("内容", "样式"),
                        selectedIndex = if (state.editorTab == "appearance") 1 else 0,
                        onSelect = { state.editorTab = if (it == 1) "appearance" else "content" },
                    )
                    Inspector(state, entities)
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

// ---------- 实时预览 stage ----------


@Composable
private fun StagePanel(
    state: CardEditorState,
    canvas: CardCanvas,
    values: Map<String, String>,
    entities: Map<String, DisplayEntity>,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val card = state.card
    val columns = if (state.previewMode == "wall") 4 else 2
    val hidden = card.nodes.count { !evalWhen(it.whenExpr, values) }

    GlassCard(modifier = Modifier.fillMaxWidth().padding(t.space2)) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(t.space0)) {
                    Text("实时预览", style = t.fontLG.copy(color = p.textHi))
                    Text("${card.title} · ${card.w} × ${card.h}", style = t.fontSM.copy(color = p.textMid))
                }
                Text("示例数据", style = t.fontXS.copy(color = p.info))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SegmentedControl(
                    options = listOf("手机 · 2 列", "面板 · 4 列"),
                    selectedIndex = if (state.previewMode == "wall") 1 else 0,
                    onSelect = { state.previewMode = if (it == 1) "wall" else "phone" },
                    modifier = Modifier.weight(1f),
                )
                SegmentedControl(
                    options = listOf("浅色", "深色"),
                    selectedIndex = if (state.previewTheme == "dark") 1 else 0,
                    onSelect = { state.previewTheme = if (it == 1) "dark" else "light" },
                    modifier = Modifier.weight(1f),
                )
            }

            // 预览屏：只显示正在编辑的这张卡片（占位卡去掉，空格位留白保持格子比例）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(canvas.bg, RoundedCornerShape(t.radiusCard))
                    .border(t.strokeWidth, canvas.line, RoundedCornerShape(t.radiusCard))
                    .padding(t.space1),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("我的家", style = t.fontSM.copy(color = canvas.mid), modifier = Modifier.weight(1f))
                        Text("仪表板布局", style = t.fontXS.copy(color = canvas.quiet))
                    }
                    val span = card.w.coerceIn(1, columns)
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        Box(
                            modifier = Modifier
                                .weight(span.toFloat())
                                .height(CARD_CELL_HEIGHT * card.h.coerceIn(1, 4)),
                        ) {
                            CardView(
                                card = card,
                                canvas = canvas,
                                values = values,
                                selectedNodeIndex = state.selectedIndex,
                                onNodeClick = { index -> state.selectNode(index) },
                                onNodeAction = { node ->
                                    val target = node.svc.ifBlank { node.link }
                                    if (target.isNotEmpty()) state.toast("预览动作：$target")
                                },
                                highlightSelected = true,
                            )
                        }
                        if (span < columns) {
                            Box(modifier = Modifier.weight((columns - span).toFloat()).height(CARD_CELL_HEIGHT * card.h.coerceIn(1, 4)))
                        }
                    }
                }
            }

            // stage-foot：提示 + 元素数 / 当前选中 / 隐藏计数
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "点击预览中的元素可选中",
                    style = t.fontXS.copy(color = p.textLow),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${card.w} × ${card.h} · ${card.nodes.size} 项 · 当前选择：" +
                        (CARD_LABELS[state.currentNode?.t.orEmpty()] ?: "无") +
                        " · 隐藏：$hidden",
                    style = t.fontXS.copy(color = p.textMid),
                )
            }
        }
    }
}

// ---------- inspector ----------

@Composable
private fun Inspector(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            SectionHeader("属性", actionContent = { Text(state.inspectorKind(), style = t.fontXS.copy(color = p.textMid)) })

            // ① 卡片设置
            CardSettingsSection(state)

            if (state.editorTab == "content") {
                // ② 卡片内容
                NodeListSection(state, entities)

                // ③ 编辑内容（仅编辑态显示）
                if (state.editing) NodeEditorSection(state, entities)

                // ④ 高级设置
                AdvancedSection(state, entities)
            }
        }
    }
}

@Composable
private fun CardSettingsSection(state: CardEditorState) {
    val p = LocalPalette.current
    val t = DesignTokens
    val card = state.card

    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
        FieldLine("卡片名称", card.title, { state.updateCardField("title", it) })
        OptionRow("图标", ICON_OPTIONS, card.icon) { state.updateCardField("icon", it) }
        OptionRow("强调色", CARD_COLOR_OPTIONS, card.color) { state.updateCardField("color", it) }
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
            OptionRow("宽度", SIZE_OPTIONS, card.w.toString(), modifier = Modifier.weight(1f)) { state.updateCardField("w", it) }
            OptionRow("高度", SIZE_OPTIONS, card.h.toString(), modifier = Modifier.weight(1f)) { state.updateCardField("h", it) }
        }
        Text("样式标签只显示卡片设置。", style = t.fontXS.copy(color = p.textLow))
    }
}

@Composable
private fun NodeListSection(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens
    val nodes = state.card.nodes

    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
        SectionHeader(
            "卡片内容",
            actionContent = { Text("${nodes.size} 项", style = t.fontXS.copy(color = p.textMid)) },
        )
        if (nodes.isEmpty()) {
            EmptyState(title = "没有内容", hint = "添加内容，或恢复示例卡片。")
        } else {
            nodes.forEachIndexed { index, node ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightInMinTouch()
                        .clickable { state.selectNode(index) }
                        .padding(vertical = t.space0),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    Text("${index + 1}", style = t.fontSM.copy(color = p.textLow))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(t.space0)) {
                        Text(CARD_LABELS[node.t] ?: node.t, style = t.fontSM.copy(color = p.textHi))
                        Text(
                            state.summaryFor(node, entities),
                            style = t.fontXS.copy(color = p.textMid),
                            maxLines = 1,
                        )
                    }
                    if (!evalWhen(node.whenExpr, state.values(entities))) {
                        Text("隐藏", style = t.fontXS.copy(color = p.err))
                    }
                    TopAction("↑", enabled = index > 0, onClick = { state.moveNode(index, index - 1) })
                    TopAction("↓", enabled = index < nodes.size - 1, onClick = { state.moveNode(index, index + 1) })
                    TopAction("×", enabled = true, onClick = { state.removeNode(index) })
                }
            }
        }
        EditorButton("添加内容", onClick = { state.drawerOpen = true })
        Text("元素按顺序渲染，可 ↑↓ 调整。", style = t.fontXS.copy(color = p.textLow))
    }
}

@Composable
private fun NodeEditorSection(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens
    val node = state.currentNode ?: return

    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
        SectionHeader(
            "编辑内容",
            actionContent = { EditorButton("完成", onClick = { state.editing = false }) },
        )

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

        // value / bar / gauge 用「数据来源」
        val bindingIndex = state.referencedBindingIndex(node)
        if (node.t == "value" || node.t == "bar" || node.t == "gauge") {
            Text("显示值从所选实体读取。", style = t.fontXS.copy(color = p.textLow))
            if (bindingIndex >= 0) {
                val binding = state.card.bindings[bindingIndex]
                val options = DEMO_ENTITIES.map { it.entity to it.name } +
                    if (DEMO_ENTITIES.any { it.entity == binding.entity }) emptyList()
                    else listOf(binding.entity.ifBlank { "未选择" } to "当前设备")
                OptionRow("数据来源", options, binding.entity) { entity ->
                    val demo = DEMO_ENTITIES.firstOrNull { it.entity == entity }
                    if (demo != null) state.selectEntity(bindingIndex, demo)
                    else state.updateBinding(bindingIndex, "entity", entity)
                }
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

        Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
            SectionHeader("高级选项")
            FieldLine("显示条件（{{变量}} 或 {{变量}} == 值）", node.whenExpr, { state.updateNodeField("when", it) })
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                EditorButton("复制内容", onClick = { state.duplicateNode() })
                EditorButton("删除内容", onClick = { state.removeNode(state.selectedIndex) })
            }
        }
    }
}

@Composable
private fun AdvancedSection(state: CardEditorState, entities: Map<String, DisplayEntity>) {
    val p = LocalPalette.current
    val t = DesignTokens

    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
        SectionHeader("高级设置", actionContent = { EditorButton(if (state.advancedOpen) "收起" else "展开", onClick = { state.advancedOpen = !state.advancedOpen }) })
        if (!state.advancedOpen) return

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
