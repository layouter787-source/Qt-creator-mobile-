package com.amatchstudio.code.ide

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionMenuTest {
    private fun steps(text: String, start: Int, end: Int, count: Int): List<String> {
        var range = start until end
        return List(count) {
            range = expandSelection(text, range.first, range.last + 1)
            text.substring(range)
        }
    }

    @Test
    fun growsFromWordToTheWholeFile() {
        val text = "fun a() {\n    print(\"olá mundo\", b[1])\n}\n"
        val at = text.indexOf("mundo") + 2
        assertEquals(
            listOf("mundo", "olá mundo", "\"olá mundo\"", "\"olá mundo\", b[1]", "(\"olá mundo\", b[1])", "print(\"olá mundo\", b[1])"),
            steps(text, at, at, 6),
        )
        assertEquals(text, steps(text, at, at, 12).last())
    }

    @Test
    fun survivesUnbalancedAndEmptyText() {
        assertEquals("", steps("", 0, 0, 1).last())
        assertEquals(")] \"x", steps(")] \"x", 4, 4, 4).last())
        assertEquals("a(b", steps("a(b", 2, 3, 2).last())
    }

    @Test
    fun historyKeepsTheNewestOnceEach() {
        ClipHistory.clear()
        repeat(20) { ClipHistory.add("t$it") }
        ClipHistory.add("t10")
        ClipHistory.add(" ")
        assertEquals("t10", ClipHistory.all().first())
        assertEquals(15, ClipHistory.all().size)
        assertEquals(1, ClipHistory.all().count { it == "t10" })
        ClipHistory.clear()
    }
}
