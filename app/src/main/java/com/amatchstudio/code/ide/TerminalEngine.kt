package com.amatchstudio.code.ide

import java.util.concurrent.CopyOnWriteArraySet

/** Teclas especiais; os códigos coincidem com `amatch::term::Key` em terminal_core.h. */
enum class TerminalKey(val code: Int) {
    UP(1), DOWN(2), RIGHT(3), LEFT(4), HOME(5), END(6), PAGE_UP(7), PAGE_DOWN(8), INSERT(9), DELETE(10),
    ENTER(11), TAB(12), BACKSPACE(13), ESCAPE(14),
    F1(20), F2(21), F3(22), F4(23), F5(24), F6(25), F7(26), F8(27), F9(28), F10(29), F11(30), F12(31),
}

object TerminalModifiers {
    const val SHIFT = 1
    const val ALT = 2
    const val CTRL = 4
}

enum class TerminalMouseAction(val code: Int) { PRESS(0), RELEASE(1), MOVE(2), WHEEL_UP(3), WHEEL_DOWN(4) }

object TerminalAttributes {
    const val BOLD = 1
    const val ITALIC = 4
    const val UNDERLINE = 8
    const val STRIKE = 128
    const val WIDE = 256
    const val WIDE_TAIL = 512
}

sealed interface TerminalEvent {
    data class Title(val text: String) : TerminalEvent
    data object Bell : TerminalEvent
    data class Clipboard(val text: String) : TerminalEvent
    data class OpenUrl(val url: String) : TerminalEvent
}

/** Fotografia do estado do terminal num instante. As linhas são absolutas (ver terminal_core.h). */
class TerminalState {
    internal val raw = LongArray(16)
    val rows get() = raw[0].toInt()
    val cols get() = raw[1].toInt()
    val cursorRow get() = raw[2].toInt()
    val cursorCol get() = raw[3].toInt()
    val cursorVisible get() = raw[4] != 0L
    val cursorShape get() = raw[5].toInt()
    val altScreen get() = raw[6] != 0L
    val mouseMode get() = raw[7].toInt()
    val firstLine get() = raw[8]
    val screenTop get() = raw[9]
    val synchronizedOutput get() = raw[10] != 0L
    val alternateScroll get() = raw[12] != 0L
}

/** Dono de um terminal nativo. Seguro para usar a partir de qualquer thread. */
class TerminalEngine(rows: Int, cols: Int, history: Int = 10_000) {
    private val handle = TerminalEngineBridge.create(rows, cols, history)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    init { TerminalEngineBridge.setPalette(handle, DEFAULT_PALETTE) }

    /** [listener] corre na thread que alimentou o terminal; deve só pedir um novo desenho. */
    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }
    private fun changed() = listeners.forEach { it() }

    fun setPalette(colors: IntArray) {
        TerminalEngineBridge.setPalette(handle, colors)
        changed()
    }

    /** Devolve a resposta que o terminal tem de enviar ao programa, se houver. */
    fun feed(data: ByteArray, count: Int = data.size): ByteArray? =
        TerminalEngineBridge.feed(handle, data, count).also { changed() }

    fun takeEvents(): List<TerminalEvent> = TerminalEngineBridge.takeEvents(handle)?.mapNotNull { event ->
        val text = String(event, 1, event.size - 1, Charsets.UTF_8)
        when (event[0].toInt()) {
            1 -> TerminalEvent.Title(text)
            2 -> TerminalEvent.Bell
            3 -> TerminalEvent.Clipboard(text)
            4 -> TerminalEvent.OpenUrl(text)
            else -> null
        }
    }.orEmpty()

    fun resize(rows: Int, cols: Int) { TerminalEngineBridge.resize(handle, rows, cols); changed() }
    fun clearHistory() { TerminalEngineBridge.clearHistory(handle); changed() }
    fun read(state: TerminalState): Boolean = TerminalEngineBridge.state(handle, state.raw)

    /** Copia as células (4 inteiros cada) e devolve o número de colunas, ou 0 se [output] for pequeno. */
    fun snapshot(top: Long, rows: Int, output: IntArray): Int = TerminalEngineBridge.snapshot(handle, top, rows, output)
    fun grapheme(text: Int): String = TerminalEngineBridge.grapheme(handle, text).asText()
    fun link(id: Int): String? = TerminalEngineBridge.link(handle, id)?.asText()
    fun text(startLine: Long, startCol: Int, endLine: Long, endCol: Int): String =
        TerminalEngineBridge.text(handle, startLine, startCol, endLine, endCol).asText()

    fun encodeKey(key: TerminalKey, modifiers: Int = 0): ByteArray = TerminalEngineBridge.encodeKey(handle, key.code, modifiers).orNone()
    fun encodeChar(codePoint: Int, modifiers: Int = 0): ByteArray = TerminalEngineBridge.encodeChar(handle, codePoint, modifiers).orNone()
    fun encodePaste(text: String): ByteArray = TerminalEngineBridge.encodePaste(handle, text.toByteArray()).orNone()
    fun encodeFocus(focused: Boolean): ByteArray = TerminalEngineBridge.encodeFocus(handle, focused).orNone()
    fun encodeMouse(action: TerminalMouseAction, row: Int, col: Int, button: Int = 0): ByteArray =
        TerminalEngineBridge.encodeMouse(handle, action.code, button, row, col, 0).orNone()

    fun destroy() {
        listeners.clear()
        TerminalEngineBridge.destroy(handle)
    }

    private fun ByteArray?.asText() = this?.toString(Charsets.UTF_8).orEmpty()
    private fun ByteArray?.orNone() = this ?: NO_BYTES

    companion object {
        private val NO_BYTES = ByteArray(0)

        /** Texto, fundo e as 16 cores ANSI. */
        val DEFAULT_PALETTE = longArrayOf(
            0xFFD7DCE5, 0xFF0F1115,
            0xFF1C2029, 0xFFF0717A, 0xFF7FD1A0, 0xFFE8C07A, 0xFF6EA8FE, 0xFFC79BF2, 0xFF63D3D8, 0xFFC9D1DC,
            0xFF5B6475, 0xFFFF8C94, 0xFF9BE8B8, 0xFFFFD58F, 0xFF93C0FF, 0xFFDAB6FF, 0xFF8BEAEE, 0xFFFFFFFF,
        ).map { it.toInt() }.toIntArray()
    }
}
