package cn.stickykee.nativeapp.common.theme

/**
 * 在线主题目录的纯逻辑层（要求③：推荐排序 / 目录合并 / 校验）：
 * 不依赖网络与平台，全部可单测。OnlineThemeRepository 负责 IO，这里只做「输入 → 输出」。
 *
 * 小米主题商店的排序口径：综合推荐（编辑推荐 hot × 评分 × 下载热度 × 新鲜度）、
 * 最热（下载量）、最新（上架时间）、好评（评分）。同分时用 id 稳定排序，避免列表抖动。
 */
object OnlineThemeCatalog {

    /**
     * 已下线主题 id：v1 静态臻选套已被 v2 动态套 / 基础色板取代。
     * 即便旧在线目录缓存或旧安装包仍携带这些 id，商店也不再列出（本地数据不删除，仅隐藏）。
     */
    private val RETIRED_IDS = setOf(
        // 原内置 v1 静态套
        "builtin-aurora", "builtin-paper", "builtin-grid", "builtin-dusk", "builtin-waves",
        // 原在线目录同名套
        "aurora-night", "paper-morning", "grid-tech", "dusk-warm", "waves-ocean",
    )

    /** 是否已下线（旧缓存 / 旧安装包携带也不再在商店列出）。 */
    fun isRetired(id: String): Boolean = id in RETIRED_IDS

    /**
     * 合并内置目录 / 在线目录 / 本地自定义：以 id 去重，优先级
     * 自定义（用户自己的）> 在线（含最新元数据）> 内置（离线兜底）。
     * 保证「离线也能用全部内置主题、在线时同一 id 显示下载量/评分/更新提示」。
     */
    fun merge(
        builtIn: List<ThemeSpec>,
        online: List<ThemeSpec>,
        custom: List<ThemeSpec>,
    ): List<ThemeSpec> {
        val byId = LinkedHashMap<String, ThemeSpec>()
        builtIn.filterNot { it.id in RETIRED_IDS }.forEach { byId[it.id] = it.normalized() }
        online.filterNot { it.id in RETIRED_IDS }.forEach { byId[it.id] = it.normalized() }
        custom.filterNot { it.id in RETIRED_IDS }.forEach { spec ->
            val c = spec.normalized()
            // 自定义主题优先（用户可编辑字段胜出），但商店元数据从在线/内置同 id 版本继承，
            // 否则「改名/自定义」会让下载量、评分、上架时间清零，推荐排序与「最新」失真。
            val base = byId[c.id]
            byId[c.id] = if (base == null) c else c.withMetadataFrom(base)
        }
        return byId.values.toList()
    }

    /** 仅补齐「自身缺失」的商店元数据；用户可编辑字段（配色/图标/字体…）不动 */
    private fun ThemeSpec.withMetadataFrom(base: ThemeSpec): ThemeSpec = copy(
        author = author.ifBlank { base.author },
        summary = summary.ifBlank { base.summary },
        tags = tags.ifEmpty { base.tags },
        downloads = if (downloads > 0) downloads else base.downloads,
        rating = if (rating > 0) rating else base.rating,
        updatedAt = updatedAt.ifBlank { base.updatedAt },
        cover = cover.ifBlank { base.cover },
        previews = previews.ifEmpty { base.previews },
        sizeBytes = if (sizeBytes > 0) sizeBytes else base.sizeBytes,
        checksum = checksum.ifBlank { base.checksum },
        downloadUrl = downloadUrl.ifBlank { base.downloadUrl },
        hot = hot || base.hot,
    )

    /**
     * 推荐排序：按 [sort] 维度排序，同值用 id 稳定兜底。
     * 综合推荐分 = hot 加权 + 评分归一 + 下载量对数归一 + 新鲜度，已应用主题不特意置顶
     * （小米商店「使用中」在条目上标注而非强行置顶，避免用户找不到新主题）。
     */
    fun rank(themes: List<ThemeSpec>, sort: String = ThemeManifest.Rank.KEY_HOT): List<ThemeSpec> {
        val maxDl = themes.maxOfOrNull { it.downloads }?.coerceAtLeast(1L) ?: 1L
        return themes.sortedWith(
            compareByDescending<ThemeSpec> { score(it, sort, maxDl) }
                .thenBy { it.id }
        )
    }

    private fun score(spec: ThemeSpec, sort: String, maxDl: Long): Double = when (sort) {
        ThemeManifest.Rank.KEY_DOWNLOADS -> spec.downloads.toDouble()
        ThemeManifest.Rank.KEY_RATING -> spec.rating
        ThemeManifest.Rank.KEY_LATEST -> dateScore(spec.updatedAt)
        else -> {
            // 综合推荐：hot 是编辑推荐的强信号（+40），其余按归一权重叠加
            val hot = if (spec.hot) 40.0 else 0.0
            val rating = spec.rating.coerceIn(0.0, 5.0) * 6.0          // 0..30
            val dl = kotlin.math.ln(1.0 + spec.downloads) / kotlin.math.ln(1.0 + maxDl) * 20.0 // 0..20
            val fresh = dateScore(spec.updatedAt) / 1e13 * 10.0         // 0..10
            hot + rating + dl + fresh
        }
    }

    /** yyyy-MM-dd / ISO 时间 → 可比较的数值（无日期返回 0，不影响其余排序） */
    private fun dateScore(raw: String): Double {
        if (raw.isBlank()) return 0.0
        val digits = raw.filter { it.isDigit() }.take(14).padEnd(14, '0')
        return digits.toDoubleOrNull() ?: 0.0
    }

    /** 分类筛选 + 关键词检索（在已排序结果上过滤，保持排序不变） */
    fun filter(themes: List<ThemeSpec>, query: String, category: String?): List<ThemeSpec> {
        val scoped = if (category.isNullOrBlank()) themes else themes.filter { it.category == category }
        val q = query.trim()
        if (q.isEmpty()) return scoped
        return scoped.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.author.contains(q, ignoreCase = true) ||
                it.category.contains(q, ignoreCase = true) ||
                it.summary.contains(q, ignoreCase = true) ||
                it.tags.any { tag -> tag.contains(q, ignoreCase = true) }
        }
    }

    /**
     * 有可用更新的主题：仅统计「已安装过」的 id（未安装的属于「下载」而非「更新」），
     * 且在线版本 > 已安装版本。
     */
    fun updates(themes: List<ThemeSpec>, installed: Map<String, Int>): List<ThemeSpec> =
        themes.filter { spec ->
            val v = installed[spec.id] ?: return@filter false
            ThemeManifest.hasUpdate(v, spec.version)
        }
}

/**
 * 主题包文本完整性校验（要求③④）：FNV-1a 64 位，纯 Kotlin 实现（commonMain 无 MessageDigest）。
 * 只用于检测传输损坏/缓存截断，不是加密签名；服务端目录 checksum 用同一算法生成。
 */
object ThemeChecksum {
    fun of(text: String): String {
        var hash = 0xcbf29ce484222325UL
        for (b in text.encodeToByteArray()) {
            hash = hash xor b.toUByte().toULong()
            hash *= 0x100000001b3UL
        }
        return hash.toString(16).padStart(16, '0')
    }

    /** 校验：checksum 为空表示不校验（兼容旧包），否则严格比对 */
    fun matches(text: String, expected: String): Boolean =
        expected.isBlank() || of(text).equals(expected.trim(), ignoreCase = true)
}
