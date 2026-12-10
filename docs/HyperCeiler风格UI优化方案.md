# HyperCeiler 风格 UI 优化方案

范围：原生 Android 客户端（Jetpack Compose）的视觉与交互口径。目标是在 Material Design 3 的骨架上，对齐 HyperCeiler / HyperOS 的设计语言（连续曲率圆角、层级阴影、MD3 状态层、emphasized 曲线），并且不改变任何既有功能与调用签名。

落地位置：`app-android/app/src/main/kotlin/cn/stickykee/nativeapp/ui/theme/HyperStyle.kt`（设计口径的唯一出口）+ `ui/theme/DesignTokens.kt`（token 出口）+ `ui/components/*`（组件只引用 token，不硬编码 dp / 颜色 / 曲线）。

---

## 1. 提取到的设计口径

### 1.1 圆角（连续曲率，不是普通圆弧角）

HyperOS 的圆角按元素尺寸的 1/4 取值，卡片类容器为 20dp（小部件预览为 38px / 50px 圆角），并强调"磁贴圆角平滑度"——即连续曲率（squircle）。落到项目里就是 MD3 shape scale + 平滑圆角：

| token | 值 | 用途 |
| --- | --- | --- |
| `HyperStyle.shapeXs` | 8dp | 段内填充、进度条 |
| `HyperStyle.shapeSm` | 12dp | 控件 / 胶囊 / 图标底块 |
| `HyperStyle.shapeMd` | 16dp | 中等容器 |
| `HyperStyle.shapeLg` | 20dp | 卡片（HyperOS 卡片圆角） |
| `HyperStyle.shapeXl` | 24dp | 弹层 |

曲率控制点比例 `cornerSmoothness = 0.77`，纯圆弧近似为 `0.5523`；同一切点下平滑圆角比圆弧更鼓（单测 `HyperStyleTest.smoothCornerIsFullerThanCircularArcAndClampsRadius` 保证这一点）。胶囊（`radiusPill`）保持半圆——连续曲率只作用于非胶囊圆角。

### 1.2 阴影层级（MD3 elevation levels）

HyperOS 是平面背景 + 平面卡片，阴影只作为"层级"而不是投影堆叠：

| token | 值 | 用途 |
| --- | --- | --- |
| `elevFlat` | 0dp | 无阴影（强调色面） |
| `elevCard` | 1dp | 卡片 / 输入域 |
| `elevList` | 2dp | 列表容器 |
| `elevFloating` | 4dp | 悬浮元素 |
| `elevSheet` | 6dp | 弹层 |

阴影色按层级取主题 `scrim`（alpha 0 / 0.12 / 0.18 / 0.24 / 0.30），因此主题覆盖 `scrim` 后阴影色跟随主题。

### 1.3 状态层（MD3 state layer，无 ripple）

| token | 值 |
| --- | --- |
| `statePressed` | 10% |
| `stateHover` | 8% |
| `stateFocus` | 12% |

取色走主题 `pressOverlay`：该色本身带透明度时按自身透明度 × 强度倍率，纯色时按 MD3 的绝对 alpha。所有可点组件的 `clickable` 都改为 `indication = null` + 状态层，不再有 ripple。

### 1.4 动效曲线

新增 MD3 emphasized-decelerating：`cubic-bezier(0.05, 0.7, 0.1, 1)`（`MotionView.EMPHASIZED`、`Motion.emphasized`、契约键 `MotionStyleSpec.EASING_EMPHASIZED`）。状态层淡入淡出与转场用它；主题显式指定曲线时仍走 `Motion.easing`（主题可替换性不被破坏）。时长沿用 HyperOS 口径（120 / 160 / 200 / 240 / 240 / 280 / 240 ms），reduced-motion（系统动画缩放为 0）时全部置 0。

### 1.5 间距与字体

间距仍为 4 网格（页 16、卡片间 12、卡内 16），字体走主题字族（HyperOS 默认 MiSans），字重只用 400 / 500 / 700。这一层是结构性度量，不参与主题替换，因此本次只对齐口径、不改数值。

---

## 2. 组件改造清单

| 组件 | 改动 | 文件 |
| --- | --- | --- |
| 设计口径 | 新增 `HyperStyle`：shape 档位、elevation 层级、状态层 alpha、平滑圆角几何、状态层构建函数 | `ui/theme/HyperStyle.kt`（新增） |
| Token 出口 | `radiusCard → shapeLg(20)`、`radiusSheet → shapeXl(24)`、`cardElevation → elevCard(1)`、新增 `listElevation` / `sheetElevation` / `statePressed` / `stateHover` / `stateFocus`、`shape(radius, d)` 统一出口；`Motion.emphasized` | `ui/theme/DesignTokens.kt` |
| 主题运行时 | `MotionView.emphasized` 常量与 `easingOf("emphasized")`；根层注入 density（平滑圆角只能按 px 建路径） | `ui/theme/ThemeRuntime.kt`、`ui/theme/Theme.kt` |
| 契约 | `MotionStyleSpec.EASING_EMPHASIZED` 追加到 `EASINGS`（值为超集，服务端 prompt 未同步） | `common/.../common/theme/ThemeSpec.kt` |
| GlassCard | 平滑圆角 20dp + `cardElevation` 层级阴影 + 按压/悬停状态层（emphasized 曲线），无 ripple | `ui/components/GlassCard.kt` |
| GlassSheet / GlassConfirm | 弹层圆角 24dp、`sheetElevation`(6dp) | `ui/components/GlassSheet.kt`、`GlassConfirm.kt` |
| Chip | 状态层（保持半圆）、`indication = null` | `ui/components/Chip.kt` |
| Button（Primary / Secondary / Pill / IconButtonSlot） | 底色切换 → 状态层；emphasized 曲线；IconButtonSlot 走平滑圆角 | `ui/components/Button.kt` |
| ListItemRow | 行按压底色 → MD3 状态层（行仍无圆角，保持 HyperOS 整行口径） | `ui/components/ListItemRow.kt` |
| SearchField / GlassField | 平滑圆角 + 聚焦状态层（12%） | `ui/components/SearchField.kt`、`GlassField.kt` |
| SegmentedControl | 底槽平滑圆角；段内按压状态层 | `ui/components/SegmentedControl.kt` |
| StatTile | 卡片圆角 + 状态层（无 ripple） | `ui/components/StatTile.kt` |
| GridTile | 图标底块平滑圆角 | `ui/components/GridTile.kt` |
| MessageBubble | 气泡平滑圆角 | `ui/components/MessageBubble.kt` |
| EmptyState | 占位图形平滑圆角；描边由矩形 `drawBehind` 改为跟随形状的 `border` | `ui/components/EmptyState.kt` |

未改动（有意保留）：`ProgressBar`（50% 半圆进度）、图标圆角（属主题维度，走 `ThemeRuntime.view.icon`）、行分割线 inset 规则。

---

## 3. 样式调整代码（核心片段）

### 3.1 HyperStyle（口径的唯一出口）

```kotlin
object HyperStyle {
    val shapeXs = 8.dp; val shapeSm = 12.dp; val shapeMd = 16.dp
    val shapeLg = 20.dp; val shapeXl = 24.dp
    val cornerSmoothness = 0.77f

    val elevFlat = 0.dp; val elevCard = 1.dp; val elevList = 2.dp
    val elevFloating = 4.dp; val elevSheet = 6.dp

    val statePressed = 0.10f; val stateHover = 0.08f; val stateFocus = 0.12f

    fun shadow(level: Dp, scrim: Color): Color {
        val alpha = when (level) { elevFlat -> 0f; elevCard -> 0.12f; elevList -> 0.18f
            elevFloating -> 0.24f; else -> 0.30f }
        return scrim.copy(alpha = alpha)
    }

    fun shape(radius: Dp, d: Density): Shape = SmoothCornerShape(radius * d.density, cornerSmoothness)
    fun shape(radius: Dp): Shape = shape(radius, density)

    fun intensity(pressed: Boolean, hovered: Boolean, focused: Boolean): Float = when {
        pressed -> 1f; focused -> stateFocus / statePressed; hovered -> stateHover / statePressed
        else -> 0f
    }

    fun stateLayerColor(pressOverlay: Color, intensity: Float): Color {
        val base = if (pressOverlay.alpha < 1f) pressOverlay.alpha else statePressed
        return pressOverlay.copy(alpha = (base * intensity).coerceIn(0f, 1f))
    }

    fun layer(p: Palette, intensity: Float, shape: Shape, enabled: Boolean = true): Modifier =
        if (!enabled || intensity <= 0f) Modifier
        else Modifier.background(stateLayerColor(p.pressOverlay, intensity), shape)
}
```

连续曲率的实现要点：`Shape` 的可覆写成员是 `createOutline(size, layoutDirection, density): Outline`（`createPath` 不是抽象成员），Dp 只能在 `Density` 内换算成 px，所以根层把 density 交给 `HyperStyle`——与 `LauncherMetrics.applyPreset` 同一口径。

```kotlin
class SmoothCornerShape(private val radiusPx: Float, private val smoothness: Float = HyperStyle.cornerSmoothness) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(createPath(size))          // PathOutline 在 Compose 1.10.x 已不存在
    fun createPath(size: Size): Path { /* cubicTo，控制点比例 k = smoothness */ }
    companion object { const val ARC_CONTROL = 0.5523f }
}
```

### 3.2 组件侧的统一写法

```kotlin
val shape = HyperStyle.shape(DesignTokens.radiusCard)        // 卡片 20dp 连续曲率
Modifier
    .background(p.cardBg, shape)
    .then(if (elevation > 0.dp) Modifier.shadow(elevation, shape) else Modifier)   // 1dp 层级
    .then(HyperStyle.layer(p, intensity, shape, enabled = onClick != null))         // MD3 状态层
    .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
```

状态层的动画统一走 emphasized 曲线：

```kotlin
val intensity by animateFloatAsState(
    targetValue = HyperStyle.intensity(pressed, hovered, focused),
    animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut),
                          easing = Motion.emphasized),
    label = "stateLayer",
)
```

---

## 4. 效果验证标准

### 4.1 自动化（已跑通，`.\gradlew :app:testDebugUnitTest --offline` → 42 tests / 0 failures）

`ui/theme/HyperStyleTest.kt`（7 项）锁定口径：

1. 圆角档位 = MD3 shape scale（8 / 12 / 16 / 20 / 24）。
2. 阴影层级单调递增且 flat 为 0；阴影色来自传入的 `scrim`（主题覆盖后仍生效），alpha 随层级递增。
3. 状态层 alpha 符合 MD3（10% / 8% / 12%），且 `intensity()` 的倍率关系正确。
4. `stateLayerColor` 对"带透明度的主题色"与"纯色"两种输入都成立（主题覆盖 pressOverlay 后仍生效）。
5. 连续曲率比圆弧更鼓；半径在小元素上被夹到半边（`cornerRadiusPx`）。
6. emphasized 曲线单调、无 overshoot（符合 HyperOS"短、干脆"），且 `easingOf("emphasized")` 与契约键 `EASINGS` 一致。

另外 `LauncherLayoutTest`（24 项）里锁定了拖动落点的两条口径：跨行连续 + 按块尺寸夹取（`dropSlotIsContinuousAcrossRowsAndClampsToBlockSize`），以及块冲突时被拖元素保住落点、另一个元素让位（`draggedPinKeepsItsSlotWhenItCollidesWithOtherPins`）——后者是"闪现跳行"的直接原因。本次 UI 改动没有触碰布局几何，两套测试同时通过即为"功能未受影响"的证据。

### 4.2 人工验证（真机 b2d171f3，安装已完成）

| 检查项 | 通过标准 |
| --- | --- |
| 卡片观感 | 卡片圆角明显比旧版更"鼓"（连续曲率），无描边、无渐变，只有一层极淡阴影 |
| 按压反馈 | 手指按下时出现均匀的状态层（无水波扩散），抬起后按 emphasized 曲线收束 |
| 焦点反馈 | 输入域聚焦时整域轻微抬亮 + 发丝描边变亮 |
| 主题切换 | 深色 / 浅色切换后圆角、阴影、状态层不变形；自定义主题覆盖 `scrim` / `pressOverlay` 后阴影与状态层颜色跟随 |
| 全分辨率 | 小元素（图标底块、段内填充）圆角被夹取到半边，不出现圆角大于半边的变形；480dp 以下卡片仍保持 16dp 页边距 |
| reduced-motion | 系统动画缩放为 0 时状态层直接到位（时长置 0），无动画残留 |

### 4.3 回归边界

- 组件签名未改（`GlassCard` 的 `shape` / `contentPadding` / `opaqueSurface` / `elevation`、`Chip` 的 `tone`、`GlassSheet` 的 `scrollableContent` 等），调用点无需改动。
- 未新增 palette 字段，`PALETTE_KEYS` 与主题契约测试保持一致。
- 结构度量（间距、行高、控件尺寸）未改，避免与桌面网格几何（`LauncherMetrics`）互相干扰。

---

## 5. 已知差异与限制

1. **阴影颜色**：当前 Compose（1.10.5）的 `Modifier.shadow(elevation, shape, clip)` 不接受颜色参数，所以运行时阴影用框架默认投影色；`HyperStyle.shadow(level, scrim)` 作为设计口径与单测保留，若后续版本恢复该参数即可一行接回。
2. **`Shape` 实现**：`PathOutline` 在该版本已不存在，改用 `Outline.Generic(path)`；`createPath` 不是可覆写的抽象成员，必须实现 `createOutline`。
3. **胶囊**：`radiusPill` 保持半圆（HyperOS 的标签胶囊就是半圆），连续曲率不作用于胶囊。
4. **曲线超集**：`EASINGS` 新增了 `emphasized`，服务端主题 prompt 的值集未同步（属超集，非法值会回落 STANDARD）。
5. **JVM 单测限制**：`Path` 在 Android 单测里是 `android.graphics.Path`（未 mock），所以平滑圆角只验证几何口径（曲线中点 + 半径夹取），不验证路径本身。
6. 真机的拖动 / 多选 / 释放全流程仍需人工验证（本环境无法自动执行）。

---

## Sources

- [文档中心（小部件圆角 38px/50px、MiSans）](https://dev.mi.com/console/doc/detail?pId=2466)
- [展开态设计规范（圆角取图片尺寸 1/4）](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2142)
- [HyperChanger / HyperCeiler 类模块特征（磁贴圆角平滑度调整）](https://p.codekk.com/detail/Android/ColdP/HyperChanger)
- [MiSans（HyperOS 默认字体）](https://hyperos.mi.com/font)
- [MiSans 字体介绍](https://www.uisdc.com/misans-font)
