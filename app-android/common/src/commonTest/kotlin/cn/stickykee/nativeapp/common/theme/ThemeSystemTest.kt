package cn.stickykee.nativeapp.common.theme

import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 内存版 KeyValueStore：主题持久化测试的 seam（不依赖 DataStore / Android） */
private class FakeStore : KeyValueStore {
    private val map = mutableMapOf<String, String>()
    override suspend fun getString(key: String): String? = map[key]
    override suspend fun putString(key: String, value: String) {
        if (value.isEmpty()) map.remove(key) else map[key] = value
    }
    override suspend fun remove(key: String) { map.remove(key) }
    override suspend fun clear() { map.clear() }
    override fun observe(): kotlinx.coroutines.flow.Flow<Map<String, String>> = emptyFlow()
}

/**
 * 主题系统单测（纯函数层，对应「架构设计 §4 可测试边界」）：
 *  hex 解析 / 主题包解析（含 Web 历史兼容）/ 归一化夹取 / 分类·热门·检索 /
 *  版本更新判断 / 持久化往返 / 主题包 → 生效配置映射。
 */
class ThemeSystemTest {

    @Test
    fun colorHexParsesRgbAndArgb() {
        assertEquals(0xFF112233L, ColorHex.parse("#112233"))
        assertEquals(0x2E17181AL, ColorHex.parse("2E17181A"))
        assertEquals(0x2E17181AL, ColorHex.parse("#2E17181A"))
        assertEquals(null, ColorHex.parse("red"))
        assertEquals(null, ColorHex.parse(""))
        assertEquals("#112233", ColorHex.format(0xFF112233L))
    }

    @Test
    fun paletteOverridesKeepOnlyValidKeys() {
        val spec = ThemeSpec(
            id = "t",
            colors = mapOf("cardBg" to "#FFFFFF", "bogusKey" to "#000000", "divider" to "not-a-hex"),
        )
        val normalized = spec.normalized()
        assertEquals(setOf("cardBg"), normalized.colors.keys)
        assertEquals(mapOf("cardBg" to 0xFFFFFFFFL), normalized.paletteOverrides())
    }

    @Test
    fun normalizedClampsOutOfRangeValues() {
        val spec = ThemeSpec(
            id = "t",
            version = 0,
            icon = IconStyleSpec(shape = "blob", radius = 99, scale = 3.0, label = "top"),
            font = FontStyleSpec(family = "comic", scale = 4.0),
            motion = MotionStyleSpec(scale = 2.5, easing = "spring"),
            bgfx = BgfxSpec(effect = "noise", strength = 200),
        ).normalized()

        assertEquals(1, spec.version)
        assertEquals(IconStyleSpec.SHAPE_SQUIRCLE, spec.icon.shape)
        assertEquals(26, spec.icon.radius)
        assertEquals(1.4, spec.icon.scale)
        assertEquals(IconStyleSpec.LABEL_BELOW, spec.icon.label)
        assertEquals(FontStyleSpec.FAMILY_SYSTEM, spec.font.family)
        assertEquals(1.6, spec.font.scale)
        assertEquals(1.5, spec.motion.scale)
        assertEquals(MotionStyleSpec.EASING_STANDARD, spec.motion.easing)
        assertEquals("none", spec.bgfx.effect)
        assertEquals(100, spec.bgfx.strength)
    }

    @Test
    fun motionDisabledMeansZeroDuration() {
        val off = MotionStyleSpec(scale = 0.0).normalized()
        assertFalse(off.enabled)
        assertEquals(0, off.duration(240))
        assertTrue(MotionStyleSpec(scale = 1.4).enabled)
        assertEquals(336, MotionStyleSpec(scale = 1.4).duration(240))
    }

    @Test
    fun parserAcceptsCanonicalPackage() {
        val json = """{"id":"third-party","name":"第三方","author":"张三","version":4,
            "category":"自定义","accent":"blue","colors":{"cardBg":"#101113"},
            "icon":{"shape":"circle","radius":20},"font":{"family":"mono","scale":1.2},
            "motion":{"scale":0.8,"easing":"decelerate"},"bgfx":{"effect":"blur","strength":30}}"""
        val spec = ThemePackageParser.parse(json)
        assertEquals("third-party", spec.id)
        assertEquals(4, spec.version)
        assertEquals("circle", spec.icon.shape)
        assertEquals(0.8, spec.motion.scale)
        assertEquals(30, spec.bgfx.strength)
    }

    @Test
    fun parserFallsBackToWebLegacyRecord() {
        // Web 端 saved_themes 元素：没有四个维度字段，缺失时取默认值
        val spec = ThemePackageParser.parse(
            """{"id":"web-1","name":"网页历史","colors":{"bgBase":"#000000"},"bgFx":"tint","bgFxStrength":20}"""
        )
        assertEquals("web-1", spec.id)
        assertEquals("tint", spec.bgfx.effect)
        assertEquals(20, spec.bgfx.strength)
        assertEquals(1, spec.version)
        assertEquals(IconStyleSpec.SHAPE_SQUIRCLE, spec.icon.shape)
    }

    @Test
    fun parserReportsErrors() {
        val empty = assertFailsWith<ThemeParseError> { ThemePackageParser.parse("   ") }
        assertEquals(ThemeParseError.Empty, empty)
        val malformed = assertFailsWith<ThemeParseError> { ThemePackageParser.parse("not json") }
        assertEquals("不是有效的主题包 JSON", (malformed as ThemeParseError.Malformed).detail)
        val missing = assertFailsWith<ThemeParseError> { ThemePackageParser.parse("""{"name":"没有 id"}""") }
        assertEquals("id", (missing as ThemeParseError.MissingField).field)
        assertTrue(ThemePackageParser.isThemePackage("a.theme.json"))
        assertTrue(ThemePackageParser.isThemePackage("a.zip"))
        assertFalse(ThemePackageParser.isThemePackage("a.png"))
    }

    @Test
    fun catalogCategoriesHotAndSearch() {
        val custom = ThemeSpec(id = "c1", name = "我的蓝色", category = "自定义", accent = "blue", hot = true)
        val themes = listOf(custom) + ThemeCatalog.BUILT_IN

        val cats = ThemeCatalog.categories(themes)
        assertTrue("自定义" in cats)
        assertEquals(cats, cats.sorted())

        val hot = ThemeCatalog.hot(themes, limit = 3)
        assertEquals(3, hot.size)
        assertEquals("c1", hot.first().id)

        // 大小写不敏感 + 多字段匹配
        val hits = ThemeCatalog.search(themes, "BLUE")
        assertTrue(hits.any { it.id == "c1" })
        // 分类过滤优先于关键词
        assertEquals(2, ThemeCatalog.search(themes, "", "自然").size)
        assertTrue(ThemeCatalog.search(themes, "oled", "自然").isEmpty())
        // 空查询返回该分类全部，顺序保持目录顺序
        val allDark = ThemeCatalog.search(themes, "", "深色")
        assertEquals(listOf("hyperos-dark", "oled-black"), allDark.map { it.id })
    }

    @Test
    fun updateOnlyWhenCatalogVersionIsHigher() {
        val spec = ThemeCatalog.BUILT_IN.first { it.id == "oled-black" }
        assertTrue(ThemeCatalog.updateAvailable(emptyMap(), spec))
        assertTrue(ThemeCatalog.updateAvailable(mapOf("oled-black" to 1), spec))
        assertFalse(ThemeCatalog.updateAvailable(mapOf("oled-black" to 2), spec))
    }

    @Test
    fun storePersistsRoundTrip() = runBlocking {
        val kv = FakeStore()
        val store = ThemeStore(kv)
        val baseline = ThemeConfig(mode = "light", accent = "amber")
        val dark = ThemeCatalog.BUILT_IN.first { it.id == "hyperos-dark" }

        val applied = store.apply(dark, baseline)
        assertEquals("dark", applied.mode)
        assertEquals("hyperos-dark", applied.themeId)
        assertEquals(mapOf("hyperos-dark" to 1), store.state.installed)
        // 生效配置真的写进了持久层（重启后 load() 能还原）
        val raw = kv.getString(ThemeStore.THEME_KEY)
        assertNotNull(raw)
        assertEquals("hyperos-dark", stickyJson.decodeFromString(ThemeConfig.serializer(), raw).themeId)

        val reloaded = ThemeStore(kv)
        reloaded.load()
        assertEquals("hyperos-dark", reloaded.state.appliedId)
        assertEquals(mapOf("hyperos-dark" to 1), reloaded.state.installed)
    }

    @Test
    fun importAndRemoveCustomThemes() = runBlocking {
        val kv = FakeStore()
        val store = ThemeStore(kv)

        val spec = store.import("""{"id":"imported","name":"导入主题","version":2,"colors":{"cardBg":"#123456"}}""")
        assertEquals("imported", store.custom.first().id)
        assertEquals("推荐", store.custom.first().category)
        assertEquals(mapOf("cardBg" to "#123456"), store.custom.first().colors)

        // 自定义主题排在目录前（检索结果优先用户自己的）
        assertEquals("imported", store.all().first().id)
        assertTrue(store.search("导入").any { it.id == "imported" })

        store.remove("imported")
        assertTrue(store.custom.isEmpty())
        // 自定义持久化在 Web 兼容的 saved_themes 键
        assertEquals("[]", kv.getString(ThemeStore.SAVED_THEMES_KEY))
    }

    @Test
    fun configFromSpecKeepsCurrentForUnknownValues() {
        val current = ThemeConfig(mode = "system", accent = "amber", gridPreset = "4x7", fontScale = 1.2)
        val bad = ThemeSpec(id = "x", mode = "rainbow", accent = "").normalized()
        val config = ThemeStore.configFromSpec(bad, current)
        assertEquals("system", config.mode)   // 未知 mode 保留当前
        assertEquals("amber", config.accent)  // 空 accent 保留当前
        assertEquals("4x7", config.gridPreset) // 排版属结构口径，主题不改
        assertEquals("x", config.themeId)
    }

    // ---- 全局主题系统：资源契约 / 规范版本 / 在线目录 / 推荐排序 / 完整性校验 ----

    @Test
    fun resourceSpecsNormalizeAndStayBackwardCompatible() {
        // 旧主题包（没有任何新字段）解析后资源全为默认，兼容
        val legacy = ThemePackageParser.parse("""{"id":"old","name":"旧主题","colors":{"cardBg":"#101113"}}""")
        assertEquals("none", legacy.wallpaper.mode)
        assertEquals("", legacy.widget.bg)
        assertEquals("outlined", legacy.iconPack.glyphStyle)
        assertEquals(ThemeManifest.SPEC_VERSION, legacy.specVersion)
        assertTrue(legacy.isCompatible())

        val rich = ThemeSpec(
            id = "rich",
            wallpaper = WallpaperSpec(mode = "preset", preset = "aurora", overlay = 200, blur = 99),
            widget = WidgetStyleSpec(bg = "#123456", radiusScale = 9.0, density = "wild"),
            iconPack = IconPackSpec(
                glyphStyle = "blob", tint = "#5EC4B0",
                overrides = mapOf("light" to "home.webp", "bad" to "../../etc/passwd"),
            ),
            rating = 9.0, downloads = -5,
        ).normalized()
        assertEquals(80, rich.wallpaper.overlay)
        assertEquals(40, rich.wallpaper.blur)
        assertEquals("#123456", rich.widget.bg)
        assertEquals(2.0, rich.widget.radiusScale)
        assertEquals(WidgetStyleSpec.DENSITY_STANDARD, rich.widget.density)
        assertEquals(IconPackSpec.GLYPH_OUTLINED, rich.iconPack.glyphStyle)
        assertEquals(mapOf("light" to "home.webp"), rich.iconPack.overrides) // 路径穿越被丢弃
        assertEquals(5.0, rich.rating)
        assertEquals(0L, rich.downloads)
    }

    @Test
    fun configFromSpecMapsAllResourceDimensions() {
        val spec = ThemeSpec(
            id = "full",
            wallpaper = WallpaperSpec(mode = "preset", preset = "grid", overlay = 15),
            widget = WidgetStyleSpec(bg = "#101821", text = "#DCE8FA", density = "compact", layout = "row"),
            iconPack = IconPackSpec(id = "pack", glyphStyle = "filled", tint = "#5B8DEF"),
        )
        val config = ThemeStore.configFromSpec(spec, ThemeConfig())
        assertEquals("preset", config.wallpaperMode)
        assertEquals("grid", config.wallpaperPreset)
        assertEquals(15, config.wallpaperOverlay)
        assertEquals("#101821", config.widgetBg)
        assertEquals("compact", config.widgetDensity)
        assertEquals("row", config.widgetLayout)
        assertEquals("filled", config.iconGlyphStyle)
        assertEquals("#5B8DEF", config.iconTint)
    }

    @Test
    fun manifestResourceNamingRules() {
        assertTrue(ThemeManifest.isValidResourceName("home.webp"))
        assertTrue(ThemeManifest.isValidResourceName("light_icon-2.png"))
        assertFalse(ThemeManifest.isValidResourceName("../passwd.png"))
        assertFalse(ThemeManifest.isValidResourceName("Home.PNG")) // 大小写/扩展名
        assertFalse(ThemeManifest.isValidResourceName("x.exe"))
        assertTrue(ThemeManifest.isValidResourcePath("wallpaper/home.webp"))
        assertTrue(ThemeManifest.isValidResourcePath("preview/cover.webp"))
        assertFalse(ThemeManifest.isValidResourcePath("wallpaper/../../etc/passwd"))
        assertFalse(ThemeManifest.isValidResourcePath("/absolute/home.webp"))
        assertTrue(ThemeManifest.isPackageFile("my.theme.zip"))
        assertFalse(ThemeManifest.isPackageFile("photo.png"))
        assertTrue(ThemeManifest.hasUpdate(1, 2))
        assertFalse(ThemeManifest.hasUpdate(2, 2))
    }

    @Test
    fun onlineCatalogMergePriorityAndRankSorts() {
        val builtIn = listOf(ThemeSpec(id = "a", name = "内置", version = 1))
        val online = listOf(
            ThemeSpec(id = "a", name = "在线同名", version = 2, downloads = 10, updatedAt = "2026-12-01"),
            ThemeSpec(id = "b", name = "最热", hot = true, downloads = 999, rating = 4.9, updatedAt = "2026-12-10"),
            ThemeSpec(id = "c", name = "冷门", downloads = 1, rating = 3.0, updatedAt = "2026-01-01"),
        )
        val custom = listOf(ThemeSpec(id = "b", name = "我的覆盖", version = 9))
        val merged = OnlineThemeCatalog.merge(builtIn, online, custom)
        assertEquals(3, merged.size)
        assertEquals("在线同名", merged.first { it.id == "a" }.name) // 在线覆盖内置
        assertEquals("我的覆盖", merged.first { it.id == "b" }.name) // 自定义优先级最高
        assertEquals(setOf("a", "b", "c"), OnlineThemeCatalog.rank(merged).map { it.id }.toSet())
        assertEquals("b", OnlineThemeCatalog.rank(merged, ThemeManifest.Rank.KEY_DOWNLOADS).first().id)
        assertEquals("b", OnlineThemeCatalog.rank(merged, ThemeManifest.Rank.KEY_LATEST).first().id)
        assertEquals("c", OnlineThemeCatalog.filter(merged, "冷门", null).single().id)
        assertTrue(OnlineThemeCatalog.filter(merged, "", "深色").isEmpty())
        // 有更新的主题：只统计已安装过的 id，且在线版本更高（a 装 v1→在线 v2；b 装 v9→无更新）
        assertEquals(
            listOf("a"),
            OnlineThemeCatalog.updates(online, mapOf("a" to 1, "b" to 9)).map { it.id },
        )
    }

    @Test
    fun checksumDetectsCorruptionAndBlankMeansSkip() {
        val text = """{"id":"x","name":"主题"}"""
        val sum = ThemeChecksum.of(text)
        assertEquals(16, sum.length)
        assertEquals(sum, ThemeChecksum.of(text)) // 稳定
        assertTrue(ThemeChecksum.matches(text, sum))
        assertFalse(ThemeChecksum.matches(text + " ", sum))
        assertTrue(ThemeChecksum.matches(text, "")) // 空 checksum 不校验，兼容旧包
    }

    @Test
    fun builtInCatalogCoversAllResourceDimensions() {
        val all = ThemeCatalog.BUILT_IN
        assertTrue(all.any { it.wallpaper.mode == "preset" }, "内置目录应含全局背景图主题")
        assertTrue(all.any { it.widget.bg.isNotBlank() }, "内置目录应含小组件主题")
        assertTrue(all.any { it.iconPack.id.isNotBlank() }, "内置目录应含图标包主题")
        assertTrue(all.any { it.downloads > 0 && it.rating > 0 }, "内置目录应含推荐排序元数据")
        all.forEach { assertTrue(it.id.isNotBlank()); assertTrue(it.version >= 1) }
    }

    // ---- 飞牛系统默认主题：统一变量表 / 组件覆盖规则 / 配置映射 contract ----

    @Test
    fun fnosDefaultThemeDeclaresFullMetricVariables() {
        val spec = ThemeCatalog.FNOS_DEFAULT.normalized()
        assertEquals(ThemeCatalog.FNOS_DEFAULT_ID, spec.id)
        assertEquals("系统默认", spec.category)
        // 全量变量表 = 统一默认规范（飞牛口径）
        assertEquals(MetricKeys.DEFAULTS, spec.metrics.all())
        assertEquals(MetricKeys.DEFAULTS.size, spec.metrics.all().size)
        // 组件覆盖规则显式声明且合法
        assertEquals(20f, spec.components.getValue("GlassCard")[MetricKeys.RADIUS_LG])
        assertEquals(16f, spec.components.getValue("Button")[MetricKeys.BUTTON_RADIUS])
        // 配色全部是合法 hex 且 key 在 PALETTE_KEYS 内
        spec.colors.forEach { (k, v) ->
            assertTrue(k in PALETTE_KEYS)
            assertNotNull(ColorHex.parse(v))
        }
        assertEquals("#0166FF", spec.colors["accent"])
        assertEquals(spec, spec.normalized()) // 归一化幂等
    }

    @Test
    fun metricNormalizationClampsAndDropsUnknown() {
        val n = MetricStyleSpec(
            vars = mapOf(
                MetricKeys.RADIUS_LG to 999f,
                MetricKeys.STATE_PRESSED to -1f,
                "unknownKey" to 12f,
                MetricKeys.CORNER_SMOOTHNESS to Float.NaN,
            ),
        ).normalized()
        assertFalse("unknownKey" in n.vars)
        assertFalse(MetricKeys.CORNER_SMOOTHNESS in n.vars)
        assertEquals(MetricKeys.RANGES.getValue(MetricKeys.RADIUS_LG).endInclusive, n.vars[MetricKeys.RADIUS_LG])
        assertEquals(0f, n.vars[MetricKeys.STATE_PRESSED])
        assertEquals(MetricKeys.DEFAULTS.size, n.all().size) // 全量表不缺项
    }

    @Test
    fun fnosDefaultMapsMetricsAndComponentOverridesIntoConfig() {
        val cfg = ThemeStore.configFromSpec(ThemeCatalog.FNOS_DEFAULT, ThemeConfig())
        assertEquals("fnos-default", cfg.themeId)
        assertEquals(MetricKeys.DEFAULTS, cfg.metrics)
        assertEquals(ThemeCatalog.FNOS_DEFAULT.components, cfg.componentOverrides)
        // 主题包 JSON 往返后映射结果一致（配置文件可直接导入）
        val text = ThemePackageParser.encode(ThemeCatalog.FNOS_DEFAULT.normalized())
        val parsed = ThemePackageParser.parse(text)
        assertEquals(cfg.metrics, ThemeStore.configFromSpec(parsed, ThemeConfig()).metrics)
        assertEquals(cfg.componentOverrides, ThemeStore.configFromSpec(parsed, ThemeConfig()).componentOverrides)
        // 移除当前主题后完整复位到系统默认规范
        assertEquals(emptyMap<String, Float>(), ThemeConfig().metrics)
    }

    @Test
    fun fnosDefaultConfigFileIsDirectlyImportable() {
        // 直接读交付的主题包清单，验证「可直接用主题商店导入」这条契约。
        // Gradle test 的工作目录是 common 模块目录；其它运行环境下找不到文件时跳过。
        val file = java.io.File("../../docs/themes/fnos-default.theme.json")
        if (!file.exists()) return
        val spec = ThemePackageParser.parse(file.readText())
        assertEquals(ThemeCatalog.FNOS_DEFAULT_ID, spec.id)
        assertEquals(ThemeCatalog.FNOS_DEFAULT.colors, spec.colors)
        assertEquals(ThemeCatalog.FNOS_DEFAULT.metrics.all(), spec.metrics.all())
        assertEquals(ThemeCatalog.FNOS_DEFAULT.components, spec.components)
        val cfg = ThemeStore.configFromSpec(spec, ThemeConfig())
        assertEquals(MetricKeys.DEFAULTS, cfg.metrics)
        assertEquals("light", cfg.mode)
    }
}