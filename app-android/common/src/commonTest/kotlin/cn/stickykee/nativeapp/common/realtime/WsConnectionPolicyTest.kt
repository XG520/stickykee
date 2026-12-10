package cn.stickykee.nativeapp.common.realtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 实时连接状态机回归：旧连接隔离、断开状态、指数退避。 */
class WsConnectionPolicyTest {

    @Test
    fun staleConnectionCallbackIsIgnored() {
        val activeGeneration = 3
        assertTrue(WsConnectionPolicy.ownsConnection(activeGeneration, 3))
        assertFalse(WsConnectionPolicy.ownsConnection(activeGeneration, 2))
        assertFalse(WsConnectionPolicy.ownsConnection(activeGeneration, 4))
    }

    @Test
    fun disconnectUsesExplicitStatus() {
        assertEquals(WsStatus.RECONNECTING, WsConnectionPolicy.statusAfterDisconnect(stopped = false, online = true))
        assertEquals(WsStatus.DISCONNECTED, WsConnectionPolicy.statusAfterDisconnect(stopped = true, online = true))
        assertEquals(WsStatus.DISCONNECTED, WsConnectionPolicy.statusAfterDisconnect(stopped = false, online = false))
    }

    @Test
    fun backoffGrowsExponentiallyAndCaps() {
        assertEquals(
            listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L),
            (1..6).map(WsConnectionPolicy::backoffMs),
        )
        assertEquals(2_000L, WsConnectionPolicy.backoffMs(0))
        assertEquals(60_000L, WsConnectionPolicy.backoffMs(99))
    }
}
