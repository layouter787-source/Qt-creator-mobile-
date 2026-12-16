package com.amatchstudio.code.ide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeSyntaxEngineTest {
    private fun token(source: String, file: String, value: String): CodeToken =
        CodeSyntaxEngine.tokenize(file, source).first { source.substring(it.start, it.end) == value }

    @Test
    fun `recognizes CMake commands arguments variables and generator expressions`() {
        val source = """
            cmake_minimum_required(VERSION 3.22)
            project(AMatch LANGUAGES C CXX)
            set(CMAKE_CXX_STANDARD 20)
            target_link_libraries(app PRIVATE ${ANDROID_LOG_LIB} $<IF:$<BOOL:${ANDROID}>,log,>)
        """.trimIndent()

        assertEquals(CodeTokenKind.FUNCTION, token(source, "CMakeLists.txt", "cmake_minimum_required").kind)
        assertEquals(CodeTokenKind.LITERAL, token(source, "CMakeLists.txt", "VERSION").kind)
        assertEquals(CodeTokenKind.PROPERTY, token(source, "CMakeLists.txt", "CMAKE_CXX_STANDARD").kind)
        assertEquals(CodeTokenKind.PROPERTY, token(source, "CMakeLists.txt", "${ANDROID_LOG_LIB}").kind)
        assertEquals(CodeTokenKind.MACRO, token(source, "CMakeLists.txt", "$<IF:$<BOOL:${ANDROID}>,log,>").kind)
    }

    @Test
    fun `CMake bracket comments do not leak keyword coloring`() {
        val source = """
            #[=[
            if(THIS_IS_A_COMMENT)
              target_link_libraries(nope PRIVATE missing)
            ]=]
            if(ANDROID)
              add_library(core STATIC core.cpp)
            endif()
        """.trimIndent()
        val tokens = CodeSyntaxEngine.tokenize("CMakeLists.txt", source)

        val commented = source.indexOf("if(THIS_IS_A_COMMENT)")
        val comment = tokens.first { it.start <= commented && it.end > commented }
        val realCommand = token(source, "CMakeLists.txt", "add_library")

        assertEquals(CodeTokenKind.COMMENT, comment.kind)
        assertEquals(CodeTokenKind.FUNCTION, realCommand.kind)
    }

    @Test
    fun `supports bracket arguments with equals delimiters`() {
        val source = "set(SCRIPT [==[message(THIS_IS_TEXT)\nnot_a_command]==])"
        val value = token(source, "CMakeLists.txt", "[==[message(THIS_IS_TEXT)\nnot_a_command]==]")
        assertEquals(CodeTokenKind.STRING, value.kind)
    }

    @Test
    fun `CMakeLists comment commands use hash rather than slash comments`() {
        assertEquals("#", CodeSyntaxEngine.lineComment("CMakeLists.txt"))
        assertEquals("#", CodeSyntaxEngine.lineComment("module.cmake"))
        assertEquals("/*" to "*/", CodeSyntaxEngine.blockComments("Main.kt"))
        assertEquals("" to "", CodeSyntaxEngine.blockComments("CMakeLists.txt"))
    }

    @Test
    fun `maps editor languages and compound build script names`() {
        assertEquals("cmake", CodeSyntaxEngine.languageId("CMakeLists.txt"))
        assertEquals("cmake", CodeSyntaxEngine.languageId("cmake/Android.cmake"))
        assertEquals("kotlin", CodeSyntaxEngine.languageId("build.gradle.kts"))
        assertEquals("groovy", CodeSyntaxEngine.languageId("build.gradle"))
        assertEquals("cpp", CodeSyntaxEngine.languageId("native/engine.cpp"))
        assertEquals("typescript", CodeSyntaxEngine.languageId("ui/main.tsx"))
        assertEquals("python", CodeSyntaxEngine.languageId("tools/build.py"))
    }

    @Test
    fun `completion vocabulary includes CMake commands and expressions`() {
        val completions = CodeSyntaxEngine.completionWords("CMakeLists.txt")
        assertTrue("target_link_libraries" in completions)
        assertTrue("cmake_minimum_required" in completions)
        assertTrue("INTERFACE" in completions)
        assertTrue("VERSION_LESS" in completions)
    }

    @Test
    fun `strings and comments keep embedded keywords out of code tokens`() {
        val source = """val text = "if(ANDROID)"; // target_link_libraries(fake)
            val result = true
        """
        val tokens = CodeSyntaxEngine.tokenize("Main.kt", source)
        val stringText = source.indexOf("if(ANDROID)")
        val commentText = source.indexOf("target_link_libraries")
        assertEquals(CodeTokenKind.STRING, tokens.first { it.start <= stringText && it.end > stringText }.kind)
        assertEquals(CodeTokenKind.COMMENT, tokens.first { it.start <= commentText && it.end > commentText }.kind)
        assertEquals(CodeTokenKind.LITERAL, token(source, "Main.kt", "true").kind)
    }
}
