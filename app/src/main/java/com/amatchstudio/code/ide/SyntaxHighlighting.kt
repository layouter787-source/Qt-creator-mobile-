package com.amatchstudio.code.ide

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle

private const val MAX_PREVIEW_CHARS = 30_000

/** Realce de um excerto só de leitura, com o mesmo motor e as mesmas cores do editor. */
internal fun highlightedCode(language: String, source: String, themeId: String = "dark_plus"): AnnotatedString {
    if (source.length > MAX_PREVIEW_CHARS) return AnnotatedString(source)
    val theme = syntaxTheme(themeId)
    val tokens = EditorEngineBridge.highlight(source, previewFileName(language))
    return AnnotatedString.Builder(source).apply {
        for (index in 0 until tokens.size / 3) {
            val color = syntaxTokenColor(theme, tokens[index * 3 + 2]) ?: continue
            addStyle(SpanStyle(color = Color(color)), tokens[index * 3], tokens[index * 3 + 1])
        }
    }.toAnnotatedString()
}

private fun previewFileName(language: String): String {
    val name = language.lowercase().substringBefore(' ').trim()
    val extension = when (name) {
        "kotlin" -> "kt"
        "c++", "cxx", "objective-c", "objc" -> "cpp"
        "c#", "csharp" -> "java"
        "javascript" -> "js"
        "typescript" -> "ts"
        "shell", "bash", "zsh", "console" -> "sh"
        "python" -> "py"
        "ruby" -> "rb"
        "rust" -> "rs"
        "markdown" -> "md"
        else -> name.ifBlank { "txt" }
    }
    return "excerto.$extension"
}
