package cn.stickykee.nativeapp.common.band

/**
 * 蓝牙系统状态变化后的自动重连状态机（纯 Kotlin，commonMain，可被 Android 端与 JVM 单测共用）。
 *
 * 负责：
 *  - 蓝牙关闭时取消当前重连并等待蓝牙重新开启；
 *  - 蓝牙开启时校验已配对手环与当前激活手环，只重连当前激活手环；
 *  - 15 秒连接超时、失败后最多重试 2 次；
 *  - 通过状态回调向界面提供重连中 / 重试中 / 成功 / 失败提示；
 *  - 使用 generation 令牌屏蔽蓝牙快速开关时旧定时器、旧回调的竞态。
 */
interface ReconnectScheduler {
    /** 延迟执行 [action]，返回取消函数。 */
    fun schedule(delayMs: Long, action: () -> Unit): () -> Unit
}

data class PairedBandDevice(val address: String, val name: String = "")

data class SavedBandDevice(val address: String, val name: String = "", val authKeyHex: String = "")

data class ReconnectTarget(val address: String, val name: String)

sealed interface ReconnectTargetResolution {
    data class Ready(val target: ReconnectTarget) : ReconnectTargetResolution
    data class Rejected(val reason: String, val shouldNotify: Boolean = true) : ReconnectTargetResolution
}

enum class BluetoothReconnectState { IDLE, WAITING_BLUETOOTH, RECONNECTING, RETRY_WAIT, CONNECTED, FAILED }

data class BluetoothReconnectStatus(
    val state: BluetoothReconnectState,
    val message: String,
    val targetAddress: String = "",
    val targetName: String = "",
    val attempt: Int = 0,
    val retryCount: Int = 0,
    val maxRetries: Int = BluetoothReconnectPolicy.MAX_RETRIES,
    val timeoutMs: Long = BluetoothReconnectPolicy.CONNECT_TIMEOUT_MS,
)

object BluetoothReconnectPolicy {
    const val CONNECT_TIMEOUT_MS: Long = 15_000L
    const val MAX_RETRIES: Int = 2

    /**
     * 解析自动重连目标。只允许重连「已保存且当前激活」且存在于系统已配对列表中的手环，
     * 避免多只手环都已配对时误连到其他设备。
     */
    fun resolveTarget(
        savedDevices: List<SavedBandDevice>,
        pairedDevices: List<PairedBandDevice>,
        activeAddress: String,
        bluetoothEnabled: Boolean,
        directConnectEnabled: Boolean,
        hasPermissions: Boolean,
    ): ReconnectTargetResolution {
        if (!directConnectEnabled) {
            return ReconnectTargetResolution.Rejected("手环直连未开启，跳过自动重连", shouldNotify = false)
        }
        if (!bluetoothEnabled) {
            return ReconnectTargetResolution.Rejected("系统蓝牙未开启，无法自动重连手环")
        }
        if (!hasPermissions) {
            return ReconnectTargetResolution.Rejected("缺少蓝牙权限，无法自动重连手环")
        }
        val active = activeAddress.trim()
        if (active.isEmpty()) {
            return ReconnectTargetResolution.Rejected("未选择当前手环，无法自动重连")
        }
        val saved = savedDevices.firstOrNull { sameAddress(it.address, active) }
            ?: return ReconnectTargetResolution.Rejected("当前手环配置不存在，无法自动重连")
        if (!isValidAuthKey(saved.authKeyHex)) {
            return ReconnectTargetResolution.Rejected("当前手环 auth key 无效，无法自动重连")
        }
        val paired = pairedDevices.firstOrNull { sameAddress(it.address, active) }
            ?: return ReconnectTargetResolution.Rejected("目标手环不在系统已配对列表中，无法自动重连")
        val name = saved.name.trim().ifBlank { paired.name.trim() }.ifBlank { saved.address }
        return ReconnectTargetResolution.Ready(ReconnectTarget(saved.address, name))
    }

    private fun isValidAuthKey(hex: String): Boolean {
        val clean = hex.trim().removePrefix("0x").removePrefix("0X")
            .replace(" ", "").replace(":", "").replace("-", "").replace("\n", "")
        return clean.length == 32 && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun sameAddress(a: String, b: String): Boolean {
        if (a.trim().equals(b.trim(), ignoreCase = true)) return true
        val ca = a.filter { it.isLetterOrDigit() }.uppercase()
        val cb = b.filter { it.isLetterOrDigit() }.uppercase()
        return ca.isNotEmpty() && ca == cb
    }
}

class BluetoothReconnectController(
    private val scheduler: ReconnectScheduler,
    private val maxRetries: Int = BluetoothReconnectPolicy.MAX_RETRIES,
    private val connectTimeoutMs: Long = BluetoothReconnectPolicy.CONNECT_TIMEOUT_MS,
    private val retryDelayForAttempt: (Int) -> Long = { retryIndex -> 2_000L * retryIndex },
) {
    interface Listener {
        fun onStartAttempt(target: ReconnectTarget, attempt: Int, isRetry: Boolean)
        fun onCancelAttempt(reason: String)
        fun onStatusChanged(status: BluetoothReconnectStatus)
        fun onFeedback(message: String, success: Boolean)
    }

    var listener: Listener? = null
    var status: BluetoothReconnectStatus = BluetoothReconnectStatus(
        state = BluetoothReconnectState.IDLE,
        message = "未连接",
    )
        private set

    private var generation = 0L
    private var timeoutCancel: (() -> Unit)? = null
    private var retryCancel: (() -> Unit)? = null
    private var target: ReconnectTarget? = null
    private var attemptNumber = 0
    private var retryCount = 0
    private var lastAdapterOnHandled = false

    val isReconnecting: Boolean
        get() = status.state == BluetoothReconnectState.RECONNECTING ||
            status.state == BluetoothReconnectState.RETRY_WAIT

    /** 系统蓝牙关闭：让当前尝试作废，界面进入等待蓝牙开启状态。重复广播幂等。 */
    fun onBluetoothOff() {
        lastAdapterOnHandled = false
        if (status.state == BluetoothReconnectState.WAITING_BLUETOOTH) return
        val wasActive = isReconnecting
        generation++
        cancelTimers()
        val keepTarget = target
        attemptNumber = 0
        retryCount = 0
        if (wasActive) listener?.onCancelAttempt("bluetooth_off")
        emit(
            state = BluetoothReconnectState.WAITING_BLUETOOTH,
            message = "系统蓝牙已关闭，等待重新开启后自动重连手环",
            target = keepTarget,
        )
    }

    /**
     * 处理系统蓝牙开启广播。重复的 STATE_ON（动态接收器 + 静态接收器同时投递）只处理一次；
     * 蓝牙快速关闭再开启后，generation 已变化，旧超时/重试回调不会干扰新流程。
     */
    fun onBluetoothOn(resolution: ReconnectTargetResolution) {
        if (lastAdapterOnHandled) return
        lastAdapterOnHandled = true
        when (resolution) {
            is ReconnectTargetResolution.Rejected -> {
                generation++
                cancelTimers()
                target = null
                attemptNumber = 0
                retryCount = 0
                emit(
                    state = if (resolution.shouldNotify) BluetoothReconnectState.FAILED else BluetoothReconnectState.IDLE,
                    message = resolution.reason,
                )
                if (resolution.shouldNotify) listener?.onFeedback(resolution.reason, false)
            }
            is ReconnectTargetResolution.Ready -> startSequence(resolution.target)
        }
    }

    /** 重连通道已建立并认证成功。 */
    fun onAttemptSuccess() {
        if (status.state != BluetoothReconnectState.RECONNECTING) return
        generation++
        cancelTimers()
        val finishedTarget = target
        retryCount = 0
        attemptNumber = 0
        emit(
            state = BluetoothReconnectState.CONNECTED,
            message = "手环自动重连成功：${finishedTarget?.name.orEmpty()}",
            target = finishedTarget,
        )
        listener?.onFeedback("${finishedTarget?.name.orEmpty()} 已自动重连成功", true)
    }

    /** 本次连接尝试失败：GATT 断开、SPP 失败、认证失败或连接超时。 */
    fun onAttemptFailure(reason: String) {
        if (status.state != BluetoothReconnectState.RECONNECTING) return
        handleAttemptFailure(reason, generation)
    }

    /** 用户手动断开 / 关闭直连：取消所有重连定时器并回到空闲。 */
    fun cancel(reason: String = "manual") {
        val wasActive = isReconnecting
        generation++
        cancelTimers()
        target = null
        attemptNumber = 0
        retryCount = 0
        lastAdapterOnHandled = false
        if (wasActive) listener?.onCancelAttempt(reason)
        emit(BluetoothReconnectState.IDLE, "未连接")
    }

    /** 前台服务销毁等场景：静默清理状态，不回调 onCancelAttempt 避免误触发关闭流程。 */
    fun reset() {
        generation++
        cancelTimers()
        target = null
        attemptNumber = 0
        retryCount = 0
        lastAdapterOnHandled = false
        emit(BluetoothReconnectState.IDLE, "未连接")
    }

    private fun startSequence(newTarget: ReconnectTarget) {
        generation++
        cancelTimers()
        target = newTarget
        attemptNumber = 0
        retryCount = 0
        beginAttempt(generation)
    }

    private fun beginAttempt(gen: Long) {
        val t = target ?: return
        attemptNumber += 1
        val isRetry = retryCount > 0
        timeoutCancel = scheduler.schedule(connectTimeoutMs) {
            if (gen != generation || status.state != BluetoothReconnectState.RECONNECTING) return@schedule
            timeoutCancel = null
            val reason = "连接超时（${connectTimeoutMs / 1000} 秒）"
            // 先切换到重试/失败状态，再通知运行时关闭通道，避免关闭回调重复上报失败。
            handleAttemptFailure(reason, gen)
            listener?.onCancelAttempt("timeout")
        }
        val displayName = t.name.ifBlank { t.address }
        val msg = if (isRetry) {
            "正在第 $retryCount/$maxRetries 次重试连接 $displayName…"
        } else {
            "蓝牙已开启，正在自动重连 $displayName…"
        }
        emit(BluetoothReconnectState.RECONNECTING, msg, target = t)
        listener?.onStartAttempt(t, attemptNumber, isRetry)
    }

    private fun handleAttemptFailure(reason: String, gen: Long) {
        if (gen != generation || status.state != BluetoothReconnectState.RECONNECTING) return
        cancelTimeout()
        val t = target
        if (retryCount < maxRetries) {
            retryCount++
            val delayMs = retryDelayForAttempt(retryCount).coerceAtLeast(0L)
            val delaySec = ((delayMs + 999L) / 1000L).coerceAtLeast(1L)
            emit(
                state = BluetoothReconnectState.RETRY_WAIT,
                message = "重连失败：$reason，${delaySec} 秒后进行第 $retryCount/$maxRetries 次重试…",
                target = t,
            )
            val retryGen = generation
            retryCancel = scheduler.schedule(delayMs) {
                if (retryGen != generation || status.state != BluetoothReconnectState.RETRY_WAIT) return@schedule
                retryCancel = null
                beginAttempt(retryGen)
            }
        } else {
            val displayName = t?.name?.ifBlank { t.address }.orEmpty()
            emit(
                state = BluetoothReconnectState.FAILED,
                message = "手环自动重连失败：$reason（已重试 $maxRetries 次）",
                target = t,
            )
            listener?.onFeedback("$displayName 自动重连失败，请手动重连", false)
        }
    }

    private fun emit(
        state: BluetoothReconnectState,
        message: String,
        target: ReconnectTarget? = this.target,
    ) {
        status = BluetoothReconnectStatus(
            state = state,
            message = message,
            targetAddress = target?.address.orEmpty(),
            targetName = target?.name.orEmpty(),
            attempt = attemptNumber,
            retryCount = retryCount,
            maxRetries = maxRetries,
            timeoutMs = connectTimeoutMs,
        )
        listener?.onStatusChanged(status)
    }

    private fun cancelTimeout() {
        timeoutCancel?.invoke()
        timeoutCancel = null
    }

    private fun cancelTimers() {
        cancelTimeout()
        retryCancel?.invoke()
        retryCancel = null
    }
}