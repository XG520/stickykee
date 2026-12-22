package cn.stickykee.nativeapp.common.weather

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 天气请求失败重试策略：默认最多重试 2 次，指数退避（base * 2^n）。
 * 只用于可恢复的 IO/解析失败；取消异常直接透传。
 */
class WeatherRetryPolicy(
    val maxRetries: Int = 2,
    val baseDelayMs: Long = 300L,
) {
    init {
        require(maxRetries >= 0) { "maxRetries must be >= 0" }
        require(baseDelayMs >= 0L) { "baseDelayMs must be >= 0" }
    }

    val maxAttempts: Int get() = maxRetries + 1

    fun delayForRetry(retryIndex: Int): Long =
        baseDelayMs * (1L shl retryIndex.coerceIn(0, 5))

    suspend fun <T> run(
        onFailure: (attempt: Int, error: Throwable) -> Unit = { _, _ -> },
        block: suspend () -> T,
    ): Result<T> {
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            try {
                return Result.success(block())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
                onFailure(attempt, t)
                if (attempt <= maxRetries) {
                    delay(delayForRetry(attempt - 1))
                }
            }
        }
        return Result.failure(lastError ?: IllegalStateException("weather request failed"))
    }
}