package com.qtcreatormobile.app.ide

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class TerminalInputQueueTest {
    @Test
    fun acceptedInputIsCopiedAndReleasedBytesCanBeReused() = runBlocking {
        val queue = TerminalInputQueue(capacity = 2, maxPendingBytes = 5)
        val source = byteArrayOf(1, 2, 3)

        assertEquals(TerminalInputQueue.OfferResult.ACCEPTED, queue.offer(source))
        source[0] = 9
        val accepted = queue.receive()!!
        assertContentEquals(byteArrayOf(1, 2, 3), accepted)
        assertEquals(TerminalInputQueue.OfferResult.CAPACITY_EXCEEDED, queue.offer(byteArrayOf(4, 5, 6)))

        queue.release(accepted)
        assertEquals(TerminalInputQueue.OfferResult.ACCEPTED, queue.offer(byteArrayOf(4, 5, 6)))
        queue.cancel()
    }

    @Test
    fun fullChannelDoesNotLeakReservationsAndCancellationRejectsNewInput() = runBlocking {
        val queue = TerminalInputQueue(capacity = 1, maxPendingBytes = 10)

        assertEquals(TerminalInputQueue.OfferResult.ACCEPTED, queue.offer(byteArrayOf(1)))
        assertEquals(TerminalInputQueue.OfferResult.CAPACITY_EXCEEDED, queue.offer(byteArrayOf(2)))
        val accepted = queue.receive()!!
        queue.release(accepted)
        assertEquals(TerminalInputQueue.OfferResult.ACCEPTED, queue.offer(ByteArray(10)))
        queue.cancel()
        assertEquals(TerminalInputQueue.OfferResult.CLOSED, queue.offer(byteArrayOf(3)))
    }

    @Test
    fun aSinglePasteLargerThanTheByteBudgetIsRejected() {
        val queue = TerminalInputQueue(capacity = 2, maxPendingBytes = 4)

        assertEquals(TerminalInputQueue.OfferResult.CAPACITY_EXCEEDED, queue.offer(ByteArray(5)))
        assertEquals(TerminalInputQueue.OfferResult.ACCEPTED, queue.offer(ByteArray(4)))
        queue.cancel()
    }
}
