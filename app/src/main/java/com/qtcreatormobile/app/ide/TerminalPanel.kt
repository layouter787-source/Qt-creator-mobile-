package com.qtcreatormobile.app.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference

private data class TerminalEntry(
    val id: Long,
    val channel: String,
    val value: String,
)

@Composable
internal fun TerminalPanel(
    projectRoot: File,
    onClose: () -> Unit,
    onOpenProject: ((File) -> Unit)? = null,
    onCommandFinished: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    val toolchainRoot = remember { File(appContext.filesDir, "toolchain") }
    val toolchainBins = remember(toolchainRoot.absolutePath) {
        listOf(
            File(toolchainRoot, "cpp/usr/bin"),
            File(toolchainRoot, "java/usr/lib/jvm/java-25-openjdk/bin"),
            File(toolchainRoot, "kotlin/bin"),
            File(toolchainRoot, "packaging/bin"),
        ).filter { it.isDirectory }
    }
    val entries = remember { mutableStateListOf<TerminalEntry>() }
    val listState = rememberLazyListState()
    val processRef = remember { AtomicReference<Process?>(null) }
    var commandJob by remember { mutableStateOf<Job?>(null) }
    var command by remember { mutableStateOf("") }
    var directory by remember(projectRoot.absolutePath) {
        mutableStateOf(runCatching { projectRoot.canonicalFile }.getOrDefault(projectRoot.absoluteFile))
    }
    var running by remember { mutableStateOf(false) }
    var lastExitCode by remember { mutableStateOf<Int?>(null) }
    var nextId by remember { mutableStateOf(0L) }
    val history = remember { mutableStateListOf<String>() }
    var historyIndex by remember { mutableIntStateOf(-1) }

    fun append(channel: String, value: String) {
        nextId += 1
        entries.add(TerminalEntry(nextId, channel, value))
        if (entries.size > 2500) entries.removeAt(0)
    }

    fun stopProcess() {
        processRef.getAndSet(null)?.let { process ->
            runCatching { process.destroy() }
            scope.launch(Dispatchers.IO) {
                runCatching {
                    if (!process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly()
                    }
                }
            }
        }
        commandJob?.cancel()
        commandJob = null
        running = false
    }

    fun execute(rawCommand: String = command) {
        val requested = rawCommand.trim()
        if (requested.isEmpty() || running) return
        val startDirectory = directory
        command = ""
        history.add(requested)
        if (history.size > 100) history.removeAt(0)
        historyIndex = -1
        append("COMMAND", "${startDirectory.absolutePath}  $ $requested")
        running = true
        lastExitCode = null

        commandJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val script = "cd \"\$1\" || exit 126; eval \"\$2\"; __qtcm_exit=\$?; printf '\\n__QTCM_CWD__%s\\n' \"\$PWD\"; exit \"\$__qtcm_exit\""
                        val builder = ProcessBuilder(
                            "/system/bin/sh",
                            "-c",
                            script,
                            "qtcm",
                            startDirectory.absolutePath,
                            requested,
                        ).directory(startDirectory)
                        val environment = builder.environment()
                        val inheritedPath = environment["PATH"].orEmpty()
                        val mergedPath = (toolchainBins.map { it.absolutePath } + inheritedPath.split(File.pathSeparator))
                            .filter { it.isNotBlank() }
                            .distinct()
                        environment["PATH"] = mergedPath.joinToString(File.pathSeparator)
                        val javaHome = File(toolchainRoot, "java/usr/lib/jvm/java-25-openjdk")
                        if (javaHome.isDirectory) environment["JAVA_HOME"] = javaHome.absolutePath
                        val nativeLibraryDirs = listOf(
                            File(toolchainRoot, "cpp/usr/lib"),
                            File(javaHome, "lib"),
                            File(javaHome, "lib/server"),
                        ).filter { it.isDirectory }
                        if (nativeLibraryDirs.isNotEmpty()) {
                            val inheritedLibraries = environment["LD_LIBRARY_PATH"].orEmpty()
                            environment["LD_LIBRARY_PATH"] =
                                (nativeLibraryDirs.map { it.absolutePath } + inheritedLibraries.split(File.pathSeparator))
                                    .filter { it.isNotBlank() }
                                    .distinct()
                                    .joinToString(File.pathSeparator)
                        }
                        environment["TERM"] = "dumb"
                        environment["TMPDIR"] = appContext.cacheDir.absolutePath
                        val process = builder.start()
                        processRef.set(process)
                        val detectedDirectory = AtomicReference<String?>(null)

                        suspend fun collect(stream: InputStream, channel: String) {
                            withContext(Dispatchers.IO) {
                                BufferedReader(InputStreamReader(stream)).use { reader ->
                                    while (true) {
                                        val line = reader.readLine() ?: break
                                        if (channel == "STDOUT" && line.startsWith("__QTCM_CWD__")) {
                                            detectedDirectory.set(line.removePrefix("__QTCM_CWD__"))
                                        } else {
                                            withContext(Dispatchers.Main.immediate) { append(channel, line) }
                                        }
                                    }
                                }
                            }
                        }

                        val stdout = async(Dispatchers.IO) { collect(process.inputStream, "STDOUT") }
                        val stderr = async(Dispatchers.IO) { collect(process.errorStream, "STDERR") }
                        val exitCode = process.waitFor()
                        stdout.await()
                        stderr.await()
                        val updatedDirectory = detectedDirectory.get()?.let { path ->
                            runCatching { File(path).canonicalFile }.getOrNull()
                        }?.takeIf { it.isDirectory }
                        Triple(exitCode, updatedDirectory, process)
                    }
                }
                processRef.compareAndSet(result.third, null)
                directory = result.second ?: directory
                lastExitCode = result.first
                append("EXIT", "Processo terminado com código ${result.first}.")
            } catch (error: Exception) {
                if (error !is kotlinx.coroutines.CancellationException) {
                    append("STDERR", error.message ?: "Não foi possível iniciar o comando.")
                    lastExitCode = 126
                }
            } finally {
                processRef.set(null)
                running = false
                commandJob = null
                onCommandFinished()
            }
        }
    }

    val suggestions = remember(command, directory, toolchainBins) {
        terminalCompletions(command, directory, toolchainBins)
    }

    DisposableEffect(Unit) {
        onDispose {
            commandJob?.cancel()
            processRef.getAndSet(null)?.let { runCatching { it.destroy() } }
        }
    }

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) listState.animateScrollToItem(entries.lastIndex)
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(IdeIcons.terminal, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text("Terminal", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    running -> "A executar"
                    lastExitCode == null -> "Pronto"
                    lastExitCode == 0 -> "Concluído"
                    else -> "Código $lastExitCode"
                },
                color = when {
                    running -> MaterialTheme.colorScheme.primary
                    lastExitCode == 0 -> Color(0xFF66C58B)
                    lastExitCode != null -> Color(0xFFE58A8A)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.labelSmall,
            )
            if (running) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
            if (onOpenProject != null) {
                IconButton(
                    onClick = { onOpenProject.invoke(directory) },
                    enabled = File(directory, "qtcm.project.yaml").isFile,
                ) {
                    Icon(IdeIcons.folder, contentDescription = "Abrir pasta atual como projeto")
                }
            }
            IconButton(onClick = { entries.clear() }) {
                Icon(IdeIcons.delete, contentDescription = "Limpar terminal")
            }
            if (running) {
                IconButton(onClick = { stopProcess() }) {
                    Icon(IdeIcons.stop, contentDescription = "Interromper processo", tint = MaterialTheme.colorScheme.error)
                }
            }
            IconButton(onClick = onClose) {
                Icon(IdeIcons.close, contentDescription = "Fechar terminal")
            }
        }

        Text(
            directory.absolutePath,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )

        Box(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .background(Color(0xFF111318), RoundedCornerShape(10.dp))
                .padding(horizontal = 9.dp, vertical = 7.dp),
        ) {
            if (entries.isEmpty()) {
                Text(
                    "Terminal do projeto. Escreve um comando abaixo. Exemplo: ls, pwd, find . -type f",
                    color = Color(0xFF8993A4),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(entries, key = { it.id }) { entry ->
                        val color = when (entry.channel) {
                            "COMMAND" -> Color(0xFF8FC7FF)
                            "STDERR" -> Color(0xFFFF8D8D)
                            "EXIT" -> if (entry.value.endsWith("0.")) Color(0xFF7ED69C) else Color(0xFFFFBE78)
                            else -> Color(0xFFD4D9E2)
                        }
                        SelectionContainer {
                            Text(
                                entry.value,
                                color = color,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }

        if (suggestions.isNotEmpty() && command.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                suggestions.forEach { candidate ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(7.dp),
                        onClick = { command = candidate },
                    ) {
                        Text(
                            candidate,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it; historyIndex = -1 },
                modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyUp) {
                        false
                    } else {
                        when (event.key) {
                            Key.Tab -> {
                                if (suggestions.isEmpty()) false
                                else { command = suggestions.first(); true }
                            }
                            Key.DirectionUp -> {
                                if (history.isEmpty()) false
                                else {
                                    historyIndex = if (historyIndex < 0) history.lastIndex
                                        else (historyIndex - 1).coerceAtLeast(0)
                                    command = history[historyIndex]
                                    true
                                }
                            }
                            Key.DirectionDown -> {
                                if (historyIndex < 0) false
                                else {
                                    val next = historyIndex + 1
                                    if (next >= history.size) {
                                        historyIndex = -1
                                        command = ""
                                    } else {
                                        historyIndex = next
                                        command = history[next]
                                    }
                                    true
                                }
                            }
                            else -> false
                        }
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                placeholder = { Text("Comando…", style = MaterialTheme.typography.bodySmall) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { execute() }),
                enabled = !running,
            )
            IconButton(
                onClick = { execute() },
                enabled = command.isNotBlank() && !running,
            ) {
                Icon(IdeIcons.play, contentDescription = "Executar comando")
            }
        }
        TextButton(
            onClick = {
                if (history.isNotEmpty()) {
                    historyIndex = if (historyIndex < 0) history.lastIndex else (historyIndex - 1).coerceAtLeast(0)
                    command = history[historyIndex]
                }
            },
            enabled = history.isNotEmpty() && !running,
        ) {
            Text("Comando anterior", style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun terminalCompletions(value: String, directory: File, executableDirs: List<File>): List<String> {
    val separator = value.lastIndexOf(' ')
    val commandPrefix = if (separator >= 0) value.substring(0, separator + 1) else ""
    val token = if (separator >= 0) value.substring(separator + 1).trim() else value.trim()
    if (token.isBlank() && separator < 0) return emptyList()
    val suffixes = linkedSetOf<String>()
    val hasPath = token.contains('/')
    val parent = if (hasPath) {
        val prefix = token.substringBeforeLast('/', "")
        File(directory, prefix.ifBlank { "." })
    } else directory
    val filePrefix = token.substringAfterLast('/')
    parent.listFiles()?.asSequence()
        ?.filter { it.name.startsWith(filePrefix, ignoreCase = true) }
        ?.sortedBy { it.name.lowercase() }
        ?.take(30)
        ?.forEach { file ->
            val suffix = if (file.isDirectory) "/" else ""
            suffixes += (if (hasPath) token.substringBeforeLast('/') + "/" else "") + file.name + suffix
        }
    if (!hasPath && separator < 0) {
        val builtins = setOf(
            "alias", "bg", "break", "cd", "command", "continue", "echo", "eval", "exec",
            "exit", "export", "false", "fg", "getopts", "hash", "jobs", "kill", "pwd",
            "read", "readonly", "return", "set", "shift", "test", "times", "trap", "true",
            "type", "ulimit", "umask", "unalias", "unset", "wait",
        )
        builtins.filter { it.startsWith(token, ignoreCase = true) }.forEach(suffixes::add)
        (executableDirs + System.getenv("PATH").orEmpty().split(File.pathSeparator).map(::File)).forEach { path ->
            path.listFiles()?.asSequence()
                ?.filter { it.isFile && it.canExecute() && it.name.startsWith(token, ignoreCase = true) }
                ?.take(40)?.forEach { suffixes += it.name }
        }
    }
    return suffixes.asSequence()
        .map { commandPrefix + it }
        .filter { it != value && it.removePrefix(commandPrefix).startsWith(token, ignoreCase = true) }
        .distinct()
        .take(12)
        .toList()
}
