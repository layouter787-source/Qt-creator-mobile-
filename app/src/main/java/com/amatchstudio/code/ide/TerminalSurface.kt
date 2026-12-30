package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.tr
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.amatchstudio.code.i18n.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Dá à barra de ferramentas acesso à vista do terminal que está no ecrã. */
class TerminalController {
    internal var view: TerminalView? = null
    fun sendKey(key: TerminalKey, modifiers: Int = 0) { view?.sendKey(key, modifiers) }
    fun sendText(text: String, modifiers: Int = 0) { view?.sendText(text, modifiers) }
    fun paste() { view?.paste() }
    fun copy() { view?.copyOrExplain() }
    fun copyAll() { view?.copyAll() }
    fun selectAll() { view?.selectAll() }
    fun showKeyboard() { view?.showKeyboard() }
    fun hideKeyboard() { view?.hideKeyboard() }
}

private const val PREFERENCES = "terminal"
private const val FONT_SIZE = "font_size"
private const val DEFAULT_FONT_SIZE = 12f

/** Terminal da AMATCH Studio Code dentro do Compose. */
@Composable
fun TerminalSurface(
    session: TerminalShellSession,
    controller: TerminalController,
    modifiers: TerminalModifierState,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }
    val askAi = LocalAskAi.current
    var menu by remember { mutableStateOf<SelectionMenu?>(null) }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { TerminalView(it).apply { setFontSize(preferences.getFloat(FONT_SIZE, DEFAULT_FONT_SIZE)) } },
            update = { view ->
                controller.view = view
                menu = view.menu
                view.menu.askAi = askAi
                view.client = object : TerminalViewClient {
                    override fun onInput(bytes: ByteArray) = session.sendControlBytes(bytes)
                    override fun onSizeChanged(rows: Int, cols: Int) = session.resize(rows, cols)
                    override fun onOpenUrl(url: String) = session.requestUrl(url)
                    override fun onFocused() = onFocused()
                    override fun onFontSizeChanged(sp: Float) { preferences.edit().putFloat(FONT_SIZE, sp).apply() }
                    override val stickyModifiers get() = modifiers.mask
                }
                view.attach(session.engine)
            },
            onRelease = { view -> if (controller.view === view) controller.view = null },
        )
        menu?.let { SelectionToolbar(it) }
    }

    // Um programa pode pedir para abrir uma ligação (login dos agentes); a decisão é sempre do utilizador.
    val url by session.urlRequest.collectAsStateWithLifecycle()
    url?.let { target ->
        IdeAlertDialog(
            onDismissRequest = session::clearUrlRequest,
            title = { Text("Abrir no navegador?") },
            text = { Text(target.take(400)) },
            confirmButton = {
                DialogConfirmButton(onClick = {
                    session.clearUrlRequest()
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { Toast.makeText(context, tr("Não há navegador disponível."), Toast.LENGTH_LONG).show() }
                }) { Text("Abrir") }
            },
            dismissButton = { DialogDismissButton(onClick = session::clearUrlRequest) { Text("Cancelar") } },
        )
    }
}

/** Tecla da barra por cima do teclado. */
internal class TerminalQuickKey(val label: String, val send: (TerminalController) -> Unit)

/** As setas são as mais usadas nos menus dos agentes: ficam logo no início da barra. */
internal val terminalArrowKeys: List<TerminalQuickKey> =
    listOf("↑" to TerminalKey.UP, "↓" to TerminalKey.DOWN, "←" to TerminalKey.LEFT, "→" to TerminalKey.RIGHT)
        .map { (label, key) -> TerminalQuickKey(label) { it.sendKey(key, 0) } }

internal val terminalQuickKeys: List<TerminalQuickKey> = run {
    fun key(label: String, key: TerminalKey, modifiers: Int = 0) = TerminalQuickKey(label) { it.sendKey(key, modifiers) }
    fun text(label: String, text: String, modifiers: Int = 0) = TerminalQuickKey(label) { it.sendText(text, modifiers) }
    listOf(
        key("ESC", TerminalKey.ESCAPE),
        key("TAB", TerminalKey.TAB),
        key("⇧TAB", TerminalKey.TAB, TerminalModifiers.SHIFT), // muda o modo do Claude Code
        text("^C", "c", TerminalModifiers.CTRL),
        TerminalQuickKey("COPIAR") { it.copy() },
        TerminalQuickKey("COLAR") { it.paste() },
        key("⏎+", TerminalKey.ENTER, TerminalModifiers.ALT), // nova linha sem enviar
        text("/", "/"), text("-", "-"), text("|", "|"), text("~", "~"),
        text("^D", "d", TerminalModifiers.CTRL), text("^Z", "z", TerminalModifiers.CTRL),
        text("^R", "r", TerminalModifiers.CTRL), text("^L", "l", TerminalModifiers.CTRL),
        text("^O", "o", TerminalModifiers.CTRL),
        key("HOME", TerminalKey.HOME), key("END", TerminalKey.END),
        key("PGUP", TerminalKey.PAGE_UP), key("PGDN", TerminalKey.PAGE_DOWN), key("DEL", TerminalKey.DELETE),
    )
}
