package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.isFoldableItem
import cn.stickykee.nativeapp.common.model.itemKey
import androidx.compose.ui.unit.Dp
import cn.stickykee.nativeapp.ui.card.CardCanvas
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Palette
import cn.stickykee.nativeapp.ui.theme.ThemeGlyphs
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime

/**
 * 槽位：元素在「所属容器」坐标系中的渲染位置（px）。网格、dock、根层拖拽层使用
 * 同一个结构、同一个组件 —— 小米桌面的逻辑就是 dock 即最后一行图标，与网格图标是同一个东西。
 * 命中判定由 SlotRegistry 把根坐标换算回元素自己的坐标系。
 */
data class SlotEntry(
    val key: String,
    val item: LauncherItem,
    val x: Float,        // 所属容器左上角为原点的 px
    val y: Float,
    val w: Float,        // 格尺寸（px，命中区）
    val h: Float,
    val blockW: Float,   // 视觉块（px）：图标 = tile，widget = 整格（原始尺寸，未缩放）
    val blockH: Float,
    val editK: Float = 1f, // 编辑态整体等比缩放系数：内部按原始尺寸布局，再 GPU 缩放到压缩框内
    val index: Int,
    val slot: Int = -1,  // 网格槽位（dock 单元为 -1）
    val zone: SlotZone = SlotZone.GRID,
    val ghost: Boolean = false,   // 本体已被抬到根层拖拽层，这里只画落点轮廓
    val hidden: Boolean = false,  // 本体由根层整组接管：槽位不画任何东西，原位置不留残留
)

/**
 * 图标格（唯一渲染单元，网格 / dock / 根层拖拽悬浮层共用）。
 * 本身不做手势：手势集中在根层手势层，保证拖拽完全跟手、跨区不被打断。
 */
@Composable
fun LauncherIcon(
    entry: SlotEntry,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    editing: Boolean,
    wobbleDeg: Float,
    translate: Offset,
    lift: Boolean = false,
    liftScale: Float = 1.06f,
    selected: Boolean = false,
    onRemoteKey: (cn.stickykee.nativeapp.common.model.RemoteKey) -> Unit = {},
    onRegisterRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit = { _, _, _ -> },
) {
    val p = LocalPalette.current
    val m = LauncherMetrics
    val d = LocalDensity.current
    val key = entry.key
    val entity = entities[itemEntityId(entry.item)]

    Box(
        modifier = Modifier
            .size(with(d) { entry.w.toDp() }, with(d) { entry.h.toDp() })
            .graphicsLayer {
                scaleX = if (lift) liftScale else 1f
                scaleY = if (lift) liftScale else 1f
                rotationZ = wobbleDeg
                translationX = translate.x
                translationY = translate.y
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            }
            .zIndex(if (lift) 6f else 0f),
        // 排布基准按容器区分：dock / 拖拽层顶基线一致，网格保持上下均分
        contentAlignment = contentAlignmentFor(entry.zone, lift),
    ) {
        // 整组收拢后本体由根层整组接管（同一个 IconVisual、同一尺寸），槽位不画任何东西 ——
        // 之前这里画落点轮廓，屏幕上就是「原位置残留白色占位框 + 根层小图标」两份元素
        if (entry.hidden) return@Box

        if (entry.ghost) {
            Box(
                modifier = Modifier
                    .size(with(d) { entry.blockW.toDp() }, with(d) { entry.blockH.toDp() })
                    .clip(RoundedCornerShape(m.radius))
                    .border(1.5.dp, p.accent.copy(alpha = 0.5f), RoundedCornerShape(m.radius)),
            )
            return@Box
        }

        // 横屏紧凑卡片：设计尺寸大于槽位，必须把设计尺寸的块在槽位内居中，
// GPU 缩放绕中心进行后才会正好落在格子高度内，而不是整体向下溢到下一行。
        val fitScaled = entry.editK < 0.999f && entry.h > 0f && entry.blockH > entry.h + 0.5f
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 图标块与选择圆同一个坐标系：圆的 TopEnd 必须落在「块」的右上角，
            // 而不是槽位（格宽）的右上角 —— 格宽通常比块宽几十 px（平板横屏能到 100px+），
            // 之前挂在外层会让圆飘到图标右上方半个格子的位置，与 badgeCenter 的命中圆心错开。
            Box(
                modifier = if (fitScaled) {
                    Modifier.size(with(d) { entry.w.toDp() }, with(d) { entry.h.toDp() })
                } else Modifier,
                contentAlignment = if (fitScaled) Alignment.Center else Alignment.TopStart,
            ) {
                IconVisual(entry.item, entity, entities, entry.blockW, entry.blockH, now, canvas, cardOf, selected = selected, renderScale = entry.editK, entryKey = entry.key, onRemoteKey = onRemoteKey, registerRect = onRegisterRect)

                if (editing && !lift) {
                    // 选择触发按钮：空心圆（未选中只有描边），圆心与 badgeCenter 同源。
                    // 选中后填实 + 勾，与未选中一眼可分。
                    // 卡片在编辑态按 editK 做 GPU 等比缩放（布局尺寸不变），圆必须跟着视觉块收回去，
                    // 否则会飘在「未缩放槽位」的右上角，屏幕上就是一个悬空孤立的空心圆。
                    val k = if (entry.editK > 0f) entry.editK else 1f
                    val dxBadge = if (fitScaled) -(entry.w - entry.blockW * k) / 2f
                    else -(entry.blockW * (1f - k) / 2f)
                    val dyBadge = if (fitScaled) (entry.h - entry.blockH * k) / 2f
                    else entry.blockH * (1f - k) / 2f
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset { IntOffset(dxBadge.roundToInt(), dyBadge.roundToInt()) }
                            .size(m.badgeSize)
                            .clip(CircleShape)
                            .background(if (selected) p.accent else Color.Transparent, CircleShape)
                            .border(1.5.dp, p.accent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Text("✓", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = DesignTokens.fontFamily), color = p.onAccent)
                        }
                    }
                }
            }

            if (entry.item.kind != "preset") {
                val name = iconLabel(entry.item, entity, key)
                if (name.isNotBlank()) {
                    Column(modifier = Modifier.padding(top = m.labelGap)) {
                        Text(
                            // 主题隐藏名称时仍占同一行高度：网格居分后块顶边落在同一水平基线
                            text = if (m.iconShowLabel) name else "",
                            style = TextStyle(fontSize = m.labelSize.sp, fontWeight = FontWeight.Medium, fontFamily = DesignTokens.fontFamily),
                            color = p.textHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        // 功能类没有实体状态，仍然保留同一行高度（空文本占位），这样两类图标的
                        // 内容高度相同 —— 网格居分时块顶边才落在同一条水平基线上。
                        Text(
                            text = iconStateLine(entry.item, entity),
                            style = TextStyle(fontSize = m.stateSize.sp, fontFamily = DesignTokens.fontFamily),
                            color = if (entity != null && isOn(entity)) p.ok else p.textLow,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 聚合后的整组（编辑态）：每个选中元素画成缩小块，从收拢前的位置平滑收拢到组中心（ease-out），
 * 收拢跑完后完全跟手；落点无效时整组用同一条曲线回到收拢前的原位。
 * 画在根层最上层，所以整组可以跨过 dock / 页预览条，不与任何槽位手势打架。
 */
@Composable
internal fun GroupStack(
    group: GroupState,
    reg: SlotRegistry,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    mergeSpec: AnimationSpec<Float>,
) {
    val m = LauncherMetrics
    val d = LocalDensity.current
    val tilePx = with(d) { m.tile.toPx() }
    // 原始尺寸（不缩小）：整组就是被选中的那些元素本身，步进 66% 让它们重叠成一个整体。
    // 槽位侧（hiddenFor）已经什么都不画，所以屏幕上每个元素只有一份。
    val maxBlock = group.selected.mapNotNull { reg.entryForKey(it) }
        .maxOfOrNull { if (it.blockW > it.blockH) it.blockW else it.blockH } ?: tilePx
    val step = maxBlock * m.stackStep
    // 收拢 / 回弹过动画；跟手阶段直接落值（与单图标拖拽同一规则）
    val following = group.mergeDone && !group.returning
    Box(modifier = Modifier.fillMaxSize().zIndex(10f), contentAlignment = Alignment.TopStart) {
        group.selected.forEachIndexed { i, k ->
            val item = group.items[k] ?: return@forEachIndexed
            val entry = reg.entryForKey(k)
            val blockW = entry?.blockW ?: tilePx
            val blockH = entry?.blockH ?: tilePx
            val from = group.originRoot[k] ?: Offset.Zero
            // 回弹阶段目标 = 收拢前的原位；跟手阶段目标 = 组中心 + 堆叠偏移
            val to = if (group.returning) from - reg.rootOrigin
            else group.center + group.stackOrigin(i, step) - Offset(blockW / 2f, blockH / 2f) - reg.rootOrigin
            key(k) {
                val origin = from - reg.rootOrigin
                val ax = remember(k) { Animatable(origin.x) }
                val ay = remember(k) { Animatable(origin.y) }
                // 松手瞬间这块的实际位置：回弹动画必须从这里起步，否则会从收拢点跳一下
                val releasePos = group.center + group.stackOrigin(i, step) -
                    Offset(blockW / 2f, blockH / 2f) - reg.rootOrigin
                // key 里不能带 spec：tween() 每次组合都是新实例，会把协程逐帧重启，
                // 动画进度永远从头缓动 —— 手指一动整组就慢半拍（拖尾）
                LaunchedEffect(to, following) {
                    // 跟手阶段完全不进动画：下面直接画 to
                    if (following) return@LaunchedEffect
                    if (group.returning) {
                        ax.snapTo(releasePos.x)
                        ay.snapTo(releasePos.y)
                    }
                    launch { ax.animateTo(to.x, mergeSpec) }
                    ay.animateTo(to.y, mergeSpec)
                }
                // 跟手阶段位置与指针同一帧（零插值），收拢/回弹阶段才读动画值
                val pos = if (following) to else Offset(ax.value, ay.value)
                Box(
                    modifier = Modifier
                        .size(with(d) { blockW.toDp() }, with(d) { blockH.toDp() })
                        .graphicsLayer { translationX = pos.x; translationY = pos.y }
                        .zIndex(6f + i),
                    contentAlignment = Alignment.Center,
                ) {
                    IconVisual(item, entities[itemEntityId(item)], entities, blockW, blockH, if (itemNeedsLiveNow(item)) now else 0L, canvas, cardOf, selected = true)
                }
            }
        }
    }
}

/** 图标本体（方块部分）：网格、dock、根层拖拽层共用同一个实现，三处观感完全一致。 */
@Composable
internal fun IconVisual(
    item: LauncherItem,
    entity: DisplayEntity?,
    entities: Map<String, DisplayEntity>,
    blockW: Float,
    blockH: Float,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    selected: Boolean = false,
    renderScale: Float = 1f,
    entryKey: String = "",
    onRemoteKey: (cn.stickykee.nativeapp.common.model.RemoteKey) -> Unit = {},
    registerRect: (String, String, androidx.compose.ui.geometry.Rect) -> Unit = { _, _, _ -> },
) {
    val p = LocalPalette.current
    val m = LauncherMetrics
    val d = LocalDensity.current
    // 图标形状跟随主题（圆角方形 / 圆形 / 方形 + 主题圆角）
    val shape = m.iconShape
    val blockWp = with(d) { blockW.toDp() }
    val blockHp = with(d) { blockH.toDp() }
    val tint = iconTint(item, entity, p)

    if (item.kind == "folder") {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = renderScale
                    scaleY = renderScale
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .size(blockWp, blockHp),
            contentAlignment = Alignment.Center,
        ) {
            FolderVisual(item, entities, now, canvas, cardOf, blockWp)
        }
        return
    }

    if (item.kind == "widget") {
        // 旧自定义卡片子系统已下线：历史遗留条目统一渲染为占格占位，避免空引用塌陷。
        val scaleMod = Modifier.graphicsLayer {
            scaleX = renderScale
            scaleY = renderScale
            transformOrigin = TransformOrigin(0.5f, 0.5f)
        }
        val fallback = "旧卡片"
        val fontSize = minOf(blockW, blockH).toFloat() * 0.16f
        Box(
            modifier = scaleMod.size(blockWp, blockHp)
                .clip(shape)
                .background(p.bgGlass1, shape)
                .border(1.dp, p.hairline, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = fallback,
                style = TextStyle(
                    fontSize = fontSize.sp,
                    color = p.textMid,
                    lineHeight = (fontSize * 1.2).sp,
                ),
                maxLines = 2,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    if (item.kind == "preset") {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = renderScale
                    scaleY = renderScale
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .size(blockWp, blockHp),
            contentAlignment = Alignment.Center,
        ) {
            PresetWidgetView(
                item.presetId, now, entities, entity, Modifier.fillMaxSize(),
                w = item.w, h = item.h, remoteKeys = item.remoteKeys,
                onlineSensor = item.onlineSensor,
                entryKey = entryKey, onKey = onRemoteKey, registerRect = registerRect,
            )
        }
        return
    }

    val on = entity != null && isOn(entity)
    val highlight = entity != null && entity.domain in CONTROL_DOMAINS && on
    // 自定义图片（长按 → 更换图标或图片）：铺满图标块，不染色、不叠底色
    val customImage = ItemStyleStore.image(itemKey(item))
    Box(
        modifier = Modifier
            .size(blockWp, blockHp)
            .clip(shape)
            .background(tint.copy(alpha = if (highlight) 0.22f else 0.12f), shape)
            .border(1.dp, if (selected) p.accent else tint.copy(alpha = if (highlight) 0.55f else 0.24f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (customImage != null) {
            Image(
                bitmap = customImage,
                contentDescription = iconLabel(item, entity, itemKey(item)),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val glyph = iconGlyph(item, entity)
            if (glyph != null) {
                Icon(
                    imageVector = glyph,
                    contentDescription = iconLabel(item, entity, ""),
                    modifier = Modifier.size(minOf(blockWp, blockHp) * (0.52f * m.iconScale.toFloat() * iconGlyphScale())),
                    tint = cn.stickykee.nativeapp.ui.design.Sk.mix(tint, p.textHi, 0.28f),
                )
            }
        }
    }
}

/**
 * 小米桌面式图标组外观：磨砂圆角壳内嵌 2×2（≤4 个）或 3×3 迷你图标预览。
 * 空组显示「＋」；成员超过预览格数时右下角显示总数角标。
 */
@Composable
internal fun FolderVisual(
    item: LauncherItem,
    entities: Map<String, DisplayEntity>,
    now: Long,
    canvas: CardCanvas,
    cardOf: (String) -> NativeCard?,
    size: Dp,
) {
    val p = LocalPalette.current
    val m = LauncherMetrics
    val d = LocalDensity.current
    val shape = m.iconShape
    val kids = item.children.filter(::isFoldableItem)
    val n = if (kids.size <= 4) 2 else 3
    val sizePx = with(d) { size.toPx() }
    val gapPx = sizePx * 0.07f
    val innerPx = sizePx * 0.72f
    val miniPx = ((innerPx - gapPx * (n - 1)) / n).coerceAtLeast(4f)
    val miniDp = with(d) { miniPx.toDp() }
    val gapDp = with(d) { gapPx.toDp() }
    val plusSize = with(d) { (sizePx * 0.30f / density).sp }
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(p.bgGlass1, shape)
            .border(1.dp, p.hairlineHi.copy(alpha = 0.85f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (kids.isEmpty()) {
            Text(
                text = "＋",
                style = TextStyle(
                    fontSize = plusSize,
                    fontFamily = DesignTokens.fontFamily,
                ),
                color = p.textLow,
            )
        } else {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(gapDp)) {
                kids.take(n * n).chunked(n).forEach { row ->
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(gapDp)) {
                        row.forEach { child ->
                            key(itemKey(child)) {
                                IconVisual(
                                    item = child,
                                    entity = entities[itemEntityId(child)],
                                    entities = entities,
                                    blockW = miniPx,
                                    blockH = miniPx,
                                    now = now,
                                    canvas = canvas,
                                    cardOf = cardOf,
                                )
                            }
                        }
                        repeat(n - row.size) { Spacer(Modifier.size(miniDp)) }
                    }
                }
            }
        }
        if (kids.size > n * n) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(p.accent, RoundedCornerShape(6.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = kids.size.toString(),
                    style = TextStyle(fontSize = 8.sp, fontWeight = FontWeight.Bold, fontFamily = DesignTokens.fontFamily),
                    color = p.onAccent,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 元素的实体 id（图标类才有实体）。 */
internal fun itemEntityId(item: LauncherItem): String =
    if (item.kind == "icon" || item.kind == "preset") item.entityId else ""

/**
 * 状态行（label 第二行）：实体类显示实体状态，功能类返回空串但同样占一行高度。
 * 两类图标的 label 区固定两行，内容高度才一致（见 iconContentHeight）。
 */
internal fun iconStateLine(item: LauncherItem, entity: DisplayEntity?): String {
    if (entity == null) return ""
    val domain = entity.domain.ifBlank { entity.entityId.substringBefore('.') }
    if (domain in NUMBER_CONTROL_DOMAINS) {
        val spec = numberControlSpec(entity.entityId, entity)
        if (spec.available) return numberDisplayText(spec.current, spec)
    }
    return stateText(entity)
}

internal fun iconGlyph(item: LauncherItem, entity: DisplayEntity?): ImageVector? {
    // 单个图标自定义字形优先（长按图标 → 更换图标）
    val own = ItemStyleStore.glyph(itemKey(item))
    if (own.isNotBlank()) ThemeGlyphs.of(own)?.let { return it }

    // 单图标字形替换优先（主题定制：用户为某个应用/设备域指定的内置字形）
    val pack = ThemeRuntime.view.resources.iconPack
    val key = if (item.kind == "icon") entity?.domain.orEmpty() else item.appId.ifBlank { item.presetId }
    ThemeGlyphs.of(pack.glyphOf(key))?.let { return it }

    val app = APP_ENTRIES.firstOrNull { it.appId == item.appId }
    return when (item.kind) {
        "app" -> app?.glyph
        "icon" -> launcherImage(entity?.domain.orEmpty())
        "preset" -> presetGlyph(item.presetId)
        else -> null
    }
}

/**
 * 图标染色（要求②「应用图标」）：主题图标包优先级高于语义域色。
 *  - iconPack.tint：统一染色（全部桌面图标改用主题主色）；
 *  - iconPack.overrides[domain]：该域/应用单独指定颜色（value 为合法 hex，见 IconPackSpec）；
 *  - 都未配置时沿用原有语义域色，老主题观感完全不变。
 * 读取 ThemeRuntime.view 发生在组合期，因此换主题即时订阅刷新。
 */
internal fun iconTint(item: LauncherItem, entity: DisplayEntity?, palette: Palette): Color {
    val pack = ThemeRuntime.view.resources.iconPack
    val key = if (item.kind == "icon") entity?.domain.orEmpty() else item.appId.ifBlank { item.presetId }
    val overrideHex = pack.overrides[key] ?: pack.overrides[item.appId]
    val overrideColor = overrideHex?.let { cn.stickykee.nativeapp.common.theme.ColorHex.parse(it) }
    return when {
        overrideColor != null -> Color(overrideColor)
        pack.tint != null -> pack.tint
        item.kind == "icon" -> launcherTint(entity?.domain.orEmpty(), palette)
        else -> palette.accentInk
    }
}

/** 图标包字形风格：filled 略放大、rounded 略收缩，不改变命中区（纯视觉） */
internal fun iconGlyphScale(): Float = when (ThemeRuntime.view.resources.iconPack.glyphStyle) {
    cn.stickykee.nativeapp.common.theme.IconPackSpec.GLYPH_FILLED -> 1.08f
    cn.stickykee.nativeapp.common.theme.IconPackSpec.GLYPH_ROUNDED -> 0.96f
    else -> 1.0f
}

internal fun iconLabel(item: LauncherItem, entity: DisplayEntity?, key: String): String {
    if (item.kind == "folder") return item.name.ifBlank { "图标组" }
    // 逐个图标的自定义名称优先（长按图标 → 重命名）
    val custom = ItemStyleStore.label(key.ifBlank { itemKey(item) })
    if (custom.isNotBlank()) return custom
    val app = APP_ENTRIES.firstOrNull { it.appId == item.appId }
    return app?.label ?: entity?.let(::displayName)
        ?: presetEntry(item.presetId)?.label
        ?: key.removePrefix("icon:")
}

internal fun launcherImage(domain: String) = when (domain) {
    "light" -> Icons.Outlined.Lightbulb
    "switch", "input_boolean" -> Icons.Outlined.PowerSettingsNew
    "fan" -> Icons.Outlined.Air
    "climate" -> Icons.Outlined.Thermostat
    "humidifier" -> Icons.Outlined.WaterDrop
    "lock" -> Icons.Outlined.Lock
    "binary_sensor", "sensor" -> Icons.Outlined.Sensors
    "number", "input_number" -> Icons.Outlined.Tune
    "weather" -> Icons.Outlined.WbSunny
    "cover" -> Icons.Outlined.Devices
    else -> Icons.Outlined.Home
}

internal fun launcherTint(domain: String, palette: Palette) = when (domain) {
    "light" -> Color(0xFFE4A21A)
    "switch", "input_boolean" -> Color(0xFF7663D6)
    "fan", "climate" -> Color(0xFF4C91D8)
    "humidifier" -> Color(0xFF249C9B)
    "lock" -> Color(0xFF8C6BBE)
    "binary_sensor" -> Color(0xFF4B9A71)
    "sensor" -> Color(0xFF438FA7)
    "number", "input_number" -> Color(0xFF2F9C8A)
    "weather" -> Color(0xFF4F8CCB)
    "cover" -> Color(0xFF4C9F95)
    else -> palette.accentInk
}
