package com.amatchstudio.code.ide

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/** Controlador partilhado pela barra de ferramentas, pesquisa e assistente de IA. */
internal class EditorHandle {
    var editor: EditorController? = null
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
    fun moveCursor(command: EditorCommand, direction: Int) { editor?.moveCursor(command, direction) }
    fun showSuggestions() { editor?.showSuggestions() }
    fun findCurrentIndex(): Int = editor?.findCurrentIndex() ?: -1
}

/** Editor próprio do AMATCH STUDIO CODE, com motor de edição nativo e ferramentas do aplicativo. */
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
    onFind: (String) -> Unit = {},
    onError: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val changed by rememberUpdatedState(onChanged)
    val save by rememberUpdatedState(onSave)
    val find by rememberUpdatedState(onFind)
    val askAi = LocalAskAi.current
    var menu by remember { mutableStateOf<SelectionMenu?>(null) }
    var status by remember { mutableStateOf("") }
    val theme = syntaxTheme(settings.syntaxThemeId)

    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    EditorView(context).also { view ->
                        menu = view.menu
                        view.layoutDirection = View.LAYOUT_DIRECTION_LTR
                        val controller = EditorController(view)
                        view.client = object : EditorViewClient {
                            override fun onEdited() = changed()
                            override fun onCursorMoved() { status = describe(controller) }
                            override fun onSave() = save()
                            override fun onFind(text: String) = find(text)
                        }
                        handle.editor = controller
                    }
                },
                // O Compose passa a direção da interface à vista; o código é sempre da esquerda para a direita.
                update = { view -> view.layoutDirection = View.LAYOUT_DIRECTION_LTR; view.applySettings(settings); view.menu.askAi = askAi; view.fileName = file.name },
                onRelease = {
                    handle.editor?.dispose()
                    handle.editor = null
                    handle.loadedPath = null
                },
            )
            menu?.let { SelectionToolbar(it) }
        }
        Text(
            status,
            modifier = Modifier.fillMaxWidth().background(Color(theme.gutterBackground)).padding(horizontal = 12.dp, vertical = 3.dp),
            color = Color(theme.muted),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }

    LaunchedEffect(revision, file.absolutePath) {
        val editor = handle.editor ?: return@LaunchedEffect
        handle.loading = true
        handle.loadedPath = null
        try {
            editor.load(file.absolutePath, text)
            status = describe(editor)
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

private fun describe(editor: EditorController): String {
    val state = editor.state
    val selected = state.endOffset - state.startOffset
    return buildString {
        append("Ln ").append(state.cursor.line + 1).append(", Col ").append(state.cursor.col + 1)
        if (selected > 0) append(" (").append(selected).append(" selecionados)")
        append("  ·  ").append(editor.languageName).append("  ·  ").append(state.lines).append(" linhas")
    }
}
