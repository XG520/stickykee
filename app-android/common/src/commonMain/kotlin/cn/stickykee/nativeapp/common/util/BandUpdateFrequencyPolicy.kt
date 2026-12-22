package cn.stickykee.nativeapp.common.util

/**
 * 手环数据更新频率策略（纯逻辑，无 Android 依赖，可单测）。
 *
 * 协议背景：小米手环的实时统计流（Xiaomi Health 8/45 开启、8/46 关闭、8/47 上报）
 * 在公开 proto 中没有频率字段；全天心率监测的 interval 只能按分钟配置（0 智能 / 1 / 10 / 30 分钟），
 * 无法表达 1–300 秒的自定义档位。实测 8/45、8/46 短周期反复启停会因手环首帧延迟、心率预热
 * 造成丢帧与心率为 0，因此不能靠频繁 stop/start 节流。
 *
 * 实现策略：手环实时流保持开启并每 30 秒保活（避免流静默停止）；每次修改频率时向手环
 * 重新下发实时流开启命令同步配置；手机端严格按配置间隔节流接收实时帧、更新缓存、记录心率样本
 * 并触发持久化/HA 上报。手环固件不具备秒级频率字段，实测待机推送约 5 秒一帧，活跃时可接近
 * 1 秒一帧，因此配置档位决定手机端接收/落盘/上报节拍，实际帧间隔仍受固件限制。
 */
object BandUpdateFrequencyPolicy {
    const val MIN_SECONDS = 1
    const val MAX_SECONDS = 300
    const val DEFAULT_SECONDS = 5

    /** UI 常用预设档位（秒）。 */
    val PRESETS: List<Int> = listOf(1, 5, 10, 30, 60)

    /** 节流容差：手环实时帧到达存在抖动（实测约 4.8–5.2 秒一帧），允许提前 5% 接收，避免整拍被误丢。 */
    const val ACCEPT_EARLY_RATIO = 0.95

    /** 1 秒档最小接收间隔（毫秒）。 */
    const val MIN_ACCEPT_GAP_MS = 900L

    /** 将任意整数约束到允许区间。 */
    fun normalize(seconds: Int): Int = seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)

    /**
     * 解析 UI 自定义输入：只接受纯数字且落在 [MIN_SECONDS, MAX_SECONDS] 的整数秒。
     * 返回 null 表示非法输入。
     */
    fun parseCustom(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || !text.all { it.isDigit() }) return null
        val value = text.toIntOrNull() ?: return null
        return value.takeIf { it in MIN_SECONDS..MAX_SECONDS }
    }

    /** 自定义输入校验提示；返回 null 表示校验通过。 */
    fun customError(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "请输入 ${MIN_SECONDS}–${MAX_SECONDS} 之间的整数秒"
        if (!text.all { it.isDigit() }) return "仅支持输入整数秒"
        val value = text.toIntOrNull() ?: return "数值过大，请输入 ${MIN_SECONDS}–${MAX_SECONDS} 秒"
        if (value < MIN_SECONDS) return "最低 ${MIN_SECONDS} 秒"
        if (value > MAX_SECONDS) return "最高 ${MAX_SECONDS} 秒"
        return null
    }

    fun isPreset(seconds: Int): Boolean = seconds in PRESETS

    /** 当前档位允许接收相邻实时帧的最小时间间隔（毫秒）。 */
    fun acceptThresholdMs(seconds: Int): Long {
        val sec = normalize(seconds)
        if (sec <= 1) return MIN_ACCEPT_GAP_MS
        return (sec * 1_000L * ACCEPT_EARLY_RATIO).toLong()
    }

    /**
     * 是否接收当前实时帧：
     *  - 首次接收；
     *  - 时钟回拨时放行一次，避免永久卡死；
     *  - 距上次接收 ≥ [acceptThresholdMs] 才接收，中间帧直接丢弃（不进入缓存、不触发上报）。
     */
    fun shouldAcceptLiveStats(
        intervalSeconds: Int,
        lastAcceptedAtMs: Long,
        nowMs: Long,
    ): Boolean {
        if (lastAcceptedAtMs <= 0L) return true
        if (nowMs < lastAcceptedAtMs) return true
        return nowMs - lastAcceptedAtMs >= acceptThresholdMs(intervalSeconds)
    }

    /** 距离下一次允许接收还需等待的毫秒数（节流窗口辅助计算）。 */
    fun nextRefreshDelayMs(intervalSeconds: Int, lastAcceptedAtMs: Long, nowMs: Long): Long {
        if (lastAcceptedAtMs <= 0L || nowMs < lastAcceptedAtMs) return 0L
        return (acceptThresholdMs(intervalSeconds) - (nowMs - lastAcceptedAtMs)).coerceAtLeast(0L)
    }

    /** 功耗档位标签，供设置界面展示。 */
    fun powerLabel(seconds: Int): String = when (normalize(seconds)) {
        1 -> "高功耗"
        in 2..10 -> "中等功耗"
        in 11..60 -> "低功耗"
        else -> "极低功耗"
    }

    /** 数据实时性标签，供设置界面展示。 */
    fun realtimeLabel(seconds: Int): String {
        val sec = normalize(seconds)
        return when (sec) {
            1 -> "最快（实时窗口，受手环约 1–5 秒/帧推送限制）"
            in 2..10 -> "较高（约 ${sec} 秒刷新）"
            in 11..60 -> "一般（约 ${sec} 秒刷新）"
            else -> "较低（约 ${sec} 秒刷新）"
        }
    }

    /** 当前档位的功耗与实时性说明。 */
    fun explanation(seconds: Int): String {
        val sec = normalize(seconds)
        return when {
            sec <= 1 -> "手环实时流常开，手机每秒检查并按到达帧同步一次数据（手环待机时约 5 秒/帧，活跃时可接近 1 秒/帧）；BLE、磁盘与网络上报最频繁，耗电最高。"
            sec <= 10 -> "手机每 ${sec} 秒接收并同步一次手环数据；兼顾实时性与功耗，适合日常查看步数、心率。"
            sec <= 60 -> "手机每 ${sec} 秒接收并同步一次手环数据；后台唤醒、磁盘写入与 HA 上报明显减少，适合长期后台佩戴、分钟级感知场景。"
            else -> "手机每 ${sec} 秒接收并同步一次手环数据；手机侧唤醒与上报最少，延迟相应增加，适合仅需低频监看或长时间待机的场景。"
        }
    }
}