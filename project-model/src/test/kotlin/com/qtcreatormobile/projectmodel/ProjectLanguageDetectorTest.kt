package com.qtcreatormobile.projectmodel

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectLanguageDetectorTest {
    @Test
    fun `detects C C++ Java and Kotlin source files`() {
        assertEquals(
            setOf(Language.C, Language.CPP, Language.JAVA, Language.KOTLIN),
            ProjectLanguageDetector.detect(listOf("src/a.c", "src/b.cpp", "src/C.java", "src/D.kt")),
        )
    }
    @Test
    fun `ignores headers and documentation`() {
        assertEquals(emptySet(), ProjectLanguageDetector.detect(listOf("src/api.h", "README.md")))
    }
}
