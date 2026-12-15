package com.qtcreatormobile.app.ide

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel

/** Bounded terminal input queue. Pending bytes include the chunk currently being written. */
internal class TerminalInputQueue(
    capacity: Int,
    private val maxPendingBytes: Int,
) {
    enum class OfferResult { ACCEPTED, CAPACITY_EXCEEDED, CLOSED }

    private val channel = Channel<ByteArray>(capacity)
    private val pendingBytes = AtomicInteger(0)
    private val cancelled = AtomicBoolean(false)

    init {
        require(capacity > 0)
        require(maxPendingBytes > 0)
    }

    fun offer(bytes: ByteArray): OfferResult {
        if (cancelled.get()) return OfferResult.CLOSED
        if (bytes.isEmpty()) return OfferResult.ACCEPTED
        if (bytes.size > maxPendingBytes || !reserve(bytes.size)) {
            return OfferResult.CAPACITY_EXCEEDED
        }

        val copy = try {
            bytes.copyOf()
        } catch (error: Throwable) {
            pendingBytes.addAndGet(-bytes.size)
            throw error
        }
        val result = channel.trySend(copy)
        if (result.isSuccess) return OfferResult.ACCEPTED

        pendingBytes.addAndGet(-bytes.size)
        return if (result.isClosed) OfferResult.CLOSED else OfferResult.CAPACITY_EXCEEDED
    }

    suspend fun receive(): ByteArray? = channel.receiveCatching().getOrNull()

    fun release(bytes: ByteArray) {
        val remaining = pendingBytes.addAndGet(-bytes.size)
        check(remaining >= 0) { "Terminal input queue released more bytes than it reserved." }
    }

    fun cancel() {
        if (cancelled.compareAndSet(false, true)) channel.cancel()
    }

    private fun reserve(bytes: Int): Boolean {
        while (true) {
            val pending = pendingBytes.get()
            if (bytes > maxPendingBytes - pending) return false
            if (pendingBytes.compareAndSet(pending, pending + bytes)) return true
        }
    }
}
