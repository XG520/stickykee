package cn.stickykee.nativeapp.common.card

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 卡片包（CardPackageSpec）：与主题包同级的可独立开发、独立导入的桌面卡片描述。
 *
 * 设计口径：
 *  - 纯 JSON 声明式，不执行任何第三方代码，导入即生效，无需重新编译 APK；
 *  - 卡片数据只绑定「当前 LauncherItem 绑定的实体」+ 时间等内置变量，既能做通用状态卡，
 *    也能做特定域的小工具卡；
 *  - 不写死主题配色：未声明背景/强调色时自动跟随当前主题的小组件配色（ThemeRuntime）；
 *  - 入口：独立 `.card.json`、含根 `card.json` 或 `cards/` 目录下 `.card.json` 的 `.zip`，
 *    或主题包 zip 内 `cards/` 目录下的 `.card.json`（导入主题时一并集成）。
 */
@Serializable
data class CardPackageSpec(
    val id: String = "",
    val name: String = "",
    val author: String = "",
    val version: Int = 1,
    val specVersion: Int = CardPackageParser.SPEC_VERSION,
    val description: String = "",
    /** 默认占格宽（1–4 列）。 */
    val w: Int = 2,
    /** 默认占格高（1–4 行）。 */
    val h: Int = 1,
    /** 是否需要绑定一个 HA 实体（true 时添加面板会进入实体选择）。 */
    val needEntity: Boolean = false,
    /** 可选域过滤；空表不限制。 */
    val domains: List<String> = emptyList(),
    /** 添加面板/桌面图标用的内置字形名，见 CardIcons。 */
    val icon: String = "widgets",
    /** 根背景色（1 个纯色或 2 个渐变）；空表跟随主题小组件底色。色值可为 hex 或主题 token。 */
    val background: List<String> = emptyList(),
    /** 根背景素材：包内 assets 目录下的图片文件名（如 bg.png），铺满卡片（cover）。 */
    val backgroundImage: String = "",
    /** 背景图上的遮罩色（hex/token）；空 = 不盖遮罩，便于文字可读可按需设置 #40000000。 */
    val scrim: String = "",
    /** 集成列表缩略图素材：包内 assets 目录下的图片文件名（可选）。 */
    val preview: String = "",
    /** 强调色（空 = 跟随主题）；可被元素 color 覆盖。 */
    val accent: String = "",
    /** 绑定实体的单击动作：空（默认逻辑）/ toggle / turn_on / turn_off。 */
    val tapAction: String = "",
    val elements: List<CardElement> = emptyList(),
)

/** 卡片元素节点（单一数据类，靠 type 区分，避免多态 JSON 对第三方包提出额外约束）。 */
@Serializable
data class CardElement(
    /** row / column / box / text / icon / image / progress / divider / spacer */
    val type: String = "text",
    /** text：模板文本，可含 {name} {state} {unit} {time} {date} {weekday} {area} {domain} {attr:xxx}。 */
    val text: String = "",
    /** icon：内置字形名；image：包内 assets 目录下的图片文件名。 */
    val icon: String = "",
    /** image 的元素素材路径（相对包内 assets 目录）。 */
    val src: String = "",
    /** image 的缩放方式：cover / contain / fill。 */
    val fit: String = "cover",
    /** 主轴对齐：start / center / end / space_between。对 text 表示文本对齐。 */
    val align: String = "start",
    /** 交叉轴对齐：start / center / end。 */
    val valign: String = "center",
    /** 字号（text，sp）或图标尺寸（icon，dp）；0 = 默认。 */
    val size: Float = 0f,
    /** image 等元素的固定宽高（dp）；0 = 由 weight/父容器决定。 */
    val width: Float = 0f,
    val height: Float = 0f,
    /** 字重：0 = 默认，100–900。 */
    val fontWeight: Int = 0,
    /** 颜色：hex 或 token（accent/textHi/textMid/textLow/ok/warn/err）；空 = 继承。 */
    val color: String = "",
    /** 元素自身背景（1–2 色），空 = 透明。 */
    val background: List<String> = emptyList(),
    val radius: Float? = null,
    val padding: Float = 0f,
    /** 子元素间距（dp）。 */
    val gap: Float = 4f,
    /** 在 row/column 中占的权重（>0 时拉伸剩余空间）。 */
    val weight: Float = 0f,
    /** text 最大行数（1–4）。 */
    val maxLines: Int = 1,
    /** progress：数值模板（空 = 读当前实体 state）；min/max 为映射区间。 */
    val value: String = "",
    val min: Float = 0f,
    val max: Float = 100f,
    val children: List<CardElement> = emptyList(),
)

/** 卡片包引用的全部素材（相对包内 assets 目录的路径）。 */
fun CardPackageSpec.assetRefs(): List<String> =
    (listOf(backgroundImage, preview) + elements.flatMap { it.assetRefs() })
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

private fun CardElement.assetRefs(): List<String> =
    (if (type == "image") listOf(src) else emptyList()) + children.flatMap { it.assetRefs() }

/** 卡片包解析/校验失败。 */
class CardPackageException(message: String) : Exception(message)

object CardPackageParser {
    const val SPEC_VERSION = 1
    /** 独立卡片包文件入口名（zip 内任意层级的 card.json）。 */
    const val PACKAGE_ENTRY = "card.json"
    /** 桌面 presetId 前缀：loaded package `id` → `ext:<id>`。 */
    const val PRESET_PREFIX = "ext:"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
        isLenient = true
    }

    private val ID_RE = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]{1,39}$")
    private val DOMAIN_RE = Regex("^[a-z][a-z0-9_]{0,31}$")
    private val HEX_RE = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    private val TOKENS = setOf("accent", "textHi", "textMid", "textLow", "text", "ok", "warn", "err")
    private val TYPES = setOf("row", "column", "box", "text", "icon", "image", "progress", "divider", "spacer")
    private val ACTIONS = setOf("", "toggle", "turn_on", "turn_off")
    private val ALIGNS = setOf("start", "center", "end", "space_between")
    private val VALIGNS = setOf("start", "center", "end")
    private val FITS = setOf("cover", "contain", "fill")
    private val ASSET_PATH_RE = Regex("^[A-Za-z0-9_][A-Za-z0-9_./-]{0,119}$")
    private val IMAGE_EXT_RE = Regex("\\.(png|jpg|jpeg|webp)$", RegexOption.IGNORE_CASE)

    /** 独立卡片包 / zip 成员的文件名判定（不看 content:// URI，只看真实文件名）。 */
    fun isPackageFileName(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.endsWith(".card.json") || n == "card.json" || n.endsWith(".zip")
    }

    fun encode(spec: CardPackageSpec): String =
        json.encodeToString(CardPackageSpec.serializer(), spec)

    fun parse(text: String): CardPackageSpec {
        if (text.isBlank()) throw CardPackageException("卡片包内容为空")
        val raw = runCatching {
            json.decodeFromString(CardPackageSpec.serializer(), text.trim())
        }.getOrElse { err ->
            throw CardPackageException("卡片包 JSON 解析失败：${err.message?.take(120).orEmpty()}")
        }
        return validate(raw)
    }

    fun validate(raw: CardPackageSpec): CardPackageSpec {
        val id = raw.id.trim()
        if (!ID_RE.matches(id)) {
            throw CardPackageException("卡片 id 不合法：需 2–40 位字母/数字/下划线/中划线，例如 sensor-gauge")
        }
        val name = raw.name.trim()
        if (name.isBlank()) throw CardPackageException("卡片包缺少 name")
        if (name.length > 30) throw CardPackageException("卡片 name 不能超过 30 字")
        if (raw.version < 1) throw CardPackageException("version 必须 ≥ 1")
        if (raw.specVersion !in 1..SPEC_VERSION) {
            throw CardPackageException("不支持的卡片规范版本 ${raw.specVersion}（当前最高 $SPEC_VERSION）")
        }
        if (raw.w !in 1..4 || raw.h !in 1..4) throw CardPackageException("卡片尺寸 w/h 必须在 1–4 之间")
        val tapAction = raw.tapAction.trim().lowercase()
        if (tapAction !in ACTIONS) {
            throw CardPackageException("tapAction 仅支持 toggle / turn_on / turn_off 或留空")
        }
        val domains = raw.domains.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (domains.size > 24) throw CardPackageException("domains 最多 24 个")
        domains.firstOrNull { !DOMAIN_RE.matches(it) }?.let {
            throw CardPackageException("domains 含非法域：$it")
        }
        val background = normalizeColors(raw.background, "background")
        raw.accent.trim().let { if (it.isNotEmpty()) checkColor(it, "accent") }
        raw.scrim.trim().let { if (it.isNotEmpty()) checkColor(it, "scrim") }
        val backgroundImage = raw.backgroundImage.trim()
        if (backgroundImage.isNotEmpty()) checkAssetPath(backgroundImage, "backgroundImage")
        val preview = raw.preview.trim()
        if (preview.isNotEmpty()) checkAssetPath(preview, "preview")
        val elements = raw.elements
        if (elements.isEmpty()) throw CardPackageException("elements 不能为空")
        var count = 0
        fun checkDepth(list: List<CardElement>, depth: Int) {
            if (depth > 6) throw CardPackageException("elements 嵌套层级不能超过 6 层")
            for (el in list) {
                count++
                if (count > 80) throw CardPackageException("elements 元素总数不能超过 80")
                val t = el.type.trim().lowercase()
                if (t !in TYPES) throw CardPackageException("不支持的元素类型：${el.type}")
                if (el.children.isNotEmpty() && t != "row" && t != "column" && t != "box") {
                    throw CardPackageException("只有 row / column / box 可以包含 children（${el.type}）")
                }
                normalizeColors(el.background, "elements.background")
                if (el.color.isNotBlank()) checkColor(el.color.trim(), "elements.color")
                if (el.align.trim().lowercase() !in ALIGNS) throw CardPackageException("align 仅支持 start/center/end/space_between")
                if (el.valign.trim().lowercase() !in VALIGNS) throw CardPackageException("valign 仅支持 start/center/end")
                if (el.fit.trim().lowercase() !in FITS) throw CardPackageException("fit 仅支持 cover/contain/fill")
                if (t == "image") {
                    if (el.src.isBlank()) throw CardPackageException("image 元素必须提供 src（包内 assets 下的图片路径）")
                    checkAssetPath(el.src.trim(), "img.src")
                }
                checkDepth(el.children, depth + 1)
            }
        }
        checkDepth(elements, 1)

        return raw.copy(
            id = id,
            name = name,
            author = raw.author.trim().take(30),
            description = raw.description.trim().take(140),
            domains = domains.distinct(),
            icon = raw.icon.trim().lowercase().ifEmpty { "widgets" }.take(30),
            background = background,
            backgroundImage = backgroundImage,
            scrim = raw.scrim.trim(),
            preview = preview,
            accent = raw.accent.trim(),
            tapAction = tapAction,
            elements = elements.map { normalizeElement(it) },
        )
    }

    private fun normalizeColors(colors: List<String>, field: String): List<String> {
        val list = colors.map { it.trim() }.filter { it.isNotEmpty() }
        if (list.size > 2) throw CardPackageException("$field 最多 2 个颜色（纯色或渐变）")
        list.forEach { checkColor(it, field) }
        return list
    }

    private fun checkColor(value: String, field: String) {
        if (value in TOKENS) return
        if (!HEX_RE.matches(value)) {
            throw CardPackageException("$field 颜色不合法：$value（用 #RRGGBB / #AARRGGBB 或主题 token）")
        }
    }

    private fun checkAssetPath(path: String, field: String) {
        if (path.length > 120 || !ASSET_PATH_RE.matches(path) ||
            path.startsWith("/") || path.contains("..") || path.contains("//")
        ) {
            throw CardPackageException("$field 素材路径不合法：$path")
        }
        if (!IMAGE_EXT_RE.containsMatchIn(path)) {
            throw CardPackageException("$field 仅支持 png / jpg / jpeg / webp 素材：$path")
        }
    }

    private fun normalizeElement(el: CardElement): CardElement = el.copy(
        type = el.type.trim().lowercase(),
        text = el.text.take(200),
        icon = el.icon.trim().lowercase().take(30),
        src = el.src.trim(),
        fit = el.fit.trim().lowercase().ifEmpty { "cover" },
        align = el.align.trim().lowercase().ifEmpty { "start" },
        valign = el.valign.trim().lowercase().ifEmpty { "center" },
        size = el.size.coerceIn(0f, 96f),
        width = el.width.coerceIn(0f, 400f),
        fontWeight = if (el.fontWeight == 0) 0 else el.fontWeight.coerceIn(100, 900),
        color = el.color.trim(),
        background = el.background.map { it.trim() }.filter { it.isNotEmpty() }.take(2),
        radius = el.radius?.coerceIn(0f, 48f),
        padding = el.padding.coerceIn(0f, 32f),
        gap = el.gap.coerceIn(0f, 40f),
        weight = el.weight.coerceIn(0f, 5f),
        maxLines = el.maxLines.coerceIn(1, 4),
        value = el.value.take(120),
        min = el.min,
        max = if (el.max > el.min) el.max else el.min + 100f,
        height = el.height.coerceIn(0f, 400f),
        children = el.children.map { normalizeElement(it) },
    )

    /** presetId → 卡片包 id（非卡片包返回空串）。 */
    fun packageIdOf(presetId: String): String =
        if (presetId.startsWith(PRESET_PREFIX)) presetId.removePrefix(PRESET_PREFIX) else presetId

    fun presetIdOf(packageId: String): String = PRESET_PREFIX + packageId
}