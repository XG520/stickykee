package cn.stickykee.nativeapp.ui.im

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.common.realtime.CallState
import cn.stickykee.nativeapp.common.realtime.CallStateHolder
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 全局语音通话覆盖层（对齐设计文档 §8，移植旧 CallOverlay）。
 *
 * 只观察 [CallStateHolder.state] 渲染，不直接操作通话逻辑。
 * 真正的 WebRTC 集成（PeerConnection/信令交换）由底层 CallManager 驱动状态机。
 */
@Composable
fun CallOverlay(
    onAccept: () -> Unit,      // 接听（Incoming 状态时）
    onReject: () -> Unit,       // 拒绝（Incoming 状态时）
    onHangup: () -> Unit,       // 挂断（Outgoing/InCall 状态时）
) {
    val state by CallStateHolder.state.collectAsState()

    // 通话覆盖层显示期间接管系统返回：来电按拒绝，呼出/通话中按挂断；
    // 空闲/已结束不拦截，返回手势交回外壳栈正常退一级。
    BackHandler(
        enabled = state is CallState.Outgoing ||
            state is CallState.Incoming ||
            state is CallState.InCall,
    ) {
        when (state) {
            is CallState.Incoming -> onReject()
            else -> onHangup()
        }
    }

    when (val s = state) {
        is CallState.Idle, is CallState.Ended -> {
            // 空闲/已结束：不渲染覆盖层
        }

        is CallState.Outgoing -> OutgoingUI(
            calleeName = s.calleeName,
            onHangup = onHangup,
        )

        is CallState.Incoming -> IncomingUI(
            callerName = s.callerName,
            onAccept = onAccept,
            onReject = onReject,
        )

        is CallState.InCall -> InCallUI(
            peerName = s.peerId,
            startedAt = s.startedAt,
            onHangup = onHangup,
        )
    }
}

/** 呼出中界面。 */
@Composable
private fun OutgoingUI(calleeName: String, onHangup: () -> Unit) {
    CallScaffold(title = "呼叫 $calleeName ...") {
        HangupButton(onHangup)
    }
}

/** 来电界面。 */
@Composable
private fun IncomingUI(
    callerName: String,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    CallScaffold(title = "来电：$callerName") {
        Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.space4)) {
            // 拒绝（红色）
            IconButtonSlot(
                icon = Icons.Outlined.CallEnd,
                contentDescription = "拒绝",
                onClick = onReject,
                tint = LocalPalette.current.err,
            )
            // 接听（绿色）
            IconButtonSlot(
                icon = Icons.AutoMirrored.Outlined.CallReceived,
                contentDescription = "接听",
                onClick = onAccept,
                tint = LocalPalette.current.ok,
            )
        }
    }
}

/** 通话中界面。 */
@Composable
private fun InCallUI(
    peerName: String,
    startedAt: Long,
    onHangup: () -> Unit,
) {
    // 通话时长（秒）
    val durationSec = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
    val minutes = durationSec / 60
    val seconds = durationSec % 60
    val p = LocalPalette.current
    val t = DesignTokens

    CallScaffold(title = "$peerName 通话中") {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "%02d:%02d".format(minutes, seconds),
                style = t.fontXL.copy(color = p.textHi, fontFamily = t.moneyFont),
                modifier = Modifier.padding(bottom = t.space3),
            )
            HangupButton(onHangup)
        }
    }
}

/** 通话界面骨架（半透明深色覆盖层，居中内容）。 */
@Composable
private fun CallScaffold(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.scrim),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(
            shape = RoundedCornerShape(t.radiusSheet),
            contentPadding = t.space4,
        ) {
            SectionHeader(title = title)
            Spacer(modifier = Modifier.height(t.space3))
            Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
                content()
            }
        }
    }
}

/** 挂断按钮（红色圆形）。 */
@Composable
private fun HangupButton(onClick: () -> Unit) {
    val p = LocalPalette.current
    IconButtonSlot(
        icon = Icons.Outlined.CallEnd,
        contentDescription = "挂断",
        onClick = onClick,
        tint = p.err,
    )
}