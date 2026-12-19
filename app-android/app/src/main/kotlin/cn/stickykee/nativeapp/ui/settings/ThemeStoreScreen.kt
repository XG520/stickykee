package cn.stickykee.nativeapp.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.card.CardPackageException
import cn.stickykee.nativeapp.common.event.EventBus
import cn.stickykee.nativeapp.common.event.ThemeApplied
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.theme.FontStyleSpec
import cn.stickykee.nativeapp.common.theme.IconStyleSpec
import cn.stickykee.nativeapp.common.theme.MotionStyleSpec
import cn.stickykee.nativeapp.common.theme.ThemeManifest
import cn.stickykee.nativeapp.common.theme.ThemeParseError
import cn.stickykee.nativeapp.common.theme.ThemeSpec
import cn.stickykee.nativeapp.common.theme.ThemeStore
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
import cn.stickykee.nativeapp.common.theme.WidgetStyleSpec
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import cn.stickykee.nativeapp.ui.components.HyperSlider
import cn.stickykee.nativeapp.ui.theme.ACCENTS
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.launcher.CardAssetCache
import cn.stickykee.nativeapp.ui.launcher.CardPluginRegistry
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import cn.stickykee.nativeapp.ui.theme.ThemeState
import cn.stickykee.nativeapp.ui.theme.WallpaperAssets
import cn.stickykee.nativeapp.ui.theme.drawAnimatedPreset
import cn.stickykee.nativeapp.ui.theme.resolveTheme
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.zip.ZipInputStream

/**
 * 主题商店（要求③完整流程）：
 *  在线目录（离线缓存降级）→ 推荐排序 / 分类 / 检索 → 多元素预览 → 下载 → 安装 →
 *  应用（实时生效）→ 管理（更新 / 重新应用 / 删除）→ 自定义主题 → 主题包导入。
 *
 * 遵循 HyperOS 设置页口径：单列分组卡片、分组标题、子页顶栏 + 返回、无阴影无渐变；
 * 主题应用只改 [ThemeState] 与 [ThemeRuntime]，整 app 立即重组，不需要重启。
 */
@Composable
fun ThemeStoreScreen(
    theme: ThemeState,
    onBack: () -> Unit,
    bus: EventBus? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val store = theme.store
    val repo = theme.repository
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // 单一订阅点：repo 为 null（未登录）时值为 null，UI 全部走离线内置目录分支。
    // 用 produceState 而非条件式 collectAsState，保证任意路径下 composable 调用结构一致。
    val onlineState by produceState<cn.stickykee.nativeapp.ui.theme.OnlineThemeRepository.State?>(
        initialValue = null, key1 = repo,
    ) {
        repo?.state?.collect { value = it }
    }

    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(ThemeManifest.Rank.KEY_HOT) }
    var imported by remember { mutableStateOf<String?>(null) }

    // 进入商店时刷新在线目录（失败静默降级为缓存，不阻断使用）
    LaunchedEffect(repo) { repo?.refresh() }

    // revision 变化时强制重算列表（安装/删除/应用后刷新按钮状态）
    val revision = onlineState?.revision ?: 0L
    val all: List<ThemeSpec> = remember(revision, store.custom, onlineState?.onlineCount) {
        repo?.all() ?: (store.custom + cn.stickykee.nativeapp.common.theme.ThemeCatalog.BUILT_IN)
    }
    val hits = remember(all, sort, query, category) {
        cn.stickykee.nativeapp.common.theme.OnlineThemeCatalog.filter(
            cn.stickykee.nativeapp.common.theme.OnlineThemeCatalog.rank(all, sort), query, category,
        )
    }
    val categories = remember(all) { all.map { it.category }.distinct().sorted() }

    // ---- 动态壁纸时钟（整页共用一个）----
    // 商店里的动态主题缩略图用真实绘制层播放动画，用户选主题前就能看到实际效果。
    // 帧值只写进 MutableState，由各缩略图的绘制阶段读取 → 每帧不触发任何重组。
    val hasAnimated = remember(hits) {
        hits.any {
            it.wallpaper.mode == WallpaperSpec.MODE_PRESET &&
                it.wallpaper.preset in WallpaperSpec.ANIMATED_PRESETS
        }
    }
    val thumbClock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(hasAnimated) {
        if (!hasAnimated) return@LaunchedEffect
        val start = withFrameNanos { it }
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (now - last >= 33_000_000L) {   // 缩略图 30fps 足够，省电
                    last = now
                    thumbClock.floatValue = (now - start) / 1_000_000_000f
                }
            }
        }
    }
    val thumbSeconds: () -> Float = {
        val scale = ThemeRuntime.view.motion.scale.toFloat().coerceAtLeast(0.2f)
        if (ThemeRuntime.view.motion.scale <= 0.01) -1f else thumbClock.floatValue / scale
    }

    val apply: (ThemeSpec) -> Unit = { spec: ThemeSpec ->
        scope.launch {
            val config = theme.applyTheme(spec)
            bus?.publish(ThemeApplied("theme", spec.id, stickyJson.encodeToString(ThemeConfig.serializer(), config)))
            snackbar.showSnackbar("已应用「${spec.name.ifBlank { spec.id }}」")
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(containerColor = Color.Transparent,
            topBar = {
                SkTopBar(
                    title = "主题与卡片",
                    onBack = onBack,
                    actions = {
                        SkIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "刷新目录",
                            onClick = { scope.launch { repo?.refresh() } },
                        )
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Sk.pageH, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // ---- 在线状态条（要求③「在线资源获取」的可见反馈）----
                OnlineStatusCard(
                    state = onlineState,
                    onRefresh = { scope.launch { repo?.refresh() } },
                )

                SkSearchField(value = query, onValueChange = { query = it }, placeholder = "搜索主题 / 作者 / 标签")

                // ---- 推荐排序（要求③「推荐排序」）----
                Row(
                    modifier = Modifier.padding(top = t.space1),
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    SortChip("推荐", ThemeManifest.Rank.KEY_HOT, sort) { sort = it }
                    SortChip("最热", ThemeManifest.Rank.KEY_DOWNLOADS, sort) { sort = it }
                    SortChip("最新", ThemeManifest.Rank.KEY_LATEST, sort) { sort = it }
                    SortChip("好评", ThemeManifest.Rank.KEY_RATING, sort) { sort = it }
                }

                // 分类数量不定，横向滚动避免 chip 被压窄导致「深色」等文字折成两行
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(top = t.space1)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    SkChip(text = "全部", selected = category == null, onClick = { category = null })
                    categories.forEach { c ->
                        SkChip(
                            text = c, selected = category == c, onClick = { category = c },
                        )
                    }
                }

                SkSectionLabel(if (query.isBlank()) "全部主题（${hits.size}）" else "搜索结果（${hits.size}）")
                if (hits.isEmpty()) {
                    SkEmpty("没有匹配的主题", hint = "换个关键词，或清除分类筛选")
                } else {
                    hits.forEach { spec ->
                        ThemeRow(
                            spec = spec,
                            baseConfig = theme.config,
                            appliedId = store.state.appliedId,
                            installed = store.state.installed,
                            cached = onlineState?.cachedIds?.contains(spec.id) == true,
                            downloading = onlineState?.downloading?.contains(spec.id) == true,
                            animSeconds = thumbSeconds,
                            onApply = apply,
                            onInstall = {
                                scope.launch {
                                    val result = repo?.install(spec)
                                    result?.onSuccess { snackbar.showSnackbar("已下载「${it.name.ifBlank { it.id }}」") }
                                        ?.onFailure { snackbar.showSnackbar("下载失败：${it.message}") }
                                }
                            },
                        )
                    }
                }

                // ---- 主题管理（要求③）----
                ManageSection(theme, repo, store, onlineState, apply, snackbar)

                CustomThemeSection(theme, store, apply, snackbar)
                ImportSection(theme, store, apply, snackbar, imported) { imported = it }
                CardIntegrationSection(snackbar)
            }
        }
        AppSnackbarHost(snackbar)
    }
}

@Composable
private fun SortChip(label: String, key: String, current: String, onSelect: (String) -> Unit) {
    SkChip(
        text = label, selected = current == key, onClick = { onSelect(key) },
    )
}

/** 在线状态：目录版本 / 时间 / 离线缓存提示 / 手动刷新；离线时完全不影响离线主题使用 */
@Composable
private fun OnlineStatusCard(
    state: cn.stickykee.nativeapp.ui.theme.OnlineThemeRepository.State?,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    SkSurface(modifier = Modifier.fillMaxWidth().padding(bottom = t.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    when {
                        state == null -> "离线模式 · 内置主题"
                        state.offline -> "离线模式 · 使用本地缓存目录"
                        else -> "在线目录 v${state.catalogVersion} · ${state.onlineCount} 套"
                    },
                    style = t.fontSM, color = p.textHi,
                )
                Text(
                    when {
                        state == null -> "登录后获取在线主题"
                        state.offline -> state.error?.let { "同步失败：$it（可继续用已缓存主题）" } ?: "联网后点刷新同步最新主题"
                        else -> "更新于 ${state.updatedAt.ifBlank { "刚刚" }} · 已缓存 ${state.cachedIds.size} 套"
                    },
                    style = t.fontXS, color = p.textLow, maxLines = 1,
                )
            }
            if (state?.loading == true) {
                LinearProgressIndicator(modifier = Modifier.size(64.dp, 3.dp))
            } else {
                SkIconButton(icon = Icons.Outlined.Refresh, contentDescription = "刷新目录", onClick = onRefresh)
            }
        }
    }
}

/**
 * 主题条目：多元素预览（壁纸缩略 + 图标形状 + 小组件色块 + 强调色），
 * 状态按钮：使用中 / 更新 / 应用 / 下载（含下载中态）。
 */
@Composable
private fun ThemeRow(
    spec: ThemeSpec,
    baseConfig: ThemeConfig,
    appliedId: String,
    installed: Map<String, Int>,
    cached: Boolean,
    downloading: Boolean,
    /** 动态壁纸的共享帧时钟：读不到（-1）时退化为静态首帧 */
    animSeconds: () -> Float = { -1f },
    onApply: (ThemeSpec) -> Unit,
    onInstall: () -> Unit,
) {
    val p = LocalPalette.current   // 列表文字用当前系统主题色，保证任意主题下都可读
    val t = DesignTokens
    val config = ThemeStore.configFromSpec(spec, baseConfig)
    val dark = config.mode == "dark"
    val view = resolveTheme(config)
    val preview = ThemeRuntime.palette(config, if (dark) DesignTokens.dark else DesignTokens.light, dark)
    val applied = spec.id == appliedId
    val hasUpdate = ThemeManifest.hasUpdate(installed[spec.id] ?: 0, spec.version) &&
        installed.containsKey(spec.id)

    SkSurface(modifier = Modifier.fillMaxWidth().padding(bottom = t.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space2)) {
            // 预览块：动态主题直接跑真实绘制层（用户在商店里就能看到实际效果），
            // 静态主题仍用同样的程序化色块近似。
            val animated = spec.wallpaper.mode == WallpaperSpec.MODE_PRESET &&
                spec.wallpaper.preset in WallpaperSpec.ANIMATED_PRESETS
            // 缩略图同样复用内置素材底图（与桌面背景同一份 assets，LRU 缓存命中后零解码），
            // 缺图时绘制层自动回退程序渐变，绝不出现空白。
            val thumbContext = LocalContext.current
            val assetBitmap: ImageBitmap? = remember(spec.wallpaper.preset, thumbContext) {
                if (animated) WallpaperAssets.get(thumbContext, spec.wallpaper.preset) else null
            }
            Box(
                modifier = Modifier.size(56.dp)
                    .clip(HyperStyle.shape(t.radiusChip))
                    .background(preview.bgBase)
                    .then(
                        if (animated) Modifier.drawBehind {
                            val sec = animSeconds()
                            drawAnimatedPreset(
                                spec.wallpaper.preset, preview,
                                if (sec < 0f) 0f else sec, assetBitmap,
                            )
                        } else wallpaperThumb(spec.wallpaper, preview)
                    ),
                contentAlignment = if (animated) Alignment.BottomStart else Alignment.Center,
            ) {
                Box(
                    Modifier
                        .then(if (animated) Modifier.padding(4.dp).size(16.dp) else Modifier.size(26.dp))
                        .background(preview.accent, view.icon.shape),
                )
                // 小组件色块（右下角），体现「小组件同步换色」
                if (spec.widget.bg.isNotBlank()) {
                    val wc = cn.stickykee.nativeapp.common.theme.ColorHex.parse(spec.widget.bg)
                    if (wc != null) {
                        Box(
                            Modifier.size(14.dp).align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .clip(CircleShape)
                                .background(Color(wc)),
                        )
                    }
                }
            }

            // 预览块用主题自身配色/形状；列表文字统一用当前系统主题色（HyperOS 商店口径），
            // 否则浅色主题的深色 textHi 落在深色商店背景上会不可读。
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        spec.name.ifBlank { spec.id },
                        style = t.fontMD, color = p.textHi, maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (spec.hot) {
                        Icon(
                            Icons.Outlined.Star, null,
                            modifier = Modifier.size(12.dp).padding(start = 3.dp),
                            tint = p.warn,
                        )
                    }
                }
                Text(
                    "${spec.author.ifBlank { "内置" }} · v${spec.version} · ${spec.category}",
                    style = t.fontXS, color = p.textMid, maxLines = 1,
                )
                if (spec.summary.isNotBlank()) {
                    Text(spec.summary, style = t.fontXS, color = p.textLow, maxLines = 1)
                }
                if (spec.downloads > 0 || spec.rating > 0) {
                    Text(
                        "↓ ${formatDownloads(spec.downloads)} · ★ ${spec.rating}",
                        style = t.fontXS, color = p.textLow, maxLines = 1,
                    )
                }
            }

            when {
                applied -> Text(
                    "使用中",
                    style = SkType.label,
                    color = p.accentInk,
                    modifier = Modifier
                        .background(p.accent.copy(alpha = 0.16f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
                downloading -> StorePill("下载中", primary = false, enabled = false, onClick = {})
                hasUpdate -> StorePill("更新", primary = true, onClick = { onInstall() })
                // 在线主题（有下载地址）需先下载安装，内置/本地主题可直接应用
                spec.downloadUrl.isNotBlank() && !cached -> StorePill("下载", primary = false, onClick = onInstall)
                else -> StorePill("应用", primary = true, onClick = { onApply(spec) })
            }
        }
    }
}

private fun formatDownloads(n: Long): String = when {
    n >= 10_000 -> "${n / 10_000}万"
    n >= 1_000 -> "${n / 1_000}k"
    else -> n.toString()
}

/** 列表内小胶囊动作（34dp 高）：主题条目里放不下 54dp 的全高按钮 */
@Composable
private fun StorePill(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    val bg = when {
        !enabled -> Sk.surfaceHigh()
        primary -> p.accent
        else -> Sk.surfaceHigh()
    }
    val fg = when {
        !enabled -> p.textLow
        primary -> p.onAccent
        else -> p.textHi
    }
    Box(
        modifier = Modifier
            .height(34.dp)
            .background(bg, CircleShape)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = SkType.label, color = fg, maxLines = 1)
    }
}

/** 预览壁纸缩略：preset 用同样的程序化渐变近似，image 用纯色兜底（不触发网络） */
private fun wallpaperThumb(
    wp: WallpaperSpec,
    preview: cn.stickykee.nativeapp.ui.theme.Palette,
): Modifier {
    val colors: List<Color> = when {
        wp.mode != WallpaperSpec.MODE_PRESET -> return Modifier
        wp.preset == "aurora" -> listOf(Color(0xFF10243A), preview.accent.copy(alpha = 0.5f))
        wp.preset == "dusk" -> listOf(Color(0xFF2A1836), Color(0xFFF0B27A))
        wp.preset == "grid" -> listOf(preview.bgBase, preview.accent.copy(alpha = 0.3f))
        wp.preset == "paper" -> listOf(preview.accentPale, preview.bgGlass2)
        wp.preset == "waves" -> listOf(preview.bgBase, preview.accent.copy(alpha = 0.35f))
        // 动态壁纸：用首帧主色做两色渐近似，缩略图不跑动画（列表性能优先）
        wp.preset == "starlight" -> listOf(Color(0xFF070B18), Color(0xFF1B2C55))
        wp.preset == "sakura" -> listOf(Color(0xFFFFF4F6), Color(0xFFFFB6CB))
        wp.preset == "neon" -> listOf(Color(0xFF07060F), Color(0xFF7A5CFF))
        wp.preset == "ink" -> listOf(Color(0xFFF7F3EA), Color(0xFF6B6459))
        wp.preset == "sunrise" -> listOf(Color(0xFF8A4A62), Color(0xFFF7C98B))
        wp.preset == "bamboo" -> listOf(Color(0xFFEFF5EA), Color(0xFF8FBC84))
        wp.preset == "bokeh" -> listOf(Color(0xFF07130F), Color(0xFF2E8C77))
        wp.preset == "aurora-flow" -> listOf(Color(0xFF080B1A), Color(0xFF6B4EF5))
        else -> return Modifier
    }
    return Modifier.background(Brush.linearGradient(colors))
}

/** 主题管理：已安装/已下载列表，支持重新应用、检查更新、删除 */
@Composable
private fun ManageSection(
    theme: ThemeState,
    repo: cn.stickykee.nativeapp.ui.theme.OnlineThemeRepository?,
    store: ThemeStore,
    state: cn.stickykee.nativeapp.ui.theme.OnlineThemeRepository.State?,
    onApply: (ThemeSpec) -> Unit,
    snackbar: SnackbarHostState,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val revision = state?.revision ?: 0L
    val installed = remember(revision, store.custom) {
        store.custom.filterNot { cn.stickykee.nativeapp.common.theme.OnlineThemeCatalog.isRetired(it.id) }
    }
    if (installed.isEmpty()) return

    SkSectionLabel("我的主题（${installed.size}）")
    SkSurface(modifier = Modifier.fillMaxWidth().padding(bottom = t.space1)) {
        installed.forEachIndexed { i, spec ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(spec.name.ifBlank { spec.id }, style = t.fontSM, color = p.textHi, maxLines = 1)
                    Text(
                        "v${spec.version} · ${spec.category} · ${if (spec.id == store.state.appliedId) "使用中" else "未应用"}",
                        style = t.fontXS, color = p.textLow, maxLines = 1,
                    )
                }
                SkButton(style = SkButtonStyle.Secondary, text = "应用", onClick = { onApply(spec) }, fillWidth = false)
                SkIconButton(
                    icon = Icons.Outlined.Delete,
                    contentDescription = "删除 ${spec.name}",
                    onClick = {
                        scope.launch {
                            repo?.uninstall(spec.id)
                                ?: run { store.remove(spec.id) }
                            snackbar.showSnackbar("已删除「${spec.name.ifBlank { spec.id }}」")
                        }
                    },
                )
            }
            if (i < installed.size - 1) {
                Box(
                    Modifier.fillMaxWidth().height(1.dp)
                        .padding(start = t.leadingSlotSize + t.space1)
                        .background(p.divider),
                )
            }
        }
    }
}

/** 自定义主题：配色方案 + 字体 / 图标 / 动效 + 壁纸 / 小组件，保存后可随时一键应用 */
@Composable
private fun CustomThemeSection(
    theme: ThemeState,
    store: ThemeStore,
    onApply: (ThemeSpec) -> Unit,
    snackbar: SnackbarHostState,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()

    var accent by remember { mutableStateOf(theme.config.accent) }
    var dark by remember { mutableStateOf(theme.config.mode == "dark") }
    var fontScale by remember { mutableStateOf(((theme.config.fontScale - 0.8) / 0.8).toFloat()) }
    var iconShape by remember { mutableStateOf(theme.config.iconShape) }
    var motionScale by remember { mutableStateOf((theme.config.motionScale / 1.5).toFloat()) }
    var wallpaper by remember { mutableStateOf(theme.config.wallpaperPreset.ifBlank { "none" }) }

    SkSectionLabel("自定义主题")
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Text("强调色", style = t.fontSM, color = p.textMid)
        Row(
            modifier = Modifier.padding(top = t.space1),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            ACCENTS.forEach { option ->
                Box(
                    modifier = Modifier.size(24.dp)
                        .clip(CircleShape)
                        .background(if (option.key == accent) p.accent else p.hairline, CircleShape)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(if (option.key == accent) p.onAccent else option.light, CircleShape),
                )
            }
        }

        SkSegmented(
            options = listOf("浅色", "深色"),
            selectedIndex = if (dark) 1 else 0,
            onSelect = { dark = it == 1 },
            modifier = Modifier.padding(top = t.space2),
        )

        Text("图标形状", style = t.fontSM, color = p.textMid, modifier = Modifier.padding(top = t.space2))
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1), modifier = Modifier.padding(top = t.space1)) {
            listOf("圆角方形", "圆形", "方形").forEachIndexed { index, label ->
                val key = listOf("squircle", "circle", "square")[index]
                SkChip(text = label, selected = iconShape == key, onClick = { iconShape = key })
            }
        }

        Text("全局壁纸", style = t.fontSM, color = p.textMid, modifier = Modifier.padding(top = t.space2))
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1), modifier = Modifier.padding(top = t.space1)) {
            listOf("无", "极光", "暮色", "网格", "纸感", "海浪").forEachIndexed { index, label ->
                val key = listOf("none", "aurora", "dusk", "grid", "paper", "waves")[index]
                SkChip(text = label, selected = wallpaper == key, onClick = { wallpaper = key })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1), modifier = Modifier.padding(top = t.space1)) {
            listOf("星河", "樱花", "霓虹", "水墨").forEachIndexed { index, label ->
                val key = listOf("starlight", "sakura", "neon", "ink")[index]
                SkChip(text = label, selected = wallpaper == key, onClick = { wallpaper = key })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(t.space1), modifier = Modifier.padding(top = t.space1)) {
            listOf("朝霞", "青竹", "微光", "极光流韵").forEachIndexed { index, label ->
                val key = listOf("sunrise", "bamboo", "bokeh", "aurora-flow")[index]
                SkChip(text = label, selected = wallpaper == key, onClick = { wallpaper = key })
            }
        }

        HyperSlider(
            value = fontScale, onValueChange = { fontScale = it },
            label = "字号", valueText = "${(0.8 + fontScale * 0.8).toString().take(3)}×",
            modifier = Modifier.padding(top = t.space1),
        )
        HyperSlider(
            value = motionScale, onValueChange = { motionScale = it },
            label = "动效", valueText = if (motionScale == 0f) "关闭" else "${(motionScale * 1.5).toString().take(3)}×",
            modifier = Modifier.padding(top = t.space1),
        )

        SkButton(
            text = "保存为自定义主题",
            onClick = {
                scope.launch {
                    val spec = ThemeSpec(
                        id = "custom", name = "我的主题", author = "本地", category = "自定义",
                        mode = if (dark) "dark" else "light", accent = accent,
                        icon = IconStyleSpec(shape = iconShape),
                        font = FontStyleSpec(scale = 0.8 + fontScale * 0.8),
                        motion = MotionStyleSpec(scale = motionScale * 1.5),
                        wallpaper = if (wallpaper == "none") WallpaperSpec()
                        else WallpaperSpec(mode = WallpaperSpec.MODE_PRESET, preset = wallpaper, overlay = 12),
                        widget = if (wallpaper == "none") WidgetStyleSpec()
                        else WidgetStyleSpec(density = WidgetStyleSpec.DENSITY_RELAXED),
                    )
                    val saved = store.saveCustom(spec)
                    onApply(saved)
                }
            },
            modifier = Modifier.padding(top = t.space2),
        )
    }
}

/** 主题包导入：支持 .json 主题包与含 theme.json 的压缩包（解析 → 入库 → 版本记录） */
@Composable
private fun ImportSection(
    theme: ThemeState,
    store: ThemeStore,
    onApply: (ThemeSpec) -> Unit,
    snackbar: SnackbarHostState,
    lastImport: String?,
    onLastImport: (String?) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val payload = readThemePackage(context, uri)
                val spec = store.import(payload.themeText)
                val cardNames = mutableListOf<String>()
                val cardErrors = mutableListOf<String>()
                payload.cards.forEach { payloadCard ->
                    runCatching { CardPluginRegistry.import(payloadCard.jsonText, payloadCard.assets) }
                        .onSuccess { cardNames += it.name }
                        .onFailure { cardErrors += (it.message ?: "解析失败") }
                }
                ThemeImportResult(spec, cardNames, cardErrors)
            }.onSuccess { result ->
                val spec = result.spec
                val base = "已导入「${spec.name.ifBlank { spec.id }}」v${spec.version}"
                val msg = when {
                    result.cards.isNotEmpty() && result.errors.isEmpty() ->
                        "$base，并集成 ${result.cards.size} 张卡片：${result.cards.joinToString("、")}"
                    result.cards.isNotEmpty() ->
                        "$base，集成 ${result.cards.size} 张卡片；${result.errors.size} 个失败"
                    result.errors.isNotEmpty() ->
                        "$base；卡片包失败：${result.errors.first()}"
                    else -> base
                }
                onLastImport(
                    "${spec.name.ifBlank { spec.id }} v${spec.version}" +
                        if (result.cards.isNotEmpty()) " · 集成卡片 ${result.cards.size} 张" else ""
                )
                snackbar.showSnackbar(msg)
            }.onFailure { err ->
                snackbar.showSnackbar(if (err is ThemeParseError) err.message.orEmpty() else "导入失败：${err.message}")
            }
        }
    }

    SkSectionLabel("主题包导入")
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Text(
            "支持 .theme.json / .json 主题包，以及内含 theme.json 的压缩包；压缩包若同时带 cards/ 下的卡片包与 assets/ 素材，会在导入主题时一并集成。",
            style = t.fontXS, color = p.textMid,
        )
        Row(
            modifier = Modifier.padding(top = t.space2),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            SkButton(style = SkButtonStyle.Secondary, text = "选择文件", onClick = { launcher.launch("*/*") }, fillWidth = false)
            val custom = store.custom
            if (custom.isNotEmpty()) {
                SkButton(style = SkButtonStyle.Secondary, text = "删除导入", onClick = { scope.launch { store.remove(custom.first().id) } }, fillWidth = false)
            }
        }
        if (lastImport != null) {
            Text(
                "最近导入：$lastImport（已安装 ${store.state.installed.entries.joinToString { "${it.key}=v${it.value}" }}）",
                style = t.fontXS, color = p.textLow,
                modifier = Modifier.padding(top = t.space1),
            )
        }
    }
}

/** 卡片包集成：与主题包同级的独立开发/导入机制，导入即进「添加到仪表盘 → 集成卡片」。 */
@Composable
private fun CardIntegrationSection(snackbar: SnackbarHostState) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val payloads = readCardPackagePayloads(context, uri)
                val ok = mutableListOf<String>()
                val errors = mutableListOf<String>()
                payloads.forEach { payload ->
                    runCatching { CardPluginRegistry.import(payload.jsonText, payload.assets) }
                        .onSuccess { ok += it.name }
                        .onFailure { errors += (it.message ?: "解析失败") }
                }
                ok to errors
            }.onSuccess { pair ->
                val (ok, errors) = pair
                when {
                    ok.isNotEmpty() && errors.isEmpty() ->
                        snackbar.showSnackbar("已集成 ${ok.size} 张卡片：${ok.joinToString("、")}")
                    ok.isNotEmpty() ->
                        snackbar.showSnackbar("已集成 ${ok.size} 张卡片；${errors.size} 个失败：${errors.first()}")
                    else -> snackbar.showSnackbar("导入失败：${errors.firstOrNull() ?: "未知错误"}")
                }
            }.onFailure { err ->
                snackbar.showSnackbar("导入失败：${(err as? CardPackageException)?.message ?: err.message}")
            }
        }
    }

    SkSectionLabel("卡片包集成")
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
            Text(
                "像主题包一样独立开发、导入即生效：JSON 声明布局 + 包内素材（zip 的 assets/ 放背景图/图片/缩略图），导入后出现在「添加到仪表盘 → 集成卡片」，无需改源码或重装 APK。支持 .card.json，以及内含 card.json 或 cards/*.card.json 与 assets/ 的 .zip。",
                style = t.fontXS, color = p.textMid,
            )
            SkButton(
                style = SkButtonStyle.Secondary,
                text = "导入卡片包",
                onClick = { launcher.launch("*/*") },
                fillWidth = false,
            )
            val packages = CardPluginRegistry.packages()
            if (packages.isEmpty()) {
                Text("暂无卡片包", style = t.fontXS, color = p.textLow)
            } else {
                packages.forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (pkg.preview.isNotBlank()) {
                            val thumb = CardAssetCache.load(pkg.id, pkg.preview)
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .padding(end = t.space2)
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp)),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${pkg.name}  v${pkg.version}", style = t.fontSM, color = p.textHi)
                            Text(
                                "${pkg.author.ifBlank { "未知作者" }} · ${pkg.w}×${pkg.h} · " +
                                    "${if (pkg.needEntity) "绑定实体" else "无需实体"} · " +
                                    if (CardPluginRegistry.isImported(pkg.id)) "已导入" else "内置",
                                style = t.fontXS, color = p.accentInk,
                            )
                            if (pkg.description.isNotBlank()) {
                                Text(
                                    pkg.description,
                                    style = t.fontXS, color = p.textMid,
                                    modifier = Modifier.padding(top = 1.dp),
                                )
                            }
                        }
                        if (CardPluginRegistry.isImported(pkg.id)) {
                            SkButton(
                                style = SkButtonStyle.Secondary,
                                text = "移除",
                                onClick = {
                                    scope.launch {
                                        val ok = CardPluginRegistry.remove(pkg.id)
                                        snackbar.showSnackbar(
                                            if (ok) "已移除「${pkg.name}」（桌面已添加的卡片会显示已卸载）"
                                            else "移除失败"
                                        )
                                    }
                                },
                                fillWidth = false,
                            )
                        }
                    }
                }
            }
            Text(
                "卡片包格式说明见项目文档《卡片包集成开发规范》，一个 .card.json 或带 assets/ 的 .zip 即可交付与分享。",
                style = t.fontXS, color = p.textLow,
            )
        }
    }
}

private data class ThemeImportResult(
    val spec: ThemeSpec,
    val cards: List<String>,
    val errors: List<String>,
)

private fun readUriBytes(context: Context, uri: Uri): ByteArray {
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw ThemeParseError.Malformed("无法读取文件")
    return stream.use { it.readBytes() }
}

private fun isZipArchive(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

private fun isCardEntryName(rawName: String): Boolean {
    val name = rawName.replace('\\', '/')
    return name.equals("card.json", ignoreCase = true) ||
        name.endsWith("/card.json", ignoreCase = true) ||
        name.endsWith(".card.json", ignoreCase = true)
}

private data class CardPackagePayload(
    val jsonText: String,
    val assets: Map<String, ByteArray>,
)

private fun readZipEntries(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
    val entries = LinkedHashMap<String, ByteArray>()
    ZipInputStream(bytes.inputStream()).use { zip ->
        var entry = zip.nextEntry
        while (entry != null) {
            val name = entry.name.replace('\\', '/').trimStart('/')
            if (!entry.isDirectory && name.isNotEmpty() && !name.contains("..")) {
                entries[name] = zip.readBytes()
            }
            entry = zip.nextEntry
        }
    }
    return entries
}

private fun cardAssetsFor(entries: Map<String, ByteArray>, cardEntryName: String): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    // 根 assets/ 对所有卡片共享
    entries.forEach { (name, data) ->
        if (name.startsWith("assets/")) out[name.removePrefix("assets/")] = data
    }
    // 卡片同目录下的 assets/（如 cards/assets/bg.png 或 cards/mycard/assets/bg.png）归该卡片
    val dir = cardEntryName.substringBeforeLast('/', "")
    if (dir.isNotEmpty()) {
        val prefix = "$dir/assets/"
        entries.forEach { (name, data) ->
            if (name.startsWith(prefix)) out[name.removePrefix(prefix)] = data
        }
    }
    return out
}

private fun cardPayloadsFromEntries(entries: Map<String, ByteArray>): List<CardPackagePayload> {
    val cardNames = entries.keys
        .filter { isCardEntryName(it) && !it.startsWith("assets/") && !it.contains("/assets/") }
        .sorted()
    return cardNames.mapNotNull { name ->
        val data = entries[name] ?: return@mapNotNull null
        CardPackagePayload(
            jsonText = data.decodeToString().trimStart('\uFEFF'),
            assets = cardAssetsFor(entries, name),
        )
    }
}

private fun readThemePackage(context: Context, uri: Uri): ThemePackagePayload {
    val bytes = readUriBytes(context, uri)
    if (!isZipArchive(bytes)) {
        if (bytes.isEmpty()) throw ThemeParseError.Malformed("主题包内容为空")
        return ThemePackagePayload(bytes.decodeToString().trimStart('\uFEFF'), emptyList())
    }
    val entries = readZipEntries(bytes)
    val themeName = entries.keys.firstOrNull {
        it.equals("theme.json", ignoreCase = true) || it.endsWith("/theme.json", ignoreCase = true)
    } ?: throw ThemeParseError.Malformed("压缩包内没有 theme.json")
    val themeText = entries[themeName]?.decodeToString()?.trimStart('\uFEFF').orEmpty()
    return ThemePackagePayload(themeText, cardPayloadsFromEntries(entries))
}

private data class ThemePackagePayload(
    val themeText: String,
    val cards: List<CardPackagePayload>,
)

private fun readCardPackagePayloads(context: Context, uri: Uri): List<CardPackagePayload> {
    val bytes = readUriBytes(context, uri)
    if (bytes.isEmpty()) throw CardPackageException("卡片包内容为空")
    if (!isZipArchive(bytes)) {
        return listOf(CardPackagePayload(bytes.decodeToString().trimStart('\uFEFF'), emptyMap()))
    }
    val entries = readZipEntries(bytes)
    val payloads = cardPayloadsFromEntries(entries)
    if (payloads.isEmpty()) throw CardPackageException("压缩包内没有 card.json / *.card.json")
    return payloads
}
