package handler

// 行情接口的降采样与统计口径回归。

import (
	"testing"

	"stickykee/server/internal/jdfinance"
)

func mkPoints(values ...float64) []jdfinance.GoldPoint {
	out := make([]jdfinance.GoldPoint, 0, len(values))
	for i, v := range values {
		out = append(out, jdfinance.GoldPoint{T: "07:" + string(rune('0'+i%10)), V: v})
	}
	return out
}

func TestDownsampleGoldKeepsEndpoints(t *testing.T) {
	src := mkPoints(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
	out := downsampleGold(src, 4)
	if len(out) != 4 {
		t.Fatalf("点数 = %d，期望 4", len(out))
	}
	if out[0].V != 1 || out[len(out)-1].V != 10 {
		t.Errorf("首尾点必须保留：%v → %v", out[0].V, out[len(out)-1].V)
	}
	// 必须保持时间顺序，否则三条序列会错位
	for i := 1; i < len(out); i++ {
		if out[i].V < out[i-1].V {
			t.Fatalf("顺序被打乱：%v 之后出现 %v", out[i-1].V, out[i].V)
		}
	}
}

func TestDownsampleGoldShortSeriesUnchanged(t *testing.T) {
	src := mkPoints(1, 2, 3)
	if got := downsampleGold(src, 320); len(got) != 3 {
		t.Errorf("短序列不该被改动，点数 = %d", len(got))
	}
	if got := downsampleGold(nil, 10); len(got) != 0 {
		t.Errorf("空序列应返回空")
	}
}

func TestSpreadStats(t *testing.T) {
	pts := mkPoints(-2.21, -1.0, -3.5, 0.5)
	if got := minGold(pts).V; got != -3.5 {
		t.Errorf("最小值 = %v，期望 -3.5", got)
	}
	if got := maxGold(pts).V; got != 0.5 {
		t.Errorf("最大值 = %v，期望 0.5", got)
	}
	want := (-2.21 - 1.0 - 3.5 + 0.5) / 4
	if got := avgGold(pts); got > want+1e-9 || got < want-1e-9 {
		t.Errorf("均值 = %v，期望 %v", got, want)
	}
	if avgGold(nil) != 0 {
		t.Errorf("空序列均值应为 0")
	}
}
