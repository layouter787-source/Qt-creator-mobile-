package com.amatchstudio.code.iui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QdlCoreTest {
    @Test
    fun catalogIncludesLayoutDataAndInteractiveComponents() {
        assertTrue(Catalog.isComponent("card"))
        assertTrue(Catalog.isComponent("table"))
        assertTrue(Catalog.isComponent("slider"))
        assertTrue(Catalog.isComponent("checkbox"))
    }

    @Test
    fun compilerKeepsClosedComponentsDuringAnIncompleteStream() {
        val parsed = Qdl.parse(
            "<card title=\"Resumo\"><text>Base</text></card><card",
            complete = false,
        )

        assertTrue(parsed.nodes.any { it is Element && it.name == "card" })
        assertFalse(parsed.diagnostics.any { it.code == "unclosed_tag" })
    }
}
