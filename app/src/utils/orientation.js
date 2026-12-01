// 移动端横竖屏状态：APK 横屏时底栏改为右侧竖栏、页面内容让出右侧空间。
// 用模块级 reactive 单例，App 启动时注册一次监听，所有组件共享同一份状态。
import { reactive } from 'vue'
import { isApk } from '@/utils/serverConfig'

const win = typeof window !== 'undefined' ? window : null

export const orientation = reactive({
  landscape: !!win && win.innerWidth > win.innerHeight,
  compact: !!win && win.innerWidth < 1024, // 手机/平板竖屏宽度档（lg 断点以下）
  wide: !!win && win.innerWidth >= 640,    // 与 Tailwind sm 断点一致（横屏浮窗/居中弹层）
})

// APK 横屏：仅手机 App 需要走右侧竖栏布局；Web 宽屏不是“横屏手机”
export function isApkLandscape() {
  return isApk && orientation.landscape
}

let started = false
export function startOrientationWatch() {
  if (started || !win) return
  started = true
  const apply = () => {
    const w = win.innerWidth
    const h = win.innerHeight
    orientation.landscape = w > h
    orientation.compact = w < 1024
    orientation.wide = w >= 640
  }
  apply()
  win.addEventListener('resize', apply)
  // Android WebView 旋转后尺寸可能晚一帧稳定：change 后补测一次
  win.addEventListener('orientationchange', () => { apply(); setTimeout(apply, 160) })
  try { win.screen?.orientation?.addEventListener?.('change', apply) } catch { /* 老 WebView 无此 API */ }
}
