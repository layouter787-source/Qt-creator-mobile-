package com.amatchstudio.code.ide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeSyntaxEngineTest {
    private val dollar = '$'

    private fun token(source: String, file: String, value: String): CodeToken =
        CodeSyntaxEngine.tokenize(file, source).first { source.substring(it.start, it.end) == value }

    @Test
    fun `recognizes CMake commands arguments variables and generator expressions`() {
        val variable = dollar + "{ANDROID_LOG_LIB}"
        val generator = dollar + "<IF:" + dollar + "<BOOL:" + dollar + "{ANDROID}>,log,>"
        val source = """
            cmake_minimum_required(VERSION 3.22)
            project(AMatch LANGUAGES C CXX)
            set(CMAKE_CXX_STANDARD 20)
            target_link_libraries(app PRIVATE ${dollar}{ANDROID_LOG_LIB} ${dollar}<IF:${dollar}<BOOL:${dollar}{ANDROID}>,log,>)
        """.trimIndent()

        assertEquals(CodeTokenKind.FUNCTION, token(source, "CMakeLists.txt", "cmake_minimum_required").kind)
        assertEquals(CodeTokenKind.LITERAL, token(source, "CMakeLists.txt", "VERSION").kind)
        assertEquals(CodeTokenKind.LITERAL, token(source, "CMakeLists.txt", "LANGUAGES").kind)
        assertEquals(CodeTokenKind.PROPERTY, token(source, "CMakeLists.txt", "CMAKE_CXX_STANDARD").kind)
        assertEquals(CodeTokenKind.PROPERTY, token(source, "CMakeLists.txt", variable).kind)
        assertEquals(CodeTokenKind.MACRO, token(source, "CMakeLists.txt", generator).kind)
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

        assertEquals(CodeTokenKind.COMMENT, comment.kind)
        assertEquals(CodeTokenKind.FUNCTION, token(source, "CMakeLists.txt", "add_library").kind)
        assertEquals(CodeTokenKind.KEYWORD, token(source, "CMakeLists.txt", "if").kind)
        assertEquals(CodeTokenKind.KEYWORD, token(source, "CMakeLists.txt", "endif").kind)
    }

    @Test
    fun `supports bracket arguments with equals delimiters`() {
        val bracketValue = "[==[message(THIS_IS_TEXT)\nnot_a_command]==]"
        val source = "set(SCRIPT " + bracketValue + ")"
        assertEquals(CodeTokenKind.STRING, token(source, "CMakeLists.txt", bracketValue).kind)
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
        assertEquals("dockerfile", CodeSyntaxEngine.languageId("Dockerfile"))
        assertEquals("make", CodeSyntaxEngine.languageId("Makefile"))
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
    @Test
    fun `HTML comments do not get parsed as tags and attributes`() {
        val source = """<!-- <fake value="not-attribute"> --> <manifest package="com.example">"""
        val tokens = CodeSyntaxEngine.tokenize("AndroidManifest.xml", source)
        val commentStart = source.indexOf("<fake")
        val comment = tokens.first { it.start <= commentStart && it.end > commentStart }
        val tagStart = source.indexOf("manifest")
        val tag = tokens.first { it.start <= tagStart && it.end > tagStart }

        assertEquals(CodeTokenKind.COMMENT, comment.kind)
        assertEquals(CodeTokenKind.TAG, tag.kind)
    }

    @Test
    fun `highlights Dockerfile and Makefile instruction keywords`() {
        val dockerSource = """FROM alpine:latest
RUN echo hello
COPY app /app"""
        val makeSource = """all: app
include config.mk
.PHONY: clean"""

        assertEquals(CodeTokenKind.KEYWORD, token(dockerSource, "Dockerfile", "FROM").kind)
        assertEquals(CodeTokenKind.KEYWORD, token(dockerSource, "Dockerfile", "RUN").kind)
        assertEquals(CodeTokenKind.KEYWORD, token(makeSource, "Makefile", "include").kind)
    }


    @Test
    fun `CMake indentation follows nested control blocks and closing commands`() {
        assertEquals("    ", CodeSyntaxEngine.cmakeIndent("if(ANDROID)", "", "", 4))
        assertEquals("        ", CodeSyntaxEngine.cmakeIndent("  if(ANDROID)", "", "    ", 4))
        assertEquals("", CodeSyntaxEngine.cmakeIndent("    endif()", "", "    ", 4))
        assertEquals("    ", CodeSyntaxEngine.cmakeIndent("add_library(app STATIC src.cpp)", "endif()", "    ", 4))
        assertEquals("    ", CodeSyntaxEngine.cmakeIndent("if(ANDROID)", "endif()", "", 4))
    }


    @Test
    fun `Markdown fenced code uses the nested language grammar` {
        val fence = 96.toChar().toString().repeat(3)
        val newline = 10.toChar().toString()
        val source = "# Native example" + newline + fence + "cpp" + newline +
            "int main() { return 0; }" + newline + fence
        assertEquals(CodeTokenKind.TAG, token(source, "README.md", "# Native example").kind)
        assertEquals(CodeTokenKind.KEYWORD, token(source, "README.md", "return").kind)
        assertEquals(CodeTokenKind.MACRO, token(source, "README.md", fence + "cpp").kind)
    }

    @Test
    fun `JSX and TSX tag attributes are highlighted separately` {
        val source = """const view = <Button title="Save" />;"""
        assertEquals(CodeTokenKind.TAG, token(source, "App.tsx", "Button").kind)
        assertEquals(CodeTokenKind.ATTRIBUTE, token(source, "App.tsx", "title").kind)
        assertEquals(CodeTokenKind.STRING, token(source, "App.tsx", "\"Save\"").kind)
    }

    @Test
    fun `TeX commands and language-specific comment markers are recognized` {
        val slash = 92.toChar().toString()
        val source = slash + "section{Overview}"
        assertEquals(CodeTokenKind.MACRO, token(source, "paper.tex", slash + "section").kind)
        assertEquals("%", CodeSyntaxEngine.lineComment("paper.tex"))
        assertEquals(";", CodeSyntaxEngine.lineComment("startup.s"))
    }


    @Test
    fun `line and block comment markers match markup and stylesheet dialects`() {
        assertEquals("", CodeSyntaxEngine.lineComment("styles.css"))
        assertEquals("//", CodeSyntaxEngine.lineComment("styles.scss"))
        assertEquals("//", CodeSyntaxEngine.lineComment("styles.less"))
        assertEquals("", CodeSyntaxEngine.lineComment("AndroidManifest.xml"))
        assertEquals("", CodeSyntaxEngine.lineComment("README.md"))
        assertEquals("//", CodeSyntaxEngine.lineComment("settings.jsonc"))
        assertEquals("", CodeSyntaxEngine.lineComment("settings.json"))
        assertEquals("#", CodeSyntaxEngine.lineComment("config.ex"))
        assertEquals("#", CodeSyntaxEngine.lineComment("schema.graphql"))
        assertEquals("/*" to "*/", CodeSyntaxEngine.blockComments("styles.css"))
        assertEquals("<!--" to "-->", CodeSyntaxEngine.blockComments("AndroidManifest.xml"))
        assertEquals("<!--" to "-->", CodeSyntaxEngine.blockComments("README.md"))
    }

    @Test
    fun `SCSS line comments do not leak into CSS syntax`() {
        val scss = ".card { // hide this rule\\n color: red; }"
        val css = ".card { // not a CSS comment\\n color: red; }"
        assertEquals(CodeTokenKind.COMMENT, token(scss, "theme.scss", "// hide this rule").kind)
        assertTrue(CodeSyntaxEngine.tokenize("theme.css", css).none { css.substring(it.start, it.end) == "// not a CSS comment" })
    }

    @Test
    fun `JSONC comments are recognized while strict JSON remains strict`() {
        val jsonc = "{\\n // optional comment\\n \\"enabled\\": true\\n}"
        val json = "{\\n // invalid in strict JSON\\n \\"enabled\\": true\\n}"
        assertEquals(CodeTokenKind.COMMENT, token(jsonc, "settings.jsonc", "// optional comment").kind)
        assertTrue(CodeSyntaxEngine.tokenize("settings.json", json).none { json.substring(it.start, it.end) == "// invalid in strict JSON" })
    }


}
