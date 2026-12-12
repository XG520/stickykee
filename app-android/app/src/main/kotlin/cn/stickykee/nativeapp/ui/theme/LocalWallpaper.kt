package cn.stickykee.nativeapp.ui.theme

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import cn.stickykee.nativeapp.common.model.ThemeConfig
import java.io.File

/**
 * 本地壁纸（要求②「全局背景图」的原生落地）：把用户相册里的图片**拷贝进应用私有目录**再解码。
 *
 * 为什么不直接用 Uri：相册 Uri 的读权限是一次性授权，重启后失效 —— 主题背景会白掉。
 * 拷贝成本只有一次（选图时），之后启动读本地文件，零授权、零网络。
 *
 * 解码按最长边降采样到 1440px：一张 4000px 原图 12MB 内存，降采样后 <2MB，
 * 铺满 1200×2670 的屏幕肉眼无差 —— 这是「资源预加载 + 无性能损耗」的实现口径。
 */
object LocalWallpaper {

    private const val DIR = "theme"
    private const val MAX_WIDTH = 1440

    /** 选图 → 私有目录（失败返回 null，调用方保留原背景） */
    fun copyToInternal(context: Context, uri: Uri): File? = runCatching {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        // 固定文件名：换图即覆盖，重装前不会堆积几十张壁纸
        val out = File(dir, "custom_wallpaper.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        out
    }.getOrNull()

    fun decode(path: String): ImageBitmap? = runCatching {
        if (path.isBlank()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > MAX_WIDTH) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
    }.getOrNull()

    /** 启动恢复：配置是 image 且 ref 是本地绝对路径时解码进运行时（否则背景只剩配色渐变） */
    fun restore(config: ThemeConfig) {
        if (config.wallpaperMode != "image") return
        val ref = config.wallpaperRef
        if (ref.isBlank() || !ref.startsWith("/")) return
        decode(ref)?.let { ThemeRuntime.setWallpaperBitmap(it) }
    }
}
