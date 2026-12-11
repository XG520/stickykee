package cn.stickykee.nativeapp.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Scaffold
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.event.EventBus
import cn.stickykee.nativeapp.common.event.ThemeApplied
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.theme.ThemeParseError
import cn.stickykee.nativeapp.common.theme.ThemePackageParser
import cn.stickykee.nativeapp.common.theme.ThemeSpec
import cn.stickykee.nativeapp.common.theme.ThemeStore
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.HyperSlider
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.theme.ACCENTS
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import cn.stickykee.nativeapp.ui.theme.ThemeState
import cn.stickykee.nativeapp.ui.theme.resolveTheme
import kotlinx.coroutines.launch
import java.util.zip.ZipInputStream

/**
 * 主题商店：分类 / 热门推荐 / 检索 / 预览 / 一键应用 / 自定义主题 / 主题包导入与版本管理。
 *
 * 遵循 HyperOS 设置页口径：单列分组卡片、分组标题、子页顶栏 + 返回、无阴影无渐变；
 * 主题应用后只改 [ThemeState] 与 [ThemeRuntime]，整app 立即重组（不需要重启）。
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
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf<String?>(null) }

    val apply: (ThemeSpec) -> Unit = { spec: ThemeSpec ->
        scope.launch {
            val config = theme.applyTheme(spec)
            bus?.publish(ThemeApplied("theme", spec.id, stickyJson.encodeToString(ThemeConfig.serializer(), config)))
            snackbar.showSnackbar("已应用「${spec.name.ifBlank { spec.id }}」")
        }
    }

    // 根层 Box：提示为状态栏下方悬浮抽屉（纯浮层），与页面内容互不挤压
    Box(Modifier.fillMaxSize()) {
    Scaffold(containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "主题商店",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回设置",
                        onClick = onBack,
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .padding(horizontal = t.space2, vertical = t.space2)
                .verticalScroll(rememberScrollState()),
        ) {
            SearchField(value = query, onValueChange = { query = it }, placeholder = "搜索主题名称 / 作者 / 分类")

            Row(
                modifier = Modifier.padding(top = t.space1),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                Chip(text = "全部", selected = category == null, onClick = { category = null })
                store.categories().forEach { c ->
                    Chip(
                        text = c,
                        selected = category == c,
                        onClick = { category = c },
                        tone = if (category == c) ChipTone.Accent else ChipTone.Neutral,
                    )
                }
            }

            if (query.isBlank() && category == null) {
                val hot = store.hot()
                if (hot.isNotEmpty()) {
                    SectionHeader("热门推荐")
                    hot.forEach { spec ->
                        ThemeRow(spec, theme.config, theme.store.state.appliedId, store, apply)
                    }
                }
            }

            SectionHeader(if (query.isBlank()) "全部主题" else "搜索结果")
            val hits = store.search(query, category)
            if (hits.isEmpty()) {
                EmptyState("没有匹配的主题", hint = "换个关键词，或清除分类筛选")
            } else {
                hits.forEach { spec -> ThemeRow(spec, theme.config, store.state.appliedId, store, apply) }
            }

            CustomThemeSection(theme, store, apply, snackbar)
            ImportSection(theme, store, apply, snackbar, imported) { imported = it }
        }
    }
        // 状态栏下方抽屉：滑出后自动收回，纯浮层不挤压页面内容
        AppSnackbarHost(snackbar)
    }
}

/** 主题条目：左侧按主题自身配色渲染预览，右侧一键应用 / 版本更新 / 删除 */
@Composable
private fun ThemeRow(
    spec: ThemeSpec,
    baseConfig: ThemeConfig,
    appliedId: String,
    store: ThemeStore,
    onApply: (ThemeSpec) -> Unit,
) {
    val t = DesignTokens
    val config = ThemeStore.configFromSpec(spec, baseConfig)
    val dark = config.mode == "dark"
    val view = resolveTheme(config)
    val preview = ThemeRuntime.palette(config, if (dark) DesignTokens.dark else DesignTokens.light, dark)
    val applied = spec.id == appliedId

    GlassCard(modifier = Modifier.fillMaxWidth().padding(bottom = t.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space2)) {
            // 预览块用主题自己的配色与图标形状，不受当前主题影响
            Box(
                modifier = Modifier.size(44.dp)
                    .background(preview.cardBg, HyperStyle.shape(t.radiusChip)),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(22.dp).background(preview.accent, view.icon.shape))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(spec.name.ifBlank { spec.id }, style = view.type.fontLG, color = preview.textHi, maxLines = 1)
                Text(
                    "${spec.author.ifBlank { "自定义" }} · v${spec.version} · ${spec.category}",
                    style = view.type.fontXS,
                    color = preview.textMid,
                )
            }

            when {
                applied -> Text("使用中", style = t.fontXS, color = preview.accentInk)
                store.updateAvailable(spec) -> SecondaryButton("更新", { onApply(spec) }, fullWidth = false)
                else -> PrimaryButton("应用", { onApply(spec) }, fullWidth = false)
            }
        }
    }
}

/** 自定义主题：配色方案 + 字体 / 图标 / 动效三个可调维度，保存后可随时一键应用 */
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

    SectionHeader("自定义主题")
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("强调色", style = t.fontSM, color = p.textMid)
        Row(
            modifier = Modifier.padding(top = t.space1),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            ACCENTS.forEach { option ->
                Box(
                    modifier = Modifier.size(24.dp)
                        .background(if (option.key == accent) p.accent else p.hairline, CircleShape)
                        .padding(4.dp)
                        .background(if (option.key == accent) p.onAccent else option.light, CircleShape),
                )
            }
        }

        SegmentedControl(
            options = listOf("浅色", "深色"),
            selectedIndex = if (dark) 1 else 0,
            onSelect = { dark = it == 1 },
            modifier = Modifier.padding(top = t.space2),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(t.space1), modifier = Modifier.padding(top = t.space2)) {
            listOf("圆角方形", "圆形", "方形").forEachIndexed { index, label ->
                val key = listOf("squircle", "circle", "square")[index]
                Chip(text = label, selected = iconShape == key, onClick = { iconShape = key })
            }
        }

        HyperSlider(
            value = fontScale,
            onValueChange = { fontScale = it },
            label = "字号",
            valueText = "${(0.8 + fontScale * 0.8).toString().take(3)}×",
            modifier = Modifier.padding(top = t.space1),
        )
        HyperSlider(
            value = motionScale,
            onValueChange = { motionScale = it },
            label = "动效",
            valueText = if (motionScale == 0f) "关闭" else "${(motionScale * 1.5).toString().take(3)}×",
            modifier = Modifier.padding(top = t.space1),
        )

        PrimaryButton(
            text = "保存为自定义主题",
            onClick = {
                scope.launch {
                    val spec = ThemeSpec(
                        id = "custom",
                        name = "我的主题",
                        author = "本地",
                        category = "自定义",
                        mode = if (dark) "dark" else "light",
                        accent = accent,
                        icon = cn.stickykee.nativeapp.common.theme.IconStyleSpec(shape = iconShape),
                        font = cn.stickykee.nativeapp.common.theme.FontStyleSpec(scale = 0.8 + fontScale * 0.8),
                        motion = cn.stickykee.nativeapp.common.theme.MotionStyleSpec(scale = motionScale * 1.5),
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
                val text = readPackageText(context, uri)
                store.import(text)
            }.onSuccess { spec ->
                onLastImport(spec.name.ifBlank { spec.id })
                snackbar.showSnackbar("已导入「${spec.name.ifBlank { spec.id }}」v${spec.version}")
            }.onFailure { err ->
                snackbar.showSnackbar(if (err is ThemeParseError) err.message.orEmpty() else "导入失败：${err.message}")
            }
        }
    }

    SectionHeader("主题包导入")
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            "支持 .theme.json 主题包，以及内含 theme.json 的压缩包；导入后进入版本管理，可单独应用或删除。",
            style = t.fontXS,
            color = p.textMid,
        )
        Row(
            modifier = Modifier.padding(top = t.space2),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            SecondaryButton("选择文件", { launcher.launch("*/*") }, fullWidth = false)
            val custom = store.custom
            if (custom.isNotEmpty()) {
                SecondaryButton("删除导入", { scope.launch { store.remove(custom.first().id) } }, fullWidth = false)
            }
        }
        if (lastImport != null) {
            Text(
                "最近导入：$lastImport（已安装 ${store.state.installed.entries.joinToString { "${it.key}=v${it.value}" }}）",
                style = t.fontXS,
                color = p.textLow,
                modifier = Modifier.padding(top = t.space1),
            )
        }
    }
}

private fun readPackageText(context: Context, uri: Uri): String {
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw ThemeParseError.Malformed("无法读取文件")
    val name = uri.toString()
    if (!ThemePackageParser.isThemePackage(name)) throw ThemeParseError.Malformed("文件类型不支持")
    if (name.endsWith(".zip")) {
        ZipInputStream(stream).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name.endsWith(ThemePackageParser.PACKAGE_ENTRY)) {
                    return zip.readBytes().decodeToString()
                }
                entry = zip.nextEntry
            }
            throw ThemeParseError.Malformed("压缩包内没有 ${ThemePackageParser.PACKAGE_ENTRY}")
        }
    }
    return stream.use { it.readBytes().decodeToString() }
}
