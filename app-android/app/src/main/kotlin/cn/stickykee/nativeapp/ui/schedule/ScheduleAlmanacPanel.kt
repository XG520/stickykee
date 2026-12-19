package cn.stickykee.nativeapp.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.ScheduleItem
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.launcher.AlmanacDetailDialog
import cn.stickykee.nativeapp.ui.launcher.AlmanacStore
import cn.stickykee.nativeapp.ui.launcher.AlmanacTables
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.time.LocalDate
import java.time.YearMonth

/**
 * 节假日 / 黄历月历视图。
 * 本地 almanac 资产提供农历、节气、宜忌；HA 订阅事件作为日期标记和详情补充。
 */
@Composable
fun ScheduleAlmanacPanel(
    events: List<ScheduleItem>,
    onDeleteEvent: (ScheduleItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val data = remember(context) { AlmanacStore.get(context) }
    val today = remember { LocalDate.now() }
    var viewMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var selectedDate by remember { mutableStateOf<LocalDate?>(null) }
    val eventsByDate = remember(events) { events.groupBy { it.date } }

    val p = LocalPalette.current
    val t = DesignTokens
    val almanacData = data

    if (almanacData == null) {
        SkSurface(modifier = modifier.fillMaxWidth()) {
            Text("黄历数据暂不可用", style = cn.stickykee.nativeapp.ui.design.SkType.body, color = p.textMid)
        }
        return
    }

    SkSurface(modifier = modifier.fillMaxWidth()) {
        val minMonth = remember(almanacData) { YearMonth.from(almanacData.minDate) }
        val maxMonth = remember(almanacData) { YearMonth.from(almanacData.maxDate) }

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScheduleMonthNavButton(
                    icon = Icons.Outlined.ChevronLeft,
                    description = "上一月",
                    enabled = viewMonth > minMonth,
                    onClick = { viewMonth = viewMonth.minusMonths(1) },
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "${viewMonth.year}年${viewMonth.monthValue}月",
                        color = p.textHi,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "点击日期查看节假日与黄历详情",
                        color = p.textLow,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ScheduleMonthNavButton(
                    icon = Icons.Outlined.ChevronRight,
                    description = "下一月",
                    enabled = viewMonth < maxMonth,
                    onClick = { viewMonth = viewMonth.plusMonths(1) },
                )
            }

            Spacer(Modifier.height(t.space2))
            Row(Modifier.fillMaxWidth()) {
                AlmanacTables.WEEK_CN.forEach { week ->
                    Text(
                        text = week,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        color = p.textLow,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(336.dp),
            ) {
                val firstDow = LocalDate.of(viewMonth.year, viewMonth.monthValue, 1).dayOfWeek.value % 7
                val daysInMonth = viewMonth.lengthOfMonth()
                for (rowIndex in 0 until 6) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        for (columnIndex in 0 until 7) {
                            val dayNumber = rowIndex * 7 + columnIndex - firstDow + 1
                            val inMonth = dayNumber in 1..daysInMonth
                            val date = if (inMonth) {
                                LocalDate.of(viewMonth.year, viewMonth.monthValue, dayNumber)
                            } else {
                                null
                            }
                            val almanacDay = date?.let { almanacData.day(it) }
                            ScheduleMonthCell(
                                date = date,
                                inMonth = inMonth,
                                isToday = date == today,
                                isSelected = date != null && date == selectedDate,
                                lunarText = when {
                                    almanacDay == null -> ""
                                    almanacDay.solarTerm.isNotBlank() -> almanacDay.solarTerm
                                    almanacDay.lunarDay == 1 -> almanacDay.lunarMonthText
                                    else -> almanacDay.lunarDayCn
                                },
                                hasHaEvents = date != null &&
                                    eventsByDate[date.toString()].isNullOrEmpty().not(),
                                onClick = { if (date != null) selectedDate = date },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(2.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    val opened = selectedDate
    val almanacDay = opened?.let { almanacData.day(it) }
    if (opened != null && almanacDay != null) {
        AlmanacDetailDialog(
            date = opened,
            day = almanacDay,
            events = eventsByDate[opened.toString()].orEmpty(),
            onDismiss = { selectedDate = null },
            onGoToday = {
                viewMonth = YearMonth.from(today)
                selectedDate = today
            },
            onDeleteEvent = { event ->
                // 先关闭黄历详情层，避免删除确认 Dialog 被详情层压住。
                selectedDate = null
                onDeleteEvent(event)
            },
        )
    }
}

@Composable
private fun ScheduleMonthNavButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = p.textMid.copy(alpha = if (enabled) 1f else 0.3f),
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun ScheduleMonthCell(
    date: LocalDate?,
    inMonth: Boolean,
    isToday: Boolean,
    isSelected: Boolean,
    lunarText: String,
    hasHaEvents: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!inMonth || date == null) {
        Spacer(modifier)
        return
    }

    val p = LocalPalette.current
    val shape = RoundedCornerShape(10.dp)
    val background = when {
        isSelected -> p.accent.copy(alpha = 0.20f)
        isToday -> p.accent.copy(alpha = 0.11f)
        else -> androidx.compose.ui.graphics.Color.Transparent
    }
    val borderColor = when {
        isSelected || isToday -> p.accent.copy(alpha = if (isSelected) 0.72f else 0.42f)
        else -> androidx.compose.ui.graphics.Color.Transparent
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(background, shape)
            .border(1.dp, borderColor, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                color = if (isToday || isSelected) p.accent else p.textHi,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = lunarText,
                color = when {
                    isToday || isSelected -> p.accent
                    lunarText.length > 2 -> p.accent.copy(alpha = 0.82f)
                    else -> p.textLow
                },
                fontSize = 9.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
            )
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(if (hasHaEvents) p.err else androidx.compose.ui.graphics.Color.Transparent),
            )
        }
    }
}
