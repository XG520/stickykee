<template>
  <div class="min-h-screen flex items-center justify-center px-4 text-on-background relative overflow-hidden">
    <!-- 装饰光晕 -->
    <div class="absolute top-0 right-0 w-96 h-96 bg-primary/10 rounded-full blur-3xl -translate-y-1/3 translate-x-1/3"></div>
    <div class="absolute bottom-0 left-0 w-80 h-80 bg-accent/10 rounded-full blur-3xl translate-y-1/3 -translate-x-1/3"></div>

    <div class="relative w-full max-w-sm">
      <!-- 品牌 -->
      <div class="flex flex-col items-center mb-6">
        <div class="w-14 h-14 rounded-2xl bg-primary flex items-center justify-center shadow-lg shadow-primary/30 mb-4">
          <SiteIcon span-class="text-on-primary text-3xl" img-class="w-8 h-8 object-contain" />
        </div>
        <h1 class="font-headline text-2xl font-bold">{{ siteName }}</h1>
        <p class="text-muted text-sm mt-1 font-body">{{ registerMode ? '创建管理员账号' : '智能家庭控制中心' }}</p>
      </div>

      <!-- 后端实时状态：部署后第一时间确认服务端是否可达，失败可重试 -->
      <div class="mb-3 flex items-center justify-center gap-2 text-xs font-body min-h-[24px]">
        <template v-if="bootState === 'checking'">
          <span class="material-symbols-outlined text-sm text-muted animate-spin">progress_activity</span>
          <span class="text-muted">正在检测后端服务…</span>
        </template>
        <template v-else-if="bootState === 'online'">
          <span class="w-2 h-2 rounded-full bg-success"></span>
          <span class="text-muted">后端服务正常{{ serverVersion ? ` · v${serverVersion}` : '' }}</span>
        </template>
        <template v-else>
          <span class="w-2 h-2 rounded-full bg-error"></span>
          <span class="text-error">无法连接后端服务</span>
          <button type="button" @click="checkBackend"
            class="px-2 py-0.5 rounded-lg border border-border bg-surface-alt text-on-surface hover:border-primary transition-colors">
            重试
          </button>
        </template>
      </div>

      <!-- 卡片 -->
      <div class="bg-surface-alt border border-border rounded-2xl p-6">
        <!-- 后端不可达：给出可执行的排查清单 -->
        <div v-if="bootState === 'offline'" class="mb-4 rounded-xl bg-error/10 border border-error/30 p-3">
          <p class="text-error text-xs font-semibold mb-1.5">无法连接后端时，请按顺序排查：</p>
          <ul class="text-muted text-xs font-body space-y-1 leading-relaxed">
            <li>1. 确认服务端已启动：<code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">bash scripts/deploy.sh status</code>；本地开发运行 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">cd server && go run ./cmd/server</code></li>
            <li>2. 确认访问地址与端口一致（默认 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">http://&lt;主机IP&gt;:18480</code>）；反向代理需同时转发 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">/api</code> 与 <code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">/healthz</code></li>
            <li>3. 查看服务端日志定位原因：<code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">bash scripts/deploy.sh logs</code></li>
            <li>4. 容器部署确认状态为 healthy：<code class="px-1 py-0.5 rounded bg-background border border-border text-on-surface font-mono text-[11px] break-all">docker ps</code>，并确认 18480 端口未被其它进程占用</li>
          </ul>
          <p class="text-muted text-xs mt-1.5 font-body">修复后点击上方「重试」。</p>
        </div>

        <!-- 首次部署：尚无账号时的三步引导 -->
        <div v-else-if="registerMode" class="mb-4 rounded-xl bg-primary/10 border border-primary/25 p-3">
          <p class="text-on-surface text-xs font-semibold mb-1.5">首次部署：当前还没有账号</p>
          <p class="text-muted text-xs font-body leading-relaxed">
            按顺序完成 3 步即可开始使用：<span class="text-on-surface">① 创建管理员账号</span> →
            <span class="text-on-surface">② 添加 Home Assistant 地址</span> →
            <span class="text-on-surface">③ 配置个人访问令牌</span>。
            首个创建的账号自动成为管理员；登录后会自动弹出配置向导。
          </p>
        </div>

        <form @submit.prevent="submit" class="space-y-4">
          <div>
            <label class="block text-on-surface text-sm font-medium mb-1.5">用户名</label>
            <input v-model="form.username" type="text" autocomplete="username" placeholder="输入用户名"
              class="w-full bg-background border border-border rounded-xl px-3 py-2.5 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">
          </div>

          <div>
            <label class="block text-on-surface text-sm font-medium mb-1.5">密码</label>
            <input v-model="form.password" type="password" :autocomplete="registerMode ? 'new-password' : 'current-password'" :placeholder="registerMode ? '至少 6 位密码' : '输入密码'"
              class="w-full bg-background border border-border rounded-xl px-3 py-2.5 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">
          </div>

          <div v-if="registerMode">
            <label class="block text-on-surface text-sm font-medium mb-1.5">确认密码</label>
            <input v-model="form.confirm" type="password" autocomplete="new-password" placeholder="再次输入密码"
              class="w-full bg-background border border-border rounded-xl px-3 py-2.5 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">
          </div>

          <!-- 保持登录：仅登录模式显示；勾选后令牌持久化，关闭 APP/浏览器后仍保持登录 -->
          <label v-if="!registerMode" class="flex items-center gap-2 cursor-pointer select-none">
            <input v-model="remember" type="checkbox"
              class="w-4 h-4 accent-primary rounded cursor-pointer">
            <span class="text-on-surface text-sm">保持登录</span>
            <span class="text-muted text-xs">（在此设备上记住登录状态）</span>
          </label>

          <p v-if="registerMode && bootState !== 'offline'" class="text-muted text-xs font-body">用户名用于登录；密码至少 6 位，请妥善保管。</p>

          <p v-if="msg" class="text-xs font-body" :class="msgErr ? 'text-error' : 'text-success'">{{ msg }}</p>
          <p v-if="msgErr && lastErrCode === 'network' && bootState !== 'offline'" class="text-muted text-xs font-body">请确认服务端已启动，然后点击上方「重试」。</p>

          <button type="submit" :disabled="submitting"
            class="w-full py-2.5 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-all duration-200 flex items-center justify-center gap-2 shadow-lg shadow-primary/20 disabled:opacity-60">
            <span class="material-symbols-outlined text-lg" :class="{ 'animate-spin': submitting }">{{ submitting ? 'progress_activity' : (registerMode ? 'person_add' : 'login') }}</span>
            {{ submitting ? '处理中…' : (registerMode ? '创建管理员账号' : '登 录') }}
          </button>
        </form>
      </div>

      <!-- APK 环境：退出登录后修改服务器地址的入口（打开应用内地址簿抽屉，Web 不显示） -->
      <button v-if="isApk" type="button" @click="openServerSheet"
        class="w-full mt-4 py-2.5 rounded-xl bg-surface-alt border border-border text-on-surface/80 text-sm font-medium hover:border-primary transition-colors flex items-center justify-center gap-1.5">
        <span class="material-symbols-outlined text-lg">dns</span>
        修改服务器地址
      </button>

      <p class="text-center text-muted text-xs mt-6 font-body">
        {{ registerMode ? '创建后自动进入配置向导，逐步完成 HA 连接' : '登录后即可配置与管理你的 Home Assistant' }}
      </p>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import api from '@/api'
import { authLogin, authRegister, siteName, loadSiteName, loadSiteIcon } from '@/store'
import { isApk, openServerSheet } from '@/utils/serverConfig'
import SiteIcon from '@/components/SiteIcon.vue'

const router = useRouter()
const route = useRoute()

const registerMode = ref(false)
const form = reactive({ username: '', password: '', confirm: '' })
const remember = ref(true) // 默认勾选：移动端 APP 场景下免重复登录
const msg = ref('')
const msgErr = ref(false)
const bootState = ref('checking') // checking | online | offline
const serverVersion = ref('')
const submitting = ref(false)
const lastErrCode = ref('')

onMounted(() => {
  loadSiteName(); loadSiteIcon() // 异步拉取系统名/图标（公开接口，不阻塞登录）
  checkBackend()
})

// 同时探测健康检查与是否已有用户：既给出实时状态，也决定登录/首次创建管理员模式。
async function checkBackend() {
  bootState.value = 'checking'
  try {
    const [health, status] = await Promise.all([api.health(), api.authStatus()])
    serverVersion.value = health?.version || ''
    registerMode.value = !status?.data?.has_users
    bootState.value = 'online'
    if (msgErr.value && lastErrCode.value === 'network') {
      msg.value = ''
      msgErr.value = false
      lastErrCode.value = ''
    }
  } catch (e) {
    bootState.value = 'offline'
    lastErrCode.value = e?.code || 'network'
    if (!msg.value) flash('无法连接后端服务，请按下方提示排查', true)
  }
}

function flash(text, err = false) {
  msg.value = text
  msgErr.value = err
}

// 把服务端/网络错误翻译成可执行的中文提示（不改变后端返回码与业务逻辑）。
function explainAuthError(e) {
  const code = e?.code || ''
  if (code === 'network') return '无法连接后端服务，请确认服务端已启动后重试'
  if (code === 'unauthorized') return '用户名或密码错误，请重新输入'
  if (code === 'too_many_requests') return e?.message || '登录失败次数过多，请稍候重试'
  if (code === 'forbidden') return '系统已存在账号，注册已关闭，请直接登录'
  if (code === 'reserved') return e?.message || '该用户名为系统保留'
  if (code === 'bad_request') return registerMode.value ? '用户名或密码不符合要求（密码至少 6 位）' : '请输入用户名和密码'
  if ((e?.status || 0) >= 500) return '服务端内部错误，请查看服务端日志排查（bash scripts/deploy.sh logs）'
  return e?.message || (registerMode.value ? '创建账号失败' : '登录失败')
}

async function submit() {
  if (submitting.value) return
  msg.value = ''
  msgErr.value = false
  lastErrCode.value = ''
  const u = form.username.trim()
  if (!u || !form.password) { flash('请输入用户名和密码', true); return }
  if (registerMode.value) {
    if (form.password.length < 6) { flash('密码至少 6 位', true); return }
    if (form.password !== form.confirm) { flash('两次输入的密码不一致', true); return }
  }
  submitting.value = true
  try {
    if (registerMode.value) {
      await authRegister(u, form.password)
    } else {
      await authLogin(u, form.password, remember.value)
    }
    const rawRedirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
    const target = rawRedirect.startsWith('/') && !rawRedirect.startsWith('/login') ? rawRedirect : '/'
    router.replace(target)
  } catch (e) {
    lastErrCode.value = e?.code || ''
    flash(explainAuthError(e), true)
    if (e?.code === 'network') bootState.value = 'offline'
    // 注册关闭（期间已有其它端创建了管理员）：切回登录模式，避免反复提交失败
    if (e?.code === 'forbidden' && registerMode.value) {
      registerMode.value = false
      form.confirm = ''
    }
  } finally {
    submitting.value = false
  }
}
</script>
