import type { CapacitorConfig } from '@capacitor/cli'

const config: CapacitorConfig = {
  appId: 'com.luminahome.app',
  appName: 'Sticky Kee',
  webDir: 'dist',
  server: {
    androidScheme: 'https',
  },
  // 原生启动屏背景对齐深色主题（默认 #0E0F12），避免系统白屏一闪。
  // 若未安装 @capacitor/splash-screen，下面 backgroundColor 仅作 manifest/状态栏参考值。
  backgroundColor: '#0E0F12',
  android: {
    backgroundColor: '#0E0F12',
  },
}

export default config