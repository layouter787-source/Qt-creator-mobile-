package com.amatchstudio.code.ide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TerminalSelectionTest {
    private fun at(line: Long, col: Int) = TerminalPosition(line, col)
    private fun word(rows: List<String>, line: Long, col: Int, wrapped: Set<Long> = emptySet()): TerminalSelection =
        TerminalSelection.word(at(line, col), 10, 0L..rows.lastIndex.toLong(), { l, c -> TerminalSelection.isWord(rows[l.toInt()].padEnd(10)[c].code) }, { it in wrapped })

    @Test
    fun selectsWordsPathsAndSingleSymbols() {
        assertEquals(TerminalSelection(at(0, 3), at(0, 9)), word(listOf("cd ~/proj x"), 0, 5))
        assertEquals(TerminalSelection(at(0, 1), at(0, 2)), word(listOf("a│b"), 0, 1))
    }

    @Test
    fun followsWordsBrokenByTheScreenButNotSeparateLines() {
        val rows = listOf("ir https:/", "/amatch.co", "m/ab fim")
        assertEquals(TerminalSelection(at(0, 3), at(2, 4)), word(rows, 1, 4, wrapped = setOf(0, 1)))
        assertEquals(TerminalSelection(at(1, 0), at(1, 10)), word(rows, 1, 4))
    }

    @Test
    fun handlesSwapWhenTheyCrossAndNeverLeaveItEmpty() {
        val selection = TerminalSelection(at(4, 2), at(4, 6))
        assertEquals(TerminalSelection(at(4, 6), at(5, 1)) to false, selection.move(startHandle = true, to = at(5, 1)))
        assertEquals(TerminalSelection(at(3, 0), at(4, 2)) to true, selection.move(startHandle = false, to = at(3, 0)))
        assertNull(selection.move(startHandle = true, to = at(4, 6)))
    }

    @Test
    fun draggingAfterLongPressKeepsTheFirstWord() {
        val first = TerminalSelection(at(4, 5), at(4, 9))
        assertEquals(TerminalSelection(at(3, 1), at(4, 9)), first.union(TerminalSelection(at(3, 1), at(3, 4))))
        assertEquals(TerminalSelection(at(4, 5), at(6, 4)), first.union(TerminalSelection(at(6, 1), at(6, 4))))
    }

    @Test
    fun nudgeSkipsEmptySpaceAndGrowReachesEverything() {
        val text = mapOf(0L to 0, 1L to 5, 2L to 10, 3L to 4, 4L to 0, 5L to 3)
        fun at(line: Long, col: Int) = TerminalPosition(line, col)
        val length = { line: Long -> text.getValue(line) }
        val word = TerminalSelection(at(1, 2), at(1, 5))
        assertEquals(at(2, 0), word.nudge(false, 1, 10, 0L..5L, length).end)
        assertEquals(at(1, 1), word.nudge(true, -1, 10, 0L..5L, length).start)
        assertEquals(at(1, 5), TerminalSelection(at(1, 2), at(2, 0)).nudge(false, -1, 10, 0L..5L, length).end)

        val all = TerminalSelection(at(0, 0), at(5, 10))
        val line = TerminalSelection(at(3, 0), at(3, 2)).grow(10, all, { it == 2L }, { text[it] == 0 })
        assertEquals(TerminalSelection(at(2, 0), at(3, 10)), line)
        val block = line.grow(10, all, { it == 2L }, { text[it] == 0 })
        assertEquals(TerminalSelection(at(1, 0), at(3, 10)), block)
        assertEquals(all, block.grow(10, all, { it == 2L }, { text[it] == 0 }))
    }
}
