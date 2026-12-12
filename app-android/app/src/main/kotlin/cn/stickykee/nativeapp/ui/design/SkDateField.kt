package cn.stickykee.nativeapp.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 全应用统一的日期格式（与后端 / Web 端一致）：只存日期，不带时刻 */
private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

/**
 * 日期选择框：**只选不打字**。
 *
 * 之前各处日期都是普通输入框，要求用户自己敲 `2026-12-12` —— 键盘切数字/横线、
 * 少一位、写成 `2026-1-5` 都要靠服务端报错才发现。这里改成点开系统日历选：
 *  - 外观与 [SkField] 同一套（微标签 + 柔光底槽 + 主题圆角），嵌在任何页面都不突兀；
 *  - 点击整行弹出 Material3 日历，确定后回写 `yyyy-MM-dd`；
 *  - [optional] = true 时右侧多一个清除键（过期日、筛选区间这类可留空的字段）。
 *
 * 日期的「天」用 UTC 换算与 DatePicker 的毫秒互转，避免时区偏移导致差一天。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkDateField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "选择日期",
    optional: Boolean = false,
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
                .height(52.dp)
                .clip(Sk.shape(Sk.radiusField))
                .background(Sk.fieldSurface())
                .skPressable(enabled = enabled, scaleTo = 0.99f, onClick = { open = true })
                .padding(horizontal = 16.dp),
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
            if (value.isNotBlank() && optional) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(Sk.shape(14.dp))
                        .skPressable(scaleTo = 0.88f, onClick = { onValueChange("") }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "清除日期", tint = p.textLow, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                imageVector = Icons.Outlined.CalendarMonth,
                contentDescription = null,
                tint = p.textMid,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    if (open) {
        val initial = parseIsoDate(value) ?: LocalDate.now()
        val state = rememberDatePickerState(initialSelectedDateMillis = dateToUtcMillis(initial))
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { onValueChange(fromUtcMillis(it)) }
                        open = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text("取消") }
            },
        ) {
            // showModeToggle = false：只有日历视图，不提供「手动输入」入口
            DatePicker(state = state, showModeToggle = false)
        }
    }
}

/** 宽松解析：只认 yyyy-MM-dd，解析失败返回 null（旧数据/空值都走默认今天） */
internal fun parseIsoDate(raw: String): LocalDate? =
    runCatching { LocalDate.parse(raw.trim().take(10), ISO_DATE) }.getOrNull()

internal fun dateToUtcMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun fromUtcMillis(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().format(ISO_DATE)
