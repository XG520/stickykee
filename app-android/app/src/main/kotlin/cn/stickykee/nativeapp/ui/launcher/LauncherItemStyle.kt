package cn.stickykee.nativeapp.ui.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.itemKey
import java.io.File

/**
 * 单个桌面元素的自定义外观（对齐小米桌面「长按图标」那套能力）。
 *
 * 只存三样东西，全部按 `itemKey` 归档：
 *  - label：自定义名称（空 = 用默认名称）
 *  - glyph：内置字形 key（见 ThemeGlyphs.ALL，空 = 用默认字形）
 *  - image：用户从相册挑的图片，已拷贝到私有目录（空 = 没用图片）
 *
 * 图片优先于字形：设图片时清字形，选字形时清图片，避免出现「两组覆盖互相打架」。
 * 数据放 SharedPreferences（同步读写、进程重启即恢复），读路径走 Compose 的
 * mutableStateMap，改完当帧生效，不需要重启或重新加载布局。
 */
data class ItemStyle(
    val label: String = "",
    val glyph: String = "",
    val image: String = "",
) {
    val isEmpty: Boolean get() = label.isBlank() && glyph.isBlank() && image.isBlank()
}

object ItemStyleStore {
    private const val FILE = "stickykee_item_style"
    private const val P_LABEL = "l:"
    private const val P_GLYPH = "g:"
    private const val P_IMAGE = "i:"

    private val state = mutableStateMapOf<String, ItemStyle>()
    private val bitmaps = mutableMapOf<String, ImageBitmap>()
    private var ready = false

    /** 首次使用读一次全量（之后读的都是内存态）。 */
    fun ensure(context: Context) {
        if (ready) return
        ready = true
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val acc = HashMap<String, ItemStyle>()
        prefs.all.forEach { (raw, value) ->
            if (value !is String || value.isBlank() || raw.length <= 2) return@forEach
            val key = raw.drop(2)
            val cur = acc[key] ?: ItemStyle()
            acc[key] = when (raw.take(2)) {
                P_LABEL -> cur.copy(label = value)
                P_GLYPH -> cur.copy(glyph = value)
                P_IMAGE -> cur.copy(image = value)
                else -> cur
            }
        }
        state.clear()
        acc.forEach { (k, v) -> if (!v.isEmpty) state[k] = v }
    }

    fun style(key: String): ItemStyle? = state[key]?.takeIf { !it.isEmpty }

    /** 自定义名称（空串 = 没改过）。 */
    fun label(key: String): String = state[key]?.label.orEmpty()

    /** 自定义字形 key（空串 = 没改过）。 */
    fun glyph(key: String): String = state[key]?.glyph.orEmpty()

    /** 自定义图片（已解码并缓存，按文件路径换键）。 */
    fun image(key: String): ImageBitmap? {
        val path = state[key]?.image.orEmpty()
        if (path.isBlank()) return null
        bitmaps[path]?.let { return it }
        val decoded = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        val bmp = decoded.asImageBitmap()
        bitmaps[path] = bmp
        return bmp
    }

    fun styleOf(item: LauncherItem): ItemStyle? = style(itemKey(item))

    fun setLabel(context: Context, key: String, value: String) {
        put(context, key, P_LABEL, value.trim())
    }

    fun setGlyph(context: Context, key: String, glyph: String) {
        // 选字形 = 放弃图片
        val currentImage = state[key]?.image.orEmpty()
        put(context, key, P_GLYPH, glyph)
        if (currentImage.isNotBlank()) put(context, key, P_IMAGE, "")
        clearBitmapOf(key)
    }

    /** 保存相册图片：拷进私有目录再记路径（content:// 授权会失效，不能长期引用）。 */
    fun setImage(context: Context, key: String, uri: Uri): Boolean {
        val path = copyToPrivate(context, key, uri) ?: return false
        put(context, key, P_IMAGE, path)
        // 图片与字形互斥
        if (state[key]?.glyph.orEmpty().isNotBlank()) put(context, key, P_GLYPH, "")
        clearBitmapOf(key)
        return true
    }

    fun reset(context: Context, key: String) {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs.edit().remove(P_LABEL + key).remove(P_GLYPH + key).remove(P_IMAGE + key).apply()
        clearBitmapOf(key)
        state.remove(key)
    }

    /** 只有文字改了、其它保持原样：给「重命名」用，避免顺手把图标重置掉。 */
    fun rename(context: Context, key: String, label: String) = setLabel(context, key, label)

    private fun put(context: Context, key: String, prefix: String, value: String) {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (value.isBlank()) editor.remove(prefix + key) else editor.putString(prefix + key, value)
        editor.apply()

        val cur = state[key] ?: ItemStyle()
        val next = when (prefix) {
            P_LABEL -> cur.copy(label = if (value.isBlank()) "" else value)
            P_GLYPH -> cur.copy(glyph = value)
            P_IMAGE -> cur.copy(image = value)
            else -> cur
        }
        if (next.isEmpty) state.remove(key) else state[key] = next
    }

    private fun clearBitmapOf(key: String) {
        val path = state[key]?.image.orEmpty()
        if (path.isNotBlank()) bitmaps.remove(path)
    }

    private fun copyToPrivate(context: Context, key: String, uri: Uri): String? {
        val dir = File(context.filesDir, "item-icons").apply { mkdirs() }
        val name = key.hashCode().toUInt().toString(16) + ".img"
        val out = File(dir, name)
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            out.absolutePath
        }.getOrNull()
    }
}
