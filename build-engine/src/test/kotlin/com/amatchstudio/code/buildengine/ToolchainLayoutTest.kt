package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ToolchainLayoutTest {
    @Test
    fun `each distinct toolchain gets its own non-overlapping subdirectory`() {
        val subdirs = Language.entries.map { ToolchainLayout.subdirFor(it) }
        assertEquals(3, subdirs.distinct().size)
    }

    @Test
    fun `c and cpp share the same toolchain`() {
        assertEquals(ToolchainLayout.subdirFor(Language.C), ToolchainLayout.subdirFor(Language.CPP))
        assertEquals(ToolchainLayout.mainBinaryNameFor(Language.C), ToolchainLayout.mainBinaryNameFor(Language.CPP))
    }

    @Test
    fun `jdk and Kotlin compiler have independent validation artifacts`() {
        assertNotEquals(ToolchainLayout.subdirFor(Language.JAVA), ToolchainLayout.subdirFor(Language.KOTLIN))
        assertEquals(PackagingLayout.JAVA_BINARY, ToolchainLayout.mainBinaryNameFor(Language.JAVA))
        assertEquals("lib/kotlin-compiler.jar", ToolchainLayout.mainBinaryNameFor(Language.KOTLIN))
    }
}
