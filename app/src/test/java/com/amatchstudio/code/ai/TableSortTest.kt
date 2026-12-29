package com.amatchstudio.code.ai

import kotlin.test.Test
import kotlin.test.assertEquals

class TableSortTest {
    @Test
    fun numbersSortByValueAndTextByName() {
        val rows = listOf(listOf("b", "10 MB"), listOf("A", "2,1 MB"), listOf("c", "0 MB"))
        assertEquals(listOf("c", "A", "b"), sortRows(rows, 1, false).map { it[0] })
        assertEquals(listOf("c", "b", "A"), sortRows(rows, 0, true).map { it[0] })
        assertEquals("82 bytes" to "5%", "82" + unitSuffix("bytes") to "5" + unitSuffix("%"))
    }
}
