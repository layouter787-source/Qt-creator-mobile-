package com.amatchstudio.code.ai

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

class RetryTest {
    @Test
    fun aPassingFailureIsTriedAgain() = runBlocking {
        var calls = 0
        var waits = 0
        assertEquals("ok", withRetries(4, { true }, { waits++ }) { if (++calls == 1) throw IOException("502") else "ok" })
        assertEquals(2 to 1, calls to waits)
    }

    @Test
    fun aRealErrorIsNot(): Unit = runBlocking {
        var calls = 0
        assertFailsWith<IOException> { withRetries(4, { false }, {}) { calls++; throw IOException("401") } }
        assertEquals(1, calls)
    }

    @Test
    fun stoppingDuringTheWaitEndsIt(): Unit = runBlocking {
        var stopped = false
        var calls = 0
        assertFailsWith<IOException> { withRetries(4, { !stopped }, { stopped = true }) { calls++; throw IOException("502") } }
        assertEquals(1, calls)
    }
}
