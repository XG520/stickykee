package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cottage
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Payments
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.common.model.ScheduleItem
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.max
import kotlin.math.roundToInt

/** 日历卡（web AlmanacCard 原生复刻）：农历月历 + 节日水印 + 节气/农历副行 + 点击黄历详情。 */
@Composable
internal fun PresetAlmanacView(now: Long, modifier: Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val context = LocalContext.current
    val data = remember(context) { AlmanacStore.get(context) }

    val today = remember(now / 60_000L) { LocalDate.now() }
    var viewMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var todayMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var detailDate by remember { mutableStateOf<LocalDate?>(null) }

    // 跨天 / 跨月时，若用户正停留在「当前月」则自动推进到下一个月
    LaunchedEffect(today) {
        val nm = YearMonth.from(today)
        if (nm != todayMonth) {
            if (viewMonth == todayMonth) viewMonth = nm
            todayMonth = nm
        }
    }

    val shape = RoundedCornerShape(t.radiusCard * wv.radiusScale.toFloat())
    val bg = wv.bg ?: p.accentPale
    val bgEnd = wv.bg ?: p.bgGlass2
    val text = wv.text ?: p.textHi
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.72f)
    val accent = wv.accent ?: p.accentInk

    val todayLunar = remember(today, data) { data?.day(today)?.lunarFull ?: "" }
    val minMonth = remember(data) { data?.minDate?.let { YearMonth.from(it) } }
    val maxMonth = remember(data) { data?.maxDate?.let { YearMonth.from(it) } }

    BoxWithConstraints(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape),
    ) {
        val compact = maxHeight < 240.dp || maxWidth < 300.dp
        val padH = if (compact) 6.dp else 10.dp
        val padV = if (compact) 5.dp else 8.dp
        val titleFs = if (compact) 10.sp else 16.sp
        val subFs = if (compact) 7.sp else 11.sp
        val weekFs = if (compact) 7.sp else 11.sp
        val baseNumFs = if (compact) 9.5.sp else 17.sp
        val baseLunarFs = if (compact) 6.5.sp else 12.sp

        if (data == null) {
            PresetDateView(now, Modifier.fillMaxSize())
            return@BoxWithConstraints
        }

        val cells = remember(viewMonth, today, data) {
            val ym = viewMonth
            val len = ym.lengthOfMonth()
            val firstDow = LocalDate.of(ym.year, ym.monthValue, 1).dayOfWeek.value % 7 // 周日=0
            Array(42) { i ->
                val dom = i - firstDow + 1
                if (dom in 1..len) {
                    val date = LocalDate.of(ym.year, ym.monthValue, dom)
                    AlmanacCell(date, dom, true, date == today, data.day(date))
                } else {
                    AlmanacCell(null, 0, false, false, null)
                }
            }
        }

        Column(Modifier.fillMaxSize().padding(horizontal = padH, vertical = padV)) {
            // 卡头：上一月 / 今日农历 + 年月 / 下一月
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val canPrev = minMonth == null || viewMonth > minMonth
                val canNext = maxMonth == null || viewMonth < maxMonth
                AlmanacNavButton(Icons.Outlined.ChevronLeft, "上一月", sub, enabled = canPrev, large = !compact) {
                    viewMonth = viewMonth.minusMonths(1)
                }
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        todayLunar,
                        style = TextStyle(fontSize = subFs, lineHeight = subFs * 1.05f, color = sub),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${viewMonth.year}年${viewMonth.monthValue}月",
                        style = TextStyle(fontSize = titleFs, lineHeight = titleFs * 1.08f, fontWeight = FontWeight.Bold, color = text),
                        maxLines = 1,
                    )
                }
                AlmanacNavButton(Icons.Outlined.ChevronRight, "下一月", sub, enabled = canNext, large = !compact) {
                    viewMonth = viewMonth.plusMonths(1)
                }
            }
            Spacer(Modifier.height(1.dp))
            // 星期栏
            Row(Modifier.fillMaxWidth()) {
                listOf("日", "一", "二", "三", "四", "五", "六").forEach { w ->
                    Text(
                        w,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = TextStyle(fontSize = weekFs, lineHeight = weekFs * 1.2f, fontWeight = FontWeight.SemiBold, color = sub),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(1.dp))
            // 6×7 月历网格（仅当月格渲染内容，补位格留白）
            // 直接量出网格实际可用高度再定字号：给每行留 8% 余量，避免中文字形下缘被格子裁切
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val density = LocalDensity.current
                val rowH = maxHeight / 6
                val safeH = rowH * 0.94f
                val contentDp = with(density) { baseNumFs.toDp() } * 1.35f +
                    with(density) { baseLunarFs.toDp() } * 1.5f
                val fit = if (contentDp > safeH && contentDp > 0.dp) (safeH / contentDp) else 1f
                val numFs = baseNumFs * fit
                val lunarFs = baseLunarFs * fit
                Column(Modifier.fillMaxSize()) {
                    for (r in 0 until 6) {
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            for (col in 0 until 7) {
                                val cell = cells[r * 7 + col]
                                AlmanacGridCell(
                                    cell = cell,
                                    modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 1.dp),
                                    text = text,
                                    sub = sub,
                                    accent = accent,
                                    numFs = numFs,
                                    lunarFs = lunarFs,
                                    onPick = { date ->
                                        if (detailDate == date) detailDate = null else detailDate = date
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        val opened = detailDate
        if (opened != null) {
            val day = data.day(opened)
            if (day != null) {
                AlmanacDetailDialog(
                    date = opened,
                    day = day,
                    onDismiss = { detailDate = null },
                    onGoToday = {
                        viewMonth = YearMonth.from(today)
                        detailDate = today
                    },
                )
            }
        }
    }
}

private data class AlmanacCell(
    val date: LocalDate?,
    val dayOfMonth: Int,
    val inMonth: Boolean,
    val isToday: Boolean,
    val data: AlmanacDay?,
)

@Composable
private fun AlmanacNavButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    tint: Color,
    enabled: Boolean,
    large: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(if (large) 28.dp else 22.dp)
            .clip(RoundedCornerShape(5.dp))
            .then(
                if (enabled) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = desc,
            tint = tint.copy(alpha = if (enabled) 1f else 0.3f),
            modifier = Modifier.size(if (large) 20.dp else 15.dp),
        )
    }
}

@Composable
private fun AlmanacGridCell(
    cell: AlmanacCell,
    modifier: Modifier,
    text: Color,
    sub: Color,
    accent: Color,
    numFs: TextUnit,
    lunarFs: TextUnit,
    onPick: (LocalDate) -> Unit,
) {
    val shape = RoundedCornerShape(5.dp)
    if (!cell.inMonth || cell.date == null || cell.data == null) {
        Spacer(modifier)
        return
    }
    val d = cell.data
    val today = cell.isToday
    val bg = if (today) accent.copy(alpha = 0.18f) else Color.Transparent
    val borderColor = if (today) accent else null
    val numColor = if (today) accent else text
    val festival = d.festivalCell
    val subLine: String
    val subColor: Color
    val subBold: Boolean
    when {
        d.solarTerm.isNotEmpty() -> { subLine = d.solarTerm; subColor = accent; subBold = true }
        d.lunarDay == 1 -> { subLine = d.lunarMonthText; subColor = accent; subBold = true }
        else -> { subLine = d.lunarDayCn; subColor = sub; subBold = false }
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg, shape)
            .then(
                if (borderColor != null) Modifier.border(1.5.dp, borderColor, shape)
                else Modifier,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onPick(cell.date) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
        ) {
            // 数字行 + 节日水印（同一行容器，水印在数字背后横向滚动；高度随字号自然撑开，不写死避免裁字）
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (festival.isNotEmpty()) {
                    FestivalWatermark(festival, accent, lunarFs * 0.76f)
                }
                Text(
                    cell.dayOfMonth.toString(),
                    style = TextStyle(
                        fontSize = numFs,
                        lineHeight = numFs * 1.35f,
                        fontWeight = if (today) FontWeight.Bold else FontWeight.SemiBold,
                        color = numColor,
                    ),
                    maxLines = 1,
                )
            }
            Text(
                subLine,
                style = TextStyle(
                    fontSize = lunarFs,
                    lineHeight = lunarFs * 1.5f,
                    fontWeight = if (subBold) FontWeight.Bold else FontWeight.Normal,
                    color = if (today && subColor == sub) accent else subColor,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 节日水印：三份拷贝 + 匀速平移一个单元宽度，首尾无缝循环；低透明度不干扰数字阅读。 */
@Composable
private fun FestivalWatermark(text: String, color: Color, fontSize: TextUnit) {
    val duration = max(4000, text.length * 1400)
    val transition = rememberInfiniteTransition(label = "almanac-fest")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(duration, easing = LinearEasing), RepeatMode.Restart),
        label = "almanac-fest-x",
    )
    var unitPx by remember(text) { mutableStateOf(0f) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 3.dp)
            .clipToBounds(),
    ) {
        Row(
            modifier = Modifier.offset {
                val dx = if (unitPx > 0f) -(unitPx * progress).roundToInt() else 0
                IntOffset(dx, 0)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { i ->
                Box(
                    modifier = Modifier
                        .then(
                            if (i == 0) Modifier.onGloballyPositioned { unitPx = it.size.width.toFloat() }
                            else Modifier,
                        ),
                ) {
                    val a = 0.22f
                    val brush = Brush.horizontalGradient(
                        0f to color.copy(alpha = 0f),
                        0.35f to color.copy(alpha = a),
                        0.65f to color.copy(alpha = a),
                        1f to color.copy(alpha = 0f),
                    )
                    Text(
                        text,
                        style = TextStyle(
                            brush = brush,
                            fontSize = fontSize,
                            lineHeight = fontSize * 1.25f,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlmanacDetailDialog(
    date: LocalDate,
    day: AlmanacDay,
    onDismiss: () -> Unit,
    onGoToday: () -> Unit,
    events: List<ScheduleItem> = emptyList(),
    onDeleteEvent: ((ScheduleItem) -> Unit)? = null,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxCardH = maxHeight * 0.82f
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(p.bgBase.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .padding(top = 52.dp, bottom = 24.dp)
                        .padding(horizontal = 14.dp)
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .heightIn(max = maxCardH)
                        .shadow(20.dp, shape, clip = false)
                        .clip(shape)
                        .background(p.cardBg)
                        .border(1.dp, p.divider, shape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 头部
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    "农历 ${day.lunarMonthText}${day.lunarDayCn}",
                                    style = TextStyle(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = p.textHi),
                                )
                                Text(
                                    day.ganzhiLine,
                                    style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = p.textMid),
                                )
                            }
                            Spacer(Modifier.height(5.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (day.solarTerm.isNotEmpty()) {
                                    TagPill(day.solarTerm, p.accent, Color.Transparent)
                                }
                                if (day.festivalDetail.isNotEmpty()) {
                                    TagPill(day.festivalDetail, p.err, p.err.copy(alpha = 0.16f))
                                }
                                val weekCn = AlmanacTables.WEEK_CN[date.dayOfWeek.value % 7]
                                Text(
                                    "星期$weekCn · ${date.year}年${date.monthValue}月${date.dayOfMonth}日",
                                    style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = p.textMid),
                                )
                                if (day.shengXiao.isNotEmpty()) {
                                    Text(
                                        "${day.shengXiao}年",
                                        style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = p.textMid),
                                    )
                                }
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(p.accent.copy(alpha = 0.14f))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = onGoToday,
                                        )
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        "今天",
                                        style = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = p.accent),
                                    )
                                }
                            }
                        }
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onDismiss,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = p.textMid, modifier = Modifier.size(18.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.divider.copy(alpha = 0.6f)))

                    if (events.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "当日日程",
                                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = p.textHi),
                            )
                            events.forEach { event ->
                                AlmanacEventRow(event = event, onDelete = onDeleteEvent)
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(p.divider.copy(alpha = 0.6f)))
                    }

                    // 五行 / 冲煞 / 方位星宿
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoCell("五行", day.wuXing.ifEmpty { "—" }, p, Modifier.weight(1f))
                        InfoCell("冲煞", day.chongSha.ifEmpty { "—" }, p, Modifier.weight(1f))
                        InfoCell("方位星宿", day.xiuLine.ifEmpty { "—" }, p, Modifier.weight(1f))
                    }

                    // 喜神 / 财神 / 福神
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShenCell(Icons.Outlined.Favorite, "喜神", day.positionXi.ifEmpty { "—" }, p, Modifier.weight(1f))
                        ShenCell(Icons.Outlined.Payments, "财神", day.positionCai.ifEmpty { "—" }, p, Modifier.weight(1f))
                        ShenCell(Icons.Outlined.Cottage, "福神", day.positionFu.ifEmpty { "—" }, p, Modifier.weight(1f))
                    }

                    // 宜 / 忌
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YiJiCell("宜", day.yi.ifEmpty { "—" }, p.ok, Modifier.weight(1f), p)
                        YiJiCell("忌", day.ji.ifEmpty { "—" }, p.err, Modifier.weight(1f), p)
                    }

                    // 吉神 / 凶煞 / 彭祖 / 九星
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(horizontal = 2.dp)) {
                        if (day.jiShen.isNotEmpty()) OtherRow("吉神：", day.jiShen, p)
                        if (day.xiongSha.isNotEmpty()) OtherRow("凶煞：", day.xiongSha, p)
                        if (day.pengZu.isNotEmpty()) OtherRow("彭祖：", day.pengZu, p)
                        if (day.nineStar.isNotEmpty()) OtherRow("九星：", day.nineStar, p)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlmanacEventRow(
    event: ScheduleItem,
    onDelete: ((ScheduleItem) -> Unit)?,
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(p.bgGlass2.copy(alpha = 0.55f))
            .border(1.dp, p.divider.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                event.title,
                style = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, color = p.textHi),
            )
            val meta = buildList {
                if (event.timeText.isNotBlank()) add(event.timeText)
                add(event.sourceText)
                if (event.calendar.isNotBlank()) add(event.calendar)
            }.joinToString(" · ")
            Text(
                meta,
                style = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, color = p.textMid),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (event.description.isNotBlank()) {
                Text(
                    event.description,
                    style = TextStyle(fontSize = 11.sp, lineHeight = 17.sp, color = p.textLow),
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onDelete != null && event.canDeleteFromHa) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onDelete(event) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "删除事件",
                    tint = p.err,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@Composable
private fun TagPill(text: String, color: Color, bg: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text,
            style = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = color),
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoCell(label: String, value: String, p: cn.stickykee.nativeapp.ui.theme.Palette, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(p.bgGlass2.copy(alpha = 0.55f))
            .border(1.dp, p.divider.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, color = p.textLow, letterSpacing = 0.4.sp))
        Text(value, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = p.textHi))
    }
}

@Composable
private fun ShenCell(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    name: String,
    pos: String,
    p: cn.stickykee.nativeapp.ui.theme.Palette,
    modifier: Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(p.bgGlass2.copy(alpha = 0.55f))
            .border(1.dp, p.divider.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = null, tint = p.warn, modifier = Modifier.size(18.dp))
        Text(name, style = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = p.textMid))
        Text(pos, style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = p.textHi), maxLines = 1)
    }
}

@Composable
private fun YiJiCell(
    title: String,
    value: String,
    color: Color,
    modifier: Modifier,
    p: cn.stickykee.nativeapp.ui.theme.Palette,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = if (title == "宜") 0.12f else 0.10f))
            .border(1.dp, color.copy(alpha = if (title == "宜") 0.35f else 0.30f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = color))
        Text(value, style = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, color = p.textHi), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun OtherRow(label: String, value: String, p: cn.stickykee.nativeapp.ui.theme.Palette) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = p.textLow))
        Text(value, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, color = p.textMid), modifier = Modifier.weight(1f))
    }
}