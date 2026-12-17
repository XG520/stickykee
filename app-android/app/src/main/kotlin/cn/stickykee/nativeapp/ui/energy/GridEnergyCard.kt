package cn.stickykee.nativeapp.ui.energy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import kotlin.math.max

/**
 * 桌面预设「国家电网能源」卡片（4×3）：
 * - 只绑定一个国家电网设备（账户锚点实体），自动聚合该账户下全部 sgcc_power 传感器；
 * - 顶部展示核心账单指标，下方展示本月分时电量柱状图（尖峰/峰/平/谷）；
 * - 点击卡片由桌面层打开 [GridEnergyDetailSheet] 查看分时图表、历史趋势与全部 20 项数据。
 */
@Composable
fun PresetGridEnergyCard(
    entity: DisplayEntity?,
    entities: Map<String, DisplayEntity>,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = RoundedCornerShape(radius)
    val bg = wv.bg ?: p.accentPale
    val bgEnd = wv.bg ?: p.bgGlass2
    val text = wv.text ?: p.textHi
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.72f)
    val accent = wv.accent ?: p.accentInk

    val account = remember(entity?.entityId, entities) {
        entity?.let { resolveGridEnergy(it.entityId, entities) }
            ?: if (entity == null) gridEnergyAccounts(entities).firstOrNull() else null
    }

    if (account == null) {
        Column(
            modifier = modifier
                .clip(shape)
                .background(Brush.linearGradient(listOf(bg, bgEnd)), shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Bolt, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Text(
                "国家电网能源",
                style = t.fontMD.copy(fontWeight = FontWeight.SemiBold, color = text),
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                if (entity == null) "选择国家电网设备后显示账单与图表" else "未找到该账户的传感器，长按卡片可更换绑定",
                style = t.fontXS.copy(color = sub),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        return
    }

    val monthUsage = account[GridMetric.MONTH_USAGE]
    val yearUsage = account[GridMetric.YEAR_USAGE]
    val balance = account[GridMetric.ACCOUNT_BALANCE]
    val yearCharge = account[GridMetric.YEAR_CHARGE]
    val monthCost = account[GridMetric.MONTH_COST]
    val primaryMetric = if (monthUsage.numeric > 0.0) GridMetric.MONTH_USAGE else GridMetric.YEAR_USAGE
    val primary = account[primaryMetric]
    val secondaryItems = buildList {
        add("本年累计电费" to yearCharge.display)
        if (primaryMetric == GridMetric.YEAR_USAGE) {
            add("本月用电量" to monthUsage.display)
        } else {
            add("本年累计电量" to yearUsage.display)
        }
        add("本月电费" to monthCost.display)
    }

    val monthVals = MONTH_BREAKDOWN_METRICS.map { account[it].numeric }
    val dailyVals = DAILY_BREAKDOWN_METRICS.map { account[it].numeric }
    val showDaily = monthVals.sum() <= 0.0 && dailyVals.sum() > 0.0
    val chartMetrics = if (showDaily) DAILY_BREAKDOWN_METRICS else MONTH_BREAKDOWN_METRICS
    val chartVals = (if (showDaily) dailyVals else monthVals).map { max(0.0, it).toFloat() }
    val chartTotal = chartVals.sumOf { it.toDouble() }
    val colors = listOf(p.err, p.warn, accent, p.ok)
    val stale = account.staleDays
    val badgeText = when {
        balance.value != null && balance.numeric < 0 -> "欠费风险"
        stale != null && stale > 0 -> "滞后 ${stale} 天"
        else -> "已更新"
    }
    val badgeColor = when {
        balance.value != null && balance.numeric < 0 -> p.err
        stale != null && stale > 0 -> p.warn
        else -> accent
    }

    BoxWithConstraints(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape),
    ) {
        // 4×3 卡在不同网格预设（4×6 / 4×7 / 5×9）下行高不同，按实际高度收紧留白与图表高度
        val tight = maxHeight < 300.dp
        val tiny = maxHeight < 235.dp
        val padV = if (tight) 7.dp else 10.dp
        val chartH = when {
            tiny -> 32.dp
            tight -> 52.dp
            else -> 68.dp
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 13.dp, vertical = padV),
        ) {
        // 头部：图标 + 账户名 + 尾号 + 状态
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Bolt, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            }
            Text(
                account.title,
                style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = text),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "尾号 ${account.accountSuffix}",
                style = t.fontXS.copy(color = sub),
                maxLines = 1,
            )
            Text(
                badgeText,
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = badgeColor),
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        // 主指标：本月有量显示本月，否则显示本年累计电量；右侧账户余额
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = if (tight) 4.dp else 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    primary.metric.label,
                    style = t.fontXS.copy(color = sub),
                    maxLines = 1,
                )
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 1.dp)) {
                    Text(
                        primary.numberText(),
                        style = t.fontXL.copy(fontWeight = FontWeight.SemiBold, color = text),
                        maxLines = 1,
                    )
                    Text(
                        "kWh",
                        style = t.fontXS.copy(color = sub),
                        maxLines = 1,
                        modifier = Modifier.padding(start = 3.dp, bottom = 3.dp),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "账户余额",
                    style = t.fontXS.copy(color = sub),
                    maxLines = 1,
                )
                Text(
                    balance.display,
                    style = t.fontXL.copy(fontWeight = FontWeight.SemiBold, color = if (balance.numeric < 0) p.err else accent),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }

        // 次级指标条（极矮卡片下省略，核心指标已在主行展示）
        if (!tiny) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = if (tight) 3.dp else 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                secondaryItems.forEach { (label, value) ->
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, style = t.fontXS.copy(color = sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            value,
                            style = t.fontXS.copy(fontWeight = FontWeight.Medium, color = text),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
            }
        }

        // 图表标题
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = if (tight) 5.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (showDaily) "昨日分时电量" else "本月分时电量",
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = text),
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Text(
                "合计 ${formatKwh(chartTotal)}",
                style = t.fontXS.copy(color = sub),
                maxLines = 1,
            )
        }

        // 分时柱状图
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 3.dp)
                .height(chartH),
        ) {
            GridBreakdownBars(
                values = chartVals,
                colors = colors,
                gridColor = sub,
                modifier = Modifier.fillMaxSize(),
            )
            if (chartTotal <= 0.0) {
                Text(
                    "暂无分时用电记录",
                    style = t.fontXS.copy(color = sub),
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        // 图例 + 数值
        if (!tiny) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GRID_BREAKDOWN_LABELS.forEachIndexed { i, label ->
                    val metric = chartMetrics[i]
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(colors[i]))
                            Text(label, style = t.fontXS.copy(color = sub), maxLines = 1)
                        }
                        Text(
                            account[metric].numberText(),
                            style = t.fontXS.copy(fontWeight = FontWeight.Medium, color = text),
                            maxLines = 1,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
            }
        }

        // 底部提示
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = if (tight) 2.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "更新 ${account.updatedTime} · ${account.sensorCount} 项数据",
                style = t.fontXS.copy(color = sub, letterSpacing = 0.2.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "点击看图表 ›",
                style = t.fontXS.copy(color = accent, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
        }
        }
    }
}

private fun formatKwh(v: Double): String = String.format(java.util.Locale.US, "%.2f kWh", v)

/** 卡片内迷你分时柱状图（无手势，避免拦截桌面卡片的点击/长按）。 */
@Composable
private fun GridBreakdownBars(
    values: List<Float>,
    colors: List<Color>,
    gridColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val padX = 2.dp.toPx()
        val padY = 4.dp.toPx()
        val w = size.width - padX * 2
        val h = size.height - padY * 2
        // 背景网格
        for (g in 0..2) {
            val y = padY + h * g / 2f
            drawLine(gridColor.copy(alpha = 0.12f), Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1f)
        }
        val n = values.size
        val slot = w / n
        val barW = (slot * 0.42f).coerceIn(8.dp.toPx(), 24.dp.toPx())
        val maxV = values.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        val zeroY = size.height - padY
        val minH = 3.dp.toPx()
        values.forEachIndexed { i, v ->
            val cx = padX + slot * (i + 0.5f)
            val frac = if (maxV > 0f) (v / maxV).coerceIn(0f, 1f) else 0f
            val barH = max(minH, frac * h)
            val top = zeroY - barH
            val c = colors.getOrElse(i) { gridColor }
            drawRoundRect(
                color = if (v > 0f) c.copy(alpha = 0.9f) else gridColor.copy(alpha = 0.28f),
                topLeft = Offset(cx - barW / 2f, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2.2f, barW / 2.2f),
            )
        }
    }
}