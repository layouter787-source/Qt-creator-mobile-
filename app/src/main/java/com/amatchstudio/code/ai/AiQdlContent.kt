package com.amatchstudio.code.ai

import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.ide.IdeTextField
import com.amatchstudio.code.ide.IdeSwitch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.amatchstudio.code.ide.IdeButton
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.ide.IdeOutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.amatchstudio.code.ide.IdeTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import com.amatchstudio.code.ide.highlightedCode
import com.amatchstudio.code.iui.Evaluator
import com.amatchstudio.code.iui.QdlHost
import com.amatchstudio.code.iui.QdlSession
import com.amatchstudio.code.iui.UiNode

@Composable
fun AiQdlContent(
    sessionKey: Long,
    source: String,
    complete: Boolean,
    onIssueNewTurn: (String) -> Unit,
    onCopy: (String) -> Unit,
    onInsert: (String) -> Unit,
) {
    val latestIssue by rememberUpdatedState(onIssueNewTurn)
    val latestCopy by rememberUpdatedState(onCopy)
    val latestInsert by rememberUpdatedState(onInsert)
    val uriHandler = LocalUriHandler.current
    val latestUriHandler by rememberUpdatedState(uriHandler)
    val host = remember(sessionKey) {
        object : QdlHost {
            override fun issueNewTurn(text: String) = latestIssue(text)
            override fun copy(text: String) = latestCopy(text)
            override fun insert(text: String) = latestInsert(text)
            override fun openUrl(url: String) {
                runCatching { latestUriHandler.openUri(url) }
                Unit
            }
        }
    }
    val session = remember(sessionKey) { QdlSession(host) }
    var revision by remember(sessionKey) { mutableIntStateOf(0) }
    LaunchedEffect(source, complete) {
        session.update(source, complete)
        revision = session.revision
    }
    val document = remember(source, complete, revision) { session.resolve() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        document.nodes.forEach { node ->
            key(node.key) { QdlNodeView(node, session, host) { revision = session.revision } }
        }
        if (complete && document.nodes.isEmpty() && source.isNotBlank()) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(IdeUiMetrics.Radius.medium)) {
                Text(
                    "Não foi possível mostrar este bloco interativo. A resposta textual continua disponível.",
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun QdlChildren(
    node: UiNode,
    session: QdlSession,
    host: QdlHost,
    onChanged: () -> Unit,
    vertical: Boolean = true,
) {
    if (vertical) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            node.children.forEach { child -> key(child.key) { QdlNodeView(child, session, host, onChanged) } }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            node.children.forEach { child -> key(child.key) { QdlNodeView(child, session, host, onChanged) } }
        }
    }
}

@Composable
private fun QdlNodeView(node: UiNode, session: QdlSession, host: QdlHost, onChanged: () -> Unit) {
    val props = node.props
    val context = LocalContext.current
    fun string(name: String, default: String = ""): String = props[name] as? String ?: default
    fun number(name: String, default: Double = 0.0): Double = (props[name] as? Number)?.toDouble() ?: default
    fun bool(name: String, default: Boolean = false): Boolean = props[name] as? Boolean ?: default
    fun list(name: String): List<*> = props[name] as? List<*> ?: emptyList<Any?>()
    fun dispatch(name: String, value: Any? = null) {
        val handler = node.handlers[name] ?: return
        session.dispatch(handler, value)
        onChanged()
    }

    when (node.type) {
        "box" -> {
            val vertical = string("direction", "column") != "row"
            val gap = number("gap", 8.0).toFloat().coerceIn(0f, 32f).dp
            val inset = number("padding", 0.0).toFloat().coerceIn(0f, 32f).dp
            val modifier = Modifier.fillMaxWidth().padding(inset)
                .then(if (bool("border")) Modifier.border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(IdeUiMetrics.Radius.medium)) else Modifier)
            if (vertical) Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
                node.children.forEach { key(it.key) { QdlNodeView(it, session, host, onChanged) } }
            } else Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                node.children.forEach { key(it.key) { QdlNodeView(it, session, host, onChanged) } }
            }
        }
        "grid" -> {
            val columns = number("columns", 2.0).toInt().coerceIn(1, 4)
            node.children.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(number("gap", 8.0).toFloat().coerceIn(0f, 24f).dp)) {
                    row.forEach { child -> Box(Modifier.weight(1f)) { key(child.key) { QdlNodeView(child, session, host, onChanged) } } }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        "divider" -> androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        "spacer" -> Spacer(Modifier.height(number("size", 8.0).toFloat().coerceIn(0f, 48f).dp))
        "card" -> Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (string("title").isNotBlank()) Text(string("title"), style = MaterialTheme.typography.titleSmall)
                if (string("subtitle").isNotBlank()) Text(string("subtitle"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QdlChildren(node, session, host, onChanged)
            }
        }
        "callout" -> {
            val container = when (string("tone")) {
                "error" -> MaterialTheme.colorScheme.errorContainer
                "success" -> MaterialTheme.colorScheme.secondaryContainer
                "warning" -> MaterialTheme.colorScheme.tertiaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            Surface(color = container, shape = RoundedCornerShape(IdeUiMetrics.Radius.medium), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (string("title").isNotBlank()) Text(string("title"), style = MaterialTheme.typography.titleSmall)
                    QdlChildren(node, session, host, onChanged)
                }
            }
        }
        "title" -> Text(node.text, style = when (string("size", "md")) {
            "sm" -> MaterialTheme.typography.titleSmall
            "lg" -> MaterialTheme.typography.headlineSmall
            "xl" -> MaterialTheme.typography.headlineMedium
            else -> MaterialTheme.typography.titleMedium
        }, fontWeight = FontWeight.SemiBold)
        "text" -> Text(node.text, style = MaterialTheme.typography.bodyMedium)
        "caption" -> Text(node.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        "bold" -> Text(node.text, fontWeight = FontWeight.Bold)
        "italic" -> Text(node.text, fontStyle = FontStyle.Italic)
        "code" -> Text(node.text, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
        "codeblock" -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(IdeUiMetrics.Radius.control)) {
            val language = string("language", "código")
            val highlighted = remember(context, node.text, language) { highlightedCode(language, node.text) }
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(language, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(highlighted, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.horizontalScroll(rememberScrollState()))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IdeTextButton(onClick = { host.copy(node.text) }) { Text("Copiar") }
                    IdeTextButton(onClick = { host.insert(node.text) }) { Text("Pedir inserção") }
                }
            }
        }
        "badge" -> Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(50)) {
            Text(node.text, Modifier.padding(horizontal = 9.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
        }
        "bullet" -> Text((if (bool("ordered")) "${number("index", 1.0).toInt()}. " else "• ") + node.text, style = MaterialTheme.typography.bodyMedium)
        "link" -> Text(node.text, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { host.openUrl(string("href")) })
        "button" -> when (string("variant", "primary")) {
            "text" -> IdeTextButton(onClick = { dispatch("onClick") }, enabled = !bool("disabled")) { Text(node.text) }
            "secondary" -> IdeOutlinedButton(onClick = { dispatch("onClick") }, enabled = !bool("disabled"), modifier = if (bool("block")) Modifier.fillMaxWidth() else Modifier) { Text(node.text) }
            else -> IdeButton(onClick = { dispatch("onClick") }, enabled = !bool("disabled"), modifier = if (bool("block")) Modifier.fillMaxWidth() else Modifier) { Text(node.text) }
        }
        "slider" -> {
            val min = number("min", 0.0).toFloat()
            val max = number("max", 100.0).toFloat().coerceAtLeast(min + 0.01f)
            val value = number("value", min.toDouble()).toFloat().coerceIn(min, max)
            Column {
                Text("${string("label")}: ${value.toInt()}${string("unit")}", style = MaterialTheme.typography.bodySmall)
                Slider(value = value, onValueChange = { dispatch("onChange", it.toDouble()) }, valueRange = min..max)
            }
        }
        "input" -> IdeTextField(
            value = string("value"),
            onValueChange = { dispatch("onChange", it) },
            label = { if (string("label").isNotBlank()) Text(string("label")) },
            placeholder = { Text(string("placeholder")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = !bool("multiline"),
            maxLines = if (bool("multiline")) 5 else 1,
        )
        "checkbox" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = bool("checked"), onCheckedChange = { dispatch("onChange", it) })
            Text(string("label"), style = MaterialTheme.typography.bodyMedium)
        }
        "switch" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(string("label"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IdeSwitch(checked = bool("checked"), onCheckedChange = { dispatch("onChange", it) })
        }
        "select", "choice" -> {
            var expanded by remember(node.key) { mutableStateOf(false) }
            val options = list("options").map(Evaluator::display).take(30)
            val selected = Evaluator.display(props["value"])
            Box {
                IdeOutlinedButton(onClick = { expanded = true }) {
                    Text(if (string("label").isBlank()) selected.ifBlank { "Selecionar" } else "${string("label")}: ${selected.ifBlank { "Selecionar" }}")
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { expanded = false; dispatch("onChange", option) }) }
                }
            }
        }
        "table" -> {
            val columns = list("columns").map(Evaluator::display).take(8)
            val rows = list("rows").take(30)
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                if (string("title").isNotBlank()) Text(string("title"), style = MaterialTheme.typography.titleSmall)
                Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(7.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    columns.forEach { Text(it, style = MaterialTheme.typography.labelMedium) }
                }
                rows.forEach { raw ->
                    val cells = (raw as? List<*>)?.map(Evaluator::display).orEmpty()
                    Row(Modifier.padding(7.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        cells.take(columns.size.coerceAtLeast(1)).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        "chart" -> {
            val data = list("data").take(12)
            val max = data.mapNotNull { ((it as? Map<*, *>)?.get("value") as? Number)?.toFloat() }.maxOrNull()?.coerceAtLeast(1f) ?: 1f
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (string("title").isNotBlank()) Text(string("title"), style = MaterialTheme.typography.titleSmall)
                data.forEach { item ->
                    val record = item as? Map<*, *> ?: return@forEach
                    val value = (record["value"] as? Number)?.toFloat() ?: 0f
                    Text(Evaluator.display(record["label"]), style = MaterialTheme.typography.labelSmall)
                    LinearProgressIndicator(progress = (value / max).coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                }
            }
        }
        "metric" -> Column {
            Text(string("label"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Evaluator.display(props["value"]), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            if (string("detail").isNotBlank()) Text(string("detail"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        "progress" -> {
            val max = number("max", 100.0).toFloat().coerceAtLeast(1f)
            val value = number("value").toFloat().coerceIn(0f, max)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("${string("label", "Progresso")} · ${value.toInt()}/${max.toInt()}", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = value / max, modifier = Modifier.fillMaxWidth())
                if (string("detail").isNotBlank()) Text(string("detail"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        "timeline" -> QdlChildren(node, session, host, onChanged)
        "step" -> Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
            val stepState = string("state", "pending")
            val marker = when (stepState) { "done" -> "✓"; "running" -> "•"; "error" -> "!"; else -> "○" }
            Text(marker, color = when (stepState) { "error" -> MaterialTheme.colorScheme.error; "done" -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurfaceVariant })
            Column { Text(string("title"), style = MaterialTheme.typography.bodyMedium); if (node.text.isNotBlank()) Text(node.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        else -> if (node.children.isNotEmpty()) QdlChildren(node, session, host, onChanged)
    }
}
