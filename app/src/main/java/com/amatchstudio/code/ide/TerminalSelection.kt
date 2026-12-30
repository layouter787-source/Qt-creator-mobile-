package com.amatchstudio.code.ide

/** Fronteira entre células: [col] vai de 0 ao número de colunas. As linhas são absolutas. */
internal data class TerminalPosition(val line: Long, val col: Int) : Comparable<TerminalPosition> {
    override fun compareTo(other: TerminalPosition) = compareValuesBy(this, other, { it.line }, { it.col })
}

/** Texto entre duas fronteiras; o fim não está incluído. */
internal data class TerminalSelection(val start: TerminalPosition, val end: TerminalPosition) {
    val isEmpty get() = start >= end

    operator fun contains(position: TerminalPosition) = position >= start && position < end

    /** Junta outra palavra sem perder a primeira, para qualquer dos lados. */
    fun union(other: TerminalSelection) = TerminalSelection(minOf(start, other.start), maxOf(end, other.end))

    /** Arrasta uma das pontas; se passar a outra, trocam de papel. Devolve null se nada ficasse selecionado. */
    fun move(startHandle: Boolean, to: TerminalPosition): Pair<TerminalSelection, Boolean>? {
        val fixed = if (startHandle) end else start
        return when {
            to == fixed -> null
            to < fixed -> TerminalSelection(to, fixed) to true
            else -> TerminalSelection(fixed, to) to false
        }
    }

    /** Anda uma célula com uma ponta; o vazio depois do fim do texto ([length]) salta-se. */
    fun nudge(startHandle: Boolean, step: Int, cols: Int, lines: LongRange, length: (Long) -> Int): TerminalSelection {
        val at = if (startHandle) start else end
        val moved = when {
            step < 0 && at.col > 0 -> at.copy(col = minOf(at.col, length(at.line) + 1) - 1)
            step < 0 -> if (at.line > lines.first) TerminalPosition(at.line - 1, length(at.line - 1)) else at
            at.col < minOf(cols, length(at.line)) -> at.copy(col = at.col + 1)
            else -> if (at.line < lines.last) TerminalPosition(at.line + 1, 0) else at
        }
        return if (startHandle) copy(start = moved) else copy(end = moved)
    }

    /** Passo seguinte: linha completa, bloco entre linhas vazias e [all]. */
    fun grow(cols: Int, all: TerminalSelection, joined: (Long) -> Boolean, blank: (Long) -> Boolean): TerminalSelection {
        var first = start.line
        var last = if (end.col == 0 && end.line > start.line) end.line - 1 else end.line
        while (first > all.start.line && joined(first - 1)) first--
        while (last < all.end.line && joined(last)) last++
        val line = TerminalSelection(TerminalPosition(first, 0), TerminalPosition(last, cols))
        if (line != this) return line
        while (first > all.start.line && !blank(first - 1)) first--
        while (last < all.end.line && !blank(last + 1)) last++
        val block = TerminalSelection(TerminalPosition(first, 0), TerminalPosition(last, cols))
        return if (block != this) block else all
    }

    companion object {
        fun isWord(codePoint: Int) = Character.isLetterOrDigit(codePoint) || (codePoint in 1..127 && codePoint.toChar() in "_-./~:@%+=#?&\\")

        /**
         * Palavra, caminho ou ligação à volta de [at], mesmo que o ecrã a tenha partido em várias linhas.
         * [word] diz se a célula faz parte de uma palavra; [joined] se a linha continua na seguinte.
         */
        fun word(
            at: TerminalPosition,
            cols: Int,
            lines: LongRange,
            word: (Long, Int) -> Boolean,
            joined: (Long) -> Boolean,
        ): TerminalSelection {
            var start = at
            var end = at.copy(col = at.col + 1)
            if (word(at.line, at.col)) {
                while (true) {
                    start = when {
                        start.col > 0 && word(start.line, start.col - 1) -> start.copy(col = start.col - 1)
                        start.col == 0 && start.line > lines.first && joined(start.line - 1) && word(start.line - 1, cols - 1) ->
                            TerminalPosition(start.line - 1, cols - 1)
                        else -> break
                    }
                }
                while (true) {
                    end = when {
                        end.col < cols && word(end.line, end.col) -> end.copy(col = end.col + 1)
                        end.col == cols && end.line < lines.last && joined(end.line) && word(end.line + 1, 0) ->
                            TerminalPosition(end.line + 1, 1)
                        else -> break
                    }
                }
            }
            return TerminalSelection(start, end)
        }
    }
}
