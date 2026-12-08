package cn.stickykee.nativeapp.ui.home

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.CardLayout
import cn.stickykee.nativeapp.common.model.CardNode
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.card.CARD_CELL_HEIGHT
import cn.stickykee.nativeapp.ui.card.CardView
import cn.stickykee.nativeapp.ui.card.cardCanvas
import cn.stickykee.nativeapp.ui.card.cardValues
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/**
 * 原生主页：布局来自 CardApi（schema v2 多页），卡片渲染复用 ui/card/CardView，
 * 保证「编辑器预览 = 主页所见」。整卡点击进编辑器，节点动作只走 svc（禁止 eval/JS）。
 */
@Composable
fun HomeScreen(
    cardApi: CardApi,
    entityApi: EntityApi,
    store: EntityStateStore,
    theme: ThemeConfig,
    snackbar: SnackbarHostState,
    onEditCard: (pageId: String, cardId: String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()

    // 卡片画布跟随当前主题：明暗由 theme.mode 决定，system 落到系统明暗
    val dark = theme.mode == "dark" || (theme.mode == "system" && isSystemInDarkTheme())
    val canvas = remember(p, dark) { cardCanvas(p, dark) }

    // 实体状态是 observable：WS 增量帧到达后这里自动重渲染
    val entities by store.states.collectAsState()

    var layout by remember { mutableStateOf<CardLayout?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var pageIndex by remember { mutableStateOf(0) }

    suspend fun reload() {
        loading = true
        runCatching { cardApi.loadLayout() }
            .onSuccess {
                layout = it
                error = null
                pageIndex = 0
            }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    LaunchedEffect(cardApi) { reload() }

    // 节点动作：svc 形如 light.turn_on；实体取该卡绑定里同域的那个（否则回退首个绑定）。
    // link 节点在主页不路由，直接忽略。
    fun runNodeAction(card: NativeCard, node: CardNode) {
        val svc = node.svc
        if (svc.isBlank()) return
        val domain = svc.substringBefore('.')
        val service = svc.substringAfter('.')
        if (domain.isBlank() || service.isBlank()) return

        val entityId = card.bindings
            .firstOrNull { it.entity.substringBefore('.') == domain }
            ?.entity
            .orEmpty()
            .ifBlank { card.bindings.firstOrNull()?.entity.orEmpty() }
        if (entityId.isBlank()) {
            scope.launch { snackbar.showSnackbar("该卡未绑定实体，无法执行 $svc") }
            return
        }
        scope.launch {
            runCatching { entityApi.callService(domain, service, entityId) }
                .onSuccess { snackbar.showSnackbar("已执行 $svc") }
                .onFailure { snackbar.showSnackbar("执行失败：${it.message}") }
        }
    }

    Scaffold(
        // 背景由 ShellScreen 统一铺 appBackground，这里必须透明
        containerColor = Color.Transparent,
        topBar = { GlassTopBar(title = "仪表盘") },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val pages = layout?.pages.orEmpty()

        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                pages.isEmpty() && loading -> GridSkeleton()

                pages.isEmpty() && error != null -> EmptyState(
                    title = error!!,
                    hint = "检查连接后重试",
                    actionLabel = "重试",
                    onAction = { scope.launch { reload() } },
                    modifier = Modifier.fillMaxSize(),
                )

                pages.isEmpty() -> EmptyState(
                    title = "还没有卡片",
                    hint = "在卡片设计器里添加内容后回到这里",
                    modifier = Modifier.fillMaxSize(),
                )

                else -> {
                    val page = pages[pageIndex.coerceIn(0, pages.lastIndex)]

                    // 多页切换（页名取 page.name）
                    if (pages.size > 1) {
                        SegmentedControl(
                            options = pages.map { it.name.ifBlank { "未命名页" } },
                            selectedIndex = pageIndex.coerceIn(0, pages.lastIndex),
                            onSelect = { pageIndex = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3),
                        )
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(t.space2),
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                        verticalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        itemsIndexed(
                            page.cards,
                            // 整行卡（w >= 2）占满两列，其余按 h 格最小高度排布
                            span = { _, card -> if (card.w >= 2) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                            key = { index, card -> "${page.id}:${card.id.ifBlank { index.toString() }}" },
                        ) { index, raw ->
                            val card = normalizeCard(raw)
                            Box(modifier = Modifier.fillMaxWidth()) {
                                CardView(
                                    card = card,
                                    canvas = canvas,
                                    values = cardValues(card, entities),
                                    modifier = Modifier.clickable { onEditCard(page.id, card.id) },
                                    onNodeClick = { i -> card.nodes.getOrNull(i)?.let { runNodeAction(card, it) } },
                                    onNodeAction = { node -> runNodeAction(card, node) },
                                )

                                // 轻量编辑入口（整卡点击也进编辑器）
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "编辑",
                                    tint = p.textLow,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(t.space1)
                                        .size(t.iconSize)
                                        .clickable { onEditCard(page.id, card.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 加载骨架：两列 ghost 格（对齐原型 ghost-card），只用 tokens 的圆角与颜色。 */
@Composable
private fun GridSkeleton() {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)

    Column(
        modifier = Modifier.fillMaxSize().padding(t.space2),
        verticalArrangement = Arrangement.spacedBy(t.space1),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
            GhostCell(Modifier.weight(1f).height(CARD_CELL_HEIGHT), p, t, shape)
            GhostCell(Modifier.weight(1f).height(CARD_CELL_HEIGHT), p, t, shape)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
            GhostCell(Modifier.weight(1f).height(CARD_CELL_HEIGHT * 2), p, t, shape)
            GhostCell(Modifier.weight(1f).height(CARD_CELL_HEIGHT), p, t, shape)
        }
    }
}

@Composable
private fun GhostCell(modifier: Modifier, p: Palette, t: DesignTokens, shape: RoundedCornerShape) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(p.bgGlass1, shape)
            .padding(t.space2),
    ) {
        // 顶部高光线：骨架的第二个视觉线索（不占布局空间）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(t.hairlineHighlight)
                .background(p.hairline),
        )
    }
}
