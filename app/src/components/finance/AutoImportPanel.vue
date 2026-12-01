<template>
  <div class="space-y-3 lg:grid lg:grid-cols-12 lg:gap-5 lg:space-y-0 lg:items-start">
    <div class="space-y-3 lg:col-span-7 lg:col-start-1">
      <!-- 通知监听状态 -->
      <section class="rounded-2xl bg-surface border border-border p-4 space-y-3">
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-2">
            <span class="w-2 h-2 rounded-full" :class="auto.enabled ? 'bg-success' : 'bg-error'"></span>
            <span class="text-sm font-medium font-body">通知监听</span>
          </div>
          <span class="text-[11px] font-body" :class="auto.enabled ? 'text-primary' : 'text-error'">
            {{ auto.enabled ? '已开启' : '未开启' }}
          </span>
        </div>

        <div v-if="!auto.supported" class="text-xs text-muted font-body leading-relaxed">
          网页版无法监听手机通知。安装糯米 APK 后，在「自动记账」中开启系统「通知使用权」，
          微信 / 支付宝的支付通知即可自动入账。
        </div>
        <template v-else>
          <div class="rounded-xl bg-surface-alt p-3 space-y-2">
            <div class="flex items-center justify-between text-xs text-muted font-body">
              <span>待同步</span><span class="tabular-nums">{{ auto.pending || 0 }} 条</span>
            </div>
            <div class="flex items-center justify-between text-xs text-muted font-body">
              <span>服务配置</span><span>{{ auto.configured ? '已连接' : '未连接' }}</span>
            </div>
          </div>
          <div class="flex flex-wrap gap-2">
            <button class="px-3 py-2 rounded-lg bg-primary text-white text-xs" @click="enableNotifyAccess">
              {{ auto.enabled ? '打开系统设置' : '开启通知使用权' }}
            </button>
            <button class="px-3 py-2 rounded-lg bg-surface-alt border border-border text-xs text-muted" @click="refresh">刷新状态</button>
            <button class="px-3 py-2 rounded-lg bg-surface-alt border border-border text-xs text-muted" @click="syncNow">立即同步</button>
          </div>
          <p class="text-[11px] text-muted font-body leading-relaxed">
            仅读取微信、支付宝通知的标题与正文用于识别金额，其他应用通知不会被读取或上传；识别失败不会入账。
            开启后回到本页点「刷新状态」即可查看结果。
          </p>
        </template>
      </section>

      <!-- 官方账单导入 -->
      <section class="rounded-2xl bg-surface border border-border p-4 space-y-2.5">
        <div class="flex items-center justify-between">
          <span class="text-sm font-medium font-body">官方账单 CSV 导入</span>
          <span class="material-symbols-outlined text-base text-muted">upload_file</span>
        </div>
        <p class="text-[11px] text-muted font-body leading-relaxed">
          支付宝 / 微信导出的官方账单可直接导入，重复交易自动跳过，导入后可在账本中查看与分类。
        </p>
        <button class="px-3 py-2 rounded-lg bg-surface-alt border border-border text-xs text-muted" @click="importOpen = true">
          打开导入
        </button>
      </section>
    </div>

    <!-- 说明 -->
    <section class="rounded-2xl bg-surface border border-border p-4 space-y-2 lg:col-span-5 lg:col-start-8">
      <div class="text-sm font-medium font-body">工作原理</div>
      <ol class="space-y-2 text-[11px] text-muted font-body leading-relaxed list-decimal pl-4">
        <li>系统通知到达时，读取微信 / 支付宝的支付通知标题与正文。</li>
        <li>本地识别金额、商户与收支方向，识别失败不入账。</li>
        <li>识别成功后生成待同步记录，连接服务后自动写入账本。</li>
        <li>所有数据仅保存在你的服务器，不会上传到第三方。</li>
      </ol>
    </section>

    <ImportDialog v-model="importOpen" :accounts="accounts" @changed="emit('changed')" />
  </div>
</template>

<script setup>
import { ref } from 'vue'
import ImportDialog from './ImportDialog.vue'
import {
  autoFinanceStatus,
  autoFinanceSupported,
  flushAutoFinance,
  openNotificationAccess,
  syncAutoFinanceConfig,
} from '@/utils/autoFinance'

defineProps({
  accounts: { type: Array, default: () => [] },
})
const emit = defineEmits(['changed'])

const importOpen = ref(false)
const auto = ref({ supported: false, enabled: false, configured: false, pending: 0 })

function refresh() {
  if (!autoFinanceSupported()) {
    auto.value = { supported: false, enabled: false, configured: false, pending: 0 }
    return
  }
  syncAutoFinanceConfig()
  auto.value = autoFinanceStatus()
}

function enableNotifyAccess() {
  syncAutoFinanceConfig()
  openNotificationAccess()
}

function syncNow() {
  syncAutoFinanceConfig()
  flushAutoFinance()
  window.setTimeout(refresh, 1200)
}

refresh()
</script>
