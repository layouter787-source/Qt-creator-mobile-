package com.amatchstudio.code.ai

import com.amatchstudio.code.iui.Catalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UiInkTest {
    @Test
    fun `every colour the model may ask for exists`() {
        Catalog.colors.forEach { name -> assertNotNull(name, UiInk.named(name, true)); assertNotNull(name, UiInk.named(name, false)) }
        assertNull(UiInk.named("#ff0000", true))
    }

    @Test
    fun `different things get different colours and a sequence gets one`() {
        assertEquals(listOf("blue", "orange", "teal"), UiInk.series(listOf("Kotlin", "Java", "Swift")))
        assertNull(UiInk.series(listOf("Jan", "Fev", "Mar")))
        assertNull(UiInk.series(listOf("2023", "2024", "2025")))
        assertNull(UiInk.series(List(9) { "Item ${'a' + it}" }))
    }

    @Test
    fun `a crowded pie folds the smallest slices`() {
        val items = (1..12).map { Slice("n$it", it.toDouble()) }
        val folded = fold(items)
        assertEquals(8, folded.size)
        assertEquals(items.sumOf { it.second }, folded.sumOf { it.second }, 1e-9)
        assertEquals("gray", folded.last().color)
    }
}
