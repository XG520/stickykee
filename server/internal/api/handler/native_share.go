package handler

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
)

// NativeShareFormat 原生 APK 仪表盘布局共享载荷格式。
// 载荷为 JSON 对象：{format, version, launcher: LauncherLayout, dashboard: CardLayout}。
// launcher 与 dashboard 至少存在其一。
const NativeShareFormat = "sticky_native_layout"

// nativeShareParts 权限过滤后的原生布局片段（各自为合法 JSON 文本，用于写 /prefs 键）。
type nativeShareParts struct {
	Launcher    string
	Dashboard   string
	HasLauncher bool
	HasDash     bool
	Skipped     int // 因实体不存在或当前用户无权限而被解绑的绑定数
}

// sanitizeNativeShare 解析并过滤原生布局共享载荷：
//   - 桌面 launcher.pages[].items[]：entityId / onlineSensor / remoteKeys[].entity；
//     无权限的 icon（唯一绑定就是 entityId）整项移除；预设卡/遥控卡保留布局但解绑实体；
//   - 原生卡片 dashboard.pages[].cards[]：bindings[].entity / keys[].entity 无权限则移除绑定；
//   - allowed 为 nil 时只做结构校验，不解绑（测试/无条件场景）。
//
// 所有无权实体只解绑或移除，不会写入接收方 /prefs，避免越权看到或控制实体。
func sanitizeNativeShare(raw string, allowed func(string) bool) (nativeShareParts, error) {
	var out nativeShareParts
	var root map[string]json.RawMessage
	if err := json.Unmarshal([]byte(raw), &root); err != nil {
		return out, errors.New("invalid native share payload")
	}
	var format string
	if b, ok := root["format"]; ok {
		_ = json.Unmarshal(b, &format)
	}
	if format != NativeShareFormat {
		return out, errors.New("unsupported native share format")
	}
	allow := func(eid string) bool {
		eid = strings.TrimSpace(eid)
		if eid == "" || allowed == nil {
			return true
		}
		return allowed(eid)
	}

	if lraw, ok := root["launcher"]; ok && len(lraw) > 0 && string(lraw) != "null" {
		cleaned, skipped, err := filterLauncherLayout(lraw, allow)
		if err != nil {
			return out, err
		}
		b, err := json.Marshal(cleaned)
		if err != nil {
			return out, err
		}
		out.Launcher = string(b)
		out.HasLauncher = true
		out.Skipped += skipped
	}
	if draw, ok := root["dashboard"]; ok && len(draw) > 0 && string(draw) != "null" {
		cleaned, skipped, err := filterCardLayout(draw, allow)
		if err != nil {
			return out, err
		}
		b, err := json.Marshal(cleaned)
		if err != nil {
			return out, err
		}
		out.Dashboard = string(b)
		out.HasDash = true
		out.Skipped += skipped
	}
	if !out.HasLauncher && !out.HasDash {
		return out, errors.New("native share payload has no layout")
	}
	return out, nil
}

// filterLauncherLayout 过滤桌面布局中的实体引用。
func filterLauncherLayout(raw json.RawMessage, allow func(string) bool) (map[string]any, int, error) {
	var layout map[string]any
	if err := json.Unmarshal(raw, &layout); err != nil {
		return nil, 0, errors.New("invalid launcher layout")
	}
	skipped := 0
	filterItem := func(v any) (map[string]any, bool) {
		item, ok := v.(map[string]any)
		if !ok {
			return nil, false
		}
		kind, _ := item["kind"].(string)
		// widget 的 entityId 可能是卡片标识而非 HA 实体（实体绑定在绑定列表里），不做实体过滤
		if eid, _ := item["entityId"].(string); kind != "widget" && strings.TrimSpace(eid) != "" && !allow(eid) {
			skipped++
			// 实体图标只承载一个实体，解绑后无内容可展示：直接移除该项
			if kind == "icon" {
				return nil, false
			}
			item["entityId"] = ""
		}
		if os, _ := item["onlineSensor"].(string); strings.TrimSpace(os) != "" && !allow(os) {
			skipped++
			item["onlineSensor"] = ""
		}
		if rks, ok := item["remoteKeys"].([]any); ok {
			kept := make([]any, 0, len(rks))
			for _, rv := range rks {
				rk, ok := rv.(map[string]any)
				if !ok {
					continue
				}
				if eid, _ := rk["entity"].(string); strings.TrimSpace(eid) != "" && !allow(eid) {
					skipped++
					continue
				}
				kept = append(kept, rk)
			}
			item["remoteKeys"] = kept
		}
		return item, true
	}

	if pages, ok := layout["pages"].([]any); ok {
		for _, pv := range pages {
			page, ok := pv.(map[string]any)
			if !ok {
				continue
			}
			items, ok := page["items"].([]any)
			if !ok {
				continue
			}
			kept := make([]any, 0, len(items))
			for _, iv := range items {
				if item, keep := filterItem(iv); keep {
					kept = append(kept, item)
				}
			}
			page["items"] = kept
		}
	}
	if dock, ok := layout["dock"].([]any); ok {
		kept := make([]any, 0, len(dock))
		for _, iv := range dock {
			if item, keep := filterItem(iv); keep {
				kept = append(kept, item)
			}
		}
		layout["dock"] = kept
	}
	return layout, skipped, nil
}

// filterCardLayout 过滤原生卡片布局中的实体绑定。
func filterCardLayout(raw json.RawMessage, allow func(string) bool) (map[string]any, int, error) {
	var layout map[string]any
	if err := json.Unmarshal(raw, &layout); err != nil {
		return nil, 0, errors.New("invalid card layout")
	}
	skipped := 0
	filterEntityList := func(card map[string]any, key string) {
		list, ok := card[key].([]any)
		if !ok {
			return
		}
		kept := make([]any, 0, len(list))
		for _, bv := range list {
			bm, ok := bv.(map[string]any)
			if !ok {
				continue
			}
			if eid, _ := bm["entity"].(string); strings.TrimSpace(eid) != "" && !allow(eid) {
				skipped++
				continue
			}
			kept = append(kept, bm)
		}
		card[key] = kept
	}
	if pages, ok := layout["pages"].([]any); ok {
		for _, pv := range pages {
			page, ok := pv.(map[string]any)
			if !ok {
				continue
			}
			cards, ok := page["cards"].([]any)
			if !ok {
				continue
			}
			for _, cv := range cards {
				card, ok := cv.(map[string]any)
				if !ok {
					continue
				}
				filterEntityList(card, "bindings")
				filterEntityList(card, "keys")
			}
		}
	}
	return layout, skipped, nil
}

// nativeShareAllowed 返回「接收方当前可绑定该实体」的校验函数：
//   - 记账实体需接收方具备记账查看权限（FinanceEntityVisible）；
//   - 若 HA 实时快照可用，实体还必须真实存在（避免把不存在/已删除的实体绑进布局）。
//
// 快照不可用（实例未同步/离线）时只做权限校验，不下结论说实体不存在。
func (h *Im) nativeShareAllowed(ctx context.Context) func(string) bool {
	var known map[string]bool
	if h.ha != nil {
		if id, err := h.ha.ActiveID(ctx); err == nil {
			if snap, _, serr := h.ha.SnapshotInfo(ctx, id); serr == nil && len(snap) > 0 {
				known = make(map[string]bool, len(snap))
				for _, s := range snap {
					known[s.EntityID] = true
				}
			}
		}
	}
	return func(entityID string) bool {
		entityID = strings.TrimSpace(entityID)
		if entityID == "" {
			return true
		}
		if !FinanceEntityVisible(ctx, h.userPrefs, entityID) {
			return false
		}
		if known != nil && !known[entityID] {
			return false
		}
		return true
	}
}
