package ha

import (
	"sync"

	"stickykee/server/internal/ha/model"
)

// StateStore 缓存单个 HA 实例的实体状态快照，并在更新时通知订阅者。
type StateStore struct {
	mu       sync.RWMutex
	entities map[string]model.EntityState
	notifs   map[string]model.EntityState // 合成的 persistent_notification 实体（见 SetNotifications）
	onChange func(entityID string)
	onRemove func(ids []string) // 全量同步时发现已被 HA 删除的实体（增量帧无法表达删除）
}

// NewStateStore 构造缓存。
func NewStateStore() *StateStore {
	return &StateStore{
		entities: map[string]model.EntityState{},
		notifs:   map[string]model.EntityState{},
	}
}

// SetOnChange 设置实体变更回调（幂等覆盖）。回调不得阻塞 HA 读取循环。
func (s *StateStore) SetOnChange(fn func(string)) {
	s.mu.Lock()
	s.onChange = fn
	s.mu.Unlock()
}

// SetOnRemove 设置「实体已从 HA 消失」回调（全量同步比对得出）。
// 只靠 state_changed 增量无法感知删除/改名：旧实体会永远滞留在缓存与前端，
// 表现为状态长期过时。回调同样不得阻塞 HA 读取循环。
func (s *StateStore) SetOnRemove(fn func([]string)) {
	s.mu.Lock()
	s.onRemove = fn
	s.mu.Unlock()
}

// Replace 全量替换快照。合成通知独立于 get_states，重灌进新快照避免被清掉。
// 对新增/状态变化的实体触发 onChange：realtime 每次建连（含用户首次配置 HA token 后
// 才新建的连接）都经 get_states 全量 Replace。此前 Replace 不通知，导致「WS 先于快照
// 就绪连上」的端永远等不到首帧全量（普通用户配置 token 后立即重连即命中）；现在首次
// 同步（旧快照为空）会把全量实体入列广播，重连时旧快照已存在则仅变化实体入列，
// 避免每次重连都全量广播。
func (s *StateStore) Replace(all []model.EntityState) {
	s.mu.Lock()
	old := s.entities
	next := make(map[string]model.EntityState, len(all)+len(s.notifs))
	changed := make([]string, 0, len(all))
	for _, e := range all {
		next[e.EntityID] = e
		if prev, ok := old[e.EntityID]; !ok || !sameState(prev, e) {
			changed = append(changed, e.EntityID)
		}
	}
	for id, e := range s.notifs {
		next[id] = e
	}
	// 旧快照里存在、新快照里消失的实体：HA 侧已删除/改名，需显式通知前端摘除。
	removed := make([]string, 0)
	for id := range old {
		if _, ok := next[id]; !ok {
			removed = append(removed, id)
		}
	}
	s.entities = next
	fn := s.onChange
	rmFn := s.onRemove
	s.mu.Unlock()
	if fn != nil {
		for _, id := range changed {
			fn(id)
		}
	}
	if rmFn != nil && len(removed) > 0 {
		rmFn(removed)
	}
}

// SetNotifications 全量替换合成通知集合。仅用于订阅初始的 current 推送；
// 增量推送（added/updated/removed）分别走 UpsertNotifications / RemoveNotifications。
// HA 2022.3 起 persistent_notification
// 不再是实体，由 Realtime 经 HA WS API（persistent_notifications/get）拉取后
// 合成为实体注入，使其像普通实体一样进入快照与增量推送，前端零改动。
// 新增/变化触发 onChange（驱动前端增量）；被清除的直接移除（前端 dismiss 后
// 的全量刷新会感知，HA 侧他途清除依赖下次全量同步）。
func (s *StateStore) SetNotifications(list []model.EntityState) {
	s.mu.Lock()
	newMap := make(map[string]model.EntityState, len(list))
	for _, e := range list {
		newMap[e.EntityID] = e
	}
	changed := make([]string, 0, len(newMap))
	for id, e := range newMap {
		if prev, ok := s.notifs[id]; !ok || !sameState(prev, e) {
			changed = append(changed, id)
		}
	}
	for id := range s.notifs {
		if _, ok := newMap[id]; !ok {
			delete(s.notifs, id)
			delete(s.entities, id)
		}
	}
	for id, e := range newMap {
		s.notifs[id] = e
		s.entities[id] = e
	}
	fn := s.onChange
	s.mu.Unlock()
	if fn != nil {
		for _, id := range changed {
			fn(id)
		}
	}
}

// UpsertNotifications 按增量合并合成通知（HA 的 added/updated 推送只含受影响的通知）：
// 已存在则覆盖、不存在则插入；新增/变化触发 onChange。
func (s *StateStore) UpsertNotifications(list []model.EntityState) {
	s.mu.Lock()
	changed := make([]string, 0, len(list))
	for _, e := range list {
		if prev, ok := s.notifs[e.EntityID]; !ok || !sameState(prev, e) {
			changed = append(changed, e.EntityID)
		}
		s.notifs[e.EntityID] = e
		s.entities[e.EntityID] = e
	}
	fn := s.onChange
	s.mu.Unlock()
	if fn != nil {
		for _, id := range changed {
			fn(id)
		}
	}
}

// RemoveNotifications 按实体 id 摘除合成通知（HA 的 removed 推送只含被删的那条）。
// 摘除后该合成实体不再进入快照与增量推送。
func (s *StateStore) RemoveNotifications(ids []string) {
	s.mu.Lock()
	removed := make([]string, 0, len(ids))
	for _, id := range ids {
		if _, ok := s.notifs[id]; ok {
			delete(s.notifs, id)
			delete(s.entities, id)
			removed = append(removed, id)
		}
	}
	fn := s.onChange
	s.mu.Unlock()
	if fn != nil {
		for _, id := range removed {
			fn(id)
		}
	}
}

// sameState 判定两个实体状态是否等价（通知重灌时避免无谓的推送）。
func sameState(a, b model.EntityState) bool {
	return a.EntityID == b.EntityID && a.State == b.State &&
		a.LastUpdated.Equal(b.LastUpdated) && string(a.Attributes) == string(b.Attributes)
}

// Apply 应用单实体状态。
func (s *StateStore) Apply(e model.EntityState) {
	s.mu.Lock()
	s.entities[e.EntityID] = e
	fn := s.onChange
	s.mu.Unlock()
	if fn != nil {
		fn(e.EntityID)
	}
}

// Get 读取单个实体状态。
func (s *StateStore) Get(id string) (model.EntityState, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	e, ok := s.entities[id]
	return e, ok
}

// Snapshot 返回全部实体状态（拍快）。
func (s *StateStore) Snapshot() []model.EntityState {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]model.EntityState, 0, len(s.entities))
	for _, e := range s.entities {
		out = append(out, e)
	}
	return out
}

// GetMany 按 id 批量读取（只取一次读锁）；不存在的 id 跳过。
// 供增量合并器一次取齐一批实体，避免逐个加锁。
func (s *StateStore) GetMany(ids []string) []model.EntityState {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]model.EntityState, 0, len(ids))
	for _, id := range ids {
		if e, ok := s.entities[id]; ok {
			out = append(out, e)
		}
	}
	return out
}
