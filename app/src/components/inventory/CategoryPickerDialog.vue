<template>
  <div
    v-if="modelValue"
    class="fixed inset-0 z-[95] flex items-end sm:items-center justify-center bg-black/50 sm:p-4"
    @click.self="close"
  >
    <div class="w-full max-w-md max-h-[85vh] overflow-y-auto bg-surface border border-border rounded-t-2xl sm:rounded-2xl p-5 space-y-4">
      <div class="flex items-center justify-between">
        <div>
          <h3 class="font-headline text-base font-semibold">选择分类</h3>
          <p class="mt-0.5 text-[10px] text-muted font-body">与记账、计划共用同一套分类体系</p>
        </div>
        <button class="text-muted hover:text-on-surface" @click="close">
          <span class="material-symbols-outlined">close</span>
        </button>
      </div>

      <button
        class="w-full flex items-center justify-between px-3 py-2 rounded-lg border text-sm font-body"
        :class="!value && !valueId ? 'border-primary bg-primary/10 text-primary' : 'border-border bg-surface-alt text-muted'"
        @click="pick({ id: 0, name: '' })"
      >
        <span>不分类</span>
        <span v-if="!value && !valueId" class="material-symbols-outlined text-base">check</span>
      </button>

      <div v-if="loading" class="text-xs text-muted font-body py-3 text-center">加载分类中…</div>
      <div v-else-if="error" class="text-xs text-error font-body">{{ error }}</div>
      <template v-else>
        <div v-for="g in groupRoots" :key="g.id" class="space-y-1.5">
          <div class="flex items-center gap-1.5 text-xs text-muted font-body">
            <span class="material-symbols-outlined text-base">{{ g.icon || 'label' }}</span>
            {{ g.name }}
          </div>
          <div class="grid grid-cols-3 gap-1.5">
            <button
              v-for="c in g.children"
              :key="c.id"
              class="px-2 py-2 rounded-lg border text-xs font-body truncate"
              :class="isOn(c) ? 'border-primary bg-primary/10 text-primary' : 'border-border bg-surface-alt text-on-background'"
              @click="pick(c)"
            >{{ c.name }}</button>
          </div>
        </div>

        <div v-if="soloRoots.length" class="space-y-1.5">
          <div class="text-xs text-muted font-body">独立分类</div>
          <div class="grid grid-cols-3 gap-1.5">
            <button
              v-for="c in soloRoots"
              :key="c.id"
              class="px-2 py-2 rounded-lg border text-xs font-body truncate"
              :class="isOn(c) ? 'border-primary bg-primary/10 text-primary' : 'border-border bg-surface-alt text-on-background'"
              @click="pick(c)"
            >{{ c.name }}</button>
          </div>
        </div>

        <div v-if="!groupRoots.length && !soloRoots.length" class="text-xs text-muted font-body py-2 text-center">
          暂无可用分类，可在下方新建
        </div>
      </template>

      <div class="border-t border-border pt-3 space-y-2">
        <div class="text-xs text-muted font-body">新建分类（同步至记账 / 库存 / 计划）</div>
        <div class="flex items-center gap-2">
          <input
            v-model="custom"
            placeholder="输入分类名称"
            class="flex-1 min-w-0 px-3 py-2 rounded-lg bg-surface-alt border border-border text-sm outline-none focus:border-primary"
            @keyup.enter="useCustom"
          />
          <button
            class="px-3 py-2 rounded-lg text-sm bg-primary text-white disabled:opacity-50"
            :disabled="!custom.trim() || creating"
            @click="useCustom"
          >{{ creating ? '创建中…' : '创建并使用' }}</button>
        </div>
        <p v-if="customError" class="text-[10px] text-error font-body">{{ customError }}</p>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import api from '@/api'
import { useDismissable } from '@/composables/useDismissable'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  value: { type: String, default: '' },
  valueId: { type: Number, default: 0 },
})
const emit = defineEmits(['update:modelValue', 'select'])

const tree = ref([])
const loading = ref(false)
const error = ref('')
const custom = ref('')
const customError = ref('')
const creating = ref(false)

const groupRoots = computed(() => (tree.value || []).filter((g) => (g.children || []).length))
const soloRoots = computed(() => (tree.value || []).filter((g) => !(g.children || []).length))

watch(() => props.modelValue, async (v) => {
  if (!v) return
  custom.value = ''
  customError.value = ''
  await load()
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.inventoryCategories()
    tree.value = res.data || []
  } catch (e) {
    error.value = e.message || '加载分类失败'
  } finally {
    loading.value = false
  }
}

function isOn(c) {
  if (props.valueId) return c.id === props.valueId
  return !!props.value && c.name === props.value
}

function close() {
  emit('update:modelValue', false)
}

// 系统返回手势优先关闭本弹层
useDismissable(() => !!props.modelValue, close)

function pick(c) {
  emit('select', { id: Number(c.id || 0), name: c.name || '' })
  close()
}

async function useCustom() {
  const name = custom.value.trim()
  if (!name) return
  creating.value = true
  customError.value = ''
  try {
    const res = await api.createFinanceCategory({
      name,
      type: 'expense',
      icon: 'label',
      module_finance: true,
      module_inventory: true,
      module_plan: true,
    })
    const cat = (res && res.data) || {}
    emit('select', { id: Number(cat.id || 0), name: cat.name || name })
    close()
  } catch (e) {
    customError.value = e.message || '创建失败，请到「分类体系」中新建'
  } finally {
    creating.value = false
  }
}
</script>
