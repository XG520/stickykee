package cn.stickykee.nativeapp.ui.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import cn.stickykee.nativeapp.common.api.ApiClient
import com.amap.api.maps.model.BitmapDescriptor
import com.amap.api.maps.model.BitmapDescriptorFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 地图标记图标工厂：把用户头像/HA 实体图片裁成圆形「定位气泡」，
 * 并按在家/离家给描边色；无头像时用名称首字兜底。
 *
 * 家与其他 zone、轨迹起终点也在这里统一生成，保证地图视觉同源。
 * BitmapDescriptor 生成成本较高（位图 + 高德包装），故按 key 做有界 LRU 缓存。
 */
object MapMarkerIcons {

    private const val CACHE_MAX = 64
    private const val MARKER_DP = 44f
    private const val BORDER_DP = 3f

    private val cache = LinkedHashMap<String, BitmapDescriptor>(16, 0.75f)

    private val colorHome = Color.parseColor("#22C55E")
    private val colorAway = Color.parseColor("#94A3B8")
    private val colorHomeZone = Color.parseColor("#F59E0B")
    private val colorZone = Color.parseColor("#38BDF8")

    private fun density(): Float = android.content.res.Resources.getSystem().displayMetrics.density
    private fun dp(v: Float): Float = v * density()

    private fun get(key: String, build: () -> Bitmap): BitmapDescriptor {
        synchronized(cache) { cache[key]?.let { return it } }
        val descriptor = BitmapDescriptorFactory.fromBitmap(build())
        synchronized(cache) {
            cache[key] = descriptor
            if (cache.size > CACHE_MAX) cache.entries.firstOrNull()?.let { cache.remove(it.key) }
        }
        return descriptor
    }

    /** 人员标记：头像优先，其次首字；描边色表达在家/离家。 */
    fun person(name: String, home: Boolean, avatarKey: String = "", bitmap: Bitmap? = null): BitmapDescriptor =
        get("p|$name|$home|$avatarKey|${bitmap != null}") {
            bubble(
                borderColor = if (home) colorHome else colorAway,
                bitmap = bitmap,
                label = firstLabel(name),
                fill = if (home) Color.parseColor("#E8F7EE") else Color.parseColor("#EEF2F7"),
            )
        }

    /** 家（zone.home）标记：橙色圆 + 「家」。 */
    fun homeZone(): BitmapDescriptor = get("home") {
        bubble(borderColor = colorHomeZone, bitmap = null, label = "家", fill = colorHomeZone, whiteLabel = true)
    }

    /** 其他 zone：蓝色圆 + 名称首字。 */
    fun zone(name: String): BitmapDescriptor = get("z|$name") {
        bubble(borderColor = colorZone, bitmap = null, label = firstLabel(name), fill = colorZone, whiteLabel = true)
    }

    /** 轨迹起终点：起点绿、终点红的小圆点。 */
    fun trackEnd(start: Boolean): BitmapDescriptor = get(if (start) "ts" else "te") {
        val px = dp(MARKER_DP * 0.55f).toInt().coerceAtLeast(12)
        val bm = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        val r = px / 2f
        c.drawCircle(r, r, r - dp(1.5f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        c.drawCircle(r, r, r - dp(BORDER_DP), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (start) colorHome else Color.parseColor("#EF4444")
        })
        bm
    }

    /** 首字：中文/英文取第一个可见字符，空名兜底「人」。 */
    fun firstLabel(name: String): String {
        val s = name.trim()
        if (s.isEmpty()) return "人"
        return s.substring(0, 1).uppercase()
    }

    private fun bubble(
        borderColor: Int,
        bitmap: Bitmap?,
        label: String,
        fill: Int,
        whiteLabel: Boolean = false,
    ): Bitmap {
        val px = dp(MARKER_DP).toInt().coerceAtLeast(36)
        val bm = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        val r = px / 2f - dp(1.5f)
        val cx = px / 2f
        // 白底 + 状态色描边
        c.drawCircle(cx, cx, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        c.drawCircle(cx, cx, r - dp(BORDER_DP), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill })
        val inner = r - dp(BORDER_DP)
        if (bitmap != null) {
            val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            // 中心裁剪：把原图等比缩放到覆盖内圆，再平移到中心
            val scale = (inner * 2) / minOf(bitmap.width, bitmap.height).toFloat()
            val m = Matrix().apply {
                setScale(scale, scale)
                postTranslate(cx - bitmap.width * scale / 2, cx - bitmap.height * scale / 2)
            }
            shader.setLocalMatrix(m)
            c.drawCircle(cx, cx, inner, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.shader = shader
            })
        } else {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (whiteLabel) Color.WHITE else borderColor
                textSize = dp(18f)
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            val fm = textPaint.fontMetrics
            c.drawText(label, cx, cx - (fm.ascent + fm.descent) / 2, textPaint)
        }
        // 外圈描边压在最上层，保证头像边缘干净
        c.drawCircle(cx, cx, r - dp(BORDER_DP / 2), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(BORDER_DP)
            color = borderColor
        })
        return bm
    }

    /**
     * 从后端图片代理加载 HA entity_picture（`/instances/{id}/picture?entity=...`）。
     * 走 IO 线程 + 连接/读取超时，失败静默返回 null 由首字兜底；token 走 ApiClient 同一份。
     */
    suspend fun loadEntityPicture(
        api: ApiClient,
        instanceId: Long,
        entityId: String,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (instanceId <= 0L || entityId.isEmpty()) return@withContext null
        runCatching {
            val url = URL(api.httpUrl("instances/$instanceId/picture", mapOf("entity" to entityId)))
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                api.token?.let { setRequestProperty("Authorization", "Bearer $it") }
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) null
                else conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
