package cn.stickykee.nativeapp.common.realtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 语音通话状态机（单一真相源，对齐设计文档 §4 状态机思路）。
 *
 * 通话状态收口到单一 StateFlow，所有 UI 只订阅此 flow，避免多处分散判断导致状态撕裂。
 * WebRTC/信令细节由底层 CallManager 实现，此处只暴露状态。
 *
 * 状态流转：
 *  Idle → Outgoing（拨打） → Connecting（对端振铃） → InCall（通话中） → Ended（挂断）
 *                                ↓（对端拒接）
 *                              Ended
 */
sealed interface CallState {
    /** 空闲（无通话）。 */
    object Idle : CallState

    /** 呼出中（已发起，等待对端响应）。 */
    data class Outgoing(
        val calleeId: String,      // 被叫方用户名
        val calleeName: String,    // 被叫方显示名
    ) : CallState

    /** 呼入（对端打过来，等待接听）。 */
    data class Incoming(
        val callerId: String,      // 主叫方用户名
        val callerName: String,    // 主叫方显示名
    ) : CallState

    /** 通话中。 */
    data class InCall(
        val peerId: String,         // 对方用户名
        val startedAt: Long,       // 通话开始时间戳（毫秒）
    ) : CallState

    /** 已结束（含拒接/挂断/断线）。 */
    data class Ended(
        val reason: String,         // ended/rejected/busy/error
        val peerId: String,        // 对方用户名
    ) : CallState
}

/**
 * 通话状态持有者（单例）。
 *
 * 所有通话相关 UI（通话页、来电横幅、小窗）只观察 [state]，
 * 状态变更通过 [transition] 单一入口写入，禁止各 UI 直接修改。
 */
object CallStateHolder {
    private val _state = MutableStateFlow<CallState>(CallState.Idle)
    val state: StateFlow<CallState> = _state

    /** 状态流转（单一入口）。 */
    fun transition(newState: CallState) {
        _state.value = newState
    }

    /** 是否处于活跃通话（Outgoing/Incoming/InCall）。 */
    val isActive: Boolean
        get() = when (_state.value) {
            is CallState.Idle, is CallState.Ended -> false
            else -> true
        }
}
