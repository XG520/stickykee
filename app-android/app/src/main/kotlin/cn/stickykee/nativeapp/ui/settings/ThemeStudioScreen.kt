package cn.stickykee.nativeapp.ui.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.theme.IconPackSpec
import cn.stickykee.nativeapp.ui.components.HyperSlider
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSheet
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.launcher.APP_ENTRIES
import cn.stickykee.nativeapp.ui.launcher.launcherImage
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.LocalWallpaper
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.ThemeGlyphs
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import cn.stickykee.nativeapp.ui.theme.ThemeState
import cn.stickykee.nativeapp.ui.theme.motionMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FAMILIES = listOf(
    "system" to "系统", "sans" to "黑体", "serif" to "衬线", "mono" to "等宽", "rounded" to "手写",
)
private val WEIGHTS = listOf(
    "light" to "细", "regular" to "常规", "medium" to "半粗", "semibold" to "粗",
)
private val ICON_SHAPES = listOf("squircle" to "圆角方", "circle" to "圆形", "square" to "直角")
private val EASINGS = listOf(
    "standard" to "标准", "decelerate" to "减速", "accelerate" to "加速",
    "linear" to "线性", "emphasized" to "强调",
)
private val PRESETS = listOf(
    "aurora" to "极光", "dusk" to "暮色", "grid" to "网格", "paper" to "纸感", "waves" to "海浪",
)
private val BGFX = listOf("none" to "无", "tint" to "着色", "gradient" to "光晕", "blur" to "磨砂")
private val GRIDS = listOf("4x6", "4x7", "5x9")
private val TINTS = listOf(
    "#F5A15C" to "暖橙", "#EE7A70" to "朱砂", "#5DBB7E" to "苔绿",
    "#4FBFC0" to "青碧", "#6C9BE8" to "靛蓝", "#9C82E8" to "紫电",
    "#F2C230" to "鎏金", "#8C9AA8" to "石墨",
)

/** 单图标可自定义的对象：桌面 6 个应用 + 常用设备域 */
private val ICON_TARGETS: List<Pair<String, String>> =
    APP_ENTRIES.map { it.appId to it.label } + listOf(
        "light" to "灯光", "switch" to "开关", "fan" to "风扇", "climate" to "温控",
        "humidifier" to "加湿", "lock" to "门锁", "sensor" to "传感器",
        "weather" to "天气", "cover" to "窗帘",
    )

/**
 * 原生主题定制（三级页）。
 *
 * 设计口径（对齐系统桌面的「主题美化」而不是设置里的几个开关）：
 *  - 一页看全所有可定制维度：字体 / 字重 / 字号、图标风格 / 形状 / 尺寸 / 染色 / 单个图标、
 *    动效时长与曲线、全局背景（图案 / 相册图 / 遮罩 / 滤镜）、桌面网格；
 *  - **改动即预览**：所有修改先走 [ThemeState.preview]（只刷内存 + 运行时，不落盘），
 *    整棵 UI 树当帧重组 —— 拖滑块就能看到真实页面效果；点「保存主题」才写入本地存储；
 *  - 退出未保存时自动回滚（[ThemeState.discardPreview]），不会留下半成品主题；
 *  - 全部是 Compose 原生渲染：字体走 FontFamily/FontWeight，图标走 ImageVector，
 *    背景走 DrawScope 绘制，没有任何 WebView / CSS。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeStudioScreen(theme: ThemeState, onBack: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var draft by remember { mutableStateOf(theme.config) }
    var dirty by remember { mutableStateOf(false) }
    var glyphTarget by remember { mutableStateOf<String?>(null) }
    var showDomains by remember { mutableStateOf(false) }

    fun apply(next: ThemeConfig) {
        draft = next
        dirty = true
        theme.preview(next)
    }

    fun leave() {
        theme.discardPreview()
        onBack()
    }

    BackHandler { leave() }

    // 相册选图 → 拷贝到私有目录 → 解码 → 写入运行时（顺序不能反：图先就绪再切 image 模式）
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val file = withContext(Dispatchers.IO) { LocalWallpaper.copyToInternal(context, uri) }
            if (file == null) {
                Toast.makeText(context, "读取图片失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val bitmap = withContext(Dispatchers.IO) { LocalWallpaper.decode(file.absolutePath) }
            if (bitmap == null) {
                Toast.makeText(context, "图片解码失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            ThemeRuntime.setWallpaperBitmap(bitmap)
            apply(draft.copy(wallpaperMode = "image", wallpaperRef = file.absolutePath))
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SkTopBar(
                title = "主题定制",
                onBack = ::leave,
                actions = {
                    if (dirty) {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(p.accent)
                                .padding(horizontal = 16.dp)
                                .skPressable(scaleTo = 0.94f, onClick = {
                                    scope.launch {
                                        theme.save(draft)
                                        dirty = false
                                        Toast.makeText(context, "主题已保存", Toast.LENGTH_SHORT).show()
                                    }
                                }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("保存", style = SkType.sub.copy(fontWeight = FontWeight.SemiBold), color = p.onAccent)
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().skGlow(p.accentInk)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = Sk.pageH)
                    .padding(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                StudioPreviewPanel()

                StudioBlock("字体") {
                    StudioChips(
                        items = FAMILIES,
                        selected = draft.fontFamily,
                        onSelect = { apply(draft.copy(fontFamily = it)) },
                    )
                    SkSegmented(
                        options = WEIGHTS.map { it.second },
                        selectedIndex = WEIGHTS.indexOfFirst { it.first == draft.fontWeight }.coerceAtLeast(0),
                        onSelect = { apply(draft.copy(fontWeight = WEIGHTS[it].first)) },
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    HyperSlider(
                        value = draft.fontScale.toFloat(),
                        onValueChange = { apply(draft.copy(fontScale = it.toDouble())) },
                        valueRange = 0.8f..1.6f,
                        label = "字号",
                        valueText = "${"%.2f".format(draft.fontScale)}×",
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }

                StudioBlock("图标风格") {
                    SkSegmented(
                        options = listOf("线框", "填充", "圆润"),
                        selectedIndex = when (draft.iconGlyphStyle) {
                            IconPackSpec.GLYPH_FILLED -> 1
                            IconPackSpec.GLYPH_ROUNDED -> 2
                            else -> 0
                        },
                        onSelect = {
                            apply(
                                draft.copy(
                                    iconGlyphStyle = when (it) {
                                        1 -> IconPackSpec.GLYPH_FILLED
                                        2 -> IconPackSpec.GLYPH_ROUNDED
                                        else -> IconPackSpec.GLYPH_OUTLINED
                                    }
                                )
                            )
                        },
                    )
                    StudioChips(
                        items = ICON_SHAPES,
                        selected = draft.iconShape,
                        onSelect = { apply(draft.copy(iconShape = it)) },
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    HyperSlider(
                        value = draft.iconRadius.toFloat(),
                        onValueChange = { apply(draft.copy(iconRadius = it.toInt())) },
                        valueRange = 0f..26f,
                        label = "图标圆角",
                        valueText = "${draft.iconRadius}dp",
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    HyperSlider(
                        value = draft.iconScale.toFloat(),
                        onValueChange = { apply(draft.copy(iconScale = it.toDouble())) },
                        valueRange = 0.6f..1.4f,
                        label = "图标大小",
                        valueText = "${"%.2f".format(draft.iconScale)}×",
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("图标名称", style = SkType.rowTitle, color = p.textHi)
                            Text(
                                "桌面图标下方的文字标签",
                                style = SkType.sub,
                                color = p.textMid,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        SkSwitch(
                            checked = draft.iconLabel != "none",
                            onCheckedChange = { apply(draft.copy(iconLabel = if (it) "below" else "none")) },
                        )
                    }
                }

                StudioBlock("图标染色", sub = "整盘统一换色，或让每类设备各用各的语义色") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SkChip(
                            text = "跟随主题",
                            selected = draft.iconTint.isBlank(),
                            onClick = { apply(draft.copy(iconTint = "")) },
                        )
                        TINTS.forEach { (hex, label) ->
                            SkChip(
                                text = label,
                                selected = draft.iconTint.equals(hex, ignoreCase = true),
                                onClick = { apply(draft.copy(iconTint = hex)) },
                                tone = Color(android.graphics.Color.parseColor(hex)),
                            )
                        }
                    }
                }

                StudioBlock("单个图标", sub = "点一行即可换成任意内置字形，像主题包一样可单独改") {
                    ICON_TARGETS.take(6).forEach { (key, label) ->
                        StudioGlyphRow(key, label, draft) { glyphTarget = key }
                    }
                    if (showDomains) {
                        ICON_TARGETS.drop(6).forEach { (key, label) ->
                            StudioGlyphRow(key, label, draft) { glyphTarget = key }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .height(40.dp)
                            .clip(CircleShape)
                            .skPressable(scaleTo = 0.98f, onClick = { showDomains = !showDomains }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (showDomains) "收起设备图标" else "更多设备图标（${ICON_TARGETS.size - 6}）",
                            style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                            color = p.accentInk,
                        )
                    }
                }

                StudioBlock("动效", sub = "时长与曲线同时作用于转场、按压、开关、分段滑块") {
                    SkSegmented(
                        options = listOf("关闭", "慢", "标准", "快"),
                        selectedIndex = when {
                            draft.motionScale <= 0.05 -> 0
                            draft.motionScale < 0.85 -> 3
                            draft.motionScale > 1.25 -> 1
                            else -> 2
                        },
                        onSelect = {
                            apply(
                                draft.copy(
                                    motionScale = when (it) {
                                        0 -> 0.0
                                        1 -> 1.4
                                        3 -> 0.6
                                        else -> 1.0
                                    }
                                )
                            )
                        },
                    )
                    StudioChips(
                        items = EASINGS,
                        selected = draft.motionEasing,
                        onSelect = { apply(draft.copy(motionEasing = it)) },
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    StudioMotionDemo(modifier = Modifier.padding(top = 12.dp))
                }

                StudioBlock("全局背景") {
                    SkSegmented(
                        options = listOf("渐变", "图案", "图片"),
                        selectedIndex = when (draft.wallpaperMode) {
                            "image" -> 2
                            "preset" -> 1
                            else -> 0
                        },
                        onSelect = { index ->
                            when (index) {
                                2 -> if (draft.wallpaperRef.isNotBlank()) {
                                    apply(draft.copy(wallpaperMode = "image"))
                                } else {
                                    picker.launch("image/*")
                                }
                                1 -> apply(
                                    draft.copy(
                                        wallpaperMode = "preset",
                                        wallpaperPreset = draft.wallpaperPreset.ifBlank { "aurora" },
                                    )
                                )
                                else -> {
                                    ThemeRuntime.setWallpaperBitmap(null)
                                    apply(draft.copy(wallpaperMode = "none"))
                                }
                            }
                        },
                    )
                    if (draft.wallpaperMode == "preset") {
                        StudioChips(
                            items = PRESETS,
                            selected = draft.wallpaperPreset,
                            onSelect = { apply(draft.copy(wallpaperPreset = it)) },
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    if (draft.wallpaperMode == "image") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (draft.wallpaperRef.isBlank()) "还没有选择图片" else "已使用相册图片",
                                style = SkType.sub,
                                color = p.textMid,
                                modifier = Modifier.weight(1f),
                            )
                            SkButton(
                                text = "重新选择",
                                style = SkButtonStyle.Secondary,
                                onClick = { picker.launch("image/*") },
                                fillWidth = false,
                                modifier = Modifier.width(120.dp),
                            )
                        }
                    }
                    if (draft.wallpaperMode != "none") {
                        HyperSlider(
                            value = draft.wallpaperOverlay.toFloat(),
                            onValueChange = { apply(draft.copy(wallpaperOverlay = it.toInt())) },
                            valueRange = 0f..80f,
                            label = "压暗遮罩",
                            valueText = "${draft.wallpaperOverlay}%",
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    StudioChips(
                        items = BGFX,
                        selected = draft.bgfxEffect,
                        onSelect = { effect ->
                            apply(
                                draft.copy(
                                    bgfxEffect = effect,
                                    bgfxStrength = if (effect == "none") 0 else draft.bgfxStrength.coerceAtLeast(30),
                                )
                            )
                        },
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (draft.bgfxEffect != "none") {
                        HyperSlider(
                            value = draft.bgfxStrength.toFloat(),
                            onValueChange = { apply(draft.copy(bgfxStrength = it.toInt())) },
                            valueRange = 0f..100f,
                            label = "滤镜强度",
                            valueText = "${draft.bgfxStrength}%",
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }

                StudioBlock("桌面布局") {
                    SkSegmented(
                        options = GRIDS,
                        selectedIndex = GRIDS.indexOf(draft.gridPreset).coerceAtLeast(0),
                        onSelect = { apply(draft.copy(gridPreset = GRIDS[it])) },
                    )
                    Text(
                        "网格越密，单屏放得下越多卡片；修改即时生效，回桌面即可看到。",
                        style = SkType.sub,
                        color = p.textMid,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                SkButton(
                    text = "保存主题",
                    onClick = {
                        scope.launch {
                            theme.save(draft)
                            dirty = false
                            Toast.makeText(context, "主题已保存", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.padding(top = 4.dp),
                )
                SkButton(
                    text = "恢复默认外观",
                    style = SkButtonStyle.Secondary,
                    onClick = {
                        scope.launch {
                            theme.resetToDefault()
                            draft = theme.config
                            dirty = false
                            ThemeRuntime.setWallpaperBitmap(null)
                            Toast.makeText(context, "已恢复默认外观", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }

            glyphTarget?.let { key ->
                val label = ICON_TARGETS.firstOrNull { it.first == key }?.second ?: key
                SkSheet(
                    title = "选择「$label」图标",
                    subtitle = "内置矢量字形，切换零加载",
                    onDismiss = { glyphTarget = null },
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThemeGlyphs.ALL.forEach { item ->
                            GlyphCell(
                                item = item,
                                selected = draft.iconGlyphOverrides[key] == item.key,
                                onClick = {
                                    apply(
                                        draft.copy(
                                            iconGlyphOverrides = draft.iconGlyphOverrides + (key to item.key)
                                        )
                                    )
                                    glyphTarget = null
                                },
                            )
                        }
                    }
                    SkButton(
                        text = "恢复默认字形",
                        style = SkButtonStyle.Secondary,
                        onClick = {
                            apply(draft.copy(iconGlyphOverrides = draft.iconGlyphOverrides - key))
                            glyphTarget = null
                        },
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 局部组件

/** 可定制区块：微标签 + 一张无描边柔光卡（全页用同一种结构，视觉上像系统主题设置） */
@Composable
private fun StudioBlock(
    title: String,
    sub: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SkSectionLabel(text = title)
        SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            if (sub != null) {
                Text(
                    text = sub,
                    style = SkType.sub,
                    color = LocalPalette.current.textMid,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
            content()
        }
    }
}

// ColumnScope 的别名：让上面的块内容可以正常使用 weight() 等列布局能力
/** 胶囊多选一：字族 / 图标形状 / 曲线 / 图案等都用它，避免每处各写一套 FlowRow */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioChips(
    items: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { (key, label) ->
            SkChip(text = label, selected = key == selected, onClick = { onSelect(key) })
        }
    }
}

/** 动效试跑：点击后胶囊来回移动，用的就是当前主题的时长与曲线 */
@Composable
private fun StudioMotionDemo(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var atEnd by remember { mutableStateOf(false) }
    val x by animateDpAsState(
        targetValue = if (atEnd) 0.dp else 130.dp,
        animationSpec = tween(motionMs(360), easing = Motion.easing),
        label = "studioMotionDemo",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(CircleShape)
            .background(Sk.surfaceHigh())
            .skPressable(scaleTo = 0.99f, onClick = { atEnd = !atEnd }),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = x + 6.dp)
                .size(36.dp)
                .background(p.accent, CircleShape)
        )
        Text(
            text = "点我试动效",
            style = SkType.sub,
            color = p.textMid,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
        )
    }
}

/** 实时预览卡：这是「主题改动的真实观感」，不是示意图 —— 所有元素都读当前主题 */
@Composable
private fun StudioPreviewPanel() {
    val p = LocalPalette.current
    var switchOn by remember { mutableStateOf(true) }
    SkSurface(
        modifier = Modifier.fillMaxWidth(),
        tint = p.accent,
        tintAlpha = 0.16f,
        contentPadding = PaddingValues(18.dp),
    ) {
        Text("实时预览", style = SkType.label, color = p.accentInk)
        Spacer(Modifier.height(6.dp))
        Text("家的样子", style = SkType.display, color = p.textHi)
        Spacer(Modifier.height(4.dp))
        Text(
            "字体、图标、圆角、动效、背景会立刻应用到全应用；点「保存」才会记住。",
            style = SkType.sub,
            color = p.textMid,
        )
        Row(
            modifier = Modifier.padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkIconBadge(icon = ThemeGlyphs.ALL.first { it.key == "bulb" }.icon, tone = p.accentInk)
            SkIconBadge(icon = launcherImage("climate"), tone = p.info)
            SkIconBadge(icon = launcherImage("lock"), tone = p.ok)
            Spacer(Modifier.weight(1f))
            SkSwitch(checked = switchOn, onCheckedChange = { switchOn = it })
        }
        Row(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkChip(text = "客厅", selected = true, onClick = {})
            SkChip(text = "卧室", selected = false, onClick = {})
        }
    }
}

/** 字形单元：图标 + 名称（选图标时看的是图形，不是文字，所以不能用纯文字胶囊） */
@Composable
private fun GlyphCell(
    item: ThemeGlyphs.Item,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        modifier = Modifier
            .width(64.dp)
            .clip(Sk.shape(Sk.radiusInner))
            .skPressable(scaleTo = 0.94f, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(
                    if (selected) p.accent else p.accent.copy(alpha = 0.10f),
                    Sk.shape(Sk.radiusBadge),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = if (selected) p.onAccent else p.accentInk,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = item.label,
            style = SkType.sub,
            color = if (selected) p.textHi else p.textMid,
            maxLines = 1,
        )
    }
}

/** 单图标的当前字形：用户改过就用改后的，否则回落到应用/域默认字形 */
private fun studioGlyph(key: String, glyphName: String?): ImageVector {
    ThemeGlyphs.of(glyphName)?.let { return it }
    APP_ENTRIES.firstOrNull { it.appId == key }?.let { return it.glyph }
    return launcherImage(key)
}

/** 一行单图标入口：徽章显示当前字形，副标题说清是否被改过 */
@Composable
private fun StudioGlyphRow(
    key: String,
    label: String,
    draft: ThemeConfig,
    onClick: () -> Unit,
) {
    val current = draft.iconGlyphOverrides[key]
    SkRow(
        title = label,
        sub = if (current.isNullOrBlank()) "默认字形" else "已改为「${ThemeGlyphs.label(current)}」",
        icon = studioGlyph(key, current),
        trailing = {
            if (!current.isNullOrBlank()) {
                Text(
                    text = "自定义",
                    style = SkType.sub,
                    color = LocalPalette.current.accentInk,
                )
            }
        },
        onClick = onClick,
        showChevron = true,
    )
}
