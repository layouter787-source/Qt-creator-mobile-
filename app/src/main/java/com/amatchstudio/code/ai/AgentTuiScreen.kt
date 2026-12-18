package com.amatchstudio.code.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.amatchstudio.code.ide.TerminalShellSession
import com.amatchstudio.code.ide.TerminalModifierState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal
import java.io.File

@Composable
fun AgentTuiScreen(
    workspace: File,
    onWorkspaceChanged: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: AgentTuiViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var historyExpanded by remember(workspace.absolutePath) { mutableStateOf(false) }
    var showAgentSetupGuide by remember { mutableStateOf(false) }
    var nativeSession by remember(workspace.absolutePath) { mutableStateOf<TerminalShellSession?>(null) }
    var nativeLaunch by remember(workspace.absolutePath) { mutableStateOf<AgentInteractiveLaunch?>(null) }
    var nativeOpening by remember(workspace.absolutePath) { mutableStateOf(false) }
    var nativeFinished by remember(workspace.absolutePath) { mutableStateOf(false) }
    val latestNativeFinished by rememberUpdatedState(nativeFinished)
    val latestNativeLaunch by rememberUpdatedState(nativeLaunch)
    val nativeModifiers = remember(nativeSession?.id) { TerminalModifierState() }
    val nativeStatusFlow = remember(nativeSession?.id) {
        nativeSession?.status ?: kotlinx.coroutines.flow.MutableStateFlow(
            com.amatchstudio.code.ide.TerminalSessionStatus(running = false),
        )
    }
    val nativeStatus by nativeStatusFlow.collectAsStateWithLifecycle()

    if (showAgentSetupGuide) {
        AgentSetupGuideDialog(onDismiss = { showAgentSetupGuide = false })
    }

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
            modifier = modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        nativeLaunch?.agent?.label ?: "Agente",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "TUI original · PTY · " + workspace.absolutePath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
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
            modifier = modifier.fillMaxSize(),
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
        modifier = modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Agentes de programação", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(workspace.absolutePath, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = viewModel::refreshProviders) { Text("Verificar") }
                Spacer(Modifier.width(5.dp))
                OutlinedButton(
                    enabled = !state.running && (
                        if (state.autoMode) state.providers.any { it.readyToRun && it.authenticated == true }
                        else state.selectedExecutable?.readyToRun == true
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
                                !provider.available -> "Não instalado"
                                provider.compatible == false -> "Incompatível"
                                provider.compatible == null -> "A verificar"
                                provider.authenticated == true -> "Autenticado"
                                provider.authenticated == false -> "Sem login"
                                else -> "Login não verificado"
                            }
                            Text(
                                status,
                                fontSize = 8.sp,
                                color = if (provider.readyToRun && provider.authenticated == true) Color(0xFF64B98A) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
        if (state.autoMode) {
            Text(
                "Auto classifica a tarefa e escolhe entre os CLIs autenticados segundo as regras locais do amatch; não usa um serviço de routing externo.",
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
        TextButton(
            onClick = { showAgentSetupGuide = true },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Instalação e compatibilidade") }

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
                    "Prepara o pacote oficial do CLI com o runtime ARM64 específico do AMATCH (musl) e ferramentas locais. " +
                        "Este caminho é uma adaptação para Android, não uma plataforma oficialmente suportada pela Anthropic. " +
                        "A atualização é gerida aqui para preservar o runtime validado.",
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
            state.providers.any { it.readyToRun && it.authenticated == true }
        } else {
            selected?.readyToRun == true && selected.authenticated == true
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
}

@Composable
private fun AgentSetupGuideDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Agentes externos no Android") },
        text = {
            Column(
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "O painel separa três verificações: encontrado (ficheiro executável no PATH ou na pasta privada), " +
                        "compatível (o comando --version iniciou neste dispositivo) e autenticado (o CLI confirmou a sessão). " +
                        "A verificação de versão confirma o arranque básico; não garante todas as funções do fornecedor.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Codex", style = MaterialTheme.typography.titleSmall)
                Text(
                    "O instalador oficial documenta macOS/Linux e Windows. Node/npm é uma alternativa oficial em sistemas " +
                        "compatíveis: npm install -g @openai/codex@latest. No primeiro arranque, use codex e entre com ChatGPT. " +
                        "Termux/Android não é uma plataforma oficialmente listada; o AMATCH só permite executar o binário se --version passar.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Claude Code", style = MaterialTheme.typography.titleSmall)
                Text(
                    "O fornecedor lista macOS, Windows e distribuições Linux, não Android. Neste app existe uma preparação " +
                        "ARM64 específica do AMATCH; ela é uma adaptação para Android e só fica disponível depois de validar " +
                        "claude --version. Para entrar, abra a TUI e use /login.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Google Antigravity", style = MaterialTheme.typography.titleSmall)
                Text(
                    "O CLI oficial agy lista macOS, Linux com glibc e Googlebook. Android usa Bionic, portanto um executável " +
                        "Linux encontrado no PATH pode ser incompatível. A autenticação oficial usa agy login; o estado é " +
                        "consultado por agy login --status. Para acesso móvel, consulte a opção web oficial.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Se um agente aparecer como incompatível, atualize a lista, confirme o executável no ambiente correto e " +
                        "consulte os requisitos oficiais. A IDE não instala Codex nem Antigravity silenciosamente.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { uriHandler.openUri("https://developers.openai.com/codex/cli") }) {
                    Text("Documentação oficial do Codex")
                }
                TextButton(onClick = { uriHandler.openUri("https://code.claude.com/docs/en/setup") }) {
                    Text("Documentação oficial do Claude Code")
                }
                TextButton(onClick = { uriHandler.openUri("https://antigravity.google/docs/getting-started/?tab=cli") }) {
                    Text("Documentação oficial do Antigravity")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}
