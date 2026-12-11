package cn.stickykee.nativeapp.ui.theme

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
import java.io.File

/**
 * 主题资源缓存（要求④：主题缓存 + 资源预加载，保证切换流畅无卡顿）。
 *
 * 两级缓存：
 *  - 磁盘：`cacheDir/themes/` 存下载的主题壁纸/预览图原始字节，按内容 hash 命名（防路径穿越）；
 *  - 内存：LRU 保存已解码 [ImageBitmap]，避免每次重组/切页重复解码大图。
 *
 * 预加载时机：主题应用前（[preloadWallpaper]）把壁纸解码好写入 [ThemeRuntime.setWallpaperBitmap]，
 * 组合期只做一次 drawImage，切换过程无 IO、无解码、无卡顿。preset / none 主题直接清空位图。
 */
class ThemeResourceCache(context: Context) {

    private val dir = File(context.cacheDir, "themes").apply { mkdirs() }
    private val memory = object : LinkedHashMap<String, ImageBitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > MAX_MEMORY_ENTRIES
    }

    /** 稳定文件名：只取 [key] 的 hashCode，绝不把外部路径当文件名（见《规范》§3.4） */
    private fun fileOf(key: String): File = File(dir, "asset_" + key.hashCode().toString() + ".bin")

    fun readBytes(key: String): ByteArray? = fileOf(key).takeIf { it.exists() }?.readBytes()

    fun writeBytes(key: String, bytes: ByteArray) {
        runCatching { fileOf(key).writeBytes(bytes) }
    }

    fun remove(key: String) {
        memory.remove(key)
        runCatching { fileOf(key).delete() }
    }

    fun clear() {
        memory.clear()
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    /** 已缓存且已解码的位图（预加载命中，零 IO） */
    fun cachedBitmap(key: String): ImageBitmap? = memory[key]

    /** 解码并缓存；字节非法时返回 null（上层回退 preset/配色渐变，绝不崩） */
    fun decodeAndCache(key: String, bytes: ByteArray): ImageBitmap? {
        memory[key]?.let { return it }
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            ?: return null
        val image = bitmap.asImageBitmap()
        memory[key] = image
        writeBytes(key, bytes)
        return image
    }

    /**
     * 预加载当前生效主题的壁纸：
     *  - none / preset → 清位图（绘制走程序化 preset，无需任何资源）；
     *  - image → 优先内存 → 磁盘 → 网络下载后解码；
     * 下载由 [fetch] 提供（可为 null，离线时只用缓存）。
     * 返回是否成功装载位图，供上层决定是否需要提示。
     */
    suspend fun preloadWallpaper(
        wp: WallpaperView,
        fetch: (suspend (String) -> ByteArray)? = null,
    ): Boolean {
        if (!wp.isImage) {
            ThemeRuntime.setWallpaperBitmap(null)
            return true
        }
        val key = wp.ref
        cachedBitmap(key)?.let { ThemeRuntime.setWallpaperBitmap(it); return true }
        readBytes(key)?.let { bytes ->
            decodeAndCache(key, bytes)?.let { ThemeRuntime.setWallpaperBitmap(it); return true }
        }
        if (fetch == null) {
            ThemeRuntime.setWallpaperBitmap(null)
            return false
        }
        val bytes = runCatching { fetch(key) }.getOrNull() ?: run {
            ThemeRuntime.setWallpaperBitmap(null)
            return false
        }
        val image = decodeAndCache(key, bytes)
        ThemeRuntime.setWallpaperBitmap(image)
        return image != null
    }

    /** 预热一批主题的资源（商店打开时后台执行，避免点「应用」时才开始下载） */
    suspend fun warmUp(
        specs: List<cn.stickykee.nativeapp.common.theme.ThemeSpec>,
        fetch: suspend (String) -> ByteArray,
    ) {
        specs.take(PRELOAD_LIMIT).forEach { spec ->
            val ref = spec.wallpaper.ref
            if (spec.wallpaper.mode == WallpaperSpec.MODE_IMAGE && ref.isNotBlank() &&
                readBytes(ref) == null
            ) {
                runCatching { writeBytes(ref, fetch(ref)) }
            }
        }
    }

    private companion object {
        const val MAX_MEMORY_ENTRIES = 8
        const val PRELOAD_LIMIT = 6
    }
}
