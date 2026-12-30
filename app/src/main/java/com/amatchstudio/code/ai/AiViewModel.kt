package com.amatchstudio.code.ai

import android.app.Application
import com.amatchstudio.code.ide.GitHubAccount
import com.amatchstudio.code.ide.GitHubClient
import com.amatchstudio.code.ide.WorkspaceGitManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amatchstudio.code.aiclient.AiClient
import com.amatchstudio.code.aiclient.AiException
import com.amatchstudio.code.aiclient.AnthropicWebSearch
import com.amatchstudio.code.aiclient.AgentReply
import com.amatchstudio.code.aiclient.BraveSearchBackend
import com.amatchstudio.code.aiclient.CompositeSearchBackend
import com.amatchstudio.code.aiclient.DuckDuckGoHtmlSearch
import com.amatchstudio.code.aiclient.SafePageFetcher
import com.amatchstudio.code.aiclient.ToolCall
import com.amatchstudio.code.aiclient.ToolSpec
import com.amatchstudio.code.aiclient.ChatMessage
import com.amatchstudio.code.aiclient.ProviderConfig
import com.amatchstudio.code.aiclient.OpenAiResponsesWebSearch
import com.amatchstudio.code.aiclient.XaiResponsesWebSearch
import com.amatchstudio.code.projectmodel.ProjectFiles
import com.amatchstudio.code.projectmodel.ProjectNames
import com.amatchstudio.code.projectmodel.ProjectTemplates
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class UiMessage(
    val id: Long,
    val role: String,
    val text: String,
    val attachments: List<AiAttachmentMetadata> = emptyList(),
    val steps: List<AgentStep> = emptyList(),
    /** O que a pessoa mudou nos blocos interativos desta mensagem, por bloco, em JSON. */
    val uiState: String = "",
)

data class PendingWorkspaceWrite(
    val path: String,
    val content: String,
    val replacing: Boolean,
    val kind: String = "text",
    val title: String = "",
    val destinationPath: String = "",
    /** O que muda, quando não é o ficheiro inteiro. */
    val preview: String = "",
)

data class PendingTerminalCommand(
    val command: String,
    val workingDirectory: String,
    val github: GitHubCall? = null,
    val description: String = "",
)

/** Pedido à API do GitHub que altera alguma coisa e por isso espera aprovação. */
data class GitHubCall(val method: String, val path: String, val body: String?)

data class AiUiState(
    val providers: List<ProviderConfig> = emptyList(),
    val activeId: String? = null,
    val messages: List<UiMessage> = emptyList(),
    val projectId: String? = null,
    val conversationId: String? = null,
    val conversationGeneration: Long = 0L,
    val conversationCreatedAt: Long = 0L,
    val conversations: List<AiConversationSummary> = emptyList(),
    val conversationsLoading: Boolean = false,
    val sending: Boolean = false,
    val error: String? = null,
    val includeFile: Boolean = false,
    val includeWorkspace: Boolean = true,
    val webSearchConfigured: Boolean = false,
    val pendingWrite: PendingWorkspaceWrite? = null,
    val pendingTerminalCommand: PendingTerminalCommand? = null,
    val models: List<String> = emptyList(),
    val modelsLoading: Boolean = false,
    val modelsError: String? = null,
    val modelCheck: String? = null,
    val tasks: List<AgentTask> = emptyList(),
    val turnStartedAt: Long = 0L,
    val mode: AgentMode = AgentMode.ASK,
    val pendingQuestion: AgentQuestion? = null,
    /** Mensagens escritas com o agente a trabalhar, que ele lê na próxima oportunidade. */
    val queued: List<String> = emptyList(),
    /** Texto a devolver à caixa de mensagem, quando o agente parou antes de o ler. */
    val draft: String? = null,
    /** Comandos que a pessoa deixou repetir nesta conversa, letra por letra. */
    val allowedCommands: Set<String> = emptySet(),
    val agentStatus: String? = null,
    val routingStatus: String? = null,
) {
    val active: ProviderConfig? get() = providers.firstOrNull { it.id == activeId } ?: providers.firstOrNull()
}

private const val MAX_TOOL_TURNS = 60
private const val MAX_SUBAGENT_TURNS = 20
private const val REJECTED = "Erro: o utilizador recusou esta ação e nada foi alterado. Não a repitas; segue outro caminho ou pergunta o que prefere."

/** O que "permitir edições" cobre: escrever e criar. Apagar, mover e executar perguntam sempre. */
private val SAFE_EDITS = setOf("text", "edit", "directory")
private const val ALLOW = "Permitir"
private val FAILED_RESULT = Regex("""^(Erro|Falha|Não foi possível|Git não está instalado)""")
private const val THINKING = "O modelo está a pensar…"

class AiViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AiSettingsStore(application)
    private val conversationStore = AiConversationStore(application)
    private val skillStore = AgentSkillStore(application)
    private val continuityStore = AgentContinuityStore(application)
    private val _state = MutableStateFlow(
        store.load().let { list ->
            AiUiState(
                providers = list,
                activeId = store.activeId ?: list.firstOrNull()?.id,
                webSearchConfigured = store.braveSearchApiKey.isNotBlank(),
            )
        },
    )
    val state: StateFlow<AiUiState> = _state.asStateFlow()

    @Volatile private var stopRequested = false
    /** Enquanto espera pela decisão da pessoa, o agente fica aqui parado e depois continua. */
    @Volatile private var approvalOutcome: CompletableDeferred<String>? = null
    @Volatile private var approvedTerminalProcess: Process? = null
    @Volatile private var terminalCancelRequested = false
    private val nextId = AtomicLong(1L)
    @Volatile private var activeChatJob: Job? = null
    private val conversationSaveLock = Any()
    @Volatile private var conversationSaveJob: Job? = null
    private var pendingWriteRoot: File? = null
    private var pendingWriteGeneration: Long? = null
    private var pendingTerminalRoot: File? = null
    private var pendingTerminalGeneration: Long? = null

    // ---------- provedores ----------

    fun saveProvider(config: ProviderConfig) {
        _state.update { s ->
            val exists = s.providers.any { it.id == config.id }
            val list = if (exists) s.providers.map { if (it.id == config.id) config else it } else s.providers + config
            store.save(list)
            val active = s.activeId ?: config.id
            store.activeId = active
            s.copy(providers = list, activeId = active)
        }
    }

    fun deleteProvider(id: String) {
        _state.update { s ->
            val list = s.providers.filterNot { it.id == id }
            store.save(list)
            val active = if (s.activeId == id) list.firstOrNull()?.id else s.activeId
            store.activeId = active
            s.copy(providers = list, activeId = active)
        }
    }

    fun setActive(id: String) {
        store.activeId = id
        _state.update { it.copy(activeId = id) }
    }

    fun fetchModels(config: ProviderConfig) {
        _state.update { it.copy(modelsLoading = true, modelsError = null, modelCheck = null, models = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val client = AiClient(config)
                val models = client.listModels()
                _state.update { it.copy(models = models, modelsLoading = false, modelsError = if (models.isEmpty()) "O provedor não devolveu modelos." else null) }
                if (config.model.isBlank()) return@launch
                _state.update { it.copy(modelsLoading = true, modelCheck = "A testar o modelo escolhido…") }
                client.checkModel()
                _state.update { it.copy(modelsLoading = false, modelCheck = "A chave e o modelo funcionam.") }
            } catch (e: Exception) {
                _state.update { it.copy(modelsLoading = false, modelCheck = null, modelsError = e.message ?: "Falha ao buscar modelos.") }
            }
        }
    }

    fun clearModels() {
        _state.update { it.copy(models = emptyList(), modelsError = null, modelCheck = null, modelsLoading = false) }
    }

    fun saveBraveSearchApiKey(value: String) {
        store.braveSearchApiKey = value.trim()
        _state.update { it.copy(webSearchConfigured = value.isNotBlank()) }
    }

    private fun braveSearchApiKey(): String = store.braveSearchApiKey

    // ---------- chat ----------

    fun setIncludeFile(value: Boolean) {
        _state.update { it.copy(includeFile = value) }
    }

    fun setIncludeWorkspace(value: Boolean) {
        _state.update { it.copy(includeWorkspace = value) }
    }

    /** Entering another project always starts a blank chat; older chats are opened explicitly from history. */
    fun openProject(root: File?) {
        val projectId = conversationStore.projectId(root)
        val current = _state.value
        if (current.projectId == projectId && current.conversationId != null) return

        val previous = conversationRecord(invalidateConversationWork())
        val generation = _state.value.conversationGeneration

        _state.update { currentState ->
            if (currentState.conversationGeneration != generation) currentState else currentState.copy(
                messages = emptyList(),
                projectId = projectId,
                conversationId = java.util.UUID.randomUUID().toString(),
                conversationCreatedAt = System.currentTimeMillis(),
                conversations = emptyList(),
                conversationsLoading = true,
                sending = false,
                error = null,
                pendingWrite = null,
                pendingTerminalCommand = null,
                tasks = emptyList(),
                mode = AgentMode.ASK,
                pendingQuestion = null,
                allowedCommands = emptySet(),
                queued = emptyList(),
                draft = null,
                agentStatus = null,
                routingStatus = null,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { previous?.let(conversationStore::save) }
            val history = conversationStore.list(projectId)
            _state.update { state ->
                if (state.projectId == projectId && state.conversationGeneration == generation) {
                    state.copy(conversations = history, conversationsLoading = false)
                } else state
            }
        }
    }

    fun newConversation() {
        val previous = conversationRecord(invalidateConversationWork())
        val generation = _state.value.conversationGeneration
        val current = _state.value
        val newId = java.util.UUID.randomUUID().toString()
        val updatedHistory = previous?.summary()?.let { (current.conversations + it).distinctBy(AiConversationSummary::id) }
            ?.sortedByDescending(AiConversationSummary::updatedAt) ?: current.conversations
        _state.update { currentState ->
            if (currentState.conversationGeneration != generation) currentState else currentState.copy(
                messages = emptyList(),
                conversationId = newId,
                conversationCreatedAt = System.currentTimeMillis(),
                conversationsLoading = false,
                conversations = updatedHistory,
                sending = false,
                error = null,
                pendingWrite = null,
                pendingTerminalCommand = null,
                tasks = emptyList(),
                mode = AgentMode.ASK,
                pendingQuestion = null,
                allowedCommands = emptySet(),
                queued = emptyList(),
                draft = null,
                agentStatus = null,
                routingStatus = null,
            )
        }
        if (previous != null) viewModelScope.launch(Dispatchers.IO) { runCatching { conversationStore.save(previous) } }
    }

    fun openConversation(id: String) {
        val current = _state.value
        val projectId = current.projectId ?: return
        if (current.conversationId == id || current.conversationsLoading) return
        val previous = conversationRecord(invalidateConversationWork())
        val generation = _state.value.conversationGeneration
        _state.update {
            if (it.conversationGeneration != generation) it else it.copy(
                messages = emptyList(),
                conversationId = null,
                conversationCreatedAt = 0L,
                conversationsLoading = true,
                sending = false,
                pendingWrite = null,
                pendingTerminalCommand = null,
                tasks = emptyList(),
                mode = AgentMode.ASK,
                pendingQuestion = null,
                allowedCommands = emptySet(),
                queued = emptyList(),
                draft = null,
                agentStatus = null,
                routingStatus = null,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { previous?.let(conversationStore::save) }
            val record = conversationStore.load(projectId, id)
            val history = conversationStore.list(projectId)
            _state.update { state ->
                if (state.projectId != projectId || state.conversationGeneration != generation) state
                else if (record == null) {
                    state.copy(
                        conversationId = java.util.UUID.randomUUID().toString(),
                        conversationCreatedAt = System.currentTimeMillis(),
                        conversations = history,
                        conversationsLoading = false,
                        error = "Não foi possível abrir esta conversa guardada.",
                    )
                } else {
                    nextId.updateAndGet { maxOf(it, (record.messages.maxOfOrNull(UiMessage::id) ?: 0L) + 1) }
                    state.copy(
                        messages = record.messages,
                        conversationId = record.id,
                        conversationCreatedAt = record.createdAt,
                        conversations = history,
                        conversationsLoading = false,
                        sending = false,
                        error = null,
                        tasks = record.tasks,
                        mode = AgentMode.ASK,
                pendingQuestion = null,
                allowedCommands = emptySet(),
                queued = emptyList(),
                draft = null,
                        agentStatus = null,
                        routingStatus = null,
                    )
                }
            }
        }
    }

    fun deleteConversation(id: String) {
        val current = _state.value
        val projectId = current.projectId ?: return
        if (current.conversationId == id) {
            newConversation()
        }
        viewModelScope.launch(Dispatchers.IO) {
            conversationStore.delete(projectId, id)
            val history = conversationStore.list(projectId)
            _state.update { state -> if (state.projectId == projectId) state.copy(conversations = history) else state }
        }
    }

    fun clearChat() {
        newConversation()
    }

    private fun clearPendingActions() {
        pendingWriteRoot = null
        pendingWriteGeneration = null
        pendingTerminalRoot = null
        pendingTerminalGeneration = null
    }

    /** Bump the generation atomically with the old state so late workers cannot update its successor. */
    private fun invalidateConversationWork(): AiUiState {
        val previous: AiUiState
        while (true) {
            val current = _state.value
            val invalidated = current.copy(conversationGeneration = current.conversationGeneration + 1)
            if (_state.compareAndSet(current, invalidated)) {
                previous = current
                break
            }
        }
        cancelConversationSave()
        stopRequested = true
        terminalCancelRequested = true
        approvedTerminalProcess?.destroyForcibly()
        approvedTerminalProcess = null
        activeChatJob?.cancel()
        activeChatJob = null
        clearPendingActions()
        return previous
    }

    private fun conversationRecord(state: AiUiState): AiConversationRecord? {
        val projectId = state.projectId ?: return null
        val id = state.conversationId ?: return null
        if (state.messages.isEmpty()) return null
        val firstPrompt = state.messages.firstOrNull { it.role == ChatMessage.USER }?.text.orEmpty()
        val title = firstPrompt.lineSequence().firstOrNull()?.trim().orEmpty().ifBlank { "Conversa" }.take(80)
        val existing = state.conversations.firstOrNull { it.id == id }
        val now = System.currentTimeMillis()
        return AiConversationRecord(
            id = id,
            projectId = projectId,
            title = existing?.title ?: title,
            createdAt = state.conversationCreatedAt.takeIf { it > 0 } ?: existing?.createdAt ?: now,
            updatedAt = now,
            messages = state.messages,
            tasks = state.tasks,
            sessionStatus = if (state.sending) "interrupted" else "saved",
        )
    }

    private fun cancelConversationSave() = synchronized(conversationSaveLock) {
        conversationSaveJob?.cancel()
        conversationSaveJob = null
    }

    private fun scheduleConversationSave(generation: Long) = synchronized(conversationSaveLock) {
        val snapshot = _state.value
        if (snapshot.conversationGeneration != generation) return@synchronized
        val record = conversationRecord(snapshot) ?: return@synchronized
        conversationSaveJob?.cancel()
        conversationSaveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(350)
            if (!isCurrentConversation(generation)) return@launch
            runCatching { conversationStore.save(record) }
            val history = conversationStore.list(record.projectId)
            _state.update { state ->
                if (state.conversationGeneration == generation && state.projectId == record.projectId && state.conversationId == record.id) {
                    state.copy(conversations = history)
                } else state
            }
        }
    }

    private fun isCurrentConversation(generation: Long): Boolean =
        _state.value.conversationGeneration == generation

    private fun updateChat(
        generation: Long,
        persistConversation: Boolean = true,
        transform: (AiUiState) -> AiUiState,
    ) {
        var conversationStateChanged = false
        _state.update { current ->
            if (current.conversationGeneration != generation) current
            else transform(current).also { updated -> conversationStateChanged = updated != current }
        }
        if (persistConversation && conversationStateChanged && isCurrentConversation(generation)) {
            scheduleConversationSave(generation)
        }
    }

    fun stop() {
        stopRequested = true
        terminalCancelRequested = true
        approvedTerminalProcess?.destroy()
        approvalOutcome?.complete("Erro: interrompido pelo utilizador.")
        _state.update { it.copy(pendingQuestion = null, pendingWrite = null, pendingTerminalCommand = null) }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun send(
        text: String,
        fileName: String?,
        fileText: String?,
        workspaceRoot: File? = null,
        buildProject: suspend (String) -> String = { "A execução de build não está ligada a esta interface." },
        orchestratorEnabled: Boolean = false,
        openFile: (File) -> Unit = {},
    ) {
        val snapshot = _state.value
        val generation = snapshot.conversationGeneration
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (snapshot.pendingQuestion != null) { answerQuestion(clean); return }
        if (snapshot.sending) { _state.update { it.copy(queued = it.queued + clean) }; return }
        if (snapshot.projectId == null || snapshot.conversationId == null) {
            updateChat(generation) { it.copy(error = "Aguarda a abertura do projeto ou da conversa antes de enviar.") }
            return
        }
        if (snapshot.pendingWrite != null || snapshot.pendingTerminalCommand != null) {
            updateChat(generation) { it.copy(error = "Confirma ou cancela a ação pendente antes de enviar outra mensagem.") }
            return
        }

        val routeDecision = if (orchestratorEnabled) {
            LocalAgentOrchestrator.chooseApi(snapshot.providers, clean, workspaceRoot != null, snapshot.activeId)
        } else null
        if (orchestratorEnabled && routeDecision == null) {
            updateChat(generation) {
                it.copy(error = "O Orquestrador precisa de pelo menos um provedor/modelo API já configurado e com chave guardada. Não é necessária uma API de routing adicional.")
            }
            return
        }
        val initialProvider = routeDecision?.provider ?: snapshot.active
        val selectedProvider: ProviderConfig = initialProvider ?: run {
            updateChat(generation) { it.copy(error = "Configure um provedor de IA primeiro.") }
            return
        }
        var provider: ProviderConfig = selectedProvider
        val apiCandidates: List<ProviderConfig> =
            routeDecision?.rankedCandidates?.takeIf { it.isNotEmpty() } ?: listOf(selectedProvider)
        val continuityTaskId = workspaceRoot?.let { root ->
            runCatching { continuityStore.beginOrContinue(root, clean, "api:" + provider.id) }.getOrNull()
        }

        val history = AgentTools.merge(snapshot.messages.filter { it.text.isNotBlank() }.takeLast(24).map { ChatMessage(it.role, it.text) })
        val earlierActions = snapshot.messages.flatMap { it.steps }.filter { !AgentTools.isParallel(it.tool) && it.state == AgentStepState.DONE }.takeLast(30)
        val attachment = fileName?.takeIf { snapshot.includeFile && fileText != null }?.let { name ->
            val kind = name.substringAfterLast('.', "").uppercase().ifBlank { "file" }
            listOf(AiAttachmentMetadata(name = name, kind = kind))
        }.orEmpty()
        val userMessage = UiMessage(nextId.getAndIncrement(), ChatMessage.USER, clean, attachment)
        val firstReplyId = nextId.getAndIncrement()
        stopRequested = false
        updateChat(generation) {
            it.copy(
                messages = it.messages + userMessage + UiMessage(firstReplyId, ChatMessage.ASSISTANT, ""),
                sending = true,
                error = null,
                // Uma lista por acabar continua; uma acabada dá lugar à do novo pedido.
                tasks = it.tasks.takeIf(AgentTasks::unfinished).orEmpty(),
                turnStartedAt = System.currentTimeMillis(),
                agentStatus = "A preparar a tarefa…",
                routingStatus = routeDecision?.let { it.profile.name + " · " + it.routeLabel },
            )
        }

        val chatJob = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            var failure: String? = null
            var replyId = firstReplyId
            fun updateReply(change: (UiMessage) -> UiMessage) = updateChat(generation) { current ->
                current.copy(messages = current.messages.map { if (it.id == replyId) change(it) else it })
            }
            try {
                val prompt = buildString {
                    if (snapshot.includeWorkspace && workspaceRoot != null) {
                        val workspace = buildWorkspaceSnapshot(workspaceRoot)
                        if (workspace.isNotBlank()) append(workspace).append("\n\n")
                    }
                    if (snapshot.includeFile && fileName != null && fileText != null) {
                        append("Conteúdo do ficheiro/documento anexado (")
                            .append(fileName).append("). O texto pode ter sido extraído localmente e limitado pelo tamanho do documento:\n```\n")
                            .append(fileText.take(72_000)).append("\n```\n\n")
                    }
                    if (snapshot.tasks.let(AgentTasks::unfinished)) {
                        append("Lista de tarefas atual desta conversa:\n").append(AgentTasks.describe(snapshot.tasks)).append("\n\n")
                    }
                    if (earlierActions.isNotEmpty()) {
                        append("Ações já concluídas nesta conversa:\n")
                        earlierActions.forEach { append("- ").append(it.tool).append(' ').append(it.detail).append('\n') }
                        append('\n')
                    }
                    append(clean)
                }
                val conversation = mutableListOf<ChatMessage>()
                val activatedSkills = skillStore.contextForPrompt(clean)
                val continuityContext = if (snapshot.includeWorkspace && workspaceRoot != null && continuityTaskId != null) {
                    continuityStore.handoffPrompt(workspaceRoot, continuityTaskId, "api:" + provider.id)
                } else ""
                val app = getApplication<Application>()
                val account = GitHubAccount(app)
                val githubReady = account.token.isNotBlank() && account.sharedWithAgents
                val projectsRoot = File(app.filesDir, "projects")
                val hasProject = snapshot.includeWorkspace && workspaceRoot?.isDirectory == true
                fun systemPrompt() = AgentPrompt.system(
                    AgentPrompt.Setting(
                        project = workspaceRoot?.name?.takeIf { hasProject },
                        mode = _state.value.mode,
                        linux = com.amatchstudio.code.ide.UbuntuAndroidInstaller(app).isInstalled(),
                        github = account.user?.login?.takeIf { githubReady },
                        date = java.time.LocalDate.now().toString(),
                        appLanguage = com.amatchstudio.code.i18n.AppLanguage.speechTag(),
                    ),
                ) + (if (activatedSkills.isBlank()) "" else "\n\n$activatedSkills") +
                    (if (continuityContext.isBlank()) "" else "\n\n$continuityContext")
                conversation += ChatMessage(ChatMessage.SYSTEM, systemPrompt())
                conversation += history
                conversation += ChatMessage(ChatMessage.USER, prompt)

                /** Entrega ao modelo o que a pessoa escreveu entretanto. */
                fun readQueue(): Boolean {
                    val waiting = _state.value.queued
                    if (waiting.isEmpty() || stopRequested) return false
                    val text = waiting.joinToString("\n\n")
                    val question = UiMessage(nextId.getAndIncrement(), ChatMessage.USER, text)
                    replyId = nextId.getAndIncrement()
                    updateChat(generation) { it.copy(queued = it.queued.drop(waiting.size), messages = it.messages + question + UiMessage(replyId, ChatMessage.ASSISTANT, "")) }
                    conversation += ChatMessage(ChatMessage.USER, text)
                    return true
                }

                var toolTurns = 0
                var roundsWithoutTasks = 0
                var nudges = 0
                while (!stopRequested && isCurrentConversation(generation)) {
                    AgentTasks.compact(conversation)
                    conversation[0] = ChatMessage(ChatMessage.SYSTEM, systemPrompt())
                    val tools = AgentTools.available(
                        hasProject = hasProject,
                        isProjectsRoot = hasProject && workspaceRoot?.canonicalFile == projectsRoot.canonicalFile,
                        mode = _state.value.mode,
                        github = githubReady,
                    )
                    if (toolTurns > 0) updateChat(generation) { it.copy(agentStatus = THINKING) }
                    var reply = AgentReply("")
                    var successfulProvider: ProviderConfig? = null
                    var lastProviderFailure: Exception? = null
                    for ((candidateIndex, candidate) in apiCandidates.withIndex()) {
                        var receivedOutput = false
                        val streamedReply = StringBuilder()
                        var lastUiFlushAt = 0L
                        var lastConversationSaveAt = android.os.SystemClock.uptimeMillis()
                        fun publishStreamedReply(force: Boolean = false) {
                            if (streamedReply.isEmpty()) return
                            val now = android.os.SystemClock.uptimeMillis()
                            if (!force && now - lastUiFlushAt < 45L) return
                            val completeText = streamedReply.toString()
                            val persist = now - lastConversationSaveAt >= 1_500L
                            updateChat(generation, persistConversation = persist) { current ->
                                current.copy(messages = current.messages.map {
                                    if (it.id == replyId) it.copy(text = completeText) else it
                                })
                            }
                            lastUiFlushAt = now
                            if (persist) lastConversationSaveAt = now
                        }
                        try {
                            if (candidateIndex > 0) {
                                streamedReply.setLength(0)
                                lastUiFlushAt = 0L
                                lastConversationSaveAt = android.os.SystemClock.uptimeMillis()
                                updateChat(generation) { current ->
                                    current.copy(
                                        agentStatus = "A tentar o próximo modelo disponível…",
                                        routingStatus = "Fallback: " + candidate.name + " · " + candidate.model,
                                        messages = current.messages.map {
                                            if (it.id == replyId) it.copy(text = "") else it
                                        },
                                    )
                                }
                                if (workspaceRoot != null && continuityTaskId != null) {
                                    continuityStore.recordEvent(
                                        workspaceRoot, continuityTaskId, "api:" + provider.id,
                                        "provider_fallback", "A tentar " + candidate.name + " / " + candidate.model,
                                    )
                                }
                            }
                            reply = withRetries(
                                attempts = if (candidateIndex == apiCandidates.lastIndex) 4 else 2,
                                mayRetry = { !receivedOutput && !stopRequested && isCurrentConversation(generation) && isRecoverableProviderFailure(it) },
                                onWait = { updateChat(generation) { it.copy(agentStatus = "O serviço falhou. A tentar outra vez…") } },
                            ) { modelTurn(
                                candidate, conversation, tools,
                                shouldStop = { stopRequested || !isCurrentConversation(generation) },
                                onThinking = { updateChat(generation) { it.copy(agentStatus = THINKING) } },
                            ) { delta ->
                                if (!receivedOutput) {
                                    updateChat(generation) { if (it.agentStatus == THINKING) it.copy(agentStatus = "A responder…") else it }
                                    replyId = freshReply(generation, replyId)
                                }
                                receivedOutput = true
                                streamedReply.append(delta)
                                publishStreamedReply()
                            } }
                            if (reply.text != streamedReply.toString()) {
                                streamedReply.setLength(0)
                                streamedReply.append(reply.text)
                            }
                            publishStreamedReply(force = true)
                            successfulProvider = candidate
                            lastProviderFailure = null
                            break
                        } catch (failure: Exception) {
                            if (receivedOutput) publishStreamedReply(force = true)
                            lastProviderFailure = failure
                            val mayRetry = !receivedOutput && isRecoverableProviderFailure(failure)
                            if (!mayRetry || candidateIndex == apiCandidates.lastIndex || stopRequested || !isCurrentConversation(generation)) {
                                throw failure
                            }
                        }
                    }
                    if (successfulProvider == null) {
                        throw lastProviderFailure ?: AiException("Nenhum modelo API disponível concluiu a solicitação.")
                    }
                    if (!isCurrentConversation(generation)) return@launch
                    if (successfulProvider.id != provider.id) {
                        provider = successfulProvider
                        updateChat(generation) { current ->
                            current.copy(
                                routingStatus = (routeDecision?.profile?.name?.plus(" · Fallback: ") ?: "Fallback: ") +
                                    provider.name + " · " + provider.model,
                            )
                        }
                    }
                    if (stopRequested || !isCurrentConversation(generation)) break
                    val response = reply.text
                    val said = AgentTasks.visibleText(response)
                    if (said != response.trim()) updateReply { it.copy(text = said) }
                    val calls = callsOf(reply, conversation)

                    if (calls.isEmpty()) {
                        // Porque é que ainda não acabou? Cada motivo tem a sua resposta, e ao fim de duas desiste-se.
                        val reason = when {
                            reply.truncated || AgentTasks.hasUnfinishedCall(response) ->
                                "A tua resposta foi cortada por ser grande demais; nenhuma ferramenta foi executada. Continua de onde ficaste, em partes mais pequenas: cria primeiro um ficheiro mais curto e completa-o com edit_file."
                            AgentTasks.hasCall(response) ->
                                "O pedido de ferramenta não era JSON válido; nada foi executado. Repete-o com JSON válido (quebras de linha como \\n e aspas como \\\")."
                            AgentTasks.unfinished(_state.value.tasks) && !said.endsWith("?") && _state.value.mode != AgentMode.PLAN ->
                                "A lista ainda tem tarefas por concluir:\n${AgentTasks.describe(_state.value.tasks)}\nSe já estão feitas, atualiza a lista. Se não, continua."
                            else -> null
                        }
                        if (reason == null || nudges >= 2) {
                            repairInterface(provider, conversation, response, said, generation)?.let { fixed -> updateReply { it.copy(text = fixed) } }
                            conversation += ChatMessage(ChatMessage.ASSISTANT, response.ifBlank { "(sem texto)" })
                            if (readQueue()) { nudges = 0; continue }
                            break
                        }
                        nudges++
                        conversation += ChatMessage(ChatMessage.ASSISTANT, response.ifBlank { "(sem texto)" })
                        conversation += ChatMessage(ChatMessage.USER, reason)
                        continue
                    }
                    if (toolTurns >= MAX_TOOL_TURNS) {
                        failure = "O agente parou ao fim de $MAX_TOOL_TURNS rondas seguidas. Toca em Continuar tarefas para prosseguir."
                        break
                    }
                    nudges = 0
                    toolTurns++
                    conversation += ChatMessage(ChatMessage.ASSISTANT, said, toolCalls = calls)
                    updateChat(generation) { it.copy(agentStatus = null) }

                    suspend fun perform(call: ToolCall): String {
                        val name = AgentTools.canonicalName(call.name)
                        if (tools.none { it.name == name }) {
                            return if (_state.value.mode == AgentMode.PLAN) "Erro: no modo só planear não podes usar $name." else "Erro: a ferramenta $name não está disponível agora."
                        }
                        if (name == "update_tasks") {
                            val tasks = AgentTasks.parseJson(call.arguments) ?: return "Erro: a lista não tem o formato pedido."
                            updateChat(generation) { it.copy(tasks = tasks) }
                            return "Lista atualizada.\n" + AgentTasks.describe(tasks)
                        }
                        val request = workspaceCall(name, call.arguments)
                        if (request == null) {
                            return "Erro: os argumentos não eram JSON válido" + (if (reply.truncated) ", porque a resposta foi cortada por ser grande demais. Faz a alteração em partes mais pequenas." else ". Nada foi executado; repete o pedido.")
                        }
                        val outcome = CompletableDeferred<String>()
                        if (!AgentTools.isParallel(name)) approvalOutcome = outcome
                        updateReply { it.copy(steps = it.steps + AgentStep(name, request.summary(), AgentStepState.RUNNING, id = call.id)) }
                        fun updateStep(change: (AgentStep) -> AgentStep) =
                            updateReply { message -> message.copy(steps = message.steps.map { if (it.id == call.id) change(it) else it }) }
                        var result = try {
                            executeWorkspaceTool(workspaceRoot, request, provider, buildProject, openFile, generation) { progress ->
                                updateStep { it.copy(output = progress) }
                            }
                        } catch (error: kotlinx.coroutines.CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            // Uma ferramenta que falha é informação para o modelo, não o fim da tarefa.
                            "Erro: ${error.message ?: error.javaClass.simpleName}"
                        }
                        val waiting = _state.value
                        if (!AgentTools.isParallel(name) && isCurrentConversation(generation) &&
                            (waiting.pendingWrite != null || waiting.pendingTerminalCommand != null || waiting.pendingQuestion != null)
                        ) {
                            val command = waiting.pendingTerminalCommand
                            when {
                                waiting.mode == AgentMode.EDITS && waiting.pendingWrite?.kind in SAFE_EDITS -> approveWorkspaceWrite()
                                command != null && command.github == null && command.command in waiting.allowedCommands -> approveTerminalCommand()
                                else -> updateStep { it.copy(state = AgentStepState.WAITING_APPROVAL, output = waiting.pendingWrite?.preview.orEmpty()) }
                            }
                            result = outcome.await()
                            if (name == "browser") {
                                result = if (result.endsWith(": $ALLOW")) AgentBrowser.run(getApplication(), request.text("action"), request.text("target"), request.text("text"), request.flag("enter"), approved = true, folder = workspaceRoot?.let { File(it, "downloads") }).text
                                else "$result\nNão o faças sem o utilizador o pedir."
                            }
                        }
                        if (!AgentTools.isParallel(name)) approvalOutcome = null
                        val failed = FAILED_RESULT.containsMatchIn(result) || (name == "build_project" && "BUILD FALHOU" in result)
                        updateStep { step ->
                            // Uma edição mostra as linhas que mudaram; o resto mostra o que devolveu.
                            val changed = waiting.pendingWrite?.preview?.takeIf { it.isNotBlank() && !failed }
                            step.copy(state = if (failed) AgentStepState.FAILED else AgentStepState.DONE, output = (changed ?: result).take(16_000))
                        }
                        if (workspaceRoot != null && continuityTaskId != null) {
                            continuityStore.recordEvent(workspaceRoot, continuityTaskId, "api:" + provider.id, "tool:$name", result.take(1_200))
                        }
                        return result
                    }

                    // As consultas seguidas correm juntas; o que altera ou pergunta corre sozinho e pela ordem pedida.
                    roundsWithoutTasks = if (calls.any { AgentTools.canonicalName(it.name) == "update_tasks" }) 0 else roundsWithoutTasks + 1
                    var next = 0
                    while (next < calls.size && isCurrentConversation(generation)) {
                        val group = calls.drop(next).takeWhile { AgentTools.isParallel(AgentTools.canonicalName(it.name)) }.take(6).ifEmpty { listOf(calls[next]) }
                        val results = when {
                            stopRequested -> group.map { "Erro: interrompido pelo utilizador." }
                            group.size == 1 -> listOf(perform(group.single()))
                            else -> coroutineScope { group.map { call -> async(Dispatchers.IO) { perform(call) } }.awaitAll() }
                        }
                        group.zip(results).forEach { (call, result) ->
                            conversation += ChatMessage(ChatMessage.TOOL, result.ifBlank { "(sem resultado)" }, toolCallId = call.id)
                        }
                        next += group.size
                    }
                    // Com muito trabalho seguido, os modelos esquecem-se de marcar o que já fizeram.
                    if (roundsWithoutTasks >= 2 && AgentTasks.unfinished(_state.value.tasks)) {
                        roundsWithoutTasks = 0
                        conversation[conversation.lastIndex] = conversation.last().let {
                            it.copy(content = it.content + "\n\n[Lembrete da aplicação: a lista de tarefas está assim; atualiza-a com update_tasks se já mudou.]\n" + AgentTasks.describe(_state.value.tasks))
                        }
                    }
                    if (!isCurrentConversation(generation)) return@launch
                    readQueue()
                }
            } catch (e: AiException) {
                failure = e.message
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            }
            if (workspaceRoot != null && continuityTaskId != null) {
                val summary = _state.value.messages.filter { it.id >= firstReplyId }.lastOrNull { it.text.isNotBlank() }?.text.orEmpty()
                continuityStore.finish(
                    workspaceRoot, continuityTaskId, "api:" + provider.id,
                    summary.ifBlank { failure ?: "A execução foi interrompida." },
                    if (failure == null) 0 else 1,
                )
            }
            updateChat(generation) { s ->
                s.copy(
                    messages = s.messages.filterNot { it.id >= firstReplyId && it.text.isBlank() && it.steps.isEmpty() },
                    pendingQuestion = null,
                    sending = false,
                    error = failure,
                    agentStatus = null,
                    queued = emptyList(),
                    draft = s.queued.joinToString("\n\n").ifBlank { null },
                )
            }
            approvalOutcome = null
        }
        activeChatJob = chatJob
        chatJob.start()
    }

    private fun isRecoverableProviderFailure(failure: Exception): Boolean {
        if (failure is AiException) {
            return when (failure.status) {
                null, 408, 425, 429 -> true
                in 500..599 -> true
                else -> false
            }
        }
        return failure is java.io.IOException ||
            failure is java.net.SocketTimeoutException ||
            failure is java.net.ConnectException
    }

    private class WorkspaceToolCall(val name: String, private val json: JSONObject) {
        fun text(key: String): String = if (json.isNull(key)) "" else json.optString(key)
        fun number(key: String, default: Int): Int = json.optInt(key, default)
        fun flag(key: String): Boolean = json.optBoolean(key, false)
        fun strings(key: String): List<String> = json.optJSONArray(key)?.let { array -> (0 until array.length()).map { array.optString(it).trim() }.filter { it.isNotBlank() } }.orEmpty()
        val path: String get() = text("path").trim()
        val query: String get() = text("query")
        val content: String get() = text("content")
        val method: String get() = text("method").trim().uppercase().ifBlank { "GET" }
        val body: String? get() = json.opt("body")?.takeIf { it != JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
        val destinationPath: String get() = text("destination_path").trim()

        /** O que aparece ao lado da ação no chat. */
        fun summary(): String = when (name) {
            "run_terminal_command" -> text("description").ifBlank { text("command").lineSequence().first() }.take(200)
            "github_api" -> "$method $path"
            "build_project" -> text("variant").ifBlank { "debug" }
            "create_project" -> text("project_name")
            "find_files" -> text("pattern")
            "web_fetch" -> text("url")
            "browser" -> (text("action") + " " + text("target").ifBlank { "" } + " " + text("text")).trim().take(160)
            "load_skill" -> text("name")
            "run_subagent" -> text("description")
            "ask_user" -> text("question")
            "read_file" -> path + if (json.has("start_line")) ":" + number("start_line", 1) else ""
            else -> if (destinationPath.isNotBlank()) "$path → $destinationPath" else query.ifBlank { path }
        }
    }

    private val textOnlyModels: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** Ficheiros que o modelo já viu, e como estavam: substituir um que não leu apagaria trabalho às cegas. */
    private val filesRead = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Uma resposta do modelo, com ferramentas nativas ou, se ele não as aceitar, descritas por texto. */
    private fun modelTurn(
        candidate: ProviderConfig,
        conversation: List<ChatMessage>,
        tools: List<ToolSpec>,
        shouldStop: () -> Boolean,
        onThinking: () -> Unit = {},
        onDelta: (String) -> Unit = {},
    ): AgentReply {
        val key = candidate.baseUrl + "|" + candidate.model
        var received = false
        if (key !in textOnlyModels) {
            try {
                return AiClient(candidate).agentTurn(AgentTools.merge(conversation), tools, shouldStop = shouldStop, onThinking = onThinking) { received = true; onDelta(it) }
            } catch (error: AiException) {
                val refusesTools = error.status in setOf(400, 404, 405, 422, 501) && Regex("tool|function.?call", RegexOption.IGNORE_CASE).containsMatchIn(error.message.orEmpty())
                if (received || !refusesTools) throw error
                textOnlyModels += key
            }
        }
        val messages = AgentTools.flatten(conversation).toMutableList()
        messages[0] = ChatMessage(messages[0].role, messages[0].content + "\n\n# Ferramentas\n" + AgentTools.textProtocol(tools))
        return AiClient(candidate).agentTurn(messages, emptyList(), shouldStop = shouldStop, onThinking = onThinking, onDelta = onDelta)
    }

    /** Um bloco com erros é corrigido pelo próprio modelo, uma vez, sem a pessoa ter de o pedir. */
    private fun repairInterface(provider: ProviderConfig, conversation: List<ChatMessage>, response: String, said: String, generation: Long): String? {
        val problems = AiUiPayloadParser.problems(said).ifEmpty { return null }
        updateChat(generation) { it.copy(agentStatus = "A corrigir a apresentação…") }
        val request = "[Aplicação] Os blocos <qtui> da tua última resposta têm erros:\n" + problems.joinToString("\n") { "- $it" } +
            "\nDevolve só todos os blocos <qtui>…</qtui> dessa resposta, corrigidos, pela mesma ordem e sem mais texto nenhum."
        val messages = AgentTools.flatten(conversation) + ChatMessage(ChatMessage.ASSISTANT, response) + ChatMessage(ChatMessage.USER, request)
        val correction = runCatching { AiClient(provider).agentTurn(messages, emptyList(), shouldStop = { stopRequested || !isCurrentConversation(generation) }) {} }.getOrNull() ?: return null
        return AiUiPayloadParser.repaired(said, correction.text)
    }

    /** Os pedidos da resposta, nativos ou escritos no texto, com identificadores únicos e argumentos que o fornecedor aceita de volta. */
    private fun callsOf(reply: AgentReply, conversation: List<ChatMessage>): List<ToolCall> {
        val used = conversation.flatMap { it.toolCalls }.mapTo(mutableSetOf()) { it.id }
        return (reply.calls.ifEmpty { AgentTools.textCalls(reply.text, used.size) }).map { call ->
            var id = call.id
            while (!used.add(id)) id = "call_" + nextId.getAndIncrement()
            call.copy(id = id)
        }
    }

    private fun workspaceCall(name: String, arguments: String): WorkspaceToolCall? =
        runCatching { WorkspaceToolCall(name, JSONObject(arguments)) }.getOrNull()

    /** O que o agente diz a seguir a trabalhar fica numa mensagem nova, por baixo do que já fez. */
    private fun freshReply(generation: Long, replyId: Long): Long {
        val current = _state.value.messages.firstOrNull { it.id == replyId } ?: return replyId
        if (current.text.isBlank() && current.steps.isEmpty()) return replyId
        val next = nextId.getAndIncrement()
        updateChat(generation) { it.copy(messages = it.messages + UiMessage(next, ChatMessage.ASSISTANT, "")) }
        return next
    }

    /** O agente segue com o resultado da aprovação. Devolve false se já ninguém estava à espera. */
    private fun resumeAgent(result: String): Boolean = approvalOutcome?.complete(result) == true

    fun removeQueued(index: Int) = _state.update { it.copy(queued = it.queued.filterIndexed { i, _ -> i != index }) }

    /** Põe texto na caixa de escrita, para a pessoa juntar a pergunta. */
    fun offerDraft(text: String) = _state.update { it.copy(draft = text + "\n\n") }

    fun takeDraft() = _state.update { it.copy(draft = null) }

    fun saveUiState(messageId: Long, block: Int, values: Map<String, Any?>) = updateChat(_state.value.conversationGeneration) { current ->
        current.copy(messages = current.messages.map { message ->
            if (message.id != messageId) message else {
                val all = runCatching { JSONObject(message.uiState) }.getOrDefault(JSONObject())
                message.copy(uiState = all.put(block.toString(), JSONObject(values.mapValues { JSONObject.wrap(it.value) })).toString())
            }
        })
    }

    fun setMode(mode: AgentMode) = _state.update { it.copy(mode = mode) }

    fun answerQuestion(answer: String) {
        val clean = answer.trim()
        if (clean.isEmpty() || _state.value.pendingQuestion == null) return
        updateChat(_state.value.conversationGeneration) { it.copy(pendingQuestion = null) }
        resumeAgent("O utilizador respondeu: $clean")
    }

    /** Muda a ação que está a decorrer, para o chat mostrar o que ela vai fazendo. */
    private fun updateRunningStep(generation: Long, change: (AgentStep) -> AgentStep) = updateChat(generation, persistConversation = false) { current ->
        val index = current.messages.indexOfLast { message -> message.steps.any { it.state == AgentStepState.RUNNING || it.state == AgentStepState.WAITING_APPROVAL } }
        if (index < 0) return@updateChat current
        current.copy(messages = current.messages.toMutableList().apply {
            this[index] = this[index].let { message ->
                message.copy(steps = message.steps.map { if (it.state == AgentStepState.RUNNING || it.state == AgentStepState.WAITING_APPROVAL) change(it) else it })
            }
        })
    }

    private suspend fun executeWorkspaceTool(
        root: File?,
        call: WorkspaceToolCall,
        provider: ProviderConfig,
        buildProject: suspend (String) -> String,
        openFile: (File) -> Unit,
        generation: Long,
        onProgress: (String) -> Unit = {},
    ): String {
        if (!isCurrentConversation(generation)) return "Turno cancelado após mudar de conversa."
        when (call.name) {
            "build_project" -> return buildProject(call.text("variant").ifBlank { "debug" })
            "web_search" -> return searchWeb(provider, call.query.trim())
            "web_fetch" -> {
                val url = call.text("url").trim()
                if (!url.startsWith("https://") && !url.startsWith("http://")) return "Erro: indica um endereço https completo."
                val page = SafePageFetcher().fetch(url) ?: return "Erro: não foi possível abrir $url. Pode exigir sessão, não ser texto ou estar bloqueada."
                return "Página $url\n\n" + page.take(40_000) + if (page.length > 40_000) "\n[página cortada]" else ""
            }
            "load_skill" -> return skillStore.open(call.text("name"), call.text("file"), com.amatchstudio.code.ide.UbuntuAndroidInstaller(getApplication()).isInstalled())
            "browser" -> {
                val action = call.text("action").trim().lowercase()
                if (_state.value.mode == AgentMode.PLAN && action in setOf("click", "type", "download")) return "Erro: no modo só planear podes pesquisar e ler páginas, mas não carregar, escrever nem transferir."
                val reply = AgentBrowser.run(getApplication(), action, call.text("target").ifBlank { call.text("url") }, call.text("text"), call.flag("enter"), approved = action == "download" && _state.value.mode == AgentMode.EDITS, folder = root?.let { File(it, "downloads") })
                val question = reply.approval ?: return reply.text
                updateChat(generation) { it.copy(pendingQuestion = AgentQuestion(question, listOf(ALLOW, "Não"), false)) }
                return reply.text
            }
            "run_subagent" -> return runSubagent(root, provider, call.text("prompt").ifBlank { call.query }, generation, onProgress)
            "ask_user" -> {
                val options = call.strings("options").distinct().take(5)
                if (call.text("question").isBlank()) return "Erro: falta a pergunta."
                updateChat(generation) { it.copy(pendingQuestion = AgentQuestion(call.text("question").trim(), options, call.flag("multiple"))) }
                return "À espera da resposta."
            }
            "github_api" -> if (root == null) return "Erro: nenhum projeto está aberto."
        }
        if (call.name == "create_project") {
            val projectsRoot = File(getApplication<Application>().filesDir, "projects")
            val allowedRoot = runCatching { projectsRoot.canonicalFile }.getOrNull()
            val requestedRoot = runCatching { root?.canonicalFile }.getOrNull()
            if (allowedRoot == null || requestedRoot != allowedRoot) {
                return "Erro: create_project só pode ser usado no Terminal global, fora de um projeto aberto."
            }
            return runCatching {
                val name = call.text("project_name").trim()
                val packageName = call.text("package_name").trim().ifBlank { ProjectNames.suggestPackage(name) }
                val templateId = call.text("template_id").trim().ifBlank { ProjectTemplates.KOTLIN }
                val created = ProjectTemplates.create(
                    templateId = templateId,
                    name = name,
                    packageName = packageName,
                    projectsRoot = projectsRoot,
                )
                "Projeto '${created.name}' criado com o modelo '$templateId'. Caminho na aba Projects: ${created.absolutePath}. O projeto já pode ser atualizado pelo agente ou aberto no editor."
            }.getOrElse { error ->
                "Não foi possível criar o projeto: ${error.message ?: error.javaClass.simpleName}"
            }
        }
        if (root == null || !root.isDirectory) return "Erro: nenhum projeto está aberto."
        return runCatching {
            when (call.name) {
                "open_file" -> {
                    val path = call.path.trim()
                    if (path.isBlank()) return@runCatching "Erro: indica o caminho relativo do ficheiro."
                    val file = resolveWorkspacePath(root, path)
                    if (!file.isFile || isSensitiveWorkspaceFile(file) || !ProjectFiles.isEditableText(file)) {
                        return@runCatching "Erro: o ficheiro não existe, é binário, demasiado grande ou está protegido."
                    }
                    withContext(Dispatchers.Main) {
                        if (isCurrentConversation(generation)) openFile(file)
                    }
                    "Ficheiro aberto no editor: ${file.relativeTo(root).path.replace(File.separatorChar, '/')}"
                }
                "run_terminal_command" -> {
                    val command = call.text("command").trim()
                    if (command.isBlank()) return@runCatching "Erro: indica o comando a executar."
                    if (command.length > 8_000) return@runCatching "Erro: o comando excede o limite de 8 KB. Escreve um script num ficheiro e executa-o."
                    val canonicalRoot = root.canonicalFile
                    pendingTerminalRoot = canonicalRoot
                    pendingTerminalGeneration = generation
                    updateChat(generation) {
                        it.copy(pendingTerminalCommand = PendingTerminalCommand(command, canonicalRoot.absolutePath, description = call.text("description").trim().take(200)))
                    }
                    "Comando preparado."
                }
                "list_files" -> {
                    val dir = resolveWorkspacePath(root, call.path.ifBlank { "." })
                    if (!dir.isDirectory) return@runCatching "Erro: o caminho não é uma pasta."
                    val excluded = setOf(".git", ".gradle", ".idea", "build", "node_modules", ".kotlin", ".cxx")
                    val entries = dir.walkTopDown()
                        .onEnter { it == dir || (it.name !in excluded && !isSensitiveWorkspaceFile(it)) }
                        .filter { it.isFile && !isSensitiveWorkspaceFile(it) }
                        .take(500)
                        .map { file ->
                            val kind = if (ProjectFiles.isEditableText(file)) "text" else "binary"
                            val relative = file.relativeTo(root).path.replace(File.separatorChar, '/')
                            "$relative  [$kind · ${file.length()} B]"
                        }.toList()
                    if (entries.isEmpty()) "Nenhum ficheiro encontrado nesta pasta."
                    else entries.joinToString("\n")
                }
                "find_files" -> {
                    val pattern = call.text("pattern").ifBlank { call.query }
                    if (pattern.isBlank()) return@runCatching "Erro: indica um padrão, por exemplo **/*.kt."
                    val excluded = setOf(".git", ".gradle", ".idea", "build", "node_modules", ".kotlin", ".cxx")
                    val files = root.walkTopDown().onEnter { it == root || it.name !in excluded }.filter { it.isFile && !isSensitiveWorkspaceFile(it) }.take(20_000).toList()
                    val found = AgentTools.find(root, files, pattern)
                    if (found.isEmpty()) "Nenhum ficheiro casa com $pattern."
                    else found.take(200).joinToString("\n") { it.relativeTo(root).invariantSeparatorsPath } + if (found.size > 200) "\n[mais ${found.size - 200}; aperta o padrão]" else ""
                }
                "search_files" -> {
                    if (call.query.isBlank()) return@runCatching "Erro: query vazia."
                    val scope = if (call.path.isBlank()) root else resolveWorkspacePath(root, call.path)
                    val matches = call.text("glob").takeIf { it.isNotBlank() }?.let(AgentTools::globMatcher)
                    val base = root.canonicalFile
                    val files = (if (scope.isFile) listOf(scope) else ProjectFiles.allTextFiles(scope.canonicalFile, limit = 8_000))
                        .filter { !isSensitiveWorkspaceFile(it) && matches?.invoke(it.relativeTo(base).invariantSeparatorsPath) != false }
                    val result = AgentTools.search(base, files, call.query, call.number("context", 0), call.flag("case_sensitive"), ::redactWorkspaceSecrets)
                    if (result.hits == 0) "Nenhuma ocorrência de ${call.query} em ${files.size} ficheiros." else result.text
                }
                "read_file" -> {
                    val file = resolveWorkspacePath(root, call.path)
                    if (!file.isFile) return@runCatching "Erro: ${call.path} não existe. Usa find_files para o encontrar."
                    if (isSensitiveWorkspaceFile(file)) return@runCatching "Erro: este ficheiro pode ter credenciais e está protegido."
                    if (!ProjectFiles.isEditableText(file)) return@runCatching "Erro: o ficheiro é binário ou demasiado grande."
                    val lines = redactWorkspaceSecrets(file.readText()).removeSuffix("\n").lines()
                    val first = call.number("start_line", 1).coerceIn(1, lines.size)
                    val wanted = call.number("line_count", Int.MAX_VALUE).coerceAtLeast(1)
                    val shown = StringBuilder()
                    var last = first - 1
                    while (last < lines.size && last - first + 1 < wanted && (shown.length < 40_000 || last < first)) {
                        shown.append(last + 1).append('\t').append(lines[last].take(2_000)).append('\n')
                        last++
                    }
                    filesRead[file.path] = file.lastModified()
                    "Ficheiro ${file.relativeTo(root.canonicalFile).invariantSeparatorsPath}, linhas $first a $last de ${lines.size}:\n$shown" +
                        if (last < lines.size) "[continua; usa start_line ${last + 1}]" else ""
                }
                "git_diff" -> {
                    val git = WorkspaceGitManager(getApplication<Application>().filesDir)
                    if (!git.isAvailable()) return@runCatching "Git não está instalado. O utilizador pode instalá-lo no painel Git."
                    val result = git.diff(root, call.flag("staged"))
                    if (!result.successful) "Erro: ${result.output}" else redactWorkspaceSecrets(result.output).ifBlank { "Sem alterações." }.take(48_000)
                }
                "git_status" -> {
                    val app = getApplication<Application>()
                    val git = WorkspaceGitManager(app.filesDir)
                    if (!git.isAvailable()) return@runCatching "Git não está instalado. O utilizador pode instalá-lo no painel Git."
                    val overview = git.overview(root) ?: return@runCatching "O projeto ainda não é um repositório Git."
                    buildString {
                        appendLine("Branch ${overview.branch}; upstream ${overview.upstream ?: "nenhum"}; à frente ${overview.ahead}, atrás ${overview.behind}.")
                        appendLine("Remoto origin: ${overview.remoteUrl?.let { GitHubClient.repositoryOf(it) ?: "outro servidor" } ?: "nenhum"}")
                        if (overview.changes.isEmpty()) appendLine("Árvore de trabalho limpa.")
                        overview.changes.take(200).forEach { appendLine("${it.staged}${it.unstaged} ${it.path}") }
                        append("Consulta somente de leitura; nenhuma alteração foi feita no repositório.")
                    }
                }
                "github_api" -> {
                    val account = GitHubAccount(getApplication())
                    if (account.token.isBlank()) return@runCatching "Erro: a conta do GitHub não está ligada. O utilizador liga-a em Definições > GitHub."
                    if (!account.sharedWithAgents) return@runCatching "Erro: o utilizador desligou o acesso dos agentes ao GitHub."
                    if (!GitHubClient.isApiPath(call.path)) return@runCatching "Erro: path tem de ser um caminho da API, por exemplo /repos/dono/projeto/pulls."
                    when (call.method) {
                        "GET" -> GitHubClient(account.token).request("GET", call.path).let {
                            if (it.length > 24_000) it.take(24_000) + "\n[resposta cortada: usa per_page e page]" else it
                        }
                        "POST", "PATCH", "PUT", "DELETE" -> {
                            if (!isCurrentConversation(generation)) return@runCatching "Turno cancelado após mudar de conversa."
                            pendingTerminalRoot = root.canonicalFile
                            pendingTerminalGeneration = generation
                            val request = GitHubCall(call.method, call.path, call.body)
                            val shown = "GitHub: ${request.method} ${request.path}" + request.body?.let { "\n$it" }.orEmpty()
                            updateChat(generation) {
                                it.copy(pendingTerminalCommand = PendingTerminalCommand(shown, "github.com, conta ${account.user?.login}", request))
                            }
                            "Pedido preparado. É necessária confirmação explícita antes de alterar algo no GitHub."
                        }
                        else -> "Erro: método não suportado."
                    }
                }
                "move_path", "copy_path", "delete_path" -> {
                    val sourcePath = call.path.trim()
                    if (sourcePath.isBlank() || sourcePath == ".") return@runCatching "Erro: não podes mover ou remover a raiz do projeto."
                    val source = resolveWorkspacePath(root, sourcePath)
                    if (!source.exists()) return@runCatching "Erro: a origem não existe."
                    AgentWorkspaceFileOperations.validateTree(source) { candidate ->
                        isSensitiveWorkspaceFile(candidate) ||
                            candidate.name in setOf(".git", ".gradle", ".idea", "build", "node_modules", ".cxx")
                    }
                    val destinationPath = call.destinationPath.trim()
                    if (call.name != "delete_path") {
                        if (destinationPath.isBlank() || destinationPath == ".") {
                            return@runCatching "Erro: indica destination_path relativo ao projeto."
                        }
                        val destination = resolveWorkspacePath(root, destinationPath)
                        if (destination.exists()) return@runCatching "Erro: já existe um item no destino."
                        if (source.isDirectory &&
                            (destination == source || destination.path.startsWith(source.path + File.separator))
                        ) {
                            return@runCatching "Erro: não podes copiar ou mover uma pasta para dentro dela própria."
                        }
                        if (destination == source) return@runCatching "Erro: a origem e o destino são iguais."
                    }
                    if (!isCurrentConversation(generation)) return@runCatching "Turno cancelado após mudar de conversa."
                    pendingWriteRoot = root
                    pendingWriteGeneration = generation
                    val kind = when (call.name) {
                        "move_path" -> "move"
                        "copy_path" -> "copy"
                        else -> "delete"
                    }
                    updateChat(generation) {
                        it.copy(
                            pendingWrite = PendingWorkspaceWrite(
                                path = sourcePath,
                                content = "",
                                replacing = false,
                                kind = kind,
                                destinationPath = destinationPath,
                            ),
                        )
                    }
                    when (call.name) {
                        "move_path" -> "Proposta de mover $sourcePath para $destinationPath preparada. Aguarda aprovação."
                        "copy_path" -> "Proposta de copiar $sourcePath para $destinationPath preparada. Aguarda aprovação."
                        else -> "Proposta de remoção de $sourcePath preparada. O item será recuperável após aprovação."
                    }
                }
                "create_directory" -> {
                    val path = call.path.trim()
                    if (path.isBlank() || path == ".") return@runCatching "Erro: indica o caminho relativo da nova pasta."
                    val target = resolveWorkspacePath(root, path)
                    if (target.exists()) return@runCatching "Erro: já existe um ficheiro ou pasta nesse caminho."
                    if (!isCurrentConversation(generation)) return@runCatching "Turno cancelado após mudar de conversa."
                    pendingWriteRoot = root
                    pendingWriteGeneration = generation
                    updateChat(generation) {
                        it.copy(pendingWrite = PendingWorkspaceWrite(path, "", replacing = false, kind = "directory"))
                    }
                    "Proposta de criação de pasta preparada. Aguarda aprovação antes de alterar a árvore do projeto."
                }
                "edit_file" -> {
                    val file = resolveWorkspacePath(root, call.path)
                    if (!file.isFile) return@runCatching "Erro: ${call.path} não existe. Para criar um ficheiro usa write_file."
                    if (isSensitiveWorkspaceFile(file) || !ProjectFiles.isEditableText(file)) return@runCatching "Erro: ficheiro binário, demasiado grande ou protegido."
                    val current = file.readText()
                    val edit = AgentTools.edit(current, call.text("old_text"), call.text("new_text"), call.flag("replace_all"))
                    val changed = edit.content ?: return@runCatching "Erro: ${edit.error}"
                    proposeWrite(root, generation, PendingWorkspaceWrite(call.path, changed, true, kind = "edit", preview = AgentTools.diff(current, changed)))
                }
                "write_file" -> {
                    if (call.path.isBlank()) return@runCatching "Erro: path vazio."
                    if (call.content.length > 400_000) return@runCatching "Erro: o ficheiro excede 400 KB."
                    val target = resolveWorkspacePath(root, call.path)
                    if (target.isDirectory) return@runCatching "Erro: ${call.path} é uma pasta."
                    if (target.extension.lowercase() == "pdf") return@runCatching "Erro: usa create_pdf para documentos PDF."
                    if (target.isFile && filesRead[target.path] != target.lastModified()) {
                        return@runCatching "Erro: ${call.path} já existe e " + (if (filesRead.containsKey(target.path)) "mudou desde que o leste" else "ainda não o leste") + ". Lê-o primeiro; para mudar só uma parte usa edit_file."
                    }
                    val before = if (target.isFile && ProjectFiles.isEditableText(target)) target.readText() else ""
                    proposeWrite(root, generation, PendingWorkspaceWrite(call.path, call.content, target.exists(), preview = AgentTools.diff(before, call.content)))
                }
                "create_pdf" -> {
                    val path = call.path.trim()
                    if (path.isBlank() || !path.lowercase().endsWith(".pdf")) return@runCatching "Erro: o caminho do PDF deve terminar em .pdf."
                    if (call.content.isBlank() || call.content.length > 500_000) return@runCatching "Erro: conteúdo vazio ou acima de 500 KB."
                    val target = resolveWorkspacePath(root, path)
                    if (target.isDirectory) return@runCatching "Erro: o destino é uma pasta."
                    if (!isCurrentConversation(generation)) return@runCatching "Turno cancelado após mudar de conversa."
                    pendingWriteRoot = root
                    pendingWriteGeneration = generation
                    updateChat(generation) {
                        it.copy(pendingWrite = PendingWorkspaceWrite(path, call.content, target.exists(), kind = "pdf", title = call.text("title")))
                    }
                    "Proposta de PDF preparada. Aguarda a aprovação humana antes de criar o documento."
                }
                else -> "Erro: ferramenta não reconhecida."
            }
        }.getOrElse { error -> if (error is kotlinx.coroutines.CancellationException) throw error else "Erro: ${error.message ?: error.javaClass.simpleName}" }
    }

    private fun proposeWrite(root: File, generation: Long, write: PendingWorkspaceWrite): String {
        pendingWriteRoot = root
        pendingWriteGeneration = generation
        updateChat(generation) { it.copy(pendingWrite = write) }
        return "Alteração preparada."
    }

    /** O motor próprio do fornecedor quando existe; senão Brave com chave, e por fim DuckDuckGo, que não precisa de nenhuma. */
    private fun searchWeb(provider: ProviderConfig, query: String): String {
        if (query.isBlank()) return "Erro: indica o que pesquisar."
        val base = provider.baseUrl.trimEnd('/').lowercase()
        val native = runCatching {
            when {
                provider.format == com.amatchstudio.code.aiclient.ApiFormat.ANTHROPIC -> AnthropicWebSearch().search(provider, query)
                base == "https://api.openai.com/v1" -> OpenAiResponsesWebSearch().search(provider, query)
                base == "https://api.x.ai/v1" -> XaiResponsesWebSearch().search(provider, query)
                else -> null
            }
        }.getOrNull()
        if (native != null) {
            return native.text + native.citations.joinToString("") { "\n- [${it.title}](${it.url})" }.let { if (it.isEmpty()) "" else "\n\nFontes:$it" }
        }
        val key = braveSearchApiKey()
        val hits = CompositeSearchBackend(listOfNotNull(key.takeIf { it.isNotBlank() }?.let { BraveSearchBackend(it) }, DuckDuckGoHtmlSearch())).search(query)
        return "Resultados para $query:\n" + hits.joinToString("\n") { "- [${it.title}](${it.url})\n  ${it.snippet}" } + "\n\nAbre as páginas que interessam com web_fetch e indica as fontes na resposta."
    }

    private val subagentSlots = Semaphore(3)

    /** Um segundo ciclo, só de leitura e com a sua própria conversa: o agente principal recebe apenas a conclusão. */
    private suspend fun runSubagent(root: File?, provider: ProviderConfig, task: String, generation: Long, onProgress: (String) -> Unit): String {
        if (task.isBlank()) return "Erro: falta a tarefa do ajudante."
        return subagentSlots.withPermit {
            val conversation = mutableListOf(
                ChatMessage(ChatMessage.SYSTEM, AgentPrompt.SUBAGENT),
                ChatMessage(ChatMessage.USER, (root?.let { buildWorkspaceSnapshot(it).take(12_000) + "\n\n" } ?: "") + "TAREFA:\n" + task),
            )
            val stop = { stopRequested || !isCurrentConversation(generation) }
            val log = StringBuilder()
            repeat(MAX_SUBAGENT_TURNS) {
                if (stop()) return@withPermit "Erro: interrompido pelo utilizador."
                AgentTasks.compact(conversation)
                val reply = withRetries(4, { !stop() && isRecoverableProviderFailure(it) }, {}) { modelTurn(provider, conversation, AgentTools.reading, stop) }
                val calls = callsOf(reply, conversation)
                if (calls.isEmpty()) return@withPermit "Conclusão do ajudante:\n" + AgentTasks.visibleText(reply.text).ifBlank { "(não devolveu texto)" }
                conversation += ChatMessage(ChatMessage.ASSISTANT, AgentTasks.visibleText(reply.text), toolCalls = calls)
                val results = coroutineScope {
                    calls.map { call ->
                        async(Dispatchers.IO) {
                            val name = AgentTools.canonicalName(call.name)
                            val request = workspaceCall(name, call.arguments)
                            when {
                                AgentTools.reading.none { it.name == name } -> "Erro: $name não está disponível para ajudantes."
                                request == null -> "Erro: os argumentos não eram JSON válido."
                                else -> {
                                    synchronized(log) { log.append(name).append(' ').append(request.summary()).append('\n'); onProgress(log.toString()) }
                                    runCatching { executeWorkspaceTool(root, request, provider, { "" }, {}, generation) }
                                        .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else "Erro: ${it.message}" }
                                }
                            }
                        }
                    }.awaitAll()
                }
                calls.zip(results).forEach { (call, result) -> conversation += ChatMessage(ChatMessage.TOOL, result.ifBlank { "(sem resultado)" }, toolCallId = call.id) }
            }
            "Erro: o ajudante não chegou a uma conclusão em $MAX_SUBAGENT_TURNS rondas."
        }
    }

    fun rejectWorkspaceWrite() {
        val generation = pendingWriteGeneration ?: return
        if (!isCurrentConversation(generation)) return
        pendingWriteRoot = null
        pendingWriteGeneration = null
        updateChat(generation) { it.copy(pendingWrite = null) }
        resumeAgent(REJECTED)
    }

    fun rejectTerminalCommand() {
        val generation = pendingTerminalGeneration ?: return
        if (!isCurrentConversation(generation)) return
        pendingTerminalRoot = null
        pendingTerminalGeneration = null
        updateChat(generation) { it.copy(pendingTerminalCommand = null) }
        resumeAgent(REJECTED)
    }

    fun approveTerminalCommand(always: Boolean = false, onComplete: () -> Unit = {}) {
        val pending = _state.value.pendingTerminalCommand ?: return
        if (always && pending.github == null) _state.update { it.copy(allowedCommands = it.allowedCommands + pending.command) }
        val generation = pendingTerminalGeneration ?: return
        if (!isCurrentConversation(generation)) return
        val root = pendingTerminalRoot ?: return
        pendingTerminalRoot = null
        pendingTerminalGeneration = null
        terminalCancelRequested = false
        updateChat(generation) { it.copy(pendingTerminalCommand = null, sending = true, error = null, agentStatus = null) }
        updateRunningStep(generation) { it.copy(state = AgentStepState.RUNNING) }
        viewModelScope.launch(Dispatchers.IO) {
            var result = ""
            var exitCode: Int? = null
            var timedOut = false
            var cancelled = false
            var processForTurn: Process? = null
            try {
                pending.github?.let { request ->
                    val response = GitHubClient(GitHubAccount(getApplication()).token).request(request.method, request.path, request.body)
                    result = redactWorkspaceSecrets(response.take(24_000)).ifBlank { "Feito." }
                    exitCode = 0
                } ?: run {
                val canonicalRoot = root.canonicalFile
                check(canonicalRoot.isDirectory) { "A pasta do projeto já não está disponível." }
                val app = getApplication<Application>()
                val home = File(app.filesDir, "home").apply { mkdirs() }
                val temporary = File(app.cacheDir, "agent-command-tmp").apply { mkdirs() }
                val toolchain = File(app.filesDir, "toolchain")
                val javaHome = File(toolchain, "java/usr/lib/jvm/java-25-openjdk")
                val path = listOf(
                    File(toolchain, "cpp/usr/bin"), File(toolchain, "git/usr/bin"), File(javaHome, "bin"),
                    File(toolchain, "kotlin/bin"), File(toolchain, "packaging/bin"),
                    File(app.filesDir, "agents/bin"), File("/system/bin"), File("/system/xbin"),
                ).filter { it.isDirectory }.map { it.absolutePath }
                    .plus(System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() })
                    .distinct().joinToString(File.pathSeparator)
                val libraries = listOf(
                    File(toolchain, "cpp/usr/lib"), File(toolchain, "git/usr/lib"), File(javaHome, "lib"), File(javaHome, "lib/server"),
                ).filter { it.isDirectory }.map { it.absolutePath }
                    .plus(System.getenv("LD_LIBRARY_PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() })
                    .distinct().joinToString(File.pathSeparator)
                if (!isCurrentConversation(generation)) return@launch
                val ubuntu = com.amatchstudio.code.ide.UbuntuAndroidInstaller(app)
                val command = if (ubuntu.isInstalled()) {
                    ubuntu.prepareForLaunch()
                    listOf(File(app.filesDir, "agents/bin/ubuntu").path, "/bin/bash", "-lc", pending.command)
                } else listOf("/system/bin/sh", "-c", pending.command)
                val process = ProcessBuilder(command)
                    .directory(canonicalRoot)
                    // Um comando que peça algo pelo teclado acaba logo, em vez de ficar à espera para sempre.
                    .redirectInput(File("/dev/null"))
                    .redirectErrorStream(true)
                    .apply {
                        environment().putAll(GitHubAccount(app).agentEnvironment())
                        environment()["HOME"] = home.absolutePath
                        environment()["TMPDIR"] = temporary.absolutePath
                        environment()["PWD"] = canonicalRoot.absolutePath
                        environment()["PATH"] = path
                        environment()["TERM"] = "xterm-256color"
                        environment()["COLORTERM"] = "truecolor"
                        environment()["TERM_PROGRAM"] = "AMATCH STUDIO CODE"
                        environment()["SHELL"] = "/system/bin/sh"
                        environment()["LANG"] = System.getenv("LANG") ?: "C.UTF-8"
                        if (javaHome.isDirectory) environment()["JAVA_HOME"] = javaHome.absolutePath
                        if (libraries.isNotBlank()) environment()["LD_LIBRARY_PATH"] = libraries
                    }
                    .start()
                processForTurn = process
                approvedTerminalProcess = process
                if (terminalCancelRequested) process.destroy()
                val output = AgentTools.CommandOutput()
                val reader = Thread({
                    var shownAt = 0L
                    runCatching {
                        process.inputStream.reader().use { input ->
                            val buffer = CharArray(4_096)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.append(String(buffer, 0, count))
                                val now = android.os.SystemClock.uptimeMillis()
                                if (now - shownAt > 400) {
                                    shownAt = now
                                    val tail = redactWorkspaceSecrets(output.tail(3_000))
                                    updateRunningStep(generation) { it.copy(output = tail) }
                                }
                            }
                        }
                    }
                }, "amatch-agent-terminal-output").apply { isDaemon = true; start() }
                val finished = process.waitFor(10, java.util.concurrent.TimeUnit.MINUTES)
                if (!finished) {
                    timedOut = true
                    process.destroy()
                    if (!process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroyForcibly()
                } else {
                    exitCode = process.exitValue()
                }
                cancelled = terminalCancelRequested
                reader.join(1_500)
                if (process.isAlive) process.destroyForcibly()
                result = redactWorkspaceSecrets(output.text()).trim().ifBlank { "(sem saída)" }
                }
            } catch (error: Exception) {
                result = "Falha ao executar o comando: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                if (isCurrentConversation(generation) && approvedTerminalProcess === processForTurn) {
                    approvedTerminalProcess = null
                    terminalCancelRequested = false
                }
            }
            if (!isCurrentConversation(generation)) return@launch
            val statusText = when {
                cancelled -> "Comando interrompido pelo utilizador."
                timedOut -> "Comando interrompido pelo limite de 10 minutos."
                exitCode == 0 -> "Comando terminou com código 0."
                exitCode != null -> "Comando terminou com código $exitCode."
                else -> "Não foi possível confirmar o resultado do comando."
            }
            val waiting = resumeAgent((if (exitCode == 0) "" else "Erro: ") + "$statusText\n${result.take(48_000)}")
            updateChat(generation) { it.copy(sending = waiting, agentStatus = null) }
            withContext(Dispatchers.Main) {
                if (isCurrentConversation(generation)) onComplete()
            }
        }
    }

    fun approveWorkspaceWrite(onComplete: () -> Unit = {}) {
        val pending = _state.value.pendingWrite ?: return
        val generation = pendingWriteGeneration ?: return
        if (!isCurrentConversation(generation)) return
        val root = pendingWriteRoot ?: return
        pendingWriteRoot = null
        pendingWriteGeneration = null
        updateChat(generation) {
            it.copy(pendingWrite = null, sending = true, error = null, agentStatus = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            var failure: String? = null
            var verification: String? = null
            var targetFile: File? = null
            var backupFile: File? = null
            var targetExisted = false
            var targetCreated = false
            var operationSource: File? = null
            var operationDestination: File? = null
            var operationBackup: File? = null
            var operationApplied = false
            val treeOperation = pending.kind in setOf("rename", "move", "copy", "delete")

            try {
                if (treeOperation) {
                    val source = resolveWorkspacePath(root, pending.path)
                    operationSource = source
                    if (source == root.canonicalFile || !source.exists()) {
                        throw IllegalArgumentException("A origem não existe ou é a raiz do projeto.")
                    }
                    AgentWorkspaceFileOperations.validateTree(source, ::isSensitiveWorkspaceFile)

                    when (pending.kind) {
                        "delete" -> {
                            val trashRoot = File(getApplication<Application>().filesDir, "agent-rollback/deleted")
                            operationBackup = AgentWorkspaceFileOperations.moveToTrash(source, trashRoot)
                            operationApplied = true
                            verification = "Item removido da árvore e preservado para recuperação privada."
                        }
                        "rename", "move", "copy" -> {
                            val destinationPath = pending.destinationPath.trim()
                            if (destinationPath.isBlank()) throw IllegalArgumentException("O destino está vazio.")
                            val destination = resolveWorkspacePath(root, destinationPath)
                            operationDestination = destination
                            if (destination.exists()) throw IllegalArgumentException("Já existe um item no destino.")
                            if (source.isDirectory &&
                                (destination == source || destination.path.startsWith(source.path + File.separator))
                            ) {
                                throw IllegalArgumentException("Não podes copiar ou mover uma pasta para dentro dela própria.")
                            }
                            destination.parentFile?.mkdirs()
                            if (destination.parentFile?.isDirectory != true) {
                                throw IllegalStateException("Não foi possível preparar a pasta de destino.")
                            }
                            when (pending.kind) {
                                "copy" -> {
                                    // Mark first so a partial recursive copy is removed if a child fails.
                                    operationApplied = true
                                    AgentWorkspaceFileOperations.copy(source, destination)
                                    verification = "Cópia criada; a origem original foi preservada."
                                }
                                else -> {
                                    AgentWorkspaceFileOperations.move(source, destination)
                                    operationApplied = true
                                    verification = if (pending.kind == "rename") {
                                        "Item renomeado e verificado."
                                    } else {
                                        "Item movido e verificado."
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val target = resolveWorkspacePath(root, pending.path)
                    targetFile = target
                    if (pending.kind == "directory") {
                        if (target.exists()) throw IllegalArgumentException("O caminho já existe.")
                        target.parentFile?.mkdirs()
                        if (target.parentFile?.isDirectory != true) throw IllegalStateException("Não foi possível criar as pastas intermédias.")
                        if (!target.mkdirs()) throw IllegalStateException("Não foi possível criar a pasta.")
                        targetCreated = true
                        targetExisted = false
                        verification = "Pasta criada e verificada no workspace."
                    } else {
                        if (target.isDirectory) throw IllegalArgumentException("O destino é uma pasta.")
                        target.parentFile?.mkdirs()
                        if (target.parentFile?.isDirectory != true) throw IllegalStateException("Não foi possível criar a pasta de destino.")

                        targetExisted = target.isFile
                        if (targetExisted) {
                            val backupRoot = File(getApplication<Application>().filesDir, "agent-rollback").apply { mkdirs() }
                            val pathHash = java.security.MessageDigest.getInstance("SHA-256")
                                .digest(pending.path.toByteArray(Charsets.UTF_8))
                                .take(8).joinToString("") { "%02x".format(it) }
                            backupFile = File(backupRoot, "${System.currentTimeMillis()}-$pathHash.bak")
                            target.copyTo(requireNotNull(backupFile), overwrite = false)
                        }
                    }

                    if (pending.kind == "directory") {
                        check(target.isDirectory) { "A pasta não existe após a criação." }
                    } else if (pending.kind == "pdf") {
                        LocalPdfWriter.write(target, pending.title, pending.content)
                        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(getApplication<Application>().applicationContext)
                        com.tom_roush.pdfbox.pdmodel.PDDocument.load(target).use { pdf ->
                            check(pdf.numberOfPages > 0) { "O PDF criado não contém páginas." }
                        }
                    } else {
                        val temp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.amatch-tmp")
                        try {
                            temp.writeText(pending.content, Charsets.UTF_8)
                            try {
                                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                            } catch (_: Exception) {
                                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            }
                        } finally {
                            temp.delete()
                        }
                        check(target.readText(Charsets.UTF_8) == pending.content) {
                            "A validação do conteúdo gravado não corresponde à proposta aprovada."
                        }
                    }

                    if (pending.kind != "directory") {
                        filesRead[target.path] = target.lastModified()
                        val digest = java.security.MessageDigest.getInstance("SHA-256")
                        target.inputStream().buffered().use { input ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                digest.update(buffer, 0, count)
                            }
                        }
                        val hash = digest.digest().joinToString("") { "%02x".format(it) }
                        check(target.isFile) { "O ficheiro não existe após a gravação." }
                        verification = "Verificado no dispositivo: ${target.length()} bytes · SHA-256 $hash."
                    }
                }

                backupFile?.let {
                    val oldBackups = it.parentFile?.listFiles().orEmpty().filter { file -> file.isFile }
                        .sortedByDescending { file -> file.lastModified() }
                    oldBackups.drop(30).forEach { old -> old.delete() }
                }
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
                runCatching {
                    if (treeOperation && operationApplied) {
                        val source = operationSource
                        when (pending.kind) {
                            "copy" -> operationDestination?.takeIf { it.exists() }?.deleteRecursively()
                            "rename", "move" -> {
                                val destination = operationDestination
                                if (source != null && destination?.exists() == true && !source.exists()) {
                                    source.parentFile?.mkdirs()
                                    AgentWorkspaceFileOperations.move(destination, source)
                                }
                            }
                            "delete" -> {
                                val backup = operationBackup
                                if (source != null && backup?.exists() == true && !source.exists()) {
                                    source.parentFile?.mkdirs()
                                    AgentWorkspaceFileOperations.move(backup, source)
                                }
                            }
                        }
                    } else {
                        val target = targetFile
                        if (target != null) {
                            val backup = backupFile
                            if (backup?.isFile == true) {
                                val restoreTemp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.rollback")
                                try {
                                    backup.copyTo(restoreTemp, overwrite = true)
                                    Files.move(restoreTemp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                                } finally {
                                    restoreTemp.delete()
                                }
                            } else if (!targetExisted && (pending.kind != "directory" || targetCreated)) {
                                if (pending.kind == "directory") target.deleteRecursively() else target.delete()
                            }
                        }
                    }
                }
            }
            val report = when {
                failure != null -> "Erro ao alterar ${pending.path}: $failure." +
                    if (operationBackup?.exists() == true) " O item removido continua na área de recuperação." else ""
                pending.kind == "directory" -> "Pasta ${pending.path} criada."
                pending.kind == "rename" -> "${pending.path} passou a chamar-se ${pending.destinationPath}."
                pending.kind == "move" -> "${pending.path} movido para ${pending.destinationPath}."
                pending.kind == "copy" -> "${pending.path} copiado para ${pending.destinationPath}."
                pending.kind == "delete" -> "${pending.path} removido do projeto; há uma cópia na área de recuperação."
                pending.kind == "edit" -> "Ficheiro ${pending.path} alterado:\n${pending.preview.take(6_000)}"
                else -> "Ficheiro ${pending.path} gravado."
            } + verification?.let { "\n$it" }.orEmpty()
            val waiting = resumeAgent(report)
            updateChat(generation) { it.copy(sending = waiting, agentStatus = null, error = if (waiting) null else failure) }
            withContext(Dispatchers.Main) {
                if (isCurrentConversation(generation)) onComplete()
            }
        }
    }

    private fun resolveWorkspacePath(root: File, relativePath: String): File {
        val requested = relativePath.trim().ifBlank { "." }
        if (File(requested).isAbsolute) throw SecurityException("Só são permitidos caminhos relativos ao projeto.")
        val canonicalRoot = root.canonicalFile

        // Reject symbolic links in every path component before canonicalizing. Otherwise
        // canonicalFile would silently follow a symlink and a tree operation could act on
        // content outside the selected workspace.
        var cursor = canonicalRoot
        val segments = requested.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." }
        for (segment in segments) {
            cursor = if (segment == "..") {
                cursor.parentFile ?: canonicalRoot
            } else {
                File(cursor, segment)
            }
            if (java.nio.file.Files.isSymbolicLink(cursor.toPath())) {
                throw SecurityException("Caminhos com links simbólicos não são permitidos nas operações do agente.")
            }
        }

        val target = File(canonicalRoot, requested).canonicalFile
        if (target != canonicalRoot && !target.path.startsWith(canonicalRoot.path + File.separator)) {
            throw SecurityException("O caminho solicitado sai da pasta do projeto.")
        }
        val relative = target.relativeTo(canonicalRoot).path
        val blocked = relative.split(File.separatorChar).any { it in setOf(".git", ".gradle", ".idea", "build", "node_modules") }
        if (blocked || isSensitiveWorkspaceFile(target)) throw SecurityException("Este caminho está protegido.")
        return target
    }

    private fun redactWorkspaceSecrets(content: String): String = AgentTools.redact(content)

    private fun isSensitiveWorkspaceFile(file: File): Boolean = AgentTools.isSensitive(file.name)

    /**
     * Dá ao modelo contexto de leitura do workspace ativo sem expor credenciais.
     * A captura é limitada para proteger RAM, latência e a janela de contexto do provedor.
     */
    private fun buildWorkspaceSnapshot(root: File): String {
        if (!root.isDirectory) return ""
        val excludedDirs = setOf(".git", ".gradle", ".idea", "build", "node_modules", ".kotlin", ".cxx")
        val entries = root.walkTopDown()
            .onEnter { file ->
                file == root || (file.name !in excludedDirs && !isSensitiveWorkspaceFile(file))
            }
            .filter { file ->
                file == root || file.isDirectory || (file.isFile && ProjectFiles.isEditableText(file) && !isSensitiveWorkspaceFile(file))
            }
            .take(500)
            .map { file ->
                val relative = runCatching {
                    if (file == root) "." else file.relativeTo(root).path.replace(File.separatorChar, '/')
                }.getOrDefault(file.name)
                if (file.isDirectory) "$relative/" else relative
            }
            .toList()

        return buildString {
            appendLine("MAPA DO WORKSPACE ATIVO (apenas caminhos; nenhum conteúdo de ficheiro é anexado automaticamente):")
            entries.forEach { appendLine(it) }
            append("Entradas listadas: ").append(entries.size)
                .append(". Para ler conteúdo usa read_file; para procurar usa search_files; para explorar subpastas usa list_files. ")
                .append("Pastas de build/cache e caminhos sensíveis foram excluídos.")
        }.take(24_000)
    }
}

/** Um servidor ocupado ou uma falha de rede de segundos não deve parar um trabalho a meio. */
internal suspend fun <T> withRetries(attempts: Int, mayRetry: (Exception) -> Boolean, onWait: () -> Unit, block: suspend () -> T): T {
    var wait = 2_000L
    repeat(attempts - 1) {
        try {
            return block()
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException || !mayRetry(failure)) throw failure
            onWait()
            kotlinx.coroutines.delay(wait)
            // Quem parou durante a espera não quer mais um pedido.
            if (!mayRetry(failure)) throw failure
            wait *= 3
        }
    }
    return block()
}
