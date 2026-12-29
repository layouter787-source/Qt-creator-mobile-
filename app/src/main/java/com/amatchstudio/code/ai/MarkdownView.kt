package com.amatchstudio.code.ai

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.LeftToRight
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.i18n.RawText as Text
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeTextButton
import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.ide.highlightedCode
import com.amatchstudio.code.iui.Diagram
import com.amatchstudio.code.iui.MdAlign
import com.amatchstudio.code.iui.MdBlock

/** O que se pode fazer com um pedaço de código. Uma ação nula não aparece. */
internal class CodeActions(val copy: (String) -> Unit, val insert: ((String) -> Unit)? = null, val replace: ((String) -> Unit)? = null)

/** O que um componente guarda enquanto a pessoa mexe nele. */
internal interface UiMemory {
    operator fun get(name: String): Any?
    operator fun set(name: String, value: Any?)
}

@Composable
internal fun rememberUiMemory(): UiMemory = remember {
    object : UiMemory {
        private val values = mutableStateMapOf<String, Any?>()
        override fun get(name: String) = values[name]
        override fun set(name: String, value: Any?) { values[name] = value }
    }
}

/** Um bloco que chega durante a resposta aparece com suavidade; os de uma conversa antiga já lá estão. */
@Composable
internal fun Modifier.arriving(live: Boolean): Modifier {
    val shown = remember { Animatable(if (live) 0f else 1f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(220)) }
    return graphicsLayer { alpha = shown.value }
}

/** A parte em Markdown de uma resposta. Só os blocos que mudaram voltam a ser desenhados. */
@Composable
internal fun MarkdownView(blocks: List<MdBlock>, live: Boolean, actions: CodeActions) {
    SelectionContainer {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            blocks.forEachIndexed { index, block -> key(index) { Box(Modifier.arriving(live)) { MarkdownBlock(block, actions) } } }
        }
    }
}

@Composable
private fun MarkdownBlock(block: MdBlock, actions: CodeActions) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val body = type.bodyLarge.copy(fontSize = 15.5.sp, lineHeight = 24.sp)
    when (block) {
        is MdBlock.Heading -> RichText(
            block.text, Modifier.padding(top = if (block.level <= 2) 8.dp else 4.dp),
            style = body.copy(fontWeight = FontWeight.SemiBold, fontSize = when (block.level) { 1 -> 22.sp; 2 -> 19.sp; 3 -> 17.sp; else -> 15.5.sp }, lineHeight = when (block.level) { 1 -> 29.sp; 2 -> 26.sp; else -> 24.sp }),
        )
        is MdBlock.Paragraph -> RichText(block.text, style = body)
        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(colors.outlineVariant, RoundedCornerShape(2.dp)))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { block.blocks.forEachIndexed { index, inner -> key(index) { MarkdownBlock(inner, actions) } } }
        }
        is MdBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            block.items.forEachIndexed { index, item ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item.checked != null) TaskBox(item.checked == true)
                    else Text(if (block.ordered) "${block.start + index}." else "•", Modifier.widthIn(min = if (block.ordered) 20.dp else 10.dp), style = body, color = colors.onSurfaceVariant)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) { item.blocks.forEachIndexed { at, inner -> key(at) { MarkdownBlock(inner, actions) } } }
                }
            }
        }
        is MdBlock.Code -> DisableSelection { CodeBlock(block.code, block.language, block.closed, actions) }
        is MdBlock.Table -> DataTable("", block.columns, block.rows, block.align, rememberUiMemory())
        is MdBlock.Math -> MathFormula(block.tex)
        MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp), color = colors.outlineVariant)
    }
}

@Composable
internal fun TaskBox(done: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.padding(top = 3.dp).size(17.dp).then(if (done) Modifier.background(uiInk(), RoundedCornerShape(5.dp)) else Modifier.border(1.5.dp, colors.outline, RoundedCornerShape(5.dp))),
        contentAlignment = Alignment.Center,
    ) { if (done) Icon(IdeIcons.check, "Concluída", Modifier.size(11.dp), tint = Color.White) }
}

/** Um bloco de código, desenhado pelo que é: diagrama, fórmula, diferenças, saída de um comando ou código. */
@Composable
internal fun CodeBlock(code: String, language: String, closed: Boolean, actions: CodeActions, title: String = "") {
    val kind = language.lowercase().substringBefore(' ')
    val diagram = remember(code, kind, closed) { if (closed && kind == "mermaid") Diagram.mermaid(code) else null }
    when {
        diagram != null -> DiagramView(diagram, Modifier.padding(vertical = 4.dp))
        closed && kind in setOf("math", "latex", "tex", "katex") && "\\documentclass" !in code -> MathFormula(code.trim().removeSurrounding("$$").removeSurrounding("\\[", "\\]"))
        kind == "diff" || kind == "patch" -> DiffPanel(code, title, actions)
        kind in setOf("console", "terminal", "output", "log", "shell-session") -> TerminalPanel(code, title, actions)
        else -> CodePanel(code, title.ifBlank { language }, language, closed, actions)
    }
}

private const val FOLDED_LINES = 24
private const val MAX_LINES = 2_000

@Composable
private fun PanelHeader(title: String, code: String, actions: CodeActions, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 8.dp).size(14.dp), tint = tint)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        IdeTextButton(onClick = { actions.copy(code) }) { Text(tr("Copiar")) }
        actions.insert?.let { insert -> IdeTextButton(onClick = { insert(code) }) { Text(tr("Inserir")) } }
        actions.replace?.let { replace -> IdeTextButton(onClick = { replace(code) }) { Text(tr("Substituir")) } }
    }
}

@Composable
private fun CodePanel(code: String, title: String, language: String, closed: Boolean, actions: CodeActions) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val count = remember(code) { code.count { it == '\n' } + 1 }
    // O que se viu a ser escrito não se fecha sozinho quando acaba.
    var open by remember { mutableStateOf(!closed) }
    val folded = !open && count > FOLDED_LINES + 6
    val shown = remember(code, folded) { if (folded) code.lineSequence().take(FOLDED_LINES).joinToString("\n") else if (count > MAX_LINES) code.lineSequence().take(MAX_LINES).joinToString("\n") else code }
    val highlighted = remember(context, shown, language) { highlightedCode(language, shown) }
    val numbers = remember(shown) { (1..shown.count { it == '\n' } + 1).joinToString("\n") }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = colors.surfaceContainerLowest, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f))) {
        Column {
            PanelHeader(title.ifBlank { tr("código") }, code, actions)
            LeftToRight {
                Row(Modifier.fillMaxWidth().padding(bottom = if (count > FOLDED_LINES + 6) 0.dp else 12.dp)) {
                    if (count > 2) Text(numbers, Modifier.padding(start = 14.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp, color = colors.outline, textAlign = TextAlign.End)
                    SelectionContainer(Modifier.weight(1f)) {
                        Text(highlighted, Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, style = androidx.compose.material3.LocalTextStyle.current.copy(lineHeight = 18.sp), color = colors.onSurface, softWrap = false)
                    }
                }
            }
            if (count > FOLDED_LINES + 6) IdeTextButton(onClick = { open = !open }, modifier = Modifier.padding(start = 4.dp)) { Text(if (folded) tr("Mostrar tudo") + " ($count)" else tr("Mostrar menos")) }
        }
    }
}

@Composable
internal fun DiffPanel(code: String, path: String, actions: CodeActions) {
    val colors = MaterialTheme.colorScheme
    val dark = isDarkSurface()
    val lines = remember(code) { code.lines().take(600) }
    val added = lines.count { it.startsWith("+") && !it.startsWith("+++") }
    val removed = lines.count { it.startsWith("-") && !it.startsWith("---") }
    val files = LocalFileLinks.current
    val opens = remember(path) { path.isNotBlank() && files.exists(path) }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = colors.surfaceContainerLowest, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f))) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(path.ifBlank { "diff" }, Modifier.weight(1f).then(if (opens) Modifier.clickable { files.open(path) } else Modifier), style = MaterialTheme.typography.labelMedium, color = if (opens) colors.primary else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                Text("+$added", style = MaterialTheme.typography.labelMedium, color = UiInk.tone("success", dark))
                Text("−$removed", style = MaterialTheme.typography.labelMedium, color = UiInk.tone("error", dark))
                IdeTextButton(onClick = { actions.copy(code) }) { Text(tr("Copiar")) }
            }
            LeftToRight {
                Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).width(IntrinsicSize.Max).padding(bottom = 10.dp)) {
                    lines.forEach { line ->
                        val tone = when { line.startsWith("+") -> UiInk.tone("success", dark); line.startsWith("-") -> UiInk.tone("error", dark); line.startsWith("@@") -> UiInk.tone("info", dark); else -> null }
                        Text(
                            line.ifEmpty { " " }, Modifier.fillMaxWidth().background(tone?.copy(alpha = 0.14f) ?: Color.Transparent).padding(horizontal = 14.dp),
                            fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp, softWrap = false,
                            color = if (line.startsWith("@@") || line.startsWith("+++") || line.startsWith("---")) colors.onSurfaceVariant else colors.onSurface,
                        )
                    }
                }
            }
        }
    }
}

private val ANSI = Regex("\u001B\\[[0-9;?]*[A-Za-z]")

@Composable
internal fun TerminalPanel(output: String, title: String, actions: CodeActions) {
    val clean = remember(output) { ANSI.replace(output, "").lines().take(MAX_LINES).joinToString("\n") }
    // Um terminal é escuro com qualquer tema.
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = Color(0xFF0B0F14), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF263040))) {
        Column {
            PanelHeader(title.ifBlank { tr("Terminal") }, clean, CodeActions(actions.copy), Color(0xFF9AA7B8), IdeIcons.terminal)
            LeftToRight {
                SelectionContainer {
                    Text(clean, Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 12.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp, color = Color(0xFFD6DEE8), softWrap = false)
                }
            }
        }
    }
}

private const val TABLE_ROWS = 12

/** Tabela que desliza para o lado. Tocar num título ordena por essa coluna; o terceiro toque volta à ordem original. */
@Composable
internal fun DataTable(title: String, columns: List<String>, given: List<List<String>>, align: List<MdAlign>, memory: UiMemory) {
    val colors = MaterialTheme.colorScheme
    val column = (memory["sort"] as? Number)?.toInt()
    val down = memory["down"] == true
    val all = memory["all"] == true
    val sorted = remember(given, column, down) { if (column == null || column !in columns.indices) given else sortRows(given, column, down) }
    val rows = if (all) sorted else sorted.take(TABLE_ROWS)
    val available = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } - 30.dp
    // Cada coluna tem a largura do seu conteúdo; com poucas colunas, a tabela ocupa a largura toda sem deslizar.
    val widths = remember(columns, rows, available) {
        val wanted = columns.indices.map { index -> ((listOf(columns[index]) + rows.map { it.getOrElse(index) { "" } }).maxOf { cell -> cell.lines().maxOf { it.length } } * 7.6f + 38).coerceIn(64f, 230f) }
        val total = wanted.sum()
        when {
            total < available.value -> wanted.map { (it * available.value / total).dp }
            columns.size <= 3 -> { val small = wanted.map { it.coerceAtMost(available.value / columns.size) }; val spare = available.value - small.sum(); val tight = wanted.indices.filter { wanted[it] > small[it] }; wanted.indices.map { (small[it] + if (it in tight) spare / tight.size else 0f).dp } }
            else -> wanted.map { it.dp }
        }
    }
    val numeric = remember(columns, rows) { columns.indices.map { index -> rows.isNotEmpty() && rows.all { it.getOrElse(index) { "" }.trimStart('-', '+', '$', '€', '−').firstOrNull()?.isDigit() == true } } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
        Column(Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).border(1.dp, colors.outlineVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)).horizontalScroll(rememberScrollState())) {
            (listOf(columns) + rows).forEachIndexed { rowIndex, cells ->
                if (rowIndex > 0) HorizontalDivider(Modifier.width(widths.fold(0.dp) { total, width -> total + width }), color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(Modifier.background(if (rowIndex == 0) colors.surfaceContainerHigh else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                    columns.indices.forEach { index ->
                        val arrow = if (rowIndex == 0 && column == index) (if (down) " ↓" else " ↑") else ""
                        RichText(
                            cells.getOrElse(index) { "" }.replace(Regex("<br\\s*/?>"), "\n") + arrow,
                            Modifier.width(widths[index]).then(
                                if (rowIndex > 0) Modifier else Modifier.clickable {
                                    if (column != index) { memory["sort"] = index.toDouble(); memory["down"] = false } else if (!down) memory["down"] = true else memory["sort"] = null
                                },
                            ).padding(horizontal = 12.dp, vertical = 9.dp),
                            style = if (rowIndex == 0) MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold) else MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = if (rowIndex == 0) colors.onSurfaceVariant else colors.onSurface,
                            textAlign = when (align.getOrNull(index)) { MdAlign.CENTER -> TextAlign.Center; MdAlign.END -> TextAlign.End; MdAlign.START -> TextAlign.Start; else -> if (numeric[index]) TextAlign.End else null },
                        )
                    }
                }
            }
        }
        if (given.size > TABLE_ROWS) IdeTextButton(onClick = { memory["all"] = !all }) { Text(if (all) tr("Mostrar menos") else tr("Mostrar tudo") + " (${given.size})") }
    }
}

/** Números ordenam-se pelo valor ("2,1 MB" antes de "10 MB"); o resto pelo texto. */
internal fun sortRows(rows: List<List<String>>, column: Int, descending: Boolean): List<List<String>> {
    fun cell(row: List<String>) = row.getOrElse(column) { "" }
    fun number(row: List<String>) = Regex("[-+]?\\d+(?:[.,]\\d+)?").find(cell(row).replace(" ", ""))?.takeIf { it.range.first <= 1 }?.value?.replace(',', '.')?.toDoubleOrNull()
    val order = if (rows.all { number(it) != null }) compareBy<List<String>> { number(it) } else compareBy(String.CASE_INSENSITIVE_ORDER, ::cell)
    return rows.sortedWith(if (descending) order.reversed() else order)
}
