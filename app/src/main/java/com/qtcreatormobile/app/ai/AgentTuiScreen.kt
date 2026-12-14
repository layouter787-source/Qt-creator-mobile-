package com.qtcreatormobile.app.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

@Composable
fun AgentTuiScreen(
    workspace: File,
    onWorkspaceChanged: () -> Unit = {},
    viewModel: AgentTuiViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(workspace.absolutePath) { viewModel.refreshProviders() }
    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) listState.animateScrollToItem(state.lines.lastIndex)
    }
    LaunchedEffect(state.running) {
        if (!state.running && state.lastExitCode != null) onWorkspaceChanged()
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Agentes de programação", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(workspace.absolutePath, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            OutlinedButton(onClick = viewModel::refreshProviders) { Text("Verificar") }
        }

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = state.autoMode,
                onClick = { viewModel.setAutoMode(!state.autoMode) },
                label = { Text("Auto") },
            )
            state.providers.forEach { provider ->
                FilterChip(
                    selected = !state.autoMode && state.selectedAgentId == provider.agent.id,
                    onClick = { viewModel.selectAgent(provider.agent.id) },
                    label = {
                        Column {
                            Text(provider.agent.label, fontSize = 11.sp)
                            val status = when {
                                !provider.available -> "Indisponível"
                                provider.authenticated == true -> "Autenticado"
                                provider.authenticated == false -> "Sem login"
                                else -> "A verificar"
                            }
                            Text(
                                status,
                                fontSize = 8.sp,
                                color = if (provider.authenticated == true) Color(0xFF64B98A) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
        if (state.autoMode) {
            Text(
                "Auto classifica a tarefa e escolhe entre os CLIs autenticados segundo as regras locais do QTCM; não usa um serviço de routing externo.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val selected = state.selectedExecutable
        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(selected?.agent?.label ?: "Agente", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(selected?.detail ?: "Estado não disponível.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                selected?.executable?.let { Text(it.absolutePath, fontFamily = FontFamily.Monospace, fontSize = 9.sp) }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sessão de trabalho", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(state.taskId?.take(8)?.let { "#" + it } ?: "Nova tarefa", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.taskTitle?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }

        Surface(modifier = Modifier.weight(1f).fillMaxWidth(), color = Color(0xFF101318), shape = RoundedCornerShape(10.dp)) {
            if (state.lines.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "Seleciona um agente disponível e descreve a tarefa.\n\nO registo de continuidade permite transferir o estado do trabalho entre fornecedores.",
                        color = Color(0xFF9AA4B2), fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    )
                }
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
                    items(state.lines, key = { it.id }) { line ->
                        val color = when (line.stream) {
                            "USER" -> Color(0xFF8FC7FF)
                            "ERR" -> Color(0xFFFF8585)
                            "SYSTEM" -> Color(0xFF8ED6A5)
                            else -> Color(0xFFD1D7E0)
                        }
                        Text(
                            line.text, color = color, fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp, lineHeight = 15.sp,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }

        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.running) {
                CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp)
                Text(state.status, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = viewModel::stop) { Text("Parar") }
            } else {
                Text(state.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                state.lastExitCode?.let { Text("Exit " + it, fontFamily = FontFamily.Monospace, fontSize = 10.sp) }
            }
        }

        OutlinedTextField(
            value = state.input,
            onValueChange = viewModel::setInput,
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            placeholder = { Text("Descreve a tarefa para o agente…") },
            enabled = !state.running,
        )
        val agentReady = if (state.autoMode) {
            state.providers.any { it.available && it.authenticated == true }
        } else {
            selected?.available == true && selected.authenticated != false
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.running && state.input.isNotBlank() && agentReady,
            onClick = { viewModel.send(workspace) },
        ) {
            Text(if (state.running) "A executar…" else "Enviar tarefa ao agente")
        }
    }
}
