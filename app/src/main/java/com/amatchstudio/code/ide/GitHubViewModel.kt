package com.amatchstudio.code.ide

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amatchstudio.code.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class GitHubSection(val label: String) { PULLS("Pull requests"), ISSUES("Issues"), ACTIONS("Actions") }

data class GitHubUiState(
    val user: GitHubUser? = null,
    val sharedWithAgents: Boolean = true,
    /** Entrada com o navegador disponível nesta versão da app. */
    val deviceLogin: Boolean = false,
    val code: GitHubDeviceCode? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val repositories: List<GitHubRepository> = emptyList(),
    val hasMore: Boolean = false,
    /** Nome completo do repositório que está a ser clonado. */
    val cloning: String? = null,
    val opened: GitHubRepository? = null,
    val section: GitHubSection = GitHubSection.PULLS,
    val items: List<GitHubItem>? = null,
)

class GitHubViewModel(application: Application) : AndroidViewModel(application) {
    private val account = GitHubAccount(application)
    private val clientId = application.getString(R.string.github_client_id)
    private val projects = File(application.filesDir, "projects")
    private val _state = MutableStateFlow(
        GitHubUiState(user = account.user, sharedWithAgents = account.sharedWithAgents, deviceLogin = clientId.isNotBlank()),
    )
    val state: StateFlow<GitHubUiState> = _state.asStateFlow()
    private var login: Job? = null
    private var page = 1

    private fun client() = GitHubClient(account.token)

    private fun launchRequest(work: suspend () -> Unit): Job = viewModelScope.launch(Dispatchers.IO) {
        _state.update { it.copy(busy = true, error = null) }
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(error = if (error is GitHubException) error.message else "Não foi possível contactar o GitHub: ${error.message ?: error.javaClass.simpleName}") }
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    fun signInWithToken(token: String) {
        launchRequest { accept(token.trim()) }
    }

    private fun accept(token: String) {
        require(token.isNotBlank() && token.none(Char::isWhitespace)) { "O token não pode ter espaços." }
        val user = GitHubClient(token).user()
        account.save(token, user)
        _state.update { it.copy(user = user, code = null) }
        loadPage(1)
    }

    fun signInWithBrowser(openBrowser: (String) -> Unit) {
        login?.cancel()
        login = launchRequest {
            val device = GitHubDeviceLogin(clientId)
            val code = device.start()
            _state.update { it.copy(code = code) }
            openBrowser(code.verificationUrl)
            var interval = code.intervalSeconds
            val deadline = System.currentTimeMillis() + code.expiresInSeconds * 1_000L
            while (System.currentTimeMillis() < deadline) {
                delay(interval * 1_000L)
                when (val answer = device.poll(code)) {
                    is GitHubDeviceLogin.Poll.Granted -> return@launchRequest accept(answer.token)
                    is GitHubDeviceLogin.Poll.Waiting -> if (answer.slowDown) interval += 5
                    is GitHubDeviceLogin.Poll.Refused -> { _state.update { it.copy(code = null) }; error(answer.message) }
                }
            }
            _state.update { it.copy(code = null) }
            error("O código expirou. Pede outro.")
        }
    }

    fun cancelSignIn() {
        login?.cancel()
        _state.update { it.copy(code = null) }
    }

    fun signOut() {
        account.clear()
        _state.value = GitHubUiState(sharedWithAgents = account.sharedWithAgents, deviceLogin = clientId.isNotBlank())
    }

    fun shareWithAgents(share: Boolean) {
        account.sharedWithAgents = share
        _state.update { it.copy(sharedWithAgents = share) }
    }

    fun loadRepositories() {
        if (_state.value.user != null && !_state.value.busy) launchRequest { loadPage(1) }
    }

    fun loadMore() {
        if (!_state.value.busy) launchRequest { loadPage(page + 1) }
    }

    private fun loadPage(number: Int) {
        val found = client().repositories(number)
        page = number
        _state.update {
            it.copy(
                repositories = if (number == 1) found else (it.repositories + found).distinctBy(GitHubRepository::fullName),
                hasMore = found.size == GitHubClient.PAGE_SIZE,
            )
        }
    }

    fun projectFor(repository: GitHubRepository): File = File(projects, repository.name)

    fun clone(repository: GitHubRepository, onCloned: (File) -> Unit) {
        if (_state.value.cloning != null) return
        launchRequest {
            _state.update { it.copy(cloning = repository.fullName) }
            try {
                GitInstaller.ensure(getApplication())
                val git = WorkspaceGitManager(getApplication<Application>().filesDir, account::gitEnvironment)
                projects.mkdirs()
                val destination = projectFor(repository)
                val result = git.clone(repository.cloneUrl, destination)
                check(result.successful) { result.output.trim() }
                viewModelScope.launch(Dispatchers.Main) { onCloned(destination) }
            } finally {
                _state.update { it.copy(cloning = null) }
            }
        }
    }

    fun open(repository: GitHubRepository?) {
        _state.update { it.copy(opened = repository, items = null, error = null) }
        if (repository != null) show(_state.value.section)
    }

    fun show(section: GitHubSection) {
        val repository = _state.value.opened ?: return
        _state.update { it.copy(section = section, items = null) }
        launchRequest {
            val items = when (section) {
                GitHubSection.PULLS -> client().pullRequests(repository.fullName)
                GitHubSection.ISSUES -> client().issues(repository.fullName)
                GitHubSection.ACTIONS -> client().workflowRuns(repository.fullName)
            }
            _state.update { if (it.opened == repository && it.section == section) it.copy(items = items) else it }
        }
    }
}
