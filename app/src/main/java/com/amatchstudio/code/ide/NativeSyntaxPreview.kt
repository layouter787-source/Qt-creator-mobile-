package com.amatchstudio.code.ide

import android.content.Context
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle

/** Reuses the IDE's syntax tokenizer to render read-only assistant code blocks. */
internal fun nativeSyntaxHighlightedCode(context: Context, language: String, source: String): AnnotatedString {
    val editor = CursorAwareEditText(context)
    val controller = NativeCodeEditorController(editor, TextView(context), TextView(context)) {}
    controller.applySettings(EditorSettings(wordWrap = false, lineNumbers = false, syntaxHighlight = true))
    controller.load(previewFileName(language), source)
    val styled = SpannableString(editor.text ?: "")
    controller.dispose()

    val result = AnnotatedString.Builder(styled.toString())
    styled.getSpans(0, styled.length, ForegroundColorSpan::class.java).forEach { span ->
        val start = styled.getSpanStart(span)
        val end = styled.getSpanEnd(span)
        if (start >= 0 && end > start && end <= styled.length) {
            result.addStyle(SpanStyle(color = ComposeColor(span.foregroundColor)), start, end)
        }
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
