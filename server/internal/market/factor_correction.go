package market

import "fmt"

// 因子修正层：把「通过 FDR 与方向一致性检验的因子」按当前值分位折成有界修正，
// 接入最终操作建议（与跨市场/盘口修正共用 ±2 的修正预算）。
//
// 设计约束（改前先读）：
//   - 只接受 Verdict ∈ {有效, 强有效} 的因子：即通过 BH-FDR 多重检验（q=0.05）、
//     |IC|≥0.02 且总体与分块方向一致；
//   - 只接受「波动/反转/跨市场」类因子：6 项评分已含趋势与动量（EMA/RSI/MACD/周期），
//     再让趋势类因子投票是同一信号重复计分，因此趋势/动量类即使显著也不投票；
//   - 投票按因子当前值在全样本中的分位：≥70% 分位按 IC 方向投票、≤30% 分位反向投票，
//     中间区间不投票——只有极端状态才值得计入结论；
//   - 因子修正自身封顶 ±2，且与跨市场/盘口修正合并后仍封顶 ±2，
//     修正层永远没有「凭修正翻盘」的能力；
//   - 因子选择本身是全样本内检验结果，存在样本内选择偏差（历史显著不等于未来有效），
//     因此只做有界修正，并在假设清单中如实披露。
//
// 这是把「报告层的因子有效性检验」升级为「结论层的有界输入」的唯一通道：
// 因子先在全样本上自证（IC/ICIR/FDR），再按当前分位投票，全程可追溯。

const (
	// quantFactorVoteHi / quantFactorVoteLo 投票分位阈值：因子值进入全样本高/低 30% 才投票。
	quantFactorVoteHi = 0.70
	quantFactorVoteLo = 0.30
	// quantFactorBiasCap 因子修正自身封顶。
	quantFactorBiasCap = 2
	// quantFactorMinSamples 定分位所需的最小有效样本数。
	quantFactorMinSamples = 250
)

// QuantFactorCorrection 因子修正层输出。
type QuantFactorCorrection struct {
	Bias  int                `json:"bias"`
	Items []QuantContextItem `json:"items"`
	Note  string             `json:"note"`
}

// computeFactorCorrection 计算因子修正。tests 与 set 必须来自同一轮全样本计算。
func computeFactorCorrection(set QuantFactorSet, tests []QuantFactorTest) QuantFactorCorrection {
	out := QuantFactorCorrection{Items: []QuantContextItem{}}
	if len(tests) == 0 || len(set.Factors) == 0 {
		out.Note = "本轮无因子检验结果，不做因子修正"
		return out
	}
	byKey := make(map[string]QuantFactorSeries, len(set.Factors))
	for _, f := range set.Factors {
		byKey[f.Key] = f
	}
	voted := 0
	for i := range tests {
		t := tests[i]
		// 只用 FDR 后仍有效/强有效的因子；趋势/动量类已被 6 项评分覆盖，跳过避免重复计分。
		if t.Verdict != "有效" && t.Verdict != "强有效" {
			continue
		}
		if t.Category == "趋势" || t.Category == "动量" {
			continue
		}
		f, ok := byKey[t.Key]
		if !ok || !f.LatestOK {
			continue
		}
		pct := factorValidPercentile(f)
		if pct < 0 {
			continue
		}
		icSign := 0
		if t.IC > 0 {
			icSign = 1
		} else if t.IC < 0 {
			icSign = -1
		}
		vote := 0
		switch {
		case pct >= quantFactorVoteHi:
			vote = icSign
		case pct <= quantFactorVoteLo:
			vote = -icSign
		}
		out.Bias += vote
		if vote != 0 {
			voted++
		}
		out.Items = append(out.Items, QuantContextItem{
			Name:  "因子修正（" + f.Name + "）",
			Pass:  vote > 0,
			Delta: vote,
			Detail: fmt.Sprintf("当前 %.2f，位于全样本第 %.0f%% 分位；5 日 IC %+.3f（%s）；本次投票 %+d",
				f.Latest, pct*100, t.IC, t.Verdict, vote),
		})
	}
	if out.Bias > quantFactorBiasCap {
		out.Bias = quantFactorBiasCap
	}
	if out.Bias < -quantFactorBiasCap {
		out.Bias = -quantFactorBiasCap
	}
	switch {
	case voted > 0:
		out.Note = fmt.Sprintf("%d 个通过 FDR 检验的非趋势因子中 %d 个处于极端分位并投票，因子修正合计 %+d（封顶 ±2，与跨市场修正合并后仍封顶 ±2）；因子选择基于全样本内检验，存在样本内偏差", len(out.Items), voted, out.Bias)
	default:
		out.Note = "通过检验的因子当前值均处中间分位（30%–70%），本轮不做因子修正"
	}
	return out
}

// factorValidPercentile 因子最新值在全部有效历史值中的分位（0..1）。
// 有效样本不足时返回 -1（不定分位、不投票）。
func factorValidPercentile(f QuantFactorSeries) float64 {
	le, total := 0, 0
	for i, v := range f.Values {
		if i >= len(f.Valid) || !f.Valid[i] {
			continue
		}
		total++
		if v <= f.Latest {
			le++
		}
	}
	if total < quantFactorMinSamples {
		return -1
	}
	return float64(le) / float64(total)
}
