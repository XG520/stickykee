package cn.stickykee.nativeapp.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.PluginActionResult
import cn.stickykee.nativeapp.common.api.PluginApi
import cn.stickykee.nativeapp.common.api.PluginConfigField
import cn.stickykee.nativeapp.common.api.PluginManifest
import cn.stickykee.nativeapp.common.api.PluginRecord
import cn.stickykee.nativeapp.common.api.PluginResultSpec
import cn.stickykee.nativeapp.common.api.PluginScreen
import cn.stickykee.nativeapp.common.api.PluginScreenDetailField
import cn.stickykee.nativeapp.common.api.PluginScreenField
import cn.stickykee.nativeapp.common.api.PluginJobState
import cn.stickykee.nativeapp.common.api.PluginValidateResult
import cn.stickykee.nativeapp.common.card.CardPackageException
import cn.stickykee.nativeapp.common.card.CardPackageParser
import cn.stickykee.nativeapp.common.card.assetRefs
import cn.stickykee.nativeapp.common.theme.ThemeSpec
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSelectField
import cn.stickykee.nativeapp.ui.design.SkSheet
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.launcher.CardPluginRegistry
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Palette
import cn.stickykee.nativeapp.ui.theme.ThemeState
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * 插件中心（主题 / 卡片 / 功能 三类模块的统一入口）。
 *
 * 流程：列表 → 选 zip 导入（先 validate 干跑，展示清单/体积/文件数/警告/危险权限逐项勾选）→
 * 安装 → 详情（启停 / 配置表单 / 声明式功能页 / 应用主题 / 导入卡片 / 卸载）。
 *
 * APK 侧只做三件「不执行第三方代码」的事：
 *  1. 主题：把包内 theme.json 解析成 [ThemeSpec]，走既有主题安装/应用通道立即生效；
 *  2. 卡片：解析 cards 目录下的卡片 JSON 为卡片包，逐个下载包内素材后交给 [CardPluginRegistry]；
 *  3. 功能：按清单 screens 渲染表单，提交时调用服务端动作，按 result.path 点路径取值展示。
 */
@Composable
fun PluginCenterScreen(
    api: PluginApi,
    theme: ThemeState,
    /** 安装 / 启停 / 卸载 / 写配置仅管理员；非管理员仍可查看列表与执行已声明动作 */
    canManage: Boolean,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var plugins by remember { mutableStateOf<List<PluginRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(0) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var activeScreen by remember { mutableStateOf<PluginScreen?>(null) }
    var draft by remember { mutableStateOf<PluginImportDraft?>(null) }
    var uninstallTarget by remember { mutableStateOf<PluginRecord?>(null) }
    var busy by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        loading = true
        error = null
        runCatching { api.list() }
            .onSuccess { plugins = it }
            .onFailure { error = it.message ?: "读取插件列表失败" }
        loading = false
    }

    LaunchedEffect(api) {
        CardPluginRegistry.init(context)
        refresh()
    }

    fun setEnabled(record: PluginRecord, on: Boolean) {
        if (!canManage) {
            scope.launch { snackbar.showSnackbar("仅管理员可以启停插件") }
            return
        }
        scope.launch {
            runCatching { if (on) api.enable(record.id) else api.disable(record.id) }
                .onSuccess { snackbar.showSnackbar(if (on) "已启用「${record.name}」" else "已停用「${record.name}」"); refresh() }
                .onFailure { snackbar.showSnackbar("操作失败：${it.message}") }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!canManage) {
            scope.launch { snackbar.showSnackbar("仅管理员可以安装插件") }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            busy = true
            runCatching {
                val (fileName, bytes) = readPluginFile(context, uri)
                PluginImportDraft(fileName, bytes, api.validate(fileName, bytes))
            }.onSuccess { draft = it; installError = null }
                .onFailure { snackbar.showSnackbar("解析失败：${it.message ?: "文件不可读"}") }
            busy = false
        }
    }

    val shown = remember(plugins, filter) {
        when (filter) {
            1 -> plugins.filter { it.type == PluginManifest.TYPE_THEME || (it.type == PluginManifest.TYPE_BUNDLE && it.theme != null) }
            2 -> plugins.filter { it.type == PluginManifest.TYPE_CARD || (it.type == PluginManifest.TYPE_BUNDLE && it.cards.isNotEmpty()) }
            3 -> plugins.filter { it.type == PluginManifest.TYPE_FEATURE || (it.type == PluginManifest.TYPE_BUNDLE && it.screens.isNotEmpty()) }
            else -> plugins
        }
    }
    val selected = plugins.firstOrNull { it.id == selectedId }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SkTopBar(
                    title = "插件中心",
                    onBack = onBack,
                    actions = {
                        SkIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "刷新插件列表",
                            onClick = { scope.launch { refresh() } },
                        )
                        Spacer(Modifier.width(4.dp))
                        SkIconButton(
                            icon = Icons.Rounded.Add,
                            contentDescription = "导入插件",
                            onClick = { picker.launch("*/*") },
                            filled = true,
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
                verticalArrangement = Arrangement.spacedBy(Sk.gap),
            ) {
                Column {
                    Text("插件中心", style = SkType.title, color = p.textHi)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "主题 / 卡片 / 功能三类模块，导入 zip 即生效，无需重装 APK",
                        style = SkType.sub, color = p.textMid,
                    )
                }

                SkSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (plugins.isEmpty()) "还没有安装插件" else "已安装 ${plugins.size} 个插件",
                                style = SkType.rowTitle, color = p.textHi,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                if (!canManage) "当前账号只能查看与执行，安装/启停需管理员"
                                else "启用 ${plugins.count { it.enabled }} 个 · 点右上角 + 导入 zip 包",
                                style = SkType.sub, color = p.textLow,
                            )
                        }
                        if (loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = p.accentInk, strokeWidth = 2.dp,
                            )
                        }
                    }
                }

                SkSegmented(
                    options = listOf("全部", "主题", "卡片", "功能"),
                    selectedIndex = filter,
                    onSelect = { filter = it },
                )

                error?.let {
                    Text("读取失败：$it", style = SkType.sub, color = p.err)
                }

                if (shown.isEmpty()) {
                    SkEmpty(
                        title = if (plugins.isEmpty()) "插件中心是空的" else "这个分类下没有插件",
                        hint = if (plugins.isEmpty()) "支持导入主题 / 卡片 / 功能插件 zip 包" else "切换到「全部」看看其他类型",
                        icon = Icons.Outlined.Extension,
                        actionLabel = if (canManage && plugins.isEmpty()) "导入插件" else null,
                        onAction = if (canManage && plugins.isEmpty()) ({ picker.launch("*/*") }) else null,
                    )
                } else {
                    SkSectionLabel("已安装", count = shown.size.toString())
                    shown.forEach { record ->
                        PluginCard(record = record, onClick = { selectedId = record.id })
                    }
                }
            }
        }
        AppSnackbarHost(snackbar)
    }

    // ---- 详情 / 功能页 弹层（同一时刻只显示一层，功能页关闭后回到详情）----
    val screen = activeScreen
    if (screen != null && selected != null) {
        PluginScreenSheet(
            record = selected,
            screen = screen,
            api = api,
            onDismiss = { activeScreen = null },
        )
    } else if (selected != null) {
        PluginDetailSheet(
            record = selected,
            canManage = canManage,
            api = api,
            theme = theme,
            onDismiss = { selectedId = null },
            onToggle = { setEnabled(selected, it) },
            onUninstall = { uninstallTarget = selected },
            onOpenScreen = { activeScreen = it },
        )
    }

    uninstallTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { uninstallTarget = null },
            containerColor = Sk.surface(),
            title = { Text("卸载「${target.name}」", style = SkType.title, color = p.textHi) },
            text = {
                Text(
                    "将删除插件文件与配置；由它导入的桌面卡片需要手动移除。",
                    style = SkType.sub, color = p.textMid,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    uninstallTarget = null
                    scope.launch {
                        runCatching { api.uninstall(target.id) }
                            .onSuccess {
                                if (selectedId == target.id) selectedId = null
                                snackbar.showSnackbar("已卸载「${target.name}」")
                                refresh()
                            }
                            .onFailure { snackbar.showSnackbar("卸载失败：${it.message}") }
                    }
                }) { Text("卸载", color = p.err) }
            },
            dismissButton = {
                TextButton(onClick = { uninstallTarget = null }) { Text("取消", color = p.textMid) }
            },
        )
    }

    // 导入过程中的进度提示（validate / install 都在跑网络）
    if (busy && draft == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(p.scrim),
            contentAlignment = Alignment.Center,
        ) {
            SkSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp), color = p.accentInk, strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("正在解析插件包…", style = SkType.sub, color = p.textHi)
                }
            }
        }
    }

    draft?.let { d ->
        PluginImportSheet(
            draft = d,
            canManage = canManage,
            installing = busy,
            error = installError,
            onDismiss = { draft = null; installError = null },
            onInstall = { granted ->
                scope.launch {
                    busy = true
                    installError = null
                    runCatching { api.install(d.fileName, d.bytes, granted) }
                        .onSuccess {
                            draft = null
                            snackbar.showSnackbar("已安装「${it.name}」v${it.version}")
                            refresh()
                        }
                        .onFailure { installError = it.message ?: "安装失败" }
                    busy = false
                }
            },
        )
    }
}

// ---------------------------------------------------------------- 列表项

@Composable
private fun PluginCard(record: PluginRecord, onClick: () -> Unit) {
    val p = LocalPalette.current
    val tone = pluginTone(record.type, p)
    SkSurface(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.Top) {
            SkIconBadge(icon = pluginIcon(record.type), tone = tone)
            Column(Modifier.weight(1f).padding(start = Sk.gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        record.name.ifBlank { record.id },
                        style = SkType.rowTitle, color = p.textHi,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    PluginTag(
                        text = if (record.enabled) "已启用" else "已停用",
                        tone = if (record.enabled) p.ok else p.textLow,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "${pluginTypeLabel(record.type)} · v${record.version.ifBlank { "1.0.0" }} · ${formatBytes(record.sizeBytes)}",
                    style = SkType.sub, color = p.textMid, maxLines = 1,
                )
                if (record.description.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        record.description,
                        style = SkType.sub, color = p.textLow, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val extras = buildList {
                    if (record.theme != null) add("主题")
                    if (record.cards.isNotEmpty()) add("卡片 ${record.cards.size} 张")
                    if (record.screens.isNotEmpty()) add("功能页 ${record.screens.size} 个")
                    val labels = record.entries.map { it.label }.filter { it.isNotBlank() }
                    if (labels.isNotEmpty()) add("入口 " + labels.joinToString("、"))
                }
                if (extras.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        extras.joinToString(" · "),
                        style = SkType.sub, color = p.accentInk, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginTag(text: String, tone: Color) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(tone.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, style = SkType.label, color = tone, maxLines = 1)
    }
}

// ---------------------------------------------------------------- 详情

@Composable
private fun PluginDetailSheet(
    record: PluginRecord,
    canManage: Boolean,
    api: PluginApi,
    theme: ThemeState,
    onDismiss: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    onOpenScreen: (PluginScreen) -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var applying by remember(record.id) { mutableStateOf(false) }
    var importingCards by remember(record.id) { mutableStateOf(false) }
    // 弹层打开时底部 Snackbar 会被遮住，操作结果就地显示
    var notice by remember(record.id) { mutableStateOf<String?>(null) }
    var noticeFailed by remember(record.id) { mutableStateOf(false) }
    // 定时任务运行状态（服务端内存状态，失败时保持空列表，不阻塞详情页）
    var jobStates by remember(record.id) { mutableStateOf<List<PluginJobState>>(emptyList()) }
    val report: (Boolean, String) -> Unit = { ok, msg -> noticeFailed = !ok; notice = msg }
    val reportOk: (String) -> Unit = { msg -> report(true, msg) }

    LaunchedEffect(record.id) {
        if (record.jobs.isNotEmpty()) {
            runCatching { api.jobs() }.onSuccess { jobStates = it }
        }
    }

    SkSheet(
        title = record.name.ifBlank { record.id },
        subtitle = "${pluginTypeLabel(record.type)} · v${record.version.ifBlank { "1.0.0" }} · ${formatBytes(record.sizeBytes)}",
        onDismiss = onDismiss,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(Sk.gap)) {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "关闭",
                    onClick = onDismiss,
                    fillWidth = false,
                    modifier = Modifier.weight(1f),
                )
                SkButton(
                    style = SkButtonStyle.Danger,
                    text = "卸载",
                    onClick = onUninstall,
                    enabled = canManage,
                    fillWidth = false,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) {
        if (record.description.isNotBlank()) {
            Text(record.description, style = SkType.sub, color = p.textMid)
            Spacer(Modifier.height(Sk.gap))
        }

        notice?.let {
            Text(it, style = SkType.sub, color = if (noticeFailed) p.err else p.ok)
            Spacer(Modifier.height(Sk.gap))
        }

        SkSurface(modifier = Modifier.fillMaxWidth()) {
            InfoRow("作者", record.author.ifBlank { "未标注" })
            InfoRow("安装时间", record.installedAt.ifBlank { "—" })
            InfoRow("标识", record.id)
            if (record.permissions.isNotEmpty()) {
                InfoRow("权限", record.permissions.joinToString("、") { permissionLabel(it) })
            }
            if (record.httpHosts.isNotEmpty()) {
                InfoRow("可访问域名", record.httpHosts.joinToString("、"))
            }
            if (record.entries.isNotEmpty()) {
                InfoRow("入口", record.entries.joinToString("、") { it.label })
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("启用插件", style = SkType.rowTitle, color = p.textHi)
                    Text(
                        if (record.enabled) "入口可见，动作可执行" else "停用后入口隐藏、动作被拒绝",
                        style = SkType.sub, color = p.textLow,
                    )
                }
                SkSwitch(checked = record.enabled, enabled = canManage, onCheckedChange = onToggle)
            }
        }

        // ---- 主题 ----
        if (record.theme != null) {
            SkSectionLabel("主题包")
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "应用后立即切换配色 / 图标 / 字体 / 背景，可在「主题与卡片」里再次选择或恢复默认。",
                    style = SkType.sub, color = p.textMid,
                )
                Spacer(Modifier.height(Sk.gap))
                SkButton(
                    text = if (applying) "正在应用…" else "应用此主题",
                    loading = applying,
                    onClick = {
                        scope.launch {
                            applying = true
                            runCatching {
                                val spec = themeSpecOf(record)
                                theme.store.saveCustom(spec)
                                theme.applyTheme(spec)
                                spec
                            }.onSuccess { reportOk("已应用主题「${it.name}」") }
                                .onFailure { report(false, "应用主题失败：${it.message}") }
                            applying = false
                        }
                    },
                )
            }
        }

        // ---- 卡片 ----
        if (record.cards.isNotEmpty()) {
            SkSectionLabel("卡片包", count = record.cards.size.toString())
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "导入后出现在「添加到仪表盘 → 集成卡片」，包内图片会按路径自动下载。",
                    style = SkType.sub, color = p.textMid,
                )
                Spacer(Modifier.height(Sk.gap))
                SkButton(
                    text = if (importingCards) "正在导入…" else "导入到桌面",
                    loading = importingCards,
                    onClick = {
                        scope.launch {
                            importingCards = true
                            runCatching { importCards(record, api) }
                                .onSuccess { names ->
                                    reportOk(
                                        if (names.isEmpty()) "没有可导入的卡片"
                                        else "已导入 ${names.size} 张卡片：${names.joinToString("、")}",
                                    )
                                }
                                .onFailure { report(false, "卡片导入失败：${it.message}") }
                            importingCards = false
                        }
                    },
                )
            }
        }

        // ---- 功能页 ----
        if (record.screens.isNotEmpty()) {
            SkSectionLabel("功能页")
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                record.screens.forEach { screen ->
                    SkRow(
                        title = screen.title.ifBlank { screen.id },
                        sub = screen.description.ifBlank { "${screenTypeLabel(screen.type)}页 · 动作 ${screen.action}" },
                        icon = pluginIcon(PluginManifest.TYPE_FEATURE),
                        tone = pluginTone(PluginManifest.TYPE_FEATURE, p),
                        onClick = { onOpenScreen(screen) },
                        showChevron = true,
                    )
                }
            }
        }

        // ---- 定时任务（清单声明 + 最近执行状态）----
        if (record.jobs.isNotEmpty()) {
            SkSectionLabel("定时任务")
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                record.jobs.forEach { job ->
                    val st = jobStates.firstOrNull { it.pluginId == record.id && it.jobId == job.id }
                    val sub = buildString {
                        append("每 ${job.every}")
                        if (!record.enabled) append(" · 已暂停")
                        job.entity?.id?.takeIf { it.isNotBlank() }?.let { append(" · 发布 $it") }
                        if (st == null) {
                            append(" · 尚未执行")
                        } else {
                            if (st.lastRun.isNotBlank()) append(" · 最近 ${shortTime(st.lastRun)}")
                            if (st.lastState.isNotBlank()) append(" · 值 ${st.lastState}")
                            if (st.lastError.isNotBlank()) append(" · 失败：${st.lastError}")
                        }
                    }
                    SkRow(
                        title = job.name.ifBlank { job.id },
                        sub = sub,
                        icon = pluginIcon(PluginManifest.TYPE_FEATURE),
                        tone = pluginTone(PluginManifest.TYPE_FEATURE, p),
                    )
                }
            }
        }

        // ---- 配置 ----
        if (record.config.isNotEmpty()) {
            SkSectionLabel("插件配置")
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                PluginConfigForm(record = record, api = api, canManage = canManage, onReport = report)
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = SkType.sub, color = p.textLow, modifier = Modifier.width(88.dp))
        Text(value, style = SkType.sub, color = p.textHi, modifier = Modifier.weight(1f))
    }
}

// ---------------------------------------------------------------- 配置表单

@Composable
private fun PluginConfigForm(
    record: PluginRecord,
    api: PluginApi,
    canManage: Boolean,
    /** 就地提示：(是否成功, 文案) —— 弹层内不用底部 Snackbar，避免被遮挡 */
    onReport: (Boolean, String) -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var values by remember(record.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var secretSet by remember(record.id) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var loading by remember(record.id) { mutableStateOf(true) }
    var saving by remember(record.id) { mutableStateOf(false) }

    LaunchedEffect(record.id) {
        loading = true
        runCatching { api.config(record.id) }
            .onSuccess { cfg ->
                values = record.config.associate { f ->
                    val raw = cfg.values[f.key].orEmpty()
                    // 敏感项服务端恒返回空串：保持空白即「不修改」
                    f.key to if (f.secret) "" else raw.ifEmpty { f.default }
                }
                secretSet = cfg.secretSet
            }
            .onFailure { onReport(false, "读取配置失败：${it.message}") }
        loading = false
    }

    if (loading) {
        Text("正在读取配置…", style = SkType.sub, color = p.textLow)
        return
    }

    record.config.forEachIndexed { index, field ->
        if (index > 0) Spacer(Modifier.height(Sk.gap))
        PluginConfigFieldRow(
            field = field,
            value = values[field.key].orEmpty(),
            secretConfigured = secretSet[field.key] == true,
            enabled = canManage,
            onValueChange = { values = values + (field.key to it) },
        )
    }

    Spacer(Modifier.height(Sk.gap))
    SkButton(
        text = "保存配置",
        loading = saving,
        enabled = canManage,
        onClick = {
            val missing = record.config.filter { field ->
                field.required && !field.secret && values[field.key].isNullOrBlank()
            }
            if (missing.isNotEmpty()) {
                onReport(false, "请填写：${missing.joinToString("、") { it.label.ifBlank { it.key } }}")
                return@SkButton
            }
            scope.launch {
                saving = true
                runCatching { api.saveConfig(record.id, values) }
                    .onSuccess { onReport(true, "配置已保存") }
                    .onFailure { onReport(false, "保存失败：${it.message}") }
                saving = false
            }
        },
    )
    if (!canManage) {
        Spacer(Modifier.height(4.dp))
        Text("仅管理员可以修改插件配置", style = SkType.sub, color = p.textLow)
    }
}

@Composable
private fun PluginConfigFieldRow(
    field: PluginConfigField,
    value: String,
    secretConfigured: Boolean,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    val p = LocalPalette.current
    when (field.type) {
        "switch" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(field.label.ifBlank { field.key }, style = SkType.rowTitle, color = p.textHi)
                if (field.help.isNotBlank()) {
                    Text(field.help, style = SkType.sub, color = p.textLow)
                }
            }
            SkSwitch(checked = value == "true", enabled = enabled, onCheckedChange = { onValueChange(it.toString()) })
        }

        "select" -> SkSelectField(
            value = value,
            options = field.options,
            onSelect = onValueChange,
            label = field.label.ifBlank { field.key },
            placeholder = field.placeholder.ifBlank { "请选择" },
            enabled = enabled,
        )

        "textarea" -> PluginTextArea(
            value = value,
            onValueChange = onValueChange,
            label = field.label.ifBlank { field.key },
            placeholder = field.placeholder,
            enabled = enabled,
        )

        else -> {
            val hint = if (field.type == "password" && secretConfigured) {
                "已配置，留空保持原值"
            } else {
                field.placeholder.ifBlank { field.label }
            }
            SkField(
                value = value,
                onValueChange = onValueChange,
                label = field.label.ifBlank { field.key },
                placeholder = hint,
                keyboardType = if (field.type == "number") KeyboardType.Number else KeyboardType.Text,
                visualTransformation = if (field.type == "password") PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
    }
    if (field.help.isNotBlank() && field.type != "switch") {
        Text(
            field.help,
            style = SkType.sub, color = p.textLow,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** 多行输入（textarea）：SkField 只有单行，这里复刻同一套柔光底槽外观 */
@Composable
private fun PluginTextArea(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = SkType.label, color = p.textMid)
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp)
                .clip(Sk.shape(Sk.radiusField))
                .background(Sk.fieldSurface())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                maxLines = 6,
                textStyle = SkType.body.copy(color = p.textHi),
                cursorBrush = SolidColor(p.accentInk),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(placeholder, style = SkType.body, color = p.textLow)
                        }
                        inner()
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------- 功能页（表单 / 列表 / 详情）

@Composable
private fun PluginScreenSheet(
    record: PluginRecord,
    screen: PluginScreen,
    api: PluginApi,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    // list / detail 页没有输入项：打开即调用动作取数据
    val isDataPage = screen.type == "list" || screen.type == "detail"
    var values by remember(screen.id) {
        mutableStateOf(screen.fields.associate { it.key to it.default })
    }
    var running by remember(screen.id) { mutableStateOf(false) }
    var result by remember(screen.id) { mutableStateOf<PluginActionResult?>(null) }
    var resultText by remember(screen.id) { mutableStateOf("") }
    var failure by remember(screen.id) { mutableStateOf<String?>(null) }
    // 列表页展开项下标（-1 表示全部收起）
    var expanded by remember(screen.id) { mutableStateOf(-1) }

    suspend fun runAction() {
        running = true
        failure = null
        runCatching { api.action(record.id, screen.action, values) }
            .onSuccess {
                result = it
                resultText = renderResult(it, screen.result)
            }
            .onFailure { failure = it.message ?: "动作执行失败" }
        running = false
    }

    LaunchedEffect(screen.id, record.enabled) {
        if (isDataPage && record.enabled) runAction()
    }

    SkSheet(
        title = screen.title.ifBlank { record.name },
        subtitle = screen.description.ifBlank {
            when (screen.type) {
                "list" -> "由插件声明的列表页"
                "detail" -> "由插件声明的详情页"
                else -> "由插件声明的表单页"
            }
        },
        onDismiss = onDismiss,
        footer = {
            SkButton(
                text = screen.submitLabel.ifBlank { if (isDataPage) "刷新" else "提交" },
                loading = running,
                onClick = {
                    if (!record.enabled) {
                        failure = "插件已停用，需启用后才能执行。"
                        return@SkButton
                    }
                    if (!isDataPage) {
                        val missing = screen.fields.filter { it.required && values[it.key].isNullOrBlank() }
                        if (missing.isNotEmpty()) {
                            failure = "请填写：${missing.joinToString("、") { it.label.ifBlank { it.key } }}"
                            return@SkButton
                        }
                    }
                    scope.launch { runAction() }
                },
            )
        },
    ) {
        if (record.screens.size > 1) {
            Text(
                "该插件共 ${record.screens.size} 个功能页，当前：${screen.title.ifBlank { screen.id }}",
                style = SkType.sub, color = p.textLow,
            )
            Spacer(Modifier.height(Sk.gap))
        }

        when (screen.type) {
            "list" -> {
                val all = screenItems(screen, result)
                val items = if (all.size > LIST_RENDER_LIMIT) all.take(LIST_RENDER_LIMIT) else all
                if (items.isEmpty()) {
                    Text(
                        if (running) "正在加载…" else "没有可展示的数据。",
                        style = SkType.sub, color = p.textMid,
                    )
                } else {
                    items.forEachIndexed { index, item ->
                        val sub = listOf(
                            jsonText(item, screen.item.subtitlePath),
                            jsonText(item, screen.item.badgePath),
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                        val hasDetail = screen.detailFields.isNotEmpty()
                        SkRow(
                            title = jsonText(item, screen.item.titlePath).ifBlank { "第 ${index + 1} 项" },
                            sub = sub.takeIf { it.isNotBlank() },
                            icon = pluginIcon(PluginManifest.TYPE_FEATURE),
                            tone = pluginTone(PluginManifest.TYPE_FEATURE, p),
                            onClick = if (hasDetail) {
                                { expanded = if (expanded == index) -1 else index }
                            } else null,
                            showChevron = hasDetail,
                        )
                        if (hasDetail && expanded == index) {
                            PluginDetailFields(screen.detailFields, item)
                        }
                    }
                    if (all.size > LIST_RENDER_LIMIT) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "共 ${all.size} 项，仅显示前 $LIST_RENDER_LIMIT 项",
                            style = SkType.sub, color = p.textLow,
                        )
                    }
                }
            }

            "detail" -> {
                if (result?.json == null) {
                    Text(
                        if (running) "正在加载…" else "暂无数据。",
                        style = SkType.sub, color = p.textMid,
                    )
                } else {
                    PluginDetailFields(screen.detailFields, result?.json)
                }
            }

            else -> {
                if (screen.fields.isEmpty()) {
                    Text("该页面没有输入项，直接提交即可。", style = SkType.sub, color = p.textMid)
                }
                screen.fields.forEachIndexed { index, field ->
                    if (index > 0) Spacer(Modifier.height(Sk.gap))
                    PluginScreenFieldRow(
                        field = field,
                        value = values[field.key].orEmpty(),
                        onValueChange = { values = values + (field.key to it) },
                    )
                }
            }
        }

        failure?.let {
            Spacer(Modifier.height(Sk.gap))
            Text("执行失败：$it", style = SkType.sub, color = p.err)
        }

        // 表单页展示动作结果；列表 / 详情页已按路径渲染，不再重复输出整段 JSON
        if (!isDataPage) {
            result?.let { res ->
                Spacer(Modifier.height(Sk.gap))
                SkSurface(modifier = Modifier.fillMaxWidth(), tint = p.ok) {
                    Text(
                        "结果 · HTTP ${res.status} · ${res.elapsedMs}ms",
                        style = SkType.label, color = p.ok,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(resultText, style = SkType.sub, color = p.textHi)
                }
            }
        }
    }
}

/** 详情字段区块：label + 取值路径渲染（列表展开项与详情页共用）。 */
@Composable
private fun PluginDetailFields(fields: List<PluginScreenDetailField>, root: JsonElement?) {
    if (root == null || fields.isEmpty()) return
    Column {
        fields.forEach { f -> InfoRow(f.label.ifBlank { f.path }, jsonText(root, f.path)) }
    }
}

/** 列表页取数组：itemsPath 为空或无数据时返回空列表。 */
private fun screenItems(screen: PluginScreen, result: PluginActionResult?): List<JsonElement> {
    val root = result?.json ?: return emptyList()
    if (screen.itemsPath.isBlank()) return emptyList()
    val hit = lookupPath(root, screen.itemsPath) ?: return emptyList()
    return if (hit is JsonArray) hit.toList() else emptyList()
}

/** 点路径取值转展示文本（对象/数组按 JSON 美化输出）。 */
private fun jsonText(root: JsonElement?, path: String): String {
    if (root == null || path.isBlank()) return ""
    val hit = lookupPath(root, path) ?: return ""
    return if (hit is JsonPrimitive) hit.content
    else prettyJson.encodeToString(JsonElement.serializer(), hit)
}

@Composable
private fun PluginScreenFieldRow(
    field: PluginScreenField,
    value: String,
    onValueChange: (String) -> Unit,
) {
    val p = LocalPalette.current
    when (field.type) {
        "switch" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(field.label.ifBlank { field.key }, style = SkType.rowTitle, color = p.textHi)
                if (field.placeholder.isNotBlank()) {
                    Text(field.placeholder, style = SkType.sub, color = p.textLow)
                }
            }
            SkSwitch(checked = value == "true", onCheckedChange = { onValueChange(it.toString()) })
        }

        "select" -> SkSelectField(
            value = value,
            options = field.options,
            onSelect = onValueChange,
            label = field.label.ifBlank { field.key },
            placeholder = field.placeholder.ifBlank { "请选择" },
        )

        "textarea" -> PluginTextArea(
            value = value,
            onValueChange = onValueChange,
            label = field.label.ifBlank { field.key },
            placeholder = field.placeholder,
        )

        else -> SkField(
            value = value,
            onValueChange = onValueChange,
            label = field.label.ifBlank { field.key },
            placeholder = field.placeholder.ifBlank { field.label },
            keyboardType = if (field.type == "number") KeyboardType.Number else KeyboardType.Text,
            visualTransformation = if (field.type == "password") PasswordVisualTransformation() else VisualTransformation.None,
        )
    }
    if (field.required) {
        Text(
            "必填",
            style = SkType.label, color = p.warn,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

// ---------------------------------------------------------------- 导入预览

private data class PluginImportDraft(
    val fileName: String,
    val bytes: ByteArray,
    val preview: PluginValidateResult,
)

@Composable
private fun PluginImportSheet(
    draft: PluginImportDraft,
    canManage: Boolean,
    installing: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onInstall: (List<String>) -> Unit,
) {
    val p = LocalPalette.current
    val preview = draft.preview
    val manifest = preview.manifest
    val risky = preview.risky
    var granted by remember(draft) { mutableStateOf(risky.associateWith { false }) }
    val allGranted = risky.all { granted[it] == true }

    SkSheet(
        title = "导入插件",
        subtitle = "${manifest.name.ifBlank { manifest.id }} · v${manifest.version.ifBlank { "1.0.0" }}",
        onDismiss = onDismiss,
        footer = {
            SkButton(
                text = if (risky.isEmpty()) "安装" else if (allGranted) "确认授权并安装" else "请逐项确认权限",
                loading = installing,
                enabled = canManage && allGranted && !installing,
                onClick = { onInstall(granted.filterValues { it }.keys.toList()) },
            )
        },
    ) {
        SkSurface(modifier = Modifier.fillMaxWidth()) {
            InfoRow("类型", pluginTypeLabel(manifest.type))
            InfoRow("版本", manifest.version.ifBlank { "1.0.0" })
            InfoRow("作者", manifest.author.ifBlank { "未标注" })
            InfoRow("体积", formatBytes(preview.sizeBytes))
            InfoRow("文件数", "${preview.fileCount} 个")
            InfoRow("内容", buildString {
                append(if (preview.hasTheme) "主题" else "无主题")
                append(" · 卡片 ${preview.cardCount} 张 · 动作 ${manifest.actions.size} 个")
                if (preview.jobCount > 0) append(" · 定时任务 ${preview.jobCount} 个")
            })
            if (manifest.description.isNotBlank()) {
                InfoRow("说明", manifest.description)
            }
        }

        preview.checks.forEach { check ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (check.ok) "✓" else "×",
                    style = SkType.sub, color = if (check.ok) p.ok else p.err,
                )
                Spacer(Modifier.width(8.dp))
                Text(check.label, style = SkType.sub, color = p.textMid)
            }
        }

        if (preview.warnings.isNotEmpty()) {
            SkSectionLabel("提示")
            preview.warnings.forEach { warning ->
                Text("· $warning", style = SkType.sub, color = p.warn)
            }
        }

        SkSectionLabel("权限授权", count = if (risky.isEmpty()) "无" else "${risky.size} 项")
        if (risky.isEmpty()) {
            Text(
                "该插件只使用自身素材与配置，不需要额外授权。",
                style = SkType.sub, color = p.textMid,
            )
        } else {
            Text(
                "插件不能执行任意代码，以下能力由服务端代为执行，请逐项确认：",
                style = SkType.sub, color = p.textLow,
            )
            risky.forEach { perm ->
                SkRow(
                    title = permissionLabel(perm),
                    sub = perm,
                    icon = Icons.Outlined.Extension,
                    tone = p.warn,
                    trailing = {
                        SkSwitch(
                            checked = granted[perm] == true,
                            onCheckedChange = { granted = granted + (perm to it) },
                        )
                    },
                )
            }
        }

        if (!canManage) {
            Spacer(Modifier.height(Sk.gap))
            Text("仅管理员可以安装插件", style = SkType.sub, color = p.err)
        }

        error?.let {
            Spacer(Modifier.height(Sk.gap))
            Text("安装失败：$it", style = SkType.sub, color = p.err)
        }
    }
}

// ---------------------------------------------------------------- 三类插件落地

/** 主题插件：theme.json 去掉 Web 端可选字段 `web` 后解析为 [ThemeSpec] 并归一化 */
private val pluginThemeJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = true
}

private fun themeSpecOf(record: PluginRecord): ThemeSpec {
    val obj = record.theme as? JsonObject
        ?: throw IllegalStateException("插件未包含主题包（theme.json）")
    val cleaned = JsonObject(obj.filterKeys { it != "web" })
    val spec = pluginThemeJson.decodeFromJsonElement(ThemeSpec.serializer(), cleaned)
    return spec.copy(
        id = spec.id.ifBlank { record.id },
        name = spec.name.ifBlank { record.name },
        author = spec.author.ifBlank { record.author },
    ).normalized()
}

/**
 * 卡片插件：逐张解析 cards 目录下的 JSON，按 [CardPackageParser] 声明的素材引用
 * 用 `/plugins/asset?id=<pluginId>&path=assets/<ref>` 下载，再交给 [CardPluginRegistry]。
 * 任何素材缺失都直接报出具体路径，避免导入一张「缺图」的卡片。
 */
private suspend fun importCards(record: PluginRecord, api: PluginApi): List<String> {
    val imported = mutableListOf<String>()
    val errors = mutableListOf<String>()
    record.cards.forEach { raw ->
        val text = raw.toString()
        runCatching {
            val spec = CardPackageParser.parse(text)
            val assets = LinkedHashMap<String, ByteArray>()
            spec.assetRefs().forEach { ref ->
                assets[ref] = runCatching { api.asset(record.id, "assets/$ref") }
                    .getOrElse {
                        throw CardPackageException("缺少素材：$ref（下载失败：${it.message ?: "未知错误"}）")
                    }
            }
            CardPluginRegistry.import(text, assets).name
        }.onSuccess { imported += it }
            .onFailure { errors += (it.message ?: "解析失败") }
    }
    if (imported.isEmpty() && errors.isNotEmpty()) {
        throw CardPackageException(errors.first())
    }
    if (errors.isNotEmpty()) {
        throw CardPackageException("${imported.size} 张成功；失败：${errors.first()}")
    }
    return imported
}

// ---------------------------------------------------------------- 取值与工具

private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

/** 列表页最多渲染的行数：插件可能一次返回上千条实体，超出会拖慢滚动 */
private const val LIST_RENDER_LIMIT = 300

/** 按 result.path（a.b.0.c）点路径取值；与 Service 端 RenderResult 口径一致 */
private fun renderResult(result: PluginActionResult, spec: PluginResultSpec): String {
    val json = result.json
    if (spec.path.isNotBlank() && json != null) {
        val hit = lookupPath(json, spec.path)
        if (hit != null) {
            return if (hit is JsonPrimitive && hit.isString) hit.content
            else prettyJson.encodeToString(JsonElement.serializer(), hit)
        }
    }
    if (json != null) return prettyJson.encodeToString(JsonElement.serializer(), json)
    if (result.text.isNotBlank()) return result.text
    return spec.empty.ifBlank { "（没有返回内容）" }
}

private fun lookupPath(root: JsonElement, path: String): JsonElement? {
    var cur: JsonElement = root
    path.split('.').map { it.trim() }.filter { it.isNotEmpty() }.forEach { seg ->
        cur = when (val node = cur) {
            is JsonObject -> node[seg] ?: return null
            is JsonArray -> {
                val idx = seg.toIntOrNull() ?: return null
                node.getOrNull(idx) ?: return null
            }
            else -> return null
        }
    }
    return cur
}

private fun screenTypeLabel(type: String): String = when (type) {
    "list" -> "列表"
    "detail" -> "详情"
    else -> "表单"
}

/** RFC3339 → MM-dd HH:mm（定时任务状态展示用；解析不了就原样返回） */
private fun shortTime(iso: String): String {
    val m = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})""").find(iso) ?: return iso
    val g = m.groupValues
    return "${g[2]}-${g[3]} ${g[4]}:${g[5]}"
}

private fun pluginTypeLabel(type: String): String = when (type) {
    PluginManifest.TYPE_THEME -> "主题"
    PluginManifest.TYPE_CARD -> "卡片"
    PluginManifest.TYPE_FEATURE -> "功能"
    PluginManifest.TYPE_BUNDLE -> "组合包"
    else -> type.ifBlank { "插件" }
}

private fun pluginIcon(type: String): ImageVector = when (type) {
    PluginManifest.TYPE_THEME -> Icons.Outlined.Palette
    PluginManifest.TYPE_CARD -> Icons.Outlined.Widgets
    PluginManifest.TYPE_FEATURE -> Icons.Outlined.Extension
    else -> Icons.Outlined.Layers
}

private fun pluginTone(type: String, p: Palette): Color = when (type) {
    PluginManifest.TYPE_THEME -> p.ok
    PluginManifest.TYPE_CARD -> p.accentInk
    PluginManifest.TYPE_FEATURE -> p.info
    else -> p.warn
}

/** 权限项的中文说明（未收录的自定义能力原样显示） */
private fun permissionLabel(perm: String): String = when (perm) {
    "http" -> "发起网络请求（仅限清单声明域名）"
    "notify" -> "发送通知"
    "ai" -> "调用 AI 能力"
    "ha.service" -> "调用 Home Assistant 服务"
    "entities.publish" -> "创建 / 发布实体"
    "data.read" -> "读取实体数据（只读）"
    "assets" -> "读取包内素材"
    "prefs" -> "读写插件自身配置"
    else -> perm
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes >= 1024L * 1024L -> "${(bytes * 10 / (1024L * 1024L)) / 10.0} MB"
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}

/** 读取系统文件选择器给出的 zip / json：字节与真实文件名（服务端按后缀判定 zip） */
private fun readPluginFile(context: Context, uri: Uri): Pair<String, ByteArray> {
    var name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull().orEmpty()
    if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    if (name.isBlank()) name = "plugin.zip"
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw IllegalStateException("无法读取所选文件")
    // zip 头（PK）但文件名丢了后缀：补上，否则服务端会按旧版单文件 JSON 解析
    if (!name.endsWith(".zip", ignoreCase = true) &&
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
    ) {
        name = name.substringBeforeLast('.') + ".zip"
    }
    return name to bytes
}
