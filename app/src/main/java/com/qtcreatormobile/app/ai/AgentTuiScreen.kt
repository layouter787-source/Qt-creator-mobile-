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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qtcreatormobile.app.ide.TerminalShellSession
import com.qtcreatormobile.app.ide.TerminalModifierState
import com.qtcreatormobile.app.ide.IdeUiMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal
import java.io.File

@Composable
fun AgentTuiScreen(
    workspace: File,
    onWorkspaceChanged: () -> Unit = {},
    viewModel: AgentTuiViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var historyExpanded by remember(workspace.absolutePath) { mutableStateOf(false) }
    var nativeSession by remember(workspace.absolutePath) { mutableStateOf<TerminalShellSession?>(null) }
    var nativeLaunch by remember(workspace.absolutePath) { mutableStateOf<AgentInteractiveLaunch?>(null) }
    var nativeOpening by remember(workspace.absolutePath) { mutableStateOf(false) }
    var nativeFinished by remember(workspace.absolutePath) { mutableStateOf(false) }
    val latestNativeFinished by rememberUpdatedState(nativeFinished)
    val latestNativeLaunch by rememberUpdatedState(nativeLaunch)
    val nativeModifiers = remember(nativeSession?.id) { TerminalModifierState() }
    val nativeStatusFlow = remember(nativeSession?.id) {
        nativeSession?.status ?: kotlinx.coroutines.flow.MutableStateFlow(
            com.qtcreatormobile.app.ide.TerminalSessionStatus(running = false),
        )
    }
    val nativeStatus by nativeStatusFlow.collectAsStateWithLifecycle()
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {

    DisposableEffect(nativeSession) {
        val session = nativeSession
        onDispose {
            if (session != null) {
                // Navegar para fora do painel também encerra a PTY e fecha a tarefa,
                // evitando deixar um registo ACTIVE depois de o processo ser terminado.
                if (!latestNativeFinished) {
                    latestNativeLaunch?.let {
                        viewModel.finishInteractiveLaunch(it, session.status.value.exitCode)
                    }
                }
                scope.launch(Dispatchers.IO) { session.close() }
            }
        }
    }

    LaunchedEffect(nativeSession?.id, nativeStatus.running, nativeStatus.exitCode) {
        val launch = nativeLaunch
        if (nativeSession != null && launch != null && !nativeStatus.running &&
            nativeStatus.exitCode != null && !nativeFinished
        ) {
            viewModel.finishInteractiveLaunch(launch, nativeStatus.exitCode)
            onWorkspaceChanged()
            nativeFinished = true
        }
    }

    if (nativeSession != null) {
        val session = nativeSession!!
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    val current = nativeSession
                    if (!nativeFinished) {
                        nativeLaunch?.let { viewModel.finishInteractiveLaunch(it, nativeStatus.exitCode) }
                        nativeFinished = true
                    }
                    nativeSession = null
                    nativeLaunch = null
                    if (current != null) scope.launch(Dispatchers.IO) { current.close() }
                    backDispatcher?.onBackPressed()
                }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        nativeLaunch?.agent?.label ?: "Agente",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("Sessão de terminal", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = {
                        val current = nativeSession
                        if (!nativeFinished) {
                            nativeLaunch?.let {
                                viewModel.finishInteractiveLaunch(it, nativeStatus.exitCode)
                            }
                            nativeFinished = true
                        }
                        nativeSession = null
                        nativeLaunch = null
                        onWorkspaceChanged()
                        if (current != null) scope.launch(Dispatchers.IO) { current.close() }
                    },
                ) { Text("Fechar") }
            }

            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = Color(0xFF111318),
                shape = MaterialTheme.shapes.medium,
            ) {
                Terminal(
                    terminalEmulator = session.emulator,
                    modifier = Modifier.fillMaxSize(),
                    initialFontSize = 10.sp,
                    minFontSize = 6.sp,
                    maxFontSize = 20.sp,
                    backgroundColor = Color(0xFF111318),
                    foregroundColor = Color(0xFFD7DCE5),
                    keyboardEnabled = true,
                    showSoftKeyboard = true,
                    modifierManager = nativeModifiers,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val quickKeys = listOf(
                    "ESC" to byteArrayOf(27),
                    "TAB" to byteArrayOf(9),
                    "CTRL+C" to byteArrayOf(3),
                    "CTRL+D" to byteArrayOf(4),
                    "CTRL+L" to byteArrayOf(12),
                    "↑" to "\u001B[A".toByteArray(),
                    "↓" to "\u001B[B".toByteArray(),
                    "←" to "\u001B[D".toByteArray(),
                    "→" to "\u001B[C".toByteArray(),
                    "PGUP" to "\u001B[5~".toByteArray(),
                    "PGDN" to "\u001B[6~".toByteArray(),
                )
                quickKeys.forEach { (label, bytes) ->
                    OutlinedButton(
                        onClick = { session.sendControlBytes(bytes) },
                        enabled = nativeStatus.running,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (nativeStatus.running) "PTY ativo · comandos e permissões geridos pelo agente"
                    else "Processo terminado · código " + (nativeStatus.exitCode ?: "indisponível"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (!nativeStatus.running) {
                    OutlinedButton(onClick = {
                        val current = nativeSession
                        if (!nativeFinished) {
                            nativeLaunch?.let {
                                viewModel.finishInteractiveLaunch(it, nativeStatus.exitCode)
                            }
                            nativeFinished = true
                        }
                        nativeSession = null
                        nativeLaunch = null
                        if (current != null) scope.launch(Dispatchers.IO) { current.close() }
                    }) { Text("Voltar") }
                }
            }
        }
    } else if (nativeOpening) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(10.dp))
            Text("A iniciar a TUI nativa…", style = MaterialTheme.typography.bodySmall)
        }
    } else {
    LaunchedEffect(workspace.absolutePath) {
        viewModel.refreshProviders()
        viewModel.refreshTaskHistory(workspace)
    }
    LaunchedEffect(state.lines.lastOrNull()?.id) {
        if (state.lines.isNotEmpty()) listState.animateScrollToItem(state.lines.lastIndex)
    }
    LaunchedEffect(state.running) {
        if (!state.running && state.lastExitCode != null) onWorkspaceChanged()
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { backDispatcher?.onBackPressed() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar ao editor")
            }
            Column(Modifier.weight(1f)) {
                Text("AMATCH AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(workspace.name.ifBlank { "Workspace" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = viewModel::refreshProviders) { Text("Verificar") }
                Spacer(Modifier.width(5.dp))
                OutlinedButton(
                    enabled = !state.running && (
                        if (state.autoMode) state.providers.any { it.available && it.authenticated == true }
                        else state.selectedExecutable?.available == true
                    ),
                    onClick = {
                        val needsLogin = !state.autoMode &&
                            state.selectedExecutable?.authenticated != true
                        val launch = if (needsLogin) {
                            viewModel.createLoginLaunch(workspace)
                        } else {
                            viewModel.createInteractiveLaunch(workspace)
                        } ?: return@OutlinedButton
                        nativeLaunch = launch
                        nativeFinished = false
                        nativeOpening = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    TerminalShellSession.create(context, workspace, extraEnvironment = launch.environment)
                                }
                            }.onSuccess { session ->
                                nativeSession = session
                                val command = launch.invocation.command.joinToString(" ") { value ->
                                    "'" + value.replace("'", "'\\''") + "'"
                                }
                                session.sendControlBytes(("exec " + command + "\n").toByteArray(Charsets.UTF_8))
                                nativeOpening = false
                            }.onFailure { error ->
                                viewModel.finishInteractiveLaunch(launch, null)
                                nativeLaunch = null
                                nativeFinished = false
                                nativeOpening = false
                                viewModel.reportInteractiveLaunchError(
                                    error.message ?: error.javaClass.simpleName,
                                )
                            }
                        }
                    },
                ) {
                    Text(
                        if (!state.autoMode && state.selectedExecutable?.authenticated != true) "Entrar"
                        else "TUI nativa",
                    )
                }
            }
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

        if (state.selectedAgentId == ExternalAgent.CLAUDE_CODE.id) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                OutlinedButton(
                    enabled = !state.claudeInstallInProgress,
                    onClick = viewModel::installClaudeCodeRuntime,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.claudeInstallInProgress) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(16.dp).height(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (state.claudeInstallInProgress) "A instalar/atualizar Claude Code…" else if (selected?.available == true) "Atualizar Claude Code" else "Instalar Claude Code para Android · ARM64")
                }
                if (state.claudeInstallStatus.isNotBlank()) {
                    Text(
                        state.claudeInstallStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "Instala o CLI oficial ARM64, o runtime musl e ferramentas locais (Bash, Git, Node/npm, SSH, Python e utilitários) para shell, MCP e tarefas de desenvolvimento. A atualização é gerida aqui porque o updater do CLI não pode substituir o binário musl por uma versão glibc.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.error?.let { error ->
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sessão de trabalho", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                if (state.startNewTask) "Nova preparada"
                else state.taskId?.take(8)?.let { "#" + it } ?: "Nova tarefa",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = viewModel::toggleNewTask,
                enabled = !state.running,
            ) {
                Text(if (state.startNewTask) "Cancelar" else "Nova tarefa")
            }
            Box {
                TextButton(
                    onClick = { historyExpanded = true },
                    enabled = !state.running && state.taskHistory.isNotEmpty(),
                ) { Text("Histórico (" + state.taskHistory.size + ")") }
                DropdownMenu(
                    expanded = historyExpanded,
                    onDismissRequest = { historyExpanded = false },
                ) {
                    state.taskHistory.forEach { task ->
                        DropdownMenuItem(
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(task.title, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        task.activeAgent.ifBlank { "Agente não registado" } + " · " + task.status,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                historyExpanded = false
                                viewModel.restoreTask(workspace, task.id)
                            },
                        )
                    }
                }
            }
        }
        if (state.startNewTask) {
            Text(
                "A próxima instrução vai iniciar uma tarefa independente. As tarefas anteriores ficam guardadas no histórico.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            state.taskTitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
        }

        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            if (state.lines.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "Como posso ajudar no teu projeto?\n\nEscolhe um agente e escreve uma tarefa. O agente pode analisar e trabalhar no workspace.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.lines, key = { it.id }) { line ->
                        val isUser = line.stream == "USER"
                        val bubbleColor = when (line.stream) {
                            "USER" -> MaterialTheme.colorScheme.primaryContainer
                            "ERR" -> MaterialTheme.colorScheme.errorContainer
                            "SYSTEM" -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                        val textColor = when (line.stream) {
                            "USER" -> MaterialTheme.colorScheme.onPrimaryContainer
                            "ERR" -> MaterialTheme.colorScheme.onErrorContainer
                            "SYSTEM" -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                        ) {
                            Surface(
                                modifier = Modifier.widthIn(max = 320.dp),
                                color = bubbleColor,
                                shape = RoundedCornerShape(18.dp),
                            ) {
                                Text(
                                    line.text,
                                    color = textColor,
                                    style = MaterialTheme.typography.bodyMedium,
                                    lineHeight = 20.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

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

        val agentReady = if (state.autoMode) {
            state.providers.any { it.available && it.authenticated == true }
        } else {
            selected?.available == true && selected.authenticated == true
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = viewModel::setInput,
                    modifier = Modifier.weight(1f),
                    minLines = 1,
                    maxLines = 4,
                    placeholder = { Text("Mensagem para o agente…") },
                    enabled = !state.running,
                    shape = RoundedCornerShape(24.dp),
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = { viewModel.send(workspace) },
                    enabled = !state.running && state.input.isNotBlank() && agentReady,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Enviar mensagem")
                }
            }
        }
    }
    }
    }
}
