package com.amatchstudio.code.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.LeftToRight
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeTextButton
import com.amatchstudio.code.ide.IdeUiMetrics
import kotlinx.coroutines.delay

/** A lista viva por cima da caixa de mensagem: o que está feito, o que está a acontecer e o que falta. */
@Composable
fun AgentTaskCard(
    tasks: List<AgentTask>,
    status: String?,
    working: Boolean,
    startedAt: Long,
    /** null quando não há como continuar aqui, como no modo só planear. */
    onContinue: (() -> Unit)?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    if (tasks.isEmpty()) {
        if (working) Row(modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Text(status ?: "A trabalhar…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Elapsed(startedAt)
        }
        return
    }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val done = tasks.count { it.status == AgentTaskStatus.COMPLETED }
    val finished = done == tasks.size
    val current = tasks.firstOrNull { it.status == AgentTaskStatus.IN_PROGRESS } ?: tasks.firstOrNull { it.status == AgentTaskStatus.PENDING }
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = colors.surfaceContainerHigh, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.animateContentSize()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    finished -> TaskMark(AgentTaskStatus.COMPLETED, false)
                    working -> TaskMark(AgentTaskStatus.IN_PROGRESS, true)
                    else -> TaskMark(AgentTaskStatus.IN_PROGRESS, false)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            finished -> "Tarefas concluídas"
                            working -> current?.doing.orEmpty()
                            else -> "Em pausa"
                        },
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (working && status != null) Text(status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (working) Elapsed(startedAt)
                LeftToRight { Text("$done/${tasks.size}", style = MaterialTheme.typography.labelMedium, color = if (finished) colors.primary else colors.onSurfaceVariant) }
                Icon(IdeIcons.caretDown, if (expanded) "Recolher" else "Expandir", Modifier.size(16.dp).rotate(if (expanded) 180f else 0f), tint = colors.onSurfaceVariant)
            }
            val progress by animateFloatAsState(done.toFloat() / tasks.size, label = "tasks")
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().size(width = 0.dp, height = 2.dp), trackColor = colors.outlineVariant, gapSize = 0.dp, drawStopIndicator = {})
            AnimatedVisibility(expanded && !compact) {
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    tasks.forEach { task -> TaskRow(task, working) }
                }
            }
            if (!working && !finished && onContinue != null) Row(Modifier.fillMaxWidth().padding(end = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.End) {
                IdeTextButton(onClick = onContinue) { Text("Continuar tarefas") }
            }
        }
    }
}

@Composable
private fun TaskRow(task: AgentTask, working: Boolean) {
    val colors = MaterialTheme.colorScheme
    val running = task.status == AgentTaskStatus.IN_PROGRESS
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 1.dp)) { TaskMark(task.status, running && working) }
        Text(
            if (running && working) task.doing else task.title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium.copy(textDecoration = if (task.status == AgentTaskStatus.COMPLETED) TextDecoration.LineThrough else null),
            fontWeight = if (running) FontWeight.SemiBold else null,
            color = if (task.status == AgentTaskStatus.COMPLETED) colors.outline else if (running) colors.onSurface else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun TaskMark(status: AgentTaskStatus, spinning: Boolean) {
    val colors = MaterialTheme.colorScheme
    when {
        spinning -> CircularProgressIndicator(Modifier.size(18.dp).padding(1.dp), strokeWidth = 2.dp)
        status == AgentTaskStatus.COMPLETED -> Box(Modifier.size(18.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(IdeIcons.check, "Concluída", Modifier.size(12.dp), tint = colors.onPrimary)
        }
        else -> Box(Modifier.size(18.dp).border(1.5.dp, if (status == AgentTaskStatus.IN_PROGRESS) colors.primary else colors.outline, CircleShape), contentAlignment = Alignment.Center) {
            if (status == AgentTaskStatus.IN_PROGRESS) Box(Modifier.size(8.dp).background(colors.primary, CircleShape))
        }
    }
}

@Composable
private fun Elapsed(startedAt: Long) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val seconds = ((now - startedAt) / 1000).coerceAtLeast(0)
    if (startedAt > 0) LeftToRight {
        Text(if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

/** As ações do agente dentro da conversa. Tocar numa mostra o que ela devolveu. */
@Composable
fun AgentStepList(steps: List<AgentStep>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        steps.forEach { AgentStepRow(it) }
    }
}

@Composable
private fun AgentStepRow(step: AgentStep) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val names = stepNames[step.tool] ?: StepName(IdeIcons.build, "A trabalhar", "Trabalhou")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable(enabled = step.output.isNotBlank()) { open = !open }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val tint: Color = if (step.state == AgentStepState.FAILED) colors.error else colors.onSurfaceVariant
            if (step.state == AgentStepState.RUNNING) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
            else Icon(names.icon, null, Modifier.size(14.dp), tint = tint)
            Text(
                when (step.state) {
                    AgentStepState.DONE -> names.done
                    AgentStepState.FAILED -> "Não conseguiu"
                    AgentStepState.WAITING_APPROVAL -> if (step.tool == "ask_user") "À espera da tua resposta" else "À espera da tua aprovação"
                    AgentStepState.RUNNING -> names.doing
                },
                style = MaterialTheme.typography.bodySmall, color = tint, maxLines = 1,
            )
            Text(step.detail, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = colors.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (step.output.isNotBlank()) Icon(IdeIcons.caretDown, if (open) "Recolher" else "Expandir", Modifier.size(14.dp).rotate(if (open) 180f else 0f), tint = colors.outline)
        }
        AnimatedVisibility(open || (step.tool == "run_terminal_command" && step.state == AgentStepState.RUNNING && step.output.isNotBlank())) {
            Surface(Modifier.fillMaxWidth().padding(bottom = 6.dp), shape = RoundedCornerShape(IdeUiMetrics.Radius.control), color = colors.surfaceContainer) {
                // Uma edição lê-se melhor com as linhas a verde e a vermelho.
                if (step.tool in setOf("edit_file", "write_file") && step.state != AgentStepState.FAILED) DiffText(step.output, Modifier.heightIn(max = 280.dp).padding(vertical = 6.dp))
                else SelectionContainer {
                    LeftToRight {
                        Text(step.output, Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(10.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private class StepName(val icon: androidx.compose.ui.graphics.vector.ImageVector, val doing: String, val done: String)

private val stepNames by lazy {
    mapOf(
        "list_files" to StepName(IdeIcons.folderOpen, "A ver a pasta", "Viu a pasta"),
        "read_file" to StepName(IdeIcons.fileText, "A ler", "Leu"),
        "open_file" to StepName(IdeIcons.fileText, "A abrir", "Abriu"),
        "search_files" to StepName(IdeIcons.search, "A procurar", "Procurou"),
        "write_file" to StepName(IdeIcons.file, "A escrever", "Escreveu"),
        "edit_file" to StepName(IdeIcons.file, "A editar", "Editou"),
        "create_pdf" to StepName(IdeIcons.file, "A criar o PDF", "Criou o PDF"),
        "create_directory" to StepName(IdeIcons.folderPlus, "A criar a pasta", "Criou a pasta"),
        "find_files" to StepName(IdeIcons.search, "A procurar ficheiros", "Procurou ficheiros"),
        "web_fetch" to StepName(IdeIcons.fileText, "A ler a página", "Leu a página"),
        "browser" to StepName(IdeIcons.globe, "No navegador", "Usou o navegador"),
        "load_skill" to StepName(IdeIcons.sparkle, "A abrir a skill", "Abriu a skill"),
        "git_diff" to StepName(IdeIcons.gitBranch, "A ver as alterações", "Viu as alterações"),
        "run_subagent" to StepName(IdeIcons.aiAssistant, "Ajudante a investigar", "Ajudante terminou"),
        "ask_user" to StepName(IdeIcons.info, "A perguntar", "Perguntou"),
        "move_path" to StepName(IdeIcons.folder, "A mover", "Moveu"),
        "copy_path" to StepName(IdeIcons.folder, "A copiar", "Copiou"),
        "delete_path" to StepName(IdeIcons.delete, "A remover", "Removeu"),
        "build_project" to StepName(IdeIcons.build, "A compilar", "Compilou"),
        "run_terminal_command" to StepName(IdeIcons.terminal, "A executar", "Executou"),
        "web_search" to StepName(IdeIcons.search, "A pesquisar na Web", "Pesquisou na Web"),
        "create_project" to StepName(IdeIcons.folderPlus, "A criar o projeto", "Criou o projeto"),
        "git_status" to StepName(IdeIcons.gitBranch, "A consultar o Git", "Consultou o Git"),
        "github_api" to StepName(IdeIcons.gitBranch, "A falar com o GitHub", "Falou com o GitHub"),
    )
}
