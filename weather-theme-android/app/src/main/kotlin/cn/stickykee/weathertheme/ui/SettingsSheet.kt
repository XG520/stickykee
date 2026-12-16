package cn.stickykee.weathertheme.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.weathertheme.data.ThemeSettings
import cn.stickykee.weathertheme.data.WeatherSnapshot
import cn.stickykee.weathertheme.theme.ThemeOverride
import cn.stickykee.weathertheme.theme.ThemeSpec
import cn.stickykee.weathertheme.theme.TimePeriod
import cn.stickykee.weathertheme.theme.WeatherCondition
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherSettingsSheet(
    settings: ThemeSettings,
    currentTheme: ThemeSpec,
    snapshot: WeatherSnapshot?,
    refreshing: Boolean,
    message: String,
    hasLocationPermission: Boolean,
    onAutoChange: (Boolean) -> Unit,
    onSelectOverride: (ThemeOverride) -> Unit,
    onRefresh: () -> Unit,
    onRequestLocation: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeOverride = settings.override ?: ThemeOverride(currentTheme.condition, currentTheme.period)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF2131A2B),
        contentColor = Color.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 18.dp, bottom = 26.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("主题与天气设置", style = TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "42 套主题 = 7 种天气 × 6 个时段，全部由矢量动画实时绘制",
                        style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动跟随天气与时间", style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                    Text(
                        "默认模式：按实时天气代码与当前时段自动匹配主题",
                        style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp),
                    )
                }
                Switch(
                    checked = settings.auto,
                    onCheckedChange = onAutoChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0B1220),
                        checkedTrackColor = Color(0xFF9FD4FF),
                        uncheckedThumbColor = Color(0xFFB7C4DA),
                        uncheckedTrackColor = Color(0xFF2B3550),
                    ),
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
            Spacer(Modifier.height(12.dp))

            Text("手动主题 · 天气类型", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WeatherCondition.entries.forEach { condition ->
                    val selected = !settings.auto && activeOverride.condition == condition
                    ChoiceChip(
                        text = condition.label,
                        selected = selected,
                        onClick = {
                            onSelectOverride(ThemeOverride(condition, activeOverride.period))
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("手动主题 · 时间段", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TimePeriod.entries.forEach { period ->
                    val selected = !settings.auto && activeOverride.period == period
                    ChoiceChip(
                        text = period.label,
                        selected = selected,
                        onClick = {
                            onSelectOverride(ThemeOverride(activeOverride.condition, period))
                        },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 52.dp, height = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(currentTheme.palette.skyTop),
                                    Color(currentTheme.palette.skyMid),
                                    Color(currentTheme.palette.skyBottom),
                                ),
                            ),
                        ),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${currentTheme.title}（${if (settings.auto) "自动" else "手动"}）",
                        style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    )
                    val elements = buildList {
                        if (currentTheme.cloudAmount > 0.4f) add("云层")
                        if (currentTheme.precipitation.name != "NONE") add(if (currentTheme.precipitation.name == "SNOW") "飘雪" else "降雨")
                        if (currentTheme.fogAmount > 0.3f) add("雾带")
                        if (currentTheme.starAmount > 0.05f) add("星空")
                        if (currentTheme.lightning) add("闪电")
                        add(if (currentTheme.orbKind.name == "MOON") "月亮" else "太阳")
                    }
                    Text(
                        text = "场景元素：" + elements.joinToString(" / "),
                        style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp),
                    )
                    Text(
                        text = if (currentTheme.lowEnd) "性能档：低端机粒子减半" else "性能档：标准粒子",
                        style = TextStyle(color = Color.White.copy(alpha = 0.50f), fontSize = 10.sp),
                    )
                }
            }
            if (!settings.auto) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { onAutoChange(true) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFCDE7FF)),
                ) {
                    Text("恢复自动跟随模式")
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
            Spacer(Modifier.height(12.dp))

            Text("实时天气", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp))
            Spacer(Modifier.height(6.dp))
            val snap = snapshot
            if (snap != null) {
                Text(
                    text = "${snap.placeName.ifBlank { "当前位置" }}  ·  ${snap.temperature.toInt()}°  ${WeatherCondition.detailLabel(snap.weatherCode)}",
                    style = TextStyle(color = Color.White, fontSize = 13.sp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = String.format(Locale.US, "坐标 %.4f, %.4f  ·  更新时间 %s", snap.latitude, snap.longitude, formatTime(snap.updatedAtMillis)),
                    style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "刷新周期：每 30 分钟自动刷新（前台 + 后台闹钟）",
                    style = TextStyle(color = Color.White.copy(alpha = 0.50f), fontSize = 11.sp),
                )
            } else {
                Text(
                    text = "暂无天气数据，请检查网络后点击刷新",
                    style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp),
                )
            }
            if (message.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = message,
                    style = TextStyle(color = Color(0xFF9FD4FF), fontSize = 11.sp),
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onRefresh,
                    enabled = !refreshing,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF9FD4FF),
                        contentColor = Color(0xFF0B1220),
                    ),
                ) {
                    Text(if (refreshing) "刷新中…" else "立即刷新天气")
                }
                if (!hasLocationPermission) {
                    OutlinedButton(
                        onClick = onRequestLocation,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    ) {
                        Text("授权定位")
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFF9FD4FF) else Color.White.copy(alpha = 0.10f))
            .then(
                if (selected) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50)),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(
                color = if (selected) Color(0xFF0B1220) else Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

private fun formatTime(millis: Long): String =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
        .let { String.format(Locale.US, "%02d-%02d %02d:%02d", it.monthValue, it.dayOfMonth, it.hour, it.minute) }
