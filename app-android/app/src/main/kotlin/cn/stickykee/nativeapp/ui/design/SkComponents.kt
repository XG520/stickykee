package cn.stickykee.nativeapp.ui.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.motionMs
import kotlinx.coroutines.delay

/**
 * 设计语言 v2 的共享组件（「柔光层」）。
 *
 * 设计约束（写进代码，页面不允许各自发明）：
 *  - 分组只用间距，不画框；线只留给输入框、浮层层与进度这类「必须显形」的地方；
 *  - 每张卡片可以点，但卡片本身不描边；可点性靠 0.985 的按压缩放 + 状态层，不用 ripple；
 *  - 图标一律走 [SkIcons]，颜色一律从 LocalPalette 派生，主题切换即时生效；
 *  - 动效只保留三种：入场淡入上移（220ms）、按压缩放（90ms）、滑块/开关位移（160–220ms）。
 */

// ---------------------------------------------------------------- 背景与手势

/** 页面顶部柔光：径向渐隐的强调色，让首屏不是一块纯色 */
fun Modifier.skGlow(color: Color, alpha: Float = 0.16f, centerX: Float = 0.86f, radiusRatio: Float = 0.95f): Modifier =
    this.drawBehind {
        val r = size.width * radiusRatio
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = alpha), Color.Transparent),
                center = Offset(size.width * centerX, -size.height * 0.02f),
                radius = r,
            ),
        )
    }

/** 页面级容器：透明底 + 顶部柔光（主题强调色） */
@Composable
fun SkPage(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val p = LocalPalette.current
    Box(modifier.fillMaxSize().skGlow(p.accent)) { content() }
}

/** 无 ripple 的按压反馈：缩放 + 状态层（卡片、行、按钮共用同一条手势口径） */
@Composable
fun Modifier.skPressable(
    enabled: Boolean = true,
    scaleTo: Float = 0.98f,
    onClick: () -> Unit,
): Modifier {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleTo else 1f,
        animationSpec = tween(motionMs(90), easing = Motion.emphasized),
        label = "skPressScale",
    )
    val intensity by animateFloatAsState(
        targetValue = if (pressed && enabled) HyperStyle.statePressed else 0f,
        animationSpec = tween(motionMs(90), easing = Motion.emphasized),
        label = "skPressLayer",
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .drawBehind { if (intensity > 0f) drawRect(HyperStyle.stateLayerColor(p.pressOverlay, intensity)) }
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
}

// ---------------------------------------------------------------- 顶栏 / 页头

private val skEmptyActions: @Composable RowScope.() -> Unit = {}

/**
 * 详情页顶栏：不再渲染网页式标题栏和返回箭头，返回由系统全屏手势/系统返回键处理；
 * 仅保留状态栏占位与右上角必要操作。无操作时不预留固定顶栏高度。
 */
@Composable
fun SkTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    statusBarPadding: Boolean = true,
    actions: @Composable RowScope.() -> Unit = skEmptyActions,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (statusBarPadding) Modifier.statusBarsPadding() else Modifier)
            .then(if (actions !== skEmptyActions) Modifier.height(Sk.topBarH) else Modifier)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        content = actions,
    )
}

/**
 * 页面大页头：微标签 + 大标题 + 说明，右侧放圆形动作。
 * 这是每页第一眼的主角位置，标题的字号与留白不允许被局部页面改写。
 */
@Composable
fun SkHero(
    title: String,
    modifier: Modifier = Modifier,
    overline: String? = null,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalPalette.current
    Column(
        modifier.fillMaxWidth().padding(
            start = Sk.pageH,
            end = Sk.pageH,
            top = Sk.pageTop + 6.dp,
        ),
    ) {
        if (overline != null) {
            Text(
                text = overline,
                style = SkType.label,
                color = p.accentInk,
            )
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text = title, style = SkType.display, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(text = subtitle, style = SkType.sub, color = p.textMid, maxLines = 2)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

// ---------------------------------------------------------------- 表面 / 卡片

/** 卡片：表面色差 + 柔阴影 + 26dp 平滑圆角，不描边。onClick 时带按压缩放 */
@Composable
fun SkSurface(
    modifier: Modifier = Modifier,
    radius: Dp = Sk.radiusCard,
    tint: Color? = null,
    tintAlpha: Float = 0.10f,
    contentPadding: PaddingValues = PaddingValues(Sk.cardPad),
    elevation: Dp = 10.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = Sk.shape(radius)
    val base = if (tint != null) Sk.mix(Sk.surface(), tint, tintAlpha) else Sk.surface()
    Column(
        modifier = modifier
            .shadow(elevation, shape)
            .background(base, shape)
            .clip(shape)
            .then(if (onClick != null) Modifier.skPressable(scaleTo = 0.985f, onClick = onClick) else Modifier)
            .padding(contentPadding),
        content = content,
    )
}

/** 图标徽章：柔光底 + 同色图标（本套视觉的签名元素，所有列表/入口都用它） */
@Composable
fun SkIconBadge(
    icon: ImageVector,
    tone: Color,
    modifier: Modifier = Modifier,
    size: Dp = Sk.badge,
    glyphSize: Dp = Sk.glyph,
    solid: Boolean = false,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .size(size)
            .background(if (solid) tone else tone.copy(alpha = 0.16f), Sk.shape(size * 0.34f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (solid) p.onAccent else tone,
            modifier = Modifier.size(glyphSize),
        )
    }
}

/** 圆形图标按钮（顶栏 / 页头动作）：42dp 表面底，无描边；badge 非空时在右上角挂计数角标 */
@Composable
fun SkIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalPalette.current.textHi,
    filled: Boolean = false,
    badge: String? = null,
) {
    val p = LocalPalette.current
    val shape = CircleShape
    Box(modifier = modifier.size(42.dp)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (filled) p.accent else Sk.surfaceHigh(), shape)
                .clip(shape)
                .skPressable(scaleTo = 0.92f, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (filled) p.onAccent else tint,
                modifier = Modifier.size(20.dp),
            )
        }
        if (!badge.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-2).dp)
                    .heightIn(min = 18.dp)
                    .widthIn(min = 18.dp)
                    .background(p.err, CircleShape)
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badge,
                    style = SkType.label.copy(fontSize = 11.sp, letterSpacing = 0.sp),
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 文字与标签

/** 区块标签：小号加粗 + 字距，右侧可带计数/操作 */
@Composable
fun SkSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    count: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = SkType.label, color = p.textLow)
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            // 计数是"有多少"的答案，不是脚注：用次级文字色 + Medium，和标题拉开但不消失
            Text(text = count, style = SkType.sub.copy(fontWeight = FontWeight.Medium), color = p.textMid)
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

/**
 * 度量读数（柔光层 v2.1）：数字与单位同行基线对齐，单位只做次级说明。
 * 用于传感器卡、统计卡等所有「数值 + 单位」场景，避免各地自行乘系数、单位飘到角落。
 */
@Composable
fun SkMeasure(
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    color: Color = LocalPalette.current.textHi,
    scale: Float = 1f,
) {
    val p = LocalPalette.current
    val valueStyle = SkType.number.copy(fontSize = SkType.number.fontSize * scale)
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            text = value,
            style = valueStyle,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!unit.isNullOrBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(
                text = unit,
                style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                color = p.textMid,
                maxLines = 1,
                modifier = Modifier.padding(bottom = 5.dp),
            )
        }
    }
}

/** 行尾摘要文字：单行省略、限制最大宽度，避免长 ID 把标题挤成省略号 */
@Composable
fun SkRowValue(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalPalette.current.textMid,
    maxWidth: Dp = 132.dp,
) {
    Text(
        text = text,
        style = SkType.sub,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.widthIn(max = maxWidth),
    )
}

/** 计数胶囊（未读、设备数等） */
@Composable
fun SkCountBadge(text: String, tone: Color = LocalPalette.current.accentInk) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .height(22.dp)
            .background(tone.copy(alpha = 0.18f), CircleShape)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = SkType.sub.copy(fontWeight = FontWeight.SemiBold), color = tone)
    }
}

// ---------------------------------------------------------------- 列表行

/** 列表行：徽章 + 标题/说明 + 尾部控件，行间靠 4dp 间距呼吸，不画分割线 */
@Composable
fun SkRow(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    icon: ImageVector? = null,
    tone: Color = LocalPalette.current.accentInk,
    solidBadge: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = false,
) {
    val p = LocalPalette.current
    val shape = Sk.shape(Sk.radiusInner)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Sk.rowH)
            .clip(shape)
            .then(if (onClick != null) Modifier.skPressable(scaleTo = 0.985f, onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SkIconBadge(icon = icon, tone = tone, size = Sk.badgeSm, glyphSize = Sk.glyphSm, solid = solidBadge)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = SkType.rowTitle,
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sub != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = sub,
                    style = SkType.sub,
                    color = p.textMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        trailing?.invoke()
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = p.textLow,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- 控件

/** 开关：50×30 轨道 + 24 滑块的胶囊，开启时轨道为主题强调色 */
@Composable
fun SkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    val trackW = 50.dp
    val trackH = 30.dp
    val knob = 24.dp
    val fraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(motionMs(220), easing = Motion.emphasized),
        label = "skSwitch",
    )
    Box(
        modifier = modifier
            .size(width = trackW + 12.dp, height = 48.dp)
            .semantics {
                role = Role.Switch
                contentDescription = if (checked) "已开启" else "已关闭"
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(trackW, trackH)) {
            val r = size.height / 2f
            val bg = Sk.mix(Sk.mix(p.cardBg, p.textHi, 0.13f), p.accent, fraction)
            drawRoundRect(color = bg, cornerRadius = CornerRadius(r))
            val inset = (size.height - knob.toPx()) / 2f
            val travel = size.width - knob.toPx() - inset * 2f
            val cx = inset + knob.toPx() / 2f + fraction * travel
            drawCircle(color = p.toggleKnob, radius = knob.toPx() / 2f, center = Offset(cx, r))
        }
    }
}

/** 分段控件：槽内滑动的一枚强调色胶囊（不是两块静态底色） */
@Composable
fun SkSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val p = LocalPalette.current
    val fraction by animateFloatAsState(
        targetValue = if (options.size <= 1) 0f else selectedIndex.toFloat() / (options.size - 1),
        animationSpec = tween(motionMs(200), easing = Motion.emphasized),
        label = "skSegmented",
    )
    val h = 44.dp
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(h)
            .background(Sk.surfaceHigh(), CircleShape)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.fillMaxWidth().height(h - 8.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                if (options.size > 1) {
                    val segW = size.width / options.size
                    val left = fraction * (size.width - segW)
                    drawRoundRect(
                        color = p.accent,
                        topLeft = Offset(left, 0f),
                        size = Size(segW, size.height),
                        cornerRadius = CornerRadius(size.height / 2f),
                    )
                }
            }
            Row(Modifier.fillMaxSize()) {
                options.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = SkType.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                            color = if (selected) p.onAccent else p.textMid,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 胶囊筛选标签：选中填强调色，未选为表面底 */
@Composable
fun SkChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: Color = LocalPalette.current.accent,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (selected) tone else Sk.mix(p.cardBg, p.textHi, 0.10f))
            .skPressable(scaleTo = 0.94f, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkType.sub.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) p.onAccent else p.textMid,
            maxLines = 1,
        )
    }
}

/** 搜索框：胶囊表面 + 前置图标 + 清空键 */
@Composable
fun SkSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onFocusChange: (Boolean) -> Unit = {},
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(Sk.surfaceHigh(), CircleShape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = p.textLow, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = SkType.body.copy(color = p.textHi),
            cursorBrush = SolidColor(p.accentInk),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = SkType.body, color = p.textLow)
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "清空",
                tint = p.textLow,
                modifier = Modifier.size(18.dp).skPressable(scaleTo = 0.9f, onClick = { onValueChange("") }),
            )
        }
    }
}

enum class SkButtonStyle { Primary, Secondary, Ghost, Danger }

/** 主/次/幽灵/危险按钮：统一 54dp 胶囊，只有 Primary 用强调色填充 */
@Composable
fun SkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: SkButtonStyle = SkButtonStyle.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    fillWidth: Boolean = true,
) {
    val p = LocalPalette.current
    val bg = when (style) {
        SkButtonStyle.Primary -> p.accent
        SkButtonStyle.Secondary -> Sk.surfaceHigh()
        SkButtonStyle.Ghost -> Color.Transparent
        SkButtonStyle.Danger -> p.err.copy(alpha = 0.16f)
    }
    val fg = when (style) {
        SkButtonStyle.Primary -> p.onAccent
        SkButtonStyle.Secondary -> p.textHi
        SkButtonStyle.Ghost -> p.accentInk
        SkButtonStyle.Danger -> p.err
    }
    val active = enabled && !loading
    Row(
        modifier = modifier
            // 非满宽按钮（列表行尾的「编辑」「收起」这类）必须有最小宽度 + 横向内衬，
            // 否则宽度只等于文字自然宽度、再被 CircleShape 裁一刀，文字两侧会被切掉。
            .then(
                if (fillWidth) Modifier.fillMaxWidth()
                else Modifier.defaultMinSize(minWidth = Sk.controlH + 26.dp),
            )
            .height(Sk.controlH)
            .background(if (active) bg else bg.copy(alpha = 0.5f), CircleShape)
            .clip(CircleShape)
            .then(if (active) Modifier.skPressable(scaleTo = 0.97f, onClick = onClick) else Modifier)
            .padding(horizontal = Sk.gap),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(color = fg, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        } else {
            if (icon != null) {
                Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = SkType.button, color = fg, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------- 数据块

/** 数据卡：微标签 + 大数字 + 单位 + 说明；数字用主题等宽字族保证对齐 */
@Composable
fun SkStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    sub: String? = null,
    tone: Color? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    SkSurface(modifier = modifier, contentPadding = PaddingValues(14.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = SkType.label, color = p.textLow, modifier = Modifier.weight(1f))
            if (icon != null) {
                Icon(icon, null, tint = (tone ?: p.textMid).copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = SkType.number, color = tone ?: p.textHi, maxLines = 1)
            if (unit != null) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = SkType.sub, color = p.textMid, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        if (sub != null) {
            Spacer(Modifier.height(4.dp))
            Text(sub, style = SkType.sub, color = p.textLow, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 空态：柔光圆盘 + 标题 + 说明 + 可选主按钮 */
@Composable
fun SkEmpty(
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .background(p.accent.copy(alpha = 0.10f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.size(58.dp).background(p.accent.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, tint = p.accentInk, modifier = Modifier.size(26.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
        }
        Text(text = title, style = SkType.title, color = p.textHi)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(text = hint, style = SkType.sub, color = p.textMid)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            SkButton(text = actionLabel, onClick = onAction, fillWidth = false, modifier = Modifier.width(160.dp))
        }
    }
}

/** 入场动效：淡入 + 上移，列表按下标错峰（最多 8 项） */
@Composable
fun SkReveal(index: Int = 0, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay((index.coerceIn(0, 8) * 26).toLong())
        shown = true
    }
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(motionMs(220), easing = Motion.emphasized),
        label = "skRevealAlpha",
    )
    val offset by animateDpAsState(
        targetValue = if (shown) 0.dp else 12.dp,
        animationSpec = tween(motionMs(220), easing = Motion.emphasized),
        label = "skRevealOffset",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                this.alpha = alpha
                translationY = offset.toPx()
            },
    ) { content() }
}

/**
 * 输入框：微标签 + 柔光底槽，聚焦时底槽叠一层强调色。
 * 密码框通过 visualTransformation 传入，不另做一套外观。
 */
@Composable
fun SkField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    keyboardType: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            Text(label, style = SkType.label, color = p.textMid)
            Spacer(Modifier.height(8.dp))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(
                    if (focused) {
                        Sk.mix(Sk.fieldSurface(), p.accent, 0.12f)
                    } else {
                        Sk.fieldSurface()
                    },
                    Sk.shape(Sk.radiusField),
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = SkType.body.copy(color = p.textHi),
                cursorBrush = SolidColor(p.accentInk),
                visualTransformation = visualTransformation,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(placeholder, style = SkType.body, color = p.textLow)
                        inner()
                    }
                },
            )
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
    }
}
// ---------------------------------------------------------------- 弹层

/**
 * 底部弹层（柔光层 v2）：顶部 28dp 圆角、拖拽条、标题 + 副标题 + 关闭键，
 * 内容可滚动、底部可挂一枚固定的主操作。用于库存详情 / 表单 / 盘点等页面级子页。
 */
@Composable
fun SkSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrollable: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    // 弹层打开期间接管系统返回：先关闭弹层，不把返回手势穿透到外层页面退栈。
    BackHandler { onDismiss() }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(p.scrim)
            .safeDrawingPadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val maxSheetHeight = maxHeight * 0.93f
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .shadow(
                    elevation = 26.dp,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.45f),
                )
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(p.cardBg)
                // 吃掉卡片内空白处的点击，避免穿透到遮罩误关
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 44.dp, height = 4.dp)
                        .background(p.textLow.copy(alpha = 0.32f), CircleShape),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = SkType.title,
                        color = p.textHi,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = subtitle,
                            style = SkType.sub,
                            color = p.textLow,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SkIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                )
            }
            if (scrollable) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(top = 4.dp, bottom = 12.dp),
                        content = content,
                    )
                }
            } else {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 12.dp),
                    content = content,
                )
            }
            if (footer != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.cardBg)
                        .padding(horizontal = 20.dp)
                        .padding(top = 6.dp, bottom = 16.dp),
                ) {
                    footer()
                }
            }
        }
    }
}