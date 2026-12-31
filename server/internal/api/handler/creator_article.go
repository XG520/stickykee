package handler

import (
	"fmt"
	"regexp"
	"strings"
	"time"

	"stickykee/server/internal/market"
)

// 创作者中心文章正文（面向移动端阅读的公开版本）。
//
// 完整量化报告包含大量数据表、数据源名称和检验明细，适合 App 内研究查看，
// 但直接发布到内容平台会遇到三个问题：
//  1. 第三方行情/资讯平台名称容易被平台判定为广告或导流；
//  2. 宽表格在手机上需要横向滚动，几乎不可读；
//  3. 全文近两万字，重点被淹没。
//
// 因此发布链路单独生成一篇精炼文章：只保留结论、关键价位、核心依据、风险与免责声明，
// 全部使用短段落和项目符号，不出现表格、外部链接和第三方平台名称。

var (
	reCreatorArticleURL = regexp.MustCompile(`(?i)(?:https?://|www\.)[^\s，。；、）)]+`)
	reCreatorFundCode   = regexp.MustCompile(`(?:黄金\s*)?ETF\s*[（(]?\d{6}`)

	creatorBrandReplacer = strings.NewReplacer(
		"新浪财经滚动资讯", "公开财经资讯",
		"新浪 GlobalFuturesService", "公开外盘行情",
		"新浪 hq.sinajs.cn hf_GC/CL/SI/HG", "公开外盘行情",
		"新浪 hq.sinajs.cn", "公开外盘行情",
		"新浪 gds_AU9999", "公开现货行情",
		"新浪外汇", "公开汇率数据",
		"新浪黄金", "公开黄金行情",
		"新浪现货", "公开现货行情",
		"新浪财经", "公开财经资讯",
		"新浪", "",
		"东方财富数据中心", "公开市场数据",
		"东方财富", "公开市场数据",
		"东财", "公开市场数据",
		"腾讯行情", "公开市场数据",
		"腾讯", "公开市场数据",
		"同花顺", "公开市场数据",
		"雪球", "公开市场数据",
		"财联社", "公开市场数据",
		"金融界", "公开市场数据",
		"华尔街见闻", "公开市场数据",
		"英为财情", "公开市场数据",
		"Investing.com", "公开市场数据",
		"京东挂单报告", "市场挂单快照",
		"京东金融", "交易平台",
		"京东黄金", "积存金",
		"京东实盘维度", "实盘交易维度",
		"京东", "平台",
		"币安", "主流数字资产市场",
		"Binance", "主流数字资产市场",
		"GlobalFuturesService", "公开市场数据",
		"hq.sinajs.cn", "",
		"gds_AU9999", "上金所现货",
		"AU9999", "上金所现货",
		"518880", "",
	)
)

const creatorArticleCST = 8 * 3600

func creatorArticleClean(s string) string {
	s = reCreatorArticleURL.ReplaceAllString(s, "")
	s = reCreatorFundCode.ReplaceAllString(s, "黄金ETF")
	s = creatorBrandReplacer.Replace(s)
	s = strings.ReplaceAll(s, "数据来自公开市场数据", "数据来自公开市场")
	s = strings.ReplaceAll(s, "|", " / ")
	s = strings.Join(strings.Fields(s), " ")
	s = strings.Trim(s, " ：:，,；;、·-|")
	return s
}

func creatorArticleTruncate(s string, maxRunes int) string {
	r := []rune(s)
	if len(r) <= maxRunes {
		return s
	}
	return string(r[:maxRunes]) + "…"
}

// creatorSafeMarkdownText 逐行清理第三方平台名称/链接/基金代码/表格竖线，保留 Markdown 换行结构。
// 用于 AI 生成/润色后的正文和纯文字动态，避免平台判定为广告导流，同时不破坏段落与列表。
func creatorSafeMarkdownText(s string) string {
	s = strings.ReplaceAll(s, "\r\n", "\n")
	lines := strings.Split(s, "\n")
	out := make([]string, 0, len(lines))
	blank := false
	for _, line := range lines {
		line = reCreatorArticleURL.ReplaceAllString(line, "")
		line = reCreatorFundCode.ReplaceAllString(line, "黄金ETF")
		line = creatorBrandReplacer.Replace(line)
		line = strings.ReplaceAll(line, "|", " / ")
		line = strings.ReplaceAll(line, "数据来自公开市场数据", "数据来自公开市场")
		line = strings.TrimRight(line, " \t")
		if strings.TrimSpace(line) == "" {
			if blank {
				continue
			}
			blank = true
			out = append(out, "")
			continue
		}
		blank = false
		out = append(out, line)
	}
	return strings.TrimSpace(strings.Join(out, "\n"))
}

func creatorHorizonReturn(list []market.QuantHorizonReturn, days int) (market.QuantHorizonReturn, bool) {
	for _, h := range list {
		if h.HorizonDays == days {
			return h, true
		}
	}
	return market.QuantHorizonReturn{}, false
}

// creatorArticleSummary 文章摘要：短、只含结论与关键价位，不带第三方名称和表格。
func creatorArticleSummary(res *market.QuantResult) string {
	if res == nil {
		return ""
	}
	d := res.Decision
	action := creatorArticleClean(d.Action)
	if action == "" {
		action = "观望等待"
	}
	parts := []string{"积存金量化结论：" + action}
	if res.GoldPrice > 0 {
		parts = append(parts, fmt.Sprintf("最新价 %.2f 元/克", res.GoldPrice))
	}
	if d.PositionCapPct > 0 || d.NewPositionPct > 0 {
		parts = append(parts, fmt.Sprintf("仓位上限 %.1f%%、新仓建议 %.1f%%", d.PositionCapPct, d.NewPositionPct))
	}
	if d.BuyZone[0] > 0 && d.BuyZone[1] > 0 {
		parts = append(parts, fmt.Sprintf("买入区 %.2f–%.2f 元/克", d.BuyZone[0], d.BuyZone[1]))
	}
	if d.StopLoss > 0 {
		parts = append(parts, fmt.Sprintf("止损 %.2f 元/克", d.StopLoss))
	}
	return creatorArticleTruncate(strings.Join(parts, "，")+"。仅供研究参考，不构成投资建议。", 120)
}

// creatorArticleMarkdown 生成适合手机阅读的发布正文：无表格、无外链、无第三方平台名称。
func creatorArticleMarkdown(res *market.QuantResult) string {
	if res == nil {
		return ""
	}
	d := res.Decision
	ind := res.Indicators
	var rep *market.QuantReport
	if res.Report != nil {
		rep = res.Report
	}

	at := res.AsOfMs
	if rep != nil && rep.GeneratedAt > 0 {
		at = rep.GeneratedAt
	}

	var b strings.Builder
	b.WriteString("## 核心结论\n\n")

	action := creatorArticleClean(d.Action)
	if action == "" {
		action = "观望等待"
	}
	scoreLine := fmt.Sprintf("- **操作结论**：%s｜技术面 %d/%d 分", action, d.Score, d.ScoreMax)
	if d.ContextBias != 0 {
		scoreLine += fmt.Sprintf("，跨市场与盘口修正 %+d 分", d.ContextBias)
	}
	b.WriteString(scoreLine + "\n")

	if res.GoldPrice > 0 {
		priceLine := fmt.Sprintf("- **最新价格**：积存金 %.2f 元/克", res.GoldPrice)
		if at > 0 {
			priceLine += "（" + time.UnixMilli(at).In(time.FixedZone("CST", creatorArticleCST)).Format("01-02 15:04") + "）"
		}
		b.WriteString(priceLine + "\n")
	}
	b.WriteString(fmt.Sprintf("- **仓位参考**：总仓位上限 %.1f%%，当前新仓建议 %.1f%%\n", d.PositionCapPct, d.NewPositionPct))

	hasBuy := d.BuyZone[0] > 0 && d.BuyZone[1] > 0
	hasStop := d.StopLoss > 0
	if hasBuy || hasStop || d.BreakoutTrigger > 0 {
		var items []string
		if hasBuy {
			items = append(items, fmt.Sprintf("买入区 %.2f–%.2f 元/克", d.BuyZone[0], d.BuyZone[1]))
		}
		if d.BreakoutTrigger > 0 {
			items = append(items, fmt.Sprintf("突破触发 %.2f 元/克", d.BreakoutTrigger))
		}
		if hasStop {
			items = append(items, fmt.Sprintf("止损 %.2f 元/克", d.StopLoss))
		}
		b.WriteString("- **关键价位**：" + strings.Join(items, "；") + "\n")
	}
	if d.TakeProfit1 > 0 || d.TakeProfit2 > 0 || d.TakeProfit3 > 0 {
		var tps []string
		for _, v := range []float64{d.TakeProfit1, d.TakeProfit2, d.TakeProfit3} {
			if v > 0 {
				tps = append(tps, fmt.Sprintf("%.2f", v))
			}
		}
		if len(tps) > 0 {
			b.WriteString("- **止盈参考**：" + strings.Join(tps, " / ") + " 元/克\n")
		}
	}
	if rule := creatorArticleTruncate(creatorArticleClean(d.HolderRule), 72); rule != "" {
		b.WriteString("- **持仓纪律**：" + rule + "\n")
	}
	b.WriteString("\n")

	b.WriteString("## 走势与指标\n\n")
	cycle := creatorArticleClean(ind.MarketCycle)
	if cycle != "" || res.EMA50 > 0 || res.EMA200 > 0 {
		line := "- **趋势结构**："
		if cycle != "" {
			line += "市场周期「" + cycle + "」"
		}
		var mas []string
		if ind.EMA20 > 0 {
			mas = append(mas, fmt.Sprintf("EMA20 %.2f", ind.EMA20))
		}
		if res.EMA50 > 0 {
			mas = append(mas, fmt.Sprintf("EMA50 %.2f", res.EMA50))
		}
		if res.EMA200 > 0 {
			mas = append(mas, fmt.Sprintf("EMA200 %.2f", res.EMA200))
		}
		if len(mas) > 0 {
			if line != "- **趋势结构**：" {
				line += "；"
			}
			line += strings.Join(mas, "、")
		}
		b.WriteString(line + "\n")
	}
	if res.RSI14 > 0 || res.Vol20AnnPct > 0 {
		b.WriteString(fmt.Sprintf("- **动能与波动**：RSI14 %.1f，MACD 柱 %.2f，20 日年化波动 %.1f%%\n", res.RSI14, res.MACDHist, res.Vol20AnnPct))
	}
	if ind.Support > 0 || ind.Resistance > 0 {
		var lr []string
		if ind.Support > 0 {
			lr = append(lr, fmt.Sprintf("短期支撑 %.2f 元/克", ind.Support))
		}
		if ind.Resistance > 0 {
			lr = append(lr, fmt.Sprintf("短期阻力 %.2f 元/克", ind.Resistance))
		}
		b.WriteString("- **参考区间**：" + strings.Join(lr, "，") + "\n")
	}
	b.WriteString("\n")

	b.WriteString("## 判断依据\n\n")
	if len(res.Score) > 0 {
		passed := make([]string, 0, len(res.Score))
		for _, it := range res.Score {
			if it.Pass {
				name := creatorArticleClean(it.Name)
				if name != "" {
					passed = append(passed, name)
				}
			}
		}
		totalChecks := d.ScoreMax
		if totalChecks <= 0 {
			totalChecks = len(res.Score)
		}
		line := fmt.Sprintf("- **技术面**：%d 项检查通过 %d 项", totalChecks, len(passed))
		if len(passed) > 0 {
			line += "（" + creatorArticleTruncate(strings.Join(passed, "、"), 48) + "）"
		} else {
			line += "，暂无明确顺势信号"
		}
		b.WriteString(line + "\n")
	}
	if d.BaseAction != "" && d.BaseAction != d.Action {
		if note := creatorArticleTruncate(creatorArticleClean(d.FuseNote), 80); note != "" {
			b.WriteString("- **修正说明**：" + note + "\n")
		}
	}
	if rep != nil {
		shown := 0
		for _, raw := range rep.DecisionBasis {
			line := creatorArticleClean(raw)
			if !strings.HasPrefix(line, "交叉验证") {
				continue
			}
			// [·] 表示该条仅展示、不计分，发布版省略这些说明性长句，只保留真正影响评分的修正。
			if strings.HasPrefix(line, "交叉验证[·]") || line == "" {
				continue
			}
			b.WriteString("- " + creatorArticleTruncate(line, 88) + "\n")
			shown++
			if shown >= 2 {
				break
			}
		}
		strong, effective := 0, 0
		for _, ft := range rep.FactorTests {
			switch ft.Verdict {
			case "强有效":
				strong++
			case "有效":
				effective++
			}
		}
		if strong+effective > 0 {
			b.WriteString(fmt.Sprintf("- **历史因子**：检验 %d 个因子，其中 %d 个达到有效门槛，已纳入结论修正参考\n", len(rep.FactorTests), strong+effective))
		} else if len(rep.FactorTests) > 0 {
			b.WriteString(fmt.Sprintf("- **历史因子**：检验 %d 个因子，未发现稳定有效的短期方向信号，因此以轻仓和等待确认信号为主\n", len(rep.FactorTests)))
		}
	}
	b.WriteString("\n")

	b.WriteString("## 历史验证与风险\n\n")
	if res.BacktestFull.Bars > 0 {
		line := fmt.Sprintf("- **历史回测**：全样本年化 %+.1f%%，最大回撤 %.1f%%，Sharpe %.2f",
			res.BacktestFull.CAGRPct, res.BacktestFull.MaxDDPct, res.BacktestFull.Sharpe)
		if res.BacktestTest.Bars > 0 {
			line += fmt.Sprintf("；样本外（后 30%%）总收益 %+.1f%%", res.BacktestTest.TotalRetPct)
		}
		b.WriteString(line + "\n")
	}
	if rep != nil {
		rk := rep.Risk
		if rk.MaxDDPct != 0 || rk.VaR95Pct != 0 || res.Vol20AnnPct > 0 {
			line := "- **波动与回撤**："
			var parts []string
			if res.Vol20AnnPct > 0 {
				parts = append(parts, fmt.Sprintf("20 日年化波动 %.1f%%", res.Vol20AnnPct))
			}
			if rk.MaxDDPct != 0 {
				parts = append(parts, fmt.Sprintf("历史最大回撤 %.1f%%", rk.MaxDDPct))
			}
			if rk.CurrentDDPct != 0 {
				parts = append(parts, fmt.Sprintf("当前回撤 %.1f%%", rk.CurrentDDPct))
			}
			if rk.VaR95Pct != 0 {
				parts = append(parts, fmt.Sprintf("95%% 单日 VaR 约 %.2f%%", rk.VaR95Pct))
			}
			b.WriteString(line + strings.Join(parts, "，") + "\n")
		}
	}
	if rep != nil {
		if h, ok := creatorHorizonReturn(rep.Expected, 20); ok {
			b.WriteString(fmt.Sprintf("- **未来 20 个交易日**：历史重采样收益中位数 %+.1f%%，5%%–95%% 区间 %+.1f%% 至 %+.1f%%，出现亏损的概率约 %.1f%%\n",
				h.P50Pct, h.P5Pct, h.P95Pct, h.ProbLossPct))
		} else if h, ok := creatorHorizonReturn(rep.Risk.Expected, 20); ok {
			b.WriteString(fmt.Sprintf("- **未来 20 个交易日**：历史重采样收益中位数 %+.1f%%，5%%–95%% 区间 %+.1f%% 至 %+.1f%%，出现亏损的概率约 %.1f%%\n",
				h.P50Pct, h.P5Pct, h.P95Pct, h.ProbLossPct))
		}
	}
	if rep != nil && rep.Integrity.AvailableCount > 0 {
		status := "全部通过"
		if !rep.Integrity.Passed {
			status = "存在未通过项"
		}
		b.WriteString(fmt.Sprintf("- **数据完整性**：可用数据 %d 项、本轮使用 %d 项，完整性校验%s\n",
			rep.Integrity.AvailableCount, rep.Integrity.UsedCount, status))
	}
	b.WriteString("\n")

	b.WriteString("## 数据说明与风险提示\n\n")
	b.WriteString("本内容基于公开市场行情、汇率、商品、利率数据，以及积存金实时报价和盘口快照，按固定规则自动计算；部分宏观数据暂无稳定公开来源，未纳入评分。历史表现不代表未来，回测按收盘价计算，未计滑点和交易成本。\n\n")
	b.WriteString("**以上内容仅供研究参考，不构成投资建议；市场有风险，决策需谨慎。系统不会自动下单或代客操作。**\n")
	if at > 0 {
		b.WriteString("\n_数据时间：" + time.UnixMilli(at).In(time.FixedZone("CST", creatorArticleCST)).Format("2006-01-02 15:04") + "（北京时间）_\n")
	}
	return strings.TrimSpace(b.String()) + "\n"
}
