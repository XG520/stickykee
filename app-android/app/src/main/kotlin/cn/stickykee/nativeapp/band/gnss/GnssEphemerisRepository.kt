package cn.stickykee.nativeapp.band.gnss

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GPS 历书（星历）仓库：负责获取、解析、校验、缓存与更新。
 *
 * 修复要点（对应「星历同步失败/更新不及时/解析错误」三类问题）：
 * 1. 单一入口 + 单飞（single-flight）：并发刷新只会执行一次，其余请求复用结果；
 * 2. 断网/服务端异常 → 指数退避重试（最多 2 次）→ 切换备用源 → 最终降级到本地缓存，
 *    历史数据只要未被硬过期（7 天）就继续参与可见性计算；
 * 3. 写入采用「临时文件 + rename」原子替换，避免进程被杀导致半截文件；
 * 4. 解析失败不再静默：字段缺失、越界、无数据块都会带原因返回，供界面与日志展示。
 */
class GnssEphemerisRepository(context: Context) {

    data class EphemerisSource(val label: String, val url: String)

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cacheDir = File(appContext.filesDir, "gnss").apply { runCatching { mkdirs() } }
    private val cacheFile = File(cacheDir, "almanac.yuma.txt")
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sk-gnss-ephemeris").apply { isDaemon = true }
    }
    private val refreshing = AtomicBoolean(false)

    @Volatile
    private var records: List<GnssAlmanacRecord> = emptyList()

    @Volatile
    private var recordsLoaded = false

    private val sources = listOf(
        EphemerisSource("CelesTrak YUMA 历书", "https://celestrak.org/GPS/almanac/Yuma/almanac.yuma.txt"),
        EphemerisSource("USCG NAVCEN 历书", "https://www.navcen.uscg.gov/sites/default/files/gps/almanac/current_almanac/almanac.alm"),
    )

    /** 当前可用的历书记录（优先内存，其次本地缓存）。 */
    fun records(): List<GnssAlmanacRecord> {
        if (recordsLoaded) return records
        synchronized(this) {
            if (!recordsLoaded) {
                records = loadCachedRecords()
                recordsLoaded = true
            }
            return records
        }
    }

    /** 不含网络请求的即时状态，用于界面首帧渲染。 */
    fun cachedStatus(): GnssEphemerisStatus {
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
        val cached = synchronized(this) { records().ifEmpty { loadCachedRecords() } }
        val ageMs = if (fetchedAt > 0L) System.currentTimeMillis() - fetchedAt else -1L
        val phase = when {
            cached.isEmpty() -> GnssEphemerisStatus.Phase.IDLE
            GnssEphemerisPolicy.freshness(ageMs) == GnssEphemerisPolicy.Freshness.STALE ->
                GnssEphemerisStatus.Phase.STALE
            else -> GnssEphemerisStatus.Phase.READY
        }
        return GnssEphemerisStatus(
            phase = phase,
            sourceLabel = prefs.getString(KEY_SOURCE, "").orEmpty(),
            recordCount = cached.size,
            healthyCount = cached.count { it.healthy },
            fetchedAtMs = fetchedAt,
            week = prefs.getInt(KEY_WEEK, 0).let { if (it > 0) it else null },
            message = prefs.getString(KEY_LAST_ERROR, "").orEmpty(),
            usedCache = true,
        )
    }

    /**
     * 刷新历书。
     * @param force true 表示手动刷新，跳过节流与新鲜度判断
     * @param onResult 结果回调（主线程）
     */
    fun refresh(force: Boolean, onResult: (GnssEphemerisStatus) -> Unit) {
        val now = System.currentTimeMillis()
        val lastAttempt = prefs.getLong(KEY_LAST_ATTEMPT, 0L)
        val lastSuccess = prefs.getLong(KEY_FETCHED_AT, 0L)
        if (!GnssEphemerisPolicy.shouldRefresh(lastAttempt, lastSuccess, now, force)) {
            onResult(cachedStatus())
            return
        }
        if (!refreshing.compareAndSet(false, true)) {
            // 已有刷新在跑：直接返回当前状态，避免重复请求。
            onResult(cachedStatus().copy(phase = GnssEphemerisStatus.Phase.LOADING))
            return
        }
        main.post { onResult(cachedStatus().copy(phase = GnssEphemerisStatus.Phase.LOADING)) }
        executor.execute {
            val status = runCatching { doRefresh() }
                .getOrElse { error ->
                    Log.w(TAG, "刷新星历异常", error)
                    failureStatus("刷新异常：${error.message ?: error.javaClass.simpleName}")
                }
            refreshing.set(false)
            main.post { onResult(status) }
        }
    }

    private fun doRefresh(): GnssEphemerisStatus {
        val attemptAt = System.currentTimeMillis()
        prefs.edit().putLong(KEY_LAST_ATTEMPT, attemptAt).apply()
        val errors = ArrayList<String>()
        for (source in sources) {
            var retry = 0
            while (retry <= GnssEphemerisPolicy.MAX_RETRIES) {
                if (retry > 0) {
                    runCatching { Thread.sleep(GnssEphemerisPolicy.backoffMs(retry)) }
                }
                val result = runCatching { fetchAndParse(source) }
                result.onSuccess { parsed ->
                    if (GnssEphemerisPolicy.isValidResult(parsed.records.size, parsed.healthyCount)) {
                        saveCache(parsed, source)
                        return GnssEphemerisStatus(
                            phase = GnssEphemerisStatus.Phase.READY,
                            sourceLabel = source.label,
                            recordCount = parsed.records.size,
                            healthyCount = parsed.healthyCount,
                            fetchedAtMs = System.currentTimeMillis(),
                            week = parsed.week,
                            message = if (parsed.issues.isEmpty()) "" else
                                "已过滤 ${parsed.issues.size} 条异常数据",
                            usedCache = false,
                        )
                    }
                    errors.add("${source.label}: 有效卫星不足(${parsed.records.size}/${parsed.healthyCount})")
                }.onFailure { error ->
                    errors.add("${source.label}: ${describeError(error)}")
                }
                retry += 1
            }
        }
        val summary = errors.distinct().joinToString("；").take(240)
        prefs.edit().putString(KEY_LAST_ERROR, summary).apply()
        return failureStatus(summary)
    }

    private fun failureStatus(reason: String): GnssEphemerisStatus {
        val cached = synchronized(this) {
            records = loadCachedRecords()
            recordsLoaded = true
            records
        }
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
        val ageMs = if (fetchedAt > 0L) System.currentTimeMillis() - fetchedAt else -1L
        val stale = cached.isEmpty() ||
            GnssEphemerisPolicy.freshness(ageMs) == GnssEphemerisPolicy.Freshness.STALE
        return GnssEphemerisStatus(
            phase = if (stale) GnssEphemerisStatus.Phase.FAILED else GnssEphemerisStatus.Phase.STALE,
            sourceLabel = prefs.getString(KEY_SOURCE, "").orEmpty(),
            recordCount = cached.size,
            healthyCount = cached.count { it.healthy },
            fetchedAtMs = fetchedAt,
            week = prefs.getInt(KEY_WEEK, 0).let { if (it > 0) it else null },
            message = reason,
            usedCache = true,
        )
    }

    private fun fetchAndParse(source: EphemerisSource): GnssAlmanacParseResult {
        val text = httpGet(source.url)
        val parsed = YumaAlmanacParser.parse(text, GnssConstellation.GPS, source.label)
        if (parsed.records.isEmpty()) {
            val detail = parsed.issues.take(3).joinToString("、") { it.reason }
            throw IllegalStateException("历书解析为空${if (detail.isEmpty()) "" else "（$detail）"}")
        }
        return parsed
    }

    private fun saveCache(parsed: GnssAlmanacParseResult, source: EphemerisSource) {
        val fetchedAt = System.currentTimeMillis()
        runCatching {
            val tmp = File(cacheDir, "almanac.yuma.tmp")
            tmp.writeText(buildString {
                append("# source=").append(source.url).append('\n')
                append("# fetchedAt=").append(fetchedAt).append('\n')
                parsed.records.forEach { record ->
                    append(record.toYumaBlock())
                }
            })
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "写入历书缓存失败", it) }
        prefs.edit()
            .putLong(KEY_FETCHED_AT, fetchedAt)
            .putString(KEY_SOURCE, source.label)
            .putInt(KEY_WEEK, parsed.week ?: 0)
            .putString(KEY_LAST_ERROR, "")
            .apply()
        synchronized(this) {
            records = parsed.records
            recordsLoaded = true
        }
    }

    private fun loadCachedRecords(): List<GnssAlmanacRecord> {
        if (!cacheFile.exists()) return emptyList()
        val text = runCatching { cacheFile.readText() }.getOrElse { return emptyList() }
        if (text.isBlank()) return emptyList()
        return runCatching { YumaAlmanacParser.parse(text).records }.getOrDefault(emptyList())
    }

    private fun httpGet(urlText: String): String {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(urlText)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS.toInt()
                readTimeout = READ_TIMEOUT_MS.toInt()
                instanceFollowRedirects = true
                setRequestProperty("Accept", "text/plain,*/*")
                setRequestProperty("User-Agent", "StickyKeeGnss/1.0 (Android)")
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.length > MAX_BODY_CHARS) {
                throw IllegalStateException("历书内容异常（${body.length} 字符）")
            }
            return body
        } finally {
            connection?.disconnect()
        }
    }

    private fun describeError(error: Throwable): String = when (error) {
        is java.net.SocketTimeoutException -> "网络超时"
        is java.net.UnknownHostException -> "域名解析失败"
        is java.net.ConnectException -> "连接被拒绝"
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun GnssAlmanacRecord.toYumaBlock(): String = buildString {
        append("******** Week ").append(week).append(" almanac for PRN-")
        append(prn.toString().padStart(2, '0')).append(" ********\n")
        append("ID: ").append(prn.toString().padStart(2, '0')).append('\n')
        append("Health: ").append(if (healthy) "000" else "001").append('\n')
        append("Eccentricity: ").append(eccentricity).append('\n')
        append("Time of Applicability(s): ").append(timeOfApplicabilitySec).append('\n')
        append("Orbital Inclination(rad): ").append(inclinationRad).append('\n')
        append("Rate of Right Ascen(r/s): ").append(rateOfRightAscension).append('\n')
        append("SQRT(A) (m 1/2): ").append(sqrtA).append('\n')
        append("Right Ascen at Week(rad): ").append(rightAscensionAtWeekRad).append('\n')
        append("Argument of Perigee(rad): ").append(argumentOfPerigeeRad).append('\n')
        append("Mean Anom(rad): ").append(meanAnomalyRad).append('\n')
        append("Af0(s): ").append(af0).append('\n')
        append("Af1(s/s): ").append(af1).append('\n')
        append("week: ").append(week).append("\n\n")
    }

    /** 释放资源（仅在应用退出或测试中调用）。 */
    fun shutdown() {
        executor.shutdown()
        runCatching { executor.awaitTermination(1, TimeUnit.SECONDS) }
    }

    companion object {
        private const val TAG = "GnssEphemeris"
        private const val PREFS_NAME = "sk_gnss_ephemeris"
        private const val KEY_FETCHED_AT = "fetched_at"
        private const val KEY_SOURCE = "source"
        private const val KEY_WEEK = "week"
        private const val KEY_LAST_ATTEMPT = "last_attempt"
        private const val KEY_LAST_ERROR = "last_error"
        private const val CONNECT_TIMEOUT_MS = 8_000L
        private const val READ_TIMEOUT_MS = 12_000L
        private const val MAX_BODY_CHARS = 1_500_000
    }
}
