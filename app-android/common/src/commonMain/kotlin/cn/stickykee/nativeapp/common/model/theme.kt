package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.Serializable

/**
 * 外观主题偏好（持久化在本地存储的 `theme` 键，与 Web 端 user_prefs.theme 对齐）。
 *
 *  - mode   : light | dark | system（system 跟随系统明暗）
 *  - accent : 强调色 key，见 ui/theme/ThemeAccents.kt
 *  - gridPreset : 首页排版预设 key（4x6 / 4x7 / 5x9，见 LauncherMetrics.GridPreset）
 *
 * 主题系统维度（图标 / 字体 / 动效 / 背景特效 / 全局背景图 / 桌面小组件 / 图标包）
 * 均为新增可选字段：旧版本写入的 JSON 缺少这些字段时按默认值解析，保证历史数据向前兼容。
 *
 * 资源维度刻意**扁平化**为 String/Int/Double/Map 存储（不嵌入 ThemeSpec），
 * 让本文件保持零依赖、Web 端 `user_prefs.theme` 可直接对齐同一结构。
 * 字段与 common.theme 下 WallpaperSpec / WidgetStyleSpec / IconPackSpec 一一对应。
 */
@Serializable
data class ThemeConfig(
    val mode: String = "light",
    val accent: String = "amber",
    val gridPreset: String = "4x6",
    /** 当前应用的主题包 id（空 = 未应用任何主题包，仅用基础配色 + 强调色） */
    val themeId: String = "",
    /** 生效主题遵循的规范版本（兼容判定用） */
    val specVersion: Int = 1,
    // ---- 图标样式 ----
    val iconShape: String = "squircle",
    val iconRadius: Int = 14,
    val iconScale: Double = 1.0,
    val iconLabel: String = "below",
    // ---- 字体风格 ----
    val fontFamily: String = "system",
    val fontScale: Double = 1.0,
    /** 全局字重档：light | regular | medium | semibold（原生字重映射，非字体文件） */
    val fontWeight: String = "regular",
    // ---- 动效 ----
    val motionScale: Double = 1.0,
    val motionEasing: String = "standard",
    // ---- 背景特效 ----
    val bgfxEffect: String = "none",
    val bgfxStrength: Int = 0,
    // ---- 配色覆盖（key = Palette 字段名，value = #RRGGBB / #AARRGGBB）----
    val colors: Map<String, String> = emptyMap(),
    // ---- 全局背景图（WallpaperSpec 扁平映射，none = 沿用配色渐变）----
    val wallpaperMode: String = "none",
    val wallpaperRef: String = "",
    val wallpaperPreset: String = "",
    val wallpaperColor: String = "",
    val wallpaperOverlay: Int = 0,
    val wallpaperBlur: Int = 0,
    // ---- 桌面小组件（WidgetStyleSpec 扁平映射，空色值 = 回退 palette）----
    val widgetBg: String = "",
    val widgetText: String = "",
    val widgetAccent: String = "",
    val widgetRadiusScale: Double = 1.0,
    val widgetDensity: String = "standard",
    val widgetLayout: String = "auto",
    // ---- 应用图标包（IconPackSpec 扁平映射）----
    val iconPackId: String = "",
    val iconGlyphStyle: String = "outlined",
    val iconTint: String = "",
    val iconOverrides: Map<String, String> = emptyMap(),
    /** 单图标字形替换：key = appId / 域，value = [ThemeGlyphs] 内置字形名（纯原生矢量，零资源开销） */
    val iconGlyphOverrides: Map<String, String> = emptyMap(),
    // ---- 度量/形状规范变量（MetricStyleSpec 扁平映射，空表 = 取默认规范）----
    val metrics: Map<String, Float> = emptyMap(),
    /** 组件级覆盖规则（ThemeSpec.components 扁平映射） */
    val componentOverrides: Map<String, Map<String, Float>> = emptyMap(),
)
