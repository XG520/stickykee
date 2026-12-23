package market

import (
	"math"
	"sort"
)

const (
	vpHours       = 72
	vpMaxRows     = 120
	vpHvnMinRatio = 1.5
)

// VolumeProfile 由 1 分钟 K 线估算的成交量分布（量沿高低价均摊，非逐笔成交）。
type VolumeProfile struct {
	Method string       `json:"method"`
	Bin    float64      `json:"bin"`
	Hours  int          `json:"hours"`
	POC    float64      `json:"poc"`
	VAL    float64      `json:"val"`
	VAH    float64      `json:"vah"`
	Total  float64      `json:"total"`
	Rows   []ProfileRow `json:"rows"`
	HVN    []float64    `json:"hvn,omitempty"`
}

// ProfileRow 单个价位格子的估算成交量与占比。
type ProfileRow struct {
	Price  float64 `json:"price"`
	Volume float64 `json:"volume"`
	Ratio  float64 `json:"ratio"`
}

// NiceBin 价格格子：现价的 0.025%，取整到 1/2/5 × 10^k。
func NiceBin(price float64) float64 {
	if !(price > 0) {
		return 1
	}
	t := math.Max(price*0.00025, 1e-9)
	e := math.Floor(math.Log10(t))
	m := t / math.Pow(10, e)
	step := 10.0
	switch {
	case m < 1.5:
		step = 1
	case m < 3.5:
		step = 2
	case m < 7.5:
		step = 5
	}
	return math.Round(step*math.Pow(10, e)*1e10) / 1e10
}

func binFloor(p, b float64) int {
	return int(math.Floor(p/b + 1e-9))
}

// BuildVolumeProfile 端口化自成交量分布算法：把每根 K 线成交量按 [low, high] 平摊到价位格子。
func BuildVolumeProfile(bars []Candle, b0 float64, hours int) *VolumeProfile {
	if hours <= 0 {
		hours = vpHours
	}
	filtered := make([]Candle, 0, len(bars))
	for _, b := range bars {
		if b.Volume > 0 && b.High >= b.Low {
			filtered = append(filtered, b)
		}
	}
	if len(filtered) == 0 {
		return nil
	}
	lo, hi := filtered[0].Low, filtered[0].High
	for _, b := range filtered[1:] {
		if b.Low < lo {
			lo = b.Low
		}
		if b.High > hi {
			hi = b.High
		}
	}
	if b0 <= 0 {
		b0 = NiceBin(filtered[len(filtered)-1].Close)
	}
	if b0 <= 1e-10 {
		return nil
	}
	n0 := int(math.Ceil((hi - lo) / b0))
	if n0 < 1 {
		n0 = 1
	}
	k := int(math.Ceil(float64(n0) / float64(vpMaxRows)))
	if k < 1 {
		k = 1
	}
	vb := b0 * float64(k)
	i0 := binFloor(lo, vb)
	i1 := binFloor(hi, vb)
	n := i1 - i0 + 1
	if n <= 0 || n > 200000 {
		return nil
	}
	vol := make([]float64, n)
	for _, b := range filtered {
		a := binFloor(b.Low, vb)
		c := binFloor(b.High, vb)
		if a < i0 {
			a = i0
		}
		if c > i1 {
			c = i1
		}
		if c < i0 || a > i1 {
			continue
		}
		if a == c || b.High-b.Low <= 1e-12 {
			vol[a-i0] += b.Volume
			continue
		}
		span := b.High - b.Low
		for i := a; i <= c; i++ {
			sLo := math.Max(b.Low, float64(i)*vb)
			sHi := math.Min(b.High, float64(i+1)*vb)
			if sHi > sLo {
				vol[i-i0] += b.Volume * (sHi - sLo) / span
			}
		}
	}
	total := 0.0
	for _, v := range vol {
		total += v
	}
	if total <= 0 {
		return nil
	}
	poc := 0
	for j := 1; j < n; j++ {
		if vol[j] > vol[poc] {
			poc = j
		}
	}
	loJ, hiJ := poc, poc
	acc := vol[poc]
	target := 0.7 * total
	for acc < target {
		up := -1.0
		dn := -1.0
		if hiJ+1 < n {
			up = vol[hiJ+1]
		}
		if loJ-1 >= 0 {
			dn = vol[loJ-1]
		}
		if up < 0 && dn < 0 {
			break
		}
		if up >= dn {
			hiJ++
			acc += up
		} else {
			loJ--
			acc += dn
		}
	}
	rows := make([]ProfileRow, 0, n)
	nzSum := 0.0
	nzCount := 0
	for j := 0; j < n; j++ {
		if vol[j] > 0 {
			nzSum += vol[j]
			nzCount++
			rows = append(rows, ProfileRow{
				Price:  (float64(i0+j) + 0.5) * vb,
				Volume: vol[j],
				Ratio:  vol[j] / total,
			})
		}
	}
	meanNZ := 0.0
	if nzCount > 0 {
		meanNZ = nzSum / float64(nzCount)
	}
	type hvnItem struct {
		price float64
		vol   float64
	}
	hvn := make([]hvnItem, 0, 8)
	if meanNZ > 0 {
		for j := 0; j < n; j++ {
			if vol[j] < vpHvnMinRatio*meanNZ {
				continue
			}
			prev := 0.0
			next := 0.0
			if j > 0 {
				prev = vol[j-1]
			}
			if j+1 < n {
				next = vol[j+1]
			}
			if vol[j] >= prev && vol[j] >= next {
				hvn = append(hvn, hvnItem{price: (float64(i0+j) + 0.5) * vb, vol: vol[j]})
			}
		}
		sort.Slice(hvn, func(a, b int) bool { return hvn[a].vol > hvn[b].vol })
		if len(hvn) > 8 {
			hvn = hvn[:8]
		}
	}
	hvnPrices := make([]float64, 0, len(hvn))
	for _, item := range hvn {
		hvnPrices = append(hvnPrices, item.price)
	}
	return &VolumeProfile{
		Method: "estimated",
		Bin:    vb,
		Hours:  hours,
		POC:    (float64(i0+poc) + 0.5) * vb,
		VAL:    float64(i0+loJ) * vb,
		VAH:    float64(i0+hiJ+1) * vb,
		Total:  total,
		Rows:   rows,
		HVN:    hvnPrices,
	}
}
