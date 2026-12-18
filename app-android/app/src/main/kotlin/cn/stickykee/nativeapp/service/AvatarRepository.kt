package cn.stickykee.nativeapp.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.UserApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 头像资料缓存：登录后拉一次 [UserApi.profiles]，建立 username → avatar(data URL) 映射，
 * 供聊天 / 会话列表 / 设置页共享；服务端广播 reload(avatar) 时重新拉取。
 * 自己的头像也走这份缓存（上传成功后写入），保证本机即时生效。
 */
object AvatarRepository {
    private val _avatars = MutableStateFlow<Map<String, String>>(emptyMap())
    val avatars: StateFlow<Map<String, String>> = _avatars.asStateFlow()

    /** username → 完整资料（含关联实体），供「实体 → 头像」反查。 */
    private val _profiles = MutableStateFlow<Map<String, UserApi.UserProfile>>(emptyMap())

    private var api: ApiClient? = null
    @Volatile private var instanceId: Long = 1L

    fun attach(api: ApiClient) { this.api = api }

    /** 当前 HA 实例 id，用于加载实体头像（entity_picture 代理）。 */
    fun setInstanceId(id: Long) {
        if (id > 0L) instanceId = id
    }

    /** 拉取全量资料并刷新缓存；失败静默保留旧值。 */
    suspend fun load() {
        val a = api ?: return
        runCatching { UserApi(a).profiles() }
            .onSuccess { list ->
                _profiles.value = list.associateBy { it.username }
                _avatars.value = list.associate { it.username to it.avatar }
            }
    }

    /**
     * 实体关联头像：用户在设置里把某个 device_tracker/person 实体关联到账号后，
     * 地图标记优先展示其自定义头像（对齐 Web 端 avatarForEntity）。
     */
    fun avatarForEntity(entityId: String): String {
        if (entityId.isEmpty()) return ""
        return _profiles.value.values.firstOrNull { entityId in it.entities }?.avatar.orEmpty()
    }

    /** 返回某个账号关联的 HA 实体 ID，供聊天头像在缺少自定义头像时回退到实体头像。 */
    fun entitiesFor(username: String): List<String> {
        if (username.isEmpty()) return emptyList()
        return _profiles.value[username]?.entities.orEmpty()
    }

    /** 写入/更新单个用户头像（上传成功、收到单条资料时用）。 */
    fun put(username: String, avatar: String) {
        _avatars.value = _avatars.value + (username to avatar)
        val prev = _profiles.value[username]
        if (prev != null) _profiles.value = _profiles.value + (username to prev.copy(avatar = avatar))
    }

    // ---- HA 实体头像（entity_picture）：经后端 /instances/{id}/picture?entity= 代理加载 ----

    private val pictureCache = LruCache<String, Bitmap>(16)
    /** 失败过的实体 5 分钟内不再重复请求，避免离线/无图实体在桌面重组时狂刷网络。 */
    private val pictureMissAt = ConcurrentHashMap<String, Long>()
    private const val PICTURE_RETRY_MS = 5 * 60_000L

    fun cachedEntityPicture(entityId: String): Bitmap? {
        if (entityId.isEmpty()) return null
        return pictureCache.get(entityId)
    }

    /** 拉取 HA 实体头像（优先内存缓存）；无网络/实体无图返回 null，由调用方显示首字兜底。 */
    suspend fun loadEntityPicture(entityId: String): Bitmap? = withContext(Dispatchers.IO) {
        if (entityId.isEmpty()) return@withContext null
        pictureCache.get(entityId)?.let { return@withContext it }
        val missAt = pictureMissAt[entityId] ?: 0L
        if (missAt > 0L && System.currentTimeMillis() - missAt < PICTURE_RETRY_MS) {
            return@withContext null
        }
        val a = api ?: return@withContext null
        val bm = runCatching {
            val url = URL(a.httpUrl("instances/$instanceId/picture", mapOf("entity" to entityId)))
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                a.token?.let { setRequestProperty("Authorization", "Bearer $it") }
            }
            try {
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (bm != null) {
            pictureCache.put(entityId, bm)
            pictureMissAt.remove(entityId)
        } else {
            pictureMissAt[entityId] = System.currentTimeMillis()
        }
        bm
    }

    // ---- data URL → Bitmap 解码（进程内 LRU，上限 CACHE_MAX，避免无界增长） ----

    private const val CACHE_MAX = 64

    // 插入序 LinkedHashMap 当 LRU 用：写入后超上限就淘汰最老的条目；
    // 不用 accessOrder（Kotlin 无法 override removeEldestEntry），命中时重新插入续龄，读写同样加锁保证线程安全。
    private val bitmapCache = LinkedHashMap<String, Bitmap>(16, 0.75f)

    private fun putCached(key: String, bm: Bitmap) {
        synchronized(bitmapCache) {
            bitmapCache[key] = bm
            if (bitmapCache.size > CACHE_MAX) {
                val eldest = bitmapCache.entries.firstOrNull()
                if (eldest != null) bitmapCache.remove(eldest.key)
            }
        }
    }

    /** 已缓存的直接取（纯内存、无 IO hop）；未缓存返回 null，由 [decode] 在 IO 线程补齐。 */
    fun decodeIfCached(dataUrl: String): Bitmap? {
        if (dataUrl.isEmpty()) return null
        val bm = synchronized(bitmapCache) { bitmapCache[dataUrl] } ?: return null
        putCached(dataUrl, bm)
        return bm
    }

    /** 把 `data:image/...;base64,...` 解码成 Bitmap；空串/失败返回 null。需在 IO 线程调用。 */
    fun decode(dataUrl: String): Bitmap? {
        if (dataUrl.isEmpty()) return null
        synchronized(bitmapCache) { bitmapCache[dataUrl] }?.let { return it }
        val comma = dataUrl.indexOf(',')
        val raw = if (comma >= 0) dataUrl.substring(comma + 1) else dataUrl
        val bm = runCatching {
            val bytes = Base64.decode(raw, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
        if (bm == null) return null
        putCached(dataUrl, bm)
        return bm
    }

    /**
     * 读取本地图片 URI，先按 [maxPx] 缩小最长边，再编码为 JPEG data URL。
     * 缩放是为了把体积压到服务端 512KB 限制内；失败返回 null。IO 线程执行。
     */
    suspend fun loadAvatarDataUrl(context: Context, uri: Uri, maxPx: Int = 256): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val longest = maxOf(bounds.outWidth, bounds.outHeight).takeIf { it > 0 } ?: return@withContext null
                val scale = (maxPx.toFloat() / longest).coerceAtMost(1f)
                // 先用 inSampleSize 粗采样降低内存，再精确缩放到目标尺寸
                var sample = 1
                while (sample * 2 <= (1f / scale).toInt()) sample *= 2
                val raw = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: return@withContext null
                val bm = if (scale < 1f) {
                    val w = (raw.width * scale).toInt().coerceAtLeast(1)
                    val h = (raw.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(raw, w, h, true)
                } else raw
                val out = ByteArrayOutputStream()
                bm.compress(Bitmap.CompressFormat.JPEG, 85, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                "data:image/jpeg;base64,$b64"
            }.getOrNull()
        }
}
