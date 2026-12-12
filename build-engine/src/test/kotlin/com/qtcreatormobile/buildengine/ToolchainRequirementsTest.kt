package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.TargetSources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolchainRequirementsTest {
    @Test
    fun `native sources do not require javac kotlinc or dexer`() {
        val result = ToolchainRequirements.from(TargetSources(cpp = listOf("src/main.cpp")))
        assertTrue(result.needsNative)
        assertFalse(result.needsJava)
        assertFalse(result.needsKotlin)
        assertFalse(result.needsDexer)
    }
    @Test
    fun `Java sources require Java compiler but not Kotlin compiler`() {
        val result = ToolchainRequirements.from(TargetSources(java = listOf("src/Main.java")))
        assertFalse(result.needsNative)
        assertTrue(result.needsJava)
        assertFalse(result.needsKotlin)
        assertTrue(result.needsDexer)
    }
    @Test
    fun `Kotlin sources require Kotlin compiler but not javac`() {
        val result = ToolchainRequirements.from(TargetSources(kotlin = listOf("src/Main.kt")))
        assertFalse(result.needsJava)
        assertTrue(result.needsKotlin)
        assertTrue(result.needsDexer)
    }
}
