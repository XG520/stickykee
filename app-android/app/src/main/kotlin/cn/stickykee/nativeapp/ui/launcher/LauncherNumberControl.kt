package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.DomainOf
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** 可在桌面图标上直接调节数值的 HA 域（number.set_value / input_number.set_value）。 */
internal val NUMBER_CONTROL_DOMAINS = setOf("number", "input_number")

/** 只有桌面实体图标（icon）走数值调节面板；预设卡片仍保留自己的读数/图表逻辑。 */
internal fun isNumberControlItem(item: LauncherItem, domain: String): Boolean =
    item.kind == "icon" && domain in NUMBER_CONTROL_DOMAINS

/**
 * number / input_number 实体的可调参数。
 * 旧/异常实体缺属性时回退到 0..100、步进 1，保证任何情况下都不崩。
 */
internal data class NumberControlSpec(
    val entityId: String,
    val domain: String,
    val min: Double,
    val max: Double,
    val step: Double,
    val unit: String,
    val current: Double,
    val decimals: Int,
    val available: Boolean,
)

internal fun numberControlSpec(entityId: String, entity: DisplayEntity?): NumberControlSpec {
    val domain = entity?.domain?.takeIf { it.isNotBlank() } ?: DomainOf(entityId)
    val attrs = entity?.attributes as? JsonObject
    val min = attrs?.doubleAttr("min") ?: 0.0
    val maxRaw = attrs?.doubleAttr("max") ?: (min + 100.0)
    val max = if (maxRaw > min) maxRaw else min
    val step = (attrs?.doubleAttr("step") ?: 1.0).takeIf { it > 0.0 && it.isFinite() } ?: 1.0
    val stateStr = entity?.state?.trim().orEmpty()
    val available = entity != null && stateStr.isNotEmpty() &&
        stateStr != "unknown" && stateStr != "unavailable"
    val parsed = stateStr.toDoubleOrNull()?.takeIf { it.isFinite() } ?: min
    val decimals = numberDecimals(step, min)
    val unit = entity?.unit?.trim().orEmpty().ifBlank {
        attrs?.stringAttr("unit_of_measurement").orEmpty().trim()
    }
    return NumberControlSpec(
        entityId = entityId,
        domain = domain,
        min = min,
        max = max,
        step = step,
        unit = unit,
        current = snapNumber(parsed, min, max, step, decimals),
        decimals = decimals,
        available = available,
    )
}

private fun JsonObject.doubleAttr(key: String): Double? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is kotlinx.serialization.json.JsonNull) return null
    return p.doubleOrNull ?: p.contentOrNull?.trim()?.toDoubleOrNull()
}

private fun JsonObject.stringAttr(key: String): String? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is kotlinx.serialization.json.JsonNull) return null
    return p.contentOrNull
}

/** 按步进精度推导小数位数：step=1 → 0 位，0.5 → 1 位，0.05 → 2 位。 */
internal fun numberDecimals(step: Double, min: Double = 0.0): Int {
    for (d in 0..4) {
        val f = 10.0.pow(d)
        val s = step * f
        val m = min * f
        if (abs(s - s.roundToLong()) < 1e-6 && abs(m - m.roundToLong()) < 1e-6) return d
    }
    return 4
}

internal fun snapNumber(
    value: Double,
    min: Double,
    max: Double,
    step: Double,
    decimals: Int,
): Double {
    if (!value.isFinite()) return min
    if (max <= min) return min
    if (!step.isFinite() || step <= 0.0) return value.coerceIn(min, max)
    val maxIndex = ((max - min) / step + 1e-9).toLong().coerceAtLeast(0)
    val idx = ((value.coerceIn(min, max) - min) / step).roundToLong().coerceIn(0, maxIndex)
    val f = 10.0.pow(decimals)
    val snapped = min + idx * step
    return ((snapped * f).roundToLong() / f).coerceIn(min, max)
}

internal fun snapNumber(value: Double, spec: NumberControlSpec): Double =
    snapNumber(value, spec.min, spec.max, spec.step, spec.decimals)

/** 纯数值文本（用于写入实体状态 / 展示，不带单位）。 */
internal fun formatNumberValue(value: Double, decimals: Int): String {
    if (!value.isFinite()) return "0"
    val f = 10.0.pow(decimals)
    val rounded = (value * f).roundToLong() / f
    val safe = if (rounded == 0.0) 0.0 else rounded
    return String.format(Locale.US, "%.${decimals.coerceIn(0, 6)}f", safe)
}

internal fun numberRawState(value: Double, spec: NumberControlSpec): String =
    formatNumberValue(snapNumber(value, spec), spec.decimals)

internal fun numberDisplayText(value: Double, spec: NumberControlSpec): String =
    formatNumberValue(snapNumber(value, spec), spec.decimals) + spec.unit

/** number.set_value / input_number.set_value 的服务参数。 */
internal fun numberServiceData(value: Double, spec: NumberControlSpec): Map<String, JsonElement> {
    val v = snapNumber(value, spec)
    val num: JsonElement = if (spec.decimals == 0) JsonPrimitive(v.roundToLong()) else JsonPrimitive(v)
    return mapOf("value" to num)
}

/** 滑杆索引上限：离散档位直接用区间数；超大步数夹到 10000 防浮点精度丢失。 */
internal fun numberSliderMax(spec: NumberControlSpec): Int {
    if (spec.max <= spec.min || spec.step <= 0.0) return 0
    val span = (spec.max - spec.min) / spec.step
    if (!span.isFinite() || span <= 0.0) return 0
    return span.coerceIn(1.0, 10_000.0).roundToInt()
}

internal fun numberIndexToValue(index: Double, spec: NumberControlSpec): Double {
    val maxIdx = numberSliderMax(spec)
    if (maxIdx <= 0) return spec.min
    val i = index.roundToInt().coerceIn(0, maxIdx)
    val raw = spec.min + (spec.max - spec.min) * i / maxIdx
    return snapNumber(raw, spec)
}

internal fun numberValueToIndex(value: Double, spec: NumberControlSpec): Float {
    val maxIdx = numberSliderMax(spec)
    if (maxIdx <= 0 || spec.max <= spec.min) return 0f
    val v = snapNumber(value, spec)
    val ratio = ((v - spec.min) / (spec.max - spec.min)).coerceIn(0.0, 1.0)
    return (ratio * maxIdx).toFloat()
}

/**
 * 数值实体控制面板：大号当前值 + 离散滑杆 + 步进加减。
 * - 拖动滑杆只改本地草稿，松手才下发（避免每帧一次服务调用）；
 * - 加减按钮点按立即下发；
 * - 下发期间由 LauncherActions 乐观预写实体状态，图标副行同步刷新。
 */
@Composable
internal fun NumberControlSheet(
    entityId: String,
    entity: DisplayEntity?,
    title: String,
    busy: Boolean,
    onCommit: (value: Double, rawState: String, data: Map<String, JsonElement>) -> Unit,
    onViewHistory: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val spec = remember(entityId, entity) { numberControlSpec(entityId, entity) }
    var draft by remember(entityId) { mutableStateOf(spec.current) }
    var lastProp by remember(entityId) { mutableStateOf(spec.current) }
    var dragging by remember(entityId) { mutableStateOf(false) }

    // HA 推送新值（或乐观预写生效）时同步草稿；拖动过程中的中间值不被外部刷新打断
    LaunchedEffect(spec.current, dragging) {
        if (!dragging && abs(spec.current - lastProp) > 1e-9) {
            lastProp = spec.current
            draft = spec.current
        }
    }

    val enabled = spec.available && !busy
    val maxIdx = numberSliderMax(spec)
    val shape = RoundedCornerShape(28.dp)
    val tint = launcherTint(spec.domain, p)

    fun commit(target: Double) {
        val v = snapNumber(target, spec)
        draft = v
        if (abs(v - spec.current) > 1e-9 && spec.available && !busy) {
            onCommit(v, numberRawState(v, spec), numberServiceData(v, spec))
        }
    }

    val headline = when {
        entity == null -> "—"
        entity.state == "unknown" -> "—"
        entity.state == "unavailable" -> "离线"
        else -> numberDisplayText(draft, spec)
    }
    val helper = when {
        entity == null -> "找不到该实体，可能已在 Home Assistant 中删除"
        !spec.available -> "设备离线，暂时无法调节"
        busy -> "正在下发到 Home Assistant…"
        else -> "拖动松手或点按 ± 即应用到 Home Assistant"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(p.scrim.copy(alpha = 0.36f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
            val cardW = (maxWidth - 32.dp).coerceAtMost(420.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(cardW)
                    .heightIn(max = (maxHeight - 32.dp).coerceAtLeast(200.dp))
                    .clip(shape)
                    .background(Sk.surface())
                    .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
                    // 吃掉卡片内的点击，避免点在空白处穿透到遮罩把面板关掉
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(tint.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                            .border(1.dp, tint.copy(alpha = 0.30f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = launcherImage(spec.domain),
                            contentDescription = null,
                            tint = cn.stickykee.nativeapp.ui.design.Sk.mix(tint, p.textHi, 0.25f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title.ifBlank { entity?.let(::displayName) ?: entityId },
                            style = SkType.title,
                            color = p.textHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "数值调节 · $entityId",
                            style = SkType.sub,
                            color = p.textMid,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Sk.surfaceHigh())
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "关闭数值调节",
                            tint = p.textMid,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(Modifier.height(22.dp))

                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = headline,
                        style = TextStyle(
                            fontSize = if (headline.length > 8) 30.sp else 42.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = DesignTokens.fontFamily,
                            color = if (spec.available || busy) p.textHi else p.textLow,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = helper,
                    style = SkType.sub,
                    color = if (spec.available) p.textMid else p.textLow,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 2,
                )

                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NumberStepButton(
                        glyph = Icons.Outlined.Remove,
                        description = "减小",
                        enabled = enabled && snapNumber(draft - spec.step, spec) < draft - 1e-9,
                        onClick = { commit(draft - spec.step) },
                    )
                    Slider(
                        value = if (maxIdx > 0) {
                            numberValueToIndex(draft, spec).coerceIn(0f, maxIdx.toFloat())
                        } else 0f,
                        onValueChange = { idx ->
                            if (enabled && maxIdx > 0) {
                                dragging = true
                                draft = numberIndexToValue(idx.toDouble(), spec)
                            }
                        },
                        onValueChangeFinished = {
                            if (enabled && maxIdx > 0) {
                                dragging = false
                                commit(draft)
                            }
                        },
                        valueRange = 0f..maxIdx.coerceAtLeast(1).toFloat(),
                        enabled = enabled && maxIdx > 0,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = p.accent,
                            activeTrackColor = p.accent,
                            inactiveTrackColor = p.segmentTrack,
                            disabledThumbColor = p.textLow,
                            disabledActiveTrackColor = p.textLow,
                            disabledInactiveTrackColor = p.segmentTrack,
                        ),
                    )
                    NumberStepButton(
                        glyph = Icons.Outlined.Add,
                        description = "增大",
                        enabled = enabled && snapNumber(draft + spec.step, spec) > draft + 1e-9,
                        onClick = { commit(draft + spec.step) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 52.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = numberDisplayText(spec.min, spec),
                        style = SkType.sub,
                        color = p.textLow,
                        maxLines = 1,
                    )
                    Text(
                        text = numberDisplayText(spec.max, spec),
                        style = SkType.sub,
                        color = p.textLow,
                        maxLines = 1,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = buildString {
                            append("步进 ").append(formatNumberValue(spec.step, spec.decimals))
                            append(spec.unit)
                            append(" · 范围 ")
                            append(numberDisplayText(spec.min, spec))
                            append(" – ")
                            append(numberDisplayText(spec.max, spec))
                        },
                        style = SkType.sub,
                        color = p.textLow,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (onViewHistory != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(t.radiusPill))
                                .background(p.accentPale)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onViewHistory,
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "历史变化",
                                style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                                color = p.accentInk,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberStepButton(
    glyph: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (enabled) Sk.surfaceHigh() else p.bgGlass2)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = glyph,
            contentDescription = description,
            tint = if (enabled) p.textHi else p.textLow,
            modifier = Modifier.size(20.dp),
        )
    }
}