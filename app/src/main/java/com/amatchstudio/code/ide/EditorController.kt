package com.amatchstudio.code.ide

/** Pesquisa num texto: pares (início, fim) de cada ocorrência, por ordem e sem sobreposição. */
internal fun findRanges(text: String, query: String, ignoreCase: Boolean, regex: Boolean, wholeWord: Boolean, limit: Int = 20_000): IntArray {
    if (query.isEmpty()) return IntArray(0)
    val found = ArrayList<Int>()
    fun word(index: Int) = index in text.indices && (text[index].isLetterOrDigit() || text[index] == '_')
    fun add(start: Int, end: Int) {
        if (wholeWord && ((word(start) && word(start - 1)) || (word(end - 1) && word(end)))) return
        found += start
        found += end
    }
    if (regex) {
        val options = buildSet { add(RegexOption.MULTILINE); if (ignoreCase) add(RegexOption.IGNORE_CASE) }
        val pattern = runCatching { Regex(query, options) }.getOrNull() ?: return IntArray(0)
        for (match in pattern.findAll(text)) {
            if (match.value.isNotEmpty()) add(match.range.first, match.range.last + 1)
            if (found.size >= limit * 2) break
        }
    } else {
        var at = text.indexOf(query, 0, ignoreCase)
        while (at >= 0 && found.size < limit * 2) {
            add(at, at + query.length)
            at = text.indexOf(query, at + query.length, ignoreCase)
        }
    }
    return found.toIntArray()
}

/** Operações do editor para a barra de ferramentas, a pesquisa e o assistente de IA. */
internal class EditorController(private val view: EditorView) {
    fun hideSuggestions() = view.hideSuggestions()

    private class Document(val engine: EditorEngine)

    /** Os ficheiros abertos mantêm o cursor e o histórico de anular ao trocar de separador. */
    private val documents = LinkedHashMap<String, Document>(16, 0.75f, true)
    private var ranges = IntArray(0)
    private var current = -1
    private var search: Search? = null
    private var searchedRevision = -1

    private data class Search(val query: String, val ignoreCase: Boolean, val regex: Boolean, val wholeWord: Boolean)

    val text: String get() = view.engine?.text.orEmpty()
    val state: EditorState get() = view.state
    val languageName: String get() = view.engine?.languageName.orEmpty()

    fun load(path: String, value: String) {
        val normalized = value.replace("\r\n", "\n").replace('\r', '\n')
        val document = documents[path]
        if (document != null && document.engine.text == normalized) {
            view.show(document.engine)
        } else {
            document?.engine?.close()
            val engine = EditorEngine()
            engine.load(normalized, path)
            documents[path] = Document(engine)
            view.show(engine)
        }
        ranges = IntArray(0)
        current = -1
        val oldest = documents.entries.iterator()
        while (documents.size > MAX_DOCUMENTS && oldest.hasNext()) {
            val entry = oldest.next()
            if (entry.value.engine === view.engine) continue
            entry.value.engine.close()
            oldest.remove()
        }
    }

    fun dispose() {
        view.release()
        documents.values.forEach { it.engine.close() }
        documents.clear()
    }

    /** Substitui o ficheiro todo num único passo de anular. */
    fun setText(value: String) {
        val cursor = view.state.cursor
        view.edit { engine ->
            engine.run(EditorCommand.SELECT_ALL)
            engine.insert(value)
            engine.select(cursor)
        }
    }

    fun canUndo() = view.engine != null && view.state.canUndo
    fun canRedo() = view.engine != null && view.state.canRedo
    fun undo() = view.run(EditorCommand.UNDO)
    fun redo() = view.run(EditorCommand.REDO)
    /** Um símbolo da barra comporta-se como escrito no teclado; texto maior entra tal como está. */
    fun insert(value: String) { if (value.length == 1) view.typeText(value) else view.edit { it.insert(value) } }
    fun insertTab() = view.run(EditorCommand.INDENT)
    fun indentSelection(outdent: Boolean = false) = view.run(EditorCommand.INDENT, if (outdent) 1 else 0)
    fun toggleLineComment() = view.run(EditorCommand.LINE_COMMENT)
    fun toggleBlockComment() = view.run(EditorCommand.BLOCK_COMMENT)
    fun duplicateLine() = view.run(EditorCommand.DUPLICATE_LINES)
    fun deleteLine() = view.run(EditorCommand.DELETE_LINES)
    fun moveLine(direction: Int) = view.run(EditorCommand.MOVE_LINES, direction)
    fun joinLine() = view.run(EditorCommand.JOIN_LINES)
    fun selectLine() = view.run(EditorCommand.SELECT_LINE)
    fun selectWord() = view.run(EditorCommand.SELECT_WORD)
    fun selectAll() = view.run(EditorCommand.SELECT_ALL)
    fun moveCursor(command: EditorCommand, direction: Int) = view.run(command, direction)
    fun jumpToLine(lineOneBased: Int) = view.moveCursor(EditorPosition((lineOneBased - 1).coerceAtLeast(0), 0), center = true)
    fun showSuggestions() = view.showSuggestions()

    // ---- localizar e substituir

    fun find(query: String, ignoreCase: Boolean = true, regex: Boolean = false, wholeWord: Boolean = false) {
        search = Search(query, ignoreCase, regex, wholeWord).takeIf { query.isNotEmpty() }
        searchedRevision = -1
        refresh()
        if (ranges.isEmpty()) return
        val cursor = view.state.startOffset
        current = (0 until ranges.size / 2).firstOrNull { ranges[it * 2] >= cursor } ?: 0
        publish()
        view.engine?.let { reveal(it) }
    }

    private fun refresh() {
        val engine = view.engine ?: return
        val search = search
        if (search != null && searchedRevision == view.state.revision) return
        ranges = if (search == null) IntArray(0) else findRanges(engine.text, search.query, search.ignoreCase, search.regex, search.wholeWord)
        searchedRevision = view.state.revision
        if (current >= ranges.size / 2) current = ranges.size / 2 - 1
        publish()
    }

    private fun publish() = view.setMatches(view.engine?.positionsOf(ranges) ?: IntArray(0), current)

    private fun reveal(engine: EditorEngine) {
        val from = engine.positionOf(ranges[current * 2])
        val to = engine.positionOf(ranges[current * 2 + 1])
        view.edit { it.select(from, to) }
    }

    private fun step(direction: Int) {
        refresh()
        val count = ranges.size / 2
        if (count == 0) return
        current = Math.floorMod(current + direction, count)
        publish()
        view.engine?.let { reveal(it) }
    }

    fun findNext() = step(1)
    fun findPrevious() = step(-1)
    fun findMatchCount(): Int { refresh(); return ranges.size / 2 }
    fun findCurrentIndex(): Int = current

    private fun replacement(source: String, value: String): String {
        val search = search ?: return value
        if (!search.regex) return value
        val options = buildSet { add(RegexOption.MULTILINE); if (search.ignoreCase) add(RegexOption.IGNORE_CASE) }
        return runCatching { Regex(search.query, options).replaceFirst(source, value) }.getOrDefault(value)
    }

    fun replaceCurrent(value: String) {
        refresh()
        val engine = view.engine ?: return
        if (current !in 0 until ranges.size / 2) return
        val from = ranges[current * 2]
        val to = ranges[current * 2 + 1]
        val inserted = replacement(engine.textRange(from, to), value)
        view.edit { it.replace(from, to, inserted) }
        refresh()
        val next = (0 until ranges.size / 2).firstOrNull { ranges[it * 2] >= from + inserted.length } ?: 0
        if (ranges.isNotEmpty()) { current = next; publish(); reveal(engine) }
    }

    fun replaceAll(value: String) {
        refresh()
        if (ranges.isEmpty()) return
        val source = text
        val result = StringBuilder(source.length)
        var at = 0
        for (index in 0 until ranges.size / 2) {
            val from = ranges[index * 2]
            val to = ranges[index * 2 + 1]
            result.append(source, at, from).append(replacement(source.substring(from, to), value))
            at = to
        }
        setText(result.append(source, at, source.length).toString())
        refresh()
    }

    fun stopFind() {
        search = null
        ranges = IntArray(0)
        current = -1
        view.setMatches(ranges, -1)
    }

    private companion object { const val MAX_DOCUMENTS = 12 }
}
