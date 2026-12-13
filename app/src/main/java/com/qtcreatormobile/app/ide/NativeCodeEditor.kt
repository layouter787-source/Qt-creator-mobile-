package com.qtcreatormobile.app.ide

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.ArrayDeque

/**
 * Editor nativo do QT Creator Mobile. Usa o EditText do Android como motor de edição,
 * sem bibliotecas de editor externas. O documento, histórico, pesquisa e realce pertencem
 * ao próprio aplicativo.
 */
internal class NativeCodeEditorView(
    context: Context,
    onChanged: () -> Unit,
) : LinearLayout(context) {
    val code = CursorAwareEditText(context)
    private val gutter = TextView(context)
    private val status = TextView(context)
    val controller = NativeCodeEditorController(code, gutter, status, onChanged)
    private var appliedSettings: EditorSettings? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(0xFF101727.toInt())

        val editorRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setBackgroundColor(0xFF101727.toInt())
        }
        gutter.apply {
            gravity = Gravity.TOP or Gravity.END
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFF77839A.toInt())
            setBackgroundColor(0xFF101727.toInt())
            setPadding(dp(10), dp(12), dp(10), dp(12))
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1.0f)
            text = "1"
        }
        code.apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xFFE2E8F0.toInt())
            setHintTextColor(0xFF667085.toInt())
            setBackgroundColor(0xFF101727.toInt())
            background = ColorDrawable(0xFF101727.toInt())
            setPadding(dp(10), dp(12), dp(16), dp(12))
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSingleLine = false
            setLineSpacing(dp(2).toFloat(), 1.0f)
            includeFontPadding = false
            textCursorDrawableCompat()
        }
        editorRow.addView(gutter, LayoutParams(dp(42), LayoutParams.MATCH_PARENT))
        editorRow.addView(code, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(editorRow, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        status.apply {
            setTextColor(0xFF9AA7BC.toInt())
            setBackgroundColor(0xFF151F31.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            text = "Ln 1, Col 1  ·  UTF-8  ·  TEXTO"
        }
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, dp(26)))

        code.addTextChangedListener(controller)
        code.setOnSelectionChangedListener { start, _ -> controller.updateCursor(start) }
        code.setOnScrollChangeListener { _, _, scrollY, _, _ -> gutter.scrollTo(0, scrollY) }
        controller.updateGutter()
        controller.updateCursor(0)
    }

    fun applySettings(settings: EditorSettings) {
        if (appliedSettings == settings) return
        appliedSettings = settings
        controller.applySettings(settings)
    }

    fun load(fileName: String, value: String) {
        controller.load(fileName, value)
    }

    fun dispose() = controller.dispose()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
    private fun EditText.textCursorDrawableCompat() {
        // O cursor padrão do Android é mantido para suportar API 26–28 sem reflexão.
    }
}

internal class CursorAwareEditText(context: Context) : EditText(context) {
    private var selectionListener: ((Int, Int) -> Unit)? = null

    fun setOnSelectionChangedListener(listener: (Int, Int) -> Unit) {
        selectionListener = listener
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        selectionListener?.invoke(selStart, selEnd)
    }
}

internal class NativeCodeEditorController(
    private val editText: CursorAwareEditText,
    private val gutter: TextView,
    private val status: TextView,
    private val onChanged: () -> Unit,
) : TextWatcher {
    private val undo = ArrayDeque<String>()
    private val redo = ArrayDeque<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var pendingHighlight: Runnable? = null
    private var pendingBracketHighlight: Runnable? = null
    private var before = ""
    private var changeStart = 0
    private var replacedCount = 0
    private var insertedCount = 0
    private var suppress = false
    private var fileName = ""
    private var searchQuery = ""
    private var searchIndex = -1
    private var searchIgnoreCase = true
    private var searchRegex = false
    private var settings = EditorSettings()

    val text: String get() = editText.text?.toString().orEmpty()
    val selectionStart: Int get() = editText.selectionStart.coerceAtLeast(0)
    val selectionEnd: Int get() = editText.selectionEnd.coerceAtLeast(0)

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
        before = s?.toString().orEmpty()
    }

    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
        changeStart = start
        replacedCount = before
        insertedCount = count
    }

    override fun afterTextChanged(editable: Editable?) {
        if (suppress || editable == null) return
        val next = editable.toString()
        if (next == before) return
        pushBounded(undo, before)
        redo.clear()
        applyTypingAssist(editable)
        updateGutter()
        updateCursor(selectionStart)
        scheduleHighlight()
        onChanged()
    }

    private fun applyTypingAssist(editable: Editable) {
        if (replacedCount != 0 || insertedCount != 1) return
        val index = changeStart.coerceIn(0, editable.length)
        if (index >= editable.length) return
        val typed = editable[index]
        val closing = when (typed) {
            '(' -> ")"
            '[' -> "]"
            '{' -> "}"
            '"' -> "\""
            '\'' -> "'"
            else -> null
        }
        if (closing != null) {
            if (index + 1 < editable.length && editable[index + 1].toString() == closing) return
            suppress = true
            try {
                editable.insert(index + 1, closing)
                editText.setSelection(index + 1)
            } finally {
                suppress = false
            }
            return
        }
        if (typed == '\n') {
            val lineStart = if (index <= 0) 0 else before.lastIndexOf('\n', index - 1) + 1
            val linePrefix = before.substring(lineStart, index.coerceAtMost(before.length))
            val baseIndent = linePrefix.takeWhile { it == ' ' || it == '\t' }
            val trimmed = linePrefix.trimEnd()
            val extraIndent = if (trimmed.endsWith("{") || trimmed.endsWith("(") || trimmed.endsWith("[")) {
                " ".repeat(settings.tabSize)
            } else ""
            val indent = baseIndent + extraIndent
            if (indent.isNotEmpty()) {
                suppress = true
                try {
                    editable.insert(index + 1, indent)
                    editText.setSelection(index + 1 + indent.length)
                } finally {
                    suppress = false
                }
            }
        }
    }

    fun load(name: String, value: String) {
        fileName = name
        suppress = true
        try {
            editText.setText(value)
            editText.setSelection(0)
            undo.clear()
            redo.clear()
            updateGutter()
            updateCursor(0)
            applyHighlight()
        } finally {
            suppress = false
        }
    }

    fun setText(value: String) {
        val old = text
        if (old == value) return
        pushBounded(undo, old)
        redo.clear()
        suppress = true
        try {
            editText.setText(value)
            editText.setSelection(value.length)
            updateGutter()
            updateCursor(value.length)
            applyHighlight()
        } finally {
            suppress = false
        }
        onChanged()
    }

    fun insert(value: String) {
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        editText.text?.replace(start, end, value)
        val cursor = (start + value.length).coerceIn(0, text.length)
        editText.setSelection(cursor)
    }

    fun undo() {
        if (undo.isEmpty()) return
        val previous = undo.removeLast()
        pushBounded(redo, text)
        restore(previous)
    }

    fun redo() {
        if (redo.isEmpty()) return
        val next = redo.removeLast()
        pushBounded(undo, text)
        restore(next)
    }

    fun canUndo(): Boolean = undo.isNotEmpty()
    fun canRedo(): Boolean = redo.isNotEmpty()

    private fun restore(value: String) {
        suppress = true
        try {
            editText.setText(value)
            editText.setSelection(value.length)
            updateGutter()
            updateCursor(value.length)
            applyHighlight()
        } finally {
            suppress = false
        }
        onChanged()
    }

    private fun pushBounded(stack: ArrayDeque<String>, value: String) {
        if (stack.size >= 100) stack.removeFirst()
        stack.addLast(value)
    }

    fun find(query: String, ignoreCase: Boolean = true, regex: Boolean = false) {
        searchQuery = query
        searchIgnoreCase = ignoreCase
        searchRegex = regex
        searchIndex = -1
        if (query.isBlank()) return
        val match = findMatch(text, query, selectionStart, ignoreCase, regex, forward = true)
        if (match != null) {
            searchIndex = match.first
            editText.requestFocus()
            editText.setSelection(match.first, match.last + 1)
        }
    }

    fun findNext() {
        if (searchQuery.isBlank()) return
        val start = if (selectionEnd > selectionStart) selectionEnd else selectionStart
        val match = findMatch(text, searchQuery, start, searchIgnoreCase, searchRegex, true)
            ?: findMatch(text, searchQuery, 0, searchIgnoreCase, searchRegex, true)
        if (match != null) {
            searchIndex = match.first
            editText.setSelection(match.first, match.last + 1)
        }
    }

    fun findPrevious() {
        if (searchQuery.isBlank()) return
        val start = (selectionStart - 1).coerceAtLeast(0)
        val match = findMatch(text, searchQuery, start, searchIgnoreCase, searchRegex, false)
            ?: findMatch(text, searchQuery, text.length, searchIgnoreCase, searchRegex, false)
        if (match != null) {
            searchIndex = match.first
            editText.setSelection(match.first, match.last + 1)
        }
    }

    fun replaceCurrent(value: String) {
        if (searchQuery.isBlank()) return
        val start = selectionStart
        val end = selectionEnd
        val selected = text.substring(start.coerceAtMost(end), end.coerceAtLeast(start))
        if (!selected.equals(searchQuery, ignoreCase = searchIgnoreCase)) {
            findNext()
            return
        }
        editText.text?.replace(start, end, value)
        val next = (start + value.length).coerceAtMost(text.length)
        editText.setSelection(next)
    }

    fun replaceAll(value: String) {
        if (searchQuery.isBlank()) return
        val source = text
        val replaced = if (searchRegex) runCatching {
            Regex(searchQuery, if (searchIgnoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()).replace(source, value)
        }.getOrElse { source } else source.replace(searchQuery, value, ignoreCase = searchIgnoreCase)
        if (source != replaced) setText(replaced)
    }

    fun stopFind() {
        searchQuery = ""
        searchIndex = -1
        searchRegex = false
        searchIgnoreCase = true
    }

    fun jumpToLine(lineOneBased: Int) {
        val targetLine = (lineOneBased - 1).coerceAtLeast(0)
        val source = text
        var line = 0
        var offset = 0
        while (line < targetLine && offset < source.length) {
            if (source[offset++] == '\n') line++
        }
        editText.requestFocus()
        editText.setSelection(offset.coerceIn(0, source.length))
    }

    fun currentText(path: String, loadedPath: String?): String? =
        if (loadedPath == path) text else null

    fun applySettings(value: EditorSettings) {
        settings = value
        editText.setTextSize(TypedValue.COMPLEX_UNIT_SP, value.fontSizeSp)
        editText.setHorizontallyScrolling(!value.wordWrap)
        gutter.visibility = if (value.lineNumbers) View.VISIBLE else View.GONE
        gutter.setTextSize(TypedValue.COMPLEX_UNIT_SP, value.fontSizeSp)
        gutter.setLineSpacing(editText.lineSpacingExtra, editText.lineSpacingMultiplier)
        editText.setPadding(
            editText.paddingLeft,
            editText.paddingTop,
            editText.paddingRight,
            editText.paddingBottom,
        )
        scheduleHighlight()
    }

    fun updateGutter() {
        if (gutter.visibility != View.VISIBLE) return
        val count = text.count { it == '\n' } + 1
        gutter.text = (1..count).joinToString("\n")
    }

    fun updateCursor(offset: Int) {
        val source = text
        val safe = offset.coerceIn(0, source.length)
        var line = 1
        var lineStart = 0
        for (i in 0 until safe) {
            if (source[i] == '\n') {
                line++
                lineStart = i + 1
            }
        }
        val col = safe - lineStart + 1
        val lang = languageLabel(fileName)
        status.text = "Ln $line, Col $col  ·  UTF-8  ·  $lang"
        scheduleBracketHighlight()
    }

    private fun scheduleHighlight() {
        pendingHighlight?.let(handler::removeCallbacks)
        val task = Runnable { applyHighlight() }
        pendingHighlight = task
        handler.postDelayed(task, 90L)
    }

    private fun scheduleBracketHighlight() {
        pendingBracketHighlight?.let(handler::removeCallbacks)
        val task = Runnable {
            val editable = editText.text ?: return@Runnable
            editable.getSpans(0, editable.length, NativeBracketSpan::class.java).forEach { editable.removeSpan(it) }
            highlightMatchingBracket(editable, editable.toString(), selectionStart)
        }
        pendingBracketHighlight = task
        handler.postDelayed(task, 35L)
    }

    private fun applyHighlight() {
        val editable = editText.text ?: return
        if (!settings.syntaxHighlight || editable.length > 350_000) {
            clearSyntax(editable)
            return
        }
        clearSyntax(editable)
        val source = editable.toString()
        val extension = fileName.substringAfterLast('.', "").lowercase()
        val syntaxExtension = if (fileName.equals("CMakeLists.txt", ignoreCase = true)) "cmake" else extension
        val colors = SyntaxPalette
        var i = 0
        while (i < source.length) {
            val ch = source[i]
            if (isLineCommentStart(source, i, syntaxExtension)) {
                val end = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                color(editable, i, end, colors.comment)
                i = end
            } else if (source.startsWith("/*", i) || (syntaxExtension == "xml" && source.startsWith("<!--", i))) {
                val marker = if (syntaxExtension == "xml") "-->" else "*/"
                val found = source.indexOf(marker, i + 2)
                val end = if (found < 0) source.length else found + marker.length
                color(editable, i, end, colors.comment)
                i = end
            } else if (ch == '"' || ch == '\'') {
                val quote = ch
                var end = i + 1
                var escaped = false
                while (end < source.length) {
                    val current = source[end]
                    if (current == quote && !escaped) { end++; break }
                    escaped = current == '\\' && !escaped
                    if (current != '\\') escaped = false
                    end++
                }
                color(editable, i, end, colors.string)
                i = end
            } else if (syntaxExtension == "cmake" && ch == '$' &&
                (source.startsWith("\${", i) || source.startsWith("\$ENV{", i) || source.startsWith("\$CACHE{", i))
            ) {
                val close = source.indexOf('}', i + 2)
                val end = if (close < 0) source.length else close + 1
                color(editable, i, end, colors.type)
                i = end
            } else if (ch == '@' && syntaxExtension in setOf("kt", "kts", "java")) {
                var end = i + 1
                while (end < source.length && (source[end].isLetterOrDigit() || source[end] == '_' || source[end] == '.')) end++
                color(editable, i, end, colors.annotation)
                i = end
            } else if (ch.isDigit()) {
                var end = i + 1
                while (end < source.length && (source[end].isLetterOrDigit() || source[end] in "._")) end++
                color(editable, i, end, colors.number)
                i = end
            } else if (ch.isLetter() || ch == '_') {
                var end = i + 1
                while (end < source.length && (source[end].isLetterOrDigit() || source[end] == '_')) end++
                val word = source.substring(i, end)
                val keywordSet = keywordsFor(syntaxExtension)
                val tokenColor = when {
                    syntaxExtension == "cmake" && word.lowercase() in CMAKE_COMMANDS -> colors.annotation
                    syntaxExtension == "cmake" && word.uppercase() in CMAKE_ARGUMENTS -> colors.literal
                    syntaxExtension == "cmake" && word.startsWith("CMAKE_") -> colors.type
                    word in keywordSet -> colors.keyword
                    word in setOf("true", "false", "null", "nullptr", "this", "super") -> colors.literal
                    word.firstOrNull()?.isUpperCase() == true -> colors.type
                    else -> null
                }
                if (tokenColor != null) color(editable, i, end, tokenColor)
                i = end
            } else {
                if (syntaxExtension == "xml" && ch == '<') color(editable, i, (i + 1).coerceAtMost(source.length), colors.keyword)
                i++
            }
        }
        highlightMatchingBracket(editable, source, selectionStart)
    }

    private fun clearSyntax(editable: Editable) {
        editable.getSpans(0, editable.length, NativeSyntaxSpan::class.java).forEach(editable::removeSpan)
        editable.getSpans(0, editable.length, NativeBracketSpan::class.java).forEach(editable::removeSpan)
    }

    private fun color(editable: Editable, start: Int, end: Int, color: Int) {
        if (start < end) editable.setSpan(NativeSyntaxSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun highlightMatchingBracket(editable: Editable, source: String, cursor: Int) {
        if (source.isEmpty()) return
        val index = when {
            cursor < source.length && source[cursor] in "(){}[]" -> cursor
            cursor > 0 && source[cursor - 1] in "(){}[]" -> cursor - 1
            else -> -1
        }
        if (index < 0) return
        val open = "({["
        val close = ")}]"
        val ch = source[index]
        val target = when {
            ch in open -> close[open.indexOf(ch)]
            ch in close -> open[close.indexOf(ch)]
            else -> return
        }
        val direction = if (ch in open) 1 else -1
        var depth = 0
        var p = index
        while (p in source.indices) {
            if (source[p] == ch) depth++
            if (source[p] == target) depth--
            if (depth == 0) {
                editable.setSpan(NativeBracketSpan(0xFF314B62.toInt()), index, index + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                editable.setSpan(NativeBracketSpan(0xFF314B62.toInt()), p, p + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                return
            }
            p += direction
        }
    }

    fun dispose() {
        pendingHighlight?.let(handler::removeCallbacks)
        pendingBracketHighlight?.let(handler::removeCallbacks)
        pendingHighlight = null
        pendingBracketHighlight = null
    }

    private fun isLineCommentStart(source: String, index: Int, extension: String): Boolean =
        source.startsWith("//", index) ||
            (extension in setOf("py", "sh", "yaml", "yml", "toml", "pro", "properties", "cmake") && source[index] == '#')

    private fun keywordsFor(extension: String): Set<String> = when (extension) {
        "kt", "kts" -> KOTLIN_KEYWORDS
        "java" -> JAVA_KEYWORDS
        "c", "h" -> C_KEYWORDS
        "cpp", "cc", "cxx", "hpp", "hh", "hxx" -> CPP_KEYWORDS
        "json" -> setOf("true", "false", "null")
        "xml" -> setOf("xmlns", "android", "tools", "manifest", "application", "activity", "uses-sdk", "uses-permission")
        "gradle" -> KOTLIN_KEYWORDS
        "cmake" -> CMAKE_ARGUMENTS
        else -> emptySet()
    }

    private fun languageLabel(name: String): String {
        if (name.equals("CMakeLists.txt", ignoreCase = true)) return "CMAKE"
        return when (name.substringAfterLast('.', "").lowercase()) {
        "kt", "kts" -> "KOTLIN"
        "java" -> "JAVA"
        "c" -> "C"
        "h", "cc", "cpp", "cxx", "hpp", "hh", "hxx" -> "C/C++"
        "xml" -> "XML"
        "json" -> "JSON"
        "gradle" -> "GRADLE"
        "yaml", "yml" -> "YAML"
        "cmake" -> "CMAKE"
        else -> "TEXTO"
        }
    }

    private fun findMatch(source: String, query: String, from: Int, ignoreCase: Boolean, regex: Boolean, forward: Boolean): IntRange? {
        if (query.isEmpty()) return null
        return try {
            if (regex) {
                val pattern = Regex(query, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                val matches = pattern.findAll(source)
                if (forward) matches.firstOrNull { it.range.first >= from }?.range
                else matches.lastOrNull { it.range.first <= from }?.range
            } else {
                val index = if (forward) source.indexOf(query, from.coerceIn(0, source.length), ignoreCase)
                else source.lastIndexOf(query, from.coerceIn(0, source.length), ignoreCase)
                if (index >= 0) index until index + query.length else null
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val KOTLIN_KEYWORDS = setOf(
            "abstract", "actual", "annotation", "as", "break", "by", "catch", "class", "companion", "const",
            "constructor", "continue", "data", "do", "else", "enum", "expect", "external", "false", "field",
            "file", "final", "finally", "for", "fun", "if", "import", "in", "infix", "init", "inline", "inner",
            "interface", "internal", "is", "lateinit", "noinline", "object", "open", "operator", "out", "override",
            "package", "private", "protected", "public", "reified", "return", "sealed", "suspend", "tailrec",
            "this", "throw", "try", "typealias", "val", "var", "vararg", "when", "while",
        )
        private val JAVA_KEYWORDS = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
            "for", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
            "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super",
            "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile",
        )
        private val C_KEYWORDS = setOf(
            "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else", "enum",
            "extern", "float", "for", "goto", "if", "inline", "int", "long", "register", "restrict", "return",
            "short", "signed", "sizeof", "static", "struct", "switch", "typedef", "union", "unsigned", "void",
            "volatile", "while", "_Bool",
        )
        private val CMAKE_COMMANDS = setOf(
            "add_compile_definitions", "add_compile_options", "add_custom_command", "add_custom_target",
            "add_definitions", "add_dependencies", "add_executable", "add_library", "add_subdirectory",
            "add_test", "aux_source_directory", "cmake_minimum_required", "configure_file", "enable_language",
            "enable_testing", "execute_process", "export", "file", "find_file", "find_library", "find_package",
            "find_path", "find_program", "get_cmake_property", "get_directory_property", "get_filename_component",
            "get_property", "get_target_property", "include", "include_directories", "install", "link_directories",
            "list", "macro", "message", "option", "project", "return", "separate_arguments", "set", "set_property",
            "set_target_properties", "source_group", "string", "target_compile_definitions", "target_compile_features",
            "target_compile_options", "target_include_directories", "target_link_directories", "target_link_libraries",
            "target_link_options", "target_sources", "unset", "while", "if", "elseif", "else", "endif", "foreach",
            "endforeach", "function", "endfunction", "block", "endblock",
        )
        private val CMAKE_ARGUMENTS = setOf(
            "PUBLIC", "PRIVATE", "INTERFACE", "SHARED", "STATIC", "MODULE", "OBJECT", "EXECUTABLE",
            "IMPORTED", "ALIAS", "EXCLUDE_FROM_ALL", "SYSTEM", "BEFORE", "AFTER", "APPEND", "APPEND_STRING",
            "PREPEND", "PREPEND_STRING", "CACHE", "FORCE", "BOOL", "STRING", "PATH", "FILEPATH",
            "ON", "OFF", "TRUE", "FALSE", "YES", "NO", "IGNORE", "NOTFOUND", "C", "CXX",
            "REQUIRED", "QUIET", "CONFIG", "COMPONENTS", "OPTIONAL", "FATAL_ERROR", "SEND_ERROR",
            "WARNING", "AUTHOR_WARNING", "STATUS", "VERBOSE", "DEBUG", "TRACE",
        )
        private val CPP_KEYWORDS = C_KEYWORDS + setOf(
            "alignas", "alignof", "and", "asm", "bool", "catch", "class", "constexpr", "delete", "dynamic_cast",
            "explicit", "false", "friend", "mutable", "namespace", "new", "noexcept", "nullptr", "operator",
            "private", "protected", "public", "reinterpret_cast", "static_cast", "template", "this", "throw",
            "true", "try", "typename", "using", "virtual", "wchar_t",
        )
    }
}

private object SyntaxPalette {
    val keyword = 0xFFC6A0F6.toInt()
    val string = 0xFFA6E3A1.toInt()
    val comment = 0xFF7F8B9F.toInt()
    val number = 0xFFF2CD83.toInt()
    val type = 0xFF89B4FA.toInt()
    val annotation = 0xFFF5A9B8.toInt()
    val literal = 0xFF89DCEB.toInt()
}

private class NativeSyntaxSpan(color: Int) : ForegroundColorSpan(color)
private class NativeBracketSpan(color: Int) : BackgroundColorSpan(color)
 &&
                (source.startsWith("\${", i) || source.startsWith("\$ENV{", i) || source.startsWith("\$CACHE{", i))
            ) {
                val close = source.indexOf('}', i + 2)
                val end = if (close < 0) source.length else close + 1
                color(editable, i, end, colors.type)
                i = end
            } else if (ch == '@' && syntaxExtension in setOf("kt", "kts", "java")) {
                var end = i + 1
                while (end < source.length && (source[end].isLetterOrDigit() || source[end] == '_' || source[end] == '.')) end++
                color(editable, i, end, colors.annotation)
                i = end
            } else if (ch.isDigit()) {
                var end = i + 1
                while (end < source.length && (source[end].isLetterOrDigit() || source[end] in "._")) end++
                color(editable, i, end, colors.number)
                i = end
            } else if (ch.isLetter() || ch == '_') {
                var end = i + 1
                while (end < source.length && (source[end].isLetterOrDigit() || source[end] == '_')) end++
                val word = source.substring(i, end)
                val keywordSet = keywordsFor(extension)
                val tokenColor = when {
                    word in keywordSet -> colors.keyword
                    word in setOf("true", "false", "null", "nullptr", "this", "super") -> colors.literal
                    word.firstOrNull()?.isUpperCase() == true -> colors.type
                    else -> null
                }
                if (tokenColor != null) color(editable, i, end, tokenColor)
                i = end
            } else {
                if (extension == "xml" && ch == '<') color(editable, i, (i + 1).coerceAtMost(source.length), colors.keyword)
                i++
            }
        }
        highlightMatchingBracket(editable, source, selectionStart)
    }

    private fun clearSyntax(editable: Editable) {
        editable.getSpans(0, editable.length, NativeSyntaxSpan::class.java).forEach(editable::removeSpan)
        editable.getSpans(0, editable.length, NativeBracketSpan::class.java).forEach(editable::removeSpan)
    }

    private fun color(editable: Editable, start: Int, end: Int, color: Int) {
        if (start < end) editable.setSpan(NativeSyntaxSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun highlightMatchingBracket(editable: Editable, source: String, cursor: Int) {
        if (source.isEmpty()) return
        val index = when {
            cursor < source.length && source[cursor] in "(){}[]" -> cursor
            cursor > 0 && source[cursor - 1] in "(){}[]" -> cursor - 1
            else -> -1
        }
        if (index < 0) return
        val open = "({["
        val close = ")}]"
        val ch = source[index]
        val target = when {
            ch in open -> close[open.indexOf(ch)]
            ch in close -> open[close.indexOf(ch)]
            else -> return
        }
        val direction = if (ch in open) 1 else -1
        var depth = 0
        var p = index
        while (p in source.indices) {
            if (source[p] == ch) depth++
            if (source[p] == target) depth--
            if (depth == 0) {
                editable.setSpan(NativeBracketSpan(0xFF314B62.toInt()), index, index + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                editable.setSpan(NativeBracketSpan(0xFF314B62.toInt()), p, p + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                return
            }
            p += direction
        }
    }

    fun dispose() {
        pendingHighlight?.let(handler::removeCallbacks)
        pendingBracketHighlight?.let(handler::removeCallbacks)
        pendingHighlight = null
        pendingBracketHighlight = null
    }

    private fun isLineCommentStart(source: String, index: Int, extension: String): Boolean =
        source.startsWith("//", index) ||
            (extension in setOf("py", "sh", "yaml", "yml", "toml", "pro", "properties") && source[index] == '#')

    private fun keywordsFor(extension: String): Set<String> = when (extension) {
        "kt", "kts" -> KOTLIN_KEYWORDS
        "java" -> JAVA_KEYWORDS
        "c", "h" -> C_KEYWORDS
        "cpp", "cc", "cxx", "hpp", "hh", "hxx" -> CPP_KEYWORDS
        "json" -> setOf("true", "false", "null")
        "xml" -> setOf("xmlns", "android", "tools", "manifest", "application", "activity", "uses-sdk", "uses-permission")
        "gradle" -> KOTLIN_KEYWORDS
        else -> emptySet()
    }

    private fun languageLabel(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "kt", "kts" -> "KOTLIN"
        "java" -> "JAVA"
        "c" -> "C"
        "h", "cc", "cpp", "cxx", "hpp", "hh", "hxx" -> "C/C++"
        "xml" -> "XML"
        "json" -> "JSON"
        "gradle" -> "GRADLE"
        "yaml", "yml" -> "YAML"
        else -> "TEXTO"
    }

    private fun findMatch(source: String, query: String, from: Int, ignoreCase: Boolean, regex: Boolean, forward: Boolean): IntRange? {
        if (query.isEmpty()) return null
        return try {
            if (regex) {
                val pattern = Regex(query, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                val matches = pattern.findAll(source)
                if (forward) matches.firstOrNull { it.range.first >= from }?.range
                else matches.lastOrNull { it.range.first <= from }?.range
            } else {
                val index = if (forward) source.indexOf(query, from.coerceIn(0, source.length), ignoreCase)
                else source.lastIndexOf(query, from.coerceIn(0, source.length), ignoreCase)
                if (index >= 0) index until index + query.length else null
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val KOTLIN_KEYWORDS = setOf(
            "abstract", "actual", "annotation", "as", "break", "by", "catch", "class", "companion", "const",
            "constructor", "continue", "data", "do", "else", "enum", "expect", "external", "false", "field",
            "file", "final", "finally", "for", "fun", "if", "import", "in", "infix", "init", "inline", "inner",
            "interface", "internal", "is", "lateinit", "noinline", "object", "open", "operator", "out", "override",
            "package", "private", "protected", "public", "reified", "return", "sealed", "suspend", "tailrec",
            "this", "throw", "try", "typealias", "val", "var", "vararg", "when", "while",
        )
        private val JAVA_KEYWORDS = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
            "for", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
            "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super",
            "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile",
        )
        private val C_KEYWORDS = setOf(
            "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else", "enum",
            "extern", "float", "for", "goto", "if", "inline", "int", "long", "register", "restrict", "return",
            "short", "signed", "sizeof", "static", "struct", "switch", "typedef", "union", "unsigned", "void",
            "volatile", "while", "_Bool",
        )
        private val CPP_KEYWORDS = C_KEYWORDS + setOf(
            "alignas", "alignof", "and", "asm", "bool", "catch", "class", "constexpr", "delete", "dynamic_cast",
            "explicit", "false", "friend", "mutable", "namespace", "new", "noexcept", "nullptr", "operator",
            "private", "protected", "public", "reinterpret_cast", "static_cast", "template", "this", "throw",
            "true", "try", "typename", "using", "virtual", "wchar_t",
        )
    }
}

private object SyntaxPalette {
    val keyword = 0xFFC6A0F6.toInt()
    val string = 0xFFA6E3A1.toInt()
    val comment = 0xFF7F8B9F.toInt()
    val number = 0xFFF2CD83.toInt()
    val type = 0xFF89B4FA.toInt()
    val annotation = 0xFFF5A9B8.toInt()
    val literal = 0xFF89DCEB.toInt()
}

private class NativeSyntaxSpan(color: Int) : ForegroundColorSpan(color)
private class NativeBracketSpan(color: Int) : BackgroundColorSpan(color)
