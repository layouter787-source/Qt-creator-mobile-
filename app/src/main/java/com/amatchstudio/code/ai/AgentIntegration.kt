package com.amatchstudio.code.ai

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class ExternalAgent(val id: String, val label: String, val executable: String) {
    CODEX("codex", "Codex", "codex"),
    CLAUDE_CODE("claude-code", "Claude Code", "claude"),
    ANTIGRAVITY("antigravity", "Antigravity", "agy");

    companion object {
        fun fromId(id: String): ExternalAgent? = entries.firstOrNull { it.id == id }
    }
}

data class AgentExecutableState(
    val agent: ExternalAgent,
    val executable: File? = null,
    val available: Boolean = false,
    val compatible: Boolean? = null,
    val authenticated: Boolean? = null,
    val detail: String = "A verificar…",
) {
    val readyToRun: Boolean get() = available && compatible == true
}

data class AgentInvocation(
    val command: List<String>,
    val stdin: String? = null,
    val environment: Map<String, String> = emptyMap(),
)
data class AgentTaskSummary(
    val id: String,
    val title: String,
    val status: String,
    val activeAgent: String,
    val lastSummary: String,
    val updatedAt: Long,
)
data class AgentInteractiveLaunch(
    val agent: ExternalAgent,
    val invocation: AgentInvocation,
    val taskId: String,
    val workspace: File,
    val loginOnly: Boolean = false,
    val environment: Map<String, String> = emptyMap(),
    val proxyLeaseId: String? = null,
)
data class AgentConsoleLine(val id: Long, val stream: String, val text: String)

data class AgentTuiState(
    val providers: List<AgentExecutableState> = ExternalAgent.entries.map { AgentExecutableState(it) },
    val selectedAgentId: String = ExternalAgent.CODEX.id,
    val autoMode: Boolean = false,
    val input: String = "",
    val lines: List<AgentConsoleLine> = emptyList(),
    val running: Boolean = false,
    val status: String = "Pronto",
    val error: String? = null,
    val taskId: String? = null,
    val taskTitle: String? = null,
    val lastExitCode: Int? = null,
    val startNewTask: Boolean = false,
    val taskHistory: List<AgentTaskSummary> = emptyList(),
    val claudeInstallInProgress: Boolean = false,
    val claudeInstallStatus: String = "",
) {
    val selectedAgent: ExternalAgent
        get() = ExternalAgent.fromId(selectedAgentId) ?: ExternalAgent.CODEX
    val selectedExecutable: AgentExecutableState?
        get() = providers.firstOrNull { it.agent.id == selectedAgentId }
}

/** Estado operacional neutro para transferir trabalho entre fornecedores, sem copiar memória privada. */
class AgentContinuityStore(context: Context) {
    private val directory = File(context.filesDir, "agent-continuity").apply { mkdirs() }

    private fun workspaceDigest(root: File): String {
        val canonical = root.canonicalFile.absolutePath
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun fileFor(root: File): File =
        File(directory, workspaceDigest(root) + ".json")

    private fun historyDirectoryFor(root: File): File =
        File(directory, workspaceDigest(root) + "-history").apply { mkdirs() }

    private fun archive(root: File, task: JSONObject) {
        val id = task.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val timestamp = task.optLong("updatedAt", System.currentTimeMillis())
        val destination = File(historyDirectoryFor(root), "$timestamp-$id.json")
        if (!destination.exists()) write(destination, JSONObject(task.toString()))
    }

    private fun summary(task: JSONObject): AgentTaskSummary =
        AgentTaskSummary(
            id = task.optString("id"),
            title = task.optString("title", "Tarefa sem título"),
            status = task.optString("status", "UNKNOWN"),
            activeAgent = task.optString("activeAgent"),
            lastSummary = task.optString("lastSummary"),
            updatedAt = task.optLong("updatedAt", task.optLong("createdAt")),
        )

    @Synchronized
    fun beginOrContinue(
        root: File,
        prompt: String,
        agentId: String,
        startNew: Boolean = false,
    ): String {
        require(root.isDirectory) { "O diretório de trabalho não existe." }
        val file = fileFor(root)
        if (startNew) {
            read(file)?.let { previous -> archive(root, previous) }
        }
        val task = (if (startNew) null else read(file)) ?: JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("root", root.canonicalPath)
            put("title", prompt.trim().take(120))
            put("createdAt", System.currentTimeMillis())
            put("prompts", JSONArray())
            put("events", JSONArray())
            put("status", "PAUSED")
        }
        task.put("previousAgent", task.optString("activeAgent", ""))
        task.put("updatedAt", System.currentTimeMillis())
        task.put("status", "ACTIVE")
        task.put("activeAgent", agentId)
        task.getJSONArray("prompts").put(prompt.trim().take(12_000))
        addEvent(task, agentId, "user_prompt", prompt.trim().take(1_000))
        write(file, task)
        return task.getString("id")
    }

    @Synchronized
    fun recordEvent(root: File, taskId: String, agentId: String, type: String, detail: String) {
        val file = fileFor(root)
        val task = read(file) ?: return
        if (task.optString("id") != taskId) return
        addEvent(task, agentId, type, detail.take(4_000))
        task.put("updatedAt", System.currentTimeMillis())
        write(file, task)
    }

    @Synchronized
    fun recordSession(root: File, taskId: String, agentId: String, sessionId: String) {
        val file = fileFor(root)
        val task = read(file) ?: return
        if (task.optString("id") != taskId) return
        val sessions = task.optJSONObject("sessions") ?: JSONObject()
        sessions.put(agentId, sessionId)
        task.put("sessions", sessions)
        task.put("updatedAt", System.currentTimeMillis())
        write(file, task)
    }

    @Synchronized
    fun finish(root: File, taskId: String, agentId: String, summary: String, exitCode: Int?) {
        val file = fileFor(root)
        val task = read(file) ?: return
        if (task.optString("id") != taskId) return
        task.put("lastSummary", summary.take(8_000))
        task.put("lastExitCode", exitCode ?: JSONObject.NULL)
        task.put("status", if (exitCode == 0) "PAUSED" else "NEEDS_ATTENTION")
        task.put("updatedAt", System.currentTimeMillis())
        addEvent(task, agentId, "agent_finished", summary.take(1_000))
        write(file, task)
    }

    @Synchronized
    fun currentTask(root: File): JSONObject? = read(fileFor(root))

    @Synchronized
    fun recentTasks(root: File, limit: Int = 12): List<AgentTaskSummary> {
        val tasks = mutableListOf<JSONObject>()
        read(fileFor(root))?.let(tasks::add)
        historyDirectoryFor(root).listFiles { file -> file.isFile && file.extension == "json" }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .take(50)
            .forEach { file -> read(file)?.let(tasks::add) }
        return tasks.map(::summary)
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
            .take(limit)
    }

    @Synchronized
    fun restoreTask(root: File, taskId: String): Boolean {
        require(root.isDirectory) { "O diretório de trabalho não existe." }
        val currentFile = fileFor(root)
        val current = read(currentFile)
        if (current?.optString("id") == taskId) return true

        val archivedFile = historyDirectoryFor(root)
            .listFiles { file -> file.isFile && file.extension == "json" }
            .orEmpty()
            .firstOrNull { file -> read(file)?.optString("id") == taskId }
            ?: return false
        val archived = read(archivedFile) ?: return false
        current?.let { archive(root, it) }
        archived.put("status", if (archived.optString("status") == "ACTIVE") "PAUSED" else archived.optString("status"))
        archived.put("updatedAt", System.currentTimeMillis())
        archived.put("restoredAt", System.currentTimeMillis())
        write(currentFile, archived)
        return true
    }

    @Synchronized
    fun previousAgent(root: File, taskId: String): String? {
        val task = read(fileFor(root)) ?: return null
        if (task.optString("id") != taskId) return null
        return task.optString("previousAgent").takeIf { it.isNotBlank() }
    }

    @Synchronized
    fun sessionId(root: File, taskId: String, agentId: String): String? {
        val task = read(fileFor(root)) ?: return null
        if (task.optString("id") != taskId) return null
        return task.optJSONObject("sessions")?.optString(agentId)?.takeIf { it.isNotBlank() && it != "null" }
    }

    @Synchronized
    fun handoffPrompt(root: File, taskId: String, nextAgentId: String): String {
        val task = read(fileFor(root)) ?: return ""
        if (task.optString("id") != taskId) return ""
        val prompts = task.optJSONArray("prompts") ?: JSONArray()
        val events = task.optJSONArray("events") ?: JSONArray()
        val sessions = task.optJSONObject("sessions") ?: JSONObject()
        return buildString {
            appendLine("CONTEXTO DE CONTINUIDADE DO AMATCH STUDIO CODE")
            appendLine("Este pacote transfere o trabalho entre agentes; não contém a memória privada do agente anterior.")
            appendLine("Tarefa: " + task.optString("title"))
            appendLine("Estado: " + task.optString("status"))
            appendLine("Agente anterior: " + task.optString("previousAgent").ifBlank { "nenhum" })
            appendLine("Agente atual: " + nextAgentId)
            appendLine("IDs de sessão conhecidos: " + sessions)
            appendLine()
            appendLine("Pedidos do utilizador:")
            for (i in 0 until (prompts.length() - 1).coerceAtLeast(0)) appendLine("- " + prompts.optString(i))
            appendLine()
            appendLine("Eventos recentes:")
            val start = (events.length() - 60).coerceAtLeast(0)
            for (i in start until events.length()) {
                val event = events.optJSONObject(i) ?: continue
                appendLine("- [" + event.optString("agent") + "/" + event.optString("type") + "] " + event.optString("detail"))
            }
            appendLine()
            appendLine("Último resumo: " + task.optString("lastSummary", "Ainda não existe resumo."))
            appendLine("Retoma com segurança: inspeciona o workspace e o Git; o disco é a fonte da verdade; não repitas trabalho concluído; não apagues alterações não confirmadas; verifica o resultado.")
        }
    }

    private fun addEvent(task: JSONObject, agent: String, type: String, detail: String) {
        val events = task.optJSONArray("events") ?: JSONArray().also { task.put("events", it) }
        events.put(JSONObject()
            .put("at", System.currentTimeMillis())
            .put("agent", agent)
            .put("type", type)
            .put("detail", detail))
        if (events.length() > 160) {
            val trimmed = JSONArray()
            for (i in (events.length() - 160) until events.length()) trimmed.put(events.get(i))
            task.put("events", trimmed)
        }
    }

    private fun read(file: File): JSONObject? =
        runCatching { if (file.isFile) JSONObject(file.readText()) else null }.getOrNull()

    private fun write(file: File, task: JSONObject) {
        val temporary = File(file.parentFile, "." + file.name + "." + System.nanoTime() + ".tmp")
        temporary.writeText(task.toString())
        if (!temporary.renameTo(file)) {
            file.writeText(temporary.readText())
            temporary.delete()
        }
    }
}

/** Verifica autenticação sem ler nem apresentar tokens ou credenciais. */
object AgentAuthProbe {
    fun check(
        state: AgentExecutableState,
        environment: Map<String, String> = emptyMap(),
    ): AgentExecutableState {
        if (!state.readyToRun) return state.copy(authenticated = null)
        val executable = state.executable ?: return state.copy(authenticated = null)
        val command = when (state.agent) {
            ExternalAgent.CODEX -> listOf(executable.absolutePath, "login", "status")
            ExternalAgent.CLAUDE_CODE -> listOf(executable.absolutePath, "auth", "status")
            ExternalAgent.ANTIGRAVITY -> listOf(executable.absolutePath, "login", "--status")
        }
        var process: Process? = null
        var outputDrainer: Thread? = null
        return try {
            val builder = ProcessBuilder(command).redirectErrorStream(true)
            builder.environment().putAll(environment)
            val child = builder.start()
            process = child
            // Descartar a saída em paralelo impede que o buffer do processo bloqueie o probe.
            val drainer = Thread {
                runCatching {
                    child.inputStream.use { input ->
                        val buffer = ByteArray(2_048)
                        while (input.read(buffer) >= 0) Unit
                    }
                }
            }.apply {
                name = "amatch-agent-auth-probe"
                isDaemon = true
                start()
            }
            outputDrainer = drainer
            val completed = child.waitFor(7, java.util.concurrent.TimeUnit.SECONDS)
            if (!completed) {
                terminateAgentProbeProcess(child, drainer)
                state.copy(
                    authenticated = null,
                    detail = "CLI encontrado; não foi possível confirmar a autenticação dentro do limite de tempo.",
                )
            } else {
                drainer.join(300)
                val authenticated = child.exitValue() == 0
                state.copy(
                    authenticated = authenticated,
                    detail = if (authenticated) {
                        "Instalado e autenticado. Estado confirmado pelo CLI."
                    } else {
                        "Instalado, mas sem sessão autenticada confirmada. Faz login no próprio CLI."
                    },
                )
            }
        } catch (interrupted: InterruptedException) {
            forceStopAgentProbeProcess(process, outputDrainer)
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (error: Exception) {
            process?.let { child ->
                try {
                    terminateAgentProbeProcess(child, outputDrainer)
                } catch (interrupted: InterruptedException) {
                    forceStopAgentProbeProcess(child, outputDrainer)
                    Thread.currentThread().interrupt()
                    throw interrupted
                } catch (_: Exception) {
                    forceStopAgentProbeProcess(child, outputDrainer)
                }
            }
            state.copy(
                authenticated = null,
                detail = "CLI encontrado, mas o estado da autenticação não pôde ser verificado: " +
                    (error.message ?: error.javaClass.simpleName),
            )
        }
    }
}

private fun terminateAgentProbeProcess(process: Process, outputDrainer: Thread?) {
    try {
        if (process.isAlive) {
            process.destroy()
            if (!process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
        }
        outputDrainer?.join(300)
    } catch (interrupted: InterruptedException) {
        process.destroyForcibly()
        outputDrainer?.interrupt()
        throw interrupted
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}

private fun forceStopAgentProbeProcess(process: Process?, outputDrainer: Thread?) {
    process?.let { child ->
        child.destroyForcibly()
        try {
            if (!child.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                child.destroyForcibly()
                child.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
        } catch (interrupted: InterruptedException) {
            child.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }
    outputDrainer?.interrupt()
}

/** Executar --version confirma ABI/runtime antes de tentar autenticar ou abrir uma TUI. */
object AgentCompatibilityProbe {
    fun check(
        state: AgentExecutableState,
        environment: Map<String, String> = emptyMap(),
        timeoutMs: Long = 5_000,
    ): AgentExecutableState {
        val executable = state.executable ?: return state
        var process: Process? = null
        var outputDrainer: Thread? = null
        return try {
            val builder = ProcessBuilder(executable.absolutePath, "--version").redirectErrorStream(true)
            builder.environment().putAll(environment)
            val child = builder.start()
            process = child
            val drainer = Thread {
                runCatching {
                    child.inputStream.use { input ->
                        val buffer = ByteArray(1_024)
                        while (input.read(buffer) >= 0) Unit
                    }
                }
            }.apply {
                name = "amatch-agent-version-probe"
                isDaemon = true
                start()
            }
            outputDrainer = drainer
            val completed = child.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!completed) {
                terminateAgentProbeProcess(child, drainer)
                state.copy(
                    compatible = false,
                    authenticated = null,
                    detail = "Executável encontrado, mas --version excedeu o limite. Compatibilidade Android não confirmada.",
                )
            } else {
                drainer.join(300)
                val compatible = child.exitValue() == 0
                state.copy(
                    compatible = compatible,
                    authenticated = null,
                    detail = if (compatible) {
                        "Executável encontrado e iniciado neste dispositivo; autenticação ainda por verificar."
                    } else {
                        "Executável encontrado, mas --version terminou com código ${child.exitValue()}. Incompatível neste ambiente."
                    },
                )
            }
        } catch (interrupted: InterruptedException) {
            forceStopAgentProbeProcess(process, outputDrainer)
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (error: Exception) {
            process?.let { child ->
                try {
                    terminateAgentProbeProcess(child, outputDrainer)
                } catch (interrupted: InterruptedException) {
                    forceStopAgentProbeProcess(child, outputDrainer)
                    Thread.currentThread().interrupt()
                    throw interrupted
                } catch (_: Exception) {
                    forceStopAgentProbeProcess(child, outputDrainer)
                }
            }
            state.copy(
                compatible = false,
                authenticated = null,
                detail = "Executável encontrado, mas não iniciou neste Android: " +
                    (error.message ?: error.javaClass.simpleName),
            )
        }
    }

}

/** Só localiza o ficheiro. A ABI e autenticação são verificadas em passos separados. */
object AgentCliLocator {
    fun find(context: Context, agent: ExternalAgent): AgentExecutableState {
        val privateBin = File(context.filesDir, "agents/bin")
        val pathDirs = System.getenv("PATH").orEmpty()
            .split(File.pathSeparator).filter { it.isNotBlank() }.map(::File)
        val executable = (listOf(privateBin) + pathDirs).distinct()
            .map { File(it, agent.executable) }
            .firstOrNull { it.isFile && it.canExecute() }
        val claudeRuntimeReady = agent != ExternalAgent.CLAUDE_CODE ||
            ClaudeCodeAndroidInstaller(context).isInstalled()

        return if (executable != null && claudeRuntimeReady) {
            AgentExecutableState(
                agent = agent,
                executable = executable,
                available = true,
                compatible = null,
                authenticated = null,
                detail = "Executável encontrado; a compatibilidade e autenticação ainda não foram verificadas.",
            )
        } else {
            AgentExecutableState(
                agent = agent,
                executable = null,
                available = false,
                compatible = if (agent == ExternalAgent.CLAUDE_CODE) false else null,
                authenticated = false,
                detail = if (agent == ExternalAgent.CLAUDE_CODE) {
                    "Runtime Claude Code para Android ainda não instalado ou incompleto. Usa Instalar Claude Code."
                } else {
                    "Não encontrado neste ambiente. Instala o CLI oficial num ambiente compatível."
                },
            )
        }
    }
}

object AgentInvocationFactory {
    /**
     * Comando para a TUI oficial de cada fornecedor. É executado dentro da PTY Android,
     * nunca convertido para uma sessão API do amatch.
     */
    fun createInteractive(
        agent: ExternalAgent,
        executable: File,
        workspace: File,
        initialPrompt: String = "",
        sessionId: String? = null,
        resumeLatest: Boolean = false,
    ): AgentInvocation {
        val root = workspace.canonicalFile
        require(root.isDirectory) { "O diretório de trabalho não existe." }
        val command = when (agent) {
            ExternalAgent.CODEX -> listOf(
                executable.absolutePath,
                "--cd", root.absolutePath,
                "--sandbox", "workspace-write",
                "--ask-for-approval", "on-request",
            ) + initialPrompt.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
            ExternalAgent.CLAUDE_CODE -> listOf(executable.absolutePath) +
                (sessionId?.takeIf { it.isNotBlank() }?.let { listOf("--resume", it) } ?: emptyList()) +
                initialPrompt.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
            ExternalAgent.ANTIGRAVITY -> listOf(executable.absolutePath) +
                when {
                    !sessionId.isNullOrBlank() -> listOf("--conversation", sessionId)
                    resumeLatest -> listOf("--continue")
                    else -> emptyList()
                } +
                (if (initialPrompt.isNotBlank()) listOf("-i", initialPrompt) else emptyList())
        }
        return AgentInvocation(command)
    }

    fun create(
        agent: ExternalAgent,
        executable: File,
        workspace: File,
        prompt: String,
        sessionId: String? = null,
        resumeLatest: Boolean = false,
    ): AgentInvocation {
        val root = workspace.canonicalFile
        require(root.isDirectory) { "O diretório de trabalho não existe." }
        return when (agent) {
            ExternalAgent.CODEX -> {
                val prefix = listOf(
                    executable.absolutePath, "exec", "--json",
                    "--cd", root.absolutePath,
                    "--sandbox", "workspace-write",
                    "--ask-for-approval", "on-request",
                )
                val resume = if (sessionId != null) listOf("resume", sessionId) else emptyList()
                AgentInvocation(prefix + resume + listOf("-"), stdin = prompt)
            }
            ExternalAgent.CLAUDE_CODE -> {
                val resumeArgs = if (sessionId != null) listOf("--resume", sessionId) else emptyList()
                AgentInvocation(
                    listOf(executable.absolutePath) + resumeArgs +
                        listOf("-p", prompt, "--output-format", "stream-json", "--verbose"),
                )
            }
            ExternalAgent.ANTIGRAVITY -> {
                val resumeArgs = when {
                    !sessionId.isNullOrBlank() -> listOf("--conversation", sessionId)
                    resumeLatest -> listOf("--continue")
                    else -> emptyList()
                }
                AgentInvocation(
                    listOf(executable.absolutePath) + resumeArgs +
                        listOf("-p", prompt, "--output-format", "stream-json"),
                )
            }
        }
    }
}

/**
 * Captura estado Git sem ler conteúdo de ficheiros. O checkpoint ajuda outro fornecedor
 * a perceber o que já foi alterado antes de receber uma transferência de tarefa.
 */
object WorkspaceCheckpointInspector {
    fun capture(workspace: File): String {
        val root = runCatching { workspace.canonicalFile }.getOrNull()
            ?: return "Workspace indisponível."
        if (!root.isDirectory) return "Workspace indisponível."

        val topLevel = runGit(root, listOf("rev-parse", "--show-toplevel"))
            ?: return "Git não disponível neste ambiente; inspeciona os ficheiros diretamente."
        if (topLevel.first != 0) {
            return "Workspace sem repositório Git detetável; inspeciona os ficheiros diretamente."
        }

        val status = runGit(root, listOf("status", "--short", "--branch"))
        val diff = runGit(root, listOf("diff", "--stat", "HEAD"))
        val staged = runGit(root, listOf("diff", "--cached", "--stat"))
        return buildString {
            appendLine("Raiz Git: " + topLevel.second.trim().take(500))
            appendLine("git status --short --branch:")
            appendLine(status?.second?.ifBlank { "(sem alterações reportadas)" } ?: "(estado indisponível)")
            appendLine("git diff --stat HEAD:")
            appendLine(diff?.second?.ifBlank { "(sem diff não confirmado)" } ?: "(diff indisponível)")
            appendLine("git diff --cached --stat:")
            appendLine(staged?.second?.ifBlank { "(sem alterações staged)" } ?: "(diff staged indisponível)")
        }.take(3_800)
    }

    private fun runGit(workspace: File, arguments: List<String>): Pair<Int, String>? {
        return runCatching {
            val process = ProcessBuilder(
                listOf("git", "-C", workspace.absolutePath) + arguments,
            ).redirectErrorStream(true).start()
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            synchronized(output) {
                                if (output.length < 4_000) output.append(line.take(500)).append('\n')
                            }
                        }
                    }
                }
            }.apply {
                name = "amatch-workspace-checkpoint"
                isDaemon = true
                start()
            }
            val finished = process.waitFor(2_500, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            }
            runCatching { reader.join(350) }
            val code = if (finished) process.exitValue() else 124
            val text = synchronized(output) { output.toString() }.take(4_000)
            code to text
        }.getOrNull()
    }
}

class AgentProcessRunner {
    private val activeProcess = AtomicReference<Process?>(null)

    fun stop() {
        activeProcess.getAndSet(null)?.let { process ->
            runCatching { process.destroy() }
            runCatching {
                if (!process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroyForcibly()
            }
        }
    }

    suspend fun run(
        invocation: AgentInvocation,
        workspace: File,
        onLine: (String, String) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val builder = ProcessBuilder(invocation.command).directory(workspace.canonicalFile)
        builder.environment().putAll(invocation.environment)
        val process = builder.start()
        activeProcess.set(process)
        try {
            coroutineScope {
                // Consumir stdout/stderr em paralelo com o envio da instrução evita bloquear
                // quando o agente produz muitos eventos enquanto ainda lê o prompt.
                val stdout = async(Dispatchers.IO) { drain(process.inputStream, "OUT", onLine) }
                val stderr = async(Dispatchers.IO) { drain(process.errorStream, "ERR", onLine) }
                val input = launch(Dispatchers.IO) {
                    try {
                        if (invocation.stdin != null) {
                            process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                                writer.write(invocation.stdin)
                                writer.newLine()
                                writer.flush()
                            }
                        } else {
                            process.outputStream.close()
                        }
                    } catch (error: Exception) {
                        if (process.isAlive) {
                            onLine("ERR", "Falha ao enviar a instrução ao agente: " +
                                (error.message ?: error.javaClass.simpleName))
                        }
                    }
                }
                val code = process.waitFor()
                input.join()
                stdout.await()
                stderr.await()
                code
            }
        } catch (cancelled: CancellationException) {
            runCatching { process.destroy() }
            runCatching {
                if (!process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroyForcibly()
            }
            throw cancelled
        } finally {
            activeProcess.compareAndSet(process, null)
        }
    }

    private fun drain(stream: java.io.InputStream, channel: String, onLine: (String, String) -> Unit) {
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { line -> onLine(channel, line.take(8_000)) }
        }
    }
}

class AgentTuiViewModel(application: Application) : AndroidViewModel(application) {
    private val continuity = AgentContinuityStore(application)
    private val runner = AgentProcessRunner()
    private val _state = MutableStateFlow(AgentTuiState())
    val state: StateFlow<AgentTuiState> = _state.asStateFlow()
    private var runningJob: Job? = null
    private var nextLineId = 1L

    init { refreshProviders() }

    fun refreshProviders() {
        val app = getApplication<Application>()
        _state.update {
            it.copy(providers = ExternalAgent.entries.map { agent ->
                AgentExecutableState(agent = agent, detail = "A verificar executável e autenticação…")
            })
        }
        viewModelScope.launch {
            val checked = coroutineScope {
                ExternalAgent.entries.map { agent ->
                    async(Dispatchers.IO) {
                        val executable = AgentCliLocator.find(app, agent)
                        if (agent == ExternalAgent.CLAUDE_CODE && executable.available) {
                            val lease = ClaudeCodeAndroidProxyManager.open()
                            try {
                                val compatible = AgentCompatibilityProbe.check(executable, lease.environment)
                                AgentAuthProbe.check(compatible, lease.environment)
                            } finally {
                                ClaudeCodeAndroidProxyManager.close(lease.id)
                            }
                        } else {
                            AgentAuthProbe.check(AgentCompatibilityProbe.check(executable))
                        }
                    }
                }.map { it.await() }
            }
            _state.update { it.copy(providers = checked) }
        }
    }

    fun installClaudeCodeRuntime() {
        if (_state.value.claudeInstallInProgress) return
        val app = getApplication<Application>()
        _state.update {
            it.copy(
                claudeInstallInProgress = true,
                claudeInstallStatus = "A preparar o runtime ARM64…",
                error = null,
                status = "A instalar Claude Code para Android",
            )
        }
        viewModelScope.launch {
            try {
                val result = ClaudeCodeAndroidInstaller(app).install { progress ->
                    _state.update { state -> state.copy(claudeInstallStatus = progress) }
                }
                _state.update {
                    it.copy(
                        claudeInstallInProgress = false,
                        claudeInstallStatus = "Claude Code ${result.version} instalado e validado (--version).",
                        status = "Runtime Claude Code preparado",
                    )
                }
                refreshProviders()
            } catch (failure: Exception) {
                _state.update {
                    it.copy(
                        claudeInstallInProgress = false,
                        claudeInstallStatus = "A instalação não foi concluída.",
                        status = "Falha ao instalar Claude Code",
                        error = failure.message ?: failure.javaClass.simpleName,
                    )
                }
            }
        }
    }

    fun setAutoMode(enabled: Boolean) {
        _state.update { current ->
            val ready = current.providers.any { it.readyToRun && it.authenticated == true }
            if (enabled && !ready) {
                current.copy(
                    autoMode = false,
                    error = "O modo Auto precisa de pelo menos um agente instalado e autenticado.",
                )
            } else {
                current.copy(autoMode = enabled, error = null)
            }
        }
    }

    fun selectAgent(id: String) {
        if (ExternalAgent.fromId(id) != null) {
            _state.update { it.copy(selectedAgentId = id, autoMode = false, error = null) }
        }
    }

    fun setInput(value: String) { _state.update { it.copy(input = value) } }

    fun toggleNewTask() {
        _state.update { it.copy(startNewTask = !it.startNewTask, error = null) }
    }

    fun refreshTaskHistory(workspace: File) {
        val root = runCatching { workspace.canonicalFile }.getOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val history = continuity.recentTasks(root)
            _state.update { it.copy(taskHistory = history) }
        }
    }

    fun restoreTask(workspace: File, taskId: String) {
        val root = runCatching { workspace.canonicalFile }.getOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val restored = runCatching { continuity.restoreTask(root, taskId) }.getOrDefault(false)
            val task = if (restored) continuity.currentTask(root) else null
            _state.update { current ->
                if (task == null) {
                    current.copy(error = "Não foi possível restaurar essa tarefa.")
                } else {
                    current.copy(
                        taskId = task.optString("id"),
                        taskTitle = task.optString("title"),
                        startNewTask = false,
                        lines = emptyList(),
                        status = "Tarefa restaurada · verifica o workspace antes de continuar",
                        error = null,
                    )
                }
            }
            refreshTaskHistory(root)
        }
    }

    fun stop() {
        runner.stop()
        runningJob?.cancel()
        _state.update { it.copy(running = false, status = "Interrompido pelo utilizador") }
    }

    /**
     * Prepara o lançamento da TUI original do fornecedor numa sessão PTY independente.
     * Retorna null se o executável/autenticação ainda não estiverem confirmados.
     */
    /**
     * Abre o onboarding/login oficial do CLI, sem criar uma tarefa de programação.
     * A autenticação continua a ser gerida pelo fornecedor.
     */
    fun createLoginLaunch(workspace: File): AgentInteractiveLaunch? {
        val root = runCatching { workspace.canonicalFile }.getOrNull()
        if (root == null || !root.isDirectory) {
            _state.update { it.copy(error = "O diretório de trabalho não existe.") }
            return null
        }
        val selected = _state.value.selectedExecutable
        val executable = selected?.executable
        if (selected == null || !selected.readyToRun || executable == null) {
            _state.update { it.copy(error = "O CLI deste agente não está instalado neste ambiente.") }
            return null
        }
        val invocation = when (selected.agent) {
            ExternalAgent.CODEX -> AgentInvocation(listOf(executable.absolutePath, "login"))
            ExternalAgent.CLAUDE_CODE,
            ExternalAgent.ANTIGRAVITY -> AgentInvocation(listOf(executable.absolutePath))
        }
        val proxyLease = if (selected.agent == ExternalAgent.CLAUDE_CODE) {
            runCatching { ClaudeCodeAndroidProxyManager.open() }.getOrElse { failure ->
                _state.update { it.copy(error = "Não foi possível iniciar a ponte de rede do Claude: ${failure.message}") }
                return null
            }
        } else null
        _state.update {
            it.copy(
                status = "A abrir autenticação oficial · " + selected.agent.label,
                error = null,
                lastExitCode = null,
            )
        }
        return AgentInteractiveLaunch(
            agent = selected.agent,
            invocation = invocation,
            taskId = "",
            workspace = root,
            loginOnly = true,
            environment = proxyLease?.environment.orEmpty(),
            proxyLeaseId = proxyLease?.id,
        )
    }

    fun createInteractiveLaunch(workspace: File): AgentInteractiveLaunch? {
        val current = _state.value
        if (current.running) {
            _state.update { it.copy(error = "Termina primeiro a execução headless atual.") }
            return null
        }
        val root = runCatching { workspace.canonicalFile }.getOrNull()
        if (root == null || !root.isDirectory) {
            _state.update { it.copy(error = "O diretório de trabalho não existe.") }
            return null
        }

        val authenticated = current.providers
            .filter { it.readyToRun && it.authenticated == true }
            .map { it.agent.id }
            .toSet()
        val agentId = if (current.autoMode) {
            LocalAgentOrchestrator.chooseExternalAgent(
                authenticated,
                current.input.trim(),
                hasWorkspace = true,
            )
        } else current.selectedAgent.id

        val agent = agentId?.let(ExternalAgent::fromId)
        val executableState = agent?.let { selected ->
            current.providers.firstOrNull { it.agent == selected }
        }?.takeIf {
            it.readyToRun && it.executable != null &&
                (!current.autoMode || it.authenticated == true)
        }
        val executable = executableState?.executable
        if (agent == null || executable == null) {
            _state.update {
                it.copy(error = "A TUI nativa exige um CLI instalado e com autenticação confirmada.")
            }
            return null
        }

        val initialPrompt = current.input.trim()
        val taskDescription = initialPrompt.ifBlank { "Sessão interativa no Terminal · " + agent.label }
        val taskId = runCatching {
            continuity.beginOrContinue(root, taskDescription, agent.id, startNew = current.startNewTask)
        }.getOrElse { failure ->
            _state.update { it.copy(error = failure.message ?: "Não foi possível guardar a tarefa.") }
            return null
        }
        val sameAgent = continuity.previousAgent(root, taskId) == agent.id
        val sessionId = if (sameAgent) continuity.sessionId(root, taskId, agent.id) else null
        val resumeLatest = sameAgent && agent == ExternalAgent.ANTIGRAVITY
        val invocation = runCatching {
            AgentInvocationFactory.createInteractive(
                agent = agent,
                executable = executable,
                workspace = root,
                initialPrompt = initialPrompt,
                sessionId = sessionId,
                resumeLatest = resumeLatest,
            )
        }.getOrElse { failure ->
            _state.update { it.copy(error = failure.message ?: "Não foi possível preparar a TUI.") }
            return null
        }

        val proxyLease = if (agent == ExternalAgent.CLAUDE_CODE) {
            runCatching { ClaudeCodeAndroidProxyManager.open() }.getOrElse { failure ->
                _state.update { it.copy(error = "Não foi possível iniciar a ponte de rede do Claude: ${failure.message}") }
                return null
            }
        } else null
        continuity.recordEvent(root, taskId, agent.id, "interactive_tui_started", "TUI nativa iniciada em " + root.absolutePath)
        _state.update {
            it.copy(
                input = "",
                selectedAgentId = agent.id,
                taskId = taskId,
                taskTitle = continuity.currentTask(root)?.optString("title"),
                status = "A abrir TUI nativa · " + agent.label,
                error = null,
                lastExitCode = null,
                startNewTask = false,
            )
        }
        refreshTaskHistory(root)
        return AgentInteractiveLaunch(
            agent = agent,
            invocation = invocation,
            taskId = taskId,
            workspace = root,
            environment = proxyLease?.environment.orEmpty(),
            proxyLeaseId = proxyLease?.id,
        )
    }

    fun reportInteractiveLaunchError(message: String) {
        _state.update {
            it.copy(
                status = "Falha ao abrir a TUI nativa",
                error = message,
            )
        }
    }

    fun finishInteractiveLaunch(launch: AgentInteractiveLaunch, exitCode: Int?) {
        ClaudeCodeAndroidProxyManager.close(launch.proxyLeaseId)
        if (launch.loginOnly) {
            _state.update {
                it.copy(
                    status = "Fluxo de autenticação encerrado",
                    lastExitCode = exitCode,
                )
            }
            refreshProviders()
            return
        }
        val summary = if (exitCode == null) {
            "Sessão TUI encerrada ou interrompida pelo utilizador."
        } else {
            "Sessão TUI terminada com código de saída $exitCode."
        }
        continuity.finish(launch.workspace, launch.taskId, launch.agent.id, summary, exitCode)
        _state.update {
            it.copy(
                status = if (exitCode == 0) "TUI terminada · tarefa guardada" else "TUI encerrada",
                lastExitCode = exitCode,
            )
        }
        refreshTaskHistory(launch.workspace)
    }

    fun send(workspace: File) {
        val current = _state.value
        val prompt = current.input.trim()
        if (prompt.isEmpty() || current.running) return

        val authenticatedIds = current.providers
            .filter { it.readyToRun && it.authenticated == true }
            .map { it.agent.id }
            .toSet()
        val agentCandidates = if (current.autoMode) {
            LocalAgentOrchestrator.rankExternalAgents(
                availableAgentIds = authenticatedIds,
                prompt = prompt,
                hasWorkspace = true,
            )
        } else {
            listOf(current.selectedAgent.id)
        }
        val selectedAgent: ExternalAgent = agentCandidates.firstNotNullOfOrNull(ExternalAgent::fromId)
            ?: run {
                _state.update {
                    it.copy(error = "Nenhum agente adequado está autenticado. Faz login no próprio CLI ou seleciona um agente autenticado.")
                }
                return
            }

        val selectedState = current.providers.firstOrNull { it.agent == selectedAgent }
        val executableState: AgentExecutableState = selectedState?.takeIf {
            it.readyToRun && it.authenticated == true && it.executable != null
        } ?: run {
            _state.update {
                it.copy(error = selectedState?.detail ?: "O agente selecionado não está instalado e autenticado neste ambiente.")
            }
            return
        }
        val selectedExecutable: File = executableState.executable ?: return

        val root = runCatching { workspace.canonicalFile }.getOrNull()
        if (root == null || !root.isDirectory) {
            _state.update { it.copy(error = "O diretório de trabalho não existe.") }
            return
        }

        val taskId = runCatching {
            continuity.beginOrContinue(root, prompt, selectedAgent.id, startNew = current.startNewTask)
        }.getOrElse { failure ->
            _state.update { state ->
                state.copy(error = failure.message ?: "Não foi possível guardar a tarefa.")
            }
            return
        }
        val sameAgent = continuity.previousAgent(root, taskId) == selectedAgent.id
        val nativeSessionId = if (sameAgent) continuity.sessionId(root, taskId, selectedAgent.id) else null
        val resumeLatest = sameAgent && selectedAgent == ExternalAgent.ANTIGRAVITY
        val handoff = if (sameAgent && (nativeSessionId != null || resumeLatest)) {
            ""
        } else {
            continuity.handoffPrompt(root, taskId, selectedAgent.id)
        }
        val fullPrompt = if (handoff.isBlank()) prompt else {
            handoff + "\n\nNOVA INSTRUÇÃO DO UTILIZADOR:\n" + prompt
        }
        val initialInvocation = runCatching {
            AgentInvocationFactory.create(
                selectedAgent,
                selectedExecutable,
                root,
                fullPrompt,
                nativeSessionId,
                resumeLatest,
            )
        }.getOrElse { failure ->
            _state.update { state ->
                state.copy(error = failure.message ?: "Não foi possível preparar o agente.")
            }
            return
        }

        _state.update {
            it.copy(
                input = "",
                running = true,
                status = if (current.autoMode) {
                    "Auto escolheu " + selectedAgent.label + " · perfil " + LocalAgentOrchestrator.profile(prompt, true)
                } else {
                    "A iniciar " + selectedAgent.label + "…"
                },
                error = null,
                taskId = taskId,
                selectedAgentId = selectedAgent.id,
                taskTitle = continuity.currentTask(root)?.optString("title"),
                lastExitCode = null,
                startNewTask = false,
            ).appendLine("USER", prompt)
        }
        refreshTaskHistory(root)

        runningJob = viewModelScope.launch {
            var activeAgent = selectedAgent
            var lastExitCode = -1
            val allCaptured = StringBuilder()
            continuity.recordEvent(root, taskId, selectedAgent.id, "agent_started", "Execução iniciada em " + root.absolutePath)

            try {
                for ((candidateIndex, candidateId) in agentCandidates.withIndex()) {
                    val candidate = ExternalAgent.fromId(candidateId) ?: continue
                    val candidateState = current.providers.firstOrNull { it.agent == candidate } ?: continue
                    val executable = candidateState.executable ?: continue
                    if (!candidateState.readyToRun || candidateState.authenticated != true) continue

                    val invocation = if (candidate == selectedAgent && candidateIndex == 0) {
                        initialInvocation
                    } else {
                        val transferNote = "Continua a tarefa anterior do AMATCH STUDIO CODE. O agente anterior (" +
                            activeAgent.label + ") terminou com uma falha recuperável de serviço/limite. " +
                            "Inspeciona o workspace e o Git, preserva alterações existentes, identifica o que já foi concluído e continua a partir do ponto atual. " +
                            "Não repitas o projeto desde o início."
                        continuity.beginOrContinue(root, transferNote, candidate.id)
                        val transfer = continuity.handoffPrompt(root, taskId, candidate.id)
                        val nextPrompt = if (transfer.isBlank()) transferNote else {
                            transfer + "\n\nINSTRUÇÃO DE CONTINUIDADE:\n" + transferNote
                        }
                        AgentInvocationFactory.create(candidate, executable, root, nextPrompt)
                    }

                    activeAgent = candidate
                    _state.update { state ->
                        state.copy(
                            selectedAgentId = candidate.id,
                            status = if (candidateIndex == 0) {
                                state.status
                            } else {
                                "A continuar automaticamente com " + candidate.label + "…"
                            },
                        ).appendLine(
                            "SYSTEM",
                            if (candidateIndex == 0) {
                                "A iniciar " + candidate.label
                            } else {
                                "Transferência de contexto para " + candidate.label
                            },
                        )
                    }
                    continuity.recordEvent(root, taskId, candidate.id, "agent_started", "A executar " + candidate.label)

                    val proxyLease = if (candidate == ExternalAgent.CLAUDE_CODE) {
                        ClaudeCodeAndroidProxyManager.open()
                    } else null
                    val invocationWithEnvironment = invocation.copy(
                        environment = com.amatchstudio.code.ide.GitHubAccount(getApplication()).agentEnvironment() + invocation.environment + proxyLease?.environment.orEmpty(),
                    )
                    val attemptOutput = StringBuilder()
                    try {
                        lastExitCode = runner.run(invocationWithEnvironment, root) { stream, line ->
                        synchronized(allCaptured) {
                            if (allCaptured.length < 48_000) allCaptured.append(line).append('\n')
                        }
                        synchronized(attemptOutput) {
                            if (attemptOutput.length < 24_000) attemptOutput.append(line).append('\n')
                        }
                        val sessionId = extractSessionId(line)
                        if (sessionId != null) continuity.recordSession(root, taskId, candidate.id, sessionId)
                        continuity.recordEvent(
                            root,
                            taskId,
                            candidate.id,
                            if (stream == "ERR") "stderr" else "output",
                            line,
                        )
                        _state.update { state -> state.appendLine(stream, line) }
                        }
                    } finally {
                        ClaudeCodeAndroidProxyManager.close(proxyLease?.id)
                    }

                    val attemptText = synchronized(attemptOutput) { attemptOutput.toString() }
                    val workspaceCheckpoint = withContext(Dispatchers.IO) {
                        WorkspaceCheckpointInspector.capture(root)
                    }
                    continuity.recordEvent(
                        root,
                        taskId,
                        candidate.id,
                        "workspace_checkpoint",
                        workspaceCheckpoint,
                    )
                    if (lastExitCode == 0) break

                    val recoverable = current.autoMode &&
                        candidateIndex < agentCandidates.lastIndex &&
                        isRecoverableAgentFailure(lastExitCode, attemptText)
                    if (!recoverable) break

                    continuity.recordEvent(
                        root,
                        taskId,
                        candidate.id,
                        "agent_fallback",
                        "Falha recuperável detetada. Preparada transferência para o próximo CLI autenticado.",
                    )
                    _state.update { state ->
                        state.copy(status = "Limite ou indisponibilidade detetada · a selecionar outro agente…")
                            .appendLine("SYSTEM", "A tentar o próximo agente autenticado.")
                    }
                }

                val summary = synchronized(allCaptured) { allCaptured.toString().takeLast(8_000) }
                continuity.finish(root, taskId, activeAgent.id, summary, lastExitCode)
                _state.update { state ->
                    state.copy(
                        running = false,
                        status = if (lastExitCode == 0) {
                            "Execução terminada · verifica o resultado"
                        } else {
                            "O agente terminou com erro"
                        },
                        lastExitCode = lastExitCode,
                    ).appendLine(
                        "SYSTEM",
                        "Último agente: " + activeAgent.label + " · código de saída: " + lastExitCode +
                            ". O resultado precisa de revisão.",
                    )
                }
                refreshTaskHistory(root)
            } catch (cancelled: CancellationException) {
                val summary = synchronized(allCaptured) { allCaptured.toString().takeLast(8_000) }
                withContext(NonCancellable + Dispatchers.IO) {
                    continuity.recordEvent(root, taskId, activeAgent.id, "cancelled", "Execução cancelada pelo utilizador.")
                    continuity.finish(
                        root,
                        taskId,
                        activeAgent.id,
                        summary.ifBlank { "Execução interrompida antes de produzir saída." },
                        null,
                    )
                }
                _state.update { it.copy(running = false, status = "Interrompido pelo utilizador") }
                refreshTaskHistory(root)
                throw cancelled
            } catch (failure: Exception) {
                withContext(NonCancellable + Dispatchers.IO) {
                    continuity.recordEvent(
                        root,
                        taskId,
                        activeAgent.id,
                        "launch_error",
                        failure.message ?: failure.javaClass.simpleName,
                    )
                    continuity.finish(
                        root,
                        taskId,
                        activeAgent.id,
                        failure.message ?: failure.javaClass.simpleName,
                        1,
                    )
                }
                _state.update { state ->
                    state.copy(
                        running = false,
                        status = "Falha ao executar o agente",
                        error = failure.message ?: failure.javaClass.simpleName,
                    ).appendLine("ERR", failure.message ?: failure.javaClass.simpleName)
                }
                refreshTaskHistory(root)
            }
        }
    }

    private fun isRecoverableAgentFailure(exitCode: Int, output: String): Boolean {
        if (exitCode == 0) return false
        val text = output.lowercase()
        val recoverableSignals = listOf(
            "rate limit",
            "rate_limit",
            "quota exceeded",
            "quota_exceeded",
            "usage limit",
            "usage_limit",
            "token limit",
            "resource exhausted",
            "too many requests",
            "http 429",
            "status 429",
            "capacity",
            "overloaded",
            "temporarily unavailable",
            "service unavailable",
            "http 500",
            "http 502",
            "http 503",
            "http 504",
            "http 529",
        )
        return recoverableSignals.any(text::contains)
    }

    private fun extractSessionId(line: String): String? = runCatching {
        val json = JSONObject(line)
        listOf("thread_id", "session_id", "sessionId", "threadId").firstNotNullOfOrNull { key ->
            json.optString(key).takeIf { it.isNotBlank() && it != "null" }
        }
    }.getOrNull()

    private fun AgentTuiState.appendLine(stream: String, text: String): AgentTuiState =
        copy(lines = (lines + AgentConsoleLine(nextLineId++, stream, text)).takeLast(900))

    override fun onCleared() {
        runner.stop()
        super.onCleared()
    }
}
