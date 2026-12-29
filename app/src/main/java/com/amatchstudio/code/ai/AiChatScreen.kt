package com.amatchstudio.code.ai

import androidx.compose.ui.text.style.TextAlign
import com.amatchstudio.code.aiclient.EndpointPolicy
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.ide.IdeAlertDialog
import com.amatchstudio.code.ide.DialogConfirmButton
import com.amatchstudio.code.ide.DialogDismissButton
import com.amatchstudio.code.ide.IdeTextField
import com.amatchstudio.code.ide.IdeChip
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.amatchstudio.code.ide.IdeButton
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.ide.IdeOutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.ide.IdeTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amatchstudio.code.aiclient.ApiFormat
import com.amatchstudio.code.aiclient.ChatMessage
import com.amatchstudio.code.aiclient.MarkdownBlocks
import com.amatchstudio.code.aiclient.MessageBlock
import com.amatchstudio.code.aiclient.ProviderConfig
import com.amatchstudio.code.aiclient.ProviderPresets
import com.amatchstudio.code.ide.copyToClipboard
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.highlightedCode
import java.util.UUID
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tela cheia do assistente de IA. Os callbacks ligam as respostas ao editor. */
@Composable
fun AiChatScreen(
    viewModel: AiViewModel,
    fileName: String?,
    fileText: () -> String?,
    projectRoot: File? = null,
    onWorkspaceChanged: () -> Unit = {},
    onBuildProject: suspend (String) -> String = { "Build indisponível." },
    onOpenFile: (File) -> Unit = {},
    onInsert: (String) -> Unit,
    onReplaceFile: (String) -> Unit,
    onClose: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(projectRoot?.absolutePath ?: "global-terminal") {
        viewModel.openProject(projectRoot)
    }
    var showTerminalAgents by remember { mutableStateOf(false) }
    var pendingEditorAction by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    var showProviders by remember { mutableStateOf(false) }
    var showWebSearchConfig by remember { mutableStateOf(false) }
    var webSearchKeyInput by remember { mutableStateOf("") }
    var showSkills by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var orchestratorEnabled by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var documentAttachment by remember { mutableStateOf<ExtractedDocument?>(null) }
    var documentLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            documentLoading = true
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val name = context.contentResolver.query(
                            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "documento"
                        DocumentTextExtractor.extract(context, uri, name)
                    }
                }
                documentLoading = false
                result.onSuccess { extracted ->
                    documentAttachment = extracted
                    viewModel.setIncludeFile(true)
                    Toast.makeText(
                        context,
                        "Documento extraído localmente: ${extracted.format} · ${extracted.text.length} caracteres" +
                            if (extracted.truncated) " · texto limitado" else "",
                        Toast.LENGTH_LONG,
                    ).show()
                }.onFailure { error ->
                    Toast.makeText(
                        context,
                        "Não foi possível analisar o documento: ${error.message ?: error.javaClass.simpleName}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }
    // A conversa acompanha o fim enquanto a pessoa não a puxar para cima.
    var follow by remember { mutableStateOf(true) }
    val sendMessage: (String) -> Unit = { rawText ->
        val clean = rawText.trim()
        if (clean.isNotEmpty() && state.providers.isNotEmpty()) {
            follow = true
            input = ""
            viewModel.send(
                clean,
                documentAttachment?.name ?: fileName,
                documentAttachment?.text ?: fileText(),
                projectRoot,
                onBuildProject,
                orchestratorEnabled = orchestratorEnabled,
                openFile = onOpenFile,
            )
        }
    }
    val listState = rememberLazyListState()
    var previousSendState by remember { mutableStateOf(false) }
    LaunchedEffect(state.sending) {
        if (previousSendState && !state.sending) onWorkspaceChanged()
        previousSendState = state.sending
    }

    LaunchedEffect(state.draft) {
        state.draft?.let { draft -> input = listOf(draft, input).filter { it.isNotBlank() }.joinToString("\n\n"); viewModel.takeDraft() }
    }

    BackHandler(enabled = showHistory) { showHistory = false }

    if (showProviders) {
        BackHandler { showProviders = false }
        AiProvidersScreen(state = state, viewModel = viewModel, onBack = { showProviders = false })
        return
    }
    if (showSkills) {
        BackHandler { showSkills = false }
        AgentSkillsScreen(onBack = { showSkills = false })
        return
    }
    if (showTerminalAgents) {
        BackHandler { showTerminalAgents = false }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { showTerminalAgents = false }) {
                    Icon(IdeIcons.arrowBack, contentDescription = "Voltar ao chat", tint = MaterialTheme.colorScheme.onSurface)
                }
                Text("Agentes do terminal", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("PTY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (projectRoot != null) {
                AgentTuiScreen(
                    workspace = projectRoot,
                    onWorkspaceChanged = onWorkspaceChanged,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Text("Abre um projeto para ligar os agentes ao workspace.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }.collect { (moving, more) -> if (moving) follow = !more }
    }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val deciding = state.pendingWrite != null || state.pendingTerminalCommand != null
    LaunchedEffect(deciding) { if (deciding) keyboard?.hide() }
    val last = state.messages.lastOrNull()
    LaunchedEffect(state.messages.size, last?.text?.length, last?.steps, state.tasks, state.pendingWrite, state.pendingTerminalCommand, state.pendingQuestion) {
        if (follow && state.messages.isNotEmpty()) {
            listState.scrollToItem(state.messages.lastIndex, 1_000_000)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onClose, modifier = Modifier.size(IdeUiMetrics.Layout.workspaceToolbarButton)) {
                    Icon(IdeIcons.arrowBack, contentDescription = "Voltar ao editor", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                }
                Icon(IdeIcons.aiAssistant, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text("IA", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    state.active?.let {
                        Text(it.model.ifBlank { it.name }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = { showHistory = true }, modifier = Modifier.size(IdeUiMetrics.Layout.workspaceToolbarButton)) {
                    Icon(IdeIcons.list, contentDescription = "Conversas", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                }
                IconButton(onClick = { viewModel.clearChat() }, modifier = Modifier.size(IdeUiMetrics.Layout.workspaceToolbarButton)) {
                    Icon(IdeIcons.add, contentDescription = "Nova conversa", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (state.providers.isEmpty()) {
                    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Conecte uma IA", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Usa os provedores API já configurados, incluindo OpenAI, Anthropic, OpenRouter, NVIDIA, xAI, DeepSeek ou gateways compatíveis. Sua chave fica cifrada no aparelho.",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        IdeButton(onClick = { showProviders = true }) { Text("Configurar provedor") }
                    }
                } else if (state.messages.isEmpty()) {
                    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Pergunta sobre o teu código", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "O agente pode explorar a árvore do projeto, procurar e ler ficheiros quando necessário, e propor alterações para aprovação. Nos blocos de código pode copiar ou inserir no editor.",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(IdeUiMetrics.Chat.sidePadding), verticalArrangement = Arrangement.spacedBy(IdeUiMetrics.Chat.messageGap)) {
                        itemsIndexed(state.messages, key = { _, m -> m.id }) { _, message ->
                            MessageBubble(
                                message = message,
                                streaming = state.sending && message.role == ChatMessage.ASSISTANT && message.id == state.messages.lastOrNull()?.id,
                                onInsert = { code -> pendingEditorAction = Triple("Inserir código no editor", code) { onInsert(code) } },
                                onReplaceFile = { code -> pendingEditorAction = Triple("Substituir o ficheiro atual", code) { onReplaceFile(code) } },
                                hasFile = fileName != null,
                                working = state.sending,
                                onQdlTurn = sendMessage,
                                findFile = { path -> projectRoot?.let { root -> AgentTools.projectFile(root, path) } },
                                onQdlFile = { path -> projectRoot?.let { root -> AgentTools.projectFile(root, path)?.let(onOpenFile) } },
                                onQdlState = { block, values -> viewModel.saveUiState(message.id, block, values) },
                                onQdlCopy = { value -> copyToClipboard(context, "conteúdo", value) },
                                onQdlInsert = { code -> pendingEditorAction = Triple("Inserir conteúdo no editor", code) { onInsert(code) } },
                            )
                        }
                    }
                }
            }

            if (state.routingStatus != null) {
                Text(
                    "Rota automática: " + state.routingStatus.orEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            val panel = Modifier.padding(horizontal = 12.dp).padding(top = 6.dp)
            if (state.pendingQuestion == null && state.pendingWrite == null && state.pendingTerminalCommand == null) {
                AgentTaskCard(state.tasks, state.agentStatus, state.sending, state.turnStartedAt, onContinue = if (state.mode == AgentMode.PLAN) null else ({ sendMessage(tr("Continua as tarefas que faltam.")) }), modifier = panel)
            } else if (state.tasks.isNotEmpty()) {
                AgentTaskCard(state.tasks, null, state.sending, state.turnStartedAt, onContinue = {}, modifier = panel, compact = true)
            }
            // Um diff grande nunca empurra a caixa de mensagem para fora do ecrã.
            val typing = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
            val visible = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() - typing.toDp() }
            Column(Modifier.heightIn(max = visible * 0.5f).verticalScroll(rememberScrollState())) {
                state.pendingQuestion?.let { AgentQuestionCard(it, viewModel::answerQuestion, panel) }
                if (state.pendingWrite != null || state.pendingTerminalCommand != null) AgentApprovalCard(
                    state.pendingWrite, state.pendingTerminalCommand,
                    onApprove = { if (state.pendingWrite != null) viewModel.approveWorkspaceWrite(onWorkspaceChanged) else viewModel.approveTerminalCommand(onComplete = onWorkspaceChanged) },
                    onApproveAlways = {
                        if (state.pendingWrite != null) { viewModel.setMode(AgentMode.EDITS); viewModel.approveWorkspaceWrite(onWorkspaceChanged) }
                        else viewModel.approveTerminalCommand(always = true, onComplete = onWorkspaceChanged)
                    },
                    onReject = { if (state.pendingWrite != null) viewModel.rejectWorkspaceWrite() else viewModel.rejectTerminalCommand() },
                    modifier = panel,
                )
            }
            if (state.mode == AgentMode.PLAN && !state.sending && state.pendingQuestion == null && last?.role == ChatMessage.ASSISTANT && last.text.isNotBlank()) {
                IdeButton(onClick = { viewModel.setMode(AgentMode.ASK); sendMessage(tr("Executa o plano.")) }, modifier = panel) { Text("Executar o plano") }
            }
            if (state.queued.isNotEmpty()) QueuedMessages(state.queued, viewModel::removeQueued, panel)

            state.error?.let { error ->
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(IdeUiMetrics.Radius.card)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(error, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    IconButton(onClick = viewModel::dismissError) { Icon(IdeIcons.close, contentDescription = "Fechar aviso") }
                }
            }

            documentAttachment?.let { document ->
                Row(panel.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(IdeIcons.attach, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(document.name, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { documentAttachment = null }, Modifier.size(32.dp)) { Icon(IdeIcons.close, "Remover documento", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            ChatComposer(
                readInput = { input }, onInput = { input = it },
                working = state.sending, enabled = state.providers.isNotEmpty(),
                mode = state.mode, onMode = viewModel::setMode,
                placeholder = when {
                    state.pendingQuestion != null -> "Escreve outra resposta"
                    state.sending -> "Junta algo enquanto trabalha"
                    else -> "Pede, pergunta ou dita"
                },
                onSend = sendMessage, onStop = viewModel::stop,
                plusMenu = { dismiss ->
                            DropdownMenuItem(
                                text = { Text("Nova conversa") },
                                onClick = { dismiss(); viewModel.clearChat(); input = ""; documentAttachment = null },
                            )
                            DropdownMenuItem(
                                text = { Text(if (documentAttachment == null) "Anexar documento" else "Trocar documento") },
                                enabled = !documentLoading,
                                onClick = { dismiss(); documentPicker.launch(arrayOf("*/*")) },
                            )
                            if (documentAttachment != null) {
                                DropdownMenuItem(
                                    text = { Text("Remover documento") },
                                    onClick = { dismiss(); documentAttachment = null },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (state.includeWorkspace) "Desativar acesso ao projeto" else "Permitir acesso ao projeto") },
                                enabled = projectRoot != null,
                                onClick = { dismiss(); viewModel.setIncludeWorkspace(!state.includeWorkspace) },
                            )
                            DropdownMenuItem(
                                text = { Text(if (state.includeFile) "Não incluir ficheiro atual" else "Incluir ficheiro atual") },
                                enabled = fileName != null || documentAttachment != null,
                                onClick = { dismiss(); viewModel.setIncludeFile(!state.includeFile) },
                            )
                            DropdownMenuItem(
                                text = { Text(if (orchestratorEnabled) "Desativar modo Auto" else "Ativar modo Auto") },
                                enabled = LocalAgentOrchestrator.isApiAvailable(state.providers),
                                onClick = { dismiss(); orchestratorEnabled = !orchestratorEnabled },
                            )
                            DropdownMenuItem(text = { Text("Provedores de IA") }, onClick = { dismiss(); showProviders = true })
                            DropdownMenuItem(
                                text = { Text(if (state.webSearchConfigured) "Pesquisa Web · Brave configurado" else "Configurar pesquisa Web") },
                                onClick = { dismiss(); webSearchKeyInput = ""; showWebSearchConfig = true },
                            )
                            DropdownMenuItem(text = { Text("Agentes do terminal") }, onClick = { dismiss(); showTerminalAgents = true })
                            DropdownMenuItem(text = { Text("Skills do agente") }, onClick = { dismiss(); showSkills = true })
                },
                modifier = Modifier.padding(12.dp),
            )
        }
        if (showHistory) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)).clickable { showHistory = false })
            Surface(
                modifier = Modifier.align(Alignment.TopStart).fillMaxHeight().width(292.dp).statusBarsPadding().navigationBarsPadding(),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp,
                shape = RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp),
            ) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("AMATCH STUDIO CODE", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text(projectRoot?.name ?: "Terminal global", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Surface(Modifier.fillMaxWidth().clickable { viewModel.clearChat(); showHistory = false }, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(IdeUiMetrics.Radius.card)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(IdeIcons.add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(10.dp)); Text("Nova conversa", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Surface(Modifier.fillMaxWidth().clickable { showHistory = false; showProviders = true }, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(IdeUiMetrics.Radius.card)) {
                        Text("Modelos e provedores", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurface)
                    }
                    Surface(Modifier.fillMaxWidth().clickable { showHistory = false; showSkills = true }, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(IdeUiMetrics.Radius.card)) {
                        Text("Skills do agente", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurface)
                    }
                    Text("Histórico deste projeto", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    when {
                        state.conversationsLoading -> Text("A carregar conversas…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        state.conversations.isEmpty() -> Text("As conversas guardadas vão aparecer aqui.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.conversations, key = { it.id }) { conversation ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (conversation.id == state.conversationId) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(
                                            modifier = Modifier.weight(1f).clickable {
                                                viewModel.openConversation(conversation.id)
                                                showHistory = false
                                            }.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Text(conversation.title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                                            Text("${conversation.messageCount} mensagens", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                                        }
                                        IconButton(onClick = { viewModel.deleteConversation(conversation.id) }) {
                                            Icon(IdeIcons.delete, contentDescription = "Apagar conversa guardada", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    pendingEditorAction?.let { pending ->
        IdeAlertDialog(
            onDismissRequest = { pendingEditorAction = null },
            title = { Text(pending.first) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Revê o conteúdo antes de alterar o documento aberto. Nada será escrito até confirmares.", style = MaterialTheme.typography.bodySmall)
                    if (pending.second.isNotBlank()) {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(IdeUiMetrics.Radius.control)) {
                            Text(
                                pending.second.take(1800),
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                maxLines = 14,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                DialogConfirmButton(onClick = { pending.third(); pendingEditorAction = null }) { Text("Confirmar") }
            },
            dismissButton = { DialogDismissButton(onClick = { pendingEditorAction = null }) { Text("Cancelar") } },
        )
    }

    if (showWebSearchConfig) {
        IdeAlertDialog(
            onDismissRequest = { showWebSearchConfig = false },
            title = { Text("Pesquisa Web") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "A pesquisa nativa OpenAI, Anthropic ou xAI é usada quando o fornecedor ativo a suporta. Para OpenRouter, NVIDIA, DeepSeek e outros gateways, podes configurar Brave Search. A chave fica cifrada no Android Keystore.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    IdeTextField(
                        value = webSearchKeyInput,
                        onValueChange = { webSearchKeyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Chave Brave Search API") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    Text(
                        if (state.webSearchConfigured) "Já existe uma chave guardada. Deixa o campo vazio para manter a atual ou usa Remover para apagá-la."
                        else "A chave é independente da chave do modelo de chat.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                DialogConfirmButton(
                    enabled = webSearchKeyInput.isNotBlank(),
                    onClick = {
                        viewModel.saveBraveSearchApiKey(webSearchKeyInput)
                        webSearchKeyInput = ""
                        showWebSearchConfig = false
                    },
                ) { Text("Guardar chave") }
            },
            dismissButton = {
                Row {
                    if (state.webSearchConfigured) {
                        DialogDismissButton(onClick = {
                            viewModel.saveBraveSearchApiKey("")
                            webSearchKeyInput = ""
                            showWebSearchConfig = false
                        }) { Text("Remover chave") }
                    }
                    DialogDismissButton(onClick = { showWebSearchConfig = false; webSearchKeyInput = "" }) { Text("Cancelar") }
                }
            },
        )
    }
}

@Composable
private fun MessageBubble(
    message: UiMessage,
    streaming: Boolean,
    onInsert: (String) -> Unit,
    onReplaceFile: (String) -> Unit,
    hasFile: Boolean,
    working: Boolean,
    onQdlFile: (String) -> Unit,
    findFile: (String) -> File?,
    onQdlState: (Int, Map<String, Any?>) -> Unit,
    onQdlTurn: (String) -> Unit,
    onQdlCopy: (String) -> Unit,
    onQdlInsert: (String) -> Unit,
) {
    val mine = message.role == ChatMessage.USER
    val context = LocalContext.current
    val segments = remember(message.id, message.text, mine) { if (mine) emptyList() else AiUiPayloadParser.segments(message.text) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Surface(
            shape = if (mine) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else RoundedCornerShape(0.dp),
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            modifier = if (mine) Modifier.widthIn(max = IdeUiMetrics.Chat.bubbleMaxWidth) else Modifier.fillMaxWidth(),
        ) {
            Column(modifier = if (mine) Modifier.padding(horizontal = 14.dp, vertical = 10.dp) else Modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mine) {
                    message.attachments.forEach { attachment ->
                        Text(
                            "Anexo · ${attachment.name}" + if (attachment.kind == "file") "" else " · ${attachment.kind}",
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    SelectionContainer { com.amatchstudio.code.i18n.RawText(message.text, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyLarge) }
                } else {
                    // Texto e interfaces aparecem pela ordem em que o modelo os escreveu.
                    var uiIndex = 0
                    segments.forEach { segment ->
                        MarkdownBlocks.split(segment.text).forEach { block ->
                            when (block) {
                                is MessageBlock.Text -> SelectionContainer { MarkdownText(block.text) }
                                is MessageBlock.Code -> CodeBlock(block, hasFile, streaming, onCopy = { copyToClipboard(context, "código", block.code) }, onInsert = onInsert, onReplace = onReplaceFile)
                            }
                        }
                        if (segment.components.isNotEmpty()) AiStructuredContent(segment.components, onInsert, onCopy = { value -> copyToClipboard(context, "conteúdo", value) })
                        segment.qdlContent.forEach { block ->
                            val index = uiIndex++
                            AiQdlContent(
                                sessionKey = message.id * 100L + index,
                                source = block.source,
                                complete = block.complete || !streaming,
                                saved = remember(message.id, index) { AiUiPayloadParser.savedState(message.uiState, index) },
                                onState = { values -> onQdlState(index, values) },
                                onIssueNewTurn = onQdlTurn,
                                onCopy = onQdlCopy,
                                onInsert = onQdlInsert,
                                onOpenFile = onQdlFile,
                                findFile = findFile,
                            )
                        }
                    }
                    if (message.steps.isNotEmpty()) AgentStepList(message.steps)
                }
            }
        }
        // Os botões ficam só no fim da resposta, não entre cada passo do trabalho.
        if (!mine && message.text.isNotBlank() && message.steps.isEmpty() && !streaming) {
            var feedback by remember(message.id) { mutableIntStateOf(0) }
            Row(modifier = Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { copyToClipboard(context, "resposta", message.text) }, modifier = Modifier.size(32.dp)) {
                    Icon(IdeIcons.copy, contentDescription = "Copiar resposta", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = { feedback = if (feedback == 1) 0 else 1 }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.thumbUp, contentDescription = "Marcar como útil", tint = if (feedback == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = { feedback = if (feedback == -1) 0 else -1 }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.thumbDown, contentDescription = "Marcar como não útil", tint = if (feedback == -1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message.text) }
                    context.startActivity(Intent.createChooser(send, tr("Partilhar resposta")))
                }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.share, contentDescription = "Partilhar resposta", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(block: MessageBlock.Code, hasFile: Boolean, streaming: Boolean, onCopy: () -> Unit, onInsert: (String) -> Unit, onReplace: (String) -> Unit) {
    var expanded by remember(block.code) { mutableStateOf(false) }
    val lines = remember(block.code) { block.code.split("\n") }
    val numbered = remember(block.code) {
        lines.mapIndexed { index, line -> "${(index + 1).toString().padStart(lines.size.toString().length, ' ')}  $line" }.joinToString("\n")
    }
    val context = LocalContext.current
    val highlighted = remember(context, block.language, numbered, streaming) {
        if (streaming) androidx.compose.ui.text.AnnotatedString(numbered)
        else highlightedCode(block.language, numbered)
    }
    Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.medium), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 12.dp)) {
                Text(block.language.ifBlank { "código" } + " · ${lines.size} linhas", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                if (lines.size > 14) IdeTextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Recolher" else "Expandir") }
                IdeTextButton(onClick = onCopy) { Text("Copiar") }
                if (hasFile) {
                    IdeTextButton(onClick = { onInsert(block.code) }) { Text("Inserir") }
                    IdeTextButton(onClick = { onReplace(block.code) }) { Text("Substituir") }
                }
            }
            SelectionContainer {
                Text(
                    highlighted,
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    softWrap = false,
                    maxLines = if (expanded) Int.MAX_VALUE else 14,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Lista, edita e escolhe os provedores de IA. */
@Composable
fun AiProvidersScreen(state: AiUiState, viewModel: AiViewModel, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<ProviderConfig?>(null) }
    var creating by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(IdeIcons.arrowBack, contentDescription = "Voltar") }
                Text("Provedores de IA", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { creating = true }) { Icon(IdeIcons.add, contentDescription = "Adicionar provedor") }
            }
            if (state.providers.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Nenhum provedor ainda", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("OpenAI, Anthropic, OpenRouter, NVIDIA, xAI, DeepSeek ou um gateway próprio (URL base + chave).", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    IdeButton(onClick = { creating = true }) { Text("Adicionar provedor") }
                }
            } else {
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.providers.forEach { provider ->
                        Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = state.active?.id == provider.id, onClick = { viewModel.setActive(provider.id) })
                                Column(modifier = Modifier.weight(1f).clickable { viewModel.setActive(provider.id) }) {
                                    Text(provider.name, style = MaterialTheme.typography.titleSmall)
                                    Text(provider.model.ifBlank { "sem modelo" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    Text(provider.baseUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { editing = provider }) { Icon(IdeIcons.rename, contentDescription = "Editar") }
                                IconButton(onClick = { viewModel.deleteProvider(provider.id) }) { Icon(IdeIcons.delete, contentDescription = "Excluir") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        ProviderEditorDialog(
            initial = editing,
            state = state,
            onFetchModels = viewModel::fetchModels,
            onSave = { viewModel.saveProvider(it); viewModel.clearModels(); creating = false; editing = null },
            onDismiss = { viewModel.clearModels(); creating = false; editing = null },
        )
    }
}

@Composable
private fun ProviderEditorDialog(
    initial: ProviderConfig?,
    state: AiUiState,
    onFetchModels: (ProviderConfig) -> Unit,
    onSave: (ProviderConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val first = ProviderPresets.OPENAI
    var name by remember { mutableStateOf(initial?.name ?: first.name) }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl ?: first.baseUrl) }
    var format by remember { mutableStateOf(initial?.format ?: first.format) }
    var apiKey by remember { mutableStateOf(initial?.apiKey ?: "") }
    var model by remember { mutableStateOf(initial?.model ?: first.defaultModel) }
    var error by remember { mutableStateOf<String?>(null) }

    fun current() = ProviderConfig(initial?.id ?: UUID.randomUUID().toString(), name.trim(), baseUrl.trim(), format, model.trim(), apiKey.trim())

    IdeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Novo provedor" else "Editar provedor") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Modelo pronto", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProviderPresets.all.forEach { preset ->
                        IdeChip(
                            selected = false,
                            onClick = {
                                name = preset.name
                                baseUrl = preset.baseUrl
                                format = preset.format
                                model = preset.defaultModel
                                error = null
                            },
                            label = { Text(preset.name) },
                        )
                    }
                }
                IdeTextField(value = name, onValueChange = { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("URL base") },
                    placeholder = { Text("https://.../v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Protocolo", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ApiFormat.entries.forEach { f ->
                        IdeChip(selected = format == f, onClick = { format = f }, label = { Text(if (f == ApiFormat.ANTHROPIC) "Anthropic" else "OpenAI") })
                    }
                }
                IdeTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Chave de API") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                IdeTextField(value = model, onValueChange = { model = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeOutlinedButton(onClick = { onFetchModels(current()) }, enabled = !state.modelsLoading && baseUrl.isNotBlank()) {
                    Text(if (state.modelsLoading) "Buscando…" else "Buscar modelos / testar")
                }
                state.modelCheck?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                state.modelsError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (state.models.isNotEmpty()) {
                    Text("${state.models.size} modelos — toque para escolher", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.height(160.dp).verticalScroll(rememberScrollState())) {
                        state.models.forEach { id ->
                            Text(id, modifier = Modifier.fillMaxWidth().clickable { model = id }.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            DialogConfirmButton(onClick = {
                val config = current()
                error = when {
                    config.name.isEmpty() -> "Informe um nome."
                    EndpointPolicy.problemWith(config.baseUrl) != null -> EndpointPolicy.problemWith(config.baseUrl)
                    config.model.isEmpty() -> "Informe o modelo (ou use Buscar modelos)."
                    else -> null
                }
                if (error == null) onSave(config)
            }) { Text("Salvar") }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}


@Composable
private fun MarkdownText(markdown: String) {
    val lines = markdown.replace("\r\n", "\n").split("\n")
    Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
        var index = 0
        while (index < lines.size) {
            val value = lines[index].trim()
            when {
                value.isBlank() -> { Spacer(Modifier.height(3.dp)); index++ }
                value.matches(Regex("^#{1,6}\\s+.*")) -> {
                    val level = value.takeWhile { it == '#' }.length
                    Text(inlineMarkdown(value.drop(level).trim()), color = MaterialTheme.colorScheme.onSurface,
                        fontSize = when (level) { 1 -> 23.sp; 2 -> 20.sp; 3 -> 18.sp; else -> 16.sp },
                        lineHeight = 27.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp))
                    index++
                }
                value in listOf("---", "***", "___") -> {
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); index++
                }
                value.startsWith(">") -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.width(3.dp).height(28.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp)))
                        Text(inlineMarkdown(value.removePrefix(">").trim()), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 22.sp)
                    }; index++
                }
                value.startsWith("- ") || value.startsWith("* ") || value.startsWith("+ ") -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
                        Text("•", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp)
                        Text(inlineMarkdown(value.drop(2)), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.weight(1f))
                    }; index++
                }
                Regex("^\\d+[.)]\\s+.*").matches(value) -> {
                    val match = Regex("^(\\d+[.)])\\s+(.*)$").find(value)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text(match?.groupValues?.get(1).orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                        Text(inlineMarkdown(match?.groupValues?.get(2).orEmpty()), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.weight(1f))
                    }; index++
                }
                value.startsWith("|") -> {
                    val table = mutableListOf<String>()
                    while (index < lines.size && lines[index].trim().startsWith("|")) { table += lines[index].trim(); index++ }
                    val rows = table.map { it.trim('|').split('|').map(String::trim) }
                        .filterNot { row -> row.all { it.matches(Regex("^:?-{3,}:?$")) } }
                    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        rows.forEachIndexed { rowIndex, cells ->
                            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                cells.forEach { cell ->
                                    Surface(color = if (rowIndex == 0) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                                        shape = RoundedCornerShape(3.dp), modifier = Modifier.width(128.dp)) {
                                        Text(inlineMarkdown(cell), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 12.sp, lineHeight = 17.sp,
                                            fontWeight = if (rowIndex == 0) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val paragraph = buildString {
                        append(value); index++
                        while (index < lines.size) {
                            val next = lines[index].trim()
                            if (next.isBlank() || next.startsWith("#") || next.startsWith(">") ||
                                next.startsWith("- ") || next.startsWith("* ") || next.startsWith("+ ") ||
                                next.startsWith("|") || Regex("^\\d+[.)]\\s+.*").matches(next) || next in listOf("---", "***", "___")) break
                            append("\n").append(next); index++
                        }
                    }
                    Text(inlineMarkdown(paragraph), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 24.sp)
                }
            }
        }
    }
}

@Composable
internal fun inlineMarkdown(source: String): androidx.compose.ui.text.AnnotatedString {
    val builder = androidx.compose.ui.text.AnnotatedString.Builder()
    val token = Regex("(`[^`\\n]+`|\\[[^\\]\\n]+\\]\\(https?://[^)\\s]+\\)|\\*\\*.+?\\*\\*|__.+?__|~~.+?~~|\\*[^*\\n]+\\*|(?<![\\w])_[^_\\n]+_(?![\\w]))")
    val colors = MaterialTheme.colorScheme
    var cursor = 0
    for (match in token.findAll(source)) {
        builder.append(source.substring(cursor, match.range.first))
        val raw = match.value
        cursor = match.range.last + 1
        if (raw.startsWith("`")) {
            builder.pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9.em, background = colors.surfaceContainerHighest))
            builder.append(raw.trim('`')); builder.pop()
            continue
        }
        if (raw.startsWith("[")) {
            val style = androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(color = colors.primary, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
            builder.pushLink(androidx.compose.ui.text.LinkAnnotation.Url(raw.substringAfter("](").dropLast(1), style))
            builder.append(raw.drop(1).substringBefore("](")); builder.pop()
            continue
        }
        val delimiter = if (raw.startsWith("**") || raw.startsWith("__") || raw.startsWith("~~")) 2 else 1
        val style = when {
            raw.startsWith("~~") -> androidx.compose.ui.text.SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)
            raw.startsWith("**") || raw.startsWith("__") -> androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            else -> androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
        }
        // O interior volta a ser lido: **`ficheiro.kt`** é negrito e código ao mesmo tempo.
        builder.pushStyle(style); builder.append(inlineMarkdown(raw.substring(delimiter, raw.length - delimiter))); builder.pop()
    }
    builder.append(source.substring(cursor))
    return builder.toAnnotatedString()
}
