package com.qtcreatormobile.app.ide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Process
import com.qtcreatormobile.app.CrashLog
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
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
    val startedAt: Long = System.currentTimeMillis(),
)

class TerminalShellSession private constructor(
    val id: String,
    val workspace: File,
    private val appContext: Context,
    private val onCommandSubmitted: () -> Unit,
    private var ptyHandle: Long,
) {
    private val closed = AtomicBoolean(false)
    private val ioLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inputQueue = Channel<ByteArray>(Channel.UNLIMITED)
    private val _status = MutableStateFlow(TerminalSessionStatus())
    val status: StateFlow<TerminalSessionStatus> = _status.asStateFlow()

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
        val copy = bytes.copyOf()
        if (copy.any { it == 10.toByte() || it == 13.toByte() }) {
            runCatching { onCommandSubmitted() }
        }
        inputQueue.trySend(copy)
    }

    fun sendControlBytes(bytes: ByteArray) {
        enqueueInput(bytes)
    }

    fun interrupt() {
        // Writing VINTR through the PTY line discipline targets the current foreground job.
        enqueueInput(byteArrayOf(3))
    }

    fun resize(rows: Int, columns: Int) {
        val safeRows = rows.coerceIn(2, 200)
        val safeColumns = columns.coerceIn(2, 400)
        synchronized(ioLock) {
            val handle = ptyHandle
            if (handle != 0L && !closed.get()) {
                runCatching { TerminalPtyBridge.resize(handle, safeRows, safeColumns) }
            }
        }
    }

    private fun startWorkers() {
        scope.launch {
            try {
                for (bytes in inputQueue) {
                    synchronized(ioLock) {
                        val handle = ptyHandle
                        if (handle != 0L && !closed.get()) {
                            TerminalPtyBridge.write(handle, bytes, 0, bytes.size)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                CrashLog.event(appContext, "terminal: input worker failed: ${error.javaClass.simpleName}: ${error.message}")
                _status.update { it.copy(running = false, error = error.message ?: error.javaClass.simpleName) }
            }
        }

        scope.launch {
            val buffer = ByteArray(16 * 1024)
            try {
                while (!closed.get()) {
                    val count = synchronized(ioLock) {
                        val handle = ptyHandle
                        if (handle == 0L || closed.get()) -1
                        else TerminalPtyBridge.read(handle, buffer, 150)
                    }
                    when {
                        count > 0 -> {
                            val chunk = buffer.copyOf(count)
                            withContext(Dispatchers.Main.immediate) {
                                if (!closed.get()) emulator.writeInput(chunk, 0, chunk.size)
                            }
                        }
                        count == 0 -> Unit
                        else -> {
                            var exitCode = -1
                            repeat(20) {
                                if (exitCode < 0) {
                                    exitCode = synchronized(ioLock) {
                                        val handle = ptyHandle
                                        if (handle == 0L) 127
                                        else TerminalPtyBridge.waitForExit(handle, 100)
                                    }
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
                            break
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                CrashLog.event(appContext, "terminal: output worker failed: ${error.javaClass.simpleName}: ${error.message}")
                _status.update {
                    it.copy(
                        running = false,
                        error = error.message ?: error.javaClass.simpleName,
                    )
                }
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        inputQueue.close()
        val handle = synchronized(ioLock) {
            val current = ptyHandle
            ptyHandle = 0L
            current
        }
        if (handle != 0L) {
            runCatching { TerminalPtyBridge.close(handle) }
        }
        _status.update { it.copy(running = false) }
        scope.cancel()
    }

    companion object {
        suspend fun create(
            context: Context,
            workspace: File,
            onCommandSubmitted: () -> Unit = {},
            extraEnvironment: Map<String, String> = emptyMap(),
        ): TerminalShellSession {
            val appContext = context.applicationContext
            val root = workspace.canonicalFile
            require(root.isDirectory) { "O diretório de trabalho não existe." }

            val environment = buildEnvironment(appContext, root, extraEnvironment)
            CrashLog.event(appContext, "terminal: before native PTY spawn")
            val handle = try {
                withContext(Dispatchers.IO) {
                    TerminalPtyBridge.spawn(
                        root.absolutePath,
                        environment,
                        30,
                        96,
                    )
                }
            } catch (error: Throwable) {
                CrashLog.event(appContext, "terminal: PTY spawn failed: ${error.javaClass.simpleName}: ${error.message}")
                throw IllegalStateException("Falha ao iniciar o terminal nativo: ${error.message ?: error.javaClass.simpleName}", error)
            }
            CrashLog.event(appContext, if (handle != 0L) "terminal: PTY created" else "terminal: PTY spawn returned zero")
            check(handle != 0L) {
                "Não foi possível criar uma sessão PTY. Confirma as permissões e o suporte de PTY deste Android."
            }

            val session = TerminalShellSession(
                id = UUID.randomUUID().toString(),
                workspace = root,
                appContext = appContext,
                onCommandSubmitted = onCommandSubmitted,
                ptyHandle = handle,
            )
            try {
                withContext(Dispatchers.Main.immediate) {
                    CrashLog.event(appContext, "terminal: installing emulator")
                    session.installEmulator()
                    CrashLog.event(appContext, "terminal: emulator ready")
                    session.startWorkers()
                }
                CrashLog.event(appContext, "terminal: session ready")
                return session
            } catch (error: Throwable) {
                CrashLog.event(appContext, "terminal: session setup failed: ${error.javaClass.simpleName}: ${error.message}")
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
            values["TERM_PROGRAM"] = "QtCreatorMobile"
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
    ) {
        gate.withLock {
            val flow = flowFor(workspace)
            if (flow.value.isNotEmpty()) return
            val session = TerminalShellSession.create(context, workspace, onCommandSubmitted)
            flow.value = listOf(session)
        }
    }

    suspend fun createSession(
        context: Context,
        workspace: File,
        onCommandSubmitted: () -> Unit = {},
    ): TerminalShellSession? = gate.withLock {
        val flow = flowFor(workspace)
        if (flow.value.size >= MAX_SESSIONS_PER_WORKSPACE) return@withLock null
        val session = TerminalShellSession.create(context, workspace, onCommandSubmitted)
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
