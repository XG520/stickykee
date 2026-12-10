package cn.stickykee.nativeapp.common.theme

/**
 * 主题商店内置目录：主题分类 + 热门推荐 + 检索。
 * 纯数据 + 纯函数（不依赖 Compose / Android），便于单测与后续接服务端目录。
 */
object ThemeCatalog {

    const val CATEGORY_DEFAULT = "推荐"

    val BUILT_IN: List<ThemeSpec> = listOf(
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
