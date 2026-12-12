package cn.stickykee.nativeapp.ui.stock

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.io.ByteArrayOutputStream

/**
 * 库存图片：列表缩略与详情预览都走同一个 LRU 缓存，避免同一个 image_path 反复解码驻留。
 */
object StockImageCache {

    private const val MAX_ENTRIES = 60
    private val cache = LinkedHashMap<String, ImageBitmap>()

    fun get(key: String): ImageBitmap? = cache[key]

    fun put(key: String, bitmap: ImageBitmap) {
        if (cache.size >= MAX_ENTRIES) cache.keys.firstOrNull()?.let { cache.remove(it) }
        cache[key] = bitmap
    }
}

/** 上传前本地压缩：最长边 1024、JPEG 0.85（对齐 Web compressImage，服务端上限 8MB）。 */
fun compressStockImage(bytes: ByteArray, maxEdgePx: Int = 1024, quality: Int = 85): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return bytes

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdgePx) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return bytes

    val longest = maxOf(decoded.width, decoded.height)
    val target = minOf(longest, maxEdgePx)
    val bitmap = if (longest == target) decoded else Bitmap.createScaledBitmap(
        decoded,
        if (decoded.width >= decoded.height) target else (decoded.width * target / longest),
        if (decoded.height >= decoded.width) target else (decoded.height * target / longest),
        true,
    )

    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
    return out.toByteArray()
}

/** 解码为不超过 maxEdgePx 的位图（缩略图用小值，避免整图内存驻留）。 */
fun decodeScaled(bytes: ByteArray, maxEdgePx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdgePx) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
    return bitmap?.asImageBitmap()
}

@Composable
private fun stockImageBitmap(api: InventoryApi, path: String, maxEdgePx: Int): ImageBitmap? {
    if (path.isBlank()) return null
    val key = "$path@$maxEdgePx"
    var bitmap by remember(key) { mutableStateOf(StockImageCache.get(key)) }

    LaunchedEffect(key) {
        val cached = StockImageCache.get(key)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        val bytes = runCatching { api.imageBytes(path) }.getOrNull() ?: return@LaunchedEffect
        val decoded = decodeScaled(bytes, maxEdgePx) ?: return@LaunchedEffect
        StockImageCache.put(key, decoded)
        bitmap = decoded
    }

    return bitmap
}

/** 图片占位（无图 / 解码失败），与真图同尺寸，卡片排版不因缺图跳动。 */
@Composable
fun StockImagePlaceholder(size: Dp, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .size(size)
            .background(p.bgGlass2, RoundedCornerShape(DesignTokens.radiusChip)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Image,
            contentDescription = null,
            tint = p.textLow,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
fun StockThumbnail(
    api: InventoryApi,
    path: String,
    size: Dp,
    maxEdgePx: Int = 128,
    modifier: Modifier = Modifier,
) {
    val bitmap = stockImageBitmap(api, path, maxEdgePx)
    val shape = RoundedCornerShape(if (size >= 64.dp) 18.dp else 14.dp)
    if (bitmap == null) {
        StockImagePlaceholder(size, modifier)
    } else {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape),
        )
    }
}
