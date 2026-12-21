package cn.stickykee.nativeapp.common.band

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BluetoothReconnectControllerTest {

    private class FakeScheduler : ReconnectScheduler {
        data class Task(val at: Long, val action: () -> Unit, var cancelled: Boolean = false, var executed: Boolean = false)

        var now = 0L
        val tasks = ArrayList<Task>()

        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val task = Task(now + delayMs, action)
            tasks.add(task)
            return { task.cancelled = true }
        }

        fun advanceBy(ms: Long) {
            val target = now + ms
            while (true) {
                val next = tasks
                    .filter { !it.cancelled && !it.executed && it.at <= target }
                    .minByOrNull { it.at } ?: break
                now = maxOf(now, next.at)
                next.executed = true
                next.action()
            }
            now = target
        }
    }

    private class RecordingListener : BluetoothReconnectController.Listener {
        val started = ArrayList<Triple<ReconnectTarget, Int, Boolean>>()
        val cancelled = ArrayList<String>()
        val statuses = ArrayList<BluetoothReconnectStatus>()
        val feedbacks = ArrayList<Pair<String, Boolean>>()

        override fun onStartAttempt(target: ReconnectTarget, attempt: Int, isRetry: Boolean) {
            started.add(Triple(target, attempt, isRetry))
        }

        override fun onCancelAttempt(reason: String) {
            cancelled.add(reason)
        }

        override fun onStatusChanged(status: BluetoothReconnectStatus) {
            statuses.add(status)
        }

        override fun onFeedback(message: String, success: Boolean) {
            feedbacks.add(message to success)
        }
    }

    private val key = "00112233445566778899aabbccddeeff"
    private val bandA = SavedBandDevice("AA:BB:CC:DD:EE:01", "手环 A", key)
    private val bandB = SavedBandDevice("AA:BB:CC:DD:EE:02", "手环 B", key)
    private val pairedA = PairedBandDevice("AA:BB:CC:DD:EE:01", "手环 A")
    private val pairedB = PairedBandDevice("AA:BB:CC:DD:EE:02", "手环 B")

    private fun controller(scheduler: FakeScheduler, listener: RecordingListener): BluetoothReconnectController =
        BluetoothReconnectController(
            scheduler = scheduler,
            maxRetries = BluetoothReconnectPolicy.MAX_RETRIES,
            connectTimeoutMs = BluetoothReconnectPolicy.CONNECT_TIMEOUT_MS,
            retryDelayForAttempt = { retryIndex -> 2_000L * retryIndex },
        ).also { it.listener = listener }

    @Test
    fun bluetoothOffThenOnReconnectsActivePairedBand() {
        val scheduler = FakeScheduler()
        val listener = RecordingListener()
        val c = controller(scheduler, listener)

        c.onBluetoothOff()
        assertEquals(BluetoothReconnectState.WAITING_BLUETOOTH, c.status.state)
        assertTrue(c.status.message.contains("等待重新开启"))

        val resolved = BluetoothReconnectPolicy.resolveTarget(
            savedDevices = listOf(bandA, bandB),
            pairedDevices = listOf(pairedA, pairedB),
            activeAddress = bandA.address,
            bluetoothEnabled = true,
            directConnectEnabled = true,
            hasPermissions = true,
        )
        c.onBluetoothOn(resolved)

        assertEquals(1, listener.started.size)
        val (target, attempt, isRetry) = listener.started.first()
        assertEquals(bandA.address, target.address)
        assertEquals(1, attempt)
        assertFalse(isRetry)
        assertEquals(BluetoothReconnectState.RECONNECTING, c.status.state)
        assertTrue(c.status.message.contains("正在自动重连"))
        assertEquals(15_000L, c.status.timeoutMs)

        c.onAttemptSuccess()
        assertEquals(BluetoothReconnectState.CONNECTED, c.status.state)
        assertTrue(c.status.message.contains("重连成功"))
        assertEquals(1, listener.feedbacks.size)
        assertTrue(listener.feedbacks.single().second)
        assertEquals(0, listener.cancelled.size)
    }

    @Test
    fun timeoutAndAtMostTwoRetries() {
        val scheduler = FakeScheduler()
        val listener = RecordingListener()
        val c = controller(scheduler, listener)
        val ready = ReconnectTargetResolution.Ready(ReconnectTarget(bandA.address, bandA.name))
        c.onBluetoothOn(ready)

        assertEquals(1, listener.started.size)
        scheduler.advanceBy(14_999L)
        assertEquals(1, listener.started.size)
        scheduler.advanceBy(1L)
        // 15 秒超时：先进入第 1 次重试等待，且通知运行时取消旧连接
        assertEquals(BluetoothReconnectState.RETRY_WAIT, c.status.state)
        assertEquals(1, c.status.retryCount)
        assertEquals(listOf("timeout"), listener.cancelled)

        scheduler.advanceBy(2_000L)
        assertEquals(2, listener.started.size)
        assertTrue(listener.started[1].third)
        assertEquals(2, listener.started[1].second)

        c.onAttemptFailure("连接被拒绝")
        assertEquals(BluetoothReconnectState.RETRY_WAIT, c.status.state)
        assertEquals(2, c.status.retryCount)
        scheduler.advanceBy(4_000L)
        assertEquals(3, listener.started.size)
        assertEquals(3, listener.started[2].second)

        c.onAttemptFailure("认证失败")
        assertEquals(BluetoothReconnectState.FAILED, c.status.state)
        assertTrue(c.status.message.contains("已重试 2 次"))
        assertEquals(1, listener.feedbacks.count { !it.second })
        assertTrue(listener.feedbacks.last().first.contains("自动重连失败"))

        // 已到最大重试次数：继续推进时间不应再发起第 4 次尝试
        scheduler.advanceBy(60_000L)
        assertEquals(3, listener.started.size)
    }

    @Test
    fun retryCanSucceedBeforeMaxAttempts() {
        val scheduler = FakeScheduler()
        val listener = RecordingListener()
        val c = controller(scheduler, listener)
        c.onBluetoothOn(ReconnectTargetResolution.Ready(ReconnectTarget(bandA.address, bandA.name)))

        c.onAttemptFailure("GATT status=133")
        scheduler.advanceBy(2_000L)
        assertEquals(2, listener.started.size)
        c.onAttemptSuccess()
        assertEquals(BluetoothReconnectState.CONNECTED, c.status.state)
        assertTrue(listener.feedbacks.last().second)
        // 成功后旧重试/超时定时器已失效
        scheduler.advanceBy(60_000L)
        assertEquals(2, listener.started.size)
        assertEquals(BluetoothReconnectState.CONNECTED, c.status.state)
    }

    @Test
    fun quickBluetoothToggleIsStableAndStaleTimeoutIgnored() {
        val scheduler = FakeScheduler()
        val listener = RecordingListener()
        val c = controller(scheduler, listener)
        val ready = ReconnectTargetResolution.Ready(ReconnectTarget(bandA.address, bandA.name))

        c.onBluetoothOff()
        c.onBluetoothOn(ready)
        // 重复 STATE_ON（动态 + 静态接收器）不应重复建连
        c.onBluetoothOn(ready)
        assertEquals(1, listener.started.size)

        val staleTimeout = scheduler.tasks.first()
        c.onBluetoothOff()
        assertEquals(BluetoothReconnectState.WAITING_BLUETOOTH, c.status.state)
        assertEquals(listOf("bluetooth_off"), listener.cancelled)

        // 快速再次开启，开启新一轮；即使旧超时任务被错误执行也不能影响新尝试
        c.onBluetoothOn(ready)
        assertEquals(2, listener.started.size)
        assertEquals(BluetoothReconnectState.RECONNECTING, c.status.state)
        staleTimeout.action()
        assertEquals(BluetoothReconnectState.RECONNECTING, c.status.state)
        assertEquals(2, listener.started.size)

        // 新尝试的 15 秒超时仍有效
        scheduler.advanceBy(15_000L)
        assertEquals(BluetoothReconnectState.RETRY_WAIT, c.status.state)
        assertEquals(1, c.status.retryCount)
        scheduler.advanceBy(2_000L)
        assertEquals(3, listener.started.size)
        c.onAttemptSuccess()
        assertEquals(BluetoothReconnectState.CONNECTED, c.status.state)
    }

    @Test
    fun multiDeviceSelectionAlwaysTargetsActivePairedBand() {
        // 当前激活 A，已配对列表顺序为 B、A：仍应选择 A
        val resultA = BluetoothReconnectPolicy.resolveTarget(
            savedDevices = listOf(bandA, bandB),
            pairedDevices = listOf(pairedB, pairedA),
            activeAddress = bandA.address,
            bluetoothEnabled = true,
            directConnectEnabled = true,
            hasPermissions = true,
        )
        val readyA = assertIs<ReconnectTargetResolution.Ready>(resultA)
        assertEquals(bandA.address, readyA.target.address)
        assertEquals("手环 A", readyA.target.name)

        // 切换激活设备为 B 后，只重连 B
        val resultB = BluetoothReconnectPolicy.resolveTarget(
            savedDevices = listOf(bandA, bandB),
            pairedDevices = listOf(pairedA, pairedB),
            activeAddress = bandB.address,
            bluetoothEnabled = true,
            directConnectEnabled = true,
            hasPermissions = true,
        )
        assertEquals(bandB.address, assertIs<ReconnectTargetResolution.Ready>(resultB).target.address)

        // 激活 A 但系统配对列表只有 B：拒绝重连，不能误连 B
        val notPaired = BluetoothReconnectPolicy.resolveTarget(
            savedDevices = listOf(bandA, bandB),
            pairedDevices = listOf(pairedB),
            activeAddress = bandA.address,
            bluetoothEnabled = true,
            directConnectEnabled = true,
            hasPermissions = true,
        )
        val rejected = assertIs<ReconnectTargetResolution.Rejected>(notPaired)
        assertTrue(rejected.reason.contains("已配对列表"))

        // 地址大小写/分隔符差异仍能匹配当前手环
        val normalized = BluetoothReconnectPolicy.resolveTarget(
            savedDevices = listOf(bandA),
            pairedDevices = listOf(PairedBandDevice("aabbccddee01", "A")),
            activeAddress = "aa:bb:cc:dd:ee:01",
            bluetoothEnabled = true,
            directConnectEnabled = true,
            hasPermissions = true,
        )
        assertEquals(bandA.address, assertIs<ReconnectTargetResolution.Ready>(normalized).target.address)
    }

    @Test
    fun policyRejectsDisabledBluetoothMissingPermissionAndInvalidKey() {
        val btOff = BluetoothReconnectPolicy.resolveTarget(
            listOf(bandA), listOf(pairedA), bandA.address,
            bluetoothEnabled = false, directConnectEnabled = true, hasPermissions = true,
        )
        assertTrue(assertIs<ReconnectTargetResolution.Rejected>(btOff).reason.contains("蓝牙未开启"))

        val noPermission = BluetoothReconnectPolicy.resolveTarget(
            listOf(bandA), listOf(pairedA), bandA.address,
            bluetoothEnabled = true, directConnectEnabled = true, hasPermissions = false,
        )
        assertTrue(assertIs<ReconnectTargetResolution.Rejected>(noPermission).reason.contains("权限"))

        val badKey = BluetoothReconnectPolicy.resolveTarget(
            listOf(bandA.copy(authKeyHex = "1234")), listOf(pairedA), bandA.address,
            bluetoothEnabled = true, directConnectEnabled = true, hasPermissions = true,
        )
        assertTrue(assertIs<ReconnectTargetResolution.Rejected>(badKey).reason.contains("auth key"))

        val disabled = BluetoothReconnectPolicy.resolveTarget(
            listOf(bandA), listOf(pairedA), bandA.address,
            bluetoothEnabled = true, directConnectEnabled = false, hasPermissions = true,
        )
        val rejected = assertIs<ReconnectTargetResolution.Rejected>(disabled)
        assertFalse(rejected.shouldNotify)
    }
}