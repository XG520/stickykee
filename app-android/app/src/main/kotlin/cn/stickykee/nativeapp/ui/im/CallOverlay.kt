package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.realtime.CallState
import cn.stickykee.nativeapp.common.realtime.CallStateHolder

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
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            // 拒绝（红色）
            RoundButton(
                icon = Icons.Filled.CallEnd,
                bgColor = Color(0xFFE53935),
                onClick = onReject,
            )
            // 接听（绿色）
            RoundButton(
                icon = Icons.Filled.CallReceived,
                bgColor = Color(0xFF43A047),
                onClick = onAccept,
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

    CallScaffold(title = "$peerName 通话中") {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "%02d:%02d".format(minutes, seconds),
                fontSize = 24.sp,
                color = Color.White,
                modifier = Modifier.padding(bottom = 24.dp),
            )
            HangupButton(onHangup)
        }
    }
}

/** 通话界面骨架（半透明深色覆盖层，居中内容）。 */
@Composable
private fun CallScaffold(title: String, content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            content = content,
        ) {
            Text(
                text = title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
            )
        }
    }
}

/** 挂断按钮（红色圆形）。 */
@Composable
private fun HangupButton(onClick: () -> Unit) {
    RoundButton(
        icon = Icons.Filled.CallEnd,
        bgColor = Color(0xFFE53935),
        onClick = onClick,
    )
}

/** 通用圆形按钮。 */
@Composable
private fun RoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    bgColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}
