# 原生 APK 桌面化 UI 设计文档

> 版本：v1.0（设计评审稿） · 日期：2026-12-09
> 目标：将原生 Android 客户端重构为「小米桌面（HyperOS Launcher）」式单屏交互，**完全移除底部导航栏**，所有功能以图标/小组件形式落到主仪表盘，编辑交互对齐小米桌面编辑模式。

---

## 0. 现状与差距（一句话结论）

现有 `app-android` 已经具备「小米式桌面」的**内核**：4 列网格、图标格、左右分页、长按进入编辑、抖动动画、拖拽重排、右上角删除徽标、小组件复用卡片渲染器、账号级布局持久化（`launcher_apk`）、8 色强调色主题。**尚缺的是「去底栏化」这一步架构切换**：底部 6 个 Tab（首页/空间/设备·场景/消息/生活/设置）目前仍是主导航，功能入口没有并入桌面图标体系。

本文档在前述已有内核之上，给出**完整的桌面化 UI 规格**，并逐项标注「已实现 / 需改 / 需新增」，使开发可直接按文档落地。

---

## 1. 设计目标与原则

1. **单屏桌面**：登录后直达桌面，无底部导航栏，无多级 Tab 骨架。
2. **一切皆图标/小组件**：地图、户型图、设备·场景、消息、生活、设置 6 个功能入口 + HA 实体图标 + 卡片小组件，统一为「桌面元素」，可自由排布。
3. **对齐小米编辑语义**：长按进入编辑、图标抖动、拖拽换位、右上角 × 删除、空白长按插入、添加面板分类、批量管理。
4. **主题一致**：浅/深/跟随系统 + 强调色自定义，全局即时生效并持久化。
5. **零卡顿**：拖拽走 `pointerInput` 低层手势、动画单实例、抽屉模糊按需挂载、本地缓存首帧渲染。
6. **不改 `app/`、`server/`、`apk/`**：改动仅限 `app-android/`。

---

## 2. 信息架构：去底栏后的导航模型

### 2.1 主导航：桌面（唯一）

移除 `GlassBottomBar` 与 `Tab` 枚举作为主导航的地位。登录后唯一主界面为 **桌面（LauncherScreen）**。

### 2.2 二级导航：详情页栈（Detail Stack）

原 6 个 Tab 页全部改为「详情页」，通过桌面功能图标 `push` 进栈，覆盖在桌面上方，系统返回键/顶栏返回逐级退栈回桌面。现有 `Detail` 密封接口已具备该机制（`ShellScreen` 的 `stack` + `push/pop` + `BackHandler`），只需：

- 新增功能入口对应的 Detail 承载（部分 Tab 页已有对应 Detail，部分需新增）。
- 删除 `tab` 状态、`when(tab)` 分派、`Scaffold(bottomBar)`。

### 2.3 三级交互：抽屉 / 面板（浮层）

- **设备抽屉**：点实体图标弹出（已实现，`DeviceDrawer`）。
- **添加面板**：编辑态下的添加入口（已实现，半屏弹层）。
- **卡片编辑器**：点小组件进入（已实现，`CardEditorScreen`，`Detail.CardEditor`）。

### 2.4 功能入口 → 页面映射表

| 功能图标 | appId | 目标页面 | 当前承载方式 | 去底栏后 |
| --- | --- | --- | --- | --- |
| 地图 | `map` | `MapScreen` | `Tab.Space` | `push(Detail.Map)`（新增 Detail） |
| 户型图 | `floorplan` | `WebEditorHost(/apk/floorplan)` | `Detail.Floorplan`（经「生活」页入口） | 桌面图标直达 |
| 设备·场景 | `devices` | `DevicesScreen` | `Tab.Devices` | `push(Detail.Devices)`（新增 Detail） |
| 消息 | `messages` | `ConversationsScreen` | `Tab.Messages` | `push(Detail.Conversations)`（新增 Detail） |
| 生活 | `life` | `LifeHomeScreen` | `Tab.Life` | `push(Detail.Life)`（新增 Detail） |
| 设置 | `settings` | `SettingsScreen` | `Tab.Settings` | `push(Detail.Settings)`（新增 Detail） |

> 说明：`MapScreen`、`DevicesScreen`、`ConversationsScreen`、`LifeHomeScreen`、`SettingsScreen` 现有签名里的 `onBack` 参数当前多为空实现（因为作为 Tab 页无返回），改为 Detail 承载后需接 `::pop`；`LifeHomeScreen` 内部的 `onMapClick`/`onSettingsClick`/`onHomeCanvasClick` 等跨 Tab 跳转改为 `push` 对应 Detail 或 `pop` 回桌面。

---

## 3. 数据模型

### 3.1 LauncherItem 扩展（核心改动）

现有模型（[launcher.kt](file:///d:/trae-server/stickykee/app-android/common/src/commonMain/kotlin/cn/stickykee/nativeapp/common/model/launcher.kt)）：

```kotlin
data class LauncherItem(
    val kind: String = "icon",   // icon / widget
    val entityId: String = "",
    val cardId: String = "",
    val w: Int = 1,
    val h: Int = 1,
    val slot: Int = -1,          // row * 64 + col，-1 自动排布
)
```

**扩展方案**：新增 `kind = "app"` 与 `appId` 字段，兼容旧数据（无 `appId` 时为空，反序列化安全）。

```kotlin
data class LauncherItem(
    val kind: String = "icon",   // icon / widget / app
    val entityId: String = "",
    val cardId: String = "",
    val appId: String = "",      // 新增：map|floorplan|devices|messages|life|settings
    val w: Int = 1,
    val h: Int = 1,
    val slot: Int = -1,
)
```

**唯一键扩展**（`itemKey`）：

```kotlin
fun itemKey(item: LauncherItem): String = when (item.kind) {
    "widget" -> "widget:${item.cardId.ifBlank { item.entityId }}"
    "app"    -> "app:${item.appId}"           // 新增
    else     -> "icon:${item.entityId.ifBlank { item.cardId }}"
}
```

### 3.2 内置功能注册表（新增）

```kotlin
data class AppEntry(val appId: String, val label: String, val glyph: ImageVector)

val APP_ENTRIES = listOf(
    AppEntry("map", "地图", Icons.Outlined.Map),
    AppEntry("floorplan", "户型图", Icons.Outlined.Layers /* 或自绘 */),
    AppEntry("devices", "设备·场景", Icons.Outlined.Devices),
    AppEntry("messages", "消息", Icons.AutoMirrored.Outlined.Chat),
    AppEntry("life", "生活", Icons.Outlined.Cottage),
    AppEntry("settings", "设置", Icons.Outlined.Settings),
)
```

### 3.3 首次进入默认排布（改动）

`defaultItems()` 现有只填充实体图标。去底栏后，**默认首页**应先铺 6 个功能图标 + 最多 18 个实体图标（总数 ≤ 24，占满一屏）。

```kotlin
fun defaultItems(entities: Map<String, DisplayEntity>, limit: Int = 24): List<LauncherItem> {
    val apps = APP_ENTRIES.map { LauncherItem(kind = "app", appId = it.appId) }
    val icons = entities.values
        .filter { LAUNCHER_DOMAINS.contains(it.domain) }
        .sortedWith(compareBy({ it.area.orEmpty().lowercase() }, { displayName(it).lowercase() }))
        .take(limit - apps.size)
        .map { LauncherItem(kind = "icon", entityId = it.entityId) }
    return apps + icons
}
```

> 仅对**新账号/空布局**生效；已保存布局不受影响。已有账号若想补功能图标，在添加面板选择「功能」即可。

### 3.4 布局持久化（已实现，无需改）

- 桌面布局键：`launcher_apk`（账号级共享，`LauncherApi` / `LauncherLayoutStore`）。
- 小组件布局键：`dashboard_apk`（`CardApi` / `CardLayoutStore`）。
- 本地缓存：DataStore（`stickykee_native`）首帧兜底 + 服务端权威。
- 写入校验：`ensureLoaded()` 已防止「加载失败用空布局覆盖后端」（见 `LauncherLayoutStore` / `CardLayoutStore`）。

---

## 4. 页面结构

### 4.1 桌面页（LauncherScreen，已实现大部分）

```
┌──────────────────────────────┐
│ 状态栏（透明，直接衔接）        │
│ ┌──────────────────────────┐ │
│ │ 时钟信息 header           │ │  LauncherHomeHeader：时钟 + 页名 + 项目数
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │  4 列图标/小组件网格       │ │  HorizontalPager（左右分页）
│ │  [图标][图标][图标][图标]   │ │
│ │  [图标][小组件 2×2][图标]  │ │
│ │  ...                      │ │
│ └──────────────────────────┘ │
│       · · ·（页指示点）        │
│ ┌──────────────────────────┐ │
│ │ 编辑态操作条：完成 + ＋      │ │  仅编辑态显示
│ └──────────────────────────┘ │
└──────────────────────────────┘
```

- 网格规格（[LauncherMetrics](file:///d:/trae-server/stickykee/app-android/app/src/main/kotlin/cn/stickykee/nativeapp/ui/launcher/LauncherMetrics.kt)，已实现）：4 列、图标格 52dp、圆角 14dp、横向 12dp/纵向 10dp 间距、单元高度 112dp。
- 分页：`HorizontalPager` + 页指示点；满页新增自动翻页（`pageFull` 判定已实现）。

### 4.2 详情页栈（去底栏后的承载，需改）

`ShellScreen` 改造：

```kotlin
// 删除：var tab by remember { mutableStateOf(Tab.Home) }
// 删除：Scaffold(bottomBar = { GlassBottomBar(...) })
// 删除：when(tab) { ... } 分派

// 改为：stack 顶层为空时渲染 LauncherScreen（唯一主界面）
when (val detail = stack.lastOrNull()) {
    null -> LauncherScreen(
        ...,
        onOpenApp = { appId -> push(detailFor(appId)) },   // 新增：功能图标点击
        onEditCard = { pageId, cardId -> push(Detail.CardEditor(pageId, cardId)) },
    )
    else -> when (detail) { /* 全部 Detail 分派，含新增的 Map/Devices/Conversations/Life/Settings */ }
}
```

新增 Detail 项（[Dest.kt](file:///d:/trae-server/stickykee/app-android/app/src/main/kotlin/cn/stickykee/nativeapp/ui/nav/Dest.kt)）：

```kotlin
sealed interface Detail {
    // …现有项…
    data object Map : Detail
    data object Devices : Detail
    data object Conversations : Detail
    data object Life : Detail
    data object Settings : Detail
}
```

### 4.3 设备抽屉（已实现）

点实体图标弹出底部抽屉：设备名、实时状态、可用服务动作（开关/温度/锁等）、电量/信号/区域/更新时间。抽屉打开时桌面背景磨玻璃（blur 按需挂载）。

### 4.4 添加面板（已实现，需扩展一类 Tab）

半屏弹层，三个分类 Tab：

| Tab | 内容 | 状态 |
| --- | --- | --- |
| 设备 | 按域筛选 HA 实体，点选加入桌面 | 已实现 |
| 小组件 | 卡片库，点选加入桌面（复用 CardView 渲染） | 已实现 |
| 功能 | `APP_ENTRIES` 六个内置入口 | **需新增** |

### 4.5 卡片编辑器（已实现）

点小组件进入 `CardEditorScreen`（`Detail.CardEditor`），所见即所编辑，与主页同源渲染（`CardRuntime` / `CardCanvas`）。

---

## 5. 交互流程规范

### 5.1 点按（非编辑态）

| 元素 | 行为 |
| --- | --- |
| 实体图标 | 弹设备抽屉 |
| 功能图标 | `push` 对应详情页 |
| 小组件 | `push` 卡片编辑器 |
| 空白区域 | 无动作（或短按无响应，长按才进编辑） |

### 5.2 进入编辑模式

| 触发 | 行为 |
| --- | --- |
| 长按任意图标/小组件 | 进入编辑：全桌面图标持续抖动（±2.2°，900ms），每个元素右上角出现 × 徽标 |
| 长按空白格 | 进入编辑并直接打开「添加」面板，记录插入位置（`pendingSlot`） |
| 返回键 / 完成按钮 | 退出编辑 |

### 5.3 拖拽重排（已实现）

- 编辑态长按并拖动图标 → 元素跟随手指（`translationX/Y`），实时计算落点格子。
- 两元素换位：`moveItem` 交换 `slot`；其余保持排布（`placeCells` 行优先 first-fit）。
- 目标格子高亮/占位提示；拖到页边缘自动翻页（待评估，见 §11）。
- 松手即落位，`LauncherLayoutStore` 先更新内存（帧内可见）再写服务端。

### 5.4 删除（已实现）

- 编辑态点元素右上角红色圆形 × 徽标 → 删除。
- 命中判定严格按**圆形**（按下与释放均在圆内才触发），避免方形节点四角误触（[LauncherIcon.kt](file:///d:/trae-server/stickykee/app-android/app/src/main/kotlin/cn/stickykee/nativeapp/ui/launcher/LauncherIcon.kt) 已实现圆判定）。
- 删除即时从内存移除 + 写服务端。

### 5.5 批量管理（需新增）

对齐小米「多选」语义：

1. 编辑态长按进入「批量选择」：点选多个元素，选中项出现勾选角标。槽位只有在本体被抬到根层（拖拽悬浮层、收拢后的整组）时才退化成落点轮廓；仅选中而未收拢时本体仍画在原槽位（描边 + 右上角圆形标记），判定入口是 `GroupState.hiddenFor`。
2. 底部出现批量操作条：`删除(选中N项)` / `移至新页` / `取消`。
3. 批量删除调用 `removeItem` 的批量版本（一次性移除多个 key，减少写服务端次数）。
4. 小组件/功能图标/实体图标均支持批量。

> 现有实现是「单元素 × 删除」；批量是增强项，可放第二阶段，但交互协议应预留（`LauncherLayoutStore` 增加 `removeItems(pageId, keys: Set<String>)`）。

### 5.6 添加（已实现 + 扩展）

- 设备图标：选择后按 `slot` 插入；`normalizeLauncherItem` 夹紧占格。
- 小组件：默认 2×2，可再在编辑器内改尺寸。
- 功能图标：1×1，固定占格，不可改尺寸。
- 重复添加去重：`itemKey` 唯一，重复点选忽略。

---

## 6. 组件定义

| 组件 | 文件 | 职责 | 状态 |
| --- | --- | --- | --- |
| `LauncherScreen` | ui/launcher/LauncherScreen.kt | 桌面容器：分页、编辑态、添加面板、抽屉编排 | 已实现（需加功能图标点击） |
| `LauncherIcon` | ui/launcher/LauncherIcon.kt | 单图标格：图标底、标签、状态副行、编辑态 × 徽标、拖拽 | 已实现 |
| `LauncherHomeHeader` | ui/launcher/LauncherScreen.kt | 时钟 + 页名 + 项目数 | 已实现 |
| `DeviceDrawer` | ui/launcher/DeviceDrawer.kt | 设备抽屉 | 已实现 |
| `LauncherLayoutStore` | ui/launcher/LauncherLayoutStore.kt | 桌面布局单一数据源 | 已实现 |
| `LauncherMetrics` | ui/launcher/LauncherMetrics.kt | 桌面规格常量 | 已实现 |
| `LauncherData` | ui/launcher/LauncherData.kt | 域映射、排布算法、默认排布 | 已实现（需扩展 app） |
| `AppEntry` / `APP_ENTRIES` | 新增 | 功能入口注册表 | **需新增** |
| 添加面板 | ui/launcher/LauncherScreen.kt 内 | 三类 Tab 添加 | 已实现（需加「功能」Tab） |
| `CardView` / `CardCanvas` / `CardRuntime` | ui/card/*.kt | 小组件渲染（与卡片编辑器同源） | 已实现 |
| `GlassBottomBar` | ui/nav/GlassBottomBar.kt | 底部导航 | **待移除** |
| `ShellScreen` | ui/nav/ShellScreen.kt | 主外壳装配 + 详情栈 | 需改（去底栏） |
| `Dest` | ui/nav/Dest.kt | 路由/详情定义 | 需改（新增 Detail） |
| 主题：`ThemeState`/`ThemeAccents`/`paletteFor` | ui/theme/*.kt | 主题切换 + 强调色 | 已实现（需扩展自定义色） |

---

## 7. 功能清单

### 7.1 桌面元素

- [x] HA 实体图标（10 个桌面域，见 `LAUNCHER_DOMAINS`）
- [x] 卡片小组件（复用卡片渲染器，点进编辑器）
- [ ] 功能入口图标（6 项，去底栏后新增）

### 7.2 编辑能力

- [x] 长按进入编辑（抖动 + × 徽标）
- [x] 拖拽自由换位
- [x] 单元素删除（圆形热区）
- [x] 空白长按插入（记录 slot）
- [x] 添加面板（设备 / 小组件）
- [ ] 添加面板「功能」Tab
- [ ] 批量多选删除 / 移动

### 7.3 分页与布局

- [x] 左右滑动分页 + 页指示点
- [x] 满页自动翻页新增
- [x] 布局账号级持久化 + WS 热刷新 + 本地缓存
- [ ] 拖拽跨页（拖到页边翻页）

### 7.4 主题（§8）

- [x] 浅色 / 深色 / 跟随系统
- [x] 8 预设强调色
- [ ] 自定义强调色（色环拾取）
- [ ] 图标形状（圆角方形 / 圆形 / 水滴）——可选扩展

### 7.5 适配（§9）

- [x] 状态栏透明衔接
- [x] 手势条安全区（edge-to-edge）
- [ ] 横屏独立布局（README 已声明横竖屏各一套，桌面侧需验证）
- [ ] 大屏列数自适应（≥7 寸屏 5 列）

---

## 8. 主题系统

### 8.1 主题维度

| 维度 | 取值 | 存储 | 现状 |
| --- | --- | --- | --- |
| 模式 | `light` / `dark` / `system` | `ThemeConfig.mode` | 已实现 |
| 强调色 | 8 预设 key（amber/gold/jade/blue/violet/green/orange/red） | `ThemeConfig.accent` | 已实现 |
| 自定义色 | 任意 ARGB（可选） | `ThemeConfig.customAccent: Long?`（新增） | 需新增 |
| 图标形状 | 圆角方形（默认）/圆形/水滴（可选） | `ThemeConfig.iconShape`（新增） | 需新增 |

### 8.2 现有主题链路（已实现）

`ThemeConfig`（common/model）→ `ThemeState`（本地 DataStore 持久化，`theme` 键）→ `paletteFor(base, accentKey, dark)`（`ThemeAccents`）→ `LocalPalette`（CompositionLocal）→ 全 app 即时刷新。

### 8.3 对齐小米的主题行为

1. **全局即时切换**：设置页或桌面编辑里切换主题，所有页面同步刷新，无需重启。
2. **跟随系统**：`system` 模式监听系统深浅色变化（`isSystemInDarkTheme()`，已实现）。
3. **强调色联动**：卡片 `tone=primary`、激活态高亮、选中底、抽屉强调色统一走 `palette.accent`。
4. **持久化**：本地 DataStore（设备级 UI 偏好），与 Web 端 `user_prefs.theme` 语义对齐（原生端本地优先）。

### 8.4 自定义色拾取（新增）

- 设置页「外观」新增「自定义强调色」入口，色环/HSV 拾取。
- 落库 `ThemeConfig.customAccent`；`paletteFor` 优先取 `customAccent`，为空则回退预设。
- 保证前景文字对比度（`inkLight`/`inkDark` 按亮度自动算黑/白前景）。

---

## 9. 适配要求

### 9.1 屏幕尺寸

| 场景 | 列数 | 说明 |
| --- | --- | --- |
| 手机（< 600dp 宽） | 4 | 默认，`LauncherMetrics.columns = 4` |
| 折叠/小平板（≥ 600dp） | 5 | 需新增：按 `BoxWithConstraints.maxWidth` 动态列数 |
| 平板（≥ 840dp） | 6 | 同上 |

> 列数动态化需让 `placeCells` / `normalizeLauncherItem` / 网格渲染全部以「当前列数」为参数（当前为常量 4，需参数化）。

### 9.2 横竖屏

- README 已声明「横竖屏各存一套仪表盘」。桌面侧横屏应：网格列数可增至 6、纵向滚动或分页、编辑态操作条位置自适应。
- 旋转时 `LauncherLayoutStore` 不丢内存态（`remember` + 布局持久化）。

### 9.3 安全区

- 状态栏：透明，内容直接衔接（已实现，去除 `statusBarsPadding` 叠加）。
- 手势条：edge-to-edge + `navigationBarsPadding`（编辑态操作条/添加面板底部）。
- 刘海/挖孔：header 与网格不侵入顶部 cutout（用 `WindowInsets.displayCutout` 预留）。

### 9.4 小组件占格

- 1×1 / 2×1 / 2×2 / 4×2 等，`w ∈ [1, 列数]`、`h ∈ [1, 4]`（`normalizeLauncherItem` 夹紧已实现）。
- 小组件实际像素尺寸 = 占格数 × 单元尺寸，与主页卡片系统一致（单元高度 112dp）。

---

## 10. 性能与流畅性要求

| 目标 | 手段 | 现状 |
| --- | --- | --- |
| 拖拽响应及时 | 低层 `pointerInput`（`detectDragGesturesAfterLongPress`），拖拽位移走 `graphicsLayer`（非布局） | 已实现 |
| 编辑切换无卡顿 | 抖动动画单实例 `infiniteTransition`，退出即停 | 已实现 |
| 抽屉/模糊按需 | 抽屉关闭时**不挂** `blur`，避免常态每帧开销 | 已实现 |
| 首帧不空闪 | DataStore 本地缓存先渲染，后台同步服务端 | 已实现 |
| 拖拽不反复写库 | 拖拽过程只更新内存 `slot`，松手才 `saveLayout` | 已实现 |
| 写库防覆盖 | `ensureLoaded()` 失败阻止空布局写回 | 已实现（本轮刚补） |
| 热刷新不打断 | WS `prefs` 广播 + `recentSelfSave()` 窗口跳过自触发回显 | 已实现 |

> 验收口径：拖拽帧率稳定（无 `onGloballyPositioned` 拖拽期高频触发导致的重组）；编辑进出 < 1 帧感知；100 图标量级排布算法 O(n) 内完成。

---

## 11. 实施阶段与文件映射

| 阶段 | 内容 | 涉及文件（改动） | 优先级 |
| --- | --- | --- | --- |
| P0 去底栏 | 移除 `GlassBottomBar` / `Tab` 主导航；功能入口并入桌面；新增 Detail | `ShellScreen.kt`、`Dest.kt`、`LauncherScreen.kt`、各 Tab 页 `onBack` 接线 | 高 |
| P0 功能图标 | `LauncherItem.appId`、`APP_ENTRIES`、`itemKey`、`defaultItems`、添加面板「功能」Tab、`LauncherIcon` 渲染 app 图标 | `launcher.kt`、`LauncherData.kt`、`LauncherScreen.kt`、`LauncherIcon.kt` | 高 |
| P1 批量管理 | 多选 + 批量删除/移动；`removeItems` | `LauncherScreen.kt`、`LauncherLayoutStore.kt` | 中 |
| P1 自定义色 | `customAccent`、色环拾取 UI | `theme.kt`、`ThemeAccents.kt`、`SettingsScreen.kt` | 中 |
| P2 列数自适应 | 动态列数参数化（`placeCells`/`normalizeLauncherItem`/网格） | `LauncherMetrics.kt`、`LauncherData.kt`、`LauncherScreen.kt` | 中 |
| P2 拖拽跨页 | 拖到页边自动翻页 | `LauncherScreen.kt` | 低 |
| P3 图标形状 | 圆形/水滴/圆角方形 | `theme.kt`、`LauncherIcon.kt` | 低 |

**回滚安全**：`LauncherItem` 新增字段均为默认值，旧 JSON 反序列化兼容；`appId` 为空时按实体图标处理。去底栏后旧用户桌面若无功能图标，通过「功能」Tab 手动添加，或首次进入对空布局自动铺默认功能图标。

---

## 12. 验收清单

- [ ] 登录直达桌面，无底部导航栏；返回键行为符合「详情页退栈回桌面」。
- [ ] 6 个功能图标均可点入对应页面并正确返回桌面。
- [ ] 长按图标进入编辑，全部图标抖动、右上角出现 ×；长按空白直接弹添加面板。
- [ ] 拖拽换位即时、落点正确；松手后重启 App 布局保持（账号级持久化）。
- [ ] 点 × 圆内删除、圆外不误触；添加设备/小组件/功能图标均生效并持久化。
- [ ] 批量多选删除正确（若 P1 已实现）。
- [ ] 浅/深/跟随系统切换全局即时；强调色切换联动卡片与激活态；自定义色生效。
- [ ] 手机竖屏 4 列、横屏/大屏列数自适应；状态栏/手势条/挖孔不遮挡内容。
- [ ] 拖拽、编辑进出、抽屉开合无明显卡顿或重组闪烁。

---

## 13. 与既有文档的关系

本文档是 [原生Android客户端设计文档.md](原生Android客户端设计文档.md)（v1.0「另起炉灶」总纲）在 **UI 层**的深化与演进：总纲中的「首页仪表盘 WebView 承载」方案已被原生 `LauncherScreen` 取代（卡片小组件复用原生渲染器 + 代码卡仍走 WebView）；总纲其余（KMP 架构、WS 状态同步、IM/通话、财务/库存/地图等模块、构建发版）继续有效。

---

## 14. 待决断清单

1. 功能图标默认是否强制铺满首页（新账号自动出现 6 功能 + 18 实体），还是仅空布局自动铺、老账号手动加？—— 建议：空布局自动铺，老账号手动加。
2. 批量管理、自定义色、列数自适应、拖拽跨页是否全部纳入本次迭代，还是分 P0/P1/P2 交付？—— 建议按 §11 优先级分期。
3. 图标形状（圆形/水滴）是否需要？—— 建议先不做，留接口。
