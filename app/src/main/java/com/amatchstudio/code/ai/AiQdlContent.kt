package com.amatchstudio.code.ai

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.LeftToRight
import com.amatchstudio.code.i18n.RawText as Text
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.ide.IdeButton
import com.amatchstudio.code.ide.IdeChip
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeOutlinedButton
import com.amatchstudio.code.ide.IdeSwitch
import com.amatchstudio.code.ide.IdeTextButton
import com.amatchstudio.code.ide.IdeTextField
import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.ide.highlightedCode
import com.amatchstudio.code.iui.Evaluator
import com.amatchstudio.code.iui.QdlHost
import com.amatchstudio.code.iui.QdlSession
import com.amatchstudio.code.iui.UiNode

/**
 * Uma interface desenhada pelo modelo dentro da conversa. Mexer nela muda só o seu estado local, sem
 * gastar uma resposta; esse estado é guardado com a mensagem.
 */
@Composable
fun AiQdlContent(
    sessionKey: Long,
    source: String,
    complete: Boolean,
    saved: Map<String, Any?>,
    onState: (Map<String, Any?>) -> Unit,
    onIssueNewTurn: (String) -> Unit,
    onCopy: (String) -> Unit,
    onInsert: (String) -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val latestIssue by rememberUpdatedState(onIssueNewTurn)
    val latestCopy by rememberUpdatedState(onCopy)
    val latestInsert by rememberUpdatedState(onInsert)
    val latestOpen by rememberUpdatedState(onOpenFile)
    val latestUri by rememberUpdatedState(LocalUriHandler.current)
    val host = remember(sessionKey) {
        object : QdlHost {
            override fun issueNewTurn(text: String) = latestIssue(text)
            override fun copy(text: String) = latestCopy(text)
            override fun insert(text: String) = latestInsert(text)
            override fun openFile(path: String) = latestOpen(path)
            override fun openUrl(url: String) { runCatching { latestUri.openUri(url) } }
        }
    }
    val session = remember(sessionKey) { QdlSession(host).also { it.restore(saved) } }
    var changes by remember(sessionKey) { mutableIntStateOf(0) }
    val document = remember(sessionKey, source, complete) { session.update(source, complete); session.revision }.let { program ->
        remember(sessionKey, program, changes) { session.resolve() }
    }
    val view = remember(sessionKey) { QdlView(session, host) { changes++; onState(session.stateSnapshot()) } }

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        document.nodes.forEach { node -> key(node.key) { view.Node(node) } }
        if (complete && document.nodes.isEmpty() && source.isNotBlank()) {
            Text(tr("Não foi possível mostrar este bloco interativo."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private class QdlView(private val session: QdlSession, private val host: QdlHost, private val onChanged: () -> Unit) {
    private fun UiNode.string(name: String, default: String = ""): String = props[name]?.let(Evaluator::display) ?: default
    private fun UiNode.number(name: String, default: Double = 0.0): Double = (props[name] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: default
    private fun UiNode.bool(name: String): Boolean = props[name] as? Boolean ?: false
    private fun UiNode.list(name: String): List<*> = props[name] as? List<*> ?: emptyList<Any?>()
    private fun UiNode.dispatch(name: String, value: Any? = null) {
        session.dispatch(handlers[name] ?: return, value)
        onChanged()
    }

    @Composable
    private fun Children(node: UiNode, gap: Int = 8) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        node.children.forEach { child -> key(child.key) { Node(child) } }
    }

    @Composable
    private fun toneColor(tone: String): Color = when (tone) {
        "success" -> Color(0xFF3FB950)
        "warning" -> Color(0xFFE3A008)
        "error" -> MaterialTheme.colorScheme.error
        "neutral" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Node(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        when (node.type) {
            "box" -> {
                val gap = node.number("gap", 8.0).coerceIn(0.0, 32.0).dp
                val modifier = Modifier.fillMaxWidth()
                    .then(if (node.bool("border")) Modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(IdeUiMetrics.Radius.card)) else Modifier)
                    .padding(node.number("padding", if (node.bool("border")) 14.0 else 0.0).coerceIn(0.0, 32.0).dp)
                if (node.string("direction") == "row") FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap), itemVerticalAlignment = Alignment.CenterVertically) {
                    node.children.forEach { key(it.key) { Node(it) } }
                } else Column(
                    modifier, verticalArrangement = Arrangement.spacedBy(gap),
                    horizontalAlignment = when (node.string("align")) { "center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start },
                ) { node.children.forEach { key(it.key) { Node(it) } } }
            }
            "grid" -> {
                val columns = node.number("columns", 2.0).toInt().coerceIn(1, 4)
                val gap = node.number("gap", 8.0).coerceIn(0.0, 24.0).dp
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    node.children.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { child -> Box(Modifier.weight(1f).fillMaxHeight()) { key(child.key) { Node(child) } } }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            "divider" -> HorizontalDivider(color = colors.outlineVariant)
            "spacer" -> Spacer(Modifier.height(node.number("size", 8.0).coerceIn(0.0, 48.0).dp))
            "card" -> Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = colors.surfaceContainer, border = BorderStroke(1.dp, colors.outlineVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (node.string("title").isNotBlank() || node.string("subtitle").isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (node.string("title").isNotBlank()) Text(node.string("title"), style = type.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                        if (node.string("subtitle").isNotBlank()) Text(node.string("subtitle"), style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (node.children.isNotEmpty()) Children(node, 12)
                }
            }
            "details" -> {
                var open by remember(node.key) { mutableStateOf(node.bool("open")) }
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = Color.Transparent, border = BorderStroke(1.dp, colors.outlineVariant)) {
                    Column(Modifier.animateContentSize()) {
                        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(node.string("title"), Modifier.weight(1f), style = type.titleSmall, color = colors.onSurface)
                            Icon(IdeIcons.caretDown, if (open) "Recolher" else "Expandir", Modifier.size(16.dp).rotate(if (open) 180f else 0f), tint = colors.onSurfaceVariant)
                        }
                        if (open) Box(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) { Children(node) }
                    }
                }
            }
            "callout" -> {
                val tone = toneColor(node.string("tone", "info"))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.card)).background(tone.copy(alpha = 0.12f)).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(when (node.string("tone")) { "success" -> IdeIcons.check; "warning" -> IdeIcons.warning; "error" -> IdeIcons.error; else -> IdeIcons.info }, null, Modifier.padding(top = 2.dp).size(16.dp), tint = tone)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (node.string("title").isNotBlank()) Text(node.string("title"), style = type.titleSmall, color = colors.onSurface)
                        Children(node, 5)
                    }
                }
            }
            "title" -> Text(
                node.text, fontWeight = FontWeight.SemiBold, color = colors.onSurface,
                style = when (node.string("size", "md")) { "sm" -> type.titleSmall; "lg" -> type.headlineSmall; "xl" -> type.headlineMedium; else -> type.titleMedium },
            )
            "text" -> Text(inlineMarkdown(node.text), style = type.bodyMedium, color = colors.onSurface)
            "caption" -> Text(inlineMarkdown(node.text), style = type.bodySmall, color = colors.onSurfaceVariant)
            "bold" -> Text(node.text, fontWeight = FontWeight.Bold, color = colors.onSurface)
            "italic" -> Text(node.text, fontStyle = FontStyle.Italic, color = colors.onSurface)
            "code" -> Text(node.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.primary)
            "codeblock" -> CodePanel(node)
            "badge" -> toneColor(node.string("tone", "neutral")).let { tone ->
                Text(node.text, Modifier.background(tone.copy(alpha = 0.15f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp), style = type.labelMedium, color = tone)
            }
            "bullet" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (node.bool("ordered")) "${node.number("index", 1.0).toInt()}." else "•", style = type.bodyMedium, color = colors.primary)
                Text(inlineMarkdown(node.text), Modifier.weight(1f, fill = false), style = type.bodyMedium, color = colors.onSurface)
            }
            "link" -> Text(node.text, Modifier.clickable { host.openUrl(node.string("href")) }, style = type.bodyMedium, color = colors.primary)
            "button" -> {
                val modifier = if (node.bool("block")) Modifier.fillMaxWidth() else Modifier
                val enabled = !node.bool("disabled")
                when (node.string("variant", "primary")) {
                    "text" -> IdeTextButton(onClick = { node.dispatch("onClick") }, enabled = enabled) { Text(node.text) }
                    "secondary" -> IdeOutlinedButton(onClick = { node.dispatch("onClick") }, enabled = enabled, modifier = modifier) { Text(node.text) }
                    else -> IdeButton(onClick = { node.dispatch("onClick") }, enabled = enabled, modifier = modifier) { Text(node.text) }
                }
            }
            "slider" -> {
                val min = node.number("min", 0.0)
                val max = node.number("max", 100.0).coerceAtLeast(min + 0.01)
                val step = node.number("step", if (max - min > 5) 1.0 else 0.0)
                val value = node.number("value", min).coerceIn(min, max)
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        Text(node.string("label"), Modifier.weight(1f), style = type.bodyMedium, color = colors.onSurfaceVariant)
                        Text(Evaluator.display(value) + node.string("unit"), style = type.titleSmall, color = colors.onSurface)
                    }
                    Slider(
                        value = value.toFloat(), valueRange = min.toFloat()..max.toFloat(),
                        onValueChange = { raw -> node.dispatch("onChange", if (step > 0) (min + Math.round((raw - min) / step) * step).coerceIn(min, max).let { Math.round(it * 1e6) / 1e6 } else raw.toDouble()) },
                    )
                }
            }
            "input" -> {
                // O campo guarda o que se escreve: esperar pela volta do estado saltaria letras.
                var text by remember(node.key) { mutableStateOf(node.string("value")) }
                IdeTextField(
                    value = text, onValueChange = { text = it; node.dispatch("onChange", it) },
                    label = if (node.string("label").isBlank()) null else ({ Text(node.string("label")) }),
                    placeholder = { Text(node.string("placeholder")) }, modifier = Modifier.fillMaxWidth(),
                    singleLine = !node.bool("multiline"), maxLines = if (node.bool("multiline")) 6 else 1,
                )
            }
            "checkbox" -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable { node.dispatch("onChange", !node.bool("checked")) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(node.bool("checked"), onCheckedChange = { node.dispatch("onChange", it) })
                Text(node.string("label"), style = type.bodyMedium, color = colors.onSurface)
            }
            "switch" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(node.string("label"), Modifier.weight(1f), style = type.bodyMedium, color = colors.onSurface)
                IdeSwitch(checked = node.bool("checked"), onCheckedChange = { node.dispatch("onChange", it) })
            }
            "tabs" -> {
                val selected = Evaluator.display(node.props["value"])
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(colors.surfaceContainerHigh, RoundedCornerShape(IdeUiMetrics.Radius.control)).padding(4.dp)) {
                    node.list("options").take(10).forEach { option ->
                        val on = Evaluator.display(option) == selected
                        Text(
                            Evaluator.display(option),
                            Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).background(if (on) colors.primary else Color.Transparent).clickable { node.dispatch("onChange", option) }.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = type.labelLarge, color = if (on) colors.onPrimary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
            "choice" -> {
                val multiple = node.bool("multi")
                val chosen = if (multiple) (node.props["value"] as? List<*>).orEmpty().map(Evaluator::display) else listOf(Evaluator.display(node.props["value"]))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (node.string("label").isNotBlank()) Text(node.string("label"), style = type.bodyMedium, color = colors.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        node.list("options").take(30).forEach { option ->
                            val name = Evaluator.display(option)
                            IdeChip(selected = name in chosen, onClick = {
                                node.dispatch("onChange", when { !multiple -> option; name in chosen -> chosen - name; else -> chosen + name })
                            }, label = { Text(name) })
                        }
                    }
                }
            }
            "select" -> {
                var open by remember(node.key) { mutableStateOf(false) }
                val selected = Evaluator.display(node.props["value"])
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (node.string("label").isNotBlank()) Text(node.string("label"), style = type.bodyMedium, color = colors.onSurfaceVariant)
                    Box {
                        Row(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable { open = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(selected.ifBlank { tr("Selecionar") }, Modifier.weight(1f), style = type.bodyMedium, color = colors.onSurface)
                            Icon(IdeIcons.caretDown, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                        }
                        DropdownMenu(open, { open = false }) {
                            node.list("options").take(60).forEach { option -> DropdownMenuItem(text = { Text(Evaluator.display(option)) }, onClick = { open = false; node.dispatch("onChange", option) }) }
                        }
                    }
                }
            }
            "table" -> Table(node)
            "chart" -> Chart(node)
            "metric" -> Column(Modifier.fillMaxWidth().fillMaxHeight().background(colors.surfaceContainerHigh, RoundedCornerShape(IdeUiMetrics.Radius.card)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(node.string("label"), style = type.labelMedium, color = colors.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(node.string("value"), style = type.headlineSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    // Subir não é sempre bom: a seta mostra o sentido e não julga.
                    when (node.string("trend")) {
                        "up" -> Icon(IdeIcons.caretUp, "A subir", Modifier.size(16.dp), tint = colors.primary)
                        "down" -> Icon(IdeIcons.caretDown, "A descer", Modifier.size(16.dp), tint = colors.primary)
                    }
                }
                if (node.string("detail").isNotBlank()) Text(node.string("detail"), style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            "progress" -> {
                val max = node.number("max", 100.0).coerceAtLeast(0.0001)
                val value = node.number("value").coerceIn(0.0, max)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row {
                        Text(node.string("label"), Modifier.weight(1f), style = type.bodyMedium, color = colors.onSurface)
                        Text("${Math.round(value / max * 100)}%", style = type.labelLarge, color = colors.onSurfaceVariant)
                    }
                    LinearProgressIndicator({ (value / max).toFloat() }, Modifier.fillMaxWidth())
                    if (node.string("detail").isNotBlank()) Text(node.string("detail"), style = type.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            "timeline" -> Column(Modifier.fillMaxWidth()) {
                node.children.forEachIndexed { index, child -> key(child.key) { if (child.type == "step") Step(child, last = index == node.children.lastIndex) else Node(child) } }
            }
            "step" -> Step(node, last = true)
            else -> if (node.children.isNotEmpty()) Children(node)
        }
        // Um texto pode trazer elementos lá dentro, como uma etiqueta; aparecem a seguir a ele.
        if (node.text.isNotEmpty() && node.children.isNotEmpty()) node.children.forEach { child -> key(child.key) { Node(child) } }
    }

    @Composable
    private fun Step(node: UiNode, last: Boolean) {
        val colors = MaterialTheme.colorScheme
        val state = node.string("state", "pending")
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxHeight().width(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (state) {
                    "done" -> Box(Modifier.size(20.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) { Icon(IdeIcons.check, "Concluída", Modifier.size(12.dp), tint = colors.onPrimary) }
                    "error" -> Icon(IdeIcons.error, "Falhou", Modifier.size(20.dp), tint = colors.error)
                    "running" -> CircularProgressIndicator(Modifier.size(20.dp).padding(1.dp), strokeWidth = 2.dp)
                    else -> Box(Modifier.size(20.dp).border(1.5.dp, colors.outline, CircleShape))
                }
                if (!last) Box(Modifier.weight(1f).width(2.dp).background(colors.outlineVariant))
            }
            Column(Modifier.weight(1f).padding(bottom = if (last) 0.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(node.string("title"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.onSurface)
                if (node.text.isNotBlank()) Text(inlineMarkdown(node.text), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun CodePanel(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val context = LocalContext.current
        val language = node.string("language")
        val highlighted = remember(context, node.text, language) { highlightedCode(language, node.text) }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.control), color = colors.surfaceContainerLowest) {
            Column {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(language, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    IdeTextButton(onClick = { host.copy(node.text) }) { Text(tr("Copiar")) }
                    IdeTextButton(onClick = { host.insert(node.text) }) { Text(tr("Inserir")) }
                }
                LeftToRight { Text(highlighted, Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, softWrap = false) }
            }
        }
    }

    @Composable
    private fun Table(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val columns = node.list("columns").map(Evaluator::display).take(10)
        val rows = node.list("rows").take(60).map { row -> (row as? List<*>)?.map(Evaluator::display).orEmpty() }
        if (columns.isEmpty()) return
        // Cada coluna tem a largura do seu conteúdo, dentro de limites, para as linhas ficarem alinhadas.
        val widths = columns.indices.map { index -> ((listOf(columns[index]) + rows.map { it.getOrElse(index) { "" } }).maxOf { it.length } * 8 + 24).coerceIn(64, 220).dp }
        val numeric = columns.indices.map { index -> rows.isNotEmpty() && rows.all { it.getOrElse(index) { "" }.trimStart('-', '+', '$', '€').firstOrNull()?.isDigit() == true } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (node.string("title").isNotBlank()) Text(node.string("title"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Column(Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).border(1.dp, colors.outlineVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)).horizontalScroll(rememberScrollState())) {
                (listOf(columns) + rows).forEachIndexed { rowIndex, cells ->
                    if (rowIndex > 0) HorizontalDivider(Modifier.width(widths.fold(0.dp) { total, width -> total + width }), color = colors.outlineVariant)
                    Row(Modifier.background(if (rowIndex == 0) colors.surfaceContainerHigh else Color.Transparent)) {
                        columns.indices.forEach { index ->
                            Text(
                                inlineMarkdown(cells.getOrElse(index) { "" }), Modifier.width(widths[index]).padding(horizontal = 12.dp, vertical = 9.dp),
                                style = if (rowIndex == 0) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                                color = if (rowIndex == 0) colors.onSurfaceVariant else colors.onSurface,
                                textAlign = if (numeric[index]) androidx.compose.ui.text.style.TextAlign.End else null,
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Chart(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val data = node.list("data").mapNotNull { item ->
            val record = item as? Map<*, *> ?: return@mapNotNull null
            val value = (record["value"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            Evaluator.display(record["label"]) to value
        }.take(if (node.string("kind") == "line") 120 else 14)
        val unit = node.string("unit")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (node.string("title").isNotBlank()) Text(node.string("title"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            if (data.isEmpty()) return@Column
            when (node.string("kind", "bar")) {
                "line" -> LineChart(data, unit)
                "pie" -> PieChart(data.filter { it.second > 0 }, unit)
                else -> {
                    val max = data.maxOf { kotlin.math.abs(it.second) }.coerceAtLeast(1e-9)
                    data.forEach { (label, value) ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Evaluator.display(value) + unit, style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
                            }
                            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                                val radius = CornerRadius(size.height / 2)
                                drawRoundRect(colors.surfaceContainerHighest, cornerRadius = radius)
                                drawRoundRect(if (value < 0) colors.error else colors.primary, size = Size((size.width * (kotlin.math.abs(value) / max)).toFloat().coerceAtLeast(size.height), size.height), cornerRadius = radius)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LineChart(data: List<Pair<String, Double>>, unit: String) {
        val colors = MaterialTheme.colorScheme
        val low = minOf(0.0, data.minOf { it.second })
        val high = data.maxOf { it.second }.let { if (it <= low) low + 1 else it }
        val top = data.maxBy { it.second }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("Máximo") + ": " + Evaluator.display(top.second) + unit + " (${top.first})", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                fun point(index: Int) = Offset(if (data.size == 1) size.width / 2 else size.width * index / (data.size - 1), (size.height - 8) * (1 - ((data[index].second - low) / (high - low)).toFloat()) + 4)
                for (line in 0..3) (size.height * line / 3).let { y -> drawLine(colors.outlineVariant.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f) }
                val path = Path().apply { data.indices.forEach { i -> point(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
                val area = Path().apply { addPath(path); lineTo(point(data.lastIndex).x, size.height); lineTo(point(0).x, size.height); close() }
                drawPath(area, Brush.verticalGradient(listOf(colors.primary.copy(alpha = 0.28f), Color.Transparent)))
                drawPath(path, colors.primary, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (data.size <= 24) data.indices.forEach { drawCircle(colors.primary, 3.dp.toPx(), point(it)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(0, data.size / 2, data.lastIndex).distinct().forEach { Text(data[it].first, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) }
            }
        }
    }

    @Composable
    private fun PieChart(data: List<Pair<String, Double>>, unit: String) {
        val colors = MaterialTheme.colorScheme
        val palette = listOf(colors.primary, Color(0xFF4C9AFF), Color(0xFF3FB950), Color(0xFFE3A008), Color(0xFFB07CFF), Color(0xFFFF7AA8), Color(0xFF2EC4B6), Color(0xFF9AA5B1))
        val total = data.sumOf { it.second }.coerceAtLeast(1e-9)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Canvas(Modifier.size(116.dp)) {
                var angle = -90f
                val stroke = size.minDimension * 0.2f
                data.forEachIndexed { index, (_, value) ->
                    val sweep = (value / total * 360).toFloat()
                    val gap = if (data.size > 1) 2f else 0f
                    drawArc(palette[index % palette.size], angle + gap / 2, (sweep - gap).coerceAtLeast(0.5f), false, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                    angle += sweep
                }
            }
            Column(Modifier.weight(1f).widthIn(min = 80.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                data.forEachIndexed { index, (label, value) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(9.dp).background(palette[index % palette.size], CircleShape))
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Evaluator.display(value) + unit, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
