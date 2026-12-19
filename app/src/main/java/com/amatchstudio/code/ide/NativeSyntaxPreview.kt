package com.amatchstudio.code.ide

import android.content.Context
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle

private const val MAX_SYNTACTIC_PREVIEW_UNITS = 30_000

/** Uses the same native tokenizer and palette as the editor for read-only code previews. */
@Suppress("UNUSED_PARAMETER")
internal fun nativeSyntaxHighlightedCode(
    context: Context,
    language: String,
    source: String,
    themeId: String = "dark_plus",
): AnnotatedString {
    if (source.length > MAX_SYNTACTIC_PREVIEW_UNITS) return AnnotatedString(source)
    NativeSyntaxAssets.ensureLoaded(context)
    val fileName = previewFileName(language)
    val handle = runCatching { NativeDocumentBridge.create() }.getOrDefault(0L)
    if (handle == 0L) return renderSyntaxPreview(source, syntaxTokensWithFallback(null, fileName, source), themeId)
    val tokens = try {
        if (!NativeDocumentBridge.reset(handle, source)) {
            return renderSyntaxPreview(source, syntaxTokensWithFallback(null, fileName, source), themeId)
        }
        syntaxTokensWithFallback(
            runCatching { NativeDocumentBridge.tokenize(handle, fileName) }.getOrNull(),
            fileName,
            source,
        )
    } catch (_: Throwable) {
        syntaxTokensWithFallback(null, previewFileName(language), source)
    } finally {
        NativeDocumentBridge.close(handle)
    }

    return renderSyntaxPreview(source, tokens, themeId)
}

private fun renderSyntaxPreview(source: String, tokens: NativeTokenBatch, themeId: String): AnnotatedString {
    val result = AnnotatedString.Builder(source)
    val palette = syntaxTheme(themeId)
    var index = 0
    while (index + 3 < tokens.tokens.size) {
        val start = tokens.tokens[index]
        val end = tokens.tokens[index + 1]
        val style = syntaxTokenStyle(palette, tokens.tokens[index + 2], tokens.scopes.getOrNull(tokens.tokens[index + 3]).orEmpty())
        val color = style.foreground
        if (start >= 0 && end > start && end <= source.length && (color != null || style.fontStyle.isNotBlank())) {
            val fontStyle = when {
                "bold" in style.fontStyle && "italic" in style.fontStyle -> androidx.compose.ui.text.font.FontStyle.Italic
                "italic" in style.fontStyle -> androidx.compose.ui.text.font.FontStyle.Italic
                else -> null
            }
            val weight = if ("bold" in style.fontStyle) androidx.compose.ui.text.font.FontWeight.Bold else null
            result.addStyle(
                SpanStyle(
                    color = color?.let { ComposeColor(it) } ?: ComposeColor.Unspecified,
                    fontStyle = fontStyle,
                    fontWeight = weight,
                ),
                start,
                end,
            )
        }
        index += 4
    }
    return result.toAnnotatedString()
}

private fun previewFileName(language: String): String {
    val extension = when (language.lowercase().substringBefore(' ').trim()) {
        "kotlin" -> "kt"
        "c++", "cxx" -> "cpp"
        "c" -> "c"
        "objective-c", "objc" -> "m"
        "c#", "csharp" -> "cs"
        "javascript" -> "js"
        "typescript" -> "ts"
        "shell", "bash", "zsh" -> "sh"
        "python" -> "py"
        "ruby" -> "rb"
        "rust" -> "rs"
        "go" -> "go"
        "json" -> "json"
        "xml", "html", "svg" -> "xml"
        "yaml" -> "yaml"
        "sql" -> "sql"
        "gradle" -> "kts"
        else -> language.lowercase().substringBefore(' ').trim().ifBlank { "txt" }
    }
    return "assistant-preview.$extension"
}
