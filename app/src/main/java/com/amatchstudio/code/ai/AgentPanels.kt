package com.amatchstudio.code.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.LeftToRight
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.ide.IdeButton
import com.amatchstudio.code.ide.IdeChip
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeOutlinedButton
import com.amatchstudio.code.ide.IdeTextButton
import com.amatchstudio.code.ide.IdeUiMetrics

private val added = Color(0xFF3FB950)
private val removed = Color(0xFFF85149)

/** Linhas que entram a verde e que saem a vermelho. */
@Composable
fun DiffText(diff: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    LeftToRight {
        SelectionContainer(modifier.verticalScroll(rememberScrollState())) {
            Column(Modifier.horizontalScroll(rememberScrollState()).width(IntrinsicSize.Max)) {
                diff.lineSequence().take(400).forEach { line ->
                    val color = when { line.startsWith("+ ") -> added; line.startsWith("- ") -> removed; else -> null }
                    androidx.compose.material3.Text(
                        line.ifEmpty { " " },
                        Modifier.fillMaxWidth().background(color?.copy(alpha = 0.14f) ?: Color.Transparent).padding(horizontal = 10.dp, vertical = 1.dp),
                        color = if (color == null) colors.onSurfaceVariant else colors.onSurface,
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelCard(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
    color = MaterialTheme.colorScheme.surfaceContainerHigh, border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }

/** O que o agente quer fazer, com a decisão ao alcance do polegar e a conversa ainda à vista. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentApprovalCard(
    write: PendingWorkspaceWrite?,
    command: PendingTerminalCommand?,
    onApprove: () -> Unit,
    onApproveAlways: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    PanelCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(
                when {
                    command?.github != null -> IdeIcons.gitBranch
                    command != null -> IdeIcons.terminal
                    write?.kind == "delete" -> IdeIcons.delete
                    write?.kind == "directory" -> IdeIcons.folderPlus
                    else -> IdeIcons.file
                }, null, Modifier.size(18.dp), tint = if (write?.kind == "delete") colors.error else colors.primary,
            )
            Text(
                when {
                    command?.github != null -> "Alterar no GitHub?"
                    command != null -> "Executar este comando?"
                    else -> when (write?.kind) {
                        "directory" -> "Criar esta pasta?"
                        "rename", "move" -> "Mover este item?"
                        "copy" -> "Copiar este item?"
                        "delete" -> "Remover este item?"
                        "pdf" -> if (write.replacing) "Substituir este PDF?" else "Criar este PDF?"
                        "edit" -> "Fazer esta alteração?"
                        else -> if (write?.replacing == true) "Substituir este ficheiro?" else "Criar este ficheiro?"
                    }
                },
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface,
            )
        }
        if (command != null) {
            if (command.description.isNotBlank()) Text(command.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.control), color = colors.surfaceContainerLowest) {
                LeftToRight {
                    SelectionContainer {
                        androidx.compose.material3.Text(command.command, Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(10.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.onSurface)
                    }
                }
            }
        } else if (write != null) {
            LeftToRight {
                androidx.compose.material3.Text(
                    write.path + if (write.destinationPath.isNotBlank()) "  →  ${write.destinationPath}" else "",
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.primary,
                )
            }
            if (write.kind == "delete") Text("Fica uma cópia na área de recuperação.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            val shown = write.preview.ifBlank { write.content }
            if (shown.isNotBlank()) Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Radius.control), color = colors.surfaceContainerLowest) {
                DiffText(shown, Modifier.heightIn(max = 240.dp).padding(vertical = 6.dp))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            IdeButton(onClick = onApprove) { Text("Permitir") }
            val always = when {
                command != null && command.github == null -> "Permitir sempre este comando"
                write?.kind in setOf("text", "edit", "directory") -> "Permitir todas as edições"
                else -> null
            }
            if (always != null) IdeOutlinedButton(onClick = onApproveAlways) { Text(always) }
            IdeTextButton(onClick = onReject) { Text("Recusar") }
        }
    }
}

/** Uma pergunta do agente. Quem quiser responder outra coisa escreve-a na caixa de mensagem. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentQuestionCard(question: AgentQuestion, onAnswer: (String) -> Unit, modifier: Modifier = Modifier) {
    var chosen by remember(question) { mutableStateOf(emptySet<String>()) }
    PanelCard(modifier) {
        androidx.compose.material3.Text(question.question, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            question.options.forEach { option ->
                IdeChip(
                    selected = option in chosen,
                    onClick = { if (question.multiple) chosen = if (option in chosen) chosen - option else chosen + option else onAnswer(option) },
                    label = { androidx.compose.material3.Text(option) },
                )
            }
        }
        if (question.multiple) IdeButton(onClick = { onAnswer(question.options.filter { it in chosen }.joinToString("; ")) }, enabled = chosen.isNotEmpty()) { Text("Responder") }
        else Text("Ou escreve a tua resposta em baixo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Mensagens escritas enquanto o agente trabalha: ele lê-as assim que acabar a ação em curso. */
@Composable
fun QueuedMessages(messages: List<String>, onRemove: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        messages.forEachIndexed { index, message ->
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(IdeUiMetrics.Radius.control)).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("A seguir", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                androidx.compose.material3.Text(message, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                androidx.compose.material3.IconButton(onClick = { onRemove(index) }, Modifier.size(36.dp)) { Icon(IdeIcons.close, "Retirar mensagem", Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
            }
        }
    }
}
