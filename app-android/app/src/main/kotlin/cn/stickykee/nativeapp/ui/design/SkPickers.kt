package cn.stickykee.nativeapp.ui.design

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * 主题化选择器（日期 / 分类 / 任意单选项）共用的一套外壳。
 *
 * 之前日期用的是 Material3 `DatePicker`，形状、配色、字重全是库默认值，
 * 放在这套自定义主题里非常出戏（用户原话："太丑"）。这里改成自己画的卡片：
 *  - 结构与 [SkGlassCard] 一致：不透明卡片色 + 26dp 圆角 + 柔阴影 + 1dp 描边；
 *  - 页头一行标题 + 右上关闭，内容区自己排，底部一行操作按钮；
 *  - 所有颜色/字号/圆角取主题 token，换主题即时跟着变。
 */
@Composable
fun SkPickerCard(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    footer: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(26.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .shadow(24.dp, shape, clip = false)
                .clip(shape)
                .background(p.cardBg)
                .border(1.dp, p.divider.copy(alpha = 0.4f), shape)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = SkType.title,
                    color = p.textHi,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Sk.surfaceHigh())
                        .skPressable(scaleTo = 0.88f, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = p.textMid,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            content()
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = footer,
            )
        }
    }
}

/** 选择器底部的文字按钮：不用整颗大胶囊，避免弹层里出现两块大色块 */
@Composable
fun SkPickerAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(CircleShape)
            .background(if (primary) p.accent else Sk.surfaceHigh())
            .skPressable(scaleTo = 0.96f, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkType.button,
            color = if (primary) p.onAccent else p.textMid,
            maxLines = 1,
        )
    }
}

/** 日历弹层的三档视图：点标题逐级放大，避免为选一年点十几次箭头 */
private enum class PickerMode { DAY, MONTH, YEAR }

/**
 * 自定义日历：**取代 Material3 DatePicker 的默认长相**。
 *
 * - 页头：`2026年12月` 可点 → 选月 → 选年（12 年一屏），左右箭头在当前档位内步进；
 * - 周标题固定周一起始（中文习惯），数字与星期都用主题数字字族；
 * - 今天用细描边圈出来，选中用强调色实心圆，其它月份的日期直接不显示（不给视觉噪音）；
 * - 只出日历视图，没有任何手输入入口。
 */
@Composable
fun SkCalendarDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
    title: String = "选择日期",
) {
    val p = LocalPalette.current
    val today = LocalDate.now()
    var month by remember { mutableStateOf(YearMonth.from(initial)) }
    var selected by remember { mutableStateOf(initial) }
    var mode by remember { mutableStateOf(PickerMode.DAY) }
    var yearPage by remember { mutableStateOf((initial.year / 12) * 12) }

    // 换年/换月时把选中日一起带过去（日号超长自动收敛到当月最后一天），
    // 这样「选年 → 选月 → 确定」三步就能落一个完整日期。
    fun applyYear(y: Int) {
        val nm = YearMonth.of(y, month.monthValue)
        month = nm
        selected = nm.atDay(selected.dayOfMonth.coerceAtMost(nm.lengthOfMonth()))
    }

    fun applyMonth(mv: Int) {
        val nm = YearMonth.of(month.year, mv)
        month = nm
        selected = nm.atDay(selected.dayOfMonth.coerceAtMost(nm.lengthOfMonth()))
    }

    SkPickerCard(
        title = title,
        onDismiss = onDismiss,
        footer = {
            SkPickerAction(text = "今天", onClick = {
                month = YearMonth.from(today)
                selected = today
                mode = PickerMode.DAY
            })
            Spacer(Modifier.weight(1f))
            SkPickerAction(text = "取消", onClick = onDismiss)
            SkPickerAction(text = "确定", primary = true, onClick = { onConfirm(selected) })
        },
    ) {
        when (mode) {
            PickerMode.YEAR -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$yearPage–${yearPage + 11}",
                        style = SkType.heroTitle.copy(fontWeight = FontWeight.Bold),
                        color = p.textHi,
                        modifier = Modifier.weight(1f),
                    )
                    MonthStepButton(Icons.Rounded.ChevronLeft, "前十二年") { yearPage -= 12 }
                    Spacer(Modifier.width(6.dp))
                    MonthStepButton(Icons.Rounded.ChevronRight, "后十二年") { yearPage += 12 }
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (0 until 12 step 3).forEach { r ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(3) { c ->
                                val y = yearPage + r + c
                                QuickCell(
                                    text = "$y",
                                    active = y == month.year,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        applyYear(y)
                                        mode = PickerMode.MONTH
                                    },
                                )
                            }
                        }
                    }
                }
            }

            PickerMode.MONTH -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    HeaderPill(
                        text = "${month.year}年",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            yearPage = (month.year / 12) * 12
                            mode = PickerMode.YEAR
                        },
                    )
                    MonthStepButton(Icons.Rounded.ChevronLeft, "上一年") { applyYear(month.year - 1) }
                    Spacer(Modifier.width(6.dp))
                    MonthStepButton(Icons.Rounded.ChevronRight, "下一年") { applyYear(month.year + 1) }
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (0 until 12 step 3).forEach { r ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(3) { c ->
                                val mv = r + c + 1
                                QuickCell(
                                    text = "${mv}月",
                                    active = mv == month.monthValue,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        applyMonth(mv)
                                        mode = PickerMode.DAY
                                    },
                                )
                            }
                        }
                    }
                }
            }

            PickerMode.DAY -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    HeaderPill(
                        text = "${month.year}年${month.monthValue}月",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            yearPage = (month.year / 12) * 12
                            mode = PickerMode.MONTH
                        },
                    )
                    MonthStepButton(Icons.Rounded.ChevronLeft, "上一月") { applyMonth(if (month.monthValue == 1) 12 else month.monthValue - 1) }
                    Spacer(Modifier.width(6.dp))
                    MonthStepButton(Icons.Rounded.ChevronRight, "下一月") { applyMonth(if (month.monthValue == 12) 1 else month.monthValue + 1) }
                }
                Spacer(Modifier.height(10.dp))

                // 星期标题（周一起始）
                Row(Modifier.fillMaxWidth()) {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEachIndexed { i, w ->
                        Text(
                            text = w,
                            style = SkType.label,
                            color = if (i >= 5) p.textLow else p.textMid,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))

                // 日期网格
                val firstOffset = month.atDay(1).dayOfWeek.value - 1 // 周一 = 0
                val length = month.lengthOfMonth()
                val cells = firstOffset + length
                val rows = (cells + 6) / 7
                for (r in 0 until rows) {
                    Row(Modifier.fillMaxWidth()) {
                        for (c in 0 until 7) {
                            val dayNum = r * 7 + c - firstOffset + 1
                            Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.Center) {
                                if (dayNum in 1..length) {
                                    val date = month.atDay(dayNum)
                                    DayCell(
                                        date = date,
                                        selected = date == selected,
                                        isToday = date == today,
                                        weekend = c >= 5,
                                        onClick = { selected = date },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 日历页头标题：看起来可点（浅底胶囊 + 下拉箭头），点一下进入上一级（月 / 年） */
@Composable
private fun HeaderPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(Sk.surfaceHigh())
                .skPressable(scaleTo = 0.96f, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = SkType.title.copy(fontWeight = FontWeight.Bold),
                color = p.textHi,
                maxLines = 1,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = p.textMid,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 月 / 年的网格单元：与日期格同一套选中态（强调色实心 + 反白字） */
@Composable
private fun QuickCell(
    text: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) p.accent else Sk.surfaceHigh())
            .skPressable(scaleTo = 0.94f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkType.body.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                fontFamily = cn.stickykee.nativeapp.ui.theme.ThemeRuntime.view.type.moneyFamily,
            ),
            color = if (active) p.onAccent else p.textHi,
        )
    }
}

/** 时间选择（提醒时间、免打扰时段用）：小时 + 5 分钟一档，全部点选，不手输。 */
@Composable
fun SkTimeDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    title: String = "选择时间",
) {
    val p = LocalPalette.current
    val start = initial.split(":")
    var hour by remember { mutableStateOf(start.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 9) }
    var minute by remember { mutableStateOf((start.getOrNull(1)?.toIntOrNull() ?: 0).let { (it / 5) * 5 }.coerceIn(0, 55)) }

    SkPickerCard(
        title = title,
        onDismiss = onDismiss,
        footer = {
            SkPickerAction(text = "取消", onClick = onDismiss)
            Spacer(Modifier.weight(1f))
            SkPickerAction(
                text = "确定",
                primary = true,
                onClick = {
                    onConfirm(
                        String.format(Locale.US, "%02d:%02d", hour, minute),
                    )
                },
            )
        },
    ) {
        Text(
            text = String.format(Locale.US, "%02d : %02d", hour, minute),
            style = SkType.heroTitle.copy(fontWeight = FontWeight.Bold),
            color = p.textHi,
        )
        Spacer(Modifier.height(12.dp))
        Text("小时", style = SkType.label, color = p.textLow)
        Spacer(Modifier.height(6.dp))
        (0 until 24 step 8).forEach { rowStart ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (rowStart until rowStart + 8).forEach { h ->
                    QuickCell(
                        text = String.format(Locale.US, "%02d", h),
                        active = h == hour,
                        modifier = Modifier.weight(1f),
                        onClick = { hour = h },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text("分钟", style = SkType.label, color = p.textLow)
        Spacer(Modifier.height(6.dp))
        (0 until 60 step 30).forEach { rowStart ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (0 until 6).forEach { c ->
                    val m = rowStart + c * 5
                    QuickCell(
                        text = String.format(Locale.US, "%02d", m),
                        active = m == minute,
                        modifier = Modifier.weight(1f),
                        onClick = { minute = m },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun MonthStepButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Sk.surfaceHigh())
            .skPressable(scaleTo = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = p.textMid, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    selected: Boolean,
    isToday: Boolean,
    weekend: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val baseShape = CircleShape
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(baseShape)
            .then(
                when {
                    selected -> Modifier.background(p.accent)
                    isToday -> Modifier.border(1.5.dp, p.accent.copy(alpha = 0.7f), baseShape)
                    else -> Modifier
                },
            )
            .skPressable(scaleTo = 0.86f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = date.dayOfMonth.toString(),
            style = SkType.body.copy(
                fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Normal,
                fontFamily = cn.stickykee.nativeapp.ui.theme.ThemeRuntime.view.type.moneyFamily,
            ),
            color = when {
                selected -> p.onAccent
                isToday -> p.accentInk
                weekend -> p.textLow
                else -> p.textHi
            },
        )
    }
}

/**
 * 单选项字段：长相与 [SkField] 一致（微标签 + 值 + 箭头），点击弹出同款卡片列表。
 *
 * 用在"分类"这类**只能从既定项里挑**的字段上，替代原来让用户手打字符串的输入框。
 * 选项为空时给出提示文案，不弹空列表。
 */
@Composable
fun SkSelectField(
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "请选择",
    emptyHint: String = "还没有可选项",
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            Text(label, style = SkType.label, color = p.textMid)
            Spacer(Modifier.height(8.dp))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(Sk.shape(Sk.radiusField))
                .background(Sk.fieldSurface())
                .skPressable(enabled = enabled, scaleTo = 0.99f, onClick = { open = true })
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = value.ifBlank { placeholder },
                style = SkType.body,
                color = if (value.isBlank()) p.textLow else p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.textLow,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    if (open) {
        SkPickerCard(
            title = label ?: "请选择",
            onDismiss = { open = false },
            footer = {
                Spacer(Modifier.weight(1f))
                SkPickerAction(text = "关闭", onClick = { open = false })
            },
        ) {
            if (options.isEmpty()) {
                Text(emptyHint, style = SkType.sub, color = p.textLow, modifier = Modifier.padding(vertical = 8.dp))
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    options.forEach { opt ->
                        val active = opt == value
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) p.accent.copy(alpha = 0.14f) else Sk.surfaceHigh())
                                .skPressable(scaleTo = 0.98f, onClick = {
                                    onSelect(opt)
                                    open = false
                                })
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = opt,
                                style = SkType.rowTitle,
                                color = p.textHi,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (active) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = p.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 分类字段的便捷封装：外观、文案约定固定，调用处只传选项与当前值 */
@Composable
fun SkCategoryField(
    value: String,
    categories: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = "分类",
) {
    SkSelectField(
        value = value,
        options = categories,
        onSelect = onSelect,
        modifier = modifier,
        label = label,
        placeholder = "选择分类",
        emptyHint = "还没有定义分类，先在记账/库存里建一个分类",
    )
}

/** 日期字段的图标（供调用方在自定义行里复用时使用） */
val SkCalendarIcon = Icons.Outlined.CalendarMonth
