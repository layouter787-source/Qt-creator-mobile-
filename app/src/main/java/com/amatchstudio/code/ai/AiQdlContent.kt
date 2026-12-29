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
import androidx.compose.ui.graphics.compositeOver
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
import android.graphics.BitmapFactory
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import com.amatchstudio.code.aiclient.SafePageFetcher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    findFile: (String) -> File? = { null },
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
    val view = remember(sessionKey) { QdlView(session, host, findFile) { changes++; onState(session.stateSnapshot()) } }

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        document.nodes.forEach { node -> key(node.key) { view.Node(node) } }
        if (complete && document.nodes.isEmpty() && source.isNotBlank()) {
            Text(tr("Não foi possível mostrar este bloco interativo."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private class QdlView(private val session: QdlSession, private val host: QdlHost, private val findFile: (String) -> File?, private val onChanged: () -> Unit) {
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
    private fun toneColor(tone: String): Color = UiInk.tone(tone, isDarkSurface())

    @Composable
    fun Node(node: UiNode) = Inked(node.string("color")) { Draw(node) }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Draw(node: UiNode) {
        val ink = uiInk()
        val inked = "color" in node.props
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
            "card" -> Surface(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.card)).then(if ("onClick" in node.handlers) Modifier.clickable { node.dispatch("onClick") } else Modifier), shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
                color = if (inked) ink.copy(alpha = 0.09f).compositeOver(colors.surfaceContainer) else colors.surfaceContainer, border = BorderStroke(1.dp, if (inked) ink.copy(alpha = 0.5f) else colors.outlineVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (node.string("image").isNotBlank()) Picture(node.string("image"), node.string("title"))
                    if (node.string("title").isNotBlank() || node.string("subtitle").isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (node.string("title").isNotBlank()) Text(node.string("title"), style = type.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                        if (node.string("subtitle").isNotBlank()) Text(node.string("subtitle"), style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (node.children.isNotEmpty()) Children(node, 12)
                }
            }
            "details" -> {
                var open by remember(node.key) { mutableStateOf(node.bool("open")) }
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = Color.Transparent, border = BorderStroke(1.dp, if (inked) ink.copy(alpha = 0.5f) else colors.outlineVariant)) {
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
                node.text, fontWeight = FontWeight.SemiBold, color = if (inked) ink else colors.onSurface,
                style = when (node.string("size", "md")) { "sm" -> type.titleSmall; "lg" -> type.headlineSmall; "xl" -> type.headlineMedium; else -> type.titleMedium },
            )
            "text" -> Text(inlineMarkdown(node.text), style = type.bodyMedium, color = if (inked) ink else colors.onSurface)
            "caption" -> Text(inlineMarkdown(node.text), style = type.bodySmall, color = colors.onSurfaceVariant)
            "bold" -> Text(node.text, fontWeight = FontWeight.Bold, color = colors.onSurface)
            "italic" -> Text(node.text, fontStyle = FontStyle.Italic, color = colors.onSurface)
            "code" -> Text(node.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink)
            "codeblock" -> CodePanel(node)
            "badge" -> (if (inked) ink else toneColor(node.string("tone", "neutral"))).let { tone ->
                Text(node.text, Modifier.background(tone.copy(alpha = 0.15f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp), style = type.labelMedium, color = tone)
            }
            "bullet" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (node.bool("ordered")) "${node.number("index", 1.0).toInt()}." else "•", style = type.bodyMedium, color = ink)
                Text(inlineMarkdown(node.text), Modifier.weight(1f, fill = false), style = type.bodyMedium, color = colors.onSurface)
            }
            "link" -> Text(node.text, Modifier.clickable { host.openUrl(node.string("href")) }, style = type.bodyMedium, color = ink)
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
                        Text(Evaluator.display(value) + unitSuffix(node.string("unit")), style = type.titleSmall, color = colors.onSurface)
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
            "question" -> Question(node)
            "image" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Picture(node.string("src"), node.string("alt"))
                if (node.string("caption").isNotBlank()) Text(inlineMarkdown(node.string("caption")), style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            "table" -> Table(node)
            "chart" -> Chart(node)
            "metric" -> Column(Modifier.fillMaxWidth().fillMaxHeight().background(if (inked) ink.copy(alpha = 0.14f).compositeOver(colors.surfaceContainerHigh) else colors.surfaceContainerHigh, RoundedCornerShape(IdeUiMetrics.Radius.card)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(node.string("label"), style = type.labelMedium, color = colors.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(node.string("value"), style = type.headlineSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    // Subir não é sempre bom: a seta mostra o sentido e não julga.
                    when (node.string("trend")) {
                        "up" -> Icon(IdeIcons.caretUp, "A subir", Modifier.size(16.dp), tint = ink)
                        "down" -> Icon(IdeIcons.caretDown, "A descer", Modifier.size(16.dp), tint = ink)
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
                    LinearProgressIndicator({ (value / max).toFloat() }, Modifier.fillMaxWidth(), color = ink, trackColor = colors.surfaceContainerHighest)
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
                    "done" -> Box(Modifier.size(20.dp).background(toneColor("success"), CircleShape), contentAlignment = Alignment.Center) { Icon(IdeIcons.check, "Concluída", Modifier.size(12.dp), tint = Color.White) }
                    "error" -> Icon(IdeIcons.error, "Falhou", Modifier.size(20.dp), tint = toneColor("error"))
                    "running" -> CircularProgressIndicator(Modifier.size(20.dp).padding(1.dp), color = uiInk(), strokeWidth = 2.dp)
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
                    Text(language, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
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
        val given = node.list("rows").take(200).map { row -> (row as? List<*>)?.map(Evaluator::display).orEmpty() }
        if (columns.isEmpty()) return
        // Tocar num título ordena por essa coluna; o terceiro toque volta à ordem original.
        var sort by remember(node.key) { mutableStateOf<Pair<Int, Boolean>?>(null) }
        var all by remember(node.key) { mutableStateOf(false) }
        val sorted = remember(given, sort) { sort?.let { (index, down) -> sortRows(given, index, down) } ?: given }
        val rows = if (all) sorted else sorted.take(TABLE_ROWS)
        // Cada coluna tem a largura do seu conteúdo, dentro de limites, para as linhas ficarem alinhadas.
        val widths = columns.indices.map { index -> ((listOf(columns[index]) + rows.map { it.getOrElse(index) { "" } }).maxOf { it.length } * 8 + 38).coerceIn(64, 220).dp }
        val numeric = columns.indices.map { index -> rows.isNotEmpty() && rows.all { it.getOrElse(index) { "" }.trimStart('-', '+', '$', '€').firstOrNull()?.isDigit() == true } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (node.string("title").isNotBlank()) Text(node.string("title"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Column(Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).border(1.dp, colors.outlineVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)).horizontalScroll(rememberScrollState())) {
                (listOf(columns) + rows).forEachIndexed { rowIndex, cells ->
                    if (rowIndex > 0) HorizontalDivider(Modifier.width(widths.fold(0.dp) { total, width -> total + width }), color = colors.outlineVariant)
                    Row(Modifier.background(if (rowIndex == 0) colors.surfaceContainerHigh else Color.Transparent)) {
                        columns.indices.forEach { index ->
                            val arrow = if (rowIndex == 0 && sort?.first == index) (if (sort?.second == true) " ↓" else " ↑") else ""
                            Text(
                                inlineMarkdown(cells.getOrElse(index) { "" } + arrow),
                                Modifier.width(widths[index]).then(
                                    if (rowIndex > 0) Modifier else Modifier.clickable {
                                        sort = when (sort) { index to false -> index to true; index to true -> null; else -> index to false }
                                    },
                                ).padding(horizontal = 12.dp, vertical = 9.dp),
                                style = if (rowIndex == 0) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                                color = if (rowIndex == 0) colors.onSurfaceVariant else colors.onSurface,
                                textAlign = if (numeric[index]) androidx.compose.ui.text.style.TextAlign.End else null,
                            )
                        }
                    }
                }
            }
            if (given.size > TABLE_ROWS) IdeTextButton(onClick = { all = !all }) { Text(if (all) tr("Mostrar menos") else tr("Mostrar tudo") + " (${given.size})") }
        }
    }

    /** Uma imagem do projeto aparece logo; uma da internet só quando a pessoa a pede, porque o pedido sai do telemóvel. */
    @Composable
    private fun Picture(source: String, description: String) {
        val colors = MaterialTheme.colorScheme
        val remote = source.startsWith("https://")
        var wanted by remember(source) { mutableStateOf(!remote) }
        var failed by remember(source) { mutableStateOf(false) }
        var bitmap by remember(source) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        val file = remember(source) { if (remote) null else findFile(source) }
        val icon = remember(file) { file?.takeIf { it.extension == "xml" }?.let { com.amatchstudio.code.preview.vectorIn(it.readText(), it.parentFile?.parentFile?.parentFile ?: it) } }
        LaunchedEffect(source, wanted) {
            if (!wanted || icon != null) return@LaunchedEffect
            bitmap = withContext(Dispatchers.IO) {
                runCatching { (if (remote) SafePageFetcher(maxBytes = 8_000_000).image(source) else file?.takeIf { it.length() < 20_000_000 }?.readBytes())?.let(::decodeImage) }.getOrNull()
            }
            failed = bitmap == null
        }
        val frame = Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.card)).background(colors.surfaceContainerHigh)
        val picture = bitmap
        when {
            icon != null -> Box(frame.padding(20.dp), contentAlignment = Alignment.Center) { androidx.compose.foundation.Image(icon, description, Modifier.size(96.dp)) }
            picture != null -> androidx.compose.foundation.Image(picture, description, frame.heightIn(max = 420.dp))
            failed -> Text(tr("Não foi possível mostrar esta imagem."), frame.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            wanted -> Box(frame.padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
            else -> Column(frame.clickable { wanted = true }.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(IdeIcons.image, null, Modifier.size(22.dp), tint = uiInk())
                Text(tr("Mostrar imagem"), style = MaterialTheme.typography.labelLarge, color = uiInk())
                Text(source.removePrefix("https://").substringBefore('/'), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }

    /** A resposta segue como mensagem da pessoa, com a pergunta à frente para o modelo saber a que se refere. */
    @Composable
    private fun Question(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val ink = uiInk()
        val many = node.bool("multi")
        var chosen by remember(node.key) { mutableStateOf(emptySet<String>()) }
        var own by remember(node.key) { mutableStateOf("") }
        var sent by remember(node.key) { mutableStateOf(false) }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = colors.surfaceContainer, border = BorderStroke(1.dp, if (sent) colors.outlineVariant else ink.copy(alpha = 0.6f))) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(inlineMarkdown(node.string("text")), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                node.list("options").take(12).map(Evaluator::display).forEach { option ->
                    val on = option in chosen
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.control))
                            .background(if (on) ink.copy(alpha = 0.14f) else colors.surfaceContainerHigh)
                            .border(1.dp, if (on) ink else Color.Transparent, RoundedCornerShape(IdeUiMetrics.Radius.control))
                            .clickable(enabled = !sent) { chosen = when { !many -> setOf(option); on -> chosen - option; else -> chosen + option } }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(option, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                        if (on) Icon(IdeIcons.check, null, Modifier.size(16.dp), tint = ink)
                    }
                }
                if (node.bool("other") && !sent) IdeTextField(value = own, onValueChange = { own = it }, placeholder = { Text(tr("Outra resposta")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (!sent) IdeButton(
                    enabled = chosen.isNotEmpty() || own.isNotBlank(),
                    onClick = { sent = true; host.issueNewTurn(node.string("text") + "\n" + (chosen + listOfNotNull(own.trim().takeIf { it.isNotEmpty() })).joinToString(", ")) },
                ) { Text(tr("Responder")) }
            }
        }
    }

    @Composable
    private fun Chart(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val data = node.list("data").mapNotNull { item ->
            val record = item as? Map<*, *> ?: return@mapNotNull null
            val value = (record["value"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            Slice(Evaluator.display(record["label"]), value, record["color"] as? String)
        }.let { all -> if (node.string("kind") == "pie") fold(all) else all.take(if (node.string("kind") == "line") 120 else 14) }
        val unit = unitSuffix(node.string("unit"))
        val ink = uiInk()
        val dark = isDarkSurface()
        val series = if ("color" in node.props) null else UiInk.series(data.map { it.first })
        val inks = data.mapIndexed { index, item ->
            item.color?.let { UiInk.named(it, dark) } ?: series?.let { UiInk.named(it[index], dark) } ?: if (item.second < 0) toneColor("error") else ink
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (node.string("title").isNotBlank()) Text(node.string("title"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            if (data.isEmpty()) return@Column
            when (node.string("kind", "bar")) {
                "line" -> LineChart(data, unit, ink)
                "column" -> ColumnChart(data, unit, inks)
                "pie" -> PieChart(data, unit, inks.mapIndexed { index, color -> if (series == null && data[index].color == null) UiInk.named(UiInk.SERIES[index % UiInk.SERIES.size], dark)!! else color })
                else -> {
                    val max = data.maxOf { kotlin.math.abs(it.second) }.coerceAtLeast(1e-9)
                    data.forEachIndexed { index, (label, value) ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Evaluator.display(value) + unit, style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
                            }
                            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                                val radius = CornerRadius(size.height / 2)
                                drawRoundRect(colors.surfaceContainerHighest, cornerRadius = radius)
                                drawRoundRect(inks[index], size = Size((size.width * (kotlin.math.abs(value) / max)).toFloat().coerceAtLeast(size.height), size.height), cornerRadius = radius)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LineChart(data: List<Slice>, unit: String, ink: Color) {
        val colors = MaterialTheme.colorScheme
        val low = minOf(0.0, data.minOf { it.second })
        val high = data.maxOf { it.second }.let { if (it <= low) low + 1 else it }
        val top = data.maxBy { it.second }
        // Tocar ou arrastar mostra o valor desse ponto.
        var touched by remember(data) { mutableStateOf<Int?>(null) }
        fun at(x: Float, width: Int) = Math.round(x / width.coerceAtLeast(1) * (data.size - 1)).coerceIn(0, data.lastIndex)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ChartValue(touched?.let { data[it] } ?: top, unit, if (touched == null) tr("Máximo") + ": " else "")
            Canvas(
                Modifier.fillMaxWidth().height(150.dp)
                    .pointerInput(data) { detectTapGestures { touched = at(it.x, size.width) } }
                    .pointerInput(data) { detectHorizontalDragGestures { change, _ -> change.consume(); touched = at(change.position.x, size.width) } },
            ) {
                fun point(index: Int) = Offset(if (data.size == 1) size.width / 2 else size.width * index / (data.size - 1), (size.height - 8) * (1 - ((data[index].second - low) / (high - low)).toFloat()) + 4)
                for (line in 0..3) (size.height * line / 3).let { y -> drawLine(colors.outlineVariant.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f) }
                val path = Path().apply { data.indices.forEach { i -> point(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
                val area = Path().apply { addPath(path); lineTo(point(data.lastIndex).x, size.height); lineTo(point(0).x, size.height); close() }
                drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.28f), Color.Transparent)))
                drawPath(path, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (data.size <= 24) data.indices.forEach { drawCircle(ink, 3.dp.toPx(), point(it)) }
                touched?.let { index ->
                    val spot = point(index)
                    drawLine(ink, Offset(spot.x, 0f), Offset(spot.x, size.height), 1.dp.toPx())
                    drawCircle(colors.surface, 7.dp.toPx(), spot)
                    drawCircle(ink, 5.dp.toPx(), spot)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(0, data.size / 2, data.lastIndex).distinct().forEach { Text(data[it].first, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) }
            }
        }
    }

    @Composable
    private fun ChartValue(item: Slice, unit: String, prefix: String = "") = Text(
        prefix + Evaluator.display(item.second) + unit + " (${item.first})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    @Composable
    private fun ColumnChart(data: List<Slice>, unit: String, inks: List<Color>) {
        val colors = MaterialTheme.colorScheme
        val max = data.maxOf { kotlin.math.abs(it.second) }.coerceAtLeast(1e-9)
        var touched by remember(data) { mutableStateOf<Int?>(null) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChartValue(data[touched ?: data.indices.maxBy { data[it].second }], unit, if (touched == null) tr("Máximo") + ": " else "")
            Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                data.forEachIndexed { index, (_, value) ->
                    Box(Modifier.weight(1f).fillMaxHeight().clickable(null, null) { touched = index }, contentAlignment = Alignment.BottomCenter) {
                        val color = inks[index]
                        Box(
                            Modifier.fillMaxWidth().widthIn(max = 44.dp).fillMaxHeight((kotlin.math.abs(value) / max).toFloat().coerceAtLeast(0.02f))
                                .background(if (touched == null || touched == index) color else color.copy(alpha = 0.4f), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                data.forEach { (label, _) ->
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }

    @Composable
    private fun PieChart(data: List<Slice>, unit: String, inks: List<Color>) {
        val colors = MaterialTheme.colorScheme
        val total = data.sumOf { it.second }.coerceAtLeast(1e-9)
        var touched by remember(data) { mutableStateOf<Int?>(null) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(contentAlignment = Alignment.Center) {
              touched?.let { Text("${Math.round(data[it].second / total * 100)}%", style = MaterialTheme.typography.titleMedium, color = colors.onSurface) }
              Canvas(Modifier.size(116.dp)) {
                var angle = -90f
                val stroke = size.minDimension * 0.2f
                data.forEachIndexed { index, (_, value) ->
                    val sweep = (value / total * 360).toFloat()
                    val gap = if (data.size > 1) 2f else 0f
                    drawArc(inks[index].copy(alpha = if (touched == null || touched == index) 1f else 0.3f), angle + gap / 2, (sweep - gap).coerceAtLeast(0.5f), false, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                    angle += sweep
                }
              }
            }
            Column(Modifier.weight(1f).widthIn(min = 80.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                data.forEachIndexed { index, (label, value) ->
                    Row(Modifier.clickable { touched = if (touched == index) null else index }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(9.dp).background(inks[index], CircleShape))
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Evaluator.display(value) + unit, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Uma palavra leva espaço depois do número; símbolos e abreviaturas curtas (%, ms, °C) ficam como vieram. */
internal fun unitSuffix(unit: String): String = if (unit.length > 2 && unit.first().isLetter()) " $unit" else unit

private const val TABLE_ROWS = 12

/** Números ordenam-se pelo valor ("2,1 MB" antes de "10 MB"); o resto pelo texto. */
internal fun sortRows(rows: List<List<String>>, column: Int, descending: Boolean): List<List<String>> {
    fun cell(row: List<String>) = row.getOrElse(column) { "" }
    fun number(row: List<String>) = Regex("[-+]?\\d+(?:[.,]\\d+)?").find(cell(row).replace(" ", ""))?.takeIf { it.range.first <= 1 }?.value?.replace(',', '.')?.toDoubleOrNull()
    val order = if (rows.all { number(it) != null }) compareBy<List<String>> { number(it) } else compareBy(String.CASE_INSENSITIVE_ORDER, ::cell)
    return rows.sortedWith(if (descending) order.reversed() else order)
}

private fun decodeImage(bytes: ByteArray): androidx.compose.ui.graphics.ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

/** Um valor de um gráfico, com a cor que o modelo lhe tenha dado. */
internal data class Slice(val first: String, val second: Double, val color: String? = null)

/** Um círculo com mais fatias do que cores não se lê: as mais pequenas juntam-se em "Outros". */
internal fun fold(items: List<Slice>, most: Int = UiInk.SERIES.size): List<Slice> {
    val positive = items.filter { it.second > 0 }
    if (positive.size <= most) return positive
    val kept = positive.sortedByDescending { it.second }.take(most - 1).toSet()
    return positive.filter { it in kept } + Slice(tr("Outros"), positive.filterNot { it in kept }.sumOf { it.second }, "gray")
}
