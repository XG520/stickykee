<template>
  <div class="space-y-3">
    <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-[11px] text-muted font-body">
      <span>记账、库存、计划共用同一套分类。颜色点亮该模块启用：</span>
      <span v-for="m in modules" :key="m.key" class="inline-flex items-center gap-1">
        <i class="hc-cat-dot on" :class="'hc-cat-dot--' + m.key"></i>{{ m.label }}
      </span>
    </div>

    <div v-for="t in typeTabs" :key="t.value" class="space-y-1.5">
      <div class="flex items-center justify-between">
        <span class="text-xs font-medium text-muted font-body">{{ t.label }}</span>
        <span class="text-[10px] text-faint font-body">{{ rowsOf(t.value).length }} 个</span>
      </div>

      <div class="flex flex-wrap gap-2">
        <!-- 单个分类标签：普通底色，底边一条粗三色横条（蓝/青绿/琥珀各占 1/3 平均分），
             启用的模块段 = 实色，未启用 = 冲淡。从底边即可一眼读出归属。
             点击标签在原位置就地展开配置（不弹窗、不跳浮层）。 -->
        <div
          v-for="c in rowsOf(t.value)"
          :key="c.id"
          class="relative rounded-xl text-xs transition-colors overflow-hidden"
          :class="editingId === c.id ? 'bg-surface-alt border border-primary/50 w-full p-3' : 'bg-surface-alt border border-border border-b-0 px-2.5 pt-1.5 pb-[3px] cursor-pointer hover:border-faint'"
          @click="editingId === c.id ? null : startEdit(c)"
        >
          <!-- 收起态：底边 1px 彩色描边，启用段只向上发光。
               标签自身 overflow-hidden + 圆角，把发光裁在边框内侧，不会超出边框，视觉上与边框一体。 -->
          <div v-if="editingId !== c.id" class="absolute inset-x-[1px] bottom-[1px] h-[1px] flex">
            <div
              v-for="s in barSegs(c)"
              :key="s.key"
              class="flex-1"
              :style="{ background: s.color, boxShadow: s.glow }"
            ></div>
          </div>

          <!-- 收起态：名称行 -->
          <div v-if="editingId !== c.id" class="flex items-center gap-1">
            <span class="material-symbols-outlined text-sm text-muted">{{ c.icon || 'label' }}</span>
            <span class="text-on-surface font-medium">{{ c.name }}</span>
            <span v-if="c.usage" class="text-[10px] text-faint" :title="`已被 ${c.usage} 条业务数据使用`">{{ c.usage }}</span>
            <button
              class="ml-auto w-4 h-4 flex items-center justify-center text-muted hover:text-error"
              title="删除"
              @click.stop="removeCategory(c)"
            >
              <span class="material-symbols-outlined text-[13px]">close</span>
            </button>
          </div>

          <!-- 展开态：原位置就地配置 -->
          <div v-else class="mt-1 space-y-2" @click.stop>
            <div class="flex items-center gap-2">
              <span class="material-symbols-outlined text-sm text-muted">{{ c.icon || 'label' }}</span>
              <input
                :value="form.name"
                placeholder="分类名称"
                class="flex-1 min-w-0 px-2 py-1 rounded-lg bg-surface border border-border text-sm outline-none focus:border-primary"
                @input="form.name = $event.target.value"
              />
              <button class="w-5 h-5 flex items-center justify-center text-muted hover:text-on-surface" title="收起" @click="resetForm">
                <span class="material-symbols-outlined text-base">expand_more</span>
              </button>
            </div>
            <!-- 模块开关：就地展开时放大成可点的胶囊 -->
            <div class="flex items-center gap-1.5">
              <button
                v-for="m in modules"
                :key="m.key"
                class="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg border text-[11px] font-body transition-colors"
                :class="form[m.key] ? 'border-primary/45 bg-primary/10 text-primary' : 'border-border bg-surface text-muted'"
                @click="form[m.key] = !form[m.key]"
              >
                <i class="hc-cat-dot" :class="[('hc-cat-dot--' + m.key), form[m.key] ? 'on' : 'off']"></i>{{ m.label }}
              </button>
              <button
                v-if="c.usage"
                class="ml-auto text-[10px] text-faint font-body"
                :title="`已被 ${c.usage} 条业务数据使用`"
              >已用 {{ c.usage }} 条</button>
            </div>
            <div class="flex items-center justify-end gap-1.5">
              <button
                v-if="editingUsage > 0"
                class="px-2.5 py-1 rounded-lg text-[11px] text-muted border border-border"
                @click="startMigrate(editingCategory)"
              >迁移数据</button>
              <button
                class="px-2.5 py-1 rounded-lg text-[11px] text-muted border border-border hover:text-error"
                @click="removeCategory(c)"
              >删除</button>
              <button class="px-3 py-1 rounded-lg text-[11px] bg-primary text-white disabled:opacity-50" :disabled="saving" @click="saveCategory">
                {{ saving ? '保存中…' : '保存' }}
              </button>
            </div>
          </div>
        </div>
        <span v-if="!rowsOf(t.value).length" class="text-xs text-muted">暂无</span>
      </div>
    </div>

    <!-- 新增分类入口 -->
    <button
      class="mt-1 inline-flex items-center gap-1 text-xs text-primary hover:opacity-80 font-body"
      @click="newCategory"
    >
      <span class="material-symbols-outlined text-base">add</span>新增分类
    </button>

    <!-- 新增态：就地展开的新增面板（与编辑同款，无左上角色点） -->
    <div v-if="popNew" class="mt-2 rounded-xl bg-surface-alt border border-primary/45 p-3 space-y-2">
      <div class="flex items-center gap-2">
        <span class="material-symbols-outlined text-sm text-muted">label</span>
        <input
          v-model="form.name"
          placeholder="分类名称"
          class="flex-1 min-w-0 px-2 py-1 rounded-lg bg-surface border border-border text-sm outline-none focus:border-primary"
        />
        <UiSelect v-model="form.type" class="text-xs shrink-0" :options="typeTabs" />
        <button class="w-5 h-5 flex items-center justify-center text-muted hover:text-on-surface" title="取消" @click="resetForm">
          <span class="material-symbols-outlined text-base">close</span>
        </button>
      </div>
      <div class="flex items-center gap-1.5">
        <button
          v-for="m in modules"
          :key="m.key"
          class="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg border text-[11px] font-body transition-colors"
          :class="form[m.key] ? 'border-primary/45 bg-primary/10 text-primary' : 'border-border bg-surface text-muted'"
          @click="form[m.key] = !form[m.key]"
        >
          <i class="hc-cat-dot" :class="[('hc-cat-dot--' + m.key), form[m.key] ? 'on' : 'off']"></i>{{ m.label }}
        </button>
      </div>
      <div class="flex items-center justify-end">
        <button class="px-3 py-1 rounded-lg text-[11px] bg-primary text-white disabled:opacity-50" :disabled="saving" @click="saveCategory">
          {{ saving ? '保存中…' : '添加' }}
        </button>
      </div>
    </div>

    <div v-if="error" class="text-xs text-error font-body">{{ error }}</div>

    <!-- 迁移 -->
    <div v-if="migrateFrom" class="border-t border-border pt-3 space-y-2">
      <div class="text-xs font-medium text-muted font-body">迁移「{{ migrateFrom.name }}」下的业务数据</div>
      <p class="text-[10px] text-muted font-body">记账流水、周期账单、预算与库存物品会一并迁移到目标分类。</p>
      <div class="flex items-center gap-2">
        <UiSelect v-model="migrateToId" class="flex-1 min-w-0 text-sm" :options="migrateOptions" />
        <button class="px-3 py-1.5 rounded-lg text-xs bg-primary text-white disabled:opacity-50" :disabled="!migrateToId || saving" @click="doMigrate">迁移</button>
        <button class="px-3 py-1.5 rounded-lg text-xs text-muted border border-border" @click="migrateFrom = null">取消</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import api from '@/api'
import UiSelect from '@/components/ui/UiSelect.vue'
import { confirmAction } from '@/composables/useConfirm'
import { toast } from '@/utils/browserCommands'

const props = defineProps({
  categories: { type: Array, default: () => [] },
})
const emit = defineEmits(['changed'])

const typeTabs = [
  { label: '支出分类', value: 'expense' },
  { label: '收入分类', value: 'income' },
]

// 三个圆点分别代表分类在记账 / 库存 / 计划的启用状态（颜色与图例一致）
const modules = [
  { key: 'module_finance', label: '记账', var: '--c-info' },      // 蓝
  { key: 'module_inventory', label: '库存', var: '--c-accent' },  // 青绿
  { key: 'module_plan', label: '计划', var: '--c-primary' },       // 琥珀
]

// 分类标签底边的彩色描边段：记账 / 库存 / 计划 各占 1/3 平均分布（flex-1 等分）。
// 发光配色（柔和高级、深色底上通透不刺眼）：
//   记账 #60A5FA（雾霭蓝）、库存 #34D399（翡翠绿）、计划 #FBBF24（琥珀金）。
// 线条 1px；发光只向上，三层由近到远逐层降低不透明度，形成更高的弥散光。
// 启用段 = 实色 + 向上弥散发光；未启用段 = 透明空白（不带发光）。
function barSegs(c) {
  const defs = [
    { key: 'module_finance', color: '#60A5FA' },
    { key: 'module_inventory', color: '#34D399' },
    { key: 'module_plan', color: '#FBBF24' },
  ]
  return defs.map((d) => {
    if (!c[d.key]) return { key: d.key, color: 'transparent', glow: 'none' }
    return {
      key: d.key,
      color: d.color,
      // 三层向上弥散：近处贴边清晰，远处淡开，被标签 overflow-hidden 裁在边框内
      glow: `0 -1px 2px ${d.color}E6, 0 -3px 8px ${d.color}A6, 0 -6px 16px ${d.color}59`,
    }
  })
}

const error = ref('')
const saving = ref(false)
const editingId = ref(0)
const popNew = ref(false) // 右上角小卡片处于「新增」态
const form = reactive({ name: '', type: 'expense', module_finance: true, module_inventory: false, module_plan: true })
const migrateFrom = ref(null)
const migrateToId = ref(0)

// 展平分类树，补上父分类名称便于区分同名/子分类
const flat = computed(() => {
  const out = []
  for (const root of props.categories || []) {
    out.push({ ...root, parent_name: '' })
    for (const child of root.children || []) out.push({ ...child, parent_name: root.name })
  }
  return out
})

function rowsOf(type) {
  return flat.value.filter((c) => c.type === type)
}

const editingCategory = computed(() => flat.value.find((c) => c.id === editingId.value) || null)
const editingUsage = computed(() => Number(editingCategory.value?.usage || 0))

const migrateOptions = computed(() => {
  const from = migrateFrom.value
  if (!from) return []
  return flat.value
    .filter((c) => c.type === from.type && c.id !== from.id)
    .map((c) => ({ label: c.parent_name ? `${c.parent_name} / ${c.name}` : c.name, value: c.id }))
})

function catPayload(c, overrides = {}) {
  return {
    name: c.name,
    type: c.type,
    parent_id: c.parent_id || 0,
    icon: c.icon || 'label',
    sort: c.sort || 0,
    monthly_budget: c.monthly_budget || 0,
    module_finance: !!c.module_finance,
    module_inventory: !!c.module_inventory,
    module_plan: !!c.module_plan,
    ...overrides,
  }
}

function resetForm() {
  editingId.value = 0
  popNew.value = false
  form.name = ''
  form.type = 'expense'
  form.module_finance = true
  form.module_inventory = false
  form.module_plan = true
  error.value = ''
}

// 新增分类：打开右上角小卡片（与编辑共用同一面板）
function newCategory() {
  popNew.value = true
  editingId.value = 0
  form.name = ''
  form.type = 'expense'
  form.module_finance = true
  form.module_inventory = false
  form.module_plan = true
  error.value = ''
}

function startEdit(c) {
  popNew.value = false
  editingId.value = c.id
  form.name = c.name
  form.type = c.type
  form.module_finance = !!c.module_finance
  form.module_inventory = !!c.module_inventory
  form.module_plan = !!c.module_plan
  error.value = ''
}

async function saveCategory() {
  error.value = ''
  if (!form.name.trim()) {
    error.value = '请填写分类名称'
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      const c = flat.value.find((x) => x.id === editingId.value)
      await api.updateFinanceCategory(editingId.value, catPayload(c, {
        name: form.name.trim(),
        module_finance: form.module_finance,
        module_inventory: form.module_inventory,
        module_plan: form.module_plan,
      }))
    } else {
      await api.createFinanceCategory({
        name: form.name.trim(),
        type: form.type,
        icon: form.type === 'income' ? 'payments' : 'label',
        module_finance: form.module_finance,
        module_inventory: form.module_inventory,
        module_plan: form.module_plan,
      })
    }
    resetForm()
    emit('changed')
  } catch (e) {
    error.value = e.message || '保存失败'
  } finally {
    saving.value = false
  }
}

async function toggleModule(c, m) {
  error.value = ''
  try {
    await api.updateFinanceCategory(c.id, catPayload(c, { [m.key]: !c[m.key] }))
    emit('changed')
  } catch (e) {
    error.value = e.message || '更新失败'
  }
}

function startMigrate(c) {
  if (!c) return
  migrateFrom.value = c
  migrateToId.value = 0
  error.value = ''
}

async function doMigrate() {
  if (!migrateFrom.value || !migrateToId.value) return
  error.value = ''
  const target = migrateOptions.value.find((o) => o.value === migrateToId.value)
  const ok = await confirmAction({
    title: '迁移分类',
    message: `将「${migrateFrom.value.name}」下的数据迁移到「${target ? target.label : '目标分类'}」并删除原分类？\n此操作不可撤销。`,
    confirmText: '确认迁移',
  })
  if (!ok) return
  saving.value = true
  try {
    const res = await api.migrateFinanceCategory(migrateFrom.value.id, { to_id: migrateToId.value, delete_source: true })
    const moved = (res.data && res.data.moved) || {}
    const total = Object.values(moved).reduce((a, b) => a + Number(b || 0), 0)
    toast(`已迁移 ${total} 条数据并删除原分类`)
    migrateFrom.value = null
    migrateToId.value = 0
    resetForm()
    emit('changed')
  } catch (e) {
    error.value = e.message || '迁移失败'
  } finally {
    saving.value = false
  }
}

async function removeCategory(c) {
  error.value = ''
  const ok = await confirmAction({
    title: '删除分类',
    message: c.usage ? `「${c.name}」已被 ${c.usage} 条业务数据使用，无法直接删除。是否先迁移？` : `删除分类「${c.name}」？`,
    confirmText: c.usage ? '去迁移' : '删除',
  })
  if (!ok) return
  if (c.usage) {
    startMigrate(c)
    return
  }
  try {
    await api.deleteFinanceCategory(c.id)
    if (editingId.value === c.id) resetForm()
    emit('changed')
  } catch (e) {
    error.value = e.message || '删除失败'
  }
}

watch(() => props.categories, () => {
  if (editingId.value && !flat.value.some((c) => c.id === editingId.value)) resetForm()
})
</script>

<style scoped>
/* 三模块圆点配色：统一 S/L、仅以色相区分的分类色板
   - 记账 H215 蓝、库存 H168 青绿（与记账构成邻近色，关联性强）
   - 计划 H36 琥珀（与蓝为互补色，作为唯一暖色承担功能区分）
   三者固定色值，不随主题变量变化，保证换肤与不同设备上观感一致。 */
.hc-cat-dot {
  --dot-finance: #4987df;   /* hsl(215 70% 58%) */
  --dot-inventory: #49dfc1; /* hsl(168 70% 58%) */
  --dot-plan: #df8549;      /* hsl(36 70% 58%) */
  width: 8px;
  height: 8px;
  border-radius: 9999px;
  border: 1px solid rgb(var(--c-border));
  background: transparent;
  flex-shrink: 0;
  padding: 0;
  transition: background-color .15s, border-color .15s, box-shadow .15s;
}
/* 点亮态：实心色 + 与页面底色同色的细环，在任意主题卡片表面都能清晰分离 */
.hc-cat-dot.on {
  border-color: transparent;
  box-shadow: 0 0 0 1.5px rgb(var(--c-background) / 0.55);
}
.hc-cat-dot--module_finance.on { background: var(--dot-finance); }
.hc-cat-dot--module_inventory.on { background: var(--dot-inventory); }
.hc-cat-dot--module_plan.on { background: var(--dot-plan); }
.hc-cat-dot.off {
  background: transparent;
  border-color: rgb(var(--c-border));
  box-shadow: none;
}
button.hc-cat-dot { cursor: pointer; }

/* 分类标签左上角角落的三色色点：缩到极小，能分辨颜色即可（不占位、不干扰名称行） */
.hc-cat-dot--corner {
  width: 5px;
  height: 5px;
  border-width: 0.5px;
}
</style>
