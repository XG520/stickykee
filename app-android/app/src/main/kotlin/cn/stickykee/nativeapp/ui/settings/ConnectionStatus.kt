package cn.stickykee.nativeapp.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.Palette
import cn.stickykee.nativeapp.ui.theme.motionMs

/** 首页摘要与详情页共用同一文案，避免两处状态含义不一致。 */
fun wsStatusText(status: WsStatus): String = when (status) {
    WsStatus.CONNECTED -> "已连接"
    WsStatus.CONNECTING -> "连接中"
    WsStatus.RECONNECTING -> "重连中"
    WsStatus.DISCONNECTED -> "已断开"
}

fun wsStatusDescription(status: WsStatus): String = when (status) {
    WsStatus.CONNECTED -> "设备状态与消息正在实时同步"
    WsStatus.CONNECTING -> "正在建立实时数据通道"
    WsStatus.RECONNECTING -> "连接已中断，正在自动恢复"
    WsStatus.DISCONNECTED -> "请检查网络，恢复后将自动连接"
}

fun connectionIcon(status: WsStatus): ImageVector = when (status) {
    WsStatus.CONNECTED -> Icons.Rounded.Wifi
    WsStatus.DISCONNECTED -> Icons.Rounded.WifiOff
    WsStatus.CONNECTING, WsStatus.RECONNECTING -> Icons.Rounded.Sync
}

fun connectionColor(status: WsStatus, palette: Palette): Color = when (status) {
    WsStatus.CONNECTED -> palette.ok
    WsStatus.CONNECTING, WsStatus.RECONNECTING -> palette.warn
    WsStatus.DISCONNECTED -> palette.err
}

/** 连接/重连过程中不重复触发新代次，避免手动操作造成状态闪跳。 */
fun canReconnectNow(status: WsStatus, networkOnline: Boolean): Boolean =
    networkOnline && status != WsStatus.CONNECTING && status != WsStatus.RECONNECTING

fun connectionActionText(status: WsStatus, networkOnline: Boolean): String = when {
    !networkOnline -> "等待网络恢复"
    status == WsStatus.CONNECTING || status == WsStatus.RECONNECTING -> "正在连接…"
    else -> "立即重新连接"
}

/** HyperOS 风格连接状态主卡：连续圆角、柔和状态色、Rounded 图标和克制的状态过渡。 */
@Composable
fun ConnectionStatusCard(
    status: WsStatus,
    networkOnline: Boolean,
    onReconnect: () -> Unit,
) {
    val t = DesignTokens
    val p = LocalPalette.current
    val color by animateColorAsState(
        targetValue = connectionColor(status, p),
        animationSpec = tween(motionMs(Motion.pageEnter), easing = Motion.emphasized),
        label = "connectionStatusColor",
    )
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = t.space4) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .background(color.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Crossfade(
                    targetState = status,
                    animationSpec = tween(motionMs(Motion.pageEnter), easing = Motion.emphasized),
                    label = "connectionStatusIcon",
                ) { current ->
                    Icon(
                        imageVector = connectionIcon(current),
                        contentDescription = wsStatusText(current),
                        tint = color,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Spacer(Modifier.width(t.space3))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = wsStatusText(status),
                    style = t.fontLG.copy(fontWeight = FontWeight.Bold),
                    color = p.textHi,
                )
                Spacer(Modifier.height(t.space0))
                Text(
                    text = wsStatusDescription(status),
                    style = t.fontSM,
                    color = p.textMid,
                )
                Spacer(Modifier.height(t.space2))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(color, CircleShape))
                    Spacer(Modifier.width(t.space1))
                    Text(
                        text = when (status) {
                            WsStatus.CONNECTED -> "通道稳定"
                            WsStatus.CONNECTING -> "正在协商连接"
                            WsStatus.RECONNECTING -> "自动重连已启用"
                            WsStatus.DISCONNECTED -> if (networkOnline) "等待重新连接" else "网络不可用"
                        },
                        style = t.fontXS,
                        color = color,
                    )
                }
            }
        }
        Spacer(Modifier.height(t.space4))
        val canReconnect = canReconnectNow(status, networkOnline)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(t.buttonHeight)
                .alpha(if (canReconnect) 1f else 0.45f)
                .background(color.copy(alpha = 0.12f), HyperStyle.shape(t.radiusPill))
                .clickable(
                    enabled = canReconnect,
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    role = Role.Button,
                    onClick = onReconnect,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = connectionActionText(status, networkOnline),
                style = t.fontLG.copy(fontWeight = FontWeight.SemiBold),
                color = color,
            )
        }
    }
}
