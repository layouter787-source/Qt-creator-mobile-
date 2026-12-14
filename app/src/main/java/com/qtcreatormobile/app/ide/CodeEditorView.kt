package com.qtcreatormobile.app.ide

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/** Controlador partilhado pela barra de ferramentas, pesquisa e assistente de IA. */
internal class EditorHandle {
    var editor: NativeCodeEditorController? = null
    @Volatile var loadedPath: String? = null
    var loading: Boolean = false

    fun currentText(path: String): String? = if (loadedPath == path) editor?.text else null
    fun undo() { editor?.undo() }
    fun redo() { editor?.redo() }
    fun canUndo(): Boolean = editor?.canUndo() ?: false
    fun canRedo(): Boolean = editor?.canRedo() ?: false
    fun insert(text: String) { editor?.insert(text) }
    fun find(query: String, ignoreCase: Boolean = true, regex: Boolean = false, wholeWord: Boolean = false) {
        editor?.find(query, ignoreCase, regex, wholeWord)
    }
    fun findMatchCount(): Int = editor?.findMatchCount() ?: 0
    fun findNext() { editor?.findNext() }
    fun findPrevious() { editor?.findPrevious() }
    fun replaceCurrent(text: String) { editor?.replaceCurrent(text) }
    fun replaceAll(text: String) { editor?.replaceAll(text) }
    fun stopFind() { editor?.stopFind() }
    fun indentSelection(outdent: Boolean = false) { editor?.indentSelection(outdent) }
    fun toggleLineComment() { editor?.toggleLineComment() }
    fun toggleBlockComment() { editor?.toggleBlockComment() }
    fun duplicateLine() { editor?.duplicateLine() }
    fun deleteLine() { editor?.deleteLine() }
    fun moveLine(direction: Int) { editor?.moveLine(direction) }
    fun joinLine() { editor?.joinLine() }
    fun selectLine() { editor?.selectLine() }
    fun selectWord() { editor?.selectWord() }
    fun selectAll() { editor?.selectAll() }
    fun goToLine(line: Int) { editor?.jumpToLine(line) }
    fun insertTab() { editor?.insertTab() }
    fun completionSuggestions(): List<String> = editor?.completionSuggestions().orEmpty()
    fun applyCompletion(value: String) { editor?.applyCompletion(value) }
}

/** Editor próprio do QT Creator Mobile, com motor de edição nativo e ferramentas do aplicativo. */
@Composable
internal fun CodeEditorView(
    handle: EditorHandle,
    file: File,
    text: String,
    revision: Int,
    jumpLine: Int?,
    settings: EditorSettings,
    onChanged: () -> Unit,
    onJumped: () -> Unit,
    onSave: () -> Unit = {},
    onFind: () -> Unit = {},
    onError: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            NativeCodeEditorView(context, onChanged, onSave, onFind).also { view ->
                handle.editor = view.controller
                view.applySettings(settings)
            }
        },
        update = { view -> view.setActions(onSave, onFind); view.applySettings(settings) },
        onRelease = { view ->
            view.dispose()
            handle.editor = null
            handle.loadedPath = null
        },
    )

    LaunchedEffect(revision, file.absolutePath) {
        val editor = handle.editor ?: return@LaunchedEffect
        handle.loading = true
        handle.loadedPath = null
        try {
            editor.load(file.name, text)
            handle.loadedPath = file.absolutePath
        } catch (error: Throwable) {
            onError("Não foi possível abrir " + file.name + ": " + (error.message ?: error.javaClass.simpleName))
        } finally {
            handle.loading = false
        }
    }

    LaunchedEffect(jumpLine, revision) {
        val line = jumpLine ?: return@LaunchedEffect
        val editor = handle.editor ?: return@LaunchedEffect
        if (handle.loadedPath == file.absolutePath) {
            editor.jumpToLine(line)
            onJumped()
        }
    }
}
