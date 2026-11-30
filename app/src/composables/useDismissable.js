// 弹层通用行为：系统返回手势（安卓全屏手势）+ 底部安全区。
// 返回手势经 nativeFeel 的 pushBackGuard 压栈：APK 内由原生 onBackPressed → __hcBack()
// 触发，后打开的弹层优先响应；浏览器端无原生壳时注册无副作用。
import { computed, onBeforeUnmount, onMounted, watch } from 'vue'
import { pushBackGuard } from '@/utils/nativeFeel'

/**
 * @param {() => boolean} open 弹层是否打开（响应式 getter）
 * @param {() => void} close 系统返回手势触发时的关闭回调
 * @returns {{ safeStyle: import('vue').ComputedRef<{ paddingBottom: string }> }}
 *   safeStyle：绑定到滚动容器/底部区域，让内容避开系统手势条
 */
export function useDismissable(open, close) {
  let off = null
  const sync = (isOpen) => {
    off?.()
    off = isOpen ? pushBackGuard(close) : null
  }
  watch(open, sync, { immediate: true })
  onBeforeUnmount(() => off?.())

  // 系统手势条 / 导航栏高度：原生注入 --sai-bottom，浏览器回落 env(safe-area-inset-bottom)
  const safeStyle = computed(() => ({ paddingBottom: 'var(--sai-bottom)' }))

  return { safeStyle }
}

/**
 * 条件渲染弹层专用：组件挂载即代表弹层打开，卸载即关闭。
 * 挂载时压入返回手势栈，卸载时自动出栈，保证「最后打开的弹层最先响应」。
 * @param {() => void} close 系统返回手势触发时的关闭回调
 */
export function useBackClose(close) {
  let off = null
  onMounted(() => { off = pushBackGuard(close) })
  onBeforeUnmount(() => off?.())
}
