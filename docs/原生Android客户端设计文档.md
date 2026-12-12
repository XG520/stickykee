# 原生 Android 客户端设计文档（Sticky Kee Native）

> 版本：v1.0（设计评审稿） · 日期：2026-12-07
> 本文档为**设计方案**，未经确认不进入开发。确认项见文末「待决断清单」。
> **更新**：本文的 UI 设计、版本线（已从 `2.0.x` 改为从 `0.0.1` 起）与实现现状，请以 [原生客户端UI现状与设计规范](原生客户端UI现状与设计规范.md) 为准；KMP 架构、WS 状态同步、API 对接、构建发版等部分继续有效。

---

## 1. 背景与目标

现有移动端是 Capacitor/WebView 壳（`apk/`）加载 Vue 前端。目标：在根目录新建 `app-android/`，用 **Kotlin Multiplatform (KMP)** 实现原生 Android 客户端，功能对齐现有 Web 端，**不改动** `app/`、`server/`、`apk/` 三个既有目录。

已确认的决策：

| 决策项 | 结论 |
| --- | --- |
| 技术栈 | KMP（commonMain 业务层按可共享 iOS 设计） |
| 本次交付 | 仅 Android；UI 层 Jetpack Compose |
| 重型模块 | 3D 户型图编辑器、卡片仪表盘（展示+编辑，含代码卡）、自动化编辑器 → **WebView 内嵌现有 Web 页**（零重写）；加密 IM + 语音通话 → **原生重写** |
| 服务端 | 复用现有 Go 后端 REST/WS API，服务端零改动 |
| 新目录 | `app-android/`（与 `apk/` 并列） |
| 发布形态 | **另起炉灶**：独立 applicationId + 独立签名 + 独立版本线，与旧 APK 共存安装、互不覆盖 |

**「另起炉灶」意味着什么（务必明确）**：

- **账户数据不丢**：财务、库存、设备、卡片、户型图、偏好等都存服务端，登录同一账户即同步。
- **本地态需重设**：服务器地址、登录 token 缓存、通知/定位/自动记账等系统授权，需在新客户端重新配置一次。
- **新旧 APK 并存**：两个独立应用，系统视为不同 App，用户手动选择用哪个；旧 APK 不受任何影响。

**为什么重型模块（卡片 / 3D 户型图 / 自动化编辑器）走 WebView**：卡片内容是用户手写的 `html+css+js`，Android 没有能直接渲染任意 HTML 的原生引擎，只能跑在 WebView；three.js 场景（约 4800 行交互代码）没有原生等价物，Kotlin 自研 OpenGL/Vulkan 3D 引擎工作量以月计；自动化编辑器（约 1742 行触发器/条件/动作向导）是重交互向导，原生化成本同样高。三者内嵌 WebView 复用现有 Vue 页，功能零折损、单一实现不 fork。

---

## 2. 技术选型论证

| 维度 | KMP（选定） | 纯 Kotlin 单端 | 继续 Capacitor 壳 |
| --- | --- | --- | --- |
| 实时性 | 原生 OkHttp WS 后台不冻结，状态毫秒级 | 同左 | WebView 后台冻结，需原生 WS 桥补 |
| 维护成本 | 业务层一次编写；本期仅 Android，KMP 约束成本≈0 | 最低 | 现状：双端维护壳+Vue |
| iOS 前瞻 | commonMain 直接复用 | 需重写 | 需重写 |
| 资源占用 | 原生 UI + 原生 WS | 同左 | WebView 内存开销高 |
| 开发量 | 高（约 12 个页面族 + IM/通话） | 同左 | 已完成 |

**选型结论**：KMP。本期 `commonMain` 只放平台无关代码（API/WS/状态/加密/模型），Android UI 用 Compose；未来开 iOS 时 commonMain 原样复用，UI 层换 SwiftUI。

**网络库**：commonMain 统一用 **Ktor Client**——REST 走其 Http 引擎，WS 走其 WebSockets 插件（multiplatform 官方支持，iOS 可用）。**不再混用 OkHttp**：OkHttp 官方不发布 iOS artifact，非真正的 multiplatform；Android 后台保活由前台服务保证，不依赖 OkHttp 的 socket 存活特性。

---

## 3. 工程结构

```
app-android/
├── settings.gradle.kts
├── build.gradle.kts                  # 根：插件/仓库/依赖版本统一管理
├── gradle/libs.versions.toml
├── gradle/wrapper/…
├── common/                          # KMP 业务库（未来 iOS 复用）
│   └── src/
│       ├── commonMain/kotlin/cn/stickykee/nativeapp/common/
│       │   ├── model/               # 数据模型（对齐 server JSON）
│       │   │   ├── entity.kt        # HA 实体/registry/服务
│       │   │   ├── finance.kt       # 账户/分类/流水/预算/报表
│       │   │   ├── inventory.kt     # 物品/批次/购物/位置/条码
│       │   │   ├── im.kt            # 会话/消息/联系人
│       │   │   ├── pref.kt          # 用户偏好
│       │   │   └── ...
│       │   ├── api/
│       │   │   ├── ApiClient.kt     # Ktor：Bearer 注入、错误归一、140+ 端点分组
│       │   │   └── ApiErrors.kt
│       │   ├── realtime/
│       │   │   ├── WsClient.kt      # 连接/重连/心跳 ping-pong/指数退避
│       │   │   └── EntityStateStore.kt  # ★ 核心：状态同步状态机（见 §4）
│       │   ├── crypto/
│       │   │   └── SealCipher.kt    # NaCl Box（Tink，KMP 支持）对齐 @noble seal
│       │   ├── storage/
│       │   │   ├── KeyValueStore.kt # expect/actual（Android: DataStore）
│       │   │   └── CacheDb.kt       # 实体状态持久化（SQLDelight，KMP 一等公民）
│       │   └── server/
│       │       └── ServerConfig.kt  # 服务器地址/token 存取 + 连通性探测
│       └── commonMain/cocoapods/    # 预留（iOS 期启用）
├── app/                             # Android 应用
│   └── src/main/kotlin/cn/stickykee/nativeapp/
│       ├── MainActivity.kt
│       ├── server/ServerConfigActivity.kt   # 首启/设置里配服务器地址
│       ├── ui/
│       │   ├── theme/Theme.kt
│       │   ├── nav/NavGraph.kt             # 根导航（对应 LifeLayout）
│       │   ├── login/LoginScreen.kt
│       │   ├── home/HomeScreen.kt          # 仪表盘：WebView 承载（见 §6）
│       │   ├── life/LifeHomeScreen.kt      # 生活概览
│       │   ├── finance/                    # 11 页：Ledger/Charts/Plan/Add/Calc/
│       │   │   └── …                       # Reports/Accounts/Categories/Recurring/Auto/Me
│       │   ├── stock/StockScreen.kt
│       │   ├── shopping/ShoppingScreen.kt
│       │   ├── device/DevicesScenesScreen.kt
│       │   ├── im/                         # 会话列表/聊天窗/灯箱/语音通话 overlay
│       │   │   └── …
│       │   ├── map/MapScreen.kt            # 地图：高德 Android SDK（家/人员头像标记、3D/卫星图层、路线规划）
│       │   ├── map/TrackReplayScreen.kt    # 足迹回放独立窗口（独立 MapView + 行程设置 + 播放条）
│       │   ├── settings/SettingsScreen.kt
│       │   └── web/WebEditorHost.kt        # ★ 重型页 WebView 容器（见 §6）
│       ├── service/
│       │   ├── WsForegroundService.kt      # WS 前台保活（替代 KeepAliveService）
│       │   ├── NotificationService.kt      # 通知 + 小米超级岛（移植 MiIsland）
│       │   ├── TtsService.kt               # Edge TTS
│       │   ├── GpsTracker.kt               # 定位上报（HA mobile_app webhook）
│       │   ├── CallAudio.kt                # WebRTC/Opus 通话音频
│       │   └── AutoFinanceListener.kt      # 支付通知监听自动记账
│       └── bridge/NativeJsBridge.kt        # WebView 页的 JS interface（见 §6）
├── scripts/build-android.ps1        # 构建脚本（见 §7）
└── README.md
```

包名（applicationId）：`cn.stickykee.nativeapp`（与壳 `cn.stickykee.app` 不同 → 系统视为两个独立应用，**天然不覆盖、可共存**）。另起炉灶：签名用独立 keystore、版本号独立线、本地态（服务器配置/登录态/系统授权）各自独立。

---

## 4. 核心设计：HA 实体状态同步（移植 Web 端已验证机制）

Web 端 `app/src/store/index.js` 的状态同步经多轮修复已稳定，**必须等价移植**为 `EntityStateStore`（纯 Kotlin，可单测）：

| Web 端机制 | KMP 对应 |
| --- | --- |
| IndexedDB 缓存 fillOnly（只补空缺，不覆盖权威值） | SQLDelight 缓存表 + `applySnapshot(mode=fillOnly)` |
| WS 首帧全量快照 `replace` + seq 去重 | `applySnapshot(mode=replace, seq)`；`seq ≤ lastSeq` 丢弃 |
| 增量帧 `removed`/`stale` 字段处理 | 增量 apply 支持 removed 列表；stale=true 触发 REST 纠正 |
| 10s 无 state 帧 REST 兜底 | 定时器 + `/entities` REST 拉取 |
| 断线原生 WS 回退 | KMP 单一 WS 客户端（原生无 WebView 冻结问题，无需双通道） |
| Vue 响应式通知 | `StateFlow<Map<String, EntityState>>` 按实体分片 emit |

**关键简化**：Web 端「原生 OkHttp WS 与 JS WS 双通道回退」是为 WebView 冻结设计的；原生端只有一个 Ktor WS 通道（连接/重连/心跳逻辑参考现有 `apk/.../NativeWsClient.java`），机制更简单。

---

## 5. API 对接

- **REST**：`/api/v1`，`Authorization: Bearer <token>`。140+ 端点按域分组进 `ApiClient`（finance/inventory/im/pref/entity/user…），直接对照 `app/src/api/index.js` 逐端点移植（含财务域 35、库存域 30、IM 域 21）。
- **WS**：`/api/v1/ws?instance=&token=&device=`。下行消息类型全集：`state`（全量+增量）、`notify_apk`、`im`、`prefs`、`reload`、`instances`、`call`（信令）、二进制帧（Opus 语音）。上行仅 `{"type":"ping"}`。
- **认证**：token 30 天 TTL 无 refresh；登录页拿 token 存 DataStore（加密），过期重登。
- **服务器地址**：首启 `ServerConfigActivity` 原生配置（等价现有壳的 ServerConfigActivity），存 DataStore；支持多实例切换。
- **零服务端改动**：Origin 白名单已有放行逻辑；`device` 参数传原生设备 id。

---

## 6. WebView 桥接（重型模块）

**承载页面**（均从服务器 URL 加载现有 Vue 构建产物，`/apk/` 路由 base）：
1. 首页仪表盘（展示 + 编辑，含代码卡）：现有 HomeCanvas 卡片编辑/VisualStage/代码卡入口
2. 3D 户型图编辑器：`/apk/floorplan`
3. 自动化编辑器：现有场景/自动化编辑向导

**JS 桥**：`addJavascriptInterface(NativeJsBridge, "StickyKeeNative")`，与现有 `NativeBridge` **同名同协议**（Web 端代码无需改动），实现方法子集：

```
vibrate / getInsetTop/Bottom / setBars / keepScreenOn
speakEdge2 / cancelTTS / stopSystem / edgeVoices
showNotification2 / callNotification / cancelCallNotification
startNativeWs / stopNativeWs / sendNativeWs / sendNativeWsBinary   ← WS 仍走原生通道
getServerConfig / setServerConfig
scanBarcode / hasGps / startGpsWatch / stopGpsWatch / geocode
getAppVersion / deviceUid / downloadAndInstallApk
```

**认证注入**：进 WebView 前 `evaluateJavascript` 注入 `window.__TOKEN__`，或复用 Web 端 sessionStorage 登录态；token 刷新时同步。

**生命周期**：全屏 Activity 承载，返回手势/标题栏返回；WebView 页内状态变更经 WS/REST 回传，返回原生页后由共享 `EntityStateStore` 自动一致（同源 WS 推送）。

---

## 7. 构建与发版

- 新脚本 `app-android/scripts/build-android.ps1`：
  1. 版本一致性校验（app-android 内单一 `version.json`）
  2. `gradlew assembleRelease`（JDK17）
  3. 签名：**新建独立 keystore**（`app-android/keystore/` 入库；不复用旧壳 keystore，避免沿用其已泄露的明文密码）；因 applicationId 不同，与旧 APK 并存、无覆盖安装逻辑
  4. 产物 `app-android/release/stickykee-native.apk` + 分发目录
- 版本号：从 `0.0.1` 起的独立版本线（versionCode 自 1 起，与旧 APK 的 1.x 线无版本比较关系）。版本号单一来源为 `app-android/version.json`，构建时由 `build.gradle.kts` 读取。
- 发版通道：**沿用 Web 页面分发**——服务端 `/api/v1/app/download` 增加 native 分支（或新增 `/api/v1/app/download-native`），Web 端加「原生客户端」下载入口；按 applicationId/版本线区分，不影响旧 APK 下载。

---

## 8. 原生能力迁移清单（从 apk/ 参考移植）

| 能力 | 现有实现（Java） | 新实现 |
| --- | --- | --- |
| WS 保活 | `NativeWsClient` + `KeepAliveService` | `WsForegroundService`（Compose 时代前台服务合规声明） |
| 通知+小米超级岛 | `NativeBridge` + `MiIsland` | `NotificationService`（miui.focus.param 逻辑照抄） |
| 来电横幅 | `callNotification` 系列 | 同协议移植 |
| TTS | `EdgeTTS` | 照抄 |
| GPS 上报 | `NativeSensorReporter` + HA webhook | `GpsTracker` |
| 地图显示 | （现有走 WebView 高德 JS） | **高德 Android SDK**（MapView + 路线规划 SDK；家/区域范围圈、人员头像标记、标准/卫星/夜间 + 3D 建筑俯视、路况；足迹回放为独立窗口 `TrackReplayScreen`，原生重写，不在主地图上叠加） |
| 扫码 | `BarcodeScannerActivity` | 照抄（CameraX+MLKit） |
| 自动记账 | `FinanceNotificationService` | 照抄（NotificationListenerService） |
| 库存提醒闹钟 | `StockReminder` | 照抄 |
| 语音通话 | Web 端 WebRTC | **WebRTC Android SDK（audio-only）**（信号走 WS `call` 信令，与 Web 互通；按 ABI 分包） |
| IM E2E 加密 | Web 端 @noble seal | Tink NaCl Box（KMP 支持，interop 单测对齐） |

---

## 9. 开发阶段与交付物

| 阶段 | 内容 | 交付物 |
| --- | --- | --- |
| S1 骨架 | 工程脚手架、登录/多用户/实例切换、服务器配置页、主题、导航框架、WS+EntityStateStore、设置页（连接分组）、设备列表最小页 | 可登录、可看设备实时状态的壳 App |
| S2 财务 | 明细/图表/计划/记一笔/计算器/报表/账户/分类/周期账单/自动记账 11 页 + 自动记账监听 | 财务模块全功能 |
| S3 生活 | 生活概览、首页仪表盘（WebView 承载）、库存、购物 | 生活域全功能 |
| S4 设备/场景 | 设备 registry 控制、场景触发（自动化编辑器走 WebView，见 S6） | HA 控制全功能 |
| S5 IM/通话 | 会话列表、聊天（seal 加密）、图片/语音/撤回、语音通话 | 消息中心全功能 |
| S6 地图+桥接 | 原生高德地图（地图/轨迹回放/路线规划/定位上报）；WebView 桥接户型图+仪表盘+自动化编辑器 | 全功能对齐 |

每阶段结束：`gradle check` + 真机冒烟清单。

---

## 10. 风险清单

| 风险 | 等级 | 缓解 |
| --- | --- | --- |
| **本机无 Android SDK，无法本地编译验证** | 高 | 代码完成即交付；编译验证依赖打包机/Docker（与现有 apk 同链路）；commonMain 可本地跑 JVM 单测（状态机/加密/模型） |
| 语音通话复杂度（WebRTC + Opus 中继互通） | 高 | S5 单独阶段；先做信令+音频打通，再对齐 Web 端互通 |
| seal 加密 interop 错误导致消息不可解 | 高 | 用 Web 端 @noble 生成向量做 Kotlin 往返单测（interop vectors） |
| WebView 与原生双态维护（编辑器页改 Vue = 双端都变） | 中 | 编辑器保持单一 Vue 实现，不 fork |
| 前台服务后台限制（Android 14+） | 中 | WS 保活用前台服务+用户授权；断线靠 REST 兜底（状态机已含） |
| 高德 SDK Key | 中 | 需单独申请 Android SDK Key（与 Web JS Key 独立配额）；轨迹回放/路线规划原生重写工作量上升 |
| 工作量大（12 页面族 + IM/通话） | 高 | 分 6 阶段交付，S1 后即可日常使用 |

---

## 11. 验证策略

- **本地可执行**：`common` 模块 JVM 单测（EntityStateStore 状态机：fillOnly/replace/seq/removed/stale/兜底；SealCipher interop；模型反序列化）
- **打包机**：`gradlew assembleRelease` 通过、新 APK 安装启动不崩（与旧 APK 并存，不覆盖）
- **真机验收清单**（每阶段）：
  - S1：冷启动秒级出最新实体状态；断网重连恢复；30 天 token 过期重登
  - S2：记一笔→明细秒级可见；转账/OCR/CSV 导入导出
  - S3：库存增耗/扫码；仪表盘（WebView）打开流畅、卡片与 Web 端一致
  - S4：设备 toggle 秒级生效；场景一键触发
  - S5：与 Web 端互发消息可互相解密；语音通话双端互通
  - S6：原生地图轨迹回放平滑、路线规划正确；户型图/仪表盘/自动化编辑器 WebView 内操作与现状一致

---

## 12. 决策记录（已定稿）

1. **版本号方案**：独立版本线从 `0.0.1` 起（versionCode 1）+ 独立 applicationId，另起炉灶、不覆盖旧 APK。
2. **发版通道**：沿用 Web 页面分发——服务端 `/api/v1/app/download` 增加 native 分支，Web 端加「原生客户端」下载入口。
3. **S1 范围**：登录+设置+WS 状态机 + 设备列表最小页，交付「可登录、可看设备实时状态」的可验证壳。
4. **UI 视觉**：沿用 Web 端主题（9 套主题变量 → Compose ColorScheme 映射），保持品牌一致。
5. **地图方案**：地图显示用高德 Android SDK（需单独申请 Android SDK Key，与 Web JS Key 独立配额），轨迹回放/路线规划原生重写；定位上报走原生 GpsTracker。
6. **IM 通话**：接受 WebRTC Android SDK，用 audio-only 构建 + 按 ABI 分包（约 10MB）。
