package cn.stickykee.nativeapp.ui.mining

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import cn.stickykee.nativeapp.common.api.GoldQuantContextDto
import cn.stickykee.nativeapp.common.api.GoldQuantDto
import cn.stickykee.nativeapp.common.api.GoldQuantReportDto
import cn.stickykee.nativeapp.common.api.JdAccountDto
import cn.stickykee.nativeapp.common.api.MarketAIAnalysisDto
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/**
 * 「分析结论」页导出文档（.docx）。
 *
 * 口径：文档内容全部来自服务端量化接口返回值与页面同一套 JSON 字段，
 * 不在客户端新增估算；数值格式化复用页面同款 [fmtPrice] / [fmtPct] 等函数，
 * 保证导出的文字与屏幕上看到的一致。
 *
 * 生成方式是纯 OOXML（ZipOutputStream 写 4 个 XML 部件），不引入第三方文档库；
 * 保存到系统下载目录，Word / WPS 可直接打开。
 */

internal const val DOCX_MIME =
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

/** 文档块：标题 / 一级标题 / 二级标题 / 正文段落 / 列表项 / 键值对 / 小字注释。 */
internal sealed class DocBlock {
    data class Title(val text: String) : DocBlock()
    data class H1(val text: String) : DocBlock()
    data class H2(val text: String) : DocBlock()
    data class Para(val text: String) : DocBlock()
    data class Bullet(val text: String) : DocBlock()
    data class Kv(val label: String, val value: String) : DocBlock()
    data class Note(val text: String) : DocBlock()
}

/** 构建分析结论文档块：顺序与页面一致（行情 → 大白话 → 量化决策 → 跨市场盘口 → 全量报告 → 验证 → AI → 声明）。 */
internal fun buildGoldAnalysisDoc(
    nowMs: Long,
    snap: HaGoldSnapshot?,
    quant: GoldQuantDto?,
    acc: JdAccountDto?,
    ai: MarketAIAnalysisDto?,
): List<DocBlock> = buildList {
    add(DocBlock.Title("京东黄金·积存金 分析结论"))
    add(
        DocBlock.Note(
            "导出时间 " + fmtTime(nowMs, "yyyy-MM-dd HH:mm:ss") +
                " · 由客户端根据服务端分析结果自动导出，未人工改动。",
        ),
    )

    // ---------- 一、行情与持仓 ----------
    val price = snap?.price?.takeIf { it > 0 } ?: quant?.goldPrice?.takeIf { it > 0 }
    val gram = snap?.holdingsGrams?.takeIf { it > 0 } ?: acc?.totalGram?.takeIf { it > 0 }
    val cost = snap?.costPrice?.takeIf { it > 0 } ?: acc?.avgCostPrice?.takeIf { it > 0 }
    if (price != null || gram != null) {
        add(DocBlock.H1("一、行情与持仓"))
        if (price != null) add(DocBlock.Kv("现价", "${fmtPrice(price)} 元/克"))
        val chg = snap?.changeAmount
        val pct = if (price != null) {
            snap?.prevClose?.takeIf { it > 0 }?.let { (price / it - 1) * 100 }
        } else null
        if (chg != null || pct != null) {
            add(
                DocBlock.Kv(
                    "当日涨跌",
                    buildString {
                        if (chg != null) append("${if (chg >= 0) "+" else ""}${fmtPrice(chg)} 元")
                        if (pct != null) {
                            if (chg != null) append(" · ")
                            append(fmtPct(pct))
                        }
                    },
                ),
            )
        }
        val updatedAt = snap?.updatedAtMs?.takeIf { it > 0 } ?: MiningSession.marketUpdatedAt.value
        if (updatedAt > 0) add(DocBlock.Kv("行情时间", fmtTime(updatedAt, "yyyy-MM-dd HH:mm:ss")))
        if (gram != null) {
            add(DocBlock.Kv("持仓克重", "${fmtGram(gram)} 克"))
            if (cost != null && price != null) {
                val pnl = gram * (price - cost)
                add(DocBlock.Kv("持仓成本", "${fmtPrice(cost)} 元/克"))
                add(
                    DocBlock.Kv(
                        "浮动盈亏",
                        "¥${fmtCompact(pnl)}（${fmtPct((price / cost - 1) * 100)}）",
                    ),
                )
            }
        }
    }

    // ---------- 二、大白话解读 ----------
    val talk = plainTalkLines(snap, quant, acc)
    if (talk.isNotEmpty()) {
        add(DocBlock.H1("二、大白话解读"))
        talk.forEach { (lead, body) -> add(DocBlock.Kv(lead, body)) }
    }

    // ---------- 三、量化决策结论 ----------
    if (quant != null) {
        val dec = quant.decision
        add(DocBlock.H1("三、量化决策结论（币安×积存金）"))
        if (dec.action.isNotBlank()) {
            add(DocBlock.Kv("操作建议", "${dec.action}（评分 ${dec.score}/${dec.scoreMax}）"))
        }
        if (dec.baseAction.isNotBlank() && dec.baseAction != dec.action) {
            add(
                DocBlock.Kv(
                    "原始技术面结论",
                    "${dec.baseAction}（跨市场修正 ${if (dec.contextBias >= 0) "+" else ""}${dec.contextBias} 分 → ${dec.action}）",
                ),
            )
        }
        add(DocBlock.Kv("建议新仓位", String.format(Locale.ROOT, "%.0f%%", dec.newPositionPct)))
        add(DocBlock.Kv("仓位上限（波动目标）", String.format(Locale.ROOT, "%.0f%%", dec.positionCapPct)))
        if (dec.buyZoneLow > 0 && dec.buyZoneHigh > 0) {
            add(DocBlock.Kv("买入区（元/克）", "${fmtPrice(dec.buyZoneLow)} – ${fmtPrice(dec.buyZoneHigh)}"))
        }
        if (dec.confirmRule.isNotBlank()) add(DocBlock.Bullet(dec.confirmRule))
        if (dec.addTrigger > 0) add(DocBlock.Kv("加仓触发·站上EMA20", fmtPrice(dec.addTrigger)))
        if (dec.breakoutTrigger > 0) add(DocBlock.Kv("突破触发·近10日高", fmtPrice(dec.breakoutTrigger)))
        if (dec.stopLoss > 0) add(DocBlock.Kv("硬止损", fmtPrice(dec.stopLoss)))
        val tps = listOf(dec.takeProfit1, dec.takeProfit2, dec.takeProfit3).filter { it > 0 }
        if (tps.isNotEmpty()) add(DocBlock.Kv("止盈目标", tps.joinToString(" / ") { fmtPrice(it) }))
        if (dec.holderRule.isNotBlank()) add(DocBlock.Bullet("持仓者：${dec.holderRule}"))

        add(DocBlock.H2("关键统计"))
        add(
            DocBlock.Kv(
                "趋势 / 动量",
                "${quant.cycle} · RSI ${String.format(Locale.ROOT, "%.1f", quant.rsi14)} · MACD柱 ${formatHaSigned(quant.macdHist)}",
            ),
        )
        add(
            DocBlock.Kv(
                "均线（元/克）",
                "EMA20 ${fmtPrice(quant.ema20)} / EMA50 ${fmtPrice(quant.ema50)} / EMA200 ${fmtPrice(quant.ema200)}",
            ),
        )
        add(
            DocBlock.Kv(
                "20日年化波动",
                String.format(Locale.ROOT, "%.1f%%（一年分位 %.0f%%）", quant.vol20AnnPct, quant.vol20Percentile1y),
            ),
        )
        add(
            DocBlock.Kv(
                "BTC×人民币金 30日相关",
                String.format(
                    Locale.ROOT,
                    "%.2f（180日区间 %.2f ~ %.2f）",
                    quant.roll30Last, quant.roll30Min180, quant.roll30Max180,
                ),
            ),
        )
        add(
            DocBlock.Kv(
                "币安风险偏好",
                "BTC 7日 ${fmtPct(quant.btcRet7dPct)} · 主动买盘 " +
                    String.format(
                        Locale.ROOT,
                        "%.1f%%/%.1f%%",
                        quant.btcTaker7d * 100, quant.btcTaker30d * 100,
                    ),
            ),
        )
        if (quant.scoreItems.isNotEmpty()) {
            add(DocBlock.H2("透明打分"))
            quant.scoreItems.forEach { item ->
                add(DocBlock.Bullet("${if (item.pass) "✓" else "✗"} ${item.name}（${item.detail}）"))
            }
        }

        // 京东金融实盘维度
        val jd = quant.jd
        if (jd != null && jd.available) {
            add(DocBlock.H2("京东金融实盘维度（核心分析数据源）"))
            if (jd.impact.isNotBlank()) add(DocBlock.Para(jd.impact))
            add(
                DocBlock.Kv(
                    "数据质量",
                    String.format(
                        Locale.ROOT,
                        "%d 根日线 · 覆盖率 %.0f%% · 质量分 %.0f%% · 影响权重 %.0f%%",
                        jd.dailyBars, jd.coveragePct, jd.qualityScore * 100, jd.weightPct,
                    ),
                ),
            )
            add(
                DocBlock.Kv(
                    "趋势拟合",
                    String.format(
                        Locale.ROOT,
                        "%s · 年化 %+.1f%% · R² %.2f · 与合成序列方向一致 %.0f%%",
                        jd.trendDirection.ifBlank { "—" }, jd.trendSlopeAnnPct, jd.trendR2, jd.agreementWithSynthPct,
                    ),
                ),
            )
            add(
                DocBlock.Kv(
                    "相关性校验",
                    String.format(
                        Locale.ROOT,
                        "%d 日相关 %.2f（Spearman %.2f）· Beta %.2f · 跟踪误差 %.1f%%/年",
                        jd.corrWindow, jd.corrPearson, jd.corrSpearman, jd.beta90, jd.trackingErrorAnnPct,
                    ),
                ),
            )
            add(
                DocBlock.Kv(
                    "溢价结构",
                    String.format(
                        Locale.ROOT,
                        "%+.2f 元/克（均值 %+.2f · Z %.2f · 历史 %.0f 分位）",
                        jd.premiumLast, jd.premiumMean, jd.premiumZ, jd.premiumPctile,
                    ),
                ),
            )
            add(
                DocBlock.Kv(
                    "风险因子",
                    String.format(
                        Locale.ROOT,
                        "20 日年化波动 %.1f%%（合成序列 %.2f 倍）· 最大回撤 %.1f%% · 1 日 VaR95 %.2f%%",
                        jd.vol20AnnPct, jd.volVsSynthRatio, jd.maxDDPct, jd.var95Pct,
                    ),
                ),
            )
            if (jd.holdingsGram > 0) {
                add(
                    DocBlock.Kv(
                        "实盘持仓",
                        String.format(
                            Locale.ROOT,
                            "%.2f 克（可用 %.2f）· 成本 %.2f · 浮盈 %+.1f%%（%+.2f 元）",
                            jd.holdingsGram, jd.availableGram, jd.costPrice, jd.floatingPnlPct, jd.floatingPnlCny,
                        ),
                    ),
                )
            }
            jd.tradeFlow?.takeIf { it.available }?.let { tf ->
                add(
                    DocBlock.Kv(
                        "交易记录",
                        String.format(
                            Locale.ROOT,
                            "成功 %d 笔（失败 %d）· 买入 %d 笔 %.2f 克 · 卖出 %d 笔 %.2f 克",
                            tf.totalTrades - tf.failedTrades, tf.failedTrades,
                            tf.buys, tf.buyGram, tf.sells, tf.sellGram,
                        ),
                    ),
                )
                if (tf.closedLots > 0) {
                    add(
                        DocBlock.Kv(
                            "FIFO 已实现盈亏",
                            String.format(
                                Locale.ROOT,
                                "%+.2f 元（%+.2f%% · 配对 %.2f 克/%d 批次 · 胜率 %.0f%% · 平均持有 %.0f 天）",
                                tf.realizedPnl, tf.realizedPnlPct, tf.closedGram, tf.closedLots,
                                tf.winRatePct, tf.avgHoldDays,
                            ),
                        ),
                    )
                }
                if (tf.buyAvgPrice > 0 && tf.sellAvgPrice > 0) {
                    add(
                        DocBlock.Kv(
                            "买卖均价",
                            String.format(
                                Locale.ROOT,
                                "买入 %.2f 元/克 · 卖出 %.2f 元/克（较现价 %+.2f%%）",
                                tf.buyAvgPrice, tf.sellAvgPrice, tf.sellVsLivePct,
                            ),
                        ),
                    )
                }
                if (tf.feeTotal > 0 || tf.turnoverRatio > 0) {
                    add(
                        DocBlock.Kv(
                            "手续费与换手",
                            String.format(
                                Locale.ROOT,
                                "手续费 %.2f 元（占成交额 %.3f%%）· 换手率 %.2f 倍 · 近 30 天 %d 笔 / 近 90 天 %d 笔",
                                tf.feeTotal, tf.feePct, tf.turnoverRatio, tf.recent30dTrades, tf.recent90dTrades,
                            ),
                        ),
                    )
                }
                tf.notes.forEach { add(DocBlock.Bullet(it)) }
            }
            if (!jd.applied && jd.gate.isNotBlank()) add(DocBlock.Bullet("⚠ ${jd.gate}"))
            jd.keyFeatures.forEach { add(DocBlock.Bullet(it)) }
            jd.suggestions.forEach { add(DocBlock.Bullet("→ $it")) }
            jd.checks.filter { !it.pass }.forEach { add(DocBlock.Bullet("✗ ${it.name}（${it.detail}）")) }
        }
    }

    // ---------- 四、跨市场与盘口 ----------
    val ctx = quant?.marketContext
    if (ctx != null) {
        add(DocBlock.H1("四、跨市场与盘口"))
        if (!ctx.available) {
            add(DocBlock.Para("挂单报告、期市、场内 ETF、交易时段本次均未取到，结论仅使用技术面与实盘账户。"))
            ctx.warnings.take(3).forEach { add(DocBlock.Bullet(it)) }
        } else {
            appendMarketContext(this, ctx, quant)
        }
    }

    // ---------- 五、全量量化分析报告 ----------
    val report = quant?.report
    if (report != null) {
        add(DocBlock.H1("五、全量量化分析报告"))
        appendQuantReport(this, report)
    }

    // ---------- 六、策略回测与稳健性 ----------
    if (quant != null) {
        add(DocBlock.H1("六、策略回测与稳健性验证"))
        val bt = quant.backtestTest
        val bf = quant.backtestFull
        add(
            DocBlock.Kv(
                "样本外回测 ${bt.start} ~ ${bt.end}",
                String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%% / %d 笔", bt.totalRetPct, bt.maxDDPct, bt.trades),
            ),
        )
        add(
            DocBlock.Kv(
                "同期买入持有",
                String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%%", bt.buyHoldRetPct, bt.buyHoldDDPct),
            ),
        )
        add(
            DocBlock.Kv(
                "全样本 ${bf.start} ~ ${bf.end}",
                String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%% / Sharpe %.2f", bf.totalRetPct, bf.maxDDPct, bf.sharpe),
            ),
        )
        val wf = quant.backtestWalkForward
        if (wf.foldCount == 0) {
            add(DocBlock.Bullet("滚动 Walk-Forward：${wf.summary.ifBlank { "历史日线不足，未生成滚动窗口" }}"))
        } else {
            add(
                DocBlock.Kv(
                    "滚动 Walk-Forward（${wf.foldCount} 窗，每窗约 ${wf.testBars} 交易日）",
                    "${wf.positiveFolds}/${wf.foldCount} 窗正收益 · ${wf.beatBuyHoldFolds}/${wf.foldCount} 窗跑赢买入持有",
                ),
            )
            add(
                DocBlock.Kv(
                    "窗净值首尾相接",
                    String.format(
                        Locale.ROOT,
                        "%+.1f%% / 回撤 %.1f%% / Sharpe %.2f / %d 笔",
                        wf.totalRetPct, wf.maxDDPct, wf.sharpe, wf.trades,
                    ),
                ),
            )
            add(
                DocBlock.Kv(
                    "样本外同期买入持有",
                    String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%%", wf.buyHoldRetPct, wf.buyHoldDDPct),
                ),
            )
            if (wf.summary.isNotBlank()) add(DocBlock.Para(wf.summary))
            if (wf.note.isNotBlank()) add(DocBlock.Note(wf.note))
        }
        val sen = quant.paramSensitivity
        add(DocBlock.H2("参数敏感性分析（单参数邻域扰动）"))
        if (sen.rows.isEmpty()) {
            add(DocBlock.Para("参数敏感性结果暂不可用"))
        } else {
            if (sen.summary.isNotBlank()) add(DocBlock.Para(sen.summary))
            sen.rows.forEach { row ->
                add(
                    DocBlock.Bullet(
                        "${row.group} ${row.value}${if (row.isBase) " [基准]" else ""}：" +
                            String.format(
                                Locale.ROOT,
                                "%+.1f%% / 回撤 %.1f%% / Sharpe %.2f / %d 笔",
                                row.totalRetPct, row.maxDDPct, row.sharpe, row.trades,
                            ),
                    ),
                )
            }
        }
        if (quant.assumptions.isNotEmpty() || quant.risks.isNotEmpty() || quant.warnings.isNotEmpty()) {
            add(DocBlock.H2("假设与风险"))
            quant.assumptions.forEach { add(DocBlock.Bullet(it)) }
            quant.risks.forEach { add(DocBlock.Bullet("⚠ $it")) }
            quant.warnings.forEach { add(DocBlock.Bullet("⚠ $it")) }
        }
        add(
            DocBlock.Note(
                "数据 ${fmtTime(quant.asOfMs)} · ${quant.goldBars} 根日线 · 溢价锚定 " +
                    "${quant.premiumSource.ifBlank { "—" }} ${formatHaSigned(quant.premiumCnyG)} 元/克",
            ),
        )
    }

    // ---------- 七、AI 盘面分析 ----------
    if (ai != null) {
        add(DocBlock.H1("七、AI 盘面分析"))
        val tags = listOf(ai.cycle, ai.bias, ai.action).filter { it.isNotBlank() }
        if (tags.isNotEmpty()) add(DocBlock.Kv("周期 / 倾向 / 操作", tags.joinToString(" · ")))
        if (!ai.parsed) add(DocBlock.Note("模型返回格式异常，以下为原始输出。"))
        if (ai.summary.isNotBlank()) add(DocBlock.Para(ai.summary))
        val levels = buildList {
            ai.support?.let { add("支撑 ${fmtPrice(it)}") }
            ai.resistance?.let { add("阻力 ${fmtPrice(it)}") }
            ai.entryZone?.let { add("入场参考 ${fmtPrice(it)}") }
            ai.stopLoss?.let { add("止损参考 ${fmtPrice(it)}") }
            ai.takeProfit1?.let { add("止盈1 ${fmtPrice(it)}") }
            ai.takeProfit2?.let { add("止盈2 ${fmtPrice(it)}") }
        }
        if (levels.isNotEmpty()) add(DocBlock.Kv("关键价位（元/克）", levels.joinToString(" · ")))
        if (ai.riskReward != null) {
            add(DocBlock.Kv("参考盈亏比", String.format(Locale.ROOT, "%.2f", ai.riskReward)))
        }
        if (ai.scenarios.isNotEmpty()) {
            add(DocBlock.H2("情景推演"))
            ai.scenarios.forEach { add(DocBlock.Bullet(it)) }
        }
        if (ai.risks.isNotEmpty()) {
            add(DocBlock.H2("风险提示（AI）"))
            ai.risks.forEach { add(DocBlock.Bullet(it)) }
        }
    }

    // ---------- 八、声明 ----------
    add(DocBlock.H1("八、声明"))
    val disclaimer = quant?.disclaimer.orEmpty().ifBlank { AI_DOC_DISCLAIMER }
    add(DocBlock.Para(disclaimer))
    add(DocBlock.Note("本文件为客户端离线导出的研究记录，不构成投资建议；系统不会自动下单或执行交易。"))
}

private const val AI_DOC_DISCLAIMER =
    "分析仅基于公开行情数据自动生成，仅供研究参考，不构成投资建议；系统不会自动下单或执行交易。"

private fun appendMarketContext(out: MutableList<DocBlock>, ctx: GoldQuantContextDto, quant: GoldQuantDto) {
    val dec = quant.decision
    out += DocBlock.Kv(
        "跨市场修正",
        "${if (ctx.bias > 0) "+" else ""}${ctx.bias} 分 · " +
            dec.fuseNote.ifBlank { ctx.fuseNote }.ifBlank { "技术面结论已按盘口与渠道成本做有界修正" },
    )
    if (ctx.sources.isNotEmpty()) out += DocBlock.Kv("生效数据源", ctx.sources.joinToString("、"))

    ctx.book?.let { b ->
        out += DocBlock.H2("盘口挂单（京东挂单报告）" + if (b.cached) " · 后端缓存" else "")
        if (b.cached) {
            out += DocBlock.Note(
                String.format(
                    Locale.ROOT,
                    "实时接口本次未取到，使用后端缓存快照（快照 %s，缓存 %.0f 分钟前%s）",
                    fmtTime(b.snapAtMs), b.cacheAgeMin,
                    if (b.stale) "；已超时效，仅展示不计分" else "",
                ),
            )
        }
        out += DocBlock.Kv(
            "近档失衡 OBI（±2 元）",
            String.format(Locale.ROOT, "%+.2f · %s", b.obiNear, b.biasText.ifBlank { "—" }),
        )
        out += DocBlock.Kv(
            "近档买 / 卖挂单",
            String.format(Locale.ROOT, "%.2f 克 / %.2f 克（全盘 %.2f / %.2f）", b.buyNear, b.sellNear, b.buyTotal, b.sellTotal),
        )
        out += DocBlock.Kv(
            "微价格（成交意愿）",
            String.format(Locale.ROOT, "%.2f 元（偏离现价 %+.2f）", b.microPrice, b.microEdge),
        )
        if (b.bidWall > 0 || b.askWall > 0) {
            out += DocBlock.Kv(
                "最厚挂单墙",
                String.format(Locale.ROOT, "买 %.2f（%.2f 克）· 卖 %.2f（%.2f 克）", b.bidWall, b.bidWallVol, b.askWall, b.askWallVol),
            )
        }
    }

    ctx.basis?.takeIf { it.available }?.let { bs ->
        out += DocBlock.H2("期现与外盘")
        if (bs.futuresPrice > 0) {
            out += DocBlock.Kv(
                bs.futuresName.ifBlank { bs.futuresCode } + " 期货",
                String.format(Locale.ROOT, "%.2f 元/克（%+.2f%%）", bs.futuresPrice, bs.futuresChangePct),
            )
            out += DocBlock.Kv(
                "期现基差（期货 − 积存金）",
                String.format(Locale.ROOT, "%+.2f 元/克（%.0f bp）· %s", bs.basisCny, bs.basisBps, bs.state),
            )
        }
        if (bs.au9999Valid) {
            out += DocBlock.Kv(
                "上金所 AU9999" + if (bs.au9999Source.isNotBlank()) "（${bs.au9999Source}）" else "",
                String.format(
                    Locale.ROOT,
                    "%.2f 元/克（积存金 %+.2f）%s",
                    bs.au9999, bs.au9999VsJd,
                    if (bs.au9999Fresh) "" else " · 定格价，仅展示",
                ),
            )
        }
        if (bs.note.isNotBlank()) out += DocBlock.Note(bs.note)
    }

    ctx.etf?.takeIf { it.available }?.let { e ->
        out += DocBlock.H2("场内黄金 ETF 参照")
        out += DocBlock.Kv(
            "${e.name.ifBlank { "ETF" }} ${e.code}",
            String.format(Locale.ROOT, "%.3f 元（%+.2f%%）", e.price, e.changePct),
        )
        if (e.channelValid) {
            out += DocBlock.Kv(
                "渠道偏离（近 ${e.calibSamples} 日关系）",
                String.format(Locale.ROOT, "%+.2f 元/克", e.channelSpreadCny),
            )
        }
        if (e.ret20Pct != 0.0 || e.goldRet20Pct != 0.0) {
            out += DocBlock.Kv(
                "20 日动量对比",
                String.format(
                    Locale.ROOT,
                    "ETF %+.2f%% · 积存金 %+.2f%%（差 %.2f 个百分点）",
                    e.ret20Pct, e.goldRet20Pct, e.momentumGapPct,
                ),
            )
        }
        if (e.note.isNotBlank()) out += DocBlock.Note(e.note)
    }

    ctx.gate?.let { g ->
        if (g.note.isNotBlank()) out += DocBlock.Para(g.note)
    }
    if (ctx.biasItems.isNotEmpty()) {
        out += DocBlock.H2("修正明细")
        ctx.biasItems.forEach { item ->
            val mark = when {
                item.delta > 0 -> "＋1"
                item.delta < 0 -> "－1"
                else -> "·"
            }
            out += DocBlock.Bullet("$mark ${item.name}：${item.detail}")
        }
    }
    ctx.notes.forEach { out += DocBlock.Bullet(it) }
    ctx.warnings.take(3).forEach { out += DocBlock.Bullet("⚠ $it") }
    out += DocBlock.Note("加减分上限 ±2，仓位系数最低 0.70；挂单是意向不是成交，渠道偏离是相对近期关系的偏离、不是手续费。")
}

private fun appendQuantReport(out: MutableList<DocBlock>, report: GoldQuantReportDto) {
    out += DocBlock.Kv(
        "数据完整性",
        if (report.integrityPassed) {
            "全部通过（${report.integrityChecks.count { it.passed }}/${report.integrityChecks.size} 项）"
        } else {
            "存在未通过项（${report.integrityChecks.count { it.passed }}/${report.integrityChecks.size} 项）"
        },
    )
    out += DocBlock.Kv(
        "样本区间",
        "${report.sampleFrom} ~ ${report.sampleTo} · 共 ${report.sampleBars} 个交易日（全量未抽样）",
    )
    out += DocBlock.Kv(
        "数据源覆盖",
        String.format(
            Locale.ROOT,
            "可用 %d / 使用 %d / 缺 %d · 覆盖率 %.0f%%",
            report.availableCount, report.usedCount, report.unavailableCount, report.coveragePct,
        ),
    )
    report.integrityChecks.filter { !it.passed }.forEach {
        out += DocBlock.Bullet("✗ ${it.name}：${it.detail}")
    }
    val okSources = report.coverage.filter { it.status == "ok" && it.used }
    val degradedSources = report.coverage.filter { it.status == "degraded" }
    val missingSources = report.coverage.filter { it.status != "ok" && it.status != "degraded" }
    if (okSources.isNotEmpty()) {
        out += DocBlock.Para("已纳入：" + okSources.joinToString("、") { it.name.removeSuffix("（盘口）") })
    }
    degradedSources.forEach { out += DocBlock.Bullet("降级使用（后端缓存）：${it.name} · ${it.note}") }
    missingSources.forEach { out += DocBlock.Bullet("未接入/缺失：${it.name} · ${it.note}") }

    out += DocBlock.H2("因子有效性检验（全样本 · 未来 5 日收益秩相关）")
    if (report.factorSummary.isNotBlank()) out += DocBlock.Para(report.factorSummary)
    report.factorTests.forEach { f ->
        out += DocBlock.Bullet(
            String.format(
                Locale.ROOT,
                "%s：IC %+.3f · N %d · p %.3f · 判定 %s",
                f.name, f.ic, f.n, f.pValue, f.verdict,
            ),
        )
    }

    if (report.corrWithGold.isNotEmpty()) {
        out += DocBlock.H2("跨资产相关性（日对数收益）")
        report.corrWithGold.forEach { c ->
            out += DocBlock.Bullet(
                String.format(
                    Locale.ROOT,
                    "%s：全样本 %.2f · 近 60 日 %.2f · %s",
                    c.label, c.pearson, c.roll60Pearson, c.interpretation,
                ),
            )
        }
    }

    val rk = report.risk
    out += DocBlock.H2("风险评估（全样本 ${rk.sampleBars} 个交易日）")
    out += DocBlock.Bullet(
        String.format(
            Locale.ROOT,
            "年化收益 %+.1f%% · 年化波动 %.1f%% · 风险等级「%s」· 当前波动状态：%s",
            rk.annRetPct, rk.annVolPct, rk.riskLevel.ifBlank { "—" }, rk.volRegime.ifBlank { "—" },
        ),
    )
    out += DocBlock.Bullet(
        String.format(
            Locale.ROOT,
            "Sharpe %.2f · Sortino %.2f · Calmar %.2f · 偏度 %.2f · 超额峰度 %.2f",
            rk.sharpe, rk.sortino, rk.calmar, rk.skew, rk.excessKurt,
        ),
    )
    out += DocBlock.Bullet(
        String.format(
            Locale.ROOT,
            "单日 VaR95 %.2f%% / VaR99 %.2f%% · 极端日均亏 CVaR95 %.2f%% / CVaR99 %.2f%% · 最差单日 %.2f%% · 下跌日占比 %.0f%%",
            rk.var95Pct, rk.var99Pct, rk.cvar95Pct, rk.cvar99Pct, rk.worstDayPct, rk.downDayPct,
        ),
    )
    out += DocBlock.Bullet(
        String.format(
            Locale.ROOT,
            "历史最大回撤 %.1f%%（低点 %s）· 当前回撤 %.1f%% · 近 60 日波动 %.1f%%/年",
            rk.maxDDPct, rk.maxDDUpdate.ifBlank { "—" }, rk.currentDDPct, rk.roll60VolPct,
        ),
    )
    out += DocBlock.Bullet(
        String.format(
            Locale.ROOT,
            "60 日 Beta：BTC %.2f · 原油 %.2f · 白银 %.2f · 汇率 %.2f",
            rk.betaBtc60, rk.betaCrude60, rk.betaSilver60, rk.betaUsdcny60,
        ),
    )
    rk.stress.take(3).forEach { s ->
        out += DocBlock.Bullet(
            String.format(
                Locale.ROOT,
                "压力情景 %s ~ %s 跌 %.1f%%（%d 个交易日，%s）",
                s.peakDate, s.troughDate, s.depthPct, s.declineBars,
                if (s.recovered) "已于 ${s.recoveryDate} 收复" else "尚未收复",
            ),
        )
    }

    val expect = report.expected.ifEmpty { rk.expected }
    if (expect.isNotEmpty()) {
        out += DocBlock.H2("预期收益分布（移动块自助法，2000 次重抽样）")
        expect.forEach { h ->
            out += DocBlock.Bullet(
                String.format(
                    Locale.ROOT,
                    "%s：中位数 %+.2f%% · 均值 %+.2f%% · 5%%~95%% 分位 %+.2f%% ~ %+.2f%% · 亏损概率 %.1f%%",
                    h.label.ifBlank { "${h.horizonDays} 日" }, h.p50Pct, h.meanPct, h.p05Pct, h.p95Pct, h.probLossPct,
                ),
            )
        }
        out += DocBlock.Note("以上为历史统计分布，不是收益承诺；极端行情下实际结果可能落在 5% 分位之外。")
    }

    if (report.decisionBasis.isNotEmpty()) {
        out += DocBlock.H2("本轮决策依据")
        report.decisionBasis.forEach { out += DocBlock.Bullet(it) }
    }
    if (report.dataGaps.isNotEmpty()) {
        out += DocBlock.H2("数据缺口（如实披露）")
        report.dataGaps.forEach { out += DocBlock.Bullet(it) }
    }
    if (report.markdown.isNotBlank()) {
        out += DocBlock.H2("完整报告全文（服务端原始报告）")
        appendMarkdown(out, report.markdown)
    }
}

/** 把服务端的 Markdown 报告转成文档块：去掉标题井号与加粗星号，其余按行保留。 */
private fun appendMarkdown(out: MutableList<DocBlock>, md: String) {
    md.lineSequence().forEach { raw ->
        val line = raw.trimEnd()
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed == "---" || trimmed == "***") return@forEach
        val clean = trimmed.replace("**", "").replace("`", "")
        when {
            clean.startsWith("###") -> out += DocBlock.H2(clean.trimStart('#').trim())
            clean.startsWith("##") || clean.startsWith("#") -> out += DocBlock.H2(clean.trimStart('#').trim())
            clean.startsWith("- ") || clean.startsWith("* ") -> out += DocBlock.Bullet(clean.drop(2).trim())
            Regex("^\\d+\\.\\s").containsMatchIn(clean) -> out += DocBlock.Bullet(clean)
            else -> out += DocBlock.Para(clean)
        }
    }
}

// ---------------------------------------------------------------- OOXML（.docx）生成

private const val XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

private val CONTENT_TYPES_XML = XML_HEADER +
    "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
    "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
    "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
    "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
    "</Types>"

private val ROOT_RELS_XML = XML_HEADER +
    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
    "</Relationships>"

private val DOC_RELS_XML = XML_HEADER +
    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
    "</Relationships>"

private val STYLES_XML = XML_HEADER +
    "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
    "<w:docDefaults><w:rPrDefault><w:rPr>" +
    "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Microsoft YaHei\" w:cs=\"Calibri\"/>" +
    "<w:sz w:val=\"21\"/><w:szCs w:val=\"21\"/>" +
    "</w:rPr></w:rPrDefault></w:docDefaults>" +
    "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
    "</w:styles>"

/** 转义为合法的 XML 文本：剔除控制字符，转义 & < > " '。 */
internal fun xmlEscape(raw: String): String = buildString(raw.length + 16) {
    for (ch in raw) {
        when {
            ch == '&' -> append("&amp;")
            ch == '<' -> append("&lt;")
            ch == '>' -> append("&gt;")
            ch == '"' -> append("&quot;")
            ch == '\'' -> append("&apos;")
            ch == '\t' -> append(' ')
            ch.code < 0x20 -> Unit
            else -> append(ch)
        }
    }
}

private fun runXml(text: String, bold: Boolean, sizeHalfPt: Int, color: String?): String = buildString {
    append("<w:r><w:rPr>")
    if (bold) append("<w:b/><w:bCs/>")
    if (color != null) append("<w:color w:val=\"$color\"/>")
    append("<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/>")
    append("</w:rPr><w:t xml:space=\"preserve\">")
    append(xmlEscape(text))
    append("</w:t></w:r>")
}

private fun paraXml(
    runs: String,
    before: Int = 0,
    after: Int = 80,
    indentLeft: Int = 0,
    center: Boolean = false,
): String = buildString {
    append("<w:p><w:pPr>")
    if (center) append("<w:jc w:val=\"center\"/>")
    append("<w:spacing w:before=\"$before\" w:after=\"$after\" w:line=\"300\" w:lineRule=\"auto\"/>")
    if (indentLeft > 0) append("<w:ind w:left=\"$indentLeft\"/>")
    append("</w:pPr>$runs</w:p>")
}

private fun blockToXml(block: DocBlock): String = when (block) {
    is DocBlock.Title -> paraXml(
        runXml(block.text, bold = true, sizeHalfPt = 36, color = "111827"),
        before = 0, after = 120, center = true,
    )

    is DocBlock.H1 -> paraXml(
        runXml(block.text, bold = true, sizeHalfPt = 28, color = "1F2937"),
        before = 280, after = 120,
    )

    is DocBlock.H2 -> paraXml(
        runXml(block.text, bold = true, sizeHalfPt = 23, color = "374151"),
        before = 160, after = 80,
    )

    is DocBlock.Para -> block.text.split('\n').joinToString("") { line ->
        if (line.isBlank()) "" else paraXml(runXml(line.trim(), bold = false, sizeHalfPt = 21, color = null))
    }

    is DocBlock.Bullet -> block.text.split('\n').joinToString("") { line ->
        if (line.isBlank()) "" else paraXml(
            runXml("• ${line.trim()}", bold = false, sizeHalfPt = 21, color = null),
            after = 50, indentLeft = 240,
        )
    }

    is DocBlock.Kv -> {
        val runs = runXml(block.label + "：", bold = true, sizeHalfPt = 21, color = "111827") +
            runXml(block.value.replace("\n", " "), bold = false, sizeHalfPt = 21, color = null)
        paraXml(runs, after = 60)
    }

    is DocBlock.Note -> block.text.split('\n').joinToString("") { line ->
        if (line.isBlank()) "" else paraXml(runXml(line, bold = false, sizeHalfPt = 18, color = "6B7280"), after = 50)
    }
}

/** 把文档块渲染为 WordprocessingML 字符串（便于单测校验结构与转义）。 */
internal fun buildDocumentXml(blocks: List<DocBlock>): String {
    val body = buildString {
        blocks.forEach { append(blockToXml(it)) }
        append(
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
                "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" " +
                "w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>",
        )
    }
    return XML_HEADER +
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
        "<w:body>$body</w:body></w:document>"
}

/** 生成最小可用的 .docx 字节流（Word / WPS / 手机文档查看器均可打开）。 */
internal fun buildDocx(blocks: List<DocBlock>): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        fun put(name: String, content: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        put("[Content_Types].xml", CONTENT_TYPES_XML)
        put("_rels/.rels", ROOT_RELS_XML)
        put("word/_rels/document.xml.rels", DOC_RELS_XML)
        put("word/styles.xml", STYLES_XML)
        put("word/document.xml", buildDocumentXml(blocks))
    }
    return bytes.toByteArray()
}

/**
 * 把 .docx 写到系统「下载」目录（Android 10+ 走 MediaStore，低版本落到应用外部文档目录）。
 * 成功返回可展示的保存位置，失败返回空串。
 */
internal fun saveDocxToDownloads(context: Context, name: String, bytes: ByteArray): String = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, DOCX_MIME)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            ""
        } else {
            var ok = false
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                    ok = true
                }
            } finally {
                if (!ok) {
                    // 写失败时删掉挂起条目，避免下载目录留下 0 字节的残留文件
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
            if (ok) {
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "下载/$name"
            } else {
                ""
            }
        }
    } else {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        val file = File(dir, name)
        file.writeBytes(bytes)
        file.absolutePath
    }
} catch (_: Exception) {
    ""
}

/** 导出文件名：积存金分析结论-yyyyMMdd-HHmmss.docx。 */
internal fun analysisDocFileName(timestamp: String): String = "积存金分析结论-$timestamp.docx"