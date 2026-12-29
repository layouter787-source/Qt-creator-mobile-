package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Linha do gestor: um agente do catálogo ou um acrescentado pelo utilizador. */
private data class AgentRow(
    val name: String,
    val command: String,
    val description: String,
    val installLine: String,
    val note: String = "",
    val url: String? = null,
    val custom: CustomAgent? = null,
    val id: String? = null,
)

/**
 * Lista de agentes CLI: instalar, abrir, atualizar e acrescentar.
 * [onRun] recebe o título do separador e o comando a correr no Ubuntu.
 */
@Composable
internal fun AgentCliManagerDialog(
    installed: Set<String>,
    onRun: (title: String, command: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val preferences = LocalContext.current.getSharedPreferences("agent_cli", Context.MODE_PRIVATE)
    var custom by remember { mutableStateOf(CustomAgents.decode(preferences.getString("custom", "").orEmpty())) }
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }

    fun save(value: List<CustomAgent>) {
        custom = value
        preferences.edit().putString("custom", CustomAgents.encode(value)).apply()
    }

    val rows = remember(custom, query, installed) {
        val all = custom.map {
            AgentRow(it.name, it.command, "Acrescentado por ti · ${it.source} ${it.packageName}", it.installLine, custom = it)
        } + AgentCliCatalog.agents.map {
            AgentRow(it.name, it.commandName, it.description, "agent-setup install ${it.id}", it.architectureNote, it.documentationUrl, id = it.id)
        }
        val text = query.trim()
        all.filter { text.isEmpty() || it.name.contains(text, true) || it.command.contains(text, true) || it.description.contains(text, true) }
            .sortedBy { it.command !in installed } // os instalados primeiro; a ordem do resto mantém-se
    }

    FullScreenDialog(onDismiss) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(IdeIcons.arrowBack, "Voltar", Modifier.size(22.dp)) }
                    Text("Agentes de IA", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Box {
                        IconButton(onClick = { toolsMenu = true }) { Icon(IdeIcons.more, "Ferramentas do Ubuntu", Modifier.size(22.dp)) }
                        DropdownMenu(expanded = toolsMenu, onDismissRequest = { toolsMenu = false }) {
                            listOf(AgentCliCatalog.baseTools, AgentCliCatalog.node22, AgentCliCatalog.buildTools).forEach { action ->
                                DropdownMenuItem(text = { Text(action.title) }, onClick = { toolsMenu = false; onRun("Preparar", action.command) })
                            }
                            DropdownMenuItem(text = { Text("Ver versões instaladas") }, onClick = { toolsMenu = false; onRun("Versões", "agent-setup verify") })
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IdeTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Procurar agente") },
                        leadingIcon = { Icon(IdeIcons.search, null, Modifier.size(18.dp)) },
                        singleLine = true,
                    )
                    IdeOutlinedButton(onClick = { adding = true }, contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Icon(IdeIcons.add, null, Modifier.size(18.dp))
                        Text("Outro", Modifier.padding(start = 6.dp))
                    }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rows, key = { it.command }) { row ->
                        AgentCard(row, row.command in installed, onRun, onRemove = { agent -> save(custom - agent) })
                    }
                    if (rows.isEmpty()) item {
                        Text(
                            "Nenhum agente com esse nome. Em “Outro” podes acrescentar qualquer agente publicado no npm ou no PyPI.",
                            Modifier.padding(vertical = 24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }

    if (adding) AddAgentDialog(
        existing = custom,
        onDismiss = { adding = false },
        onAdd = { agent ->
            save(custom + agent)
            adding = false
            onRun(agent.name, agent.installLine)
        },
    )
}

@Composable
private fun AgentCard(row: AgentRow, installed: Boolean, onRun: (String, String) -> Unit, onRemove: (CustomAgent) -> Unit) {
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(IdeUiMetrics.Radius.card), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AgentBadge(row.id, row.name, row.command)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    RawText(row.command, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Text(row.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.note.isNotEmpty()) Text(row.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            }
            if (installed) IdeButton(onClick = { onRun(row.name, row.command) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Abrir") }
            else IdeOutlinedButton(onClick = { onRun(row.name, row.installLine) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Instalar") }
            Box {
                Icon(IdeIcons.more, "Mais opções de ${row.name}", Modifier.clickable { menu = true }.padding(8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    AgentSizes(row)
                    if (installed) DropdownMenuItem(text = { Text("Atualizar") }, onClick = { menu = false; onRun(row.name, row.installLine) })
                    else DropdownMenuItem(text = { Text("Abrir mesmo assim") }, onClick = { menu = false; onRun(row.name, row.command) })
                    val target = row.installLine.removePrefix("agent-setup ").substringAfter(' ')
                    DropdownMenuItem(text = { Text("Apagar e reinstalar") }, onClick = { menu = false; onRun(row.name, "agent-setup reinstall $target") })
                    if (installed) DropdownMenuItem(text = { Text("Apagar do telemóvel") }, onClick = { menu = false; onRun(row.name, "agent-setup remove $target") })
                    row.url?.let { url ->
                        DropdownMenuItem(text = { Text("Documentação") }, onClick = { menu = false; runCatching { uriHandler.openUri(url) } })
                    }
                    row.custom?.let { agent ->
                        DropdownMenuItem(text = { Text("Tirar da lista") }, onClick = { menu = false; onRemove(agent) })
                    }
                }
            }
        }
    }
}

/** Quanto se gasta de dados e de espaço, para decidir antes de instalar. */
@Composable
private fun AgentSizes(row: AgentRow) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val agent = row.id?.let(AgentCliCatalog::find)
    val size = row.id?.let { AgentCliCatalog.sizes[it] }
    val free = remember { context.filesDir.usableSpace / 1_000_000_000.0 }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.widthIn(max = 280.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (size != null) {
            SizeLine("Download", "≈ ${size.download} MB")
            SizeLine("Espaço ocupado", "≈ ${size.disk} MB")
        } else Text("O fornecedor não indica o tamanho deste agente.", style = MaterialTheme.typography.bodySmall, color = muted)
        SizeLine("Livre no telemóvel", "%.1f GB".format(free))
        val shared = when {
            agent?.needsNode == true || row.custom?.source == "npm" || agent?.installCommand?.contains("npm_global ") == true -> "Node.js" to AgentCliCatalog.nodeSize
            agent?.needsUv == true || row.custom?.source == "pip" -> "uv" to AgentCliCatalog.uvSize
            else -> null
        }
        shared?.let { (name, extra) ->
            Text("Só na primeira vez, junta-se o $name: ${extra.download} MB de download e ${extra.disk} MB de espaço.", style = MaterialTheme.typography.labelSmall, color = muted)
        }
    }
    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SizeLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        RawText(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AddAgentDialog(existing: List<CustomAgent>, onDismiss: () -> Unit, onAdd: (CustomAgent) -> Unit) {
    var name by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("npm") }
    var packageName by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    IdeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar agente") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IdeChip(selected = source == "npm", onClick = { source = "npm" }, label = { Text("npm") })
                    IdeChip(selected = source == "pip", onClick = { source = "pip" }, label = { Text("Python (PyPI)") })
                }
                IdeTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                IdeTextField(packageName, { packageName = it.trim() }, label = { Text("Pacote") }, placeholder = { Text("@empresa/agente") }, singleLine = true)
                IdeTextField(command, { command = it.trim() }, label = { Text("Comando") }, placeholder = { Text("agente") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            DialogConfirmButton(onClick = {
                val agent = CustomAgent(name.trim(), source, packageName, command)
                error = CustomAgents.problem(agent, existing)
                if (error == null) onAdd(agent)
            }) { Text("Instalar") }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
