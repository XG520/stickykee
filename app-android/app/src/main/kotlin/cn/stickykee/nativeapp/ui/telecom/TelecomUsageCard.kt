package cn.stickykee.nativeapp.ui.telecom

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/** 桌面话费流量卡：选择手机号账户后自动聚合该组全部传感器。 */
@Composable
fun PresetTelecomUsageCard(
    entity: DisplayEntity?,
    entities: Map<String, DisplayEntity>,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val account = resolveTelecomAccount(entity?.entityId.orEmpty(), entities)

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (account == null) {
            EmptyTelecom(Modifier.fillMaxSize())
            return@Column
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(p.accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.PhoneIphone, null, tint = p.accentInk, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    account.title,
                    style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "话费 · 流量 · 语音",
                    style = t.fontXS.copy(color = p.textMid),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val owed = account.value(TelecomMetric.OWED) ?: 0.0
            Text(
                if (owed > 0.01) "欠费" else "正常",
                style = t.fontXS.copy(
                    color = if (owed > 0.01) p.err else p.ok,
                    fontWeight = FontWeight.SemiBold,
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background((if (owed > 0.01) p.err else p.ok).copy(alpha = 0.12f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }

        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1.05f)) {
                Text("本月话费", style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                val fee = account[TelecomMetric.MONTH_FEE]
                Row(verticalAlignment = Alignment.Bottom) {
                    if (fee.value != null) {
                        Text(
                            "¥",
                            style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                        Text(
                            fee.numberText(),
                            style = t.fontXL.copy(color = p.textHi, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    } else {
                        Text(fee.display, style = t.fontLG.copy(color = p.textMid), maxLines = 1)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("剩余流量", style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                ValueWithUnit(
                    reading = account[TelecomMetric.DATA_AVAILABLE],
                    numberStyle = t.fontLG.copy(color = p.accentInk, fontWeight = FontWeight.Bold),
                    unitStyle = t.fontXS.copy(color = p.textMid),
                )
            }
        }

        UsageBlock(
            label = "流量",
            used = account[TelecomMetric.DATA_USED],
            total = account[TelecomMetric.DATA_TOTAL],
            fraction = account.usageFraction(
                TelecomMetric.DATA_RATIO,
                TelecomMetric.DATA_USED,
                TelecomMetric.DATA_TOTAL,
            ),
            color = p.accentInk,
        )
        UsageBlock(
            label = "语音",
            used = account[TelecomMetric.VOICE_USED],
            total = account[TelecomMetric.VOICE_TOTAL],
            fraction = account.usageFraction(
                TelecomMetric.VOICE_RATIO,
                TelecomMetric.VOICE_USED,
                TelecomMetric.VOICE_TOTAL,
            ),
            color = p.ok,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(p.bgGlass1)
                .padding(vertical = 7.dp),
        ) {
            val bal = account[TelecomMetric.BALANCE]
            FooterStat(
                "账户余额",
                bal.display,
                Modifier.weight(1f),
                valueColor = if (bal.value?.let { it < -0.001 } == true) p.err else p.textHi,
            )
            FooterDivider()
            FooterStat("剩余语音", account[TelecomMetric.VOICE_AVAILABLE].display, Modifier.weight(1f))
            FooterDivider()
            FooterStat("剩余短信", account[TelecomMetric.SMS_AVAILABLE].display, Modifier.weight(1f))
        }
    }
}

@Composable
private fun UsageBlock(
    label: String,
    used: TelecomReading,
    total: TelecomReading,
    fraction: Float?,
    color: Color,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val percent = fraction?.let { "${(it * 100).let { v -> if (v >= 10) String.format("%.1f", v) else String.format("%.2f", v) }}%" }
        ?: if (used.isKnown) "已用 ${used.display}" else "—"
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = t.fontXS.copy(color = p.textMid), modifier = Modifier.weight(1f), maxLines = 1)
            Text(
                if (total.isKnown) "${used.display} / ${total.display}" else used.display,
                style = t.fontXS.copy(color = p.textHi, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            Text(percent, style = t.fontXS.copy(color = color, fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        UsageBar(fraction = fraction ?: 0f, color = color)
    }
}

@Composable
private fun UsageBar(fraction: Float, color: Color) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(50))
            .background(p.bgGlass2),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(5.dp)
                .clip(RoundedCornerShape(50))
                .background(color),
        )
    }
}

/** 负数时标红的余额类指标（账户余额 / 上月结余话费）。 */
private val NEGATIVE_RED_METRICS = setOf(
    TelecomMetric.BALANCE,
    TelecomMetric.LAST_MONTH_BALANCE,
)

@Composable
private fun FooterStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = t.fontXS.copy(color = p.textMid), maxLines = 1)
        Text(
            value,
            style = t.fontXS.copy(color = valueColor ?: p.textHi, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FooterDivider() {
    val p = LocalPalette.current
    Box(Modifier.width(1.dp).height(24.dp).background(p.divider))
}

@Composable
private fun ValueWithUnit(
    reading: TelecomReading,
    numberStyle: androidx.compose.ui.text.TextStyle,
    unitStyle: androidx.compose.ui.text.TextStyle,
) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            if (reading.value != null) reading.numberText() else reading.display,
            style = if (reading.value != null) numberStyle else unitStyle.copy(color = p.textMid),
            maxLines = 1,
        )
        if (reading.value != null && reading.unitText().isNotBlank()) {
            Spacer(Modifier.width(3.dp))
            Text(reading.unitText(), style = unitStyle, modifier = Modifier.padding(bottom = 2.dp), maxLines = 1)
        }
    }
}

@Composable
private fun EmptyTelecom(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.PhoneIphone, null, tint = p.textMid, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        Text("选择话费设备", style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold))
        Text("自动聚合流量、语音与账单", style = t.fontXS.copy(color = p.textMid))
    }
}

@Composable
fun TelecomUsageDetailSheet(
    item: LauncherItem,
    entities: Map<String, DisplayEntity>,
    onDismiss: () -> Unit,
) {
    val account = resolveTelecomAccount(item.entityId, entities)
    GlassSheet(title = account?.title ?: "话费使用", onDismissRequest = onDismiss, scrollableContent = true) {
        if (account == null) {
            EmptyTelecom(Modifier.fillMaxWidth().height(180.dp))
            return@GlassSheet
        }

        val p = LocalPalette.current
        val t = DesignTokens

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile("本月话费", account.display(TelecomMetric.MONTH_FEE), Modifier.weight(1f))
            val bal = account[TelecomMetric.BALANCE]
            KpiTile(
                "账户余额",
                account.display(TelecomMetric.BALANCE),
                Modifier.weight(1f),
                danger = bal.value?.let { it < -0.001 } == true,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile("账户欠费", account.display(TelecomMetric.OWED), Modifier.weight(1f), alert = (account.value(TelecomMetric.OWED) ?: 0.0) > 0.01)
            KpiTile("剩余流量", account.display(TelecomMetric.DATA_AVAILABLE), Modifier.weight(1f))
        }

        DetailProgressCard(
            title = "流量使用",
            fraction = account.usageFraction(TelecomMetric.DATA_RATIO, TelecomMetric.DATA_USED, TelecomMetric.DATA_TOTAL),
            color = p.accentInk,
            primary = "${account.display(TelecomMetric.DATA_USED)} / ${account.display(TelecomMetric.DATA_TOTAL)}",
            footer = listOf(
                "剩余 ${account.display(TelecomMetric.DATA_AVAILABLE)}",
                "超支 ${account.display(TelecomMetric.DATA_EXCEED)}",
                "结转 ${account.display(TelecomMetric.DATA_CARRIED_OVER)}",
            ),
        )
        DetailProgressCard(
            title = "语音使用",
            fraction = account.usageFraction(TelecomMetric.VOICE_RATIO, TelecomMetric.VOICE_USED, TelecomMetric.VOICE_TOTAL),
            color = p.ok,
            primary = "${account.display(TelecomMetric.VOICE_USED)} / ${account.display(TelecomMetric.VOICE_TOTAL)}",
            footer = listOf("剩余 ${account.display(TelecomMetric.VOICE_AVAILABLE)}"),
        )
        DetailProgressCard(
            title = "短信使用",
            fraction = account.usageFraction(TelecomMetric.SMS_RATIO, TelecomMetric.SMS_USED, TelecomMetric.SMS_TOTAL),
            color = p.accent,
            primary = "${account.display(TelecomMetric.SMS_USED)} / ${account.display(TelecomMetric.SMS_TOTAL)}",
            footer = listOf("剩余 ${account.display(TelecomMetric.SMS_AVAILABLE)}"),
        )

        TELECOM_SECTION_ORDER.forEach { section ->
            val metrics = TelecomMetric.values().filter { it.section == section }
            if (metrics.isEmpty()) return@forEach
            Text(
                section,
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = p.accentInk),
                modifier = Modifier.padding(top = 14.dp, bottom = 5.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.bgGlass1),
            ) {
                metrics.forEachIndexed { i, metric ->
                    if (i > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp)
                                .height(1.dp)
                                .background(p.divider),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            metric.label,
                            style = t.fontSM.copy(color = p.textMid),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val reading = account[metric]
                        val negativeRed = metric in NEGATIVE_RED_METRICS &&
                            reading.value?.let { it < -0.001 } == true
                        Text(
                            account.display(metric),
                            style = t.fontSM.copy(
                                color = when {
                                    !reading.isKnown -> p.textMid
                                    negativeRed -> p.err
                                    else -> p.textHi
                                },
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    alert: Boolean = false,
    danger: Boolean = false,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .padding(12.dp),
    ) {
        Text(label, style = t.fontXS.copy(color = p.textMid), maxLines = 1)
        Spacer(Modifier.height(5.dp))
        Text(
            value,
            style = t.fontLG.copy(
                color = if (alert || danger) p.err else p.textHi,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailProgressCard(
    title: String,
    fraction: Float?,
    color: Color,
    primary: String,
    footer: List<String>,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
            Text(
                fraction?.let { "${(it * 100).let { v -> if (v >= 10) String.format("%.1f", v) else String.format("%.2f", v) }}%" } ?: "—",
                style = t.fontSM.copy(color = color, fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(8.dp))
        UsageBar(fraction = fraction ?: 0f, color = color)
        Spacer(Modifier.height(8.dp))
        Text(primary, style = t.fontSM.copy(color = p.textHi), maxLines = 1)
        if (footer.isNotEmpty()) {
            Text(
                footer.joinToString("  ·  "),
                style = t.fontXS.copy(color = p.textMid),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}
