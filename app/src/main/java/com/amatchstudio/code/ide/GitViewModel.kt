package com.amatchstudio.code.ide

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class GitUiState(
    val project: File? = null,
    val installed: Boolean = false,
    /** 0..1 enquanto o Git é instalado. */
    val installProgress: Float? = null,
    /** O que está a acontecer agora; null quando não há nada em curso. */
    val activity: String? = null,
    val loaded: Boolean = false,
    /** null com [loaded]: a pasta ainda não é um repositório. */
    val overview: GitOverview? = null,
    val message: GitMessage? = null,
    val needsIdentity: Boolean = false,
    val diff: Pair<GitChange, String>? = null,
    /** Sobe quando o Git pode ter mudado ficheiros do projeto. */
    val filesRevision: Int = 0,
)

data class GitMessage(val title: String, val detail: String, val failed: Boolean)

/** O estado do repositório do projeto aberto e as operações sobre ele, uma de cada vez. */
class GitViewModel(application: Application) : AndroidViewModel(application) {
    private val account = GitHubAccount(application)
    private val git = WorkspaceGitManager(application.filesDir, account::gitEnvironment)
    private val _state = MutableStateFlow(GitUiState(installed = git.isAvailable()))
    val state: StateFlow<GitUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var pendingCommit: String? = null

    init {
        viewModelScope.launch { GitInstaller.progress.collect { value -> _state.update { it.copy(installProgress = value) } } }
    }

    fun open(project: File?) {
        if (_state.value.project != project) _state.value = GitUiState(project = project, installed = git.isAvailable(), installProgress = _state.value.installProgress)
        if (git.isAvailable()) refresh() else install()
    }

    fun install() {
        if (_state.value.installProgress != null) return
        _state.update { it.copy(message = null) }
        viewModelScope.launch {
            val failure = runCatching { GitInstaller.ensure(getApplication()) }.exceptionOrNull()
            if (failure is CancellationException) throw failure
            _state.update {
                it.copy(
                    installed = git.isAvailable(),
                    message = failure?.let { error -> GitMessage("O Git não foi instalado", error.message ?: error.javaClass.simpleName, failed = true) },
                )
            }
            if (failure == null) refresh()
        }
    }

    fun refresh() {
        val project = _state.value.project ?: return
        if (job?.isActive == true || !git.isAvailable()) return
        job = viewModelScope.launch(Dispatchers.IO) { load(project) }
    }

    private fun load(project: File) {
        val result = runCatching { git.overview(project) }
        _state.update { current ->
            if (current.project != project) current
            else current.copy(
                loaded = true, installed = true, overview = result.getOrNull(),
                message = result.exceptionOrNull()?.let { GitMessage("Não foi possível ler o repositório", it.message.orEmpty(), failed = true) } ?: current.message,
            )
        }
    }

    /** Corre [action] e volta a ler o estado; [done] é a mensagem quando corre bem (null: não diz nada). */
    private fun perform(activity: String, done: String?, changesFiles: Boolean = false, action: (File) -> GitCommandResult) {
        val project = _state.value.project ?: return
        if (job?.isActive == true) return
        _state.update { it.copy(activity = activity, message = null) }
        job = viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                val result = action(project)
                if (result.successful) done?.let { GitMessage(it, "", failed = false) }
                else GitMessage("$activity: não foi possível", result.output.trim().ifBlank { "O Git terminou com o código ${result.exitCode}." }, failed = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                GitMessage("$activity: não foi possível", error.message ?: error.javaClass.simpleName, failed = true)
            }
            load(project)
            if (changesFiles) _state.update { it.copy(filesRevision = it.filesRevision + 1) }
            _state.update { if (it.project == project) it.copy(activity = null, message = message ?: it.message) else it.copy(activity = null) }
        }
    }

    fun initialize() = perform("Criar repositório", "Repositório criado.") { git.initialize(it) }

    fun toggle(change: GitChange) = perform("Escolher ficheiro", null) {
        if (change.isStaged && !change.hasUnstaged) git.unstage(it, change.path) else git.stage(it, change.path)
    }

    fun toggleAll(select: Boolean) = perform("Escolher ficheiros", null) { if (select) git.stageAll(it) else git.unstageAll(it) }

    fun commit(message: String) {
        val project = _state.value.project ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (!git.hasIdentity(project)) {
                pendingCommit = message
                _state.update { it.copy(needsIdentity = true) }
            } else {
                perform("Commit", "Commit criado.") { git.commitChanges(it, message) }
            }
        }
    }

    fun setIdentity(name: String, email: String) {
        val message = pendingCommit
        dismissIdentity()
        perform("Commit", "Commit criado.") { root ->
            val saved = git.setIdentity(root, name, email)
            if (saved.successful && message != null) git.commitChanges(root, message) else saved
        }
    }

    fun dismissIdentity() {
        pendingCommit = null
        _state.update { it.copy(needsIdentity = false) }
    }

    fun push() = perform("Enviar", "Commits enviados.") { git.push(it) }
    fun pull() = perform("Receber", "O projeto está atualizado.", changesFiles = true) { git.pullFastForward(it) }
    fun createBranch(name: String) = perform("Criar branch", "Branch $name criada.") { git.createBranch(it, name) }
    fun switchBranch(name: String) = perform("Mudar de branch", "Agora em $name.", changesFiles = true) { git.switchBranch(it, name) }

    /** Cria o repositório no GitHub, liga-o ao projeto e envia os commits. */
    fun publish(name: String, isPrivate: Boolean) = perform("Publicar no GitHub", "Projeto publicado no GitHub.") { root ->
        check(git.overview(root)?.commits?.isNotEmpty() == true) { "Cria primeiro um commit: um repositório sem commits não tem nada para enviar." }
        val repository = GitHubClient(account.token).createRepository(name.trim(), isPrivate)
        val linked = git.setOrigin(root, repository.cloneUrl)
        if (linked.successful) git.push(root) else linked
    }

    fun createPullRequest(title: String, body: String) = perform("Pull request", "Pull request aberto no GitHub.") { root ->
        val current = checkNotNull(git.overview(root))
        val name = checkNotNull(current.remoteUrl?.let(GitHubClient::repositoryOf)) { "O projeto não está ligado ao GitHub." }
        val pushed = git.push(root)
        if (!pushed.successful) return@perform pushed
        val client = GitHubClient(account.token)
        GitCommandResult(0, client.createPullRequest(name, title.trim(), body, current.branch, client.repository(name).defaultBranch))
    }

    fun showDiff(change: GitChange) {
        val project = _state.value.project ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val text = runCatching { git.fileDiff(project, change) }.getOrElse { it.message.orEmpty() }
            _state.update { it.copy(diff = change to text) }
        }
    }

    fun closeDiff() = _state.update { it.copy(diff = null) }
    fun dismissMessage() = _state.update { it.copy(message = null) }
}
