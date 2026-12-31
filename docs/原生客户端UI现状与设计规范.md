# 原生客户端 UI 现状与设计规范

> 版本：v1.0（现状基线） · 日期：2026-12-10 · 适用：`app-android/` 原生客户端
> 本文以**当前代码为唯一事实来源**，整合了原《原生Android客户端设计文档》《原生APK桌面化UI设计文档》《HyperCeiler风格UI优化方案》《主题系统架构与组件适配规范》四份文档。凡与代码不符的旧描述（如「独立版本线 2.0.x」「保留底部导航」「固定 4 列」）均已按现状更正。新增/改动 UI 时以本文为准。

---

## 0. 一句话现状

原生客户端（`cn.stickykee.nativeapp`，版本从 **v0.0.1** 起）已彻底去底栏化：登录后唯一主界面是**小米式桌面** `LauncherScreen`（网格 + 左右分页 + 底部 5 槽 dock + 预设小组件 + 编辑态），6 个功能入口与财务/库存/IM/地图等页面以**详情页栈**覆盖在桌面上方；主题系统（含主题商店、自定义主题、主题包导入）与 HyperOS 视觉口径（连续曲率圆角、MD3 状态层、emphasized 曲线）已全量落地。服务端零改动，与旧 APK 共存安装。

---

## 1. 定位与边界

| 项 | 值 |
| --- | --- |
| 工程目录 | `app-android/`（KMP：`common/` 业务层 + `app/` Android UI） |
| applicationId | `cn.stickykee.nativeapp`（与旧壳 `cn.stickykee.app` 不同，可共存不覆盖） |
| UI 技术 | Jetpack Compose + Material 3 |
| 版本线 | 独立版本线，从 `0.0.1`（versionCode 1）起，与旧 APK 的 1.x 线无比较关系 |
| 版本单一来源 | `app-android/version.json`，由 `app/build.gradle.kts` 读取 |
| 重型模块 | 3D 户型图、自动化编辑器 → WebView 内嵌现有 Vue 页（`WebEditorHost`）；卡片小组件与编辑器 → 原生渲染（`ui/card/*`）；代码卡仍走 WebView |
| 原生重写 | IM + 语音通话、地图（高德 SDK）、扫码、记账、库存、设备/场景 |
| 服务端 | 复用现有 Go REST/WS API，零改动；同账号登录数据同步 |
| 编译 | JDK17 + Android SDK34，本机无 SDK，走打包机/Docker |

> 背景与决策始末见 [原生Android客户端设计文档](原生Android客户端设计文档.md)（总纲，KMP 架构 / WS 状态同步 / API 对接 / 构建发版等部分继续有效；其 UI 与版本线部分以本文为准）。

---

## 2. 导航架构（已去底栏）

`ui/nav/ShellScreen.kt` 的真实结构：

```
Dest: ServerConfig → Login → Shell
Shell 内：
  stack = mutableStateListOf<Detail>()
  when (stack.lastOrNull()) {
    null  -> Scaffold(snackbar) { LauncherScreen(...) }   ← 唯一主界面，无 bottomBar
    else  -> 按 Detail 分派详情页（BackHandler → pop 回桌面）
  }
```

- **底部导航已移除**：`Scaffold` 无 `bottomBar` 参数，`GlassBottomBar.kt` / `Tab` 枚举为未再引用的残留文件（保留待清理，勿再接入）。
- **详情页栈**：功能图标通过 `onOpenApp` → `push(Detail.X)`；返回键/顶栏 `pop()` 逐级退栈回桌面。
- **Detail 全集**（`ui/nav/Dest.kt`）：`Map` / `Devices` / `Conversations` / `Life` / `Settings` / `SettingsSection(id)` / `ThemeStore` / `Floorplan` / `AutomationEditor` / `CardEditor(pageId,cardId)` / `Chat(user)`，以及财务 `FinanceHome` / `Transactions` / `AddTransaction` / `FinanceReports` / `FinanceBudget` / `FinanceAccounts` / `FinanceCategories` / `FinanceRecurring` / `FinanceAuto`，库存 `Stock` / `Shopping`。
- 功能入口映射：`map`→`Detail.Map`、`floorplan`→`Floorplan`、`devices`→`Devices`、`messages`→`Conversations`、`life`→`Life`、`settings`→`Settings`。
- `WebView` 承载：`Detail.Floorplan` → `/apk/floorplan`，`Detail.AutomationEditor` → 现有自动化编辑页。

---

## 3. 桌面（LauncherScreen）

文件：`ui/launcher/`。核心组件见 §3.7。

### 3.1 数据模型（`common/model/launcher.kt`）

```kotlin
data class LauncherItem(
    val kind: String = "icon",   // icon / widget / app / preset
    val entityId: String = "",   // icon：HA 实体
    val cardId: String = "",     // widget：卡片
    val appId: String = "",      // app：map|floorplan|devices|messages|life|settings
    val presetId: String = "",   // preset：预设小组件 id（clock）
    val w: Int = 1, val h: Int = 1,
    val slot: Int = -1,          // row*64+col，-1 自动排布
)
data class LauncherLayout(
    val version: Int = 1,
    val pages: List<LauncherPage> = emptyList(),
    val dock: List<LauncherItem> = emptyList(),   // 底部常驻 dock
)
```

- `itemKey(item)` 带类型前缀（`icon:` / `widget:` / `app:` / `preset:`），避免串项。
- `normalizeLauncherItem(item, columns)` 夹紧占格：`w ∈ [1, columns]`、`h ∈ [1,4]`。
- 所有新增字段有默认值，旧 JSON 反序列化兼容。

### 3.2 排版预设（`LauncherMetrics.GridPreset`）

列数/行数/格尺寸随 `ThemeConfig.gridPreset` 切换（持久化在 `user_prefs.theme`），**不是固定 4 列**：

| 预设 key | 列×行（每页容量） | 图标格 | 行高 | 横/纵间距 | 左右留白 | 标签字号 |
| --- | --- | --- | --- | --- | --- | --- |
| `4x6` | 4×6（24） | 52dp | 96dp | 12/10dp | 14dp | 11 |
| `4x7` | 4×7（28） | 46dp | 80dp | 10/8dp | 12dp | 10 |
| `5x9` | 5×9（45） | 36dp | 64dp | 8/6dp | 10dp | 9 |

`LauncherMetrics.applyPreset(key)` 由 `LauncherScreen` 按 `theme.config.gridPreset` 驱动，同 key 不重复赋值。图标圆角/形状/标签显隐/缩放跟随主题（`ThemeRuntime.view.icon`），但**只改视觉，不改格位与命中区**。

### 3.3 底部 dock（已实现）

- `dockSlots = 5`（跨页固定），dock 与网格**同一套图标组件、同一套槽位度量**——就是最后一行的图标，不是另一套实现。
- dock 行高 = `tile + 26dp`，未满时间距 `dockGap = 12dp`；`dockBandUp = 22dp` 上拉带避免拖出时立刻掉回网格。
- 满员时拖入回弹到原位（不写入）；支持拖拽实时换位、与网格互相拖入/拖出（`dropToDock` / `dropToGrid`、`liveDockOrder`）。
- 网格渲染时用 `dockKeys` 跳过 dock 元素，避免双重绘制。

### 3.4 预设小组件（已实现）

`LauncherPresets.kt`：内置 `clock`（4×1，渐变底 + 大时间 + 日期），作为 `kind="preset"` 自由添加/排布（原顶部固定时间卡已移除）。渲染按 `presetId` 分发，`PresetClockView` 对齐旧信息卡观感。预设时钟 `TextStyle` 带 `fontFamily = DesignTokens.fontFamily`，字族跟随主题。

### 3.5 功能入口（已实现）

`APP_ENTRIES`（`LauncherData.kt`）：地图 / 户型图 / 设备·场景 / 消息 / 生活 / 设置，添入桌面为 `kind="app"`。添加面板「功能」Tab 已接入（`options = listOf("设备","小组件","功能")`），去重走 `itemKey`；`itemKey` 为空时 `APP_ENTRIES.firstOrNull { appId }?.label` 兜底显示标签。

### 3.6 编辑交互（已实现）

| 能力 | 实现要点 |
| --- | --- |
| 进入编辑 | 长按任意图标/小组件 → 全桌抖动（`wobbleDeg=2.2°`, `wobbleMs` 走 `Motion`）+ × 徽标（`badgeSize=22dp`, 命中半径 `badgeHitR=14dp`，圆判定） |
| 拖拽换位 | 根层统一 `pointerInput` 手势层（`detectDragGesturesAfterLongPress`），位移走 `graphicsLayer`；落点按块尺寸夹取，冲突时被拖元素保住落点、另一元素让位 |
| 批量多选 / 整组移动 | `GroupState`：空心圆选中，长按已选中图标把整组收拢为一个可拖动整体（`stackStep=0.66f` 重叠步进）；底部胶囊「删除 N」/`removeItems` 一次 commit；整组拖到页预览图松手 = 批量放到那一页 |
| 删除 | 圆形热区严格判定（按下与释放均在圆内），编辑态 × 徽标 |
| 添加 | 长按空白格记录 `pendingSlot`（不自动弹抽屉），编辑态顶部胶囊右侧「＋」入口；半屏 `GlassSheet` 三分类 Tab |
| 分页 | `HorizontalPager` + 页指示点（`pageDot=5dp`）；满页自动翻页（`PAGE_CAPACITY` 判定） |
| 编辑进出动画 | 过渡走 GPU：`Animatable` + `graphicsLayer.translationY` 插值，padding 只在切换瞬间固化一次，动画路径上无 layout（见 `LauncherScreen.kt`）。以 `editT∈[0,1]` 作唯一形态因子（0=非编辑、1=编辑，与方向无关），统一公式 `editVisualCellH`/`editContentDY`/`editDockDY` 保证首帧即补偿、末帧精确归零；过渡态用进度对齐判定（`editTransitioning`）而非 `isRunning`，消除翻转首帧的闪烁。进入 260ms/`emphasized`、退出 200ms/`decelerate`，均经 `Motion.ms` 主题缩放（见 `LauncherMetrics.editEnterMs/editExitMs`、`LauncherDock.edit*Easing()`） |

### 3.7 布局持久化与热刷新（已实现）

- 桌面布局键 `launcher_apk`（`LauncherApi` / `LauncherLayoutStore`）；小组件布局键 `dashboard_apk`（`CardApi` / `CardLayoutStore`）；账号级共享。
- 本地 DataStore（`stickykee_native`）首帧兜底 + 服务端权威；`ensureLoaded()` 防止加载失败用空布局覆盖后端。
- 拖拽过程只更新内存 `slot`，松手才 `saveLayout`；WS `prefs` 广播 + `recentSelfSave()` 窗口跳过自触发回显。
- 后台同步服务端最多一次；服务端变更经 WS `prefs` 热刷。

### 3.8 组件清单（均在 `ui/launcher/`）

| 组件 | 职责 |
| --- | --- |
| `LauncherScreen` | 桌面容器：分页、编辑态、批量、添加面板、抽屉编排、根层手势 |
| `LauncherIcon` / `LauncherDock` | 单图标格 / 底部 dock 行（共用同一渲染） |
| `LauncherHomeHeader` | 时钟信息（现为 `preset:clock`） |
| `DeviceDrawer` | 设备抽屉：实体状态 + 服务动作 + 磨玻璃背景（`blurMax=20dp`，按需挂载） |
| `LauncherLayoutStore` | 桌面布局单一数据源（含 `removeItems` / `dropToDock` / `dropToGrid`） |
| `LauncherMetrics` | 桌面规格 + 排版预设 |
| `LauncherData` / `LauncherPresets` | 域映射 / 排布 / 默认排布 / 预设小组件 |
| `LauncherActions` / `LauncherApps` | 功能入口动作与图标注册表（`APP_ENTRIES`） |

---

## 3.9 设置页（小米 HyperOS 风格，已实现）

- **主页**（`ui/settings/SettingsScreen.kt`）：顶部大标题「设置」+ 搜索框，主体为分组卡片列表，点击行进入二级详情页（分级钻取）。搜索框按标题/副标题/状态值/关键词实时过滤（`filterGroups`，大小写不敏感），无结果显示空态。
- **分组**（`SettingsCatalog.kt`）：账号与设备（账号 / 用户管理[管理员] / 我的设备 / 接口与密钥）、连接与同步（服务器 / 实时连接 / 布局同步）、个性化（外观主题 / 桌面排版 / 主题与卡片 / 插件中心 / 天气主题 / 手环连接）、应用（自动记账 / 通知与提醒 / 微信通知[管理员] / 通知渠道[管理员] / 助手与 TTS / 关于），普通用户 16 项、管理员 19 项。每行右侧状态摘要与二级页详情同源。高德地图密钥已固化在打包配置，不设对应条目。
- **行组件**（`ui/components/SettingEntryRow.kt`）：左侧彩色圆角方块图标（固定语义色 + filled 图标，深浅主题配白图标）+ 标题 + 副标题 + 状态值 + chevron；沿用 MD3 状态层口径（按压 10% / 悬停 8%，emphasized 曲线，无 ripple/scale）、行高 54/68dp、分割线左 inset 16dp。
- **二级页**（`SettingsSections.kt`，路由 `Detail.SettingsSection(id)`）：
  - 账号：账号信息 + **修改密码**（本地校验，成功后服务端重发会话并经 `onSessionRefresh` 刷新全局登录态）。
  - **用户管理**（仅管理员）：新建用户（用户名/密码/管理员开关）、全部用户展开编辑——管理员开关（不能改自己）、记账查看/操作（即时生效并联动摘要）、地图 Key 策略（全局/本人）、重置密码、删除用户（`GlassConfirm` 确认）。API 见 common `UserApi`（/users 路由族）。
  - **接口与密钥**：HA 个人 Token（状态摘要从 GET /prefs 的 `ha_token_configured` 读取，保存/清除即时生效并触发服务端 HA 重连）、AI 配置（本人/全局作用域 + base_url/model/api_key + 保存/测试连接）、快递条码库凭据（仅管理员）。序列化格式与 Web 端 `ai_config`/`barcode_config` 逐字段一致（common `PrefsApi`，回归测试锁定）。
  - 我的设备：HA 实例切换 + **本机设备列表**（别名改名/删除，服务端尽力同步 HA 设备名）+ **传感器上报**（`GET /sensors/definitions` 清单 + 逐设备开关与上报间隔，存 prefs `sensor_config.<deviceId>`；目标设备可在已注册设备间切换，默认本机 ANDROID_ID）。**注意**：服务端要求 `sensor_config` 的值是字符串化 JSON（对象会被判 400 bad_payload）；序列化前转原生 JSON 布尔/数字（Web 端 `!!mine[key]` 判真，写字符串会误判）。间隔档位与 Web 一致：15s/30s/1m/2m/5m/15m。
  - 服务器、实时连接、布局同步（状态/按类型上传下载/冲突策略/超时/离线写入/热刷新）、外观主题（深浅模式/强调色/主题商店入口）、桌面排版（网格预设）、自动记账（开关/通知使用权）不变。
  - **通知与提醒**：消息免打扰（本机开关 `NativePrefs.isImDnd`，ShellScreen 的 IM 推送据此走静默渠道）、通知权限检查与跳转授权、通话铃声（系统铃声选择器，存本机 URI，`CallManager` 来电优先使用自定义铃声）。
  - 关于：版本/包名/退出登录。
  - 主题商店仍走既有 `Detail.ThemeStore` 独立页；**插件中心**走独立页 `Detail.PluginCenter`（列表 / 详情 / 导入弹层 / 配置表单 / 声明式功能页 / 应用主题 / 导入卡片），入口在「个性化」分组，摘要显示已安装数量。
- **状态传递**（`SettingsState.kt`）：`SettingsContext` 汇总 session/服务器/实例/WS/主题/同步状态、`apiClient`、本机 `deviceId` 与回调，主页与各二级页共享，避免参数爆炸；由 `ShellScreen` 的局部函数 `buildSettingsCtx` 构建。修改密码成功经 `onSessionRefresh` 上抛新会话（`NavGraph` 刷新并持久化 token）。
- **圆角口径**（用户反馈调优）：大卡片 24dp（`shapeLg`）、弹层 28dp（`shapeXl`）、行图标方块 10dp/28dp（约 1/3 圆角，观感圆润）、输入/搜索域 `radiusChip` 12dp。修改密码成功经 `onSessionRefresh` 上抛新会话（`NavGraph` 刷新并持久化 token）。
- **布尔解析口径**：服务端 prefs/users 的布尔字段统一以字符串 `"true"/"false"` 回传；解析一律用 `content == "true"`（兼容 JSON 布尔原始值），**不要**用 `booleanOrNull ?: x == "y"`——elvis 先于 `==` 结合，`true == "true"` 恒为 false（已踩坑，见 `PrefsApiTest` 注释）。

---

## 4. 主题系统（已实现）

### 4.1 可替换维度

主题只替换「视觉与感知」，不替换「布局骨架」：

| 维度 | 主题字段 | 运行时视图 | 生效位置 |
| --- | --- | --- | --- |
| 系统配色 | `accent` + `colors`（27 个 palette key） | `ThemeRuntime.palette()` | `LocalPalette.current` |
| 桌面图标样式 | `icon.shape/radius/scale/label` | `ThemeRuntime.view.icon` | 图标形状、字形大小、标签显隐 |
| 字体风格 | `font.family/scale` | `ThemeRuntime.view.type` | `DesignTokens.fontXL…fontXS`、`moneyFont` |
| 系统动效 | `motion.scale/easing` | `ThemeRuntime.view.motion` | `Motion.*`、`LauncherMetrics.*Ms` |
| 背景特效 | `bgfx.effect/strength` | `ThemeRuntime.view.bgfx` | `Theme.kt` 背景层 |
| 排版预设 | `gridPreset` | `LauncherMetrics.applyPreset` | 网格列/行/格尺寸（见 §3.2） |

不参与主题替换（结构口径）：间距 `space0…5`、页 padding、卡片/chip 圆角、行高、控件尺寸、图标块几何。

### 4.2 分层

```
common（纯逻辑，无 Compose/Android 依赖，可单测）
  theme/ColorHex.kt  ThemeSpec.kt  ThemeCatalog.kt  ThemePackageParser.kt  ThemeStore.kt
  model/theme.kt（ThemeConfig，新增字段均带默认值）
app（运行时视图 + UI）
  ui/theme/ThemeRuntime.kt   唯一解析入口（snapshot state 持有不可变视图）
  ui/theme/DesignTokens.kt   facade：字号/动效为 getter，结构常量保持常量
  ui/theme/Theme.kt          LocalPalette / LocalMotionScale 注入，背景特效层
  ui/theme/ThemeState.kt     装配：load → apply → 写持久化 → 刷新 runtime
  ui/settings/ThemeStoreScreen.kt  主题商店
```

依赖方向单向 `UI → ThemeState → ThemeStore → common 纯函数`；`UI → ThemeRuntime`。持久化键：`theme`（生效配置）、`saved_themes`（自定义/导入主题）、`theme_versions`（已应用版本）。

### 4.3 实时生效机制

`ThemeRuntime.view` 是 `mutableStateOf` 持有的不可变视图，`DesignTokens.fontXL` / `Motion.pressIn` / `LauncherMetrics.iconShape` 等调用点为 **getter**，读取即订阅 → 主题应用后整 app 立即重组，**无需重启、调用点不用改**。禁止 `remember { DesignTokens.fontXL }`、`remember { tween(..., Motion.easing) }` 等冻结主题值的写法（已修违规点见 §6.1）。

### 4.4 主题商店（已实现）

`ThemeStoreScreen.kt`：分类 / 热门 / 检索 / 预览 / 一键应用 + **自定义主题**（配色 + 字体/图标/动效三维，保存后可一键应用）+ **主题包导入**（`.theme.json` 与含 `theme.json` 的压缩包，解析→入库→版本管理，可应用/删除）。入口在设置主页「个性化 → 外观主题」二级页内（`HyperActionRow` 显示当前主题 id）；应用后发布 `EventBus.ThemeApplied` 跨屏通知。

**主题包格式**（`ThemePackageParser.PACKAGE_ENTRY`）：文件名 `theme.json`，也接受内含 `theme.json` 的 `.zip`：

```json
{
  "id": "my-theme", "name": "我的主题", "author": "张三", "version": 2,
  "category": "自定义", "hot": false,
  "mode": "dark", "accent": "blue",
  "colors": { "cardBg": "#101113", "divider": "2E17181A" },
  "icon": { "shape": "squircle", "radius": 14, "scale": 1.0, "label": "below" },
  "font": { "family": "system", "scale": 1.0 },
  "motion": { "scale": 1.0, "easing": "standard" },
  "bgfx": { "effect": "none", "strength": 0 }
}
```

解析规则：字段缺失取默认值；`colors` 的 key 必须是 `PALETTE_KEYS` 之一，value 为 `#RRGGBB` / `#AARRGGBB`，非法条目在 `normalized()` 中丢弃；Web 端历史字段 `bgFx` / `bgFxStrength` 在规范字段缺失时映射进 `bgfx`。失败类型 `Empty` / `Malformed(detail)` / `MissingField(field)`，UI 只提示可读文本。`normalized()` 夹取区间：icon radius `0..26`、icon scale `0.6..1.4`、font scale `0.8..1.6`、motion scale `0..1.5`、bgfx strength `0..100`、version `>=1`；未知 shape/family/easing/label/effect 回落默认值。

### 4.5 组件适配规范（强制）

1. **颜色**：一律 `LocalPalette.current`（`p.cardBg / p.divider / p.textHi…`），禁止组件内硬编 `Color(0xFF…)`。语义色（实体域色、`CardCanvas` 卡片自身配色）集中定义，不参与全局覆盖。
2. **字号**：只用 `t.fontXL…fontXS`（含主题字族与缩放），禁止硬编 `fontSize`、`FontWeight`、`FontFamily`；数字/金额用 `moneyFont`。结构口径字号允许保留，但须带 `fontFamily = DesignTokens.fontFamily`。
3. **形状**：桌面图标走 `ThemeRuntime.view.icon.shape`（`LauncherMetrics.iconShape`），卡片/chip 圆角走 `DesignTokens.radius*`，禁止硬编 `RoundedCornerShape(12.dp)`。
4. **动效时长**：走 `Motion.*`（自定义基准用 `Motion.ms(220)`）并叠加 reduced-motion（`tween(motionMs(...))`），禁止硬编 `tween(180)`。
5. **缓动**：走 `Motion.easing`，需要专属曲线时只在主题未指定时兜底，不得硬编 `CubicBezierEasing`（已用 `popEasing()` / `snapBackEasing()` / `editEnterEasing()` / `editExitEasing()` 收敛，后两者分别取 `Motion.emphasized` / `Motion.decelerate` token）。
6. **结构度量**：间距/行高/控件尺寸/卡片圆角不按主题调整；`iconScale` 只作用于字形。
7. **主题预览**：商店行预览须用 `resolveTheme(specConfig)` + `ThemeRuntime.palette(...)` 渲染主题自身。
8. **不缓存主题值**：组件每次读取即订阅；`remember` 的 key 不含主题。
9. **标签占位**：隐藏桌面标签时保留行高（`text = if (showLabel) name else ""`）。

---

## 5. HyperOS 视觉口径（已落地）

唯一出口 `ui/theme/HyperStyle.kt`，token 出口 `ui/theme/DesignTokens.kt`，组件只引用 token。

### 5.1 圆角（连续曲率 squircle）

| token | 值 | 用途 |
| --- | --- | --- |
| `shapeXs` / `shapeSm` / `shapeMd` | 8 / 12 / 16dp | 段内填充 / 控件胶囊 / 中容器 |
| `shapeLg` / `shapeXl` | 20 / 24dp | 卡片 / 弹层 |

`cornerSmoothness = 0.77f`（纯圆弧为 0.5523）；`radiusPill` 保持半圆。`SmoothCornerShape` 实现 `createOutline` → `Outline.Generic(path)`（`PathOutline` 在 Compose 1.10.x 已不存在）。卡片圆角经 `DesignTokens.radiusCard → shapeLg` 落到 20dp。

### 5.2 阴影层级

`elevFlat/Card/List/Floating/Sheet = 0/1/2/4/6dp`；阴影色按层级取主题 `scrim`（alpha 0/0.12/0.18/0.24/0.30）。**已知限制**：当前 Compose（1.10.5）`Modifier.shadow(elevation, shape, clip)` 不接受颜色参数，运行时用框架默认投影色，`HyperStyle.shadow(level, scrim)` 作为口径与单测保留。

### 5.3 状态层（MD3，无 ripple）

`statePressed/Hover/Focus = 10%/8%/12%`；取色走主题 `pressOverlay`。可点组件统一 `clickable(interactionSource, indication = null)` + 状态层（`HyperStyle.layer`）。

### 5.4 动效曲线

MD3 emphasized-decelerating `cubic-bezier(0.05, 0.7, 0.1, 1)`（`Motion.emphasized` / `MotionView.EMPHASIZED` / 契约键 `MotionStyleSpec.EASING_EMPHASIZED`）。时长 120/160/200/240/280ms，reduced-motion（系统动画缩放为 0）时全部置 0。**已知限制**：`EASINGS` 新增 `emphasized` 属超集，服务端主题 prompt 的值集未同步（非法值回落 STANDARD）。

### 5.5 组件改造（已完成）

`GlassCard` / `GlassSheet` / `GlassConfirm` / `Chip` / `Button`(4 种) / `ListItemRow` / `SearchField` / `GlassField` / `SegmentedControl` / `StatTile` / `GridTile` / `MessageBubble` / `EmptyState` 均改为平滑圆角 + 层级阴影 + 状态层。有意保留：`ProgressBar`（50% 半圆）、图标圆角（走主题 view.icon）、行分割线 inset。组件调用签名未改，调用点无需改动。

### 5.6 操作提示：状态栏下方抽屉（已实现）

所有页面操作提示统一走 `ui/components/AppSnackbar.kt` 的 `AppSnackbarHost`，替换 Material3 底部黑条 Snackbar：

- **不挤压现有信息窗口**：Host 是挂在页面根 Box 的纯浮层（默认 `Modifier.fillMaxSize().statusBarsPadding().padding(top = 8dp)`），不给内容层加任何 padding / offset。桌面 Dock、卡片网格、标题栏与有效内容的布局尺寸在提示显示前后完全一致，只短暂覆盖状态栏下方一条 56~96dp 的窄带，收回后覆盖区完全释放、不留空白带。
- **抽屉动效**：`AnimatedVisibility` 从屏幕上方滑入（`slideInVertically` + `fadeIn`，240ms / `Motion.decelerate`），停留后向上滑出收回（`slideOutVertically` + `fadeOut`，200ms / `Motion.accelerate`）；进出共用 `AppSnackbarSpec.hiddenOffsetPx`，方向严格对称。reduced-motion 下时长归零。
- **触发 / 消失 / 交互不变**：仍以 `SnackbarHostState` 为唯一数据源，排队、Short 4s / Long 10s 计时、`dismiss()`、action 语义原样保留；`Indefinite` 不自动收回。到点 dismiss 即触发收回，手动 dismiss / action 同样收回。
- **视觉**：HyperOS 24dp 连续曲率圆角、纯白/纯深卡片、发丝描边、4dp 轻阴影、圆形语义状态图标（Info / Success / Warn / Error）、状态色过渡；宽屏卡片封顶 520dp 居中。
- **挂载点**：`ShellScreen` 最外层 Box 全局挂一份（覆盖网络恢复、同步失败等全局事件，二级页也可见）；`DevicesScreen` / `ThemeStoreScreen` / `CardEditorScreen` 各自在根 Box 挂一份，各持独立 `SnackbarHostState`，互不排队冲突。

### 5.7 IM：微信布局与会话密钥自愈（已实现）

聊天模块按微信布局重写，并修复「点开聊天闪退」。实现集中在 `ui/im/`：`ChatScreen.kt`（聊天页）、`ConversationsScreen.kt`（会话列表）、`ChatTime.kt`（时间格式化纯逻辑）、`WeChatStyle.kt`（配色 / 头像 / 气泡形状 / 文案）。

- **闪退根因**：服务端重启、会话密钥轮换或同一登录 token 被其它客户端重新握手覆盖时，服务端返回的是 **200 + 密文**（不是 `no_session_key`），客户端用旧密钥解封触发 `AEADBadTagException`；异常从 `ConversationsScreen` 的 `LaunchedEffect` 直接冒泡到主线程 → 进程崩溃。
- **加密层自愈**：`SealCipher.openEnvelope` 把 AES-GCM 认证失败包装为 `SessionKeyMismatch`；`withKeyRecovery` / `recoverOnce` 捕获后**强制重握手并重试一次整段「请求 + 解密」**（仅幂等读；发消息不重试以免重复发送）。其它异常（网络、解析、协程取消）原样透传。
- **数据宽松解包**：`ImApi.openList` 对 Go `nil slice → data:null` 与非数组响应统一按空列表处理，单条坏消息跳过而不拖垮整页。
- **UI 零崩溃兜底**：会话列表与聊天页的所有异步读取（列表、历史、标记已读、发起聊天的联系人）均 `runCatching`；失败显示可重试错误态，发送失败走 `SnackbarHostState` 提示，绝不冒泡异常。
- **微信「消息」列表**：顶栏（返回 + 标题 + 发起聊天「+」）→ 常驻搜索框（本地过滤会话）→ 72dp 会话行（圆角方头像按名称稳定取色、名称、单行摘要、右侧时间、未读红点、从头像右侧起的 inset 分割线）；「+」拉起联系人弹窗可直接发起聊天。
- **微信聊天页**：顶栏（返回 + 昵称居中 +「…」下拉含语音通话）→ `#EDEDED` 消息区（左右分列、40dp 头像、带小尖角的白 / 微信绿气泡、5 分钟间隔的时间分隔、撤回提示居中）→ 底部输入栏（语音 / 圆角输入框 / 表情 /「+」，输入非空时「+」变绿色「发送」）；表情面板可插入 emoji，「+」面板含相册（真实发图）、语音通话、拍摄 / 文件占位提示。`imePadding` + `navigationBarsPadding` 保证键盘弹出时输入栏顶到键盘上方。
- **主题适配**：`weChatPalette()` 按 `LocalPalette.bgBase` 亮度切深浅两套，浅色用微信经典 `#EDEDED` + `#95EC69`，深色等价降亮，不在系统深色下出现刺眼白块。

### 5.8 记一笔：对齐 Web 套壳 APP（已实现）

原生「记一笔」页（`ui/finance/AddTransactionScreen.kt`）按 Web `FinanceAddView.vue` 重构为固定三段布局：顶部头部、中部可滚动分类区、底部金额/键盘/操作区。

- **头部**：返回 + 双行标题（小字「记一笔」/ 大字「快速记一笔」）+ 右侧「识图」胶囊按钮；识图走 `FinanceApi.recognize`（图片转 data URL），候选项可点选填入金额/分类/备注/标签/日期。
- **分类区**：支出 / 收入二选一（转账不在本页，与 Web 一致）；分类按每行 4 个九宫格排列，40dp 圆形图标容器，选中态用主题 accent 描边/底色 + 右上 `check_circle`，有子分类显示 `expand_more/less` 并就地展开成子分类 chips（含「「父分类」本身」项），不跳到页面底部。图标名按服务端种子数据（`restaurant` / `local_grocery_store` / `directions_bus` / `shopping_bag` / `apartment` 等）映射到 Compose 圆润图标。
- **底部区**：40sp 大金额 + 币种符号 + 闪烁光标 + 右侧辅助信息（收支类型、外币折合、表达式）；4 列键盘 `7 8 9 ⌫ / 4 5 6 + / 1 2 3 − / AC 0 . =`，删除右上、AC 左下（红色描边）、等号右下（主色）；补充信息入口一行显示「账户 · 支付方式 · 日期」；底部「返回」+「保存这一笔」。
- **纯逻辑对齐**：`ui/finance/AmountKeypad.kt` 把 Web 的 `press()` / `evalExpr()` 抽成无副作用状态机（`AmountKeypadState` + `press`），屏幕按键与物理键盘共用，覆盖段内小数点、两位小数限制、末尾运算符不重复、结果态再按数字提示后重输、悬空运算符求值等边界。
- **补充信息 Sheet**：底部圆角浮层 + 遮罩，含账户下拉、日期、支付方式 chips（不记录 / 支付宝 / 微信 / 银行卡 / 信用卡 / 现金 / 其他）、备注与历史备注 chips（`FinanceApi.suggestNotes`）、币种下拉、非 CNY 时的汇率、逗号分隔标签、完成；点遮罩或关闭按钮收起。
- **保存语义**：分值转换按 `evalExpr × 100`，外币时 `amount` 为折合人民币分值、`orig_amount` 为原币分值、`fx_rate` 为汇率；`occurred_at` 用 `yyyy-MM-dd HH:mm`，与 Web payload 逐字段一致。

### 5.9 明细编辑删除 / 本机传感器 / 扫码相机（已实现）

- **明细流水编辑删除**：`ui/finance/TransactionsScreen.kt` 每行点开「这一笔」详情弹层，按权限显示「编辑这笔」（转账类隐藏）与「删除这笔」；编辑由 `Dest.EditTransaction(tx)` 进入 `AddTransactionScreen(editing = tx)`，字段全部预填、保存走 `PUT /finance/transactions/:id`；删除走 `GlassConfirm` 二次确认后 `DELETE`，失败可重试。
- **本机传感器注册**：`service/DeviceSensorReporter.kt` 按 `docs/传感器原生采集开发规范.md` 从 Android 原生采集电池 / 充电状态 / 网络类型与质量 / Wi-Fi SSID+BSSID / 屏幕状态 / 时区 / 应用版本 / 更新触发原因等，逐项 try-catch、原子防重入、IO 线程执行；`SensorApi.report` 走 `POST /instances/{id}/sensors/report`。`MainActivity` 维护前后台标记供屏幕状态使用；`ShellScreen` 按 `sensor_config` 的间隔周期上报，设置页共享 `onReportSensors` 回调做即时上报。原生 Ktor 直连后端 REST（HA 凭据只在后端，客户端不直连 HA、不依赖 WebView）。**设备身份隔离**：原生用 `sensorDeviceId = ANDROID_ID + "-native"`，与 web 套壳（同为 ANDROID_ID）彻底分开，避免服务端 devices / mobile_app webhook / sensor_config / 传感器登记复用套壳记录导致 HA 里看不到原生设备；HA 设备名取原生设备自身别名（首次回退本机别名），传感器实体中文名由服务端 `SENSOR_DEFS` 注册，客户端只上报 key + 值。
- **扫码相机**：`scan/BarcodeScannerActivity.kt` + `scan/ScannerOverlayView.kt`，CameraX 预览上叠加半透明遮罩、镂空方形取景框、暖黄四角描边与上下往返扫描线；顶部返回 +「扫一扫」，底部提示 + 相册选图识别 + 手电筒开关；ML Kit 识别与 `ScanBus` 回传契约不变。

---

## 6. 测试与验证

- `common`（`commonTest`）：主题系统（ARGB 解析、夹取、主题包解析、目录、版本判断、持久化往返、自定义主题导入）、`PrefsApiTest`（ai_config/barcode_config 序列化与 Web 端结构逐字段对齐、prefs 键名与服务端解析分支一致）、WS 连接代次与帧宽松解析。
- `app`（JUnit4）：`LauncherLayoutTest`（拖动落点跨行连续、块尺寸夹取、冲突让位、编辑过渡逐帧等价）、`LauncherEditReserveTest`（各预设 dock↔预览条间距恒 8dp）、`LauncherEditTransitionTest`（进出过渡首帧补偿/末帧归零、退出方向、时长配对）、`LauncherSelectionTest`（多选/整组）、`SettingsCatalogTest`、`HyperStyleTest`、`ThemeRuntimeTest`、`ConnectionStatusTest`、`WsConnectionPolicyTest`、`WsFrameParserTest`、`LifeFormatTest`、`AppSnackbarTest`（提示语义、屏宽自适应、抽屉高度窄带边界、停留时长、收回位移）、`ChatTimeTest`（RFC3339 解析、今天/昨天/跨年文案、5 分钟分隔、脏数据兜底）、`WeChatFormatTest`（摘要/气泡占位、错误文案不泄露加密细节）、`AmountKeypadTest`（段内小数点、两位小数截断、运算符不重复、结果态提示后重输、表达式求值与分值转换）；`common` 新增 `CryptoRecoveryTest`（密钥不一致恰好重试一次、其它异常原样透传、二次失败不吞异常）。
- 合计：`:app:testDebugUnitTest` **105 项** + `:common:testDebugUnitTest` **29 项** = **134 项**；`:common:test`（含 release 变体）再计 29 项，全量 **163 项**，0 failure / 0 error。运行：

```
.\gradlew :common:test :app:testDebugUnitTest :app:assembleDebug
```

- 真机验收：桌面拖拽/多选/整组移动全流程、主题切换不跳变、深浅色与自定义主题下无错位、reduced-motion 无动画残留；状态栏下方抽屉「滑出 → 4s 自动收回」、提示显示前后页面内容零位移、Dock 与底部内容完整、宽屏封顶与窄屏适配；**真机点开「消息」不再闪退**（crash buffer 为空）、会话列表与聊天页微信布局完整、表情插入后绿色「发送」按钮出现并成功发出消息、对方自动回复正常、键盘弹出时输入栏顶到键盘上方；「记一笔」页分类九宫格与语义图标正常、键盘输入金额显示正确、补充信息 Sheet 从底部弹出且历史备注加载、保存后回跳生活页且账单金额同步递增，全程无崩溃。

### 6.1 已修的主题违规点（规范样例）

`StatTile`（`FontFamily.Monospace`→`moneyFont`）、`DeviceDrawer`（硬编圆角→`radiusChip`、硬编曲线→`popEasing()`）、`LauncherMetrics`（动效→`Motion` getter）、`LauncherScreen`（`tween(220)`→`m.popMs`、取消 remember 缓存）、`GlassToggle`/`SegmentedControl`（硬编曲线→`Motion.easing`）、`LoginScreen`（硬编 tween→`motionMs(Motion.ms(...))`）、`LauncherIcon`/`LauncherPresets`（补 `fontFamily`）、`LauncherDock`（硬编曲线→`snapBackEasing()`）。

---

## 7. 未完成 / 待办清单

以下为代码**确实未实现**的项，保留规格供后续迭代（不是文档遗漏）：

| 项 | 说明 | 优先级 |
| --- | --- | --- |
| 自定义强调色（色环拾取） | 主题商店已有「自定义主题」配色（预设方案），但桌面化稿设想的独立色环/HSV 拾取入口尚未做 | 中 |
| 屏幕宽度自动列数 | 现由用户手动选 `4x6/4x7/5x9` 预设；按 `BoxWithConstraints.maxWidth` 自动选列（≥600dp 5 列 / ≥840dp 6 列）未做 | 中 |
| 拖拽到页边自动翻页 | 现通过「整组拖到页预览图松手」完成跨页放置；拖到屏幕边缘自动翻页未做 | 低 |
| 横屏桌面独立布局 | README 声明仪表盘横竖屏各一套；桌面侧横屏独立排布待验证/实现 | 中 |
| 残留死代码清理 | `GlassBottomBar.kt` 与 `Tab` 枚举已无引用，可删除 | 低 |
| 服务端主题 prompt 同步 | `EASINGS` 的 `emphasized` 为超集，服务端值集未同步 | 低 |

---

## 8. 相关文档

- [原生Android客户端设计文档](原生Android客户端设计文档.md) — 总纲：KMP 架构、WS 状态同步、API 对接、构建发版（UI/版本线部分以本文为准）
- [更新日志](更新日志.md) — 版本记录（含原生客户端独立版本线起点）
- [打包指南](打包指南.md) — APK 打包与发版流程
- [路由架构说明](路由架构说明.md) — Web / APK 页面分支与回归清单

> 原《原生APK桌面化UI设计文档》《HyperCeiler风格UI优化方案》《主题系统架构与组件适配规范》三份设计稿的有效内容已全部并入本文，旧文件已删除。
