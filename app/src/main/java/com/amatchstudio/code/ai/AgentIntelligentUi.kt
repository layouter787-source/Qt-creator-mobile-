package com.amatchstudio.code.ai

import com.amatchstudio.code.ide.IdeUiMetrics
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.amatchstudio.code.ide.IdeButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

sealed class AiUiComponent {
    data class Callout(val title: String, val body: String, val tone: String) : AiUiComponent()
    data class Cards(val title: String, val items: List<CardItem>) : AiUiComponent()
    data class Table(val title: String, val columns: List<String>, val rows: List<List<String>>) : AiUiComponent()
    data class Checklist(val title: String, val items: List<String>) : AiUiComponent()
    data class Chart(val title: String, val items: List<ChartItem>) : AiUiComponent()
    data class Progress(val title: String, val label: String, val value: Float, val detail: String) : AiUiComponent()
    data class Metrics(val title: String, val items: List<MetricItem>) : AiUiComponent()
    data class Timeline(val title: String, val entries: List<TimelineEntry>) : AiUiComponent()
    data class Status(val title: String, val label: String, val state: String, val detail: String) : AiUiComponent()
}

data class CardItem(
    val title: String,
    val description: String,
    val actionLabel: String,
    val actionType: String,
    val actionValue: String,
)

data class ChartItem(val label: String, val value: Float)
data class MetricItem(val label: String, val value: String, val detail: String)
data class TimelineEntry(val title: String, val description: String, val state: String)

data class AssistantProtocolBlock(
    val name: String,
    val content: String,
    val complete: Boolean,
)

data class QdlAssistantContent(val source: String, val complete: Boolean)

data class ParsedAssistantMessage(
    val text: String,
    val components: List<AiUiComponent>,
    val qdlContent: List<QdlAssistantContent> = emptyList(),
)

object AiUiPayloadParser {
    private val protocolTag = Regex(
        """<\s*(/)?\s*(qt(?:_)?ui|qt(?:_)?agent(?:_)?plan|qt(?:_)?workspace(?:_)?tool)\s*>""",
        RegexOption.IGNORE_CASE,
    )
    private val protocolNames = listOf("qtui", "qt_ui", "qtagentplan", "qt_agent_plan", "qtworkspacetool", "qt_workspace_tool")

    fun parse(message: String): ParsedAssistantMessage {
        val result = scan(message)
        val components = mutableListOf<AiUiComponent>()
        val qdlContent = mutableListOf<QdlAssistantContent>()
        result.blocks.filter { it.name == "qtui" }.forEach { block ->
            val json = runCatching { JSONObject(block.content.trim()) }.getOrNull()
            if (json != null) {
                runCatching { parseObject(json) }.getOrNull()?.let(components::add)
            } else if (block.content.isNotBlank()) {
                qdlContent += QdlAssistantContent(block.content, block.complete)
            }
        }
        return ParsedAssistantMessage(result.visible.trim(), components.take(4), qdlContent.take(4))
    }

    private val uiBlock = Regex("""<\s*qt_?ui\s*>(.*?)(<\s*/\s*qt_?ui\s*>|\z)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** A mensagem em pedaços, cada um com um texto e a interface que vem logo a seguir. */
    fun segments(message: String): List<ParsedAssistantMessage> {
        if ('<' !in message) return listOf(ParsedAssistantMessage(message.trim(), emptyList())).filter { it.text.isNotBlank() }
        val out = mutableListOf<ParsedAssistantMessage>()
        var cursor = 0
        uiBlock.findAll(message).forEach { match ->
            // Há modelos que embrulham o bloco numa cerca de código.
            val text = parse(message.substring(cursor, match.range.first).replace(OPEN_FENCE, "")).text
            val ui = parse(match.value)
            out += ParsedAssistantMessage(text, ui.components, ui.qdlContent)
            cursor = match.range.last + 1
            if (OPEN_FENCE.containsMatchIn(message.substring(0, match.range.first))) CLOSE_FENCE.matchAt(message, cursor)?.let { cursor = it.range.last + 1 }
        }
        if (cursor < message.length) out += parse(message.substring(cursor))
        return out.filter { it.text.isNotBlank() || it.components.isNotEmpty() || it.qdlContent.isNotEmpty() }
    }

    private val OPEN_FENCE = Regex("(?:^|\\n)[ \\t]*```[\\w-]*[ \\t]*\\n\\s*\\z")
    private val CLOSE_FENCE = Regex("\\s*\\n?[ \\t]*```[ \\t]*(?=\\n|\\z)")

    /** A resposta como texto para copiar ou partilhar: cada interface passa ao que mostrava. */
    fun plain(message: String, uiState: String): String {
        var block = 0
        return segments(message).joinToString("\n\n") { segment ->
            (listOf(segment.text) + segment.qdlContent.map { ui ->
                com.amatchstudio.code.iui.FallbackMarkdown.render(silentSession().also { it.restore(savedState(uiState, block++)); it.update(ui.source, true) }.resolve())
            }).filter { it.isNotBlank() }.joinToString("\n\n")
        }.trim()
    }

    /** O que está mal nos blocos de uma resposta, quando impede a pessoa de os ver ou usar. */
    fun problems(message: String): List<String> = segments(message).flatMap { it.qdlContent }.flatMap { ui ->
        val document = silentSession().also { it.update(ui.source, true) }.resolve()
        val broken = document.diagnostics.filter { it.code in BREAKING }.map { it.message }
        if (document.nodes.isEmpty() && broken.isEmpty()) listOf("o bloco não tem nenhum elemento conhecido") else broken
    }.distinct().take(8)

    /** Põe os blocos corrigidos no lugar dos que estavam mal, sem mexer no texto. */
    fun repaired(message: String, correction: String): String? {
        val blocks = uiBlock.findAll(correction).map { it.value }.toList()
        val old = uiBlock.findAll(message).toList()
        if (blocks.isEmpty() || blocks.size != old.size) return null
        var index = 0
        return uiBlock.replace(message) { blocks[index++] }.takeIf { problems(it).size < problems(message).size }
    }

    private val BREAKING = setOf("invalid_expression", "expression_error", "unclosed_tag", "invalid_each", "invalid_declaration", "unclosed_block", "too_many_nodes", "unknown_element")

    private fun silentSession() = com.amatchstudio.code.iui.QdlSession(object : com.amatchstudio.code.iui.QdlHost {
        override fun issueNewTurn(text: String) = Unit
        override fun copy(text: String) = Unit
        override fun insert(text: String) = Unit
        override fun openUrl(url: String) = Unit
    })

    /** O estado guardado de um bloco, nos tipos que a interface usa. */
    fun savedState(json: String, block: Int): Map<String, Any?> {
        val values = runCatching { JSONObject(json).optJSONObject(block.toString()) }.getOrNull() ?: return emptyMap()
        fun plain(value: Any?): Any? = when (value) {
            null, JSONObject.NULL -> null
            is Number -> value.toDouble()
            is JSONArray -> (0 until value.length()).map { plain(value.opt(it)) }
            is JSONObject -> value.keys().asSequence().associateWith { plain(value.opt(it)) }
            else -> value
        }
        return values.keys().asSequence().associateWith { plain(values.opt(it)) }
    }

    fun internalBlocks(message: String): List<AssistantProtocolBlock> = scan(message).blocks

    fun internalBlock(message: String, name: String): AssistantProtocolBlock? =
        internalBlocks(message).lastOrNull { it.name == name && it.complete }

    private data class ScanResult(val visible: String, val blocks: List<AssistantProtocolBlock>)

    private fun scan(message: String): ScanResult {
        val visible = StringBuilder()
        val blocks = mutableListOf<AssistantProtocolBlock>()
        val payload = StringBuilder()
        var activeName: String? = null
        var index = 0
        while (index < message.length) {
            if (message[index] == '<') {
                val match = protocolTag.matchAt(message, index)
                if (match != null) {
                    val closing = match.groupValues[1].isNotEmpty()
                    val name = match.groupValues[2].lowercase().replace("_", "")
                    if (activeName == null && !closing) {
                        activeName = name
                        payload.setLength(0)
                    } else if (activeName != null && closing && activeName == name) {
                        blocks += AssistantProtocolBlock(activeName!!, payload.toString(), complete = true)
                        activeName = null
                        payload.setLength(0)
                    } else if (activeName != null) {
                        payload.append(match.value)
                    }
                    index = match.range.last + 1
                    continue
                }
                val tail = message.substring(index, minOf(message.length, index + 40))
                if (isProtocolPrefix(tail)) {
                    if (activeName != null) payload.append(tail)
                    break
                }
            }
            val character = message[index]
            if (activeName == null) visible.append(character) else payload.append(character)
            index++
        }
        if (activeName != null) blocks += AssistantProtocolBlock(activeName!!, payload.toString(), complete = false)
        return ScanResult(visible.toString(), blocks)
    }

    private fun isProtocolPrefix(tail: String): Boolean {
        var candidate = tail.drop(1).trimStart()
        if (candidate.startsWith("/")) candidate = candidate.drop(1).trimStart()
        if (candidate.contains('>')) return false
        val folded = candidate.lowercase().replace("_", "").replace(" ", "")
        return protocolNames.any { it.startsWith(folded) }
    }
    private fun parseObject(json: JSONObject): AiUiComponent? {
        val title = json.optString("title").take(120)
        return when (json.optString("type").lowercase()) {
            "callout" -> {
                val body = json.optString("body").take(2_000)
                if (body.isBlank()) null else AiUiComponent.Callout(title, body, json.optString("tone", "info"))
            }
            "cards" -> {
                val array = json.optJSONArray("items") ?: return null
                val items = (0 until minOf(array.length(), 6)).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val actionType = item.optString("action_type").lowercase()
                    CardItem(
                        title = item.optString("title").take(100),
                        description = item.optString("description").take(500),
                        actionLabel = item.optString("action_label").take(40),
                        actionType = if (actionType in setOf("insert", "copy")) actionType else "",
                        actionValue = item.optString("action_value").take(20_000),
                    )
                }
                if (items.isEmpty()) null else AiUiComponent.Cards(title, items)
            }
            "table" -> {
                val columnsJson = json.optJSONArray("columns") ?: return null
                val rowsJson = json.optJSONArray("rows") ?: return null
                val columns = strings(columnsJson, 8, 60)
                val rows = (0 until minOf(rowsJson.length(), 30)).mapNotNull { index ->
                    val row = rowsJson.optJSONArray(index) ?: return@mapNotNull null
                    strings(row, 8, 300).take(columns.size)
                }
                if (columns.isEmpty() || rows.isEmpty()) null else AiUiComponent.Table(title, columns, rows)
            }
            "checklist" -> {
                val items = strings(json.optJSONArray("items") ?: JSONArray(), 20, 180)
                if (items.isEmpty()) null else AiUiComponent.Checklist(title, items)
            }
            "progress" -> {
                val raw = json.optDouble("value", Double.NaN)
                if (!raw.isFinite()) null else AiUiComponent.Progress(
                    title = title,
                    label = json.optString("label").take(80),
                    value = raw.toFloat().coerceIn(0f, 100f),
                    detail = json.optString("detail").take(240),
                )
            }
            "metrics" -> {
                val array = json.optJSONArray("items") ?: return null
                val items = (0 until minOf(array.length(), 6)).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val label = item.optString("label").take(60)
                    val value = item.optString("value").take(80)
                    if (label.isBlank() || value.isBlank()) null
                    else MetricItem(label, value, item.optString("detail").take(120))
                }
                if (items.isEmpty()) null else AiUiComponent.Metrics(title, items)
            }
            "timeline" -> {
                val array = json.optJSONArray("entries") ?: json.optJSONArray("items") ?: return null
                val entries = (0 until minOf(array.length(), 10)).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val entryTitle = item.optString("title").take(100)
                    if (entryTitle.isBlank()) null
                    else TimelineEntry(
                        entryTitle,
                        item.optString("description").take(240),
                        item.optString("state", "pending").lowercase().take(24),
                    )
                }
                if (entries.isEmpty()) null else AiUiComponent.Timeline(title, entries)
            }
            "status" -> {
                val label = json.optString("label").take(80)
                val state = json.optString("state").lowercase().take(24)
                if (label.isBlank() || state.isBlank()) null else AiUiComponent.Status(
                    title,
                    label,
                    state,
                    json.optString("detail").take(240),
                )
            }
            "chart" -> {
                val data = json.optJSONArray("items") ?: return null
                val values = (0 until minOf(data.length(), 12)).mapNotNull { index ->
                    val item = data.optJSONObject(index) ?: return@mapNotNull null
                    val value = item.optDouble("value", Double.NaN)
                    if (!value.isFinite()) null else ChartItem(item.optString("label").take(60), value.toFloat())
                }
                if (values.isEmpty()) null else AiUiComponent.Chart(title, values)
            }
            else -> null
        }
    }

    private fun strings(array: JSONArray, limit: Int, maxLength: Int): List<String> =
        (0 until minOf(array.length(), limit)).mapNotNull { index ->
            array.optString(index).takeIf { it.isNotBlank() }?.take(maxLength)
        }
}

@Composable
fun AiStructuredContent(
    components: List<AiUiComponent>,
    onInsert: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        components.forEach { component ->
            when (component) {
                is AiUiComponent.Callout -> CalloutUi(component)
                is AiUiComponent.Cards -> CardsUi(component, onInsert, onCopy)
                is AiUiComponent.Table -> TableUi(component)
                is AiUiComponent.Checklist -> ChecklistUi(component)
                is AiUiComponent.Chart -> ChartUi(component)
                is AiUiComponent.Progress -> ProgressUi(component)
                is AiUiComponent.Metrics -> MetricsUi(component)
                is AiUiComponent.Timeline -> TimelineUi(component)
                is AiUiComponent.Status -> StatusUi(component)
            }
        }
    }
}

@Composable
private fun CalloutUi(component: AiUiComponent.Callout) {
    val container = when (component.tone.lowercase()) {
        "warning" -> MaterialTheme.colorScheme.errorContainer
        "success" -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
        color = container,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleSmall)
            Text(component.body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun CardsUi(component: AiUiComponent.Cards, onInsert: (String) -> Unit, onCopy: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleMedium)
        component.items.forEach { item ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    if (item.description.isNotBlank()) Text(item.description, style = MaterialTheme.typography.bodySmall)
                    if (item.actionLabel.isNotBlank() && item.actionValue.isNotBlank()) {
                        IdeButton(onClick = {
                            when (item.actionType) {
                                "insert" -> onInsert(item.actionValue)
                                "copy" -> onCopy(item.actionValue)
                            }
                        }, enabled = item.actionType in setOf("insert", "copy")) {
                            Text(item.actionLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableUi(component: AiUiComponent.Table) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleMedium)
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                component.columns.forEach { cell ->
                    Text(
                        cell,
                        modifier = Modifier.width(120.dp).background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(IdeUiMetrics.Radius.small),
                        ).padding(8.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            component.rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    component.columns.indices.forEach { index ->
                        Text(
                            row.getOrElse(index) { "—" },
                            modifier = Modifier.width(120.dp).padding(8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistUi(component: AiUiComponent.Checklist) {
    var checked by remember(component.title, component.items) { mutableStateOf(emptySet<Int>()) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleMedium)
        component.items.forEachIndexed { index, item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = index in checked,
                    onCheckedChange = { value ->
                        checked = if (value) checked + index else checked - index
                    },
                )
                Text(item, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text("${checked.size}/${component.items.size} concluídos", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ChartUi(component: AiUiComponent.Chart) {
    val max = component.items.maxOfOrNull { it.value.coerceAtLeast(0f) }?.coerceAtLeast(1f) ?: 1f
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleMedium)
        component.items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.label, modifier = Modifier.width(90.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                Box(
                    modifier = Modifier.weight(1f).height(12.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth((item.value.coerceAtLeast(0f) / max).coerceIn(0f, 1f))
                            .height(12.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(IdeUiMetrics.Radius.control)),
                    )
                }
                Text(item.value.toString(), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ProgressUi(component: AiUiComponent.Progress) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
        if (component.title.isNotBlank()) {
            Text(component.title, style = MaterialTheme.typography.titleMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(component.label.ifBlank { "Progresso" }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text("${component.value.toInt()}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(10.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(IdeUiMetrics.Radius.control)),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(component.value / 100f).height(10.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(IdeUiMetrics.Radius.control)),
            )
        }
        if (component.detail.isNotBlank()) {
            Text(component.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MetricsUi(component: AiUiComponent.Metrics) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (component.title.isNotBlank()) {
            Text(component.title, style = MaterialTheme.typography.titleMedium)
        }
        component.items.forEach { metric ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(IdeUiMetrics.Radius.medium),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(metric.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (metric.detail.isNotBlank()) Text(metric.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(metric.value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun TimelineUi(component: AiUiComponent.Timeline) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
        if (component.title.isNotBlank()) {
            Text(component.title, style = MaterialTheme.typography.titleMedium)
        }
        component.entries.forEachIndexed { index, entry ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                val marker = when (entry.state) {
                    "done", "completed", "success" -> "✓"
                    "failed", "error" -> "!"
                    "running", "active", "working" -> "…"
                    else -> "○"
                }
                val markerColor = when (entry.state) {
                    "done", "completed", "success" -> MaterialTheme.colorScheme.primary
                    "failed", "error" -> MaterialTheme.colorScheme.error
                    "running", "active", "working" -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(marker, color = markerColor, style = MaterialTheme.typography.titleMedium)
                    if (index < component.entries.lastIndex) {
                        Box(Modifier.padding(top = 2.dp).width(2.dp).height(22.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleSmall)
                    if (entry.description.isNotBlank()) {
                        Text(entry.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusUi(component: AiUiComponent.Status) {
    val state = component.state.lowercase()
    val container = when (state) {
        "success", "ready", "healthy", "done" -> MaterialTheme.colorScheme.secondaryContainer
        "error", "failed", "critical" -> MaterialTheme.colorScheme.errorContainer
        "warning", "pending", "working", "running" -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.medium), color = container) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(component.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(component.state.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (component.detail.isNotBlank()) Text(component.detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}
