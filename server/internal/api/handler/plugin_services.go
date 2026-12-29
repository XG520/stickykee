package handler

// 插件能力适配：把服务端已有能力（通知 / AI / HA 只读数据 / 传感器发布）
// 包装为 plugin 包定义的接口，注入功能插件的执行过程。
// 插件永远不直接持有凭据：动作只声明「要什么」，由这里用调用者（或安装者）身份完成。

import (
	"context"
	"encoding/json"
	"errors"
	"net/url"
	"regexp"
	"sort"
	"strings"
	"time"

	"stickykee/server/internal/ha"
	"stickykee/server/internal/ha/model"
	"stickykee/server/internal/store"
)

// pluginNotifier 走统一通知中心（微信 / 企业微信 / 钉钉 / QQ / 邮件）。
type pluginNotifier struct{ svc *NotifyService }

func (n pluginNotifier) Send(ctx context.Context, title, content string) error {
	if n.svc == nil {
		return errors.New("服务端通知服务不可用")
	}
	res, err := n.svc.Send(ctx, title, content, nil)
	if err != nil {
		return err
	}
	if len(res.Sent) > 0 {
		return nil
	}
	if len(res.Channels) == 0 {
		return errors.New("没有已启用的通知渠道，请先在「设置 → 通知渠道」开启至少一个")
	}
	// 有渠道但全部失败：把每个渠道的错误一起带回，便于排查。
	msgs := make([]string, 0, len(res.Channels))
	for _, c := range res.Channels {
		if !c.OK {
			msgs = append(msgs, c.Channel+"："+c.Error)
		}
	}
	return errors.New("通知发送失败（" + strings.Join(msgs, "；") + "）")
}

// pluginAI 复用服务端 AI 转发（按用户名解析配置，密钥不出服务端）。
type pluginAI struct{ ai *AI }

func (a pluginAI) Complete(ctx context.Context, username string, messages []map[string]any, temperature float64) (string, error) {
	if a.ai == nil {
		return "", errors.New("服务端 AI 服务不可用")
	}
	return a.ai.CompleteByUser(ctx, username, messages, temperature)
}

// pluginData 服务端只读数据：当前实例的实体状态与已配置实例列表。
type pluginData struct {
	manager *ha.Manager
	repo    *store.InstanceRepo
	user    string
}

var pluginEntityRe = regexp.MustCompile(`^[a-z_]+\.[a-z0-9_]+$`)

func (d pluginData) Entities(ctx context.Context) ([]map[string]any, error) {
	if d.manager == nil {
		return nil, errors.New("Home Assistant 未配置")
	}
	id, err := d.activeID(ctx)
	if err != nil {
		return nil, err
	}
	states, err := d.states(ctx, id)
	if err != nil {
		return nil, err
	}
	out := make([]map[string]any, 0, len(states))
	for _, st := range states {
		out = append(out, pluginEntityState(st))
	}
	// 固定按 entity_id 排序：REST 返回顺序不保证稳定，列表页需要确定性顺序
	sort.Slice(out, func(i, j int) bool {
		return out[i]["entity_id"].(string) < out[j]["entity_id"].(string)
	})
	return out, nil
}

func (d pluginData) Entity(ctx context.Context, entityID string) (map[string]any, error) {
	if d.manager == nil {
		return nil, errors.New("Home Assistant 未配置")
	}
	entityID = strings.TrimSpace(entityID)
	if !pluginEntityRe.MatchString(entityID) {
		return nil, errors.New("实体 id 不合法：" + entityID)
	}
	id, err := d.activeID(ctx)
	if err != nil {
		return nil, err
	}
	if d.user == "" {
		return nil, errors.New("缺少调用者身份，无法读取实体")
	}
	rest, err := d.manager.RestForUser(ctx, id, d.user)
	if err != nil {
		return nil, err
	}
	st, err := rest.GetState(ctx, entityID)
	if err != nil {
		return nil, err
	}
	return pluginEntityState(st), nil
}

func (d pluginData) Instances(ctx context.Context) ([]map[string]any, error) {
	if d.repo == nil {
		return nil, errors.New("实例仓储不可用")
	}
	list, err := d.repo.List(ctx)
	if err != nil {
		return nil, err
	}
	out := make([]map[string]any, 0, len(list))
	for _, i := range list {
		out = append(out, map[string]any{
			"id":       i.ID,
			"name":     i.Name,
			"url":      i.URL,
			"enabled":  i.Enabled,
			"active":   i.Active,
			"skip_tls": i.SkipTLS,
		})
	}
	return out, nil
}

func (d pluginData) activeID(ctx context.Context) (int64, error) {
	id, err := d.manager.ActiveID(ctx)
	if err != nil {
		return 0, err
	}
	if id <= 0 {
		return 0, errors.New("尚未选择 Home Assistant 实例")
	}
	return id, nil
}

// states 优先按调用者身份走 REST（权威数据）；没有身份时退回后端实时快照。
func (d pluginData) states(ctx context.Context, id int64) ([]model.EntityState, error) {
	if d.user != "" {
		if rest, err := d.manager.RestForUser(ctx, id, d.user); err == nil {
			return rest.GetStates(ctx)
		}
	}
	return d.manager.Snapshot(ctx, id)
}

func pluginEntityState(st model.EntityState) map[string]any {
	var attrs any
	if len(st.Attributes) > 0 {
		_ = json.Unmarshal(st.Attributes, &attrs)
	}
	name := st.EntityID
	state := st.State
	if m, ok := attrs.(map[string]any); ok {
		if fn, ok := m["friendly_name"].(string); ok && strings.TrimSpace(fn) != "" {
			name = fn
		}
	}
	domain := st.EntityID
	if i := strings.Index(domain, "."); i > 0 {
		domain = domain[:i]
	}
	return map[string]any{
		"entity_id":    st.EntityID,
		"name":         name,
		"domain":       domain,
		"state":        state,
		"attributes":   attrs,
		"last_changed": st.LastChanged.Format(time.RFC3339),
		"last_updated": st.LastUpdated.Format(time.RFC3339),
	}
}

// pluginPublisher 以插件安装者身份把定时任务结果发布为 HA 传感器状态。
type pluginPublisher struct {
	manager *ha.Manager
	user    string
}

func (p pluginPublisher) Publish(ctx context.Context, entityID, state string, attributes map[string]any) error {
	if p.manager == nil {
		return errors.New("Home Assistant 未配置")
	}
	if p.user == "" {
		return errors.New("插件没有安装者信息，无法发布传感器")
	}
	id, err := p.manager.ActiveID(ctx)
	if err != nil {
		return err
	}
	if id <= 0 {
		return errors.New("尚未选择 Home Assistant 实例")
	}
	rest, err := p.manager.RestForUser(ctx, id, p.user)
	if err != nil {
		return err
	}
	payload := map[string]any{"state": state, "attributes": attributes}
	return rest.PostJSON(ctx, "/api/states/"+url.PathEscape(entityID), payload, nil)
}
