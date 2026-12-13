package cn.stickykee.nativeapp.ui.theme

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * 内置动态壁纸的素材位图缓存。
 *
 * 素材由生成式工具出图后压缩进 `assets/wallpaper/wp_<preset>.jpg`（离线可用，不请求网络）：
 * 底图承担自然形态与光影，程序层只负责前景动效（花瓣雨、星点、光斑、光带呼吸等）。
 *
 * 两级策略：
 *  - 内存：LRU 只留最近用过的几张（单张 720×1440 ≈ 4MB，避免 8 张常驻占内存）；
 *  - 解码失败或缺图返回 null，上层自动回退纯程序化绘制，绝不出现空白或崩溃。
 */
internal object WallpaperAssets {

    private val memory = object : LinkedHashMap<String, ImageBitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > MAX_ENTRIES
    }

    /** 取某个 preset 的素材底图；未内置或缺图时返回 null（回退程序绘制） */
    fun get(context: Context, preset: String): ImageBitmap? {
        memory[preset]?.let { return it }
        val bytes = runCatching {
            context.assets.open("wallpaper/wp_$preset.jpg").use { it.readBytes() }
        }.getOrNull() ?: return null
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            ?: return null
        val image = bitmap.asImageBitmap()
        memory[preset] = image
        return image
    }

    /** 已缓存且已解码的位图 */
    fun cached(preset: String): ImageBitmap? = memory[preset]

    /** 清掉内存缓存（切主题/回收时调用） */
    fun clear() = memory.clear()

    private const val MAX_ENTRIES = 4
}

/**
 * 以 cover 方式铺满当前绘制区：按图片比例放大到完全覆盖，居中裁切。
 * [pulse] 是 1 附近的呼吸缩放系数（1.00–1.03），让底图有极轻微的视差呼吸。
 */
internal fun DrawScope.drawAssetCover(bitmap: ImageBitmap, pulse: Float = 1f, alpha: Float = 1f) {
    val sw = size.width
    val sh = size.height
    val bw = bitmap.width.toFloat()
    val bh = bitmap.height.toFloat()
    val baseScale = maxOf(sw / bw, sh / bh) * pulse
    val dw = bw * baseScale
    val dh = bh * baseScale
    val dx = (sw - dw) / 2f
    val dy = (sh - dh) / 2f
    drawImage(
        image = bitmap,
        dstOffset = IntOffset(dx.toInt(), dy.toInt()),
        dstSize = IntSize(dw.toInt(), dh.toInt()),
        alpha = alpha,
    )
}
