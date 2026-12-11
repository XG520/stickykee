package cn.stickykee.nativeapp.common.theme

/**
 * 主题包结构定义与资源命名规则（要求①的代码化单一事实来源）。
 *
 * 参照小米桌面 / HyperOS `.mtz` 主题包的「清单 + 分目录资源」结构，收敛为本应用的
 * `.theme.zip`：包内必须含根级 [ENTRY]，资源按目录分类，文件名遵守 [RESOURCE_NAME_PATTERN]。
 * 纯 JSON 主题包（`.theme.json`）等价于「只有清单、没有资源目录」的轻量包，用于纯配色主题。
 *
 * 文档与校验规则见《主题系统开发规范.md》§2/§3；新增模块接入见《主题开发接入指南.md》。
 * 本对象只放常量与纯函数（commonMain，无平台依赖），服务端在线目录与客户端解析器共用同一套口径。
 */
object ThemeManifest {

    /** 当前主题规范版本：新增「必填字段 / 不兼容变更」时 +1；仅加可选字段不改变此值 */
    const val SPEC_VERSION = 1

    /** 清单入口文件名（zip 包内根级；纯 JSON 包即该文件本身） */
    const val ENTRY = "theme.json"

    // ---- 包内目录（资源命名规则的路径部分）----
    const val DIR_WALLPAPER = "wallpaper/"
    const val DIR_ICONS = "icons/"
    const val DIR_WIDGETS = "widgets/"
    const val DIR_PREVIEW = "preview/"
    const val DIR_FONTS = "fonts/"

    /** 各目录允许的资源扩展名（小写），防止把可执行文件塞进主题包 */
    val RESOURCE_EXTS = listOf("webp", "png", "jpg", "jpeg", "svg", "json", "ttf", "otf")

    /** 壁纸固定槽位名（对齐小米主题 home/lock 双壁纸；本应用只用 home） */
    const val WALLPAPER_HOME = "home"
    const val COVER_NAME = "cover"

    /** 主题包文件后缀：`.theme.json` / `.theme.zip` / 通用 `.json` / `.zip` */
    val PACKAGE_SUFFIXES = listOf(".theme.json", ".theme.zip", ".json", ".zip")

    /**
     * 资源名规则：`[a-z0-9][a-z0-9_-]{0,47}` + 允许的扩展名，不含路径分隔符。
     * 同时禁止 `.` 开头 / 含 `..` / 绝对路径 —— 防 zip-slip 路径穿越（见《规范》§3.4）。
     */
    private val RESOURCE_BASENAME = Regex("^[a-z0-9][a-z0-9_-]{0,47}\\.(webp|png|jpg|jpeg|svg|json|ttf|otf)$")

    /** 校验单个资源文件名（不含目录），目录由 [isValidResourcePath] 单独校验 */
    fun isValidResourceName(name: String): Boolean = RESOURCE_BASENAME.matches(name.trim())

    /** 校验包内相对路径：必须是白名单目录下的合法资源名 */
    fun isValidResourcePath(path: String): Boolean {
        val p = path.trim().replace('\\', '/')
        if (p.startsWith("/") || p.contains("..") || p.contains(":")) return false
        val dirs = listOf(DIR_WALLPAPER, DIR_ICONS, DIR_WIDGETS, DIR_PREVIEW, DIR_FONTS)
        val dir = dirs.firstOrNull { p.startsWith(it) } ?: return false
        val base = p.removePrefix(dir)
        // 资源允许一层子目录（如 icons/adaptive/），但 basename 必须合法
        return base.isNotEmpty() && !base.contains("//") && isValidResourceName(base.substringAfterLast('/'))
    }

    /** 从任意文件名/URL 判断是否为可导入的主题包 */
    fun isPackageFile(nameOrUrl: String): Boolean {
        val lower = nameOrUrl.trim().lowercase()
        return PACKAGE_SUFFIXES.any { lower.endsWith(it) } || lower.endsWith(ENTRY)
    }

    /** 商店推荐排序维度（要求③）：与 ThemeCatalog.rank() 的权重口径一致 */
    object Rank {
        const val KEY_HOT = "hot"           // 综合推荐：hot + 评分 + 下载量加权
        const val KEY_DOWNLOADS = "downloads" // 最热
        const val KEY_LATEST = "latest"     // 最新上架（updatedAt 倒序）
        const val KEY_RATING = "rating"     // 好评
        val KEYS = listOf(KEY_HOT, KEY_DOWNLOADS, KEY_LATEST, KEY_RATING)
    }

    /** 版本管理：判断服务端目录版本是否高于本地已安装版本（要求③的「更新」） */
    fun hasUpdate(installedVersion: Int, remoteVersion: Int): Boolean = remoteVersion > installedVersion
}
