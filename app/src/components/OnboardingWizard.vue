<template>
  <!-- 首次配置向导 / 新手指引：复用现有 API 与 store，不改动后端数据与结构。
       遮罩层 z-[80] 低于 APK 更新弹窗（z-90）与全局确认弹窗（z-110），不抢占其层级。 -->
  <Teleport to="body">
    <transition name="hc-modal">
      <div v-if="open" class="fixed inset-0 z-[80] flex items-center justify-center bg-black/45 backdrop-blur-sm px-4 py-6"
        role="dialog" aria-modal="true" aria-label="首次配置向导">
        <div class="w-full max-w-lg max-h-[88vh] flex flex-col rounded-2xl bg-surface border border-border shadow-2xl overflow-hidden">

          <!-- 头部：标题 + 步骤条 -->
          <div class="px-5 pt-5 pb-3 border-b border-border shrink-0">
            <div class="flex items-start gap-3">
              <div class="w-9 h-9 rounded-xl bg-primary/20 flex items-center justify-center shrink-0">
                <span class="material-symbols-outlined text-primary">rocket_launch</span>
              </div>
              <div class="min-w-0 flex-1">
                <h2 class="font-headline text-base font-semibold text-on-background">快速开始</h2>
                <p class="text-muted text-xs mt-0.5">按步骤完成首次配置，随时可以稍后继续</p>
              </div>
              <button type="button" @click="skip" aria-label="关闭引导"
                class="p-1.5 -mr-1 -mt-1 rounded-lg text-muted hover:text-on-surface hover:bg-surface-alt transition-colors">
                <span class="material-symbols-outlined text-xl">close</span>
              </button>
            </div>
            <div class="mt-4 grid grid-cols-4 gap-1.5">
              <button v-for="(s, i) in steps" :key="s.key" type="button" :disabled="i > maxStep"
                @click="goStep(i)" class="text-left disabled:cursor-not-allowed">
                <div class="h-1.5 rounded-full transition-colors" :class="i <= step ? 'bg-primary' : 'bg-surface-hover'"></div>
                <div class="mt-1.5 flex items-center gap-1 text-[11px] font-body truncate"
                  :class="i === step ? 'text-primary font-semibold' : i < step ? 'text-on-surface' : 'text-muted'">
                  <span v-if="i < step" class="material-symbols-outlined text-[13px] leading-none text-success">check_circle</span>
                  <span class="truncate">{{ s.label }}</span>
                </div>
              </button>
            </div>
          </div>

          <!-- 内容 -->
          <div class="flex-1 overflow-y-auto px-5 py-4">
            <!-- Step 0：环境自检 -->
            <section v-if="step === 0" class="space-y-3">
              <div class="flex items-center justify-between">
                <p class="text-sm text-on-surface font-medium">环境自检</p>
                <button type="button" @click="runSelfCheck" :disabled="checks.running"
                  class="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-surface-alt border border-border text-xs text-on-surface hover:border-primary transition-colors disabled:opacity-60">
                  <span class="material-symbols-outlined text-sm" :class="{ 'animate-spin': checks.running }">refresh</span>
                  {{ checks.running ? '检测中…' : '重新检测' }}
                </button>
              </div>
              <div class="space-y-2">
                <div v-for="item in checkItems" :key="item.key"
                  class="flex items-start gap-2.5 px-3 py-2.5 rounded-xl bg-background border border-border">
                  <span class="material-symbols-outlined text-lg leading-none mt-0.5"
                    :class="item.state === 'ok' ? 'text-success' : item.state === 'warn' ? 'text-warning' : item.state === 'fail' ? 'text-error' : 'text-muted'">
                    {{ item.icon }}
                  </span>
                  <div class="min-w-0 flex-1">
                    <p class="text-sm text-on-surface">{{ item.label }}</p>
                    <p class="text-xs text-muted font-body mt-0.5 break-words">{{ item.text }}</p>
                  </div>
                </div>
              </div>
              <div v-if="checks.health === 'fail'" class="rounded-xl bg-error/10 border border-error/30 p-3 text-xs font-body text-muted leading-relaxed space-y-1">
                <p class="text-error font-semibold">后端服务不可达，请先恢复服务再继续：</p>
                <p>• 容器部署：执行 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">bash scripts/deploy.sh status</code> 查看健康状态，异常时用 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">bash scripts/deploy.sh logs</code> 查看日志</p>
                <p>• 本地开发：确认已运行 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">cd server && go run ./cmd/server</code></p>
                <p>• 确认当前访问地址与端口（默认 18480）一致，反向代理已转发 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">/api</code> 与 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">/healthz</code></p>
              </div>
              <p v-else class="text-muted text-xs font-body leading-relaxed">
                自检只读取服务状态，不会改动任何现有配置。点击「下一步」开始连接 Home Assistant。
              </p>
            </section>

            <!-- Step 1：HA 实例 -->
            <section v-else-if="step === 1" class="space-y-3">
              <template v-if="auth.isAdmin">
                <div v-if="store.instances.length" class="space-y-2">
                  <p class="text-sm text-on-surface font-medium">已配置的 Home Assistant 实例</p>
                  <div v-for="ins in store.instances" :key="ins.id"
                    class="flex items-center gap-2.5 px-3 py-2.5 rounded-xl bg-background border"
                    :class="ins.id === store.activeID ? 'border-primary/50' : 'border-border'">
                    <span class="w-2 h-2 rounded-full shrink-0" :class="ins.id === store.activeID ? 'bg-primary' : 'bg-faint'"></span>
                    <div class="min-w-0 flex-1">
                      <p class="text-sm text-on-surface truncate">{{ ins.name }}</p>
                      <p class="text-muted text-xs truncate">{{ ins.url }}</p>
                    </div>
                    <span v-if="ins.id === store.activeID" class="shrink-0 px-2 py-0.5 rounded-full bg-primary/15 text-primary text-[11px]">当前使用</span>
                  </div>
                  <p class="text-muted text-xs font-body leading-relaxed">已有实例时可直接进入下一步；后续可在「设置 → Home Assistant 连接」切换或调整。</p>
                </div>
                <template v-else>
                  <p class="text-sm text-on-surface font-medium">添加你的 Home Assistant 地址</p>
                  <p class="text-muted text-xs font-body leading-relaxed">
                    填写 Home Assistant 的访问地址（协议 + IP/域名 + 端口），例如 http://192.168.1.10:8123。
                    地址由管理员统一配置，所有用户共享、各自填写个人令牌。
                  </p>
                </template>

                <form v-if="!store.instances.length || showAddForm" @submit.prevent="createInstance"
                  class="space-y-2.5 rounded-xl bg-background border border-border p-3">
                  <p v-if="store.instances.length" class="text-sm text-on-surface font-medium">添加新实例</p>
                  <input v-model="insForm.url" type="text" inputmode="url" autocomplete="off"
                    placeholder="HA 地址，如 http://192.168.1.10:8123"
                    class="w-full bg-surface border border-border rounded-xl px-3 py-2 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">
                  <input v-model="insForm.name" type="text" autocomplete="off" placeholder="实例名称（可选，如 家）"
                    class="w-full bg-surface border border-border rounded-xl px-3 py-2 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">
                  <label class="flex items-center gap-2 cursor-pointer select-none">
                    <input v-model="insForm.skipTLS" type="checkbox" class="w-4 h-4 accent-primary">
                    <span class="text-on-surface text-xs">忽略证书验证（本地自签名 HTTPS 请勾选）</span>
                  </label>
                  <button type="submit" :disabled="insSaving"
                    class="w-full py-2.5 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors flex items-center justify-center gap-2 disabled:opacity-60">
                    <span class="material-symbols-outlined text-lg" :class="{ 'animate-spin': insSaving }">{{ insSaving ? 'progress_activity' : 'add_link' }}</span>
                    {{ insSaving ? '正在保存…' : '保存并继续' }}
                  </button>
                </form>
                <button v-else type="button" @click="showAddForm = true"
                  class="w-full py-2 rounded-xl bg-surface-alt border border-border text-xs text-on-surface hover:border-primary transition-colors">+ 添加另一个实例</button>

                <div v-if="insMsg" class="rounded-xl border p-3 text-xs font-body leading-relaxed"
                  :class="insMsgErr ? 'bg-error/10 border-error/30 text-error' : 'bg-success/10 border-success/30 text-success'">
                  <p>{{ insMsg }}</p>
                  <p v-if="insMsgErr" class="text-muted mt-1">
                    可尝试：确认该地址可在浏览器打开；HTTPS 自签名证书请勾选「忽略证书验证」；检查地址与端口（HA 默认 8123）；稍后也可在「设置」中修改。
                  </p>
                </div>
              </template>

              <template v-else>
                <p class="text-sm text-on-surface font-medium">Home Assistant 地址</p>
                <div v-if="store.instances.length" class="space-y-2">
                  <div v-for="ins in store.instances" :key="ins.id"
                    class="flex items-center gap-2.5 px-3 py-2.5 rounded-xl bg-background border"
                    :class="ins.id === store.activeID ? 'border-primary/50' : 'border-border'">
                    <span class="w-2 h-2 rounded-full shrink-0" :class="ins.id === store.activeID ? 'bg-primary' : 'bg-faint'"></span>
                    <div class="min-w-0 flex-1">
                      <p class="text-sm text-on-surface truncate">{{ ins.name }}</p>
                      <p class="text-muted text-xs truncate">{{ ins.url }}</p>
                    </div>
                    <span v-if="ins.id === store.activeID" class="shrink-0 px-2 py-0.5 rounded-full bg-primary/15 text-primary text-[11px]">当前使用</span>
                  </div>
                  <p class="text-muted text-xs font-body">地址由管理员统一配置，无需你填写。</p>
                </div>
                <div v-else class="rounded-xl bg-warning/10 border border-warning/30 p-3 text-xs font-body text-muted leading-relaxed">
                  管理员尚未配置 Home Assistant 地址。请联系管理员在「设置 → Home Assistant 连接」中添加；你也可以先完成个人 Token 配置，待地址就绪后自动生效。
                </div>
              </template>
            </section>

            <!-- Step 2：个人 HA Token -->
            <section v-else-if="step === 2" class="space-y-3">
              <p class="text-sm text-on-surface font-medium">配置个人访问令牌</p>
              <div class="rounded-xl bg-background border border-border p-3 text-xs font-body text-muted leading-relaxed space-y-1">
                <p class="text-on-surface font-medium">如何获取 Home Assistant 长期访问令牌：</p>
                <p>1. 打开 Home Assistant 网页 → 点击左下角头像进入「个人资料」</p>
                <p>2. 切换到「安全」标签页 → 找到「长期访问令牌」</p>
                <p>3. 点击「创建令牌」，复制生成的令牌并粘贴到下方</p>
              </div>
              <div class="flex gap-2">
                <input v-model="token" type="password" autocomplete="new-password" placeholder="粘贴你的 Long-Lived Token"
                  class="flex-1 bg-background border border-border rounded-xl px-3 py-2 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">
                <button type="button" @click="saveToken" :disabled="!token.trim() || savingToken"
                  class="shrink-0 px-4 py-2 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors disabled:opacity-60">
                  {{ savingToken ? '保存中…' : '保存 Token' }}
                </button>
              </div>
              <div class="flex items-center gap-2 text-xs font-body flex-wrap">
                <span class="px-2 py-0.5 rounded-full"
                  :class="haTokenConfigured ? 'bg-success/15 text-success' : haTokenKnown ? 'bg-error/15 text-error' : 'bg-surface-alt text-muted'">
                  {{ haTokenConfigured ? 'Token 已配置' : haTokenKnown ? 'Token 未配置' : '状态检查中' }}
                </span>
                <span v-if="haTokenConfigured" class="text-muted">再次保存即可覆盖旧令牌</span>
              </div>
              <div v-if="tokenMsg" class="rounded-xl border p-3 text-xs font-body leading-relaxed"
                :class="tokenMsgErr ? 'bg-error/10 border-error/30 text-error' : 'bg-success/10 border-success/30 text-success'">
                <p>{{ tokenMsg }}</p>
                <p v-if="tokenMsgErr" class="text-muted mt-1">请确认网络正常后重试；若持续失败，请查看服务端日志排查。</p>
              </div>

              <div class="rounded-xl bg-background border border-border p-3 space-y-2">
                <div class="flex items-center justify-between gap-2">
                  <div class="min-w-0">
                    <p class="text-sm text-on-surface">连接测试（可选）</p>
                    <p class="text-muted text-xs font-body mt-0.5">保存 Token 后点击，验证当前实例是否可正常访问</p>
                  </div>
                  <button type="button" @click="testConnection" :disabled="connTest.state === 'checking' || !store.activeID"
                    class="shrink-0 px-3 py-1.5 rounded-lg bg-surface-alt border border-border text-xs text-on-surface hover:border-primary transition-colors disabled:opacity-50">
                    {{ connTest.state === 'checking' ? '测试中…' : '测试连接' }}
                  </button>
                </div>
                <p v-if="!store.activeID" class="text-muted text-xs font-body">尚未配置 HA 实例：请先完成上一步（管理员）或联系管理员。</p>
                <div v-else-if="connTest.state === 'ok'" class="flex items-start gap-2 text-xs font-body">
                  <span class="material-symbols-outlined text-base text-success leading-none">check_circle</span>
                  <span class="text-success break-words">连接成功{{ connTest.detail?.instance_name ? ` · ${connTest.detail.instance_name}` : '' }}{{ connTest.detail?.version ? `（HA ${connTest.detail.version}）` : '' }}</span>
                </div>
                <div v-else-if="connTest.state === 'error'" class="text-xs font-body space-y-1">
                  <p class="flex items-start gap-2 text-error">
                    <span class="material-symbols-outlined text-base leading-none">error</span>
                    <span class="break-words">连接失败：{{ connTest.text }}</span>
                  </p>
                  <p class="text-muted leading-relaxed">修复建议：{{ connTest.advice }}</p>
                </div>
              </div>
              <p class="text-muted text-xs font-body leading-relaxed">
                暂不配置也可以完成向导，稍后在「设置 → Home Assistant 连接 → 我的 HA Token」填写，或由管理员在用户管理中代配。
              </p>
            </section>

            <!-- Step 3：完成与关键入口指引 -->
            <section v-else class="space-y-3">
              <div class="flex items-center gap-2.5">
                <span class="material-symbols-outlined text-2xl text-success">task_alt</span>
                <div>
                  <p class="text-sm text-on-surface font-semibold">配置完成，开始使用</p>
                  <p class="text-muted text-xs font-body mt-0.5">以下是常用入口与核心操作提示</p>
                </div>
              </div>
              <div class="grid grid-cols-2 gap-2">
                <button v-for="e in entries" :key="e.path" type="button" @click="goTo(e.path)"
                  class="flex items-center gap-2.5 px-3 py-2.5 rounded-xl bg-background border border-border text-left hover:border-primary transition-colors">
                  <span class="material-symbols-outlined text-lg text-primary shrink-0">{{ e.icon }}</span>
                  <span class="min-w-0">
                    <span class="block text-sm text-on-surface">{{ e.label }}</span>
                    <span class="block text-[11px] text-muted font-body truncate">{{ e.desc }}</span>
                  </span>
                </button>
              </div>
              <div class="rounded-xl bg-background border border-border p-3 space-y-1.5 text-xs font-body text-muted leading-relaxed">
                <p class="text-on-surface font-medium">小提示</p>
                <p>• 首页长按可进入仪表盘编辑，自由添加/排列卡片</p>
                <p>• 点击概览卡片会打开设备抽屉，集中查看并控制该分类下的设备</p>
                <p>• 外观主题、消息通知、语音与地图等可在「设置」中按需开启</p>
                <p>• 之后可在「设置」中随时重新打开本向导</p>
              </div>
            </section>
          </div>

          <!-- 底部操作 -->
          <div class="px-5 py-3.5 border-t border-border shrink-0 flex items-center gap-2" :style="safeStyle">
            <button type="button" @click="skip" class="px-3 py-2.5 rounded-xl text-muted text-xs hover:text-on-surface transition-colors">稍后设置</button>
            <div class="flex-1"></div>
            <button v-if="step > 0" type="button" @click="prev"
              class="px-4 py-2.5 rounded-xl bg-surface-alt border border-border text-on-surface text-sm font-medium hover:border-primary transition-colors">上一步</button>
            <button v-if="step < steps.length - 1" type="button" @click="next" :disabled="insSaving || savingToken"
              class="px-5 py-2.5 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors disabled:opacity-50">下一步</button>
            <button v-else type="button" @click="finish"
              class="px-5 py-2.5 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors">开始使用</button>
          </div>
        </div>
      </div>
    </transition>
  </Teleport>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import api from '@/api'
import {
  auth, store, onboarding, haTokenConfigured, haTokenKnown,
  loadInstances, saveHAToken,
} from '@/store'
import { useDismissable } from '@/composables/useDismissable'

const route = useRoute()
const router = useRouter()

const steps = [
  { key: 'check', label: '环境检查' },
  { key: 'ha', label: 'HA 连接' },
  { key: 'token', label: '我的 Token' },
  { key: 'done', label: '开始使用' },
]
const entries = [
  { path: '/', label: '首页仪表盘', desc: '卡片总览与控制', icon: 'dashboard' },
  { path: '/devices', label: '设备', desc: '按房间/类型查看', icon: 'devices' },
  { path: '/scenes', label: '场景', desc: '一键执行场景', icon: 'auto_awesome' },
  { path: '/map', label: '地图', desc: '家人定位与轨迹', icon: 'map' },
  { path: '/floorplan', label: '户型图', desc: '查看家庭平面布局', icon: 'apartment' },
  { path: '/overview', label: '能耗总览', desc: '用电与统计数据', icon: 'monitoring' },
  { path: '/inventory', label: '生活', desc: '库存、购物与账本', icon: 'inventory_2' },
  { path: '/settings', label: '设置', desc: '主题外观与系统配置', icon: 'settings' },
]

const open = ref(false)
const step = ref(0)
const maxStep = ref(0)
const showAddForm = ref(false)

// ---- 本地完成标记（按 来源+用户 隔离，不清数据库；存储不可用时静默降级） ----
function stateKey() {
  const origin = typeof location !== 'undefined' ? location.origin : ''
  return `hc_onboard_v1:${origin}:${auth.user || ''}`
}
function hasSeen() {
  try { return !!localStorage.getItem(stateKey()) } catch { return false }
}
function markSeen(val = 'done') {
  try { localStorage.setItem(stateKey(), val) } catch { /* 隐私模式 */ }
}

// ---- 环境自检 ----
const checks = reactive({ running: false, health: 'idle', version: '' })
async function runSelfCheck() {
  checks.running = true
  try {
    const h = await api.health()
    checks.health = 'ok'
    checks.version = h?.version || ''
  } catch {
    checks.health = 'fail'
    checks.version = ''
  }
  checks.running = false
}
const checkItems = computed(() => {
  const items = []
  items.push({
    key: 'health', label: '后端服务',
    state: checks.health === 'ok' ? 'ok' : checks.health === 'fail' ? 'fail' : 'pending',
    icon: checks.health === 'ok' ? 'check_circle' : checks.health === 'fail' ? 'error' : 'hourglass_empty',
    text: checks.health === 'ok'
      ? `在线${checks.version ? ' · 版本 v' + checks.version : ''}`
      : checks.health === 'fail' ? '无法连接，请按下方提示排查' : '检测中…',
  })
  items.push({
    key: 'account', label: '当前账号', state: 'ok', icon: 'person',
    text: `${auth.user || '-'}（${auth.isAdmin ? '管理员' : '普通成员'}）`,
  })
  const n = store.instances.length
  items.push({
    key: 'instances', label: 'Home Assistant 实例',
    state: n ? 'ok' : 'warn', icon: n ? 'check_circle' : 'warning',
    text: n
      ? `已配置 ${n} 个${store.activeID ? '，当前实例 ID ' + store.activeID : ''}`
      : (auth.isAdmin ? '尚未配置，下一步可添加' : '尚未配置，请联系管理员添加'),
  })
  items.push({
    key: 'token', label: '个人 HA Token',
    state: !haTokenKnown.value ? 'pending' : haTokenConfigured.value ? 'ok' : 'warn',
    icon: !haTokenKnown.value ? 'hourglass_empty' : haTokenConfigured.value ? 'check_circle' : 'warning',
    text: !haTokenKnown.value ? '状态检查中' : haTokenConfigured.value ? '已配置' : '未配置，第 3 步可填写',
  })
  return items
})

// ---- Step 1：HA 实例 ----
const insForm = reactive({ name: '', url: '', skipTLS: false })
const insSaving = ref(false)
const insMsg = ref('')
const insMsgErr = ref(false)

function normalizeHAUrl(raw) {
  let s = String(raw || '').trim()
  if (!s) return ''
  if (s.includes('://') && !/^https?:\/\//i.test(s)) return ''
  if (!/^https?:\/\//i.test(s)) s = 'http://' + s
  return s.replace(/\/+$/, '')
}

async function createInstance() {
  if (insSaving.value) return
  insMsg.value = ''
  insMsgErr.value = false
  const url = normalizeHAUrl(insForm.url)
  if (!url) {
    insMsgErr.value = true
    insMsg.value = '请填写正确的 Home Assistant 地址（仅支持 http:// 或 https://）'
    return
  }
  try { new URL(url) } catch {
    insMsgErr.value = true
    insMsg.value = '地址格式不正确，请填写如 http://192.168.1.10:8123 的完整地址'
    return
  }
  insSaving.value = true
  try {
    const name = insForm.name.trim() || url
    await api.createInstance({ name, url, skip_tls: insForm.skipTLS })
    await loadInstances()
    insForm.name = ''
    insForm.url = ''
    insForm.skipTLS = false
    showAddForm.value = false
    insMsgErr.value = false
    insMsg.value = `实例已保存：${name}。点击「下一步」配置个人 Token 后即可测试连接。`
  } catch (e) {
    insMsgErr.value = true
    insMsg.value = e?.code === 'network'
      ? '无法连接后端服务，请确认服务端已启动后重试'
      : (e?.message || '添加实例失败')
  } finally {
    insSaving.value = false
  }
}

// ---- Step 2：个人 Token + 连接测试 ----
const token = ref('')
const savingToken = ref(false)
const tokenMsg = ref('')
const tokenMsgErr = ref(false)
const connTest = reactive({ state: 'idle', text: '', advice: '', detail: {} })

async function saveToken() {
  const t = token.value.trim()
  if (!t || savingToken.value) return
  savingToken.value = true
  tokenMsg.value = ''
  tokenMsgErr.value = false
  try {
    await saveHAToken(t)
    token.value = ''
    tokenMsg.value = 'Token 已保存，连接即时生效'
  } catch (e) {
    tokenMsgErr.value = true
    tokenMsg.value = e?.message || '保存失败'
  } finally {
    savingToken.value = false
  }
}

function adviceForHAError(text) {
  const t = String(text || '').toLowerCase()
  if (t.includes('401') || t.includes('unauthorized')) {
    return '个人 Token 无效或已被撤销：请在 HA「个人资料 → 安全 → 长期访问令牌」重新创建并保存。'
  }
  if (t.includes('x509') || t.includes('certificate') || t.includes('tls')) {
    return 'HTTPS 证书校验失败：在「设置 → Home Assistant 连接」为该实例开启「忽略证书验证」。'
  }
  if (t.includes('403') || t.includes('forbidden')) {
    return '令牌权限不足：请确认该令牌属于可访问此 HA 的用户。'
  }
  if (t.includes('refused') || t.includes('no such host') || t.includes('timeout') || t.includes('deadline') || t.includes('connect')) {
    return '无法访问 HA 地址：确认地址与端口（默认 8123）正确、HA 正在运行，且服务端主机能访问该地址。'
  }
  return '请确认 HA 地址可访问、个人 Token 有效；若使用自签名 HTTPS，请开启「忽略证书验证」。'
}

async function testConnection() {
  const id = store.activeID
  if (!id || connTest.state === 'checking') return
  connTest.state = 'checking'
  connTest.text = ''
  connTest.advice = ''
  connTest.detail = {}
  try {
    const { data } = await api.instanceStatus(id)
    if (data?.state === 'connected') {
      connTest.state = 'ok'
      connTest.detail = data.detail || {}
    } else {
      connTest.state = 'error'
      const errText = data?.detail?.error || ''
      if (!errText && !haTokenConfigured.value) {
        connTest.text = '个人 HA Token 尚未配置'
        connTest.advice = '请先在上方粘贴并保存你的 Long-Lived Token，再点击「测试连接」。'
      } else {
        connTest.text = errText || 'HA 返回连接错误'
        connTest.advice = adviceForHAError(errText)
      }
    }
  } catch (e) {
    connTest.state = 'error'
    connTest.text = e?.message || '请求失败'
    connTest.advice = e?.code === 'network'
      ? '无法连接后端服务，请确认服务端运行正常后重试。'
      : adviceForHAError(connTest.text)
  }
}

// ---- 打开 / 切换 / 关闭 ----
function resetStepState() {
  step.value = 0
  maxStep.value = 0
  showAddForm.value = false
  insMsg.value = ''
  insMsgErr.value = false
  tokenMsg.value = ''
  tokenMsgErr.value = false
  connTest.state = 'idle'
  connTest.text = ''
  connTest.advice = ''
  connTest.detail = {}
}

function openWizard() {
  resetStepState()
  open.value = true
  runSelfCheck()
}

function goStep(i) {
  if (i < 0 || i > maxStep.value || i >= steps.length) return
  step.value = i
}

function next() {
  if (insSaving.value || savingToken.value) return
  if (step.value < steps.length - 1) {
    step.value++
    if (step.value > maxStep.value) maxStep.value = step.value
  }
}

function prev() {
  if (step.value > 0) step.value--
}

function skip() {
  markSeen('skipped')
  open.value = false
}

function finish() {
  markSeen('done')
  open.value = false
  if (route.path !== '/') router.push('/').catch(() => {})
}

function goTo(path) {
  markSeen('done')
  open.value = false
  if (route.path !== path) router.push(path).catch(() => {})
}

// 系统返回手势：优先关闭引导（记为已看过，避免反复弹出）
const { safeStyle } = useDismissable(() => open.value, () => skip())

// ---- 首次登录自动弹出（仅本地标记，不改后端） ----
let autoDecided = false
function maybeAutoOpen() {
  if (autoDecided || open.value) return
  if (!auth.checked || !auth.user) return
  if (!store.ready && !store.error) return // 等实例列表加载完成（或明确失败）后再判断
  autoDecided = true
  if (hasSeen()) return
  openWizard()
}

watch(() => store.ready || store.error, () => maybeAutoOpen())
onMounted(() => { maybeAutoOpen() })

// 手动重新打开入口（首页横幅 / 设置页）
let lastSeq = onboarding.seq
watch(() => onboarding.seq, (seq) => {
  if (seq !== lastSeq) {
    lastSeq = seq
    openWizard()
  }
})
</script>
