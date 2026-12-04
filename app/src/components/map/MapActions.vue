<template>
  <!-- 工具栏形态：桌面端与嵌入式地图卡沿用图标按钮，保持原有尺寸与位置 -->
  <template v-if="variant === 'toolbar'">
    <button class="hc-map-tool" :class="routeOpen ? 'text-primary border-primary/40' : ''" aria-label="路线规划" title="路线规划（驾车/骑行/公交/步行）" @click="$emit('route')">
      <span class="material-symbols-outlined text-base">route</span>
    </button>
    <button class="hc-map-tool" :class="trackOpen ? 'text-primary border-primary/40' : ''" aria-label="轨迹回放" title="移动轨迹回放（选人员+时间范围生成轨迹）" @click="$emit('track')">
      <span class="material-symbols-outlined text-base">timeline</span>
    </button>
    <button class="hc-map-tool" aria-label="聚焦家的范围" title="聚焦家的范围与所有成员" @click="$emit('fit')">
      <span class="material-symbols-outlined text-base">center_focus</span>
    </button>
    <button class="hc-map-primary" :disabled="locating" @click="$emit('locate')">
      <span v-if="locating" class="hc-map-spin"></span>
      <span v-else class="material-symbols-outlined text-base">my_location</span>
      {{ locating ? '定位中…' : '更新位置' }}
    </button>
  </template>

  <!-- 底部操作条形态：移动端全幅地图，紧凑图标键 + 主按钮，落在拇指区 -->
  <template v-else>
    <button class="hc-dock-btn" :class="routeOpen ? 'hc-dock-btn--on' : ''" aria-label="路线规划" title="路线规划" @click="$emit('route')">
      <span class="material-symbols-outlined text-lg">route</span>
    </button>
    <button class="hc-dock-btn" :class="trackOpen ? 'hc-dock-btn--on' : ''" aria-label="轨迹回放" title="移动轨迹回放" @click="$emit('track')">
      <span class="material-symbols-outlined text-lg">timeline</span>
    </button>
    <button class="hc-dock-btn" aria-label="聚焦家的范围" title="聚焦家的范围与所有成员" @click="$emit('fit')">
      <span class="material-symbols-outlined text-lg">center_focus</span>
    </button>
    <button class="hc-dock-primary" :disabled="locating" @click="$emit('locate')">
      <span v-if="locating" class="hc-map-spin"></span>
      <span v-else class="material-symbols-outlined text-base">my_location</span>
      <span class="hc-dock-primary__text">{{ locating ? '定位中…' : '更新位置' }}</span>
    </button>
  </template>
</template>

<script setup>
// 地图操作组：同一套逻辑（路线 / 聚焦 / 更新位置）提供两种形态。
// toolbar = 桌面端与卡片内嵌（图标按钮）；dock = 移动端全幅地图底部操作条（紧凑图标键 + 主按钮）。
defineProps({
  variant: { type: String, default: 'toolbar' }, // 'toolbar' | 'dock'
  locating: { type: Boolean, default: false },
  routeOpen: { type: Boolean, default: false },
  trackOpen: { type: Boolean, default: false },
})
defineEmits(['route', 'track', 'fit', 'locate'])
</script>

<style scoped>
/* 桌面/卡片形态：与原工具条按钮同尺寸，避免布局跳动 */
.hc-map-tool {
  height: 32px;
  padding: 0 10px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: rgb(var(--c-surface));
  border: 1px solid rgb(var(--c-border));
  color: rgb(var(--c-on-surface));
  transition: background-color .15s ease, color .15s ease, border-color .15s ease;
}
.hc-map-tool:hover { background: rgb(var(--c-surface-hover, var(--c-surface-alt))); }
.hc-map-primary {
  height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  background: rgb(var(--c-primary));
  color: rgb(var(--c-on-primary));
  font-size: 12px;
  font-weight: 600;
  transition: opacity .15s ease;
}
.hc-map-primary:hover { opacity: .92; }
.hc-map-primary:disabled { opacity: .6; }

/* 底部操作条形态：40px 图标键，紧凑但仍是可靠的点击热区 */
.hc-dock-btn {
  flex: 0 0 auto;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: rgb(var(--c-surface-alt));
  border: 1px solid rgb(var(--c-border));
  color: rgb(var(--c-muted));
  transition: color .15s ease, border-color .15s ease, background-color .15s ease;
}
.hc-dock-btn:hover { color: rgb(var(--c-on-surface)); }
.hc-dock-btn--on {
  color: rgb(var(--c-primary));
  border-color: rgb(var(--c-primary) / .45);
  background: rgb(var(--c-primary) / .08);
}
.hc-dock-primary {
  flex: 1 1 auto;
  min-width: 0;
  height: 40px;
  border-radius: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  background: rgb(var(--c-primary));
  color: rgb(var(--c-on-primary));
  transition: transform .12s ease, opacity .15s ease;
}
.hc-dock-primary:active { transform: scale(.985); }
.hc-dock-primary:disabled { opacity: .65; }
.hc-dock-primary__text {
  font-family: var(--font-body);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: .01em;
}

.hc-map-spin {
  width: 14px;
  height: 14px;
  border-radius: 9999px;
  border: 2px solid rgb(var(--c-on-primary) / .4);
  border-top-color: rgb(var(--c-on-primary));
  animation: hc-map-spin .8s linear infinite;
}
@keyframes hc-map-spin { to { transform: rotate(360deg); } }
</style>
