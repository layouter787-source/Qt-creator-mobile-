package com.amatchstudio.code.ide

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock

/**
 * Com o ecrã apagado o processador adormece e uma descarga ou um agente ficaria parado. Enquanto algum
 * terminal escrever, mantém-se acordado; [HOLD_MILLIS] depois da última escrita, larga-se sozinho.
 */
internal object TerminalAwake {
    private const val HOLD_MILLIS = 10 * 60_000L
    private const val RENEW_MILLIS = 30_000L

    private var lock: PowerManager.WakeLock? = null
    private var renewedAt = 0L

    /** Chamado a cada leitura do PTY; só renova de [RENEW_MILLIS] em [RENEW_MILLIS]. */
    @Synchronized
    fun outputArrived(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (lock != null && now - renewedAt < RENEW_MILLIS) return
        renewedAt = now
        runCatching {
            val held = lock ?: (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amatch:terminal")
                .apply { setReferenceCounted(false) }
                .also { lock = it }
            held.acquire(HOLD_MILLIS)
        }
    }

    /** Fechou-se o último terminal. */
    @Synchronized
    fun release() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null
    }
}
