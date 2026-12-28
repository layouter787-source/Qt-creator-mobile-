package com.amatchstudio.code.ide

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Linha do gestor: um agente do catálogo ou um acrescentado pelo utilizador. */
private data class AgentRow(
    val name: String,
    val command: String,
    val description: String,
    val installLine: String,
    val note: String = "",
    val url: String? = null,
    val custom: CustomAgent? = null,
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
            AgentRow(it.name, it.commandName, it.description, "agent-setup install ${it.id}", it.architectureNote, it.documentationUrl)
        }
        val text = query.trim()
        all.filter { text.isEmpty() || it.name.contains(text, true) || it.command.contains(text, true) || it.description.contains(text, true) }
            .sortedBy { it.command !in installed } // os instalados primeiro; a ordem do resto mantém-se
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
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
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Procurar agente") },
                        leadingIcon = { Icon(IdeIcons.search, null, Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedButton(onClick = { adding = true }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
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
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val tint = agentColor(row.command)
            Box(Modifier.size(38.dp).background(tint.copy(alpha = 0.18f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Text(row.name.take(1).uppercase(), color = tint, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Text(row.command, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Text(row.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.note.isNotEmpty()) Text(row.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            }
            if (installed) Button(onClick = { onRun(row.name, row.command) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Abrir") }
            else OutlinedButton(onClick = { onRun(row.name, row.installLine) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Instalar") }
            Box {
                Icon(IdeIcons.more, "Mais opções de ${row.name}", Modifier.clickable { menu = true }.padding(8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (installed) DropdownMenuItem(text = { Text("Atualizar") }, onClick = { menu = false; onRun(row.name, row.installLine) })
                    else DropdownMenuItem(text = { Text("Abrir mesmo assim") }, onClick = { menu = false; onRun(row.name, row.command) })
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

/** Cor estável por agente, tirada do nome do comando. */
private fun agentColor(command: String): Color =
    Color.hsv(Math.floorMod(command.hashCode(), 360).toFloat(), 0.45f, 0.95f)

@Composable
private fun AddAgentDialog(existing: List<CustomAgent>, onDismiss: () -> Unit, onAdd: (CustomAgent) -> Unit) {
    var name by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("npm") }
    var packageName by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar agente") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = source == "npm", onClick = { source = "npm" }, label = { Text("npm") })
                    FilterChip(selected = source == "pip", onClick = { source = "pip" }, label = { Text("Python (PyPI)") })
                }
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                OutlinedTextField(packageName, { packageName = it.trim() }, label = { Text("Pacote") }, placeholder = { Text("@empresa/agente") }, singleLine = true)
                OutlinedTextField(command, { command = it.trim() }, label = { Text("Comando") }, placeholder = { Text("agente") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val agent = CustomAgent(name.trim(), source, packageName, command)
                error = CustomAgents.problem(agent, existing)
                if (error == null) onAdd(agent)
            }) { Text("Instalar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
