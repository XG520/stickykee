package cn.stickykee.nativeapp.common.crypto

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 聊天闪退修复的核心语义回归：
 * 解密密钥不一致只重试一次，其它异常（含协程取消）原样透传，绝不无限重试或吞异常。
 */
class CryptoRecoveryTest {

    @Test
    fun `session key mismatch triggers exactly one recovery and one retry`() = runBlocking {
        var calls = 0
        var recoveries = 0
        val result = recoverOnce(
            onMismatch = { recoveries++ },
            block = {
                calls++
                if (calls == 1) throw SessionKeyMismatch("BAD_DECRYPT")
                "ok"
            },
        )
        assertEquals("ok", result)
        assertEquals(2, calls)
        assertEquals(1, recoveries)
    }

    @Test
    fun `success path never runs recovery`() = runBlocking {
        var calls = 0
        var recoveries = 0
        val result = recoverOnce(
            onMismatch = { recoveries++ },
            block = { calls++; "first-try" },
        )
        assertEquals("first-try", result)
        assertEquals(1, calls)
        assertEquals(0, recoveries)
    }

    @Test
    fun `non-mismatch exceptions pass through unchanged without retry`() = runBlocking {
        var calls = 0
        var recoveries = 0
        val original = IllegalStateException("network down")
        val thrown = assertFailsWith<IllegalStateException> {
            recoverOnce(
                onMismatch = { recoveries++ },
                block = { calls++; throw original },
            )
        }
        assertSame(original, thrown)
        assertEquals(1, calls)
        assertEquals(0, recoveries)
    }

    @Test
    fun `second mismatch is propagated instead of looping forever`() = runBlocking {
        var calls = 0
        var recoveries = 0
        assertFailsWith<SessionKeyMismatch> {
            recoverOnce(
                onMismatch = { recoveries++ },
                block = { calls++; throw SessionKeyMismatch("still bad") },
            )
        }
        assertEquals(2, calls)
        assertEquals(1, recoveries)
    }

    @Test
    fun `mismatch is an IllegalStateException so UI catch-all can handle it`() {
        val thrown: Throwable = SessionKeyMismatch("bad tag")
        assertTrue(thrown is IllegalStateException)
    }
}
