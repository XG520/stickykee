package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import cn.stickykee.nativeapp.common.api.GoldQuantCoverageDto
import cn.stickykee.nativeapp.common.api.GoldQuantReportDto
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.util.Locale

/**
 * 量化报告明细卡：把因子检验、跨资产相关性、风险画像、决策依据与报告全文收在一张独立卡片里。
 * 折叠入口放在卡片内容顶层（这一层已验证可稳定响应点击），避免深层嵌套区域点不动。
 */
@Composable
internal fun GoldQuantReportCard(
    report: GoldQuantReportDto?,
    /** 创作者中心发布入口：true=存草稿，false=发布为文章；null 时不显示入口。 */
    onPublish: ((Boolean) -> Unit)? = null,
) {
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GoldQuantReportSection(report, onPublish)
        }
    }
}

/**
 * 全量量化分析报告区块（数据来自服务端 QuantReport，未抽样、无模拟值）。
 * 展示口径：数据覆盖与完整性校验 → 因子有效性检验 → 跨资产相关性 → 风险画像与预期收益 → 决策依据 → 报告全文。
 */
@Composable
internal fun GoldQuantReportSection(
    report: GoldQuantReportDto?,
    onPublish: ((Boolean) -> Unit)? = null,
) {
    val p = LocalPalette.current
    val t = SkType
    var fullOpen by remember { mutableStateOf(false) }
    var showAllFactors by remember { mutableStateOf(false) }

    Text("全量量化分析报告", style = t.rowTitle, color = p.textHi)
    if (report == null) {
        Text("服务端尚未返回完整报告（旧版本接口或仍在计算）", style = t.sub, color = p.textLow)
        return
    }

    // 1) 数据覆盖与完整性
    val integTone = if (report.integrityPassed) p.ok else p.warn
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (report.integrityPassed) "数据完整性 ✓ 全部通过" else "数据完整性 ⚠ 存在未通过项",
            style = t.sub.copy(fontWeight = FontWeight.SemiBold),
            color = integTone,
        )
        Text(
            "${report.integrityChecks.count { it.passed }}/${report.integrityChecks.size} 项",
            style = t.sub,
            color = p.textLow,
        )
    }
    Text(
        String.format(
            Locale.ROOT,
            "样本 %s ~ %s · 共 %d 个交易日（全量未抽样）· 数据源可用 %d / 使用 %d / 缺 %d（覆盖率 %.0f%%）",
            report.sampleFrom, report.sampleTo, report.sampleBars,
            report.availableCount, report.usedCount, report.unavailableCount, report.coveragePct,
        ),
        style = t.sub, color = p.textMid,
    )
    report.integrityChecks.filter { !it.passed }.forEach {
        Text("✗ ${it.name}：${it.detail}", style = t.sub, color = p.warn)
    }
    val okSources = report.coverage.filter { it.status == "ok" && it.used }
    val degradedSources = report.coverage.filter { it.status == "degraded" }
    val missingSources = report.coverage.filter { it.status != "ok" && it.status != "degraded" }
    if (okSources.isNotEmpty()) {
        Text("已纳入：" + okSources.joinToString("、") { it.name.removeSuffix("（盘口）") }, style = t.sub, color = p.textLow)
    }
    degradedSources.forEach { item: GoldQuantCoverageDto ->
        Text("降级使用（后端缓存）：${item.name} · ${item.note}", style = t.sub, color = p.warn)
    }
    missingSources.forEach { item: GoldQuantCoverageDto ->
        Text("未接入/缺失：${item.name} · ${item.note}", style = t.sub, color = p.textLow)
    }

    // 2) 因子有效性检验
    Text("因子有效性检验（全样本 · 未来 5 日收益秩相关）", style = t.label, color = p.textLow)
    if (report.factorSummary.isNotBlank()) Text(report.factorSummary, style = t.sub, color = p.textMid)
    if (report.factorTests.isNotEmpty()) {
        val shown = if (showAllFactors) report.factorTests else report.factorTests.take(5)
        shown.forEach { f ->
            val tone = when (f.verdict) {
                "强有效", "有效" -> p.ok
                "弱有效" -> p.textMid
                "反向" -> p.err
                else -> p.textLow
            }
            Text(
                String.format(
                    Locale.ROOT,
                    "· %s：IC %+.3f · N %d · p %.3f · 判定 %s",
                    f.name, f.ic, f.n, f.pValue, f.verdict,
                ),
                style = t.sub, color = tone,
            )
        }
        // 折叠入口做成 34dp 高的实体芯片（整块可点），避免纯文字小热区在深层嵌套里点不到。
        ReportChip(if (showAllFactors) "收起因子明细 ▲" else "展开全部 ${report.factorTests.size} 个因子 ▼") {
            showAllFactors = !showAllFactors
        }
        if (showAllFactors) {
            Text(
                "口径：|IC|<0.02 判「可忽略」——样本多时 p 值容易显著，但相关性太弱，扣掉手续费后没有可利用价值；「反向」表示显著但与假设方向相反或分块方向不稳定。",
                style = t.sub, color = p.textLow,
            )
        }
    }

    // 3) 相关性
    if (report.corrWithGold.isNotEmpty()) {
        Text("跨资产相关性（日对数收益）", style = t.label, color = p.textLow)
        report.corrWithGold.forEach { c ->
            Text(
                String.format(
                    Locale.ROOT,
                    "· %s：全样本 %.2f · 近 60 日 %.2f · %s",
                    c.label, c.pearson, c.roll60Pearson, c.interpretation,
                ),
                style = t.sub, color = p.textMid,
            )
        }
    }

    // 4) 风险画像
    val rk = report.risk
    Text("风险评估（全样本 ${rk.sampleBars} 个交易日）", style = t.label, color = p.textLow)
    Text(
        String.format(
            Locale.ROOT,
            "年化收益 %+.1f%% · 年化波动 %.1f%% · 风险等级「%s」· 当前波动状态：%s",
            rk.annRetPct, rk.annVolPct, rk.riskLevel.ifBlank { "—" }, rk.volRegime.ifBlank { "—" },
        ),
        style = t.sub, color = p.textMid,
    )
    Text(
        String.format(
            Locale.ROOT,
            "Sharpe %.2f · Sortino %.2f · Calmar %.2f · 偏度 %.2f · 超额峰度 %.2f",
            rk.sharpe, rk.sortino, rk.calmar, rk.skew, rk.excessKurt,
        ),
        style = t.sub, color = p.textMid,
    )
    Text(
        String.format(
            Locale.ROOT,
            "单日 VaR95 %.2f%% / VaR99 %.2f%% · 极端日均亏 CVaR95 %.2f%% / CVaR99 %.2f%% · 最差单日 %.2f%% · 下跌日占比 %.0f%%",
            rk.var95Pct, rk.var99Pct, rk.cvar95Pct, rk.cvar99Pct, rk.worstDayPct, rk.downDayPct,
        ),
        style = t.sub, color = p.textMid,
    )
    Text(
        String.format(
            Locale.ROOT,
            "历史最大回撤 %.1f%%（低点 %s）· 当前回撤 %.1f%% · 近 60 日波动 %.1f%%/年",
            rk.maxDDPct, rk.maxDDUpdate.ifBlank { "—" }, rk.currentDDPct, rk.roll60VolPct,
        ),
        style = t.sub, color = p.warn,
    )
    Text(
        String.format(
            Locale.ROOT,
            "60 日 Beta：BTC %.2f · 原油 %.2f · 白银 %.2f · 汇率 %.2f",
            rk.betaBtc60, rk.betaCrude60, rk.betaSilver60, rk.betaUsdcny60,
        ),
        style = t.sub, color = p.textLow,
    )
    rk.stress.take(3).forEach { s ->
        Text(
            String.format(
                Locale.ROOT,
                "· 压力情景 %s ~ %s 跌 %.1f%%（%d 个交易日，%s）",
                s.peakDate, s.troughDate, s.depthPct, s.declineBars,
                if (s.recovered) "已于 ${s.recoveryDate} 收复" else "尚未收复",
            ),
            style = t.sub, color = p.textMid,
        )
    }

    // 5) 预期收益（块自助法）
    val expect = report.expected.ifEmpty { rk.expected }
    if (expect.isNotEmpty()) {
        Text("预期收益分布（移动块自助法，2000 次重抽样）", style = t.label, color = p.textLow)
        expect.forEach { h ->
            Text(
                String.format(
                    Locale.ROOT,
                    "· %s：中位数 %+.2f%% · 均值 %+.2f%% · 5%%~95%% 分位 %+.2f%% ~ %+.2f%% · 亏损概率 %.1f%%",
                    h.label.ifBlank { "${h.horizonDays} 日" }, h.p50Pct, h.meanPct, h.p05Pct, h.p95Pct, h.probLossPct,
                ),
                style = t.sub, color = p.textMid,
            )
        }
        Text("以上为历史统计分布，不是收益承诺；极端行情下实际结果可能落在 5% 分位之外。", style = t.sub, color = p.textLow)
    }

    // 6) 决策依据与缺口
    if (report.decisionBasis.isNotEmpty()) {
        Text("本轮决策依据", style = t.label, color = p.textLow)
        report.decisionBasis.forEach { Text("· $it", style = t.sub, color = p.textMid) }
    }
    if (report.dataGaps.isNotEmpty()) {
        Text("数据缺口（如实披露）", style = t.label, color = p.textLow)
        report.dataGaps.forEach { Text("◦ $it", style = t.sub, color = p.textLow) }
    }

    // 7) 报告全文：超长正文不再内联撑高卡片，改为独立全屏弹层
    if (report.markdown.isNotBlank()) {
        ReportChip("打开完整量化报告全文（Markdown）") { fullOpen = true }
        if (fullOpen) {
            FullReportDialog(report.markdown, onPublish = onPublish) { fullOpen = false }
        }
    }
}

/**
 * 完整量化报告弹层：正文超长，单独滚动区域 + 分享/复制，避免把卡片撑到几千像素。
 */
@Composable
private fun FullReportDialog(
    markdown: String,
    onPublish: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Sk.surface())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "完整量化分析报告",
                        style = SkType.rowTitle,
                        color = p.textHi,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "关闭 ✕",
                        style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
                        color = p.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Sk.surfaceHigh())
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    Text(markdown, style = SkType.sub, color = p.textMid)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReportChip("分享全文", Modifier.weight(1f)) {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "积存金量化决策分析报告")
                            putExtra(android.content.Intent.EXTRA_TEXT, markdown)
                        }
                        runCatching {
                            ctx.startActivity(android.content.Intent.createChooser(send, "导出量化报告"))
                        }
                    }
                    ReportChip("复制全文", Modifier.weight(1f)) {
                        val copied = runCatching {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("积存金量化分析报告", markdown))
                            cm != null
                        }.getOrDefault(false)
                        android.widget.Toast.makeText(
                            ctx,
                            if (copied) "报告全文已复制到剪贴板" else "复制失败，请改用分享",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                }

                // 创作者中心发布：复用「设置」里保存的平台登录态，正文为服务端最近一期完整报告
                if (onPublish != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReportChip("发布到创作者中心", Modifier.weight(1f)) { onPublish(false) }
                        ReportChip("存为草稿", Modifier.weight(1f)) { onPublish(true) }
                    }
                }
            }
        }
    }
}

/** 报告区统一的折叠/操作芯片：整行可点、带底色，避免纯文字小热区点不到。 */
@Composable
private fun ReportChip(
    text: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier
            .padding(top = 4.dp)
            .clip(CircleShape)
            .background(Sk.surfaceHigh())
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
            color = p.accent,
            modifier = Modifier.weight(1f),
        )
    }
}
