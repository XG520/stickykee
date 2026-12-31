package cn.stickykee.nativeapp.ui.mining

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.GoldQuantDto
import cn.stickykee.nativeapp.common.api.JdAccountDto
import cn.stickykee.nativeapp.common.api.MarketApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

// ---------------------------------------------------------------- 概览入口

/**
 * 概览页的分区入口：一行一个入口，右侧带最新摘要，点进二级页看细节。
 * 概览不再把分析/交易/持仓三块内容直接铺开，一屏只留「行情 + 图表 + 三个入口」。
 */
@Composable
internal fun WatchPaneEntries(
    quant: GoldQuantDto?,
    quantLoading: Boolean,
    acc: JdAccountDto?,
    accLoading: Boolean,
    snap: HaGoldSnapshot?,
    onOpen: (WatchPane) -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(contentPadding = PaddingValues(vertical = 4.dp)) {
        PaneEntryRow(
            label = "分析",
            title = "分析结论",
            subtitle = when {
                quantLoading && quant == null -> "模型正在计算…"
                quant != null -> buildString {
                    append(quant.decision.action.ifBlank { "已生成结论" })
                    append(" · 评分 ")
                    append(quant.decision.score)
                    append('/')
                    append(quant.decision.scoreMax)
                    if (quant.decision.positionCapPct > 0) {
                        append(" · 仓位上限 ")
                        append(pct2(quant.decision.positionCapPct))
                    }
                }

                else -> "量化评分、关键价位、AI 盘面解读"
            },
            tone = p.accentInk,
            onClick = { onOpen(WatchPane.Analysis) },
        )
        PaneEntryRow(
            label = "交易",
            title = "交易记录",
            subtitle = when {
                accLoading && acc == null -> "正在读取京东交易记录…"
                acc != null && (acc.totalBuyGram > 0 || acc.totalSellGram > 0) ->
                    "累计买入 ${fmtGram(acc.totalBuyGram)} 克 · 卖出 ${fmtGram(acc.totalSellGram)} 克"

                else -> "逐笔买入卖出流水与 FIFO 已实现盈亏"
            },
            tone = p.info,
            onClick = { onOpen(WatchPane.Trades) },
        )
        PaneEntryRow(
            label = "持仓",
            title = "持仓明细",
            subtitle = when {
                accLoading && acc == null -> "正在读取持仓…"
                acc != null && acc.totalGram > 0 -> buildString {
                    append("持仓 ")
                    append(fmtGram(acc.totalGram))
                    append(" 克 · 成本 ")
                    append(fmtPrice(acc.avgCostPrice))
                    append(" 元/克")
                    if (acc.floatingPnl != 0.0) {
                        append(" · 浮盈 ")
                        append(fmtPct(acc.floatingPnlRate))
                    }
                }

                snap?.hasHoldings == true -> "本地填写的持仓参考与浮盈"
                else -> "账户资产、持仓明细与成本均价"
            },
            tone = p.warn,
            onClick = { onOpen(WatchPane.Holdings) },
        )
    }
}

@Composable
private fun PaneEntryRow(
    label: String,
    title: String,
    subtitle: String,
    tone: Color,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .size(38.dp)
                .background(tone.copy(alpha = 0.14f), CircleShape),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = t.sub.copy(fontWeight = FontWeight.SemiBold), color = tone)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = t.rowTitle, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = t.sub, color = p.textLow, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("›", style = t.title, color = p.textLow)
    }
}

// ---------------------------------------------------------------- 二级页外壳

/**
 * 实盘看盘的详情二级页：复用同一个 [MarketWatchSection]，只切换分区，
 * 数据来自 [MiningSession] 的内存快照，所以进来立即有画面，后台继续按 3 秒刷新。
 */
@Composable
fun GoldWatchDetailScreen(
    pane: WatchPane,
    marketApi: MarketApi,
    entityApi: EntityApi,
    entities: Map<String, DisplayEntity>,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val scroll = rememberScrollState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 分块导出：控制器由本页持有，分析结论里每一块自己登记（ExportableBlock），
    // 导出时回读该块图层的绘制内容，图上内容与界面完全一致。
    val capture = remember { BlockCaptureController() }
    var exportOpen by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val pageBgArgb = p.bgBase.toArgb()

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    // 整份文档（.docx）：沿用原有数据口径，一次导出所有章节。
    fun exportDoc() {
        val snap = MiningSession.haSnap.value
        val quant = MiningSession.quantRes.value
        if (snap == null && quant == null) {
            toast("暂无可导出的分析内容，请稍候重试")
            return
        }
        val acc = MiningSession.jdAcc.value
        val ai = snap?.market?.ai?.takeIf { it.status == "done" }?.analysis
            ?: MiningSession.lastAnalysis.value.takeIf {
                MiningSession.lastAnalysisFor.value == "${HA_GOLD_SYMBOL}|${snap?.market?.interval}"
            }
        exportBusy = DOC_BUSY
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val blocks = buildGoldAnalysisDoc(now, snap, quant, acc, ai)
                    val bytes = buildDocx(blocks)
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(now))
                    saveDocxToDownloads(context, analysisDocFileName(stamp), bytes)
                }.getOrDefault("")
            }
            exportBusy = ""
            if (saved.isBlank()) toast("导出失败：无法写入文档") else toast("已导出文档：$saved")
        }
    }

    // 图片导出：block 为空表示全部块合成一张长图。
    fun exportImage(block: BlockImageEntry?) {
        val padPx = with(density) { 12.dp.roundToPx() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        exportBusy = block?.title ?: ALL_BUSY
        // 图片来自页面自身的绘制：先收起弹层，避免遮罩盖住要截的块
        exportOpen = false
        scope.launch {
            delay(320)
            val res = runCatching {
                if (block == null) {
                    exportAllBlocksImage(context, capture, pageBgArgb, padPx, padPx, stamp)
                } else {
                    exportBlockImage(context, capture, block, pageBgArgb, padPx, stamp)
                }
            }.getOrNull()
            exportBusy = ""
            if (res == null) {
                toast("导出失败：图片未能生成，请稍后重试")
            } else {
                toast("已保存 ${res.width}×${res.height} 图片：${res.path}")
            }
        }
    }

    CompositionLocalProvider(LocalBlockCapture provides capture) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .skGlow(p.accentInk)
            .statusBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Sk.pageH, vertical = 6.dp),
        ) {
            Text(
                "‹ 实盘看盘",
                style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                color = p.accentInk,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Text(pane.title, style = t.rowTitle, color = p.textHi, modifier = Modifier.align(Alignment.Center))
            if (pane == WatchPane.Analysis) {
                Text(
                    if (exportBusy.isNotBlank()) "导出中…" else "导出",
                    style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                    color = if (exportBusy.isNotBlank()) p.textLow else p.accentInk,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = exportBusy.isBlank()) {
                            if (exportBusy.isNotBlank()) return@clickable
                            exportOpen = true
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = Sk.pageH)
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 一行价格条：够对照价位，又不把屏让给重复的行情卡。
            ExportableBlock(key = "price", title = "行情条") { WatchPriceStrip() }
            if (pane == WatchPane.Analysis) {
                ExportableBlock(key = "plain", title = "大白话解读") {
                    PlainTalkCard(
                        snap = MiningSession.haSnap.value,
                        quant = MiningSession.quantRes.value,
                        acc = MiningSession.jdAcc.value,
                    )
                }
            }
            MarketWatchSection(
                marketApi = marketApi,
                entityApi = entityApi,
                entities = entities,
                scrollState = scroll,
                pane = pane,
            )
        }
    }
    }
    // 导出弹层：整份文档 / 全部块长图 / 单块存图，一个入口收拢。
    if (exportOpen) {
        Dialog(
            onDismissRequest = { if (exportBusy.isBlank()) exportOpen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = false,
            ),
        ) {
            AnalysisExportSheet(
                controller = capture,
                busy = exportBusy,
                onDismiss = { if (exportBusy.isBlank()) exportOpen = false },
                onExportDoc = { exportDoc() },
                onExportAll = { exportImage(null) },
                onExportBlock = { entry -> exportImage(entry) },
            )
        }
    }
}

/** 二级页顶部的紧凑价格条：现价、涨跌、数据时间。 */
@Composable
private fun WatchPriceStrip() {
    val p = LocalPalette.current
    val t = SkType
    val snap = MiningSession.haSnap.value
    val state = MiningSession.marketState.value
    val price = snap?.price ?: state?.price ?: 0.0
    val change = snap?.changeAmount
    // 积存金用昨收推算涨跌幅（口径与概览页一致），数字资产市场品种直接用接口给的 24h 涨跌幅。
    val changePct = snap?.prevClose?.takeIf { it > 0 }?.let { (price / it - 1) * 100 }
        ?: state?.change24hPct
    if (price <= 0) return
    val upTone = if ((change ?: changePct ?: 0.0) >= 0) p.err else p.ok
    val updatedAt = MiningSession.marketUpdatedAt.value
    SkSurface(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (snap != null) "京东黄金·积存金" else (state?.symbol ?: ""),
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("${fmtPrice(price)} 元/克", style = t.rowTitle, color = p.textHi)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    buildString {
                        if (change != null) append(if (change >= 0) "+" else "").append(fmtPrice(change))
                        if (changePct != null) {
                            if (change != null) append("  ")
                            append(fmtPct(changePct))
                        }
                    }.ifBlank { "—" },
                    style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                    color = upTone,
                )
                Text(
                    if (updatedAt > 0) "更新 ${fmtTime(updatedAt, "HH:mm:ss")}" else "实时",
                    style = t.sub,
                    color = p.textLow,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 大白话解读

/**
 * 把量化字段翻译成日常说法：价位、趋势、建议、溢价、操作纪律各一句。
 * 口径全部来自服务端返回值与账户接口原值，不引入新的估算。
 */
internal fun plainTalkLines(
    snap: HaGoldSnapshot?,
    quant: GoldQuantDto?,
    acc: JdAccountDto?,
): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    val price = snap?.price ?: quant?.goldPrice ?: 0.0
    val cost = snap?.costPrice?.takeIf { it > 0 } ?: acc?.avgCostPrice?.takeIf { it > 0 }
    val gram = snap?.holdingsGrams?.takeIf { it > 0 } ?: acc?.totalGram?.takeIf { it > 0 }

    if (price > 0) {
        out += if (gram != null && cost != null) {
            val pnl = gram * (price - cost)
            "价位" to buildString {
                append("现在 ")
                append(fmtPrice(price))
                append(" 元/克，你持有 ")
                append(fmtGram(gram))
                append(" 克、成本 ")
                append(fmtPrice(cost))
                append("，账面")
                append(if (pnl >= 0) "浮盈 " else "浮亏 ")
                append(fmtCompact(abs(pnl)))
                append(" 元（")
                append(fmtPct((price / cost - 1) * 100))
                append("）。")
            }
        } else {
            "价位" to "现在 ${fmtPrice(price)} 元/克；还没填写持仓克重与成本，所以只做行情判断。"
        }
    }

    quant?.let { q ->
        if (q.ema20 > 0 && q.ema50 > 0) {
            val structure = when {
                price > q.ema20 && q.ema20 >= q.ema50 -> "价格在 20 日与 50 日均线之上，短期是偏强结构"
                price < q.ema20 && q.ema20 <= q.ema50 -> "价格在 20 日与 50 日均线之下，短期偏弱"
                else -> "均线与价格互相缠绕，方向还不明确"
            }
            val rsi = when {
                q.rsi14 >= 70 -> "RSI ${num1(q.rsi14)} 偏热，这个位置追进去容易买在短顶"
                q.rsi14 <= 30 -> "RSI ${num1(q.rsi14)} 偏冷，容易出现反弹但需要确认"
                else -> "RSI ${num1(q.rsi14)} 在中性区，没有明显超买超卖"
            }
            out += "趋势" to "$structure；$rsi。"
        }
        val d = q.decision
        if (d.action.isNotBlank()) {
            out += "建议" to buildString {
                append("模型给的结论是「")
                append(d.action)
                append("」，评分 ")
                append(d.score)
                append('/')
                append(d.scoreMax)
                if (d.positionCapPct > 0) {
                    append("，仓位上限 ")
                    append(pct2(d.positionCapPct))
                }
                if (d.buyZoneLow > 0 && d.buyZoneHigh > 0) {
                    append("，想加仓的参考区间 ")
                    append(fmtPrice(d.buyZoneLow))
                    append('~')
                    append(fmtPrice(d.buyZoneHigh))
                }
                if (d.stopLoss > 0) {
                    append("，跌破 ")
                    append(fmtPrice(d.stopLoss))
                    append(" 视为判断失效")
                }
                append('。')
            }
        }
        if (q.premiumCnyG != 0.0) {
            out += "溢价" to buildString {
                append("京东金价比国际金")
                append(if (q.premiumCnyG > 0) "贵 " else "便宜 ")
                append(fmtPrice(abs(q.premiumCnyG)))
                append(" 元/克，")
                append(
                    when {
                        q.premiumCnyG > 3 -> "溢价偏高，同样的钱可以等它回落到正常水平再买。"
                        q.premiumCnyG < -3 -> "折价明显，比照国际金更便宜，但便宜不等于见底，仍要跟趋势走。"
                        else -> "在正常范围内，不必为这点价差纠结。"
                    },
                )
            }
        }
        // 跨市场与盘口：把「盘口供需 / 期货基差 / ETF 渠道关系」翻成一句话，
        // 修正改变结论时明确说明技术面原本是什么、为什么变了。
        val ctx = q.marketContext
        if (ctx != null && ctx.available) {
            val parts = mutableListOf<String>()
            ctx.book?.let { b ->
                parts += String.format(
                    Locale.ROOT, "盘口%s（近档买 %.2f 克 / 卖 %.2f 克%s）",
                    b.biasText.ifBlank { "—" }, b.buyNear, b.sellNear,
                    if (b.cached) "，后端缓存" else "",
                )
            }
            ctx.basis?.takeIf { it.available && it.futuresPrice > 0 }?.let { bs ->
                parts += String.format(
                    Locale.ROOT, "%s %s积存金 %.2f 元/克（%s）",
                    bs.futuresName.ifBlank { bs.futuresCode },
                    if (bs.basisCny >= 0) "高于" else "低于",
                    abs(bs.basisCny), bs.state,
                )
            }
            ctx.basis?.takeIf { it.au9999Valid && it.au9999 > 0 }?.let { bs ->
                parts += String.format(
                    Locale.ROOT,
                    "上金所现货 %.2f（积存金%s %.2f%s）",
                    bs.au9999,
                    if (bs.au9999VsJd >= 0) "低于" else "高于",
                    abs(bs.au9999VsJd),
                    if (bs.au9999Fresh) "" else "，现货已收盘只作参照",
                )
            }
            ctx.etf?.takeIf { it.channelValid }?.let { e ->
                parts += String.format(
                    Locale.ROOT, "积存金比近 %d 日 ETF 换算关系%s %.2f 元/克",
                    e.calibSamples,
                    if (e.channelSpreadCny >= 0) "高" else "低",
                    abs(e.channelSpreadCny),
                )
            }
            if (parts.isNotEmpty()) out += "结构" to parts.joinToString("；", postfix = "。")
            val dec0 = q.decision
            if (dec0.contextBias != 0 && dec0.baseAction.isNotBlank() && dec0.baseAction != dec0.action) {
                out += "修正" to buildString {
                    append("技术面原本是「")
                    append(dec0.baseAction)
                    append("」，")
                    append(if (dec0.contextBias > 0) "加上 " else "扣掉 ")
                    append(abs(dec0.contextBias))
                    append(" 分盘口/渠道修正后变成「")
                    append(dec0.action)
                    append("」。")
                }
            }
        }
        val flow = q.jd?.tradeFlow
        if (flow != null && flow.available && flow.closedLots > 0) {
            out += "复盘" to buildString {
                append("已平仓 ")
                append(flow.closedLots)
                append(" 笔，胜率 ")
                append(pct2(flow.winRatePct))
                append("，平均持有 ")
                append(fmtPrice(flow.avgHoldDays))
                append(" 天；卖出均价")
                append(if (flow.sellVsLivePct >= 0) "高于" else "低于")
                append("现价 ")
                append(pct2(abs(flow.sellVsLivePct)))
                if (flow.sellOpportunityCny > 0) {
                    append("，早卖的机会成本约 ")
                    append(fmtCompact(flow.sellOpportunityCny))
                    append(" 元。")
                } else {
                    append("，卖点整体不亏。")
                }
            }
        }
    }
    return out.take(6)
}

@Composable
private fun PlainTalkCard(
    snap: HaGoldSnapshot?,
    quant: GoldQuantDto?,
    acc: JdAccountDto?,
) {
    val lines = remember(snap, quant, acc) { plainTalkLines(snap, quant, acc) }
    if (lines.isEmpty()) return
    val p = LocalPalette.current
    val t = SkType
    SkSurface(contentPadding = PaddingValues(16.dp), tint = p.accent, tintAlpha = 0.06f) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("大白话解读", style = t.rowTitle, color = p.textHi, modifier = Modifier.weight(1f))
                Text("先看这段就够", style = t.sub, color = p.textLow)
            }
            lines.forEach { (lead, body) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        lead,
                        style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                        color = p.accentInk,
                        modifier = Modifier.width(34.dp),
                    )
                    Text(body, style = t.sub, color = p.textMid, modifier = Modifier.weight(1f))
                }
            }
            Text(
                "这段由分析结果逐句翻译而来，与下方专业指标同一口径，仅作参考、不构成投资建议。",
                style = t.sub,
                color = p.textLow,
            )
        }
    }
}

// ---------------------------------------------------------------- 交易行为复盘

/** 交易记录二级页的 FIFO 复盘卡：已实现盈亏、胜率、持有天数与卖出择时。 */
@Composable
internal fun GoldTradeFlowCard(quant: GoldQuantDto?, loading: Boolean, error: String) {
    val p = LocalPalette.current
    val t = SkType
    val flow = quant?.jd?.tradeFlow
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("交易行为复盘（FIFO 先进先出）", style = t.rowTitle, color = p.textHi)
            when {
                flow == null && loading -> Text("正在计算交易维度…", style = t.sub, color = p.textMid)
                flow == null && error.isNotBlank() -> Text("量化服务暂不可用：$error", style = t.sub, color = p.warn)
                flow == null || !flow.available -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "这次量化结果里没有交易维度，暂时算不了 FIFO 已实现盈亏。",
                        style = t.sub,
                        color = p.textMid,
                    )
                    Text(
                        "常见原因是后端还没更新到含交易分析的版本，或京东金融凭证失效导致服务端取不到流水。" +
                            "可先在上面确认流水能正常读取，再让服务端执行 git pull && bash scripts/deploy.sh update。",
                        style = t.sub,
                        color = p.textLow,
                    )
                }

                else -> {
                    val pnlTone = if (flow.realizedPnl >= 0) p.err else p.ok
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradeKv("已实现盈亏", "¥${fmtCompact(flow.realizedPnl)}", Modifier.weight(1f), pnlTone)
                        TradeKv("收益率", fmtPct(flow.realizedPnlPct), Modifier.weight(1f), pnlTone)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradeKv(
                            "平仓批次 / 胜率",
                            "${flow.closedLots} 笔 · ${pct2(flow.winRatePct)}",
                            Modifier.weight(1f),
                        )
                        TradeKv("平均持有", "${fmtPrice(flow.avgHoldDays)} 天", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradeKv("卖出均价", "¥${fmtPrice(flow.sellAvgPrice)}", Modifier.weight(1f))
                        TradeKv("买入均价", "¥${fmtPrice(flow.buyAvgPrice)}", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradeKv(
                            "卖出择时（对比现价）",
                            fmtPct(flow.sellVsLivePct),
                            Modifier.weight(1f),
                            if (flow.sellVsLivePct >= 0) p.err else p.warn,
                        )
                        TradeKv(
                            "机会成本",
                            if (flow.sellOpportunityCny > 0) "¥${fmtCompact(flow.sellOpportunityCny)}" else "无",
                            Modifier.weight(1f),
                            if (flow.sellOpportunityCny > 0) p.warn else p.textHi,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradeKv("手续费占比", pct2(flow.feePct), Modifier.weight(1f))
                        TradeKv("换手率", "${fmtPrice(flow.turnoverRatio)} 倍", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradeKv("近 30 天 / 90 天", "${flow.recent30dTrades} / ${flow.recent90dTrades} 笔", Modifier.weight(1f))
                        TradeKv("成功 / 失败单", "${flow.buys + flow.sells} / ${flow.failedTrades}", Modifier.weight(1f))
                    }
                    flow.notes.forEach { Text("· $it", style = t.sub, color = p.textMid) }
                    Text(
                        "口径：只统计成功单；卖出按到账净额（已扣费）与买入按支付金额做先进先出配对，" +
                            "覆盖能与买入配对的 ${fmtGram(flow.closedGram)} 克，未配对部分不计入已实现盈亏。",
                        style = t.sub,
                        color = p.textLow,
                    )
                }
            }
        }
    }
}

@Composable
private fun TradeKv(label: String, value: String, modifier: Modifier = Modifier, tone: Color? = null) {
    val p = LocalPalette.current
    val t = SkType
    Column(modifier) {
        Text(label, style = t.sub, color = p.textLow, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = t.body.copy(fontWeight = FontWeight.SemiBold),
            color = tone ?: p.textHi,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 无符号百分比：用于「胜率 62.50%」这类不需要正负号的场合。 */
private fun pct2(v: Double): String = String.format(Locale.ROOT, "%.2f%%", v)

/** 一位小数：指标类读数（RSI 等）不需要两位。 */
private fun num1(v: Double): String = String.format(Locale.ROOT, "%.1f", v)
