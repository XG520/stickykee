<!-- 户型图工具栏：2D/3D 切换、编辑开关（仅桌面）、楼层增删、背景图上传、画墙/画房间工具、保存状态。 -->
<template>
  <div class="flex items-center gap-1.5 flex-wrap px-3 py-2" :class="editMode ? 'border-b border-border bg-background/60 backdrop-blur-sm' : 'border-0 bg-transparent'">
    <!-- 编辑开关（仅桌面可用；移动端隐藏） -->
    <template v-if="canEdit">
      <button
        class="flex items-center gap-1 px-3 py-1.5 rounded-lg border text-xs font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
        :class="editMode ? 'bg-primary/15 border-primary/50 text-primary' : 'bg-transparent border-transparent text-muted hover:text-on-surface'"
        :aria-pressed="editMode" @click="$emit('toggle-edit')"
      >
        <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ editMode ? 'edit_off' : 'edit' }}</span>
        {{ editMode ? '退出编辑' : '编辑' }}
      </button>

      <template v-if="editMode">
        <!-- 撤销 / 重做 -->
        <button
          class="flex items-center justify-center w-8 h-8 rounded-lg border border-border bg-surface-alt text-muted hover:text-on-surface transition-colors disabled:opacity-40 disabled:cursor-not-allowed focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          :disabled="!canUndo" title="撤销（Ctrl+Z）" aria-label="撤销" @click="$emit('undo')"
        ><span class="material-symbols-outlined text-sm" aria-hidden="true">undo</span></button>
        <button
          class="flex items-center justify-center w-8 h-8 rounded-lg border border-border bg-surface-alt text-muted hover:text-on-surface transition-colors disabled:opacity-40 disabled:cursor-not-allowed focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          :disabled="!canRedo" title="重做（Ctrl+Shift+Z）" aria-label="重做" @click="$emit('redo')"
        ><span class="material-symbols-outlined text-sm" aria-hidden="true">redo</span></button>

        <!-- 绘制工具 -->
        <button
          v-for="t in tools" :key="t.key"
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border text-xs font-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          :class="tool === t.key ? 'bg-info/15 border-info/50 text-info' : 'bg-surface-alt border-border text-muted hover:text-on-surface'"
          :aria-pressed="tool === t.key" :title="t.hint" @click="$emit('update:tool', tool === t.key ? '' : t.key)"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ t.icon }}</span>{{ t.label }}
        </button>

        <!-- 背景图上传 -->
        <button
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="上传背景底图" @click="pickBg"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">image</span>底图
        </button>
        <input ref="bgInput" type="file" accept="image/*" class="hidden" @change="onBgFile" aria-hidden="true" />

        <!-- 楼层管理 -->
        <button
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="添加楼层" @click="$emit('add-floor')"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">add_home</span>楼层
        </button>
        <button
          v-if="floorCount > 1"
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-error transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-error/40"
          title="删除当前楼层" aria-label="删除当前楼层" @click="$emit('del-floor')"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
        </button>

        <!-- 导入 / 导出：整图导出为 JSON；导入整图或选区片段 -->
        <button
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="导出当前整图为 JSON 文件" @click="$emit('export-doc')"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">download</span>导出
        </button>
        <button
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="从 JSON 文件导入整图或选中片段" @click="pickImport"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">upload</span>导入
        </button>
        <button
          v-if="hasSelection"
          class="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="把选中的对象导出为片段（可再导入其它户型）" @click="$emit('export-selection')"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">move_selection_up</span>导出选区
        </button>
        <input ref="importInput" type="file" accept=".json,application/json" class="hidden" @change="onImportFile" aria-hidden="true" />
      </template>
    </template>

    <!-- 保存（显式按钮 + 状态反馈）：只在编辑态出现，展示页面自动保存无需按钮 -->
    <div v-if="editMode" class="ml-auto flex items-center gap-2">
      <span
        v-if="saveState === 'saved' || saveState === 'error'"
        class="text-[11px] font-body"
        :class="saveState === 'error' ? 'text-error' : 'text-muted'"
        aria-live="polite"
      >{{ saveState === 'saved' ? '已保存' : '保存失败' }}</span>
      <button
        class="flex items-center gap-1 px-3 py-1.5 rounded-lg border text-xs font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40 disabled:opacity-60 disabled:cursor-not-allowed"
        :class="saveState === 'error' ? 'bg-error/10 border-error/50 text-error' : 'bg-primary/10 border-primary/40 text-primary hover:bg-primary/20'"
        :disabled="saveState === 'saving'" title="保存户型图" @click="$emit('save')"
      >
        <span class="material-symbols-outlined text-sm" :class="saveState === 'saving' ? 'animate-spin' : ''" aria-hidden="true">
          {{ saveState === 'saving' ? 'sync' : 'save' }}
        </span>
        {{ saveState === 'saving' ? '保存中…' : '保存' }}
      </button>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { compressImage } from '@/utils/floorplanDoc'

const props = defineProps({
  editMode: { type: Boolean, default: false },
  canEdit: { type: Boolean, default: false },
  tool: { type: String, default: '' },
  saveState: { type: String, default: 'idle' }, // idle | saving | saved | error
  floorCount: { type: Number, default: 1 },
  canUndo: { type: Boolean, default: false },
  canRedo: { type: Boolean, default: false },
  hasSelection: { type: Boolean, default: false },
})
const emit = defineEmits(['update:tool', 'toggle-edit', 'add-floor', 'del-floor', 'bg-upload', 'save', 'undo', 'redo', 'export-doc', 'import-doc', 'export-selection'])

// ---- 导入：触发文件选择，读取到的文件交给父组件处理 ----
const importInput = ref(null)
function pickImport() { importInput.value && importInput.value.click() }
function onImportFile(e) {
  const file = e.target.files && e.target.files[0]
  e.target.value = ''
  if (file) emit('import-doc', file)
}

const tools = [
  { key: 'wall', label: '画墙', icon: 'draw', hint: '单击落点，回车或「完成」结束' },
  { key: 'room', label: '画房间', icon: 'meeting_room', hint: '单击落点围合，回车闭合' },
  { key: 'floor', label: '地板', icon: 'grid_on', hint: '单击落点画地板轮廓，回车闭合' },
  { key: 'light', label: '灯光', icon: 'lightbulb', hint: '单击画布放置灯光，选中后可调整亮度、范围与高度' },
  { key: 'door', label: '门', icon: 'door_front', hint: '单击墙段放置门' },
  { key: 'window', label: '窗', icon: 'window', hint: '单击墙段放置窗' },
]

// ---- 背景图上传：压缩为 dataURL ----
const bgInput = ref(null)
function pickBg() { bgInput.value && bgInput.value.click() }
async function onBgFile(e) {
  const file = e.target.files && e.target.files[0]
  e.target.value = ''
  if (!file) return
  const dataUrl = await compressImage(file)
  if (dataUrl) emit('bg-upload', dataUrl)
}
</script>
