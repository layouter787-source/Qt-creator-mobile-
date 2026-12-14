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
    private var onSave: () -> Unit,
    private var onFind: () -> Unit,
) : LinearLayout(context) {
    val code = CursorAwareEditText(context)
    private val gutter = TextView(context)
    private val status = TextView(context)
    val controller = NativeCodeEditorController(code, gutter, status, onChanged)
    private var appliedSettings: EditorSettings? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(0xFF1B1C1F.toInt())

        val editorRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setBackgroundColor(0xFF101727.toInt())
        }
        gutter.apply {
            gravity = Gravity.TOP or Gravity.END
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(0xFF5B5C64.toInt())
            setBackgroundColor(0xFF101727.toInt())
            setPadding(dp(10), dp(12), dp(10), dp(12))
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1.0f)
            text = "1"
        }
        code.apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(0xFFE9E9EC.toInt())
            setHintTextColor(0xFF6F7079.toInt())
            setBackgroundColor(0xFF101727.toInt())
            background = ColorDrawable(0xFF101727.toInt())
            setPadding(dp(10), dp(12), dp(16), dp(12))
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSingleLine = false
            setLineSpacing(dp(2).toFloat(), 1.0f)
            includeFontPadding = false
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            isScrollbarFadingEnabled = true
            textCursorDrawableCompat()
        }
        editorRow.addView(gutter, LayoutParams(dp(42), LayoutParams.MATCH_PARENT))
        editorRow.addView(code, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(editorRow, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        status.apply {
            setTextColor(0xFFA0A1AA.toInt())
            setBackgroundColor(0xFF232428.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            text = "Ln 1, Col 1  ·  UTF-8  ·  TEXTO"
        }
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))

        code.addTextChangedListener(controller)
        code.setOnSelectionChangedListener { start, _ -> controller.updateCursor(start) }
        code.setOnKeyListener { _, keyCode, event ->
            if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val command = event.isCtrlPressed || event.isMetaPressed
            val shift = event.isShiftPressed
            val alt = event.isAltPressed
            when {
                command && alt && keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP -> { controller.moveLine(-1); true }
                command && alt && keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { controller.moveLine(1); true }
                command && shift && keyCode == android.view.KeyEvent.KEYCODE_Z -> { controller.redo(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_Z -> { controller.undo(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_Y -> { controller.redo(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_A -> { controller.selectAll(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_D -> { controller.duplicateLine(); true }
                command && shift && keyCode == android.view.KeyEvent.KEYCODE_SLASH -> { controller.toggleBlockComment(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_SLASH -> { controller.toggleLineComment(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_F -> { onFind(); true }
                command && keyCode == android.view.KeyEvent.KEYCODE_S -> { onSave(); true }
                keyCode == android.view.KeyEvent.KEYCODE_TAB && shift -> { controller.indentSelection(outdent = true); true }
                keyCode == android.view.KeyEvent.KEYCODE_TAB -> { controller.insertTab(); true }
                else -> false
            }
        }
        code.setOnScrollChangeListener { _, _, scrollY, _, _ -> gutter.scrollTo(0, scrollY) }
        controller.updateGutter()
        controller.updateCursor(0)
    }

    fun setActions(save: () -> Unit, find: () -> Unit) {
        onSave = save
        onFind = find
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
    private var beforeSelectionStart = 0
    private var beforeSelectionEnd = 0
    private var suppress = false
    private var fileName = ""
    private var searchQuery = ""
    private var searchIndex = -1
    private var searchIgnoreCase = true
    private var searchRegex = false
    private var searchWholeWord = false
    private var settings = EditorSettings()

    val text: String get() = editText.text?.toString().orEmpty()
    val selectionStart: Int get() = editText.selectionStart.coerceAtLeast(0)
    val selectionEnd: Int get() = editText.selectionEnd.coerceAtLeast(0)

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
        before = s?.toString().orEmpty()
        beforeSelectionStart = selectionStart
        beforeSelectionEnd = selectionEnd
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
        val index = changeStart.coerceIn(0, editable.length)

        // Backspace over an empty auto-pair removes both characters as one edit.
        if (insertedCount == 0 && replacedCount == 1 && changeStart < before.length) {
            val deleted = before[changeStart]
            val partner = when (deleted) {
                '(' -> ')'; '[' -> ']'; '{' -> '}'; '"' -> '"'; '\'' -> '\''
                else -> null
            }
            if (partner != null && editable.getOrNull(index) == partner) {
                suppress = true
                try {
                    editable.delete(index, index + 1)
                    editText.setSelection(index)
                } finally {
                    suppress = false
                }
            }
            return
        }

        if (insertedCount != 1 || index >= editable.length) return
        val typed = editable[index]

        // Wrap an existing selection instead of replacing it when an opener is typed.
        val oldStart = minOf(beforeSelectionStart, beforeSelectionEnd).coerceIn(0, before.length)
        val oldEnd = maxOf(beforeSelectionStart, beforeSelectionEnd).coerceIn(oldStart, before.length)
        if (replacedCount > 0 && oldEnd > oldStart) {
            val pair = when (typed) {
                '(' -> ")"; '[' -> "]"; '{' -> "}"; '"' -> 34.toChar().toString(); '\'' -> "'"
                else -> null
            }
            if (pair != null) {
                val selected = before.substring(oldStart, oldEnd)
                suppress = true
                try {
                    editable.replace(index, index + 1, typed.toString() + selected + pair)
                    editText.setSelection(index + 1, index + 1 + selected.length)
                } finally {
                    suppress = false
                }
                return
            }
        }

        // Type the existing closer to move over it, not to create a duplicate.
        val closingChars = setOf(')', '}', ']', '"', '\'')
        if (replacedCount == 0 && typed in closingChars && editable.getOrNull(index + 1) == typed) {
            suppress = true
            try {
                editable.delete(index, index + 1)
                editText.setSelection((index + 1).coerceAtMost(editable.length))
            } finally {
                suppress = false
            }
            return
        }

        if (replacedCount == 0) {
            val closing = when (typed) {
                '(' -> ")"; '[' -> "]"; '{' -> "}"; '"' -> 34.toChar().toString(); '\'' -> "'"
                else -> null
            }
            val next = editable.getOrNull(index + 1)
            val shouldPair = next == null || next.isWhitespace() || next in setOf(')', ']', '}', ',', ';')
            val extension = fileName.substringAfterLast('.', "").lowercase()
            val quoteAllowed = extension !in setOf("txt", "md", "markdown")
            if (closing != null && shouldPair && (typed !in setOf('"', '\'') || quoteAllowed)) {
                suppress = true
                try {
                    editable.insert(index + 1, closing)
                    editText.setSelection(index + 1)
                } finally {
                    suppress = false
                }
                return
            }
        }

        if (typed == '\n') {
            val lineStart = if (index <= 0) 0 else before.lastIndexOf('\n', (index - 1).coerceAtMost(before.lastIndex)) + 1
            val linePrefix = before.substring(lineStart, index.coerceAtMost(before.length))
            val baseIndent = linePrefix.takeWhile { it == ' ' || it == '\t' }
            val trimmed = linePrefix.trimEnd()
            val opensBlock = trimmed.endsWith("{") || trimmed.endsWith("(") || trimmed.endsWith("[")
            val nextChar = before.getOrNull(index)
            val matchingClose = (trimmed.endsWith("{") && nextChar == '}') ||
                (trimmed.endsWith("(") && nextChar == ')') ||
                (trimmed.endsWith("[") && nextChar == ']')
            val unit = " ".repeat(settings.tabSize)
            val innerIndent = if (opensBlock) baseIndent + unit else baseIndent
            val insert = if (matchingClose) innerIndent + "\n" + baseIndent
                else if (nextChar in setOf('}', ')', ']')) baseIndent else innerIndent
            suppress = true
            try {
                if (insert.isNotEmpty()) editable.insert(index + 1, insert)
                val cursor = index + 1 + if (matchingClose) innerIndent.length else insert.length
                editText.setSelection(cursor.coerceIn(0, editable.length))
            } finally {
                suppress = false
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

    fun find(query: String, ignoreCase: Boolean = true, regex: Boolean = false, wholeWord: Boolean = false) {
        searchQuery = query
        searchIgnoreCase = ignoreCase
        searchRegex = regex
        searchWholeWord = wholeWord
        searchIndex = -1
        if (query.isBlank()) return
        val match = findMatch(text, query, selectionStart, ignoreCase, regex, forward = true, wholeWord = wholeWord)
        if (match != null) {
            searchIndex = match.first
            editText.requestFocus()
            editText.setSelection(match.first, match.last + 1)
        }
    }

    fun findNext() {
        if (searchQuery.isBlank()) return
        val start = if (selectionEnd > selectionStart) selectionEnd else selectionStart
        val match = findMatch(text, searchQuery, start, searchIgnoreCase, searchRegex, true, searchWholeWord)
            ?: findMatch(text, searchQuery, 0, searchIgnoreCase, searchRegex, true, searchWholeWord)
        if (match != null) {
            searchIndex = match.first
            editText.setSelection(match.first, match.last + 1)
        }
    }

    fun findPrevious() {
        if (searchQuery.isBlank()) return
        val start = (selectionStart - 1).coerceAtLeast(0)
        val match = findMatch(text, searchQuery, start, searchIgnoreCase, searchRegex, false, searchWholeWord)
            ?: findMatch(text, searchQuery, text.length, searchIgnoreCase, searchRegex, false, searchWholeWord)
        if (match != null) {
            searchIndex = match.first
            editText.setSelection(match.first, match.last + 1)
        }
    }

    fun replaceCurrent(value: String) {
        if (searchQuery.isBlank()) return
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        val selected = text.substring(start, end)
        val isMatch = if (searchRegex) {
            runCatching {
                Regex(searchQuery, if (searchIgnoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                    .matches(selected)
            }.getOrDefault(false)
        } else {
            selected.equals(searchQuery, ignoreCase = searchIgnoreCase) &&
                (!searchWholeWord || isWholeWord(text, start, end))
        }
        if (!isMatch) {
            findNext()
            return
        }
        val inserted = if (searchRegex) {
            runCatching {
                Regex(searchQuery, if (searchIgnoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                    .replaceFirst(selected, value)
            }.getOrDefault(value)
        } else value
        editText.text?.replace(start, end, inserted)
        val next = (start + inserted.length).coerceAtMost(text.length)
        editText.setSelection(next)
        findNext()
    }

    fun replaceAll(value: String) {
        if (searchQuery.isBlank()) return
        val source = text
        val ranges = if (searchRegex) {
            runCatching {
                Regex(searchQuery, if (searchIgnoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                    .findAll(source)
                    .map { it.range.first until (it.range.last + 1) }
                    .filter { !searchWholeWord || isWholeWord(source, it.first, it.last + 1) }
                    .toList()
            }.getOrDefault(emptyList())
        } else {
            buildList {
                var cursor = 0
                while (cursor <= source.length - searchQuery.length) {
                    val found = source.indexOf(searchQuery, cursor, ignoreCase = searchIgnoreCase)
                    if (found < 0) break
                    val end = found + searchQuery.length
                    if (!searchWholeWord || isWholeWord(source, found, end)) add(found until end)
                    cursor = found + maxOf(1, searchQuery.length)
                }
            }
        }
        if (ranges.isEmpty()) return
        val builder = StringBuilder(source)
        ranges.asReversed().forEach { range ->
            val matched = source.substring(range.first, range.last + 1)
            val inserted = if (searchRegex) {
                runCatching {
                    Regex(searchQuery, if (searchIgnoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                        .replaceFirst(matched, value)
                }.getOrDefault(value)
            } else value
            builder.replace(range.first, range.last + 1, inserted)
        }
        val next = builder.toString()
        if (source != next) setText(next)
    }

    fun completionSuggestions(limit: Int = 18): List<String> {
        val source = text
        if (source.length > 500_000) return emptyList()
        val cursor = selectionStart.coerceIn(0, source.length)
        var prefixStart = cursor
        while (prefixStart > 0) {
            val c = source[prefixStart - 1]
            if (!(c.isLetterOrDigit() || c == '_')) break
            prefixStart--
        }
        if (prefixStart == cursor) return emptyList()
        val prefix = source.substring(prefixStart, cursor)
        if (prefix.length < 2) return emptyList()
        val extension = if (fileName.equals("CMakeLists.txt", true)) "cmake"
            else fileName.substringAfterLast('.', "").lowercase()
        val words = LinkedHashSet<String>()
        words.addAll(keywordsFor(extension))
        val identifiers = Regex("[A-Za-z_][A-Za-z0-9_]*")
        identifiers.findAll(source).take(20_000).forEach { match ->
            val word = match.value
            if (word != prefix && word.startsWith(prefix, ignoreCase = true)) words.add(word)
        }
        return words.asSequence()
            .filter { it != prefix && it.startsWith(prefix, ignoreCase = true) }
            .distinctBy { it.lowercase() }
            .sortedWith(compareBy<String>({ !it.startsWith(prefix) }, { it.length }, { it.lowercase() }))
            .take(limit.coerceIn(1, 50))
            .toList()
    }

    fun applyCompletion(completion: String) {
        if (completion.isBlank()) return
        val cursor = selectionStart.coerceIn(0, text.length)
        val selectionEnd = selectionEnd.coerceIn(cursor, text.length)
        var prefixStart = cursor
        while (prefixStart > 0) {
            val c = text[prefixStart - 1]
            if (!(c.isLetterOrDigit() || c == '_')) break
            prefixStart--
        }
        editText.text?.replace(prefixStart, selectionEnd, completion)
        editText.setSelection((prefixStart + completion.length).coerceIn(0, text.length))
    }

    fun stopFind() {
        searchQuery = ""
        searchIndex = -1
        searchRegex = false
        searchWholeWord = false
        searchIgnoreCase = true
    }


    private fun lineBounds(offset: Int, source: String = text): Pair<Int, Int> {
        val safe = offset.coerceIn(0, source.length)
        val start = if (safe <= 0) 0 else source.lastIndexOf('\n', safe - 1) + 1
        val end = source.indexOf('\n', safe).let { if (it < 0) source.length else it }
        return start to end
    }

    private fun selectedLineRange(source: String = text): Pair<Int, Int> {
        val low = minOf(selectionStart, selectionEnd).coerceIn(0, source.length)
        val high = maxOf(selectionStart, selectionEnd).coerceIn(low, source.length)
        val start = if (low == 0) 0 else source.lastIndexOf('\n', low - 1) + 1
        val effectiveEnd = if (high > low && source.getOrNull(high - 1) == '\n') high - 1 else high
        val endLine = source.indexOf('\n', effectiveEnd).let { if (it < 0) source.length else it }
        val end = if (endLine < source.length) endLine + 1 else endLine
        return start to end
    }

    private fun languageLineComment(): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "py", "sh", "bash", "yaml", "yml", "toml", "properties", "ini", "conf", "cmake", "pro" -> "#"
        else -> "//"
    }

    private fun blockCommentMarkers(): Pair<String, String> = when (fileName.substringAfterLast('.', "").lowercase()) {
        "xml", "html", "htm", "svg", "vue", "svelte" -> "<!--" to "-->"
        "sql", "kt", "kts", "java", "c", "h", "cpp", "cc", "cxx", "hpp", "hh", "hxx",
        "js", "jsx", "ts", "tsx", "mjs", "cjs", "css", "scss", "sass", "less", "gradle",
        "groovy", "go", "rs", "swift", "cs", "csharp", "php", "dart", "scala", "php3",
        "php4", "php5", "php7", "php8", "vue", "svelte" -> "/*" to "*/"
        else -> "" to ""
    }

    fun insertTab() = insert(" ".repeat(settings.tabSize))

    fun indentSelection(outdent: Boolean = false) {
        val source = text
        val (start, end) = selectedLineRange(source)
        if (start >= end) return
        val original = source.substring(start, end)
        val lines = original.split('\n')
        val unit = " ".repeat(settings.tabSize)
        val changed = lines.map { line ->
            if (line.isEmpty()) line
            else if (!outdent) unit + line
            else when {
                line.startsWith('\t') -> line.drop(1)
                line.startsWith(unit) -> line.drop(unit.length)
                else -> line.dropWhile { it == ' ' }.let { rest ->
                    val removed = line.length - rest.length
                    line.drop(minOf(settings.tabSize, removed))
                }
            }
        }.joinToString("\n")
        if (changed == original) return
        val collapsed = selectionStart == selectionEnd
        val oldOffset = (selectionStart - start).coerceIn(0, original.length)
        editText.text?.replace(start, end, changed)
        if (collapsed) {
            val oldLineStart = original.lastIndexOf('\n', (oldOffset - 1).coerceAtLeast(0)).let { if (oldOffset == 0) 0 else it + 1 }
            val newLineStart = changed.lastIndexOf('\n', (oldOffset - 1).coerceAtLeast(0)).let { if (oldOffset == 0) 0 else it + 1 }
            val oldPrefix = original.substring(oldLineStart, oldOffset.coerceAtMost(original.length))
            val newLineEnd = changed.indexOf('\n', newLineStart).let { if (it < 0) changed.length else it }
            val newPrefix = changed.substring(newLineStart, newLineEnd).take(oldPrefix.length + settings.tabSize + 1)
            val mapped = start + newLineStart + newPrefix.length
            editText.setSelection(mapped.coerceIn(0, text.length))
        } else {
            editText.setSelection(start, (start + changed.length).coerceIn(start, text.length))
        }
    }

    fun toggleLineComment() {
        val source = text
        val (start, end) = selectedLineRange(source)
        if (start >= end) return
        val marker = languageLineComment()
        val original = source.substring(start, end)
        val lines = original.split('\n')
        val nonBlank = lines.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return
        val remove = nonBlank.all { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith(marker)
        }
        val changed = lines.map { line ->
            if (line.isBlank()) line else {
                val indent = line.takeWhile { it == ' ' || it == '\t' }
                val rest = line.drop(indent.length)
                if (remove) {
                    val without = rest.removePrefix(marker)
                    indent + if (without.startsWith(" ")) without.drop(1) else without
                } else {
                    indent + marker + " " + rest
                }
            }
        }.joinToString("\n")
        if (changed == original) return
        val collapsed = selectionStart == selectionEnd
        val oldOffset = (selectionStart - start).coerceIn(0, original.length)
        editText.text?.replace(start, end, changed)
        if (collapsed) {
            val lineStart = changed.lastIndexOf('\n', (oldOffset - 1).coerceAtLeast(0)).let { if (oldOffset == 0) 0 else it + 1 }
            val lineEnd = changed.indexOf('\n', lineStart).let { if (it < 0) changed.length else it }
            val line = changed.substring(lineStart, lineEnd)
            val caret = lineStart + line.takeWhile { it == ' ' || it == '\t' }.length + if (remove) 0 else marker.length + 1
            editText.setSelection((start + caret).coerceIn(0, text.length))
        } else {
            editText.setSelection(start, (start + changed.length).coerceIn(start, text.length))
        }
    }

    fun toggleBlockComment() {
        val source = text
        val selectionLow = minOf(selectionStart, selectionEnd)
        val selectionHigh = maxOf(selectionStart, selectionEnd)
        val markers = blockCommentMarkers()
        if (markers.first.isEmpty()) {
            toggleLineComment()
            return
        }
        val start: Int
        val end: Int
        if (selectionLow == selectionHigh) {
            val bounds = lineBounds(selectionLow, source)
            start = bounds.first
            end = bounds.second
        } else {
            start = selectionLow.coerceIn(0, source.length)
            end = selectionHigh.coerceIn(start, source.length)
        }
        if (end <= start) return
        val selected = source.substring(start, end)
        val alreadyWrapped = selected.startsWith(markers.first) && selected.endsWith(markers.second) &&
            selected.length >= markers.first.length + markers.second.length
        val replacement = if (alreadyWrapped) {
            selected.removePrefix(markers.first).removeSuffix(markers.second)
        } else {
            markers.first + selected + markers.second
        }
        editText.text?.replace(start, end, replacement)
        if (alreadyWrapped) editText.setSelection(start, start + replacement.length)
        else editText.setSelection(start + markers.first.length, start + markers.first.length + selected.length)
    }

    fun duplicateLine() {
        val source = text
        val (start, end) = selectedLineRange(source)
        if (start >= end) return
        val block = source.substring(start, end)
        val insertion = if (block.endsWith("\n")) block else "\n" + block
        val insertAt = end
        editText.text?.insert(insertAt, insertion)
        val duplicateStart = if (block.endsWith("\n")) insertAt else insertAt + 1
        editText.setSelection(duplicateStart.coerceIn(0, text.length))
    }

    fun deleteLine() {
        val source = text
        val (start, end) = selectedLineRange(source)
        if (start >= end) return
        val removeStart = if (end == source.length && start > 0 && selectionStart == selectionEnd) start - 1 else start
        val removeEnd = end
        editText.text?.delete(removeStart, removeEnd)
        editText.setSelection(removeStart.coerceIn(0, text.length))
    }

    fun moveLine(direction: Int) {
        if (direction == 0) return
        val source = text
        if (source.isEmpty()) return
        val caret = selectionStart.coerceIn(0, source.length)
        val (lineStart, lineEnd) = lineBounds(caret, source)
        val column = (caret - lineStart).coerceAtLeast(0)
        if (direction < 0) {
            if (lineStart == 0) return
            val previousStart = source.lastIndexOf('\n', (lineStart - 2).coerceAtLeast(0)).let { if (lineStart <= 1) 0 else it + 1 }
            val previous = source.substring(previousStart, lineStart - 1)
            val current = source.substring(lineStart, lineEnd)
            val hasTrailingNewline = lineEnd < source.length
            val replacement = current + "\n" + previous + if (hasTrailingNewline) "\n" else ""
            val replaceEnd = if (hasTrailingNewline) lineEnd + 1 else lineEnd
            editText.text?.replace(previousStart, replaceEnd, replacement)
            editText.setSelection((previousStart + column).coerceAtMost((previousStart + current.length).coerceAtMost(text.length)))
        } else {
            if (lineEnd >= source.length) return
            val nextStart = lineEnd + 1
            val nextEnd = source.indexOf('\n', nextStart).let { if (it < 0) source.length else it }
            val next = source.substring(nextStart, nextEnd)
            val current = source.substring(lineStart, lineEnd)
            val hasTrailingNewline = nextEnd < source.length
            val replacement = next + "\n" + current + if (hasTrailingNewline) "\n" else ""
            val replaceEnd = if (hasTrailingNewline) nextEnd + 1 else nextEnd
            editText.text?.replace(lineStart, replaceEnd, replacement)
            val movedStart = lineStart + next.length + 1
            editText.setSelection((movedStart + column).coerceAtMost((movedStart + current.length).coerceAtMost(text.length)))
        }
    }

    fun joinLine() {
        val source = text
        val (start, end) = lineBounds(selectionStart, source)
        if (end >= source.length) return
        val nextStart = end + 1
        val nextEnd = source.indexOf('\n', nextStart).let { if (it < 0) source.length else it }
        val nextLine = source.substring(nextStart, nextEnd)
        val trimmedNext = nextLine.dropWhile { it == ' ' || it == '\t' }
        val currentLine = source.substring(start, end)
        val joiner = if (currentLine.isEmpty() || currentLine.last().isWhitespace()) "" else " "
        editText.text?.replace(end, nextStart + (nextLine.length - trimmedNext.length), joiner)
        editText.setSelection((end + joiner.length).coerceAtMost(text.length))
    }

    fun selectLine() {
        val (start, end) = lineBounds(selectionStart)
        editText.setSelection(start, end)
    }

    fun selectWord() {
        val source = text
        if (source.isEmpty()) return
        val caret = selectionStart.coerceIn(0, source.length)
        val probe = if (caret == source.length) caret - 1 else caret
        if (probe < 0) return
        fun word(c: Char) = c.isLetterOrDigit() || c == '_'
        if (!word(source[probe])) return
        var start = probe
        var end = probe + 1
        while (start > 0 && word(source[start - 1])) start--
        while (end < source.length && word(source[end])) end++
        editText.setSelection(start, end)
    }

    fun selectAll() {
        editText.selectAll()
        editText.requestFocus()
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
        editText.isHorizontalScrollBarEnabled = !value.wordWrap
        editText.isVerticalScrollBarEnabled = true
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
        updateCurrentLine(lineStart, source)
        scheduleBracketHighlight()
    }

    private fun updateCurrentLine(lineStart: Int, source: String) {
        val editable = editText.text ?: return
        editable.getSpans(0, editable.length, NativeCurrentLineSpan::class.java).forEach(editable::removeSpan)
        val end = source.indexOf('\n', lineStart).let { if (it < 0) source.length else it }
        if (end > lineStart) {
            editable.setSpan(NativeCurrentLineSpan(0x0BFFFFFF), lineStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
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
            } else if (ch == '"' || ch == '\'' || (ch == '`' && syntaxExtension in setOf("js", "jsx", "ts", "tsx", "mjs", "cjs", "php"))) {
                val quote = ch
                val triple = (quote == '"' || quote == '\'') &&
                    (source.startsWith("\"\"\"", i) || source.startsWith("'''", i))
                val delimiter = when {
                    triple && source.startsWith("\"\"\"", i) -> "\"\"\""
                    triple -> "'''"
                    else -> quote.toString()
                }
                var end = i + delimiter.length
                var escaped = false
                while (end < source.length) {
                    if (triple && source.startsWith(delimiter, end)) {
                        end += delimiter.length
                        break
                    }
                    val current = source[end]
                    if (!triple && current == quote && !escaped) { end++; break }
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
            (extension in setOf(
                "py", "pyi", "sh", "bash", "zsh", "fish", "yaml", "yml", "toml", "pro",
                "properties", "cmake", "rb", "r", "pl", "pm", "ex", "exs", "make", "mk",
                "dockerfile", "conf", "ini", "tf", "hcl",
            ) && source[index] == '#') ||
            (extension in setOf("sql", "lua", "hs", "haskell") && source.startsWith("--", index))

    private fun keywordsFor(extension: String): Set<String> = when (extension) {
        "kt", "kts" -> KOTLIN_KEYWORDS
        "java" -> JAVA_KEYWORDS
        "c", "h" -> C_KEYWORDS
        "cpp", "cc", "cxx", "hpp", "hh", "hxx" -> CPP_KEYWORDS
        "json", "jsonc" -> setOf("true", "false", "null")
        "xml", "html", "htm", "svg", "vue", "svelte" -> setOf(
            "xmlns", "android", "tools", "manifest", "application", "activity", "uses-sdk", "uses-permission",
            "html", "head", "body", "title", "meta", "link", "script", "style", "div", "span", "main",
            "section", "article", "header", "footer", "nav", "button", "input", "form", "label", "table",
            "thead", "tbody", "tr", "td", "th", "ul", "ol", "li", "a", "img", "p", "h1", "h2", "h3",
        )
        "gradle" -> KOTLIN_KEYWORDS
        "cmake" -> CMAKE_ARGUMENTS
        "js", "jsx", "mjs", "cjs" -> JAVASCRIPT_KEYWORDS
        "ts", "tsx", "mts", "cts" -> TYPESCRIPT_KEYWORDS
        "py", "pyi" -> PYTHON_KEYWORDS
        "rs" -> RUST_KEYWORDS
        "go" -> GO_KEYWORDS
        "swift" -> SWIFT_KEYWORDS
        "cs", "csharp" -> CSHARP_KEYWORDS
        "php", "php3", "php4", "php5", "php7", "php8" -> PHP_KEYWORDS
        "rb", "rake", "gemspec" -> RUBY_KEYWORDS
        "dart" -> DART_KEYWORDS
        "sql" -> SQL_KEYWORDS
        "lua" -> LUA_KEYWORDS
        "sh", "bash", "zsh", "fish" -> SHELL_KEYWORDS
        "yaml", "yml" -> setOf("true", "false", "null", "yes", "no", "on", "off")
        "toml", "ini", "properties" -> setOf("true", "false", "null")
        "css", "scss", "sass", "less" -> setOf(
            "important", "inherit", "initial", "unset", "revert", "none", "auto", "block", "inline",
            "flex", "grid", "absolute", "relative", "fixed", "sticky", "solid", "transparent",
        )
        "dockerfile" -> setOf("FROM", "RUN", "CMD", "ENTRYPOINT", "COPY", "ADD", "WORKDIR", "ENV", "ARG", "USER", "EXPOSE", "VOLUME", "LABEL", "HEALTHCHECK", "SHELL", "STOPSIGNAL", "ONBUILD")
        else -> emptySet()
    }

    private fun languageLabel(name: String): String {
        if (name.equals("CMakeLists.txt", ignoreCase = true)) return "CMAKE"
        return when (name.substringAfterLast('.', "").lowercase()) {
        "kt", "kts" -> "KOTLIN"
        "java" -> "JAVA"
        "c" -> "C"
        "h", "cc", "cpp", "cxx", "hpp", "hh", "hxx" -> "C/C++"
        "xml", "html", "htm", "svg" -> "HTML/XML"
        "json", "jsonc" -> "JSON"
        "gradle" -> "GRADLE"
        "yaml", "yml" -> "YAML"
        "cmake" -> "CMAKE"
        "js", "jsx", "mjs", "cjs" -> "JAVASCRIPT"
        "ts", "tsx", "mts", "cts" -> "TYPESCRIPT"
        "py", "pyi" -> "PYTHON"
        "rs" -> "RUST"
        "go" -> "GO"
        "swift" -> "SWIFT"
        "cs", "csharp" -> "C#"
        "php", "php3", "php4", "php5", "php7", "php8" -> "PHP"
        "rb", "rake", "gemspec" -> "RUBY"
        "dart" -> "DART"
        "sql" -> "SQL"
        "lua" -> "LUA"
        "sh", "bash", "zsh", "fish" -> "SHELL"
        "css", "scss", "sass", "less" -> "CSS"
        "toml" -> "TOML"
        "dockerfile" -> "DOCKER"
        else -> "TEXTO"
        }
    }

    fun findMatchCount(): Int {
        if (searchQuery.isEmpty()) return 0
        val source = text
        return runCatching {
            if (searchRegex) {
                Regex(searchQuery, if (searchIgnoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                    .findAll(source)
                    .count { match -> !searchWholeWord || isWholeWord(source, match.range.first, match.range.last + 1) }
            } else {
                var count = 0
                var from = 0
                while (from <= source.length - searchQuery.length) {
                    val found = source.indexOf(searchQuery, from, ignoreCase = searchIgnoreCase)
                    if (found < 0) break
                    val end = found + searchQuery.length
                    if (!searchWholeWord || isWholeWord(source, found, end)) count++
                    from = found + maxOf(1, searchQuery.length)
                }
                count
            }
        }.getOrDefault(0)
    }

    private fun isWholeWord(source: String, start: Int, end: Int): Boolean {
        fun isWord(ch: Char?) = ch != null && (ch.isLetterOrDigit() || ch == '_')
        return !isWord(source.getOrNull(start - 1)) && !isWord(source.getOrNull(end))
    }

    private fun findMatch(
        source: String,
        query: String,
        from: Int,
        ignoreCase: Boolean,
        regex: Boolean,
        forward: Boolean,
        wholeWord: Boolean = false,
    ): IntRange? {
        if (query.isEmpty()) return null
        return try {
            if (regex) {
                val pattern = Regex(query, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                val matches = pattern.findAll(source).filter { match ->
                    (!wholeWord || isWholeWord(source, match.range.first, match.range.last + 1))
                }
                if (forward) matches.firstOrNull { it.range.first >= from }?.range
                else matches.lastOrNull { it.range.first <= from }?.range
            } else {
                var cursor = from.coerceIn(0, source.length)
                while (cursor <= source.length - query.length) {
                    val found = if (forward) source.indexOf(query, cursor, ignoreCase)
                        else source.lastIndexOf(query, cursor, ignoreCase)
                    if (found < 0) return null
                    val end = found + query.length
                    if (!wholeWord || isWholeWord(source, found, end)) return found until end
                    cursor = if (forward) found + 1 else found - 1
                    if (cursor < 0) return null
                }
                null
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
        private val JAVASCRIPT_KEYWORDS = setOf(
            "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger", "default",
            "delete", "do", "else", "export", "extends", "false", "finally", "for", "from", "function", "if",
            "import", "in", "instanceof", "let", "new", "null", "of", "return", "static", "super", "switch",
            "this", "throw", "true", "try", "typeof", "undefined", "var", "void", "while", "with", "yield",
        )
        private val TYPESCRIPT_KEYWORDS = JAVASCRIPT_KEYWORDS + setOf(
            "abstract", "any", "as", "asserts", "bigint", "boolean", "declare", "enum", "implements",
            "interface", "keyof", "module", "namespace", "never", "number", "object", "private", "protected",
            "public", "readonly", "require", "satisfies", "string", "symbol", "type", "unknown", "unique",
        )
        private val PYTHON_KEYWORDS = setOf(
            "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif",
            "else", "except", "False", "finally", "for", "from", "global", "if", "import", "in", "is",
            "lambda", "None", "nonlocal", "not", "or", "pass", "raise", "return", "True", "try", "while",
            "with", "yield", "match", "case",
        )
        private val RUST_KEYWORDS = setOf(
            "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum", "extern",
            "false", "fn", "for", "if", "impl", "in", "let", "loop", "match", "mod", "move", "mut", "pub",
            "ref", "return", "self", "Self", "static", "struct", "super", "trait", "true", "type", "unsafe",
            "use", "where", "while",
        )
        private val GO_KEYWORDS = setOf(
            "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for",
            "func", "go", "goto", "if", "import", "interface", "map", "package", "range", "return", "select",
            "struct", "switch", "type", "var", "true", "false", "nil", "iota",
        )
        private val SWIFT_KEYWORDS = setOf(
            "associatedtype", "class", "deinit", "enum", "extension", "fileprivate", "func", "import", "init",
            "inout", "internal", "let", "open", "operator", "private", "protocol", "public", "rethrows",
            "static", "struct", "subscript", "typealias", "var", "break", "case", "continue", "default",
            "defer", "do", "else", "fallthrough", "for", "guard", "if", "in", "repeat", "return", "throw",
            "switch", "where", "while", "as", "catch", "false", "is", "nil", "super", "self", "Self", "true",
            "try", "throws",
        )
        private val CSHARP_KEYWORDS = setOf(
            "abstract", "as", "async", "await", "base", "bool", "break", "byte", "case", "catch", "char",
            "checked", "class", "const", "continue", "decimal", "default", "delegate", "do", "double", "else",
            "enum", "event", "explicit", "extern", "false", "finally", "fixed", "float", "for", "foreach",
            "goto", "if", "implicit", "in", "int", "interface", "internal", "is", "lock", "long", "namespace",
            "new", "null", "object", "operator", "out", "override", "params", "private", "protected", "public",
            "readonly", "ref", "return", "sbyte", "sealed", "short", "sizeof", "stackalloc", "static", "string",
            "struct", "switch", "this", "throw", "true", "try", "typeof", "uint", "ulong", "unchecked", "unsafe",
            "ushort", "using", "var", "virtual", "void", "volatile", "while",
        )
        private val PHP_KEYWORDS = setOf(
            "abstract", "and", "array", "as", "break", "callable", "case", "catch", "class", "clone", "const",
            "continue", "declare", "default", "die", "do", "echo", "else", "elseif", "empty", "endfor",
            "endforeach", "endif", "endswitch", "endwhile", "eval", "exit", "extends", "false", "final",
            "finally", "for", "foreach", "function", "global", "if", "implements", "include", "include_once",
            "instanceof", "interface", "isset", "list", "namespace", "new", "null", "or", "print", "private",
            "protected", "public", "require", "require_once", "return", "static", "switch", "throw", "trait",
            "true", "try", "unset", "use", "var", "while", "yield",
        )
        private val RUBY_KEYWORDS = setOf(
            "alias", "and", "begin", "BEGIN", "break", "case", "class", "def", "defined", "do", "else", "elsif",
            "end", "END", "ensure", "false", "for", "if", "in", "module", "next", "nil", "not", "or", "redo",
            "rescue", "retry", "return", "self", "super", "then", "true", "undef", "unless", "until", "when",
            "while", "yield",
        )
        private val DART_KEYWORDS = setOf(
            "abstract", "as", "assert", "async", "await", "break", "case", "catch", "class", "const", "continue",
            "covariant", "default", "deferred", "do", "dynamic", "else", "enum", "export", "extends", "extension",
            "external", "factory", "false", "final", "finally", "for", "Function", "get", "hide", "if", "implements",
            "import", "in", "interface", "is", "late", "library", "mixin", "new", "null", "on", "operator", "part",
            "required", "rethrow", "return", "sealed", "set", "show", "static", "super", "switch", "sync", "this",
            "throw", "true", "try", "typedef", "var", "void", "while", "with", "yield",
        )
        private val SQL_KEYWORDS = setOf(
            "add", "all", "alter", "and", "as", "asc", "between", "by", "case", "cast", "check", "column",
            "commit", "constraint", "create", "cross", "current_date", "database", "default", "delete", "desc",
            "distinct", "drop", "else", "end", "except", "exists", "foreign", "from", "full", "group", "having",
            "if", "in", "index", "inner", "insert", "intersect", "into", "is", "join", "key", "left", "like",
            "limit", "not", "null", "offset", "on", "or", "order", "outer", "primary", "references", "right",
            "rollback", "select", "set", "table", "then", "true", "union", "unique", "update", "using", "values",
            "view", "when", "where",
        )
        private val LUA_KEYWORDS = setOf(
            "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "goto", "if", "in",
            "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while",
        )
        private val SHELL_KEYWORDS = setOf(
            "case", "coproc", "do", "done", "elif", "else", "esac", "export", "fi", "for", "function", "if",
            "in", "local", "readonly", "return", "select", "set", "shift", "then", "time", "trap", "typeset",
            "until", "unset", "wait", "while",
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
private class NativeCurrentLineSpan(color: Int) : BackgroundColorSpan(color)
