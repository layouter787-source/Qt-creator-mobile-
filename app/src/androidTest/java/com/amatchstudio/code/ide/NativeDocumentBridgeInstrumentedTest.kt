package com.amatchstudio.code.ide

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeDocumentBridgeInstrumentedTest {
    @Test
    fun nativeDocumentUsesUtf16OffsetsAndKeepsUndoTransactions() {
        val handle = NativeDocumentBridge.create()
        assertTrue(handle != 0L)
        try {
            assertTrue(NativeDocumentBridge.reset(handle, "A😀needle"))
            assertTrue(NativeDocumentBridge.beginTransaction(handle))
            assertTrue(NativeDocumentBridge.replace(handle, 3, 9, "found"))
            assertTrue(NativeDocumentBridge.endTransaction(handle))

            assertEquals("A😀found", NativeDocumentBridge.snapshot(handle))
            assertArrayEquals(intArrayOf(3), NativeDocumentBridge.findAll(handle, "found", true))
            assertTrue(NativeDocumentBridge.undo(handle))
            assertEquals("A😀needle", NativeDocumentBridge.snapshot(handle))
            assertTrue(NativeDocumentBridge.redo(handle))
            assertEquals("A😀found", NativeDocumentBridge.snapshot(handle))
        } finally {
            NativeDocumentBridge.close(handle)
        }

        assertTrue(!NativeDocumentBridge.canUndo(handle))
        assertTrue(NativeDocumentBridge.snapshot(handle) == null)
    }

    @Test
    fun nativeTokenizerAndCompletionUseTheCppCore() {
        val handle = NativeDocumentBridge.create()
        assertTrue(handle != 0L)
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            NativeSyntaxAssets.ensureLoaded(context)
            context.assets.list("grammars").orEmpty().forEach { name ->
                val json = context.assets.open("grammars/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
                assertTrue("Invalid bundled grammar: $name", NativeDocumentBridge.registerGrammar(json))
            }
            SyntaxThemePresets.forEach { preset ->
                assertTrue("Bundled theme not loaded: ${preset.id}", syntaxTheme(preset.id).scopeRules.isNotEmpty())
            }
            assertTrue(NativeDocumentBridge.reset(handle, "fun greet() = \"ok\""))
            val packedTokens = NativeDocumentBridge.tokenize(handle, "Main.kt")
            val quadruples = packedTokens.tokens.asList().chunked(4)
            assertTrue(quadruples.any { it.size == 4 && it[2] == 0 }) // keyword
            assertTrue(quadruples.any { it.size == 4 && it[2] == 2 }) // function
            assertTrue(packedTokens.scopes.any { it.startsWith("source.kotlin keyword.control.kotlin") })
            assertTrue(packedTokens.scopes.any { it.startsWith("source.kotlin string.quoted.double.kotlin") })
            val scopedKeyword = syntaxTokenStyle(
                syntaxTheme("dark_plus"),
                0,
                "source.kotlin keyword.control.kotlin",
            )
            assertEquals(android.graphics.Color.parseColor("#C586C0"), scopedKeyword.foreground ?: 0)
            val scopedString = syntaxTokenStyle(
                syntaxTheme("dark_plus"),
                6,
                "source.kotlin string.quoted.double.kotlin",
            )
            assertEquals(android.graphics.Color.parseColor("#CE9178"), scopedString.foreground ?: 0)
            val suggestions = NativeDocumentBridge.complete(handle, "Main.kt", 6, "gr", 8)
            assertTrue(suggestions?.contains("greet") == true)
        } finally {
            NativeDocumentBridge.close(handle)
        }
    }

    @Test
    fun nativeSyntaxAndCompletionSkipDocumentsAboveTheirLimits() {
        val handle = NativeDocumentBridge.create()
        assertTrue(handle != 0L)
        try {
            assertTrue(NativeDocumentBridge.reset(handle, "x".repeat(500_001)))
            assertNull(NativeDocumentBridge.tokenize(handle, "Large.kt"))
            assertNull(NativeDocumentBridge.complete(handle, "Large.kt", 500_001, "xx", 8))
        } finally {
            NativeDocumentBridge.close(handle)
        }
    }
}
