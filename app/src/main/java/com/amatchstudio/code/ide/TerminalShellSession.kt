package com.amatchstudio.code.ide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Process
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory
import org.connectbot.terminal.ModifierManager

data class TerminalSessionStatus(
    val running: Boolean = true,
    val exitCode: Int? = null,
    val error: String? = null,
    val workingDirectory: String? = null,
    val shellIntegrationActive: Boolean = false,
    val commandRunning: Boolean = false,
    val lastCommandExitCode: Int? = null,
    val startedAt: Long = System.currentTimeMillis(),
)

/**
 * Sessao de shell sobre um PTY nativo (C++: app/src/main/cpp/pty_core.cpp).
 *
 * Por que o terminal anterior travava e fechava o app (ANR):
 *  1. um `synchronized(ioLock)` era segurado DURANTE leitura e escrita nativas. Se o filho parava de
 *     ler a entrada (ex.: colar texto grande), a escrita bloqueava com o lock; o filho, por sua vez,
 *     bloqueava escrevendo a saida porque ninguem lia (o leitor esperava o mesmo lock): deadlock;
 *  2. o `resize` — chamado pela thread principal durante o layout — pedia esse mesmo lock, entao a
 *     UI congelava e o Android matava o app;
 *  3. cada bloco de saida era entregue ao emulador na thread principal sem pausa, o que sufocava a
 *     UI com saida volumosa.
 *
 * Agora: nenhuma chamada nativa bloqueia alem de um limite curto, nao ha lock durante E/S, o
 * `resize` e instantaneo e a saida chega ao emulador em lotes, com pausa entre eles e contrapressao
 * (se o emulador estiver lento, o PTY enche e o proprio filho espera).
 */
class TerminalShellSession private constructor(
    val id: String,
    val workspace: File,
    private val appContext: Context,
    private val onCommandSubmitted: () -> Unit,
    val profile: TerminalProfileKind,
    initialTitle: String,
    initialHandle: Long,
) {
    private val closed = AtomicBoolean(false)
    private val handle = AtomicLong(initialHandle)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inputQueue = TerminalInputQueue(INPUT_QUEUE_CAPACITY, MAX_PENDING_INPUT_BYTES)
    private val outputQueue = Channel<ByteArray>(OUTPUT_QUEUE_CAPACITY)
    private val _status = MutableStateFlow(TerminalSessionStatus())
    val status: StateFlow<TerminalSessionStatus> = _status.asStateFlow()
    private val shellIntegrationCwdSeen = AtomicBoolean(false)
    private val shellIntegration = TerminalShellIntegrationParser(::onShellIntegrationEvent)

    var title by mutableStateOf(initialTitle)
        private set

    fun rename(newTitle: String) {
        val normalized = newTitle.trim().replace(Regex("[\\r\\n\\t]"), " ")
            .take(40)
        if (normalized.isNotBlank()) title = normalized
    }

    private fun onShellIntegrationEvent(event: TerminalShellIntegrationEvent) {
        if (event.workingDirectory != null) shellIntegrationCwdSeen.set(true)
        _status.update { current ->
            current.copy(
                workingDirectory = event.workingDirectory ?: current.workingDirectory,
                shellIntegrationActive = current.shellIntegrationActive ||
                    event.workingDirectory != null || event.commandRunning != null || event.exitCode != null,
                commandRunning = event.commandRunning ?: current.commandRunning,
                lastCommandExitCode = event.exitCode ?: current.lastCommandExitCode,
            )
        }
    }

    @Volatile private var lastRows = 0
    @Volatile private var lastColumns = 0

    lateinit var emulator: TerminalEmulator
        private set

    @Volatile
    var lastCopiedSelection: String = ""
        private set

    private fun installEmulator() {
        emulator = TerminalEmulatorFactory.create(
            initialRows = 30,
            initialCols = 96,
            defaultForeground = Color(0xFFD7DCE5),
            defaultBackground = Color(0xFF111318),
            onKeyboardInput = { bytes -> enqueueInput(bytes) },
            onResize = { dimensions ->
                resize(dimensions.rows, dimensions.columns)
            },
            onClipboardCopy = { copiedText ->
                lastCopiedSelection = copiedText
                val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Terminal", copiedText))
            },
        )
    }

    private fun enqueueInput(bytes: ByteArray) {
        if (closed.get() || bytes.isEmpty()) return
        when (inputQueue.offer(bytes)) {
            TerminalInputQueue.OfferResult.ACCEPTED -> Unit
            TerminalInputQueue.OfferResult.CAPACITY_EXCEEDED -> {
                _status.update { it.copy(error = INPUT_QUEUE_FULL_ERROR) }
                return
            }
            TerminalInputQueue.OfferResult.CLOSED -> return
        }
        _status.update {
            if (it.error == INPUT_QUEUE_FULL_ERROR) it.copy(error = null) else it
        }
        if (bytes.any { it == 10.toByte() || it == 13.toByte() }) {
            runCatching { onCommandSubmitted() }
        }
    }

    fun sendControlBytes(bytes: ByteArray) {
        enqueueInput(bytes)
    }

    fun interrupt() {
        // Writing VINTR through the PTY line discipline targets the current foreground job.
        enqueueInput(byteArrayOf(3))
    }

    /** Instantaneo (ioctl): seguro de chamar da thread principal durante o layout. */
    fun resize(rows: Int, columns: Int) {
        val safeRows = rows.coerceIn(2, 200)
        val safeColumns = columns.coerceIn(2, 400)
        if (safeRows == lastRows && safeColumns == lastColumns) return
        val current = handle.get()
        if (current != 0L && !closed.get()) {
            lastRows = safeRows
            lastColumns = safeColumns
            runCatching { TerminalPtyBridge.resize(current, safeRows, safeColumns) }
        }
    }

    private fun startWorkers() {
        // Consulta o cwd do shell sem analisar o prompt nem interferir no fluxo de entrada/saída.
        scope.launch {
            while (!closed.get()) {
                val current = handle.get()
                if (current == 0L) break
                if (!shellIntegrationCwdSeen.get()) {
                    val directory = runCatching { TerminalPtyBridge.currentDirectory(current) }.getOrNull()
                    if (!directory.isNullOrBlank()) {
                        _status.update {
                            if (it.workingDirectory == directory) it
                            else it.copy(workingDirectory = directory)
                        }
                    }
                }
                delay(WORKING_DIRECTORY_POLL_MILLIS)
            }
        }

        // Entrada: escreve no PTY; cada chamada nativa espera ate ~250 ms e devolve o que coube.
        scope.launch {
            inputWorker@ while (!closed.get()) {
                val bytes = inputQueue.receive() ?: break
                var writeFailed = false
                try {
                    var offset = 0
                    while (offset < bytes.size && !closed.get()) {
                        val current = handle.get()
                        if (current == 0L) break
                        val remaining = bytes.size - offset
                        val written = TerminalPtyBridge.write(current, bytes, offset, remaining)
                        if (written < 0 || written > remaining) {
                            if (!closed.get()) _status.update { it.copy(error = INPUT_WRITE_ERROR) }
                            writeFailed = true
                            break
                        }
                        offset += written
                        if (written == 0) delay(5) // o filho nao esta lendo agora; nao gira em falso
                    }
                } finally {
                    inputQueue.release(bytes)
                }
                if (writeFailed) {
                    inputQueue.cancel()
                    break@inputWorker
                }
            }
        }

        // Saida (1/2): le do PTY e entrega a uma fila limitada. Se a fila encher, esta coroutine
        // suspende, o PTY enche e o proprio programa filho espera: contrapressao natural.
        scope.launch {
            val buffer = ByteArray(READ_BUFFER_BYTES)
            try {
                while (!closed.get()) {
                    val current = handle.get()
                    if (current == 0L) break
                    val count = TerminalPtyBridge.read(current, buffer, READ_POLL_MILLIS)
                    when {
                        count > 0 -> {
                            shellIntegration.accept(buffer, count)
                            outputQueue.send(buffer.copyOf(count))
                        }
                        count == 0 -> Unit
                        else -> {
                            if (!closed.get()) reportExit(current)
                            break
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _status.update {
                    it.copy(running = false, error = error.message ?: error.javaClass.simpleName)
                }
            } finally {
                outputQueue.close()
            }
        }

        // Saida (2/2): junta blocos e entrega ao emulador na thread principal, com uma pausa curta
        // entre lotes para a UI desenhar quadros mesmo com saida continua.
        scope.launch {
            val batch = ByteArrayOutputStream(MAX_BATCH_BYTES)
            for (first in outputQueue) {
                batch.reset()
                batch.write(first)
                while (batch.size() < MAX_BATCH_BYTES) {
                    val next = outputQueue.tryReceive().getOrNull() ?: break
                    batch.write(next)
                }
                val bytes = batch.toByteArray()
                withContext(Dispatchers.Main.immediate) {
                    if (!closed.get()) emulator.writeInput(bytes, 0, bytes.size)
                }
                delay(BATCH_PAUSE_MILLIS)
            }
        }
    }

    private suspend fun reportExit(current: Long) {
        var exitCode = -1
        repeat(20) {
            if (exitCode < 0) {
                exitCode = TerminalPtyBridge.waitForExit(current, 100)
                if (exitCode < 0) delay(50)
            }
        }
        _status.update {
            it.copy(
                running = false,
                exitCode = exitCode.takeIf { value -> value >= 0 },
                error = if (exitCode < 0) {
                    "O shell fechou, mas o código de saída não foi disponibilizado."
                } else null,
            )
        }
    }

    /** Nao bloqueante: o encerramento do shell (SIGHUP -> SIGTERM -> SIGKILL) corre em segundo plano no C++. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        inputQueue.cancel()
        outputQueue.close()
        val current = handle.getAndSet(0L)
        if (current != 0L) {
            runCatching { TerminalPtyBridge.close(current) }
        }
        _status.update { it.copy(running = false) }
        scope.cancel()
    }

    companion object {
        private const val READ_BUFFER_BYTES = 32 * 1024
        private const val READ_POLL_MILLIS = 100
        private const val WORKING_DIRECTORY_POLL_MILLIS = 750L
        private const val INPUT_QUEUE_CAPACITY = 32
        private const val MAX_PENDING_INPUT_BYTES = 1024 * 1024
        private const val OUTPUT_QUEUE_CAPACITY = 32
        private const val MAX_BATCH_BYTES = 64 * 1024
        private const val BATCH_PAUSE_MILLIS = 2L
        private const val INPUT_QUEUE_FULL_ERROR =
            "A fila de entrada do terminal está cheia. Aguarde e tente enviar novamente."
        private const val INPUT_WRITE_ERROR = "Não foi possível enviar a entrada ao processo do terminal."
        private val spawnGate = Any()

        suspend fun create(
            context: Context,
            workspace: File,
            onCommandSubmitted: () -> Unit = {},
            extraEnvironment: Map<String, String> = emptyMap(),
            profile: TerminalProfileKind = TerminalProfileKind.ANDROID_SHELL,
            title: String = "Terminal",
        ): TerminalShellSession {
            val appContext = context.applicationContext
            val root = workspace.canonicalFile
            require(root.isDirectory) { "O diretório de trabalho não existe." }
            val ubuntuLauncher = File(appContext.filesDir, "agents/bin/ubuntu")
            if (profile == TerminalProfileKind.UBUNTU_USERLAND) {
                check(ubuntuLauncher.isFile && ubuntuLauncher.canExecute()) {
                    "Ubuntu 24.04 ainda não está instalado. Prepara o ambiente Ubuntu antes de abrir este perfil."
                }
            }

            val environment = buildEnvironment(appContext, root, extraEnvironment)
            val (spawned, failure) = withContext(Dispatchers.IO) {
                synchronized(spawnGate) {
                    val value = TerminalPtyBridge.spawn(
                        root.absolutePath,
                        environment,
                        30,
                        96,
                    )
                    value to (if (value == 0L) TerminalPtyBridge.lastSpawnError() else "")
                }
            }
            check(spawned != 0L) {
                "Não foi possível criar uma sessão PTY" +
                    (if (failure.isNotBlank()) " ($failure)" else "") +
                    ". Confirma as permissões e o suporte de PTY deste Android."
            }

            val session = TerminalShellSession(
                id = UUID.randomUUID().toString(),
                workspace = root,
                appContext = appContext,
                onCommandSubmitted = onCommandSubmitted,
                profile = profile,
                initialTitle = title,
                initialHandle = spawned,
            )
            try {
                withContext(Dispatchers.Main.immediate) {
                    session.installEmulator()
                    session.startWorkers()
                }
                if (profile == TerminalProfileKind.UBUNTU_USERLAND) {
                    val quotedLauncher = "'" + ubuntuLauncher.absolutePath.replace("'", "'\\''") + "'"
                    session.sendControlBytes(("exec " + quotedLauncher + "\n").toByteArray(Charsets.UTF_8))
                }
                return session
            } catch (error: Exception) {
                session.close()
                throw error
            }
        }

        private fun buildEnvironment(
            context: Context,
            workspace: File,
            extraEnvironment: Map<String, String>,
        ): Array<String> {
            val home = File(context.filesDir, "home").apply { mkdirs() }
            val temporary = File(context.cacheDir, "terminal-tmp").apply { mkdirs() }
            val toolchain = File(context.filesDir, "toolchain")
            val javaHome = File(toolchain, "java/usr/lib/jvm/java-25-openjdk")
            val binaries = listOf(
                File(toolchain, "cpp/usr/bin"),
                File(javaHome, "bin"),
                File(toolchain, "kotlin/bin"),
                File(toolchain, "packaging/bin"),
                File(context.filesDir, "agents/bin"),
                File("/system/bin"),
                File("/system/xbin"),
            ).filter { it.isDirectory }

            val inherited = System.getenv()
            val path = (binaries.map { it.absolutePath } +
                inherited["PATH"].orEmpty().split(File.pathSeparator))
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(File.pathSeparator)

            val libraries = listOf(
                File(toolchain, "cpp/usr/lib"),
                File(javaHome, "lib"),
                File(javaHome, "lib/server"),
            ).filter { it.isDirectory }
            val ldPath = (libraries.map { it.absolutePath } +
                inherited["LD_LIBRARY_PATH"].orEmpty().split(File.pathSeparator))
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(File.pathSeparator)

            val values = inherited.toMutableMap()
            values["HOME"] = home.absolutePath
            values["TMPDIR"] = temporary.absolutePath
            values["PWD"] = workspace.absolutePath
            values["PATH"] = path
            values["TERM"] = "xterm-256color"
            values["COLORTERM"] = "truecolor"
            values["TERM_PROGRAM"] = "AMATCH STUDIO CODE"
            values["SHELL"] = "/system/bin/sh"
            values["USER"] = inherited["USER"] ?: ("u" + Process.myUid())
            values["LANG"] = inherited["LANG"] ?: "C.UTF-8"
            values["PAGER"] = "cat"
            values["HISTFILE"] = File(home, ".sh_history").absolutePath
            if (javaHome.isDirectory) values["JAVA_HOME"] = javaHome.absolutePath
            if (ldPath.isNotBlank()) values["LD_LIBRARY_PATH"] = ldPath
            // Agent-specific variables (for example Claude's local proxy) never leak
            // into the global terminal or other providers' sessions.
            values.putAll(extraEnvironment)
            return values.entries
                .filter { it.key.isNotBlank() && !it.key.contains('=') && !it.value.contains('\u0000') }
                .map { (key, value) -> "$key=$value" }
                .toTypedArray()
        }
    }
}

object TerminalSessionRegistry {
    const val MAX_SESSIONS_PER_WORKSPACE = 6

    private val gate = Mutex()
    private val flows = java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<List<TerminalShellSession>>>()

    private fun key(workspace: File): String = workspace.canonicalFile.absolutePath

    private fun flowFor(workspace: File): MutableStateFlow<List<TerminalShellSession>> =
        flows.computeIfAbsent(key(workspace)) { MutableStateFlow(emptyList()) }

    fun observe(workspace: File): StateFlow<List<TerminalShellSession>> =
        flowFor(workspace).asStateFlow()

    suspend fun ensureDefault(
        context: Context,
        workspace: File,
        onCommandSubmitted: () -> Unit = {},
        profile: TerminalProfileKind = TerminalProfileKind.UBUNTU_USERLAND,
    ) {
        gate.withLock {
            val flow = flowFor(workspace)
            if (flow.value.any { it.profile == profile }) return
            if (flow.value.size >= MAX_SESSIONS_PER_WORKSPACE) return
            val session = TerminalShellSession.create(
                context, workspace, onCommandSubmitted, profile = profile,
                title = if (profile == TerminalProfileKind.UBUNTU_USERLAND) "Ubuntu 1" else "Terminal 1",
            )
            flow.value = flow.value + session
        }
    }

    suspend fun createSession(
        context: Context,
        workspace: File,
        onCommandSubmitted: () -> Unit = {},
        profile: TerminalProfileKind = TerminalProfileKind.ANDROID_SHELL,
    ): TerminalShellSession? = gate.withLock {
        val flow = flowFor(workspace)
        if (flow.value.size >= MAX_SESSIONS_PER_WORKSPACE) return@withLock null
        val session = TerminalShellSession.create(
            context, workspace, onCommandSubmitted,
            profile = profile,
            title = "Terminal ${flow.value.size + 1}",
        )
        flow.value = flow.value + session
        session
    }

    suspend fun closeSession(workspace: File, sessionId: String) {
        gate.withLock {
            val flow = flowFor(workspace)
            val target = flow.value.firstOrNull { it.id == sessionId } ?: return
            flow.value = flow.value.filterNot { it.id == sessionId }
            withContext(Dispatchers.IO) { target.close() }
        }
    }

    suspend fun closeWorkspace(workspace: File) {
        gate.withLock {
            val flow = flowFor(workspace)
            val old = flow.value
            flow.value = emptyList()
            withContext(Dispatchers.IO) { old.forEach(TerminalShellSession::close) }
        }
    }
}


/** Persistent modifier buttons for touch keyboards. */
class TerminalModifierState : ModifierManager {
    var ctrlActive by mutableStateOf(false)
        private set
    var altActive by mutableStateOf(false)
        private set
    var shiftActive by mutableStateOf(false)
        private set

    fun toggleCtrl() { ctrlActive = !ctrlActive }
    fun toggleAlt() { altActive = !altActive }
    fun toggleShift() { shiftActive = !shiftActive }

    fun clear() {
        ctrlActive = false
        altActive = false
        shiftActive = false
    }

    override fun isCtrlActive(): Boolean = ctrlActive
    override fun isAltActive(): Boolean = altActive
    override fun isShiftActive(): Boolean = shiftActive

    // These are locked modifiers, intentionally kept until the user toggles them off.
    override fun clearTransients() = Unit
}
