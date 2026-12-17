package cn.stickykee.nativeapp.ui.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import cn.stickykee.nativeapp.common.card.CardPackageException
import cn.stickykee.nativeapp.common.card.CardPackageParser
import cn.stickykee.nativeapp.common.card.CardPackageSpec
import cn.stickykee.nativeapp.common.card.assetRefs
import java.io.File

/**
 * 卡片包运行时注册表（对应小米「主题/组件包」思路）：
 *  - 内置包：assets 的 cards 目录下 `.card.json`（随 APK 预置，可被导入的同 id 包覆盖/升级）；
 *  - 导入包：filesDir/card_plugins/<id>.json（主题商店/卡片集成中心导入，无需重新编译 APK）；
 *  - 数据用 Compose snapshot state 暴露，导入/删除后添加面板与桌面即时刷新。
 */
object CardPluginRegistry {
    private const val TAG = "CardPluginRegistry"
    private const val ASSET_DIR = "cards"
    private const val STORE_DIR = "card_plugins"

    private var appContext: Context? = null
    private var initialized = false

    private val _packages = mutableStateListOf<CardPackageSpec>()
    private val _importedIds = mutableStateListOf<String>()

    /** 递增修订号；组合读取后可在导入/删除时触发重算。 */
    var revision by mutableIntStateOf(0)
        private set

    fun init(context: Context) {
        val app = context.applicationContext
        if (initialized && appContext === app) return
        appContext = app
        reload()
        initialized = true
    }

    private fun ensureInit() {
        if (!initialized) appContext?.let { reload().also { initialized = true } }
    }

    /** 当前已加载卡片包（读取 revision 以订阅 Compose 重组）。 */
    fun packages(): List<CardPackageSpec> {
        ensureInit()
        revision
        return _packages.toList()
    }

    fun find(packageId: String): CardPackageSpec? {
        ensureInit()
        revision
        return _packages.firstOrNull { it.id == packageId }
    }

    /** 按桌面 presetId（ext:<id>）取卡片包；非卡片包返回 null。 */
    fun specForPreset(presetId: String): CardPackageSpec? {
        if (!presetId.startsWith(CardPackageParser.PRESET_PREFIX)) return null
        return find(CardPackageParser.packageIdOf(presetId))
    }

    fun isImported(packageId: String): Boolean {
        ensureInit()
        revision
        return packageId in _importedIds
    }

    /** 导入一份 JSON 卡片包（校验通过后写入 filesDir，覆盖同 id 旧版本）。
     *  [assets] 为包内 assets/ 目录的素材（键为相对 assets 的路径，如 bg.png）；引用的素材必须随包提供或已存在。 */
    fun import(text: String, assets: Map<String, ByteArray> = emptyMap()): CardPackageSpec {
        ensureInit()
        val spec = CardPackageParser.parse(text)
        val dir = storeDir() ?: throw CardPackageException("应用存储不可用")
        dir.mkdirs()
        // 校验素材引用：本次传入或上次导入已落盘均可；替换素材时整目录重写，避免旧图残留。
        val missing = spec.assetRefs().filter { ref ->
            assets[ref] == null && assetFile(spec.id, ref)?.isFile != true
        }
        if (missing.isNotEmpty()) {
            throw CardPackageException("缺少素材：${missing.joinToString("、")}（请放入 zip 的 assets/ 目录）")
        }
        if (assets.isNotEmpty()) {
            var total = 0L
            assets.forEach { (rel, bytes) ->
                val safe = safeAssetFile(spec.id, rel) ?: throw CardPackageException("素材路径不合法：$rel")
                if (bytes.isEmpty()) throw CardPackageException("素材为空：$rel")
                if (bytes.size > 4 * 1024 * 1024) throw CardPackageException("单个素材不能超过 4MB：$rel")
                total += bytes.size
                if (total > 24 * 1024 * 1024) throw CardPackageException("卡片包素材总大小不能超过 24MB")
                safe.parentFile?.mkdirs()
                safe.writeBytes(bytes)
            }
        }
        val file = File(dir, "${spec.id}.json")
        file.writeText(CardPackageParser.encode(spec), Charsets.UTF_8)
        reload()
        revision++
        return spec
    }

    /** 删除已导入的卡片包；若同 id 有内置包则回退为内置版本。 */
    fun remove(packageId: String): Boolean {
        ensureInit()
        val dir = storeDir() ?: return false
        val file = File(dir, "${packageId}.json")
        if (!file.exists()) return false
        val ok = file.delete()
        if (ok) {
            runCatching { File(dir, packageId).deleteRecursively() }
            reload()
            revision++
        }
        return ok
    }

    /** 读取包内素材文件（相对 assets 目录）；路径非法或不存在返回 null。 */
    fun assetFile(packageId: String, relPath: String): File? = safeAssetFile(packageId, relPath)

    private fun safeAssetFile(packageId: String, relPath: String): File? {
        val rel = relPath.trim().replace('\\', '/')
        if (rel.isEmpty() || rel.startsWith("/") || rel.contains("..") || rel.contains("//")) return null
        if (!Regex("^[A-Za-z0-9_][A-Za-z0-9_./-]{0,119}$").matches(rel)) return null
        val base = File(File(storeDir() ?: return null, packageId), "assets").canonicalFile
        val target = File(base, rel).canonicalFile
        return if (target.path.startsWith(base.path + File.separator)) target else null
    }

    private fun storeDir(): File? = appContext?.filesDir?.let { File(it, STORE_DIR) }

    private fun reload() {
        val merged = LinkedHashMap<String, CardPackageSpec>()
        val bundled = loadBundled()
        bundled.forEach { merged[it.id] = it }
        val imported = LinkedHashMap<String, CardPackageSpec>()
        loadImported().forEach {
            merged[it.id] = it
            imported[it.id] = it
        }
        _packages.clear()
        _packages.addAll(merged.values)
        _importedIds.clear()
        _importedIds.addAll(imported.keys)
        CardAssetCache.clear()
    }

    private fun loadBundled(): List<CardPackageSpec> {
        val ctx = appContext ?: return emptyList()
        val names = runCatching { ctx.assets.list(ASSET_DIR)?.toList().orEmpty() }
            .getOrElse { emptyList() }
        return names.filter { it.endsWith(".json", ignoreCase = true) }
            .sorted()
            .mapNotNull { name ->
                runCatching {
                    ctx.assets.open("$ASSET_DIR/$name").use { it.readBytes().decodeToString() }
                        .let(CardPackageParser::parse)
                }.onFailure { Log.w(TAG, "内置卡片包 $name 解析失败: ${it.message}") }.getOrNull()
            }
    }

    private fun loadImported(): List<CardPackageSpec> {
        val dir = storeDir() ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
            .sortedBy { it.name }
            .mapNotNull { f ->
                runCatching {
                    CardPackageParser.parse(f.readText(Charsets.UTF_8))
                }.onFailure { Log.w(TAG, "已导入卡片包 ${f.name} 解析失败: ${it.message}") }.getOrNull()
            }
    }
}

/** 卡片包素材解码缓存（按包 id + 相对路径；导入/删除时清空，最多常驻 12 张）。 */
object CardAssetCache {
    private val cache = LruCache<String, ImageBitmap>(12)

    fun load(packageId: String, path: String): ImageBitmap? {
        val rel = path.trim()
        if (rel.isEmpty()) return null
        val key = "$packageId::$rel"
        cache.get(key)?.let { return it }
        val file = CardPluginRegistry.assetFile(packageId, rel) ?: return null
        if (!file.isFile) return null
        val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        val image = bmp.asImageBitmap()
        cache.put(key, image)
        return image
    }

    fun clear() = cache.evictAll()
}