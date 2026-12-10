package cn.stickykee.nativeapp.ui.settings

import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 实时连接状态 UI 回归：四种状态文案/说明唯一且颜色语义稳定。 */
class ConnectionStatusTest {

    @Test
    fun everyStatusHasDistinctTextAndDescription() {
        val statuses = WsStatus.entries
        assertEquals(4, statuses.size)
        assertEquals(statuses.size, statuses.map(::wsStatusText).toSet().size)
        assertEquals(statuses.size, statuses.map(::wsStatusDescription).toSet().size)
        assertTrue(statuses.all { wsStatusText(it).isNotBlank() && wsStatusDescription(it).isNotBlank() })
        assertEquals("已连接", wsStatusText(WsStatus.CONNECTED))
        assertEquals("重连中", wsStatusText(WsStatus.RECONNECTING))
        assertEquals("已断开", wsStatusText(WsStatus.DISCONNECTED))
    }

    @Test
    fun reconnectActionIsGuardedAndDescriptive() {
        assertFalse(canReconnectNow(WsStatus.CONNECTING, networkOnline = true))
        assertFalse(canReconnectNow(WsStatus.RECONNECTING, networkOnline = true))
        assertFalse(canReconnectNow(WsStatus.CONNECTED, networkOnline = false))
        assertTrue(canReconnectNow(WsStatus.CONNECTED, networkOnline = true))
        assertTrue(canReconnectNow(WsStatus.DISCONNECTED, networkOnline = true))
        assertEquals("等待网络恢复", connectionActionText(WsStatus.DISCONNECTED, networkOnline = false))
        assertEquals("正在连接…", connectionActionText(WsStatus.RECONNECTING, networkOnline = true))
        assertEquals("立即重新连接", connectionActionText(WsStatus.CONNECTED, networkOnline = true))
    }

    @Test
    fun statusColorsFollowSemanticPalette() {
        listOf(DesignTokens.light, DesignTokens.dark).forEach { palette ->
            assertEquals(palette.ok, connectionColor(WsStatus.CONNECTED, palette))
            assertEquals(palette.warn, connectionColor(WsStatus.CONNECTING, palette))
            assertEquals(palette.warn, connectionColor(WsStatus.RECONNECTING, palette))
            assertEquals(palette.err, connectionColor(WsStatus.DISCONNECTED, palette))
        }
    }
}
