package com.amatchstudio.code.ide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.Magnifier
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.i18n.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Envia texto selecionado para a conversa com a IA; null onde não há conversa. */
internal val LocalAskAi = staticCompositionLocalOf<((String) -> Unit)?> { null }

internal class SelectionAction(val icon: ImageVector, val label: String, val run: () -> Unit)

/** O que a barra mostra; [top] e [bottom] limitam o texto selecionado, em pixels da vista. */
internal class SelectionContent(
    val top: Int,
    val bottom: Int,
    val summary: String?,
    /** Por ordem de importância: as que não cabem ficam em "Mais". */
    val actions: List<SelectionAction>,
    val paste: (String) -> Unit,
    /** Acerta uma ponta (true = início) um carácter para trás ou para a frente. */
    val nudge: ((Boolean, Int) -> Unit)?,
)

/** Liga uma vista desenhada à mão (terminal ou editor) à [SelectionToolbar]. */
internal class SelectionMenu(private val view: View, private val build: () -> SelectionContent?) {
    var content by mutableStateOf<SelectionContent?>(null)
        private set
    var askAi: ((String) -> Unit)? = null
    var isOpen = false
        private set
    private val restore = Runnable { if (isOpen) show() }

    fun show() {
        view.removeCallbacks(restore)
        content = build()
        isOpen = content != null
    }

    fun refresh() { if (isOpen && content != null) show() }

    /** Sai da frente enquanto o texto anda e volta quando ele para. */
    fun hideBriefly() {
        if (!isOpen) return
        content = null
        view.removeCallbacks(restore)
        view.postDelayed(restore, RETURN_MILLIS)
    }

    /** Escondida durante um arrasto; quem arrasta volta a chamar [show]. */
    fun hide() {
        view.removeCallbacks(restore)
        content = null
    }

    fun finish() {
        hide()
        isOpen = false
    }

    private companion object { const val RETURN_MILLIS = 400L }
}

/** O que foi copiado dentro da app. Fica só em memória. */
internal object ClipHistory {
    private const val MAX_ITEMS = 15
    private const val MAX_LENGTH = 100_000
    private val items = ArrayDeque<String>()

    @Synchronized fun add(text: String) {
        if (text.isBlank() || text.length > MAX_LENGTH) return
        items.remove(text)
        items.addFirst(text)
        while (items.size > MAX_ITEMS) items.removeLast()
    }
    @Synchronized fun all(): List<String> = items.toList()
    @Synchronized fun clear() = items.clear()
}

/** Copiar, colar e partilhar, iguais no terminal e no editor. */
internal class TextClipboard(private val context: Context, private val label: String) {
    private val manager get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    fun notice(text: String) = Toast.makeText(context, tr(text), Toast.LENGTH_SHORT).show()

    /** Devolve false se a cópia não ficou completa. */
    fun copy(text: String, tail: Boolean = false): Boolean {
        if (text.isEmpty()) { notice("Não há texto para copiar."); return false }
        // O Android recusa cópias enormes.
        if (text.length > MAX_COPY && !tail) { notice("Texto muito grande para copiar."); return false }
        val part = if (text.length <= MAX_COPY) text else text.takeLast(MAX_COPY).substringAfter('\n')
        val copied = runCatching { manager.setPrimaryClip(ClipData.newPlainText(label, part)) }.isSuccess
        when {
            !copied -> notice("Não foi possível copiar.")
            part.length < text.length -> notice("Texto muito grande: foi copiada a parte mais recente.")
            Build.VERSION.SDK_INT < 33 -> notice("Copiado") // depois disso é o próprio Android que avisa
        }
        if (copied) ClipHistory.add(part)
        return copied && part.length == text.length
    }

    fun text(): String? {
        val text = runCatching {
            manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        }.getOrNull()
        if (text.isNullOrEmpty()) notice("Não há nada para colar.")
        return text?.takeIf { it.isNotEmpty() }
    }

    fun share(text: String) {
        if (text.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.takeLast(MAX_COPY))
        runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private companion object { const val MAX_COPY = 200_000 }
}

/** Lupa por cima do dedo durante o arrasto (Android 9 ou mais recente). */
internal class TextLens(private val view: View) {
    private var magnifier: Any? = null

    fun show(x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < 28) return
        @Suppress("DEPRECATION")
        val lens = magnifier as? Magnifier ?: Magnifier(view).also { magnifier = it }
        lens.show(x.coerceIn(0f, view.width.toFloat()), y.coerceIn(0f, view.height.toFloat()))
    }

    fun hide() { if (Build.VERSION.SDK_INT >= 28) (magnifier as? Magnifier)?.dismiss() }
}

/** "3 linhas · 120 caracteres" */
internal fun selectionSummary(lines: Int, characters: Int?): String = listOfNotNull(
    "$lines " + tr(if (lines == 1) "linha" else "linhas"),
    characters?.let { "$it " + tr(if (it == 1) "carácter" else "caracteres") },
).joinToString(" · ")

/** Aumenta a seleção um passo: palavra, conteúdo de aspas ou parênteses, linha, bloco e por fim tudo. */
internal fun expandSelection(text: String, start: Int, end: Int): IntRange {
    val found = ArrayList<Pair<Int, Int>>()
    fun offer(from: Int, to: Int) { if (from <= start && to >= end && to - from > end - start) found += from to to }
    fun word(index: Int) = index in text.indices && (text[index].isLetterOrDigit() || text[index] == '_')

    var from = start
    var to = end
    while (word(from - 1)) from--
    while (word(to)) to++
    offer(from, to)

    val lineStart = text.lastIndexOf('\n', start - 1) + 1
    val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
    var trimmed = lineStart
    while (trimmed < start && text[trimmed].isWhitespace()) trimmed++
    offer(trimmed, lineEnd)
    offer(lineStart, lineEnd)
    offer(lineStart, minOf(lineEnd + 1, text.length))

    // As aspas só contam dentro da linha.
    if ('\n' !in text.substring(start, end)) for (quote in "\"'`") {
        val open = (lineStart until start).lastOrNull { text[it] == quote } ?: continue
        if ((lineStart until open).count { text[it] == quote } % 2 != 0) continue
        val close = (end until lineEnd).firstOrNull { text[it] == quote } ?: continue
        offer(open + 1, close)
        offer(open, close + 1)
    }

    // Par de parênteses mais próximo que envolve a seleção.
    val pairs = mapOf(')' to '(', ']' to '[', '}' to '{')
    val closed = ArrayDeque<Char>()
    var open = start - 1
    while (open >= 0) {
        val char = text[open]
        if (char in pairs) closed.addLast(pairs.getValue(char))
        else if (char in pairs.values) { if (closed.isEmpty()) break else closed.removeLast() }
        open--
    }
    if (open >= 0) {
        val opener = text[open]
        val closer = pairs.entries.first { it.value == opener }.key
        var depth = 0
        for (index in end until text.length) {
            if (text[index] == opener) depth++
            else if (text[index] == closer && depth-- == 0) {
                offer(open + 1, index)
                offer(open, index + 1)
                break
            }
        }
    }
    offer(0, text.length)
    val best = found.minByOrNull { it.second - it.first } ?: (start to end)
    return best.first until best.second
}

private enum class ToolbarPage { MAIN, MORE, HISTORY }

/** Barra de seleção da AMATCH: fica por cima da vista, junto do texto, sem lhe tirar o teclado. */
@Composable
internal fun SelectionToolbar(menu: SelectionMenu, modifier: Modifier = Modifier) {
    val content = menu.content ?: return
    Layout(modifier = modifier.fillMaxSize(), content = { ToolbarCard(content) }) { measurables, constraints ->
        val margin = 8.dp.roundToPx()
        val card = measurables.first().measure(
            constraints.copy(
                minWidth = 0, minHeight = 0,
                maxWidth = minOf(constraints.maxWidth - 2 * margin, 440.dp.roundToPx()).coerceAtLeast(0),
                maxHeight = (constraints.maxHeight - 2 * margin).coerceAtLeast(0),
            ),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            val lowest = maxOf(margin, constraints.maxHeight - card.height - margin)
            val above = content.top - card.height - margin
            val below = content.bottom + margin
            val y = when {
                above >= 0 -> above
                below <= lowest -> below
                else -> lowest
            }
            card.place((constraints.maxWidth - card.width) / 2, y)
        }
    }
}

@Composable
private fun ToolbarCard(content: SelectionContent) {
    var page by remember { mutableStateOf(ToolbarPage.MAIN) }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 10.dp,
    ) {
        BoxWithConstraints(Modifier.padding(4.dp)) {
            val fits = (maxWidth / 54.dp).toInt().coerceAtLeast(3)
            val history = ClipHistory.all()
            val all = content.actions + listOfNotNull(
                SelectionAction(IdeIcons.history, "Histórico") { page = ToolbarPage.HISTORY }.takeIf { history.isNotEmpty() },
            )
            val main = if (all.size <= fits) all else all.take(fits - 1)
            Column(Modifier.fillMaxWidth()) {
                if (page != ToolbarPage.HISTORY) {
                    if (content.summary != null) SummaryRow(content.summary, content.nudge)
                    Row(Modifier.fillMaxWidth()) {
                        main.forEach { ToolbarButton(it.icon, it.label, false, Modifier.weight(1f), it.run) }
                        if (main.size < all.size) ToolbarButton(
                            IdeIcons.moreHorizontal, "Mais", page == ToolbarPage.MORE, Modifier.weight(1f),
                        ) { page = if (page == ToolbarPage.MORE) ToolbarPage.MAIN else ToolbarPage.MORE }
                    }
                }
                when (page) {
                    ToolbarPage.MAIN -> Unit
                    ToolbarPage.MORE -> {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = colors.outlineVariant)
                        Column(Modifier.heightIn(max = 148.dp).verticalScroll(rememberScrollState())) {
                            all.drop(main.size).chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth()) {
                                    pair.forEach { MoreButton(it, Modifier.weight(1f)) }
                                    if (pair.size == 1) Box(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    ToolbarPage.HISTORY -> HistoryPage(history, { page = ToolbarPage.MAIN }, content.paste)
                }
            }
        }
    }
}

@Composable
private fun SummaryRow(summary: String, nudge: ((Boolean, Int) -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (nudge != null) {
            NudgeButton(IdeIcons.caretLeft, "Início um carácter para trás") { nudge(true, -1) }
            NudgeButton(IdeIcons.caretRight, "Início um carácter para a frente") { nudge(true, 1) }
        }
        Text(
            summary, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (nudge != null) {
            NudgeButton(IdeIcons.caretLeft, "Fim um carácter para trás") { nudge(false, -1) }
            NudgeButton(IdeIcons.caretRight, "Fim um carácter para a frente") { nudge(false, 1) }
        }
    }
}

/** Repete enquanto o dedo ficar em cima. */
@Composable
private fun NudgeButton(icon: ImageVector, description: String, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(40.dp, 36.dp).clip(RoundedCornerShape(10.dp)).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                val repeat = scope.launch {
                    step()
                    delay(350)
                    while (true) { step(); delay(50) }
                }
                waitForUpOrCancellation()
                repeat.cancel()
            }
        },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = tr(description), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
}

@Composable
private fun ToolbarButton(icon: ImageVector, label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = tint)
        Text(label, color = tint, fontSize = 10.5.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MoreButton(action: SelectionAction, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = action.run).height(42.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(action.icon, contentDescription = null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(action.label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HistoryPage(items: List<String>, onBack: () -> Unit, onPaste: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(IdeIcons.arrowBack, contentDescription = tr("Voltar"), Modifier.size(18.dp))
        }
        Text("Copiado há pouco", Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
        Text(
            "Limpar",
            Modifier.clip(RoundedCornerShape(10.dp)).clickable { ClipHistory.clear(); onBack() }.padding(horizontal = 12.dp, vertical = 10.dp),
            color = colors.primary, fontSize = 13.sp,
        )
    }
    Column(Modifier.heightIn(max = 176.dp).verticalScroll(rememberScrollState())) {
        items.forEach { item ->
            androidx.compose.material3.Text(
                item.take(300).trim(),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPaste(item) }.padding(horizontal = 12.dp, vertical = 9.dp),
                fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp,
            )
        }
    }
}
