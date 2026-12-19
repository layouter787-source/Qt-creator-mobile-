package com.amatchstudio.code.ide

import java.io.ByteArrayOutputStream
import java.net.URI

internal data class TerminalShellIntegrationEvent(
    val workingDirectory: String? = null,
    val commandRunning: Boolean? = null,
    val exitCode: Int? = null,
)

/**
 * Reads a small, bounded subset of OSC shell-integration records from the PTY byte stream.
 *
 * The original bytes are still passed unchanged to the VT emulator. This parser only observes
 * metadata; it never executes commands, opens URLs, or changes the clipboard.
 */
internal class TerminalShellIntegrationParser(
    private val onEvent: (TerminalShellIntegrationEvent) -> Unit,
) {
    private var pendingEscape = false
    private var inOsc = false
    private var oscEscape = false
    private var droppingOversizedOsc = false
    private val osc = ByteArrayOutputStream()
    private val maximumOscBytes = 8192

    fun accept(bytes: ByteArray, length: Int = bytes.size) {
        require(length in 0..bytes.size) { "Invalid terminal output length." }
        for (index in 0 until length) {
            val value = bytes[index].toInt() and 0xff
            if (!inOsc) {
                if (pendingEscape) {
                    pendingEscape = false
                    if (value == ']'.code) {
                        inOsc = true
                        oscEscape = false
                        droppingOversizedOsc = false
                        osc.reset()
                    } else if (value == 0x1b) {
                        pendingEscape = true
                    }
                    continue
                }
                if (value == 0x1b) pendingEscape = true
                continue
            }

            if (droppingOversizedOsc) {
                if (value == 0x07 || (oscEscape && value == '\\'.code)) {
                    finishOsc()
                } else {
                    oscEscape = value == 0x1b
                }
                continue
            }

            if (oscEscape) {
                oscEscape = false
                if (value == '\\'.code) {
                    finishOsc()
                    continue
                }
                appendOsc(0x1b)
            }

            when (value) {
                0x07 -> finishOsc()
                0x1b -> oscEscape = true
                else -> appendOsc(value)
            }
        }
    }

    fun reset() {
        pendingEscape = false
        inOsc = false
        oscEscape = false
        droppingOversizedOsc = false
        osc.reset()
    }

    private fun appendOsc(value: Int) {
        if (osc.size() >= maximumOscBytes) {
            droppingOversizedOsc = true
            osc.reset()
            return
        }
        osc.write(value)
    }

    private fun finishOsc() {
        if (!droppingOversizedOsc) parseOsc(osc.toByteArray().toString(Charsets.UTF_8))
        inOsc = false
        oscEscape = false
        droppingOversizedOsc = false
        osc.reset()
    }

    private fun parseOsc(value: String) {
        when {
            value.startsWith("633;P;Cwd=") -> {
                val path = value.substringAfter("633;P;Cwd=")
                if (validPath(path)) onEvent(TerminalShellIntegrationEvent(workingDirectory = path))
            }
            value == "633;C" -> onEvent(TerminalShellIntegrationEvent(commandRunning = true))
            value == "633;D" -> onEvent(TerminalShellIntegrationEvent(commandRunning = false))
            value.startsWith("633;D;") -> {
                val exitCode = value.substringAfter("633;D;").toIntOrNull()
                onEvent(TerminalShellIntegrationEvent(commandRunning = false, exitCode = exitCode))
            }
            value.startsWith("7;file://") -> {
                val path = runCatching { URI(value.substringAfter("7;")).path }.getOrNull()
                if (!path.isNullOrBlank() && validPath(path)) {
                    onEvent(TerminalShellIntegrationEvent(workingDirectory = path))
                }
            }
        }
    }

    private fun validPath(path: String): Boolean =
        path.isNotBlank() &&
            path.length <= 4096 &&
            path.startsWith("/") &&
            path.none { it.code < 0x20 || it.code == 0x7f }
}
