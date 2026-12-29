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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.animateFloat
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
import com.amatchstudio.code.iui.Diagram
import com.amatchstudio.code.iui.Evaluator
import com.amatchstudio.code.iui.MdAlign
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
    val live = remember(sessionKey) { !complete }

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        document.nodes.forEach { node -> key(node.key) { Box(Modifier.arriving(live)) { view.Node(node) } } }
        if (!complete && document.nodes.isEmpty()) DrawingHint()
        if (complete && document.nodes.isEmpty() && source.isNotBlank()) {
            Text(tr("Não foi possível mostrar este bloco interativo."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Enquanto o primeiro elemento não chega inteiro, o lugar dele fica marcado. */
@Composable
private fun DrawingHint() {
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "hint").animateFloat(
        0.35f, 0.9f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse), label = "hint",
    )
    Box(Modifier.fillMaxWidth().height(64.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = pulse), RoundedCornerShape(IdeUiMetrics.Radius.card)))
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

    /** O que pertence ao componente guarda-se com a mensagem: sair do ecrã ou fechar a app não o apaga. */
    private fun UiNode.memory(): UiMemory = object : UiMemory {
        override fun get(name: String) = session.local("$key.$name")
        override fun set(name: String, value: Any?) { session.setLocal("$key.$name", value); onChanged() }
    }
    private val code = CodeActions(host::copy, host::insert)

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
                val memory = node.memory()
                val open = memory["open"] as? Boolean ?: node.bool("open")
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = Color.Transparent, border = BorderStroke(1.dp, if (inked) ink.copy(alpha = 0.5f) else colors.outlineVariant)) {
                    Column(Modifier.animateContentSize()) {
                        Row(Modifier.fillMaxWidth().clickable { memory["open"] = !open }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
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
            "text" -> RichText(node.text, style = type.bodyMedium, color = if (inked) ink else colors.onSurface)
            "caption" -> RichText(node.text, style = type.bodySmall, color = colors.onSurfaceVariant)
            "bold" -> Text(node.text, fontWeight = FontWeight.Bold, color = colors.onSurface)
            "italic" -> Text(node.text, fontStyle = FontStyle.Italic, color = colors.onSurface)
            "code" -> Text(node.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink)
            "codeblock" -> CodeBlock(node.text, node.string("language"), true, code, node.string("title"))
            "terminal" -> TerminalPanel(node.text, node.string("title"), code)
            "diff" -> DiffPanel(node.text, node.string("path"), code)
            "math" -> MathFormula(node.text.removeSurrounding("$$"))
            "quote" -> Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(colors.outlineVariant, RoundedCornerShape(2.dp)))
                RichText(node.text, style = type.bodyMedium, color = colors.onSurfaceVariant)
            }
            "diagram" -> {
                val diagram = remember(node.text, node.props) { Diagram.mermaid(node.text) ?: Diagram.of(node.list("nodes"), node.list("edges"), node.string("direction") == "right") }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (node.string("title").isNotBlank()) Text(node.string("title"), style = type.titleSmall, color = colors.onSurface)
                    if (diagram != null) DiagramView(diagram) else CodeBlock(node.text, "mermaid", false, code)
                }
            }
            "file" -> {
                val path = node.string("path") + if ("line" in node.props) ":${node.number("line").toInt()}" else ""
                val exists = remember(path) { findFile(path) != null }
                Row(
                    Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).background(colors.surfaceContainerHigh).clickable(enabled = exists) { host.openFile(path) }.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(IdeIcons.file, null, Modifier.size(15.dp), tint = if (exists) ink else colors.outline)
                    Column {
                        if (node.string("label").isNotBlank()) Text(node.string("label"), style = type.bodyMedium, color = colors.onSurface)
                        LeftToRight { Text(path, style = type.labelMedium, fontFamily = FontFamily.Monospace, color = if (exists && node.string("label").isBlank()) colors.onSurface else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis) }
                    }
                }
            }
            "badge" -> (if (inked) ink else toneColor(node.string("tone", "neutral"))).let { tone ->
                Text(node.text, Modifier.background(tone.copy(alpha = 0.15f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp), style = type.labelMedium, color = tone)
            }
            "bullet" -> Row(Modifier.padding(start = (node.number("level").coerceIn(0.0, 4.0) * 18).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if ("checked" in node.props) TaskBox(node.bool("checked")) else Text(if (node.bool("ordered")) "${node.number("index", 1.0).toInt()}." else "•", style = type.bodyMedium, color = ink)
                RichText(node.text, Modifier.weight(1f, fill = false), style = type.bodyMedium, color = colors.onSurface)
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
                    keyboardOptions = if (node.string("type") == "number") androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal) else androidx.compose.foundation.text.KeyboardOptions.Default,
                )
                if (node.string("error").isNotBlank()) Text(node.string("error"), Modifier.padding(start = 4.dp), style = type.bodySmall, color = toneColor("error"))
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
            "date" -> DateField(node)
            "gallery" -> {
                val images = node.list("images").take(12).map { item -> (item as? Map<*, *>)?.let { Evaluator.display(it["src"]) to Evaluator.display(it["caption"] ?: it["alt"]) } ?: (Evaluator.display(item) to "") }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    images.forEach { (source, caption) ->
                        Column(if (images.size == 1) Modifier.width(300.dp) else Modifier.width(210.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Picture(source, caption)
                            if (caption.isNotBlank()) RichText(caption, style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            "carousel" -> Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                node.children.forEach { child -> key(child.key) { Box(Modifier.width(264.dp)) { Node(child) } } }
            }
            "question" -> Question(node)
            "image" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Picture(node.string("src"), node.string("alt"))
                if (node.string("caption").isNotBlank()) RichText(node.string("caption"), style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            "table" -> DataTable(node.string("title"), node.list("columns").map(Evaluator::display).take(12).ifEmpty { return }, node.list("rows").take(300).map { row -> (row as? List<*>)?.map(Evaluator::display).orEmpty() }, emptyList<MdAlign>(), node.memory())
            "chart" -> if (node.list("series").size > 1 || node.list("data").any { (it as? Map<*, *>)?.get("values") is List<*> }) SeriesChart(node) else Chart(node)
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
                if (node.text.isNotBlank()) RichText(node.text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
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
        val memory = node.memory()
        val chosen = (memory["chosen"] as? List<*>).orEmpty().map(Evaluator::display).toSet()
        val sent = memory["sent"] == true
        var own by remember(node.key) { mutableStateOf((memory["own"] as? String).orEmpty()) }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = colors.surfaceContainer, border = BorderStroke(1.dp, if (sent) colors.outlineVariant else ink.copy(alpha = 0.6f))) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RichText(node.string("text"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                node.list("options").take(12).map(Evaluator::display).forEach { option ->
                    val on = option in chosen
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.control))
                            .background(if (on) ink.copy(alpha = 0.14f) else colors.surfaceContainerHigh)
                            .border(1.dp, if (on) ink else Color.Transparent, RoundedCornerShape(IdeUiMetrics.Radius.control))
                            .clickable(enabled = !sent) { memory["chosen"] = (when { !many -> setOf(option); on -> chosen - option; else -> chosen + option }).toList() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(option, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                        if (on) Icon(IdeIcons.check, null, Modifier.size(16.dp), tint = ink)
                    }
                }
                if (node.bool("other") && !sent) IdeTextField(value = own, onValueChange = { own = it; memory["own"] = it }, placeholder = { Text(tr("Outra resposta")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (!sent) IdeButton(
                    enabled = chosen.isNotEmpty() || own.isNotBlank(),
                    onClick = { memory["sent"] = true; host.issueNewTurn(node.string("text") + "\n" + (chosen + listOfNotNull(own.trim().takeIf { it.isNotEmpty() })).joinToString(", ")) },
                ) { Text(tr("Responder")) }
                else if (own.isNotBlank()) Text(own, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    private fun DateField(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        var open by remember(node.key) { mutableStateOf(false) }
        val date = runCatching { java.time.LocalDate.parse(node.string("value").take(10)) }.getOrNull()
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (node.string("label").isNotBlank()) Text(node.string("label"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).border(1.dp, colors.outlineVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable { open = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(date?.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG)) ?: tr("Selecionar"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                Icon(IdeIcons.caretDown, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
            }
        }
        if (!open) return
        val picker = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = date?.atStartOfDay(java.time.ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                IdeTextButton(onClick = {
                    open = false
                    picker.selectedDateMillis?.let { node.dispatch("onChange", java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()) }
                }) { Text(tr("Escolher")) }
            },
            dismissButton = { IdeTextButton(onClick = { open = false }) { Text(tr("Cancelar")) } },
        ) { androidx.compose.material3.DatePicker(picker) }
    }

    /** Várias medidas para os mesmos itens: a cor diz qual é a medida, e a legenda está sempre à vista. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun SeriesChart(node: UiNode) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        val dark = isDarkSurface()
        val table = remember(node.props) { SeriesData.of(node.list("data"), node.list("series").map(Evaluator::display), if (node.string("kind") in setOf("line", "area")) 120 else 10) }
        val unit = unitSuffix(node.string("unit"))
        val inks = table.names.indices.map { UiInk.named(UiInk.SERIES[it], dark)!! }
        val stacked = node.bool("stacked")
        val lines = node.string("kind") in setOf("line", "area")
        var touched by remember(table) { mutableStateOf<Int?>(null) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (node.string("title").isNotBlank()) Text(node.string("title"), style = type.titleSmall, color = colors.onSurface)
            if (table.rows.isEmpty()) return@Column
            // Tocar num item troca a legenda pelos valores dele.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                touched?.let { Text(table.rows[it].first, style = type.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface) }
                table.names.forEachIndexed { index, name ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(9.dp).background(inks[index], RoundedCornerShape(3.dp)))
                        Text(name + touched?.let { ": " + (table.rows[it].second[index]?.let(Evaluator::display) ?: "—") + unit }.orEmpty(), style = type.labelMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
            val top = table.top(stacked && !lines)
            val low = table.low()
            if (node.string("kind") == "bar") table.rows.forEachIndexed { row, (label, values) ->
                Column(Modifier.clickable(null, null) { touched = if (touched == row) null else row }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, style = type.bodySmall, color = colors.onSurfaceVariant)
                    if (stacked) Row(Modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        values.forEachIndexed { index, value -> if ((value ?: 0.0) > 0) Box(Modifier.weight((value!! / top).toFloat().coerceAtLeast(0.002f)).fillMaxHeight().background(inks[index], RoundedCornerShape(3.dp))) }
                        (1 - values.sumOf { maxOf(it ?: 0.0, 0.0) } / top).toFloat().let { if (it > 0.002f) Spacer(Modifier.weight(it)) }
                    } else values.forEachIndexed { index, value ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { Box(Modifier.fillMaxWidth((kotlin.math.abs(value ?: 0.0) / top).toFloat().coerceIn(0.01f, 1f)).height(9.dp).background(inks[index], RoundedCornerShape(3.dp))) }
                            Text(value?.let { Evaluator.display(it) + unit } ?: "—", Modifier.widthIn(min = 36.dp), style = type.labelSmall, color = colors.onSurface)
                        }
                    }
                }
            } else {
                Text(Evaluator.display(Math.round(top * 10) / 10.0) + unit, style = type.labelSmall, color = colors.onSurfaceVariant)
                Canvas(
                    Modifier.fillMaxWidth().height(180.dp).pointerInput(table) {
                        detectTapGestures { at ->
                            val index = if (lines && table.rows.size > 1) Math.round(at.x / size.width * (table.rows.size - 1)) else (at.x / size.width * table.rows.size).toInt()
                            touched = index.coerceIn(table.rows.indices).takeIf { it != touched }
                        }
                    }.semantics { contentDescription = table.describe(unit) },
                ) {
                    fun y(value: Double) = ((top - value) / (top - low)).toFloat() * (size.height - 8) + 4
                    val inset = if (lines) 5.dp.toPx() else 0f
                    fun x(index: Int) = if (table.rows.size == 1) size.width / 2 else inset + (size.width - inset * 2) * index / (table.rows.size - 1)
                    for (line in 0..4) (size.height * line / 4).let { drawLine(colors.outlineVariant.copy(alpha = 0.45f), Offset(0f, it), Offset(size.width, it), 1f) }
                    if (lines) table.names.indices.forEach { series ->
                        val points = table.rows.mapIndexedNotNull { index, row -> row.second[series]?.let { Offset(x(index), y(it)) } }
                        if (points.isEmpty()) return@forEach
                        val path = wave(points)
                        if (node.string("kind") == "area") drawPath(Path().apply { addPath(path); lineTo(points.last().x, y(maxOf(low, 0.0))); lineTo(points.first().x, y(maxOf(low, 0.0))); close() }, Brush.verticalGradient(listOf(inks[series].copy(alpha = 0.30f), inks[series].copy(alpha = 0.02f))))
                        drawPath(path, inks[series], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        if (points.size <= 8) points.forEach { drawCircle(colors.surface, 4.5.dp.toPx(), it); drawCircle(inks[series], 3.dp.toPx(), it) }
                    } else {
                        val slot = size.width / table.rows.size
                        val gap = 2.dp.toPx()
                        table.rows.forEachIndexed { row, (_, values) ->
                            val alpha = if (touched == null || touched == row) 1f else 0.35f
                            val room = slot * 0.76f
                            if (stacked) {
                                var base = 0.0
                                values.forEachIndexed { index, value ->
                                    if (value == null || value <= 0) return@forEachIndexed
                                    val from = y(base); base += value
                                    drawRoundRect(inks[index].copy(alpha = alpha), Offset(slot * row + (slot - room.coerceAtMost(44.dp.toPx())) / 2, y(base) + gap / 2), Size(room.coerceAtMost(44.dp.toPx()), (from - y(base) - gap).coerceAtLeast(1f)), CornerRadius(3.dp.toPx()))
                                }
                            } else {
                                val width = (room / values.size).coerceAtMost(28.dp.toPx())
                                val start = slot * row + (slot - width * values.size) / 2
                                values.forEachIndexed { index, value ->
                                    if (value == null) return@forEachIndexed
                                    val zero = y(maxOf(low, 0.0)); val tip = y(value)
                                    drawRoundRect(inks[index].copy(alpha = alpha), Offset(start + width * index + gap / 2, minOf(zero, tip)), Size((width - gap).coerceAtLeast(1f), kotlin.math.abs(zero - tip).coerceAtLeast(2f)), CornerRadius(3.dp.toPx()))
                                }
                            }
                        }
                    }
                    touched?.takeIf { lines }?.let { index -> x(index).let { drawLine(colors.outline, Offset(it, 0f), Offset(it, size.height), 1.dp.toPx()) } }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (lines) Arrangement.SpaceBetween else Arrangement.Start) {
                    if (lines) listOf(0, table.rows.size / 2, table.rows.lastIndex).distinct().forEach { Text(table.rows[it].first, style = type.labelSmall, color = colors.onSurfaceVariant) }
                    else table.rows.forEach { (label, _) -> Text(label, Modifier.weight(1f), style = type.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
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
            Slice(Evaluator.display(record["label"]), value, record["color"] as? String)
        }.let { all -> if (node.string("kind") == "pie") fold(all) else all.take(if (node.string("kind") in setOf("line", "area")) 120 else 14) }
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
                "line", "area" -> LineChart(data, unit, ink)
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
                val path = wave(data.indices.map(::point))
                val area = Path().apply { addPath(path); lineTo(point(data.lastIndex).x, size.height); lineTo(point(0).x, size.height); close() }
                drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.28f), Color.Transparent)))
                drawPath(path, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (data.size <= 8) data.indices.forEach { drawCircle(colors.surface, 4.5.dp.toPx(), point(it)); drawCircle(ink, 3.dp.toPx(), point(it)) }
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

/** Uma linha ondulada que passa por todos os valores e nunca sobe acima nem desce abaixo deles: a curva não inventa picos. */
internal fun wave(points: List<Offset>): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points[0].x, points[0].y)
    waveSlopes(points).let { slope ->
        for (i in 0 until points.lastIndex) {
            val a = points[i]; val b = points[i + 1]; val third = (b.x - a.x) / 3
            cubicTo(a.x + third, a.y + slope[i] * third, b.x - third, b.y - slope[i + 1] * third, b.x, b.y)
        }
    }
}

/** Inclinação em cada ponto (interpolação monótona de Fritsch–Butland). */
internal fun waveSlopes(points: List<Offset>): FloatArray {
    val steps = points.zipWithNext { a, b -> (b.y - a.y) / (b.x - a.x).coerceAtLeast(1e-3f) }
    return FloatArray(points.size) { i ->
        when {
            steps.isEmpty() -> 0f
            i == 0 -> steps[0]
            i == points.lastIndex -> steps.last()
            steps[i - 1] * steps[i] <= 0 -> 0f
            else -> 2 * steps[i - 1] * steps[i] / (steps[i - 1] + steps[i])
        }
    }
}

/** Os dados de um gráfico com várias medidas: aceita `values: [1, 2]` ou uma chave por medida. */
internal class SeriesData(val names: List<String>, val rows: List<Pair<String, List<Double?>>>) {
    fun top(stacked: Boolean): Double = (rows.maxOfOrNull { row -> if (stacked) row.second.sumOf { maxOf(it ?: 0.0, 0.0) } else row.second.maxOfOrNull { it ?: 0.0 } ?: 0.0 } ?: 0.0).let { if (it <= low()) low() + 1 else it }
    fun low(): Double = minOf(0.0, rows.minOfOrNull { row -> row.second.minOfOrNull { it ?: 0.0 } ?: 0.0 } ?: 0.0)
    fun describe(unit: String) = rows.joinToString("; ") { (label, values) -> label + ": " + names.indices.joinToString(", ") { names[it] + " " + (values[it]?.let(Evaluator::display) ?: "—") + unit } }

    companion object {
        fun of(data: List<*>, series: List<String>, most: Int): SeriesData {
            val items = data.mapNotNull { it as? Map<*, *> }
            val names = series.ifEmpty { List(items.maxOfOrNull { (it["values"] as? List<*>)?.size ?: 0 } ?: 0) { "${it + 1}" } }.take(UiInk.SERIES.size)
            fun number(value: Any?) = (value as? Number)?.toDouble()?.takeIf { it.isFinite() }
            return SeriesData(names, items.map { item -> Evaluator.display(item["label"]) to names.mapIndexed { index, name -> number((item["values"] as? List<*>)?.getOrNull(index)) ?: number(item[name]) } }.filter { row -> row.second.any { it != null } }.take(most))
        }
    }
}
