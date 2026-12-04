// 实时实体组合式：各卡片复用，避免重复订阅逻辑。
import { computed } from 'vue'
import { store, backendOnline, entityList, refreshEntities, avatarForEntity } from '@/store'
import { attr, personStateInfo } from '@/utils/entities'

export function useEntities() {
  // 列表视图用 store 维护的 entityList（shallowRef）：只有实体集合增删时才变，
  // 单条状态推送不会让所有遍历全表的组件重算。
  // 需要「按实体细粒度订阅」的场景请直接读 entityStates[id]。
  const all = computed(() => entityList.value)
  const hasData = computed(() => backendOnline.value && all.value.length > 0)

  // 首次进入视图时兜底拉取一次实体。返回 resolve 便于调用方 await。
  function ensureLoaded() {
    if (store.ready && store.activeID > 0) return refreshEntities(store.activeID)
    return Promise.resolve([])
  }

  return { all, hasData, backendOnline, ensureLoaded }
}

// 从 person/device_tracker 实体的 attributes 提取带经纬度的位置标记（地图卡用）。
export function usePersonMarkers() {
  const { all, hasData } = useEntities()
  const markers = computed(() => {
    if (!hasData.value) return []
    return all.value
      .filter((e) => e.domain === 'person' || e.domain === 'device_tracker')
      .map((e) => {
        // 状态仅由实体 state 决定（personStateInfo），与位置展示逻辑解耦；
        // 与人员信息卡共用同一解析器，保证「卡片在家/离家」与「地图标记底色」永不漂移。
        const st = personStateInfo(e.state)
        return {
          entity_id: e.entity_id,
          name: e.friendly_name || e.entity_id,
          domain: e.domain,
          // away=true 表示「非在家」（含离家与未知），用于标记灰底；在家为绿底
          away: !st.home,
          stateHome: st.home,
          stateLabel: st.label,
          lat: Number(attr(e, 'latitude')) || null,
          lng: Number(attr(e, 'longitude')) || null,
          picture: attr(e, 'entity_picture') || '',
          // 用户在设置里关联该实体后，地图标记优先展示其自定义头像
          avatar: avatarForEntity(e.entity_id),
          location: attr(e, 'location_name') || attr(e, 'source') || e.state,
        }
      })
      .filter((m) => Number.isFinite(m.lat) && Number.isFinite(m.lng))
  })
  return markers
}

// HA 家的范围/区域（zone 实体），用于地图展示家的位置与半径。
export function useZones() {
  const { all, hasData } = useEntities()
  const zones = computed(() => {
    if (!hasData.value) return []
    return all.value
      .filter((e) => e.domain === 'zone')
      .map((e) => ({
        entity_id: e.entity_id,
        name: e.friendly_name || e.entity_id,
        home: e.entity_id === 'zone.home',
        lat: Number(attr(e, 'latitude')) || null,
        lng: Number(attr(e, 'longitude')) || null,
        radius: Number(attr(e, 'radius')) || 100,
      }))
      .filter((z) => Number.isFinite(z.lat) && Number.isFinite(z.lng))
  })
  return zones
}