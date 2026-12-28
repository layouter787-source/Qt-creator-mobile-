package com.amatchstudio.code.ide

/** Comandos do motor; a ordem é a de editor_jni.cpp. */
internal enum class EditorCommand {
    UNDO, REDO, BACKSPACE, DELETE, INDENT, LINE_COMMENT, BLOCK_COMMENT, DUPLICATE_LINES, DELETE_LINES, MOVE_LINES, JOIN_LINES,
    SELECT_LINE, SELECT_WORD, SELECT_ALL, MOVE_CHAR, MOVE_WORD, MOVE_ROW, MOVE_EDGE, TOGGLE_FOLD
}

internal data class EditorPosition(val line: Int, val col: Int) : Comparable<EditorPosition> {
    override fun compareTo(other: EditorPosition) = compareValuesBy(this, other, { it.line }, { it.col })
}

internal data class EditorSuggestion(val kind: Int, val label: String, val detail: String)

/** Fotografia do cursor e do tamanho do documento. */
internal class EditorState {
    val values = IntArray(16)
    val lines get() = values[0]
    val rows get() = values[1]
    val anchor get() = EditorPosition(values[2], values[3])
    val cursor get() = EditorPosition(values[4], values[5])
    val start get() = minOf(anchor, cursor)
    val end get() = maxOf(anchor, cursor)
    val startOffset get() = values[6]
    val endOffset get() = values[7]
    val hasSelection get() = values[6] != values[7]
    val canUndo get() = values[8] != 0
    val canRedo get() = values[9] != 0
    val revision get() = values[10]
    val bracketOpen get() = EditorPosition(values[11], values[12])
    val bracketClose get() = EditorPosition(values[13], values[14])
    val maxColumns get() = values[15]
}

/** Um documento aberto no motor C++. Só pode ser usado pela thread da interface. */
internal class EditorEngine {
    private var handle = EditorEngineBridge.create()

    val text: String get() = EditorEngineBridge.getText(live())
    val selectedText: String get() = EditorEngineBridge.selectedText(live())
    val languageName: String get() = EditorEngineBridge.languageName(live())
    val completionPrefix: String get() = EditorEngineBridge.completionPrefix(live())

    fun load(text: String, fileName: String) = EditorEngineBridge.setText(live(), text, fileName)
    fun configure(tabSize: Int, wrapColumns: Int) = EditorEngineBridge.configure(live(), tabSize, wrapColumns)
    fun read(state: EditorState) = EditorEngineBridge.state(live(), state.values)
    fun textRange(from: Int, to: Int): String = EditorEngineBridge.textRange(live(), from, to)
    fun frame(firstRow: Int, count: Int, firstColumn: Int, columns: Int, colors: Boolean): IntArray =
        EditorEngineBridge.frame(live(), firstRow, count, firstColumn, columns, colors)
    fun frameText(): String = EditorEngineBridge.frameText(live())
    /** Linha e coluna visuais. */
    fun locate(position: EditorPosition) = unpack(EditorEngineBridge.locate(live(), position.line, position.col))
    fun positionAt(row: Int, column: Int) = unpack(EditorEngineBridge.positionAt(live(), row, column))
    fun positionOf(offset: Int) = unpack(EditorEngineBridge.positionOf(live(), offset))
    fun positionsOf(offsets: IntArray): IntArray = EditorEngineBridge.positionsOf(live(), offsets)
    fun select(anchor: EditorPosition, cursor: EditorPosition = anchor) =
        EditorEngineBridge.select(live(), anchor.line, anchor.col, cursor.line, cursor.col)
    fun selectWordAt(position: EditorPosition) = EditorEngineBridge.selectWordAt(live(), position.line, position.col)
    fun type(text: String) = EditorEngineBridge.type(live(), text)
    fun insert(text: String) = EditorEngineBridge.insert(live(), text)
    fun replace(from: Int, to: Int, text: String, typing: Boolean = false) = EditorEngineBridge.replaceRange(live(), from, to, text, typing)
    fun run(command: EditorCommand, argument: Int = 0, extend: Boolean = false) =
        EditorEngineBridge.command(live(), command.ordinal, argument, extend)
    fun complete(limit: Int): List<EditorSuggestion> = EditorEngineBridge.complete(live(), limit).map { row ->
        val parts = row.split('\t', limit = 3)
        EditorSuggestion(parts[0].toInt(), parts[1], parts[2])
    }
    fun accept(suggestion: EditorSuggestion) = EditorEngineBridge.accept(live(), suggestion.kind, suggestion.label)

    fun close() {
        if (handle != 0L) EditorEngineBridge.destroy(handle)
        handle = 0L
    }

    private fun live(): Long = handle.also { check(it != 0L) { "O documento já foi fechado." } }
    private fun unpack(value: Long) = EditorPosition((value ushr 32).toInt(), value.toInt())
}
