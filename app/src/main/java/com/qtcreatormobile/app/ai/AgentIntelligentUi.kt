package com.qtcreatormobile.app.ai

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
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
    data class Image(val item: AiUiImage) : AiUiComponent()
    data class Gallery(val title: String, val items: List<AiUiImage>) : AiUiComponent()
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
data class AiUiImage(
    val url: String,
    val title: String,
    val description: String,
    val sourceUrl: String,
    val license: String,
    val attribution: String = "",
)

data class ParsedAssistantMessage(val text: String, val components: List<AiUiComponent>)

object AiUiPayloadParser {
    private val tag = Regex("(?s)<qt_ui>\\s*(.*?)\\s*</qt_ui>")

    fun parse(message: String): ParsedAssistantMessage {
        val components = mutableListOf<AiUiComponent>()
        val visible = tag.replace(message) { match ->
            runCatching { parseObject(JSONObject(match.groupValues[1])) }
                .getOrNull()
                ?.let(components::add)
            ""
        }.trim()
        return ParsedAssistantMessage(visible, components.take(4))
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
            "image" -> {
                val item = parseImage(json) ?: return null
                AiUiComponent.Image(item)
            }
            "gallery" -> {
                val array = json.optJSONArray("items") ?: return null
                val images = (0 until minOf(array.length(), 8)).mapNotNull { index ->
                    when (val raw = array.opt(index)) {
                        is JSONObject -> parseImage(raw)
                        is String -> safeImageUrl(raw)?.let { AiUiImage(it, "Imagem ${index + 1}", "", it, "", "") }
                        else -> null
                    }
                }
                if (images.isEmpty()) null else AiUiComponent.Gallery(title, images)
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

    private fun parseImage(json: JSONObject): AiUiImage? {
        val url = safeImageUrl(json.optString("url")) ?: return null
        val source = safeImageUrl(json.optString("source_url")) ?: url
        return AiUiImage(
            url = url,
            title = json.optString("title").take(120),
            description = json.optString("description", json.optString("alt")).take(500),
            sourceUrl = source,
            license = json.optString("license").take(120),
            attribution = json.optString("attribution").take(180),
        )
    }

    private fun safeImageUrl(raw: String): String? {
        if (raw.isBlank() || raw.length > 2_048) return null
        return runCatching {
            val uri = Uri.parse(raw.trim())
            val host = uri.host?.lowercase() ?: return null
            val allowed = host == "upload.wikimedia.org" ||
                host == "commons.wikimedia.org" ||
                host == "images.unsplash.com" ||
                host == "images.pexels.com" ||
                host == "cdn.pixabay.com" ||
                host == "i.imgur.com"
            if (uri.scheme != "https" || !allowed || uri.userInfo != null || uri.port !in listOf(-1, 443)) null
            else uri.toString()
        }.getOrNull()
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
                is AiUiComponent.Image -> ImageUi(component.item)
                is AiUiComponent.Gallery -> GalleryUi(component)
            }
        }
    }
}

@Composable
private fun ImageUi(item: AiUiImage) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
        if (item.title.isNotBlank()) Text(item.title, style = MaterialTheme.typography.titleSmall)
        AsyncImage(
            model = item.url,
            contentDescription = item.description.ifBlank { item.title },
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.sourceUrl))) }
                },
        )
        if (item.description.isNotBlank()) Text(item.description, style = MaterialTheme.typography.bodySmall)
        if (item.attribution.isNotBlank()) Text("Crédito: ${item.attribution}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (item.license.isNotBlank()) {
            Text("Licença: ${item.license}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GalleryUi(component: AiUiComponent.Gallery) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (component.title.isNotBlank()) Text(component.title, style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            component.items.forEach { item ->
                Surface(
                    modifier = Modifier.width(232.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        AsyncImage(
                            model = item.url,
                            contentDescription = item.description.ifBlank { item.title },
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(148.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.sourceUrl))) }
                                },
                        )
                        Text(item.title.ifBlank { "Imagem" }, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                        if (item.description.isNotBlank()) {
                            Text(item.description, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        }
                        if (item.attribution.isNotBlank()) Text("Crédito: ${item.attribution}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (item.license.isNotBlank()) {
                            Text("Licença: ${item.license}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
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
        shape = RoundedCornerShape(14.dp),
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
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    if (item.description.isNotBlank()) Text(item.description, style = MaterialTheme.typography.bodySmall)
                    if (item.actionLabel.isNotBlank() && item.actionValue.isNotBlank()) {
                        Button(onClick = {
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
    val cellWidth = 148.dp
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (component.title.isNotBlank()) {
            Text(component.title, style = MaterialTheme.typography.titleMedium)
        }
        Column(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp),
            ) {
                Row {
                    component.columns.forEach { heading ->
                        Text(
                            heading,
                            modifier = Modifier.width(cellWidth).padding(horizontal = 11.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            component.rows.forEachIndexed { rowIndex, row ->
                Surface(
                    color = if (rowIndex % 2 == 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                ) {
                    Row {
                        component.columns.indices.forEach { columnIndex ->
                            Text(
                                row.getOrElse(columnIndex) { "—" },
                                modifier = Modifier.width(cellWidth).padding(horizontal = 11.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
        Text(
            "Desliza horizontalmente para ver todas as colunas.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth((item.value.coerceAtLeast(0f) / max).coerceIn(0f, 1f))
                            .height(12.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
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
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(component.value / 100f).height(10.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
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
                shape = RoundedCornerShape(12.dp),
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
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = container) {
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
