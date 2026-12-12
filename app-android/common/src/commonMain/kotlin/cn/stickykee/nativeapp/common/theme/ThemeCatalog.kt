package cn.stickykee.nativeapp.common.theme

/**
 * 主题商店内置目录：主题分类 + 热门推荐 + 检索。
 * 纯数据 + 纯函数（不依赖 Compose / Android），便于单测与后续接服务端目录。
 */
object ThemeCatalog {

    const val CATEGORY_DEFAULT = "推荐"
    const val CATEGORY_SYSTEM = "系统默认"

    /** 系统默认主题 id：未应用任何主题包时，MetricKeys.DEFAULTS 已按此规范渲染 */
    const val FNOS_DEFAULT_ID = "fnos-default"

    /**
     * 系统默认主题 —— 飞牛 fnOS 官方视觉语言。
     * 色值取自官方 App 截图（1200×2670 @ 436dpi）像素采样，几何取自同一套比例换算；
     * 完整规范见《飞牛主题设计规范》，可直接使用的等价配置见 docs/themes/fnos-default.theme.json。
     */
    val FNOS_DEFAULT: ThemeSpec = ThemeSpec(
        id = FNOS_DEFAULT_ID, name = "飞牛默认", author = "系统内置", version = 1,
        category = CATEGORY_SYSTEM, hot = true, mode = "light", accent = "blue",
        summary = "淡蓝渐变底 + 纯白卡片 + 品牌蓝强调，飞牛 fnOS 官方视觉语言",
        tags = listOf("默认", "飞牛", "浅色"),
        downloads = 0L, rating = 5.0, updatedAt = "2026-12-11",
        colors = mapOf(
            "bgBase" to "#F3F3F3", "flatBackground" to "#F3F3F3",
            "washTop" to "#C4D7F5", "washBottom" to "#F3F3F3",
            "bgGlass1" to "#FFFFFF", "bgGlass2" to "#FFFFFF", "cardBg" to "#FFFFFF",
            "hairline" to "#E5E7EB", "hairlineHi" to "#DCDCDC", "divider" to "#EEEEEE",
            "pressOverlay" to "#E8E8E8", "segmentTrack" to "#F0F0F0", "toggleKnob" to "#FFFFFF",
            "textHi" to "#0A0B10", "textMid" to "#6B6B6B", "textLow" to "#9A9A9A",
            "rowIcon" to "#5B5B5B",
            "accent" to "#0166FF", "accentSoft" to "#2A0166FF", "accentInk" to "#0166FF",
            "accentPale" to "#E8F1FF", "onAccent" to "#FFFFFF",
            "ok" to "#20C838", "warn" to "#F5A623", "err" to "#E8503A", "info" to "#0166FF",
            "scrim" to "#66000000",
        ),
        // 统一变量声明（圆角/间距/尺寸/阴影/状态层/图标线宽），默认值即飞牛规范
        metrics = MetricStyleSpec(vars = MetricKeys.DEFAULTS),
        // 组件覆盖规则：组件名 → 变量微调，优先级高于全局变量表
        components = mapOf(
            "GlassCard" to mapOf(
                MetricKeys.RADIUS_LG to 20f, MetricKeys.SPACE_3 to 16f, MetricKeys.ELEV_CARD to 1f,
            ),
            "Button" to mapOf(MetricKeys.BUTTON_RADIUS to 16f, MetricKeys.BUTTON_HEIGHT to 48f),
        ),
        icon = IconStyleSpec(shape = IconStyleSpec.SHAPE_ROUNDED, radius = 14, scale = 1.0),
        font = FontStyleSpec(family = FontStyleSpec.FAMILY_SYSTEM, scale = 1.0),
        motion = MotionStyleSpec(scale = 1.0, easing = MotionStyleSpec.EASING_STANDARD),
        widget = WidgetStyleSpec(
            bg = "#FFFFFF", text = "#0A0B10", accent = "#0166FF",
            radiusScale = 1.0, density = WidgetStyleSpec.DENSITY_STANDARD,
            layout = WidgetStyleSpec.LAYOUT_AUTO,
        ),
        iconPack = IconPackSpec(id = "fnos-pack", glyphStyle = IconPackSpec.GLYPH_ROUNDED),
    )

    val BUILT_IN: List<ThemeSpec> = listOf(
        FNOS_DEFAULT,
        ThemeSpec(
            id = "hyperos-default", name = "HyperOS 标准", author = "系统内置", version = 1,
            category = CATEGORY_DEFAULT, hot = true, mode = "system", accent = "amber",
        ),
        ThemeSpec(
            id = "hyperos-light", name = "HyperOS 浅色", author = "系统内置", version = 1,
            category = "浅色", hot = true, mode = "light", accent = "amber",
        ),
        ThemeSpec(
            id = "hyperos-dark", name = "HyperOS 深色", author = "系统内置", version = 1,
            category = "深色", hot = true, mode = "dark", accent = "amber",
        ),
        ThemeSpec(
            id = "oled-black", name = "OLED 纯黑", author = "系统内置", version = 2,
            category = "深色", hot = true, mode = "dark", accent = "gold",
            colors = mapOf(
                "bgBase" to "#000000", "bgGlass1" to "#0B0C0E", "bgGlass2" to "#0B0C0E",
                "cardBg" to "#101113", "divider" to "#26282C", "pressOverlay" to "#161719",
                "flatBackground" to "#000000", "segmentTrack" to "#161719",
            ),
        ),
        ThemeSpec(
            id = "mist-blue", name = "雾青靛蓝", author = "系统内置", version = 3,
            category = CATEGORY_DEFAULT, hot = true, mode = "light", accent = "blue",
            colors = mapOf(
                "bgBase" to "#F5F7FA", "cardBg" to "#FFFFFF", "divider" to "#E3E7EC",
                "textHi" to "#16181C", "textMid" to "#586069",
            ),
        ),
        ThemeSpec(
            id = "forest", name = "苔原自然", author = "系统内置", version = 1,
            category = "自然", mode = "light", accent = "jade",
            colors = mapOf("bgBase" to "#F3F6F2", "cardBg" to "#FFFFFF", "textHi" to "#14201A"),
        ),
        ThemeSpec(
            id = "sepia", name = "暖褐纸感", author = "系统内置", version = 1,
            category = "自然", mode = "light", accent = "gold",
            colors = mapOf("bgBase" to "#F6F1E7", "cardBg" to "#FFFDF7", "textHi" to "#2A2419"),
        ),
        ThemeSpec(
            id = "high-contrast", name = "高对比深色", author = "系统内置", version = 1,
            category = "高对比", hot = true, mode = "dark", accent = "amber",
            colors = mapOf(
                "textHi" to "#FFFFFF", "textMid" to "#C9CED3", "divider" to "#4A4E54",
                "hairline" to "#4A4E54", "rowIcon" to "#C9CED3",
            ),
        ),
        ThemeSpec(
            id = "large-type", name = "大字模式", author = "系统内置", version = 1,
            category = "大字体", hot = true, mode = "system", accent = "amber",
            font = FontStyleSpec(family = "system", scale = 1.3),
        ),
        ThemeSpec(
            id = "rounded-icons", name = "圆润图标", author = "系统内置", version = 1,
            category = "图标", mode = "system", accent = "amber",
            icon = IconStyleSpec(shape = "circle", radius = 22, scale = 1.05),
        ),
        ThemeSpec(
            id = "motion-off", name = "无动效（无障碍）", author = "系统内置", version = 1,
            category = "动效", mode = "system", accent = "amber",
            motion = MotionStyleSpec(scale = 0.0, easing = "linear"),
        ),
        ThemeSpec(
            id = "gentle-motion", name = "柔和动效", author = "系统内置", version = 1,
            category = "动效", mode = "system", accent = "violet",
            motion = MotionStyleSpec(scale = 1.4, easing = "decelerate"),
        ),
        // ---- 内置「全维度」主题：离线即可体验背景图 / 小组件 / 图标包（要求②）----
        ThemeSpec(
            id = "builtin-aurora", name = "极光之夜", author = "系统内置", version = 1,
            category = "臻选", hot = true, mode = "dark", accent = "violet",
            summary = "深空极光渐变，桌面小组件与图标同步换色",
            tags = listOf("极光", "深色", "渐变"),
            downloads = 128460, rating = 4.8, updatedAt = "2026-12-11",
            colors = mapOf(
                "bgBase" to "#0E1424", "bgGlass1" to "#161F35", "bgGlass2" to "#161F35",
                "cardBg" to "#18223A", "flatBackground" to "#0E1424", "textHi" to "#EEF2FF",
            ),
            wallpaper = WallpaperSpec(mode = WallpaperSpec.MODE_PRESET, preset = "aurora", overlay = 18),
            widget = WidgetStyleSpec(
                bg = "#1C2942", text = "#EEF2FF", accent = "#A78BFA",
                radiusScale = 1.2, density = WidgetStyleSpec.DENSITY_RELAXED,
            ),
            iconPack = IconPackSpec(id = "aurora-pack", glyphStyle = IconPackSpec.GLYPH_ROUNDED),
        ),
        ThemeSpec(
            id = "builtin-paper", name = "纸感晨光", author = "系统内置", version = 1,
            category = "臻选", hot = true, mode = "light", accent = "gold",
            summary = "低对比纸纹 + 书卷衬线，长时间阅读更舒适",
            tags = listOf("纸感", "护眼", "衬线"),
            downloads = 96520, rating = 4.7, updatedAt = "2026-12-08",
            colors = mapOf("bgBase" to "#F6F1E7", "cardBg" to "#FFFDF7", "textHi" to "#2A2419"),
            font = FontStyleSpec(family = "serif", scale = 1.05),
            wallpaper = WallpaperSpec(mode = WallpaperSpec.MODE_PRESET, preset = "paper", overlay = 8),
            widget = WidgetStyleSpec(
                bg = "#FFF8E8", text = "#3A2F1C", accent = "#A84C08",
                radiusScale = 0.8, density = WidgetStyleSpec.DENSITY_RELAXED,
                layout = WidgetStyleSpec.LAYOUT_STACK,
            ),
        ),
        ThemeSpec(
            id = "builtin-grid", name = "几何网格", author = "系统内置", version = 1,
            category = "臻选", hot = true, mode = "dark", accent = "blue",
            summary = "精密网格底纹 + 直角图标 + 紧凑小组件",
            tags = listOf("科技", "几何", "紧凑"),
            downloads = 74310, rating = 4.6, updatedAt = "2026-12-10",
            colors = mapOf("bgBase" to "#0B0F14", "cardBg" to "#121821", "hairlineHi" to "#2A3646"),
            icon = IconStyleSpec(shape = IconStyleSpec.SHAPE_SQUARE, radius = 6, scale = 0.95),
            wallpaper = WallpaperSpec(mode = WallpaperSpec.MODE_PRESET, preset = "grid", overlay = 12),
            widget = WidgetStyleSpec(
                bg = "#101821", text = "#DCE8FA", accent = "#5B8DEF",
                radiusScale = 0.6, density = WidgetStyleSpec.DENSITY_COMPACT,
                layout = WidgetStyleSpec.LAYOUT_ROW,
            ),
            iconPack = IconPackSpec(
                id = "grid-pack", glyphStyle = IconPackSpec.GLYPH_FILLED,
                overrides = mapOf("light" to "#5B8DEF", "switch" to "#9C82E8"),
            ),
        ),
        ThemeSpec(
            id = "builtin-dusk", name = "暮色暖调", author = "系统内置", version = 1,
            category = "臻选", mode = "light", accent = "orange",
            summary = "日落渐变铺满全局，文字自动叠加可读遮罩",
            tags = listOf("暖色", "渐变", "日落"),
            downloads = 41280, rating = 4.5, updatedAt = "2026-12-05",
            wallpaper = WallpaperSpec(mode = WallpaperSpec.MODE_PRESET, preset = "dusk", overlay = 22),
            widget = WidgetStyleSpec(
                bg = "#F6DCC4", text = "#3A2114", accent = "#B05A1B",
                radiusScale = 1.4, layout = WidgetStyleSpec.LAYOUT_STACK,
            ),
        ),
        ThemeSpec(
            id = "builtin-waves", name = "海浪节拍", author = "系统内置", version = 1,
            category = "臻选", mode = "dark", accent = "jade",
            summary = "波纹背景 + 青碧统一染色，图标全套换色",
            tags = listOf("海洋", "波浪", "统一染色"),
            downloads = 33740, rating = 4.4, updatedAt = "2026-11-28",
            wallpaper = WallpaperSpec(mode = WallpaperSpec.MODE_PRESET, preset = "waves", overlay = 10),
            widget = WidgetStyleSpec(bg = "#122A2C", text = "#E4F6F2", accent = "#5EC4B0"),
            iconPack = IconPackSpec(id = "waves-pack", tint = "#5EC4B0"),
        ),
    )

    /** 分类清单：内置 + 自定义主题合并后去重排序 */
    fun categories(themes: List<ThemeSpec>): List<String> =
        themes.map { it.category.ifBlank { CATEGORY_DEFAULT } }.distinct().sorted()

    /** 热门推荐：按目录声明顺序取前 [limit] 个（搜索页/商店首页共用） */
    fun hot(themes: List<ThemeSpec>, limit: Int = 8): List<ThemeSpec> =
        themes.filter { it.hot }.take(limit)

    /**
     * 检索：在 [category]（null = 全部分类）内按名称 / 作者 / 分类 / 强调色匹配，
     * 大小写不敏感；空查询返回该分类全部主题（排序保持目录顺序，保证结果稳定）。
     */
    fun search(themes: List<ThemeSpec>, query: String, category: String? = null): List<ThemeSpec> {
        val scoped = if (category.isNullOrBlank()) themes else themes.filter { it.category == category }
        val q = query.trim()
        if (q.isEmpty()) return scoped
        return scoped.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.author.contains(q, ignoreCase = true) ||
                it.category.contains(q, ignoreCase = true) ||
                it.accent.contains(q, ignoreCase = true)
        }
    }

    /** 版本更新判断：目录版本高于已安装版本才算「可更新」 */
    fun updateAvailable(installed: Map<String, Int>, spec: ThemeSpec): Boolean =
        (installed[spec.id] ?: 0) < spec.version
}
