package quotes

// 美债收益率日线（东方财富数据中心公开接口，免登录）。
//
// 来源链路（2026-12 实测）：data.eastmoney.com/cjsj/zmgzsyl.html 页面脚本
// newstatic/js/cjsj/zmgzsyl.js 调用 datacenter-web.eastmoney.com/api/data/v1/get，
// reportName=RPTA_WEB_TREASURYYIELD，token 是该公开页面脚本里内嵌的静态 web token。
// 字段名与含义的映射直接取自页面脚本的 chartdata 定义：
//
//	EMM00588704 中国2年  EMM00166462 中国5年  EMM00166466 中国10年  EMM00166469 中国30年
//	EMG00001306  美国2年  EMG00001308 美国5年  EMG00001310 美国10年  EMG00001312 美国30年
//
// 上游按 SOLAR_DATE 降序返回，这里转成时间升序。token 若被上游轮换，本维度自动
// 降级为缺失并在量化结果中如实披露，不影响其余结论。

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"time"
)

const (
	defaultDatacenterBase = "https://datacenter-web.eastmoney.com"
	treasuryReportName    = "RPTA_WEB_TREASURYYIELD"
	// treasuryWebToken 公开页面脚本内的静态 web token（非用户凭据）。
	treasuryWebToken = "894050c76af8597a853f5b408b759f5d"
	// treasuryRows 取最近约 5 年日线；美债日频且缓存 3 小时，足够因子检验使用。
	treasuryRows = 1300
)

// TreasuryPoint 一个交易日的中美关键期限国债收益率（单位：%）。
type TreasuryPoint struct {
	Date  string
	US2Y  float64
	US5Y  float64
	US10Y float64
	US30Y float64
}

// USTreasury 取中美国债收益率日线（缓存 3 小时，升序返回）。
func (c *Client) USTreasury(ctx context.Context) ([]TreasuryPoint, error) {
	q := url.Values{}
	q.Set("reportName", treasuryReportName)
	q.Set("columns", "ALL")
	q.Set("sortColumns", "SOLAR_DATE")
	q.Set("sortTypes", "-1")
	q.Set("token", treasuryWebToken)
	q.Set("pageNumber", "1")
	q.Set("pageSize", strconv.Itoa(treasuryRows))
	q.Set("source", "WEB")
	body, err := c.get(ctx, c.dcBase+"/api/data/v1/get?"+q.Encode(), 3*time.Hour)
	if err != nil {
		return nil, fmt.Errorf("美债收益率请求失败：%w", err)
	}
	return ParseTreasury(body)
}

// ParseTreasury 解析 datacenter API 响应并按日期升序输出。
func ParseTreasury(body []byte) ([]TreasuryPoint, error) {
	var env struct {
		Success bool `json:"success"`
		Result  *struct {
			Data []struct {
				SOLAR_DATE string           `json:"SOLAR_DATE"`
				US2Y       *json.RawMessage `json:"EMG00001306"`
				US5Y       *json.RawMessage `json:"EMG00001308"`
				US10Y      *json.RawMessage `json:"EMG00001310"`
				US30Y      *json.RawMessage `json:"EMG00001312"`
			} `json:"data"`
		} `json:"result"`
		Message string `json:"message"`
	}
	if err := json.Unmarshal(body, &env); err != nil {
		return nil, fmt.Errorf("美债收益率解析失败：%w", err)
	}
	if !env.Success || env.Result == nil || len(env.Result.Data) == 0 {
		msg := strings.TrimSpace(env.Message)
		if msg == "" {
			msg = "无数据"
		}
		return nil, errors.New("美债收益率上游返回异常：" + msg)
	}
	out := make([]TreasuryPoint, 0, len(env.Result.Data))
	for _, row := range env.Result.Data {
		p := TreasuryPoint{
			Date:  strings.TrimSpace(strings.SplitN(row.SOLAR_DATE, " ", 2)[0]),
			US2Y:  treasuryRaw(row.US2Y),
			US5Y:  treasuryRaw(row.US5Y),
			US10Y: treasuryRaw(row.US10Y),
			US30Y: treasuryRaw(row.US30Y),
		}
		if p.Date == "" || p.US10Y <= 0 {
			continue
		}
		out = append(out, p)
	}
	if len(out) == 0 {
		return nil, errors.New("美债收益率无有效数据")
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].Date < out[j].Date })
	// 去掉重复日期（上游偶发同日多行时保最后一条）。
	dedup := out[:0]
	for _, p := range out {
		if len(dedup) > 0 && dedup[len(dedup)-1].Date == p.Date {
			dedup[len(dedup)-1] = p
			continue
		}
		dedup = append(dedup, p)
	}
	return dedup, nil
}

func treasuryRaw(raw *json.RawMessage) float64 {
	if raw == nil {
		return 0
	}
	v, ok := rawFloat(*raw)
	if !ok {
		return 0
	}
	return v
}
