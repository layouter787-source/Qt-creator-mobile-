package com.amatchstudio.code.ide

import kotlin.test.Test
import kotlin.test.assertEquals

class ChangedLineTest {
    @Test
    fun theEditorGoesToTheFirstLineThatChanged() {
        assertEquals(2, firstChangedLine("a\nb\nc", "a\nX\nb\nc"))
        assertEquals(1, firstChangedLine("a\nb", "z\nb"))
        assertEquals(3, firstChangedLine("a\nb\n", "a\nb\nnova"))
        assertEquals(1, firstChangedLine("", "a"))
    }

    @Test
    fun theSuggestedProjectNameIsFree() {
        assertEquals("MyApp", firstFreeName("MyApp", setOf("Outro")))
        assertEquals("MyApp3", firstFreeName("MyApp", setOf("myapp", "MyApp2")))
    }
}
