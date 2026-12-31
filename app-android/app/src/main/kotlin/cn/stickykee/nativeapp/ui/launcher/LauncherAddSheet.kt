package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.ui.energy.GridEnergyAccount
import cn.stickykee.nativeapp.ui.energy.gridEnergyAccounts
import cn.stickykee.nativeapp.ui.energy.isStateGridSensor
import cn.stickykee.nativeapp.ui.energy.resolveGridEnergy
import cn.stickykee.nativeapp.ui.telecom.TelecomAccount
import cn.stickykee.nativeapp.ui.telecom.resolveTelecomAccount
import cn.stickykee.nativeapp.ui.telecom.telecomAccounts
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.card.defaultHeaterKeys
import cn.stickykee.nativeapp.ui.card.defaultRemoteKeys
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * 「添加到仪表盘」面板。
 *
 * 版面语言：顶部是带辉光的题目区（这次添加会落到哪，一眼可见），
 * 下面是分段 + 检索 + 按语义分组的挑选区；所有条目都是「可按下、有回弹、点了有确认」的实体。
 *
 * 关键设计决策：
 *  1) 小组件预览严格按真实格子比例等比缩放渲染（1 格 = 112dp 设计基准，整体缩到 88dp/格），
 *     宽卡不会被压扁、文字不会溢出，宽卡 3 格以上独占一行形成节奏；
 *  2) 设备按域成组，整组共用一张卡、行间发丝分割线，减少满屏边框噪音；
 *  3) 选中段用实心强调色滑块承载，切换时内容整体淡入上移。
 */
@Composable
internal fun AddSheet(
    entities: Map<String, DisplayEntity>,
    existingItems: List<LauncherItem>,
    target: String,
    initialTab: Int,
    themeId: String = "",
    title: String = "添加到仪表盘",
    /** 图标组内添加：只允许设备图标与功能入口，不展示小组件分页 */
    allowWidgets: Boolean = true,
    onAdd: (LauncherItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = DesignTokens

    var which by remember { mutableStateOf(initialTab.coerceIn(0, if (allowWidgets) 2 else 1)) }
    var q by remember { mutableStateOf("") }
    var activeDomain by remember { mutableStateOf("") }
    var pendingPreset by remember { mutableStateOf<PresetEntry?>(null) }
    var compactToggle by remember { mutableStateOf(true) }
    var addedKeys by remember { mutableStateOf(emptySet<String>()) }
    val existingKeys = remember(existingItems) { existingItems.map(::itemKey).toSet() }
    // 已绑定实体的预设卡（presetId, entityId）对：跨副本去重时忽略实例 uid，
    // 同一实体不允许再绑到同类型的另一张副本上。
    val existingBound = remember(existingItems) {
        existingItems
            .filter { it.kind == "preset" && it.entityId.isNotBlank() }
            .map { it.presetId to it.entityId }
            .toSet()
    }
    val now = remember { System.currentTimeMillis() }
    val query = q.trim().lowercase()
    // 搜索时跨分类直出，自动退出「分类 → 实体」二级页
    LaunchedEffect(query) { if (query.isNotBlank()) activeDomain = "" }

    fun gone(item: LauncherItem) =
        itemKey(item) in existingKeys || itemKey(item) in addedKeys

    fun commit(item: LauncherItem) {
        // 图标组只收 1×1 图标/应用，防御性拦截小组件
        if (!allowWidgets && item.kind != "icon" && item.kind != "app") return
        // 预设卡片支持同页多副本：不记入本会话去重集，可再次添加；图标 / 应用仍按原键去重。
        if (item.kind != "preset") addedKeys = addedKeys + itemKey(item)
        onAdd(item)
    }

    fun matchName(e: DisplayEntity) =
        query.isBlank() ||
            displayName(e).lowercase().contains(query) ||
            e.entityId.lowercase().contains(query)

    val allDevice = entities.values
        .filter { LAUNCHER_DOMAINS.contains(it.domain) }
        .filter { matchName(it) }
        .sortedBy { displayName(it) }
        .filterNot { gone(LauncherItem(kind = "icon", entityId = it.entityId)) }
    val deviceEntities = if (activeDomain.isEmpty()) allDevice else allDevice.filter { it.domain == activeDomain }

    // 预设卡片可放多个副本：不按类型隐藏，已在桌面的同类卡片仍可再次添加。
    val presetEntries = presetEntriesFor(themeId)
        .filter { query.isBlank() || it.label.lowercase().contains(query) }

    val appEntries = APP_ENTRIES
        .filter { query.isBlank() || it.label.lowercase().contains(query) }
        .filterNot { gone(LauncherItem(kind = "app", appId = it.appId)) }

    val pendingEntities: List<DisplayEntity> = pendingPreset?.let { pe ->
        entities.values
            .filter { pe.domains.isEmpty() || pe.domains.contains(it.domain) }
            .filter { matchName(it) }
            .sortedBy { displayName(it) }
            .filterNot {
                pe.presetId to it.entityId in existingBound
            }
    } ?: emptyList()

    // 国家电网：绑定列表按「设备 / 账户」聚合，选一次即自动绑定该账户全部传感器
    val pendingGridAccounts: List<GridEnergyAccount> = pendingPreset
        ?.takeIf { it.renderer == "grid_energy" }
        ?.let { pe ->
            gridEnergyAccounts(entities)
                .filter {
                    query.isBlank() ||
                        it.title.lowercase().contains(query) ||
                        it.accountSuffix.lowercase().contains(query) ||
                        it.key.lowercase().contains(query) ||
                        it.anchorEntityId.lowercase().contains(query)
                }
                .filterNot { pe.presetId to it.anchorEntityId in existingBound }
        }
        .orEmpty()

    // 话费流量：按手机号 / 运营商账户聚合，选一次自动绑定该组套餐传感器。
    val pendingTelecomAccounts: List<TelecomAccount> = pendingPreset
        ?.takeIf { it.renderer == "telecom_usage" }
        ?.let { pe ->
            telecomAccounts(entities)
                .filter {
                    query.isBlank() ||
                        it.title.lowercase().contains(query) ||
                        it.phone.lowercase().contains(query) ||
                        it.accountSuffix.lowercase().contains(query) ||
                        it.key.lowercase().contains(query) ||
                        it.anchorEntityId.lowercase().contains(query)
                }
                .filterNot { pe.presetId to it.anchorEntityId in existingBound }
        }
        .orEmpty()

    GlassSheet(
        title = title,
        onDismissRequest = onDismiss,
        scrollableContent = true,
        headerContent = { AddHeader(target = target, onClose = onDismiss) },
    ) {
        AddTabBar(
            which = which,
            onSelect = { index ->
                if (index != which) {
                    which = index
                    pendingPreset = null
                    activeDomain = ""
                }
            },
            allowWidgets = allowWidgets,
            modifier = Modifier.padding(top = t.space2),
        )

        AddSearch(
            value = q,
            onValueChange = { q = it },
            modifier = Modifier.padding(top = t.space2),
        )

        KeyedFadeIn(key = "${which}_${pendingPreset?.presetId}_$activeDomain") {
            when {
                pendingPreset != null -> BindingBody(
                    entry = pendingPreset!!,
                    entities = pendingEntities,
                    gridAccounts = pendingGridAccounts,
                    telecomAccounts = pendingTelecomAccounts,
                    compact = compactToggle,
                    onCompactChange = { compactToggle = it },
                    onBack = { pendingPreset = null },
                    onPick = ::commit,
                )

                which == 0 -> DeviceBody(
                    allEntities = allDevice,
                    shownEntities = deviceEntities,
                    activeDomain = activeDomain,
                    searching = query.isNotBlank(),
                    onOpenDomain = { activeDomain = it },
                    onBack = { activeDomain = "" },
                    onPick = ::commit,
                )

                which == 1 && allowWidgets -> WidgetBody(
                    presetEntries = presetEntries,
                    entities = entities,
                    now = now,
                    searching = query.isNotBlank(),
                    onPickPreset = { pe ->
                        if (pe.needEntity) {
                            compactToggle = true
                            pendingPreset = pe
                        } else commit(LauncherItem(
                            kind = "preset", presetId = pe.presetId, w = pe.w, h = pe.h,
                            remoteKeys = when (pe.renderer) {
                                "remote" -> defaultRemoteKeys()
                                "heater_remote" -> defaultHeaterKeys()
                                else -> emptyList()
                            },
                        ))
                    },
                )

                else -> AppBody(appEntries) { commit(LauncherItem(kind = "app", appId = it.appId)) }
            }
        }
        Spacer(Modifier.height(t.space5))
    }
}

// ---------------------------------------------------------------------------
// 题目区
// ---------------------------------------------------------------------------

@Composable
private fun AddHeader(target: String, onClose: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = t.space2)) {
        // 标题上方的强调短标记：面板的视觉签名，不抢内容
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .width(26.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    Brush.horizontalGradient(listOf(p.accent, p.accent.copy(alpha = 0.25f))),
                ),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    "添加到仪表盘",
                    style = t.fontLG.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(4.dp).clip(CircleShape).background(p.accent))
                    Text(
                        target,
                        style = t.fontXS.copy(color = p.textMid),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(p.bgGlass2)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = p.textMid, modifier = Modifier.size(15.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 分段切换
// ---------------------------------------------------------------------------

@Composable
private fun AddTabBar(
    which: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    allowWidgets: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val options: List<Pair<String, ImageVector>> = buildList {
        add("设备" to Icons.Outlined.Devices)
        if (allowWidgets) add("小组件" to Icons.Outlined.Widgets)
        add("功能" to Icons.Outlined.Apps)
    }
    val shape = RoundedCornerShape(t.radiusPill)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(shape)
            .background(p.bgGlass2)
            // 顶部 1dp 内阴影，让分段栏有"凹槽"实感
            .drawBehind {
                drawRect(
                    color = Color.Black.copy(alpha = 0.14f),
                    size = Size(size.width, 1.dp.toPx()),
                )
            }
            .border(1.dp, p.hairline, shape),
    ) {
        val segWidth = maxWidth / options.size
        val slide by animateDpAsState(
            targetValue = segWidth * which,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 700f),
            label = "tabSlide",
        )
        Box(
            modifier = Modifier
                .offset(x = slide)
                .width(segWidth)
                .fillMaxHeight()
                .padding(4.dp)
                .clip(shape)
                .background(p.accent),
        )
        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { index, (label, glyph) ->
                val selected = index == which
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(index) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        glyph,
                        contentDescription = null,
                        tint = if (selected) p.onAccent else p.textLow,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        label,
                        style = t.fontSM.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) p.onAccent else p.textMid,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 检索
// ---------------------------------------------------------------------------

@Composable
internal fun AddSearch(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val shape = RoundedCornerShape(t.radiusPill)
    val ring by animateFloatAsState(if (focused) 1f else 0f, tween(180), label = "searchRing")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(p.bgGlass1)
            .border(1.dp, lerp(p.hairline, p.accent, ring), shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                focusRequester.requestFocus()
            }
            .padding(horizontal = t.space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space1),
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = p.textLow, modifier = Modifier.size(16.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = t.fontMD.copy(color = p.textHi),
            singleLine = true,
            cursorBrush = SolidColor(p.accentInk),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text("搜索名称或 entity_id", style = t.fontMD.copy(color = p.textLow), maxLines = 1)
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(p.bgGlass2)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onValueChange("")
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "清空", tint = p.textMid, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/** 设备：分类两级导航 —— 首屏列分类，点入查看该分类实体；搜索时跨分类直出。 */
@Composable
private fun DeviceBody(
    allEntities: List<DisplayEntity>,
    shownEntities: List<DisplayEntity>,
    activeDomain: String,
    searching: Boolean,
    onOpenDomain: (String) -> Unit,
    onBack: () -> Unit,
    onPick: (LauncherItem) -> Unit,
) {
    val t = DesignTokens
    val p = LocalPalette.current
    if (allEntities.isEmpty()) {
        EmptyGraphic(Icons.Outlined.Devices, "这里还没有可添加的设备", "换个分类，或直接搜索设备名称")
        return
    }
    val grouped = allEntities.groupBy { it.domain }
    // 首屏只进分类；搜索时跨分类直出匹配结果
    val showCategory = activeDomain.isEmpty() && !searching

    if (showCategory) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space2), modifier = Modifier.padding(top = t.space3)) {
            LAUNCHER_DOMAINS.forEach { d ->
                val items = grouped[d].orEmpty()
                if (items.isEmpty()) return@forEach
                CategoryRow(
                    label = domainLabel(d),
                    count = items.size,
                    icon = launcherImage(d),
                    onClick = { onOpenDomain(d) },
                )
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(t.space3), modifier = Modifier.padding(top = t.space3)) {
        // 二级页返回分类（搜索直出时不显示返回条）
        if (!searching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.accentPale)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onBack)
                    .padding(horizontal = t.space2, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Outlined.ChevronLeft, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(16.dp))
                Text(
                    "返回分类",
                    style = t.fontSM.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
            }
        }

        if (!searching) {
            GroupHeader(domainLabel(activeDomain), shownEntities.size, launcherImage(activeDomain))
        } else {
            GroupHeader("搜索结果", shownEntities.size, Icons.Outlined.Search)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .sheen().cornerGlow(p.accent)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            shownEntities.forEachIndexed { i, e ->
                if (i > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 56.dp, end = t.space2)
                            .height(1.dp)
                            .background(p.divider),
                    )
                }
                val item = LauncherItem(kind = "icon", entityId = e.entityId)
                EntityRow(
                    item = item,
                    title = displayName(e),
                    subtitle = e.entityId,
                    state = stateText(e),
                    entity = e,
                ) { onPick(item) }
            }
        }
    }
}

/** 分类入口行：图标块 + 名称 + 数量 + 右侧箭头。 */
@Composable
private fun CategoryRow(
    label: String,
    count: Int,
    icon: ImageVector?,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.radiusCard))
            .background(if (pressed) p.accent.copy(alpha = 0.12f) else p.bgGlass1)
            .sheen().cornerGlow(p.accent)
            .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = t.space2, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(p.accent.copy(alpha = 0.14f))
                .border(1.dp, p.accent.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(19.dp))
        }
        Text(label, style = t.fontMD.copy(color = p.textHi, fontWeight = FontWeight.SemiBold), maxLines = 1, modifier = Modifier.weight(1f))
        Text(
            "$count",
            style = t.fontXS.copy(color = p.accentInk, fontWeight = FontWeight.Medium),
            modifier = Modifier
                .clip(RoundedCornerShape(t.radiusPill))
                .background(p.accent.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = p.textMid, modifier = Modifier.size(18.dp))
    }
}

// ---------------------------------------------------------------------------
// 小组件
// ---------------------------------------------------------------------------

@Composable
private fun WidgetBody(
    presetEntries: List<PresetEntry>,
    entities: Map<String, DisplayEntity>,
    now: Long,
    searching: Boolean,
    onPickPreset: (PresetEntry) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    if (presetEntries.isEmpty()) {
        EmptyGraphic(Icons.Outlined.Widgets, "没有可添加的小组件", "它们都已经在桌面上了，或换个关键词找找")
        return
    }

    var activeGroup by remember { mutableStateOf("") }
    val grouped = presetEntries.groupBy { it.group }
    val activeGroupValid = grouped.containsKey(activeGroup)
    val showCategory = !activeGroupValid && !searching

    if (showCategory) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space2), modifier = Modifier.padding(top = t.space3)) {
            grouped.forEach { (group, entries) ->
                CategoryRow(
                    label = group,
                    count = entries.size,
                    icon = presetGlyph(entries.first().presetId) ?: Icons.Outlined.Widgets,
                    onClick = { activeGroup = group },
                )
            }
        }
        return
    }

    val shown = if (searching) presetEntries else grouped[activeGroup].orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(t.space3), modifier = Modifier.padding(top = t.space3)) {
        if (!searching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.accentPale)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = { activeGroup = "" })
                    .padding(horizontal = t.space2, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Outlined.ChevronLeft, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(16.dp))
                Text(
                    "返回分类",
                    style = t.fontSM.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
            }
        }

        GroupHeader(
            title = if (searching) "搜索结果" else activeGroup,
            count = shown.size,
            icon = presetGlyph(shown.firstOrNull()?.presetId ?: ""),
        )
        WidgetGrid(shown, entities, now, onPickPreset)
    }
}

@Composable
private fun WidgetGrid(
    entries: List<PresetEntry>,
    entities: Map<String, DisplayEntity>,
    now: Long,
    onPickPreset: (PresetEntry) -> Unit,
) {
    val t = DesignTokens
    Column(verticalArrangement = Arrangement.spacedBy(t.space3)) {
        var i = 0
        while (i < entries.size) {
            val pe = entries[i]
            if (pe.w >= 3) {
                WidgetTile(
                    item = LauncherItem(kind = "preset", presetId = pe.presetId, w = pe.w, h = pe.h),
                    label = pe.label,
                    entities = entities,
                    now = now,
                    modifier = Modifier.fillMaxWidth(),
                ) { onPickPreset(pe) }
                i += 1
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                    val pair = entries.drop(i).take(2).filter { it.w < 3 }
                    pair.forEach { p ->
                        WidgetTile(
                            item = LauncherItem(kind = "preset", presetId = p.presetId, w = p.w, h = p.h),
                            label = p.label,
                            entities = entities,
                            now = now,
                            modifier = Modifier.weight(1f),
                        ) { onPickPreset(p) }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                i += 2
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 功能
// ---------------------------------------------------------------------------

private val APP_HINTS = mapOf(
    "add_tx" to "快速记账",
    "scan_stock" to "扫码入库",
    "stocktake" to "清点库存",
    "add_shopping" to "添加待购",
    "schedule" to "日程安排",
    "map" to "定位与轨迹",
    "floorplan" to "房间与设备",
    "devices" to "设备与场景",
    "messages" to "通知与提醒",
    "life" to "记账与库存",
    "data_mining" to "数据分析",
    "creator_center" to "创作中心",
    "mi_band" to "手环管理与表盘",
    "settings" to "主题与偏好",
)

@Composable
private fun AppBody(appEntries: List<AppEntry>, onPick: (AppEntry) -> Unit) {
    val t = DesignTokens
    if (appEntries.isEmpty()) {
        EmptyGraphic(Icons.Outlined.Apps, "功能都已放上桌面", "去仪表盘整理一下它们的位置吧")
        return
    }
    val quick = appEntries.filter { it.quick }
    val apps = appEntries.filterNot { it.quick }
    Column(verticalArrangement = Arrangement.spacedBy(t.space2), modifier = Modifier.padding(top = t.space3)) {
        if (quick.isNotEmpty()) {
            GroupHeader("快捷功能", quick.size, null)
            AppGrid(quick, "q_", onPick)
        }
        if (apps.isNotEmpty()) {
            if (quick.isNotEmpty()) Spacer(Modifier.height(2.dp))
            GroupHeader("应用", apps.size, null)
            AppGrid(apps, "a_", onPick)
        }
    }
}

@Composable
private fun AppGrid(entries: List<AppEntry>, keyPrefix: String, onPick: (AppEntry) -> Unit) {
    val t = DesignTokens
    Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
        var index = 0
        entries.chunked(2).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                rowItems.forEach { app ->
                    androidx.compose.runtime.key(keyPrefix + app.appId) {
                        StaggerIn(index++, Modifier.weight(1f)) {
                            AppTile(app = app, hint = APP_HINTS[app.appId].orEmpty()) { onPick(app) }
                        }
                    }
                }
                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 二级：选择绑定实体
// ---------------------------------------------------------------------------

@Composable
private fun BindingBody(
    entry: PresetEntry,
    entities: List<DisplayEntity>,
    gridAccounts: List<GridEnergyAccount> = emptyList(),
    telecomAccounts: List<TelecomAccount> = emptyList(),
    compact: Boolean,
    onCompactChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onPick: (LauncherItem) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val isGrid = entry.renderer == "grid_energy"
    val isTelecom = entry.renderer == "telecom_usage"
    val compactToggle = entry.renderer == "toggle"
    val w = if (compactToggle && compact) 1 else entry.w
    val h = if (compactToggle && compact) 1 else if (entry.renderer == "toggle") 2 else entry.h
    var q by remember { mutableStateOf("") }
    val query = q.trim().lowercase()
    val shown = entities.filter {
        it.entityId.isNotBlank() && (query.isBlank() ||
            displayName(it).lowercase().contains(query) ||
            it.entityId.lowercase().contains(query))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = t.space2)
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.accentPale)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onBack)
            .padding(horizontal = t.space2, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Outlined.ChevronLeft, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(16.dp))
        Text(
            when {
                isGrid -> "选中国家电网设备"
                isTelecom -> "选择话费设备"
                else -> "选一台设备绑定到「${entry.label}」"
            },
            style = t.fontSM.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (isGrid) {
        Text(
            "选一次设备即可自动绑定该账户下全部传感器（电费 / 电量 / 分时 / 余额）",
            style = t.fontXS.copy(color = p.textMid),
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
    } else if (isTelecom) {
        Text(
            "选择手机号账户后自动聚合话费、流量、语音、短信等套餐传感器",
            style = t.fontXS.copy(color = p.textMid),
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
    }

    // 开关/灯光类提供 1×1 图标按钮与 1×2 竖卡两种形态
    if (entry.renderer == "toggle") {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = t.space2),
            horizontalArrangement = Arrangement.spacedBy(t.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SizeChip("1×1 图标", !compact) { onCompactChange(true) }
            SizeChip("1×2 卡片", compact) { onCompactChange(false) }
        }
    }

    AddSearch(value = q, onValueChange = { q = it }, modifier = Modifier.padding(top = t.space2))

    if (isGrid) {
        if (gridAccounts.isEmpty()) {
            EmptyGraphic(Icons.Outlined.Bolt, "没有找到国家电网设备", "请先在 Home Assistant 配置 sgcc_power 集成")
            return
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space2)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .sheen().cornerGlow(LocalPalette.current.accent)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            gridAccounts.forEachIndexed { i, acc ->
                if (i > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 56.dp, end = t.space2)
                            .height(1.dp)
                            .background(p.divider),
                    )
                }
                val item = LauncherItem(
                    kind = "preset",
                    presetId = entry.presetId,
                    entityId = acc.anchorEntityId,
                    w = entry.w,
                    h = entry.h,
                )
                EntityRow(
                    item = item,
                    title = acc.title,
                    subtitle = "尾号 ${acc.accountSuffix} · 自动绑定 ${acc.sensorCount} 项传感器",
                    state = acc.balanceDisplay,
                    entity = entities.firstOrNull { it.entityId == acc.anchorEntityId },
                ) { onPick(item) }
            }
        }
        Spacer(Modifier.height(t.space4))
        return
    }

    if (isTelecom) {
        if (telecomAccounts.isEmpty()) {
            EmptyGraphic(Icons.Outlined.PhoneIphone, "没有找到话费设备", "请先在 Home Assistant 配置运营商话费流量集成")
            return
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space2)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .sheen().cornerGlow(LocalPalette.current.accent)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            telecomAccounts.forEachIndexed { i, acc ->
                if (i > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 56.dp, end = t.space2)
                            .height(1.dp)
                            .background(p.divider),
                    )
                }
                val item = LauncherItem(
                    kind = "preset",
                    presetId = entry.presetId,
                    entityId = acc.anchorEntityId,
                    w = entry.w,
                    h = entry.h,
                )
                EntityRow(
                    item = item,
                    title = acc.title,
                    subtitle = "尾号 ${acc.accountSuffix} · 自动绑定 ${acc.sensorCount} 项套餐数据",
                    state = acc.summaryDisplay,
                    entity = entities.firstOrNull { it.entityId == acc.anchorEntityId },
                ) { onPick(item) }
            }
        }
        Spacer(Modifier.height(t.space4))
        return
    }

    if (shown.isEmpty()) {
        EmptyGraphic(Icons.Outlined.Devices, "没有匹配的设备", "换个名称或 entity_id 试试")
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = t.space2)
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .sheen().cornerGlow(LocalPalette.current.accent)
            .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
    ) {
        shown.forEachIndexed { i, e ->
            if (i > 0) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 56.dp, end = t.space2)
                        .height(1.dp)
                        .background(p.divider),
                )
            }
            val item = LauncherItem(kind = "preset", presetId = entry.presetId, entityId = e.entityId, w = w, h = h)
            EntityRow(
                item = item,
                title = displayName(e),
                subtitle = e.entityId,
                state = stateText(e),
                entity = e,
            ) { onPick(item) }
        }
    }
}

@Composable
private fun SizeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(t.radiusPill))
            .background(if (selected) p.accent.copy(alpha = 0.16f) else p.bgGlass1)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = t.fontXS.copy(color = if (selected) p.accentInk else p.textMid, fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
    }
}

/**
 * 预设卡已上桌面后的「更换绑定设备」弹层：
 * 按该预设卡的可选域列出实体，当前绑定置顶并标注，点一行即回写该卡片的 entityId。
 */
@Composable
internal fun RebindSheet(
    label: String,
    domains: List<String>,
    sampleItem: LauncherItem,
    currentEntityId: String,
    entities: Map<String, DisplayEntity>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var q by remember { mutableStateOf("") }
    val query = q.trim().lowercase()
    val isGrid = sampleItem.kind == "preset" && sampleItem.presetId == "grid_energy"
    val isTelecom = sampleItem.kind == "preset" && sampleItem.presetId == "telecom_usage"
    val currentGridKey = if (isGrid) resolveGridEnergy(currentEntityId, entities)?.key else null
    val currentTelecomKey = if (isTelecom) resolveTelecomAccount(currentEntityId, entities)?.key else null

    val gridAccounts = if (isGrid) {
        gridEnergyAccounts(entities)
            .filter {
                query.isBlank() ||
                    it.title.lowercase().contains(query) ||
                    it.accountSuffix.lowercase().contains(query) ||
                    it.key.lowercase().contains(query) ||
                    it.anchorEntityId.lowercase().contains(query)
            }
            .sortedWith(compareByDescending<GridEnergyAccount> { it.key == currentGridKey }.thenBy { it.title })
    } else {
        emptyList()
    }

    val telecomAccounts = if (isTelecom) {
        telecomAccounts(entities)
            .filter {
                query.isBlank() ||
                    it.title.lowercase().contains(query) ||
                    it.phone.lowercase().contains(query) ||
                    it.accountSuffix.lowercase().contains(query) ||
                    it.key.lowercase().contains(query) ||
                    it.anchorEntityId.lowercase().contains(query)
            }
            .sortedWith(compareByDescending<TelecomAccount> { it.key == currentTelecomKey }.thenBy { it.title })
    } else {
        emptyList()
    }

    val candidates = entities.values
        .filter { it.entityId.isNotBlank() }
        .filter { domains.isEmpty() || domains.contains(it.domain) }
        .filter {
            query.isBlank() ||
                displayName(it).lowercase().contains(query) ||
                it.entityId.lowercase().contains(query)
        }
        .sortedWith(compareByDescending<DisplayEntity> { it.entityId == currentEntityId }.thenBy { displayName(it) })

    val currentLabel = when {
        isGrid -> resolveGridEnergy(currentEntityId, entities)
            ?.let { "${it.title} · 尾号 ${it.accountSuffix}" }
            ?: currentEntityId.ifBlank { "未绑定" }
        isTelecom -> resolveTelecomAccount(currentEntityId, entities)
            ?.let { "${it.title} · 尾号 ${it.accountSuffix}" }
            ?: currentEntityId.ifBlank { "未绑定" }
        else -> entities[currentEntityId]?.let(::displayName) ?: currentEntityId.ifBlank { "未绑定" }
    }

    GlassSheet(title = "更换绑定设备", onDismissRequest = onDismiss, scrollableContent = true) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.accentPale)
                .padding(horizontal = t.space2, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "「$label」当前绑定：$currentLabel",
                style = t.fontSM.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        AddSearch(value = q, onValueChange = { q = it }, modifier = Modifier.padding(top = t.space2))

        if (isGrid) {
            if (gridAccounts.isEmpty()) {
                EmptyGraphic(Icons.Outlined.Bolt, "没有找到国家电网设备", "请先在 Home Assistant 配置 sgcc_power 集成")
                return@GlassSheet
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = t.space2)
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.bgGlass1)
                    .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
            ) {
                gridAccounts.forEachIndexed { i, acc ->
                    if (i > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 56.dp, end = t.space2)
                                .height(1.dp)
                                .background(p.divider),
                        )
                    }
                    val isCurrent = acc.key == currentGridKey
                    val anchor = entities[acc.anchorEntityId] ?: entities.values.firstOrNull { it.entityId == currentEntityId && isStateGridSensor(it) }
                    val rowItem = sampleItem.copy(entityId = acc.anchorEntityId, w = if (sampleItem.w <= 0) 4 else sampleItem.w, h = if (sampleItem.h <= 0) 3 else sampleItem.h)
                    EntityRow(
                        item = rowItem,
                        title = acc.title,
                        subtitle = (if (isCurrent) "当前绑定 · " else "") + "尾号 ${acc.accountSuffix} · 自动绑定 ${acc.sensorCount} 项传感器",
                        state = acc.balanceDisplay,
                        entity = anchor,
                    ) { onPick(acc.anchorEntityId) }
                }
            }
            Spacer(Modifier.height(t.space4))
            return@GlassSheet
        }

        if (isTelecom) {
            if (telecomAccounts.isEmpty()) {
                EmptyGraphic(Icons.Outlined.PhoneIphone, "没有找到话费设备", "请先在 Home Assistant 配置运营商话费流量集成")
                return@GlassSheet
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = t.space2)
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.bgGlass1)
                    .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
            ) {
                telecomAccounts.forEachIndexed { i, acc ->
                    if (i > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 56.dp, end = t.space2)
                                .height(1.dp)
                                .background(p.divider),
                        )
                    }
                    val isCurrent = acc.key == currentTelecomKey
                    val anchor = entities[acc.anchorEntityId]
                    val rowItem = sampleItem.copy(
                        entityId = acc.anchorEntityId,
                        w = if (sampleItem.w <= 0) 4 else sampleItem.w,
                        h = if (sampleItem.h <= 0) 3 else sampleItem.h,
                    )
                    EntityRow(
                        item = rowItem,
                        title = acc.title,
                        subtitle = (if (isCurrent) "当前绑定 · " else "") +
                            "尾号 ${acc.accountSuffix} · 自动绑定 ${acc.sensorCount} 项套餐数据",
                        state = acc.summaryDisplay,
                        entity = anchor,
                    ) { onPick(acc.anchorEntityId) }
                }
            }
            Spacer(Modifier.height(t.space4))
            return@GlassSheet
        }

        if (candidates.isEmpty()) {
            EmptyGraphic(Icons.Outlined.Devices, "没有匹配的设备", "这个卡片类型下还没有可用实体")
            return@GlassSheet
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space2)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            candidates.forEachIndexed { i, e ->
                if (i > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 56.dp, end = t.space2)
                            .height(1.dp)
                            .background(p.divider),
                    )
                }
                EntityRow(
                    item = sampleItem.copy(entityId = e.entityId),
                    title = displayName(e),
                    subtitle = if (e.entityId == currentEntityId) "当前绑定 · ${e.entityId}" else e.entityId,
                    state = stateText(e),
                    entity = e,
                ) { onPick(e.entityId) }
            }
        }
        Spacer(Modifier.height(t.space4))
    }
}

// ---------------------------------------------------------------------------
// 原子组件
// ---------------------------------------------------------------------------

/** 组头：图标/竖条 + 名称 + 数量，右侧渐隐细线。 */
@Composable
private fun GroupHeader(title: String, count: Int, icon: ImageVector?) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space1),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(14.dp))
        } else {
            Box(Modifier.width(3.dp).height(13.dp).clip(RoundedCornerShape(2.dp)).background(p.accent))
        }
        Text(
            title,
            style = t.fontMD.copy(color = p.textHi, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
        Text(
            "$count",
            style = t.fontXS.copy(color = p.accentInk, fontWeight = FontWeight.Medium),
            modifier = Modifier
                .clip(RoundedCornerShape(t.radiusPill))
                .background(p.accent.copy(alpha = 0.14f))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(listOf(p.divider, Color.Transparent)),
                ),
        )
    }
}

/** 设备行：图标块 + 名称/entity_id + 状态点。行本身不带边框，由外层成组卡片承载。 */
@Composable
private fun EntityRow(
    item: LauncherItem,
    title: String,
    subtitle: String,
    state: String,
    entity: DisplayEntity?,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bg by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "rowPress")
    val tint = iconTint(item, entity, p)
    val glyph = iconGlyph(item, entity)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.pressOverlay.copy(alpha = bg))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = t.space2, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    Brush.linearGradient(listOf(tint.copy(alpha = 0.26f), tint.copy(alpha = 0.07f))),
                )
                .border(1.dp, tint.copy(alpha = 0.16f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (glyph != null) Icon(glyph, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = t.fontMD.copy(color = p.textHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = t.fontXS.copy(color = p.textLow), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        run {
            val on = entity != null && isOn(entity)
            val offline = state.contains("离线") || state.contains("不可用") || state.contains("unknown")
            val pillBg = when {
                offline -> p.err.copy(alpha = 0.15f)
                on -> p.ok.copy(alpha = 0.15f)
                else -> p.textLow.copy(alpha = 0.13f)
            }
            val pillFg = when {
                offline -> p.err
                on -> p.ok
                else -> p.textMid
            }
            Text(
                state,
                style = t.fontXS.copy(color = pillFg, fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(t.radiusPill))
                    .background(pillBg)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}

/** 小组件卡：等比缩放的真实预览 + 名称/尺寸 + 「＋」。 */
@Composable
private fun WidgetTile(
    item: LauncherItem,
    label: String,
    entities: Map<String, DisplayEntity>,
    now: Long,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interaction = remember { MutableInteractionSource() }
    val scale = rememberPressScale(interaction, 0.965f)
    val shape = RoundedCornerShape(t.radiusCard)
    val innerShape = RoundedCornerShape(t.radiusCard * 0.7f)
    val cell = 112.dp      // 预览格基准高度
    val previewUnit = 88.dp // 预览区每格视觉高度

    Column(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(p.bgGlass1)
            .sheen().cornerGlow(LocalPalette.current.accent)
            .border(1.dp, p.hairline, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(t.space1),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(previewUnit * item.h.coerceIn(1, 2))
                .clip(innerShape)
                // 预览舞台：比卡片更深的底 + 内描边，让真实卡片"浮"起来
                .background(
                    Brush.verticalGradient(
                        listOf(p.washBottom.copy(alpha = 0.9f), p.bgGlass2.copy(alpha = 0.85f)),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.05f), innerShape),
            contentAlignment = Alignment.Center,
        ) {
            // requiredSize：忽略父约束按真实设计尺寸排版，再由 graphicsLayer 等比缩小，
            // 用 size() 会被父约束压小，卡片内容就会挤成一团
            val designW = cell * item.w
            val designH = cell * item.h.coerceIn(1, 2)
            val s = min(min(maxWidth / designW, maxHeight / designH), 1f)
            Box(
                modifier = Modifier
                    .requiredSize(designW, designH)
                    .graphicsLayer {
                        scaleX = s
                        scaleY = s
                    },
            ) {
                if (item.kind == "preset") {
                    PresetWidgetView(item.presetId, now, entities, null, Modifier.fillMaxSize())
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 1.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            Text(
                label,
                style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${item.w}×${item.h}",
                style = t.fontXS.copy(color = p.textLow, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
            // 动作按钮放在名称行，卡片预览区域保持干净不被遮挡
            Box(
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(p.accent.copy(alpha = 0.16f))
                    .border(1.dp, p.accent.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "添加 $label", tint = p.accentInk, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** 功能磁贴：紧凑横排（图标 + 名称/用途），两列铺满，显著降低占用高度。 */
@Composable
private fun AppTile(app: AppEntry, hint: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interaction = remember { MutableInteractionSource() }
    val scale = rememberPressScale(interaction, 0.965f)
    val shape = RoundedCornerShape(t.radiusCard)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(p.bgGlass1)
            .sheen().cornerGlow(LocalPalette.current.accent)
            .border(1.dp, p.hairline, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    Brush.linearGradient(listOf(p.accent.copy(alpha = 0.30f), p.accent.copy(alpha = 0.10f))),
                )
                .border(1.dp, p.accent.copy(alpha = 0.18f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(app.glyph, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(19.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                app.label,
                style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hint.isNotBlank()) {
                Text(
                    hint,
                    style = t.fontXS.copy(color = p.textLow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 空态：图标圆底 + 标题 + 引导。 */
@Composable
private fun EmptyGraphic(icon: ImageVector, title: String, hint: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = t.space5),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(t.space1),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(listOf(p.accentSoft, Color.Transparent)),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = p.textLow, modifier = Modifier.size(26.dp))
        }
        Text(title, style = t.fontMD.copy(color = p.textHi, fontWeight = FontWeight.SemiBold), maxLines = 1)
        Text(hint, style = t.fontXS.copy(color = p.textLow), maxLines = 2)
    }
}

// ---------------------------------------------------------------------------
// 动效
// ---------------------------------------------------------------------------

/** 顶部微高光：给平涂的卡片加一层玻璃反光，拉开材质层次。 */
private fun Modifier.sheen(alpha: Float = 0.05f): Modifier = this.drawBehind {
    drawRect(
        brush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = alpha),
            1f to Color.Transparent,
            startY = 0f,
            endY = size.height * 0.6f,
        ),
    )
}

/** 右上角柔光：像有一束光打在卡片右上，卡片不再是纯平涂。 */
private fun Modifier.cornerGlow(color: Color, strength: Float = 0.18f): Modifier = this.drawBehind {
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = strength), Color.Transparent),
            center = Offset(size.width * 0.96f, -size.height * 0.05f),
            radius = size.maxDimension * 0.8f,
        ),
    )
}

/** 按压缩放：弹簧回弹，替代 ripple。 */
@Composable
private fun rememberPressScale(source: MutableInteractionSource, target: Float = 0.975f): Float {
    val pressed by source.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (pressed) target else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 900f),
        label = "pressScale",
    ).value
}

/** 内容块切换：淡入 + 轻微上移。 */
@Composable
private fun KeyedFadeIn(key: Any, content: @Composable () -> Unit) {
    var shown by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        delay(20)
        shown = true
    }
    val a by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "keyedFade",
    )
    Box(
        modifier = Modifier.graphicsLayer {
            alpha = a
            translationY = (1f - a) * 16.dp.toPx()
        },
    ) {
        content()
    }
}

/** 列表项交错入场。 */
@Composable
private fun StaggerIn(index: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay((index.coerceAtMost(8) * 24).toLong())
        shown = true
    }
    val a by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "staggerIn",
    )
    Box(
        modifier = modifier.graphicsLayer {
            alpha = a
            translationY = (1f - a) * 12.dp.toPx()
        },
    ) {
        content()
    }
}
