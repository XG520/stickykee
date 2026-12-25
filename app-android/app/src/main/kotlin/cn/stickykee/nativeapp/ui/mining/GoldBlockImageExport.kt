package cn.stickykee.nativeapp.ui.mining

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.delay

/**
 * 「分析结论」分块导出为图片。
 *
 * 口径：图片就是屏幕上那一块本身——用 [GraphicsLayer] 录制该块的真实绘制内容再回读成位图，
 * 不做二次排版、不重算数据，所以导出图与界面一致（含配色、涨跌红绿、展开状态）。
 *
 * 结构：
 *  1. [BlockCaptureController] 由页面持有，每个块用 [ExportableBlock] 包一层自动登记；
 *  2. 导出时按块回读位图 → 铺页面底色并留白（透明 PNG 在相册/聊天软件里会变黑底）→ 存相册
 *     `Pictures/StickyKee`；
 *  3. 也支持把全部块按页面顺序合成一张长图。
 */

/** 一个已登记的可导出块：标题用于文件名，layer 是该块的绘制图层。 */
internal class BlockImageEntry(
    val key: String,
    val title: String,
    val layer: GraphicsLayer,
) {
    /** 该块的布局高度（px），仅用于弹层里给出尺寸提示。 */
    var heightPx by mutableIntStateOf(0)
}

/** 页面级导出登记表：块自己登记，导出时按登记顺序（即页面从上到下）产出。 */
internal class BlockCaptureController {
    private val entries = mutableStateListOf<BlockImageEntry>()

    val blocks: List<BlockImageEntry> get() = entries.toList()

    val isEmpty: Boolean get() = entries.isEmpty()

    internal fun register(entry: BlockImageEntry) {
        if (entries.none { it.key == entry.key }) entries.add(entry)
    }

    internal fun unregister(entry: BlockImageEntry) {
        entries.removeAll { it.key == entry.key && it.layer === entry.layer }
    }

    /** 回读单块位图；图层尚未绘制或回读失败时返回 null（不抛给 UI）。 */
    suspend fun capture(entry: BlockImageEntry): ImageBitmap? {
        val r = runCatching { entry.layer.toImageBitmap() }
        if (r.isFailure) {
            android.util.Log.e("SkBlockExport", "capture fail ${entry.key} h=${entry.heightPx}", r.exceptionOrNull())
        } else {
            val b = r.getOrNull()
            android.util.Log.i("SkBlockExport", "capture ok ${entry.key} w=${b?.width} h=${b?.height}")
        }
        return r.getOrNull()
    }
}

/** 没有提供控制器时 [ExportableBlock] 退化为普通容器，页面其余功能不受影响。 */
internal val LocalBlockCapture = compositionLocalOf<BlockCaptureController?> { null }

/**
 * 把一块内容登记为「可导出图片」：只多录制一次绘制，不改变布局与交互。
 */
@Composable
internal fun ExportableBlock(
    key: String,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val controller = LocalBlockCapture.current
    if (controller == null) {
        content()
        return
    }
    val layer = rememberGraphicsLayer()
    val entry = remember(key, layer) { BlockImageEntry(key, title, layer) }
    DisposableEffect(entry) {
        controller.register(entry)
        onDispose { controller.unregister(entry) }
    }
    Box(
        modifier = modifier
            .onGloballyPositioned { entry.heightPx = it.size.height }
            .drawWithContent {
                // 先把这一块画进离屏图层，再原样画到屏幕上：屏幕观感不变，图层里留下整块内容。
                layer.record(
                    density = this,
                    layoutDirection = layoutDirection,
                    size = IntSize(size.width.toInt(), size.height.toInt()),
                ) { this@drawWithContent.drawContent() }
                drawLayer(layer)
            },
    ) {
        content()
    }
}

// ---------------------------------------------------------------- 位图合成与保存

/** 导出结果：保存位置与像素尺寸，供 Toast 回显。 */
internal data class BlockImageResult(val path: String, val width: Int, val height: Int)

/**
 * 导出单块图片：回读 → 铺底色留白 → 存相册。
 */
internal suspend fun exportBlockImage(
    context: Context,
    controller: BlockCaptureController,
    entry: BlockImageEntry,
    bgArgb: Int,
    padPx: Int,
    stamp: String,
): BlockImageResult? {
    android.util.Log.i("SkBlockExport", "begin block ${entry.key} ${entry.title}")
    val shot = captureWithRetry(controller, entry)
    android.util.Log.i("SkBlockExport", "shot ${entry.key} = ${shot?.width}x${shot?.height}")
    val src = runCatching { shot?.asAndroidBitmap() }.getOrElse {
        android.util.Log.e("SkBlockExport", "asAndroid ${entry.key} fail", it); return null
    } ?: return null
    if (src.width <= 0 || src.height <= 0) return null
    val flat = runCatching { flattenOnBg(src, bgArgb, padPx) }.getOrElse {
        android.util.Log.e("SkBlockExport", "flatten ${entry.key} fail", it); return null
    }
    val name = blockImageFileName(entry.title, stamp)
    val path = savePngToAlbum(context, name, flat)
    android.util.Log.i("SkBlockExport", "save path=[$path] ${flat.width}x${flat.height}"); return if (path.isBlank()) null else BlockImageResult(path, flat.width, flat.height)
}

/** 导出全部块为一张长图：按页面顺序纵向拼接，块间留白与页面间距一致。 */
internal suspend fun exportAllBlocksImage(
    context: Context,
    controller: BlockCaptureController,
    bgArgb: Int,
    padPx: Int,
    gapPx: Int,
    stamp: String,
): BlockImageResult? {
    val shots = controller.blocks.mapNotNull { entry ->
        captureWithRetry(controller, entry)?.asAndroidBitmap()?.takeIf { it.width > 0 && it.height > 0 }
    }
    if (shots.isEmpty()) return null
    val width = shots.maxOf { it.width } + padPx * 2
    val height = shots.sumOf { it.height } + gapPx * (shots.size - 1) + padPx * 2
    if (width <= 0 || height <= 0) return null
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(bgArgb)
    var y = padPx.toFloat()
    shots.forEachIndexed { index, bitmap ->
        canvas.drawBitmap(bitmap, padPx.toFloat(), y, null)
        y += bitmap.height
        if (index != shots.lastIndex) y += gapPx
    }
    val name = blockImageFileName("全部结论", stamp)
    val path = savePngToAlbum(context, name, out)
    return if (path.isBlank()) null else BlockImageResult(path, out.width, out.height)
}

/** 首帧还没画完时给一两帧余量，再回读一次，避免刚进页面就导出得到空图。 */
internal suspend fun captureWithRetry(
    controller: BlockCaptureController,
    entry: BlockImageEntry,
    attempts: Int = 2,
): ImageBitmap? {
    var shot = controller.capture(entry)
    var left = attempts
    while (shot == null && left > 1) {
        delay(120)
        shot = controller.capture(entry)
        left--
    }
    return shot
}

/** 把位图铺到纯色底上并留边，避免透明底在相册/聊天软件里变成黑底。 */
internal fun flattenOnBg(src: Bitmap, bgArgb: Int, padPx: Int): Bitmap {
    val out = Bitmap.createBitmap(src.width + padPx * 2, src.height + padPx * 2, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(bgArgb)
    canvas.drawBitmap(src, padPx.toFloat(), padPx.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

/** 图片文件名：积存金分析-块名-yyyyMMdd-HHmmss.png（去掉路径非法字符）。 */
internal fun blockImageFileName(title: String, stamp: String): String {
    val safe = title.map { ch ->
        if (ch in "/\\:*?\"<>|" || ch.isWhitespace()) '-' else ch
    }.joinToString("").trim('-').ifBlank { "分析结论" }
    return "积存金分析-$safe-$stamp.png"
}

/**
 * PNG 存到系统相册：Android 10+ 走 MediaStore（Pictures/StickyKee，免存储权限），
 * 低版本落到应用外部图片目录，成功返回可读位置，失败返回空串。
 */
internal fun savePngToAlbum(context: Context, name: String, bitmap: Bitmap): String = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/StickyKee")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            ""
        } else {
            var ok = false
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                    ok = true
                }
            } finally {
                if (!ok) {
                    // 写失败删掉挂起条目，避免相册里留下 0 字节坏图
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
            if (ok) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "相册/Pictures/StickyKee/$name"
            } else {
                ""
            }
        }
    } else {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "StickyKee")
        dir.mkdirs()
        val file = File(dir, name)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        file.absolutePath
    }
} catch (e: Exception) { android.util.Log.e("SkBlockExport", "savePng fail", e)
    ""
}

// ---------------------------------------------------------------- 导出弹层

/**
 * 导出弹层：整份文档 / 全部块长图 / 单块存图，一个入口收拢三种导出。
 */
@Composable
internal fun AnalysisExportSheet(
    controller: BlockCaptureController,
    busy: String,
    onDismiss: () -> Unit,
    onExportDoc: () -> Unit,
    onExportAll: () -> Unit,
    onExportBlock: (BlockImageEntry) -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val blocks = controller.blocks
    val idle = busy.isBlank()
    GlassSheet(title = "导出分析结论", onDismissRequest = onDismiss, scrollableContent = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "图片取自当前屏幕上这一块的绘制内容，配色与数值和界面一致，保存到相册 Pictures/StickyKee。",
                style = t.sub,
                color = p.textLow,
            )
            ExportRow(
                title = "整份文档（Word .docx）",
                subtitle = "全部章节一次性导出，Word / WPS 可直接打开",
                busy = busy == DOC_BUSY,
                enabled = idle,
                action = "导出",
                onClick = onExportDoc,
            )
            ExportRow(
                title = "全部结论（合成一张长图）",
                subtitle = "共 ${blocks.size} 块，按页面顺序纵向拼接",
                busy = busy == ALL_BUSY,
                enabled = idle && blocks.isNotEmpty(),
                action = "存图",
                onClick = onExportAll,
            )
            blocks.forEach { entry ->
                ExportRow(
                    title = entry.title,
                    subtitle = if (entry.heightPx > 0) "单块导出 · 高 ${entry.heightPx}px" else "单块导出",
                    busy = busy == entry.title,
                    enabled = idle,
                    action = "存图",
                    onClick = { onExportBlock(entry) },
                )
            }
            if (blocks.isEmpty()) {
                Text("当前页面还没有可导出的块，等分析结果加载完成后再试。", style = t.sub, color = p.textLow)
            }
        }
    }
}

internal const val DOC_BUSY = "文档"
internal const val ALL_BUSY = "全部结论"

@Composable
private fun ExportRow(
    title: String,
    subtitle: String,
    busy: Boolean,
    enabled: Boolean,
    action: String,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.cardBg.copy(alpha = 0.6f))
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = t.rowTitle, color = p.textHi)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = t.sub, color = p.textLow)
        }
        Spacer(Modifier.width(10.dp))
        if (busy) {
            CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        } else {
            Text(
                action,
                style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                color = if (enabled) p.accentInk else p.textLow,
            )
        }
    }
}
