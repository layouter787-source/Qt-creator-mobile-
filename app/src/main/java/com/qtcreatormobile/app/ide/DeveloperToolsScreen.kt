package com.qtcreatormobile.app.ide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.qtcreatormobile.buildengine.ToolchainPaths
import org.connectbot.terminal.Terminal
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers.IO

private enum class DeveloperToolTab { GIT, LOGCAT, DEBUGGER, SDKS }

private data class ToolInventoryItem(
    val name: String,
    val path: String,
    val state: String,
    val detail: String,
)
private enum class PendingRemoteOperation { PUSH, PULL }

private fun configurePrivateToolEnvironment(builder: ProcessBuilder, context: android.content.Context) {
    val toolchain = File(context.filesDir, "toolchain")
    val cppUsr = File(toolchain, "cpp/usr")
    val javaHome = File(toolchain, "java/usr/lib/jvm/java-25-openjdk")
    val packagingBin = File(toolchain, "packaging/bin")
    val paths = listOf(
        File(cppUsr, "bin"),
        File(javaHome, "bin"),
        File(packagingBin, ""),
        File(context.filesDir, "agents/bin"),
        File("/system/bin"),
        File("/system/xbin"),
    ).filter { it.isDirectory }
    val libraries = listOf(
        File(cppUsr, "lib"),
        File(javaHome, "lib"),
        File(javaHome, "lib/server"),
    ).filter { it.isDirectory }
    val env = builder.environment()
    env["HOME"] = File(context.filesDir, "home").apply { mkdirs() }.absolutePath
    env["TMPDIR"] = File(context.cacheDir, "developer-tools-tmp").apply { mkdirs() }.absolutePath
    env["PREFIX"] = cppUsr.absolutePath
    env["PATH"] = (paths.map { it.absolutePath } + env["PATH"].orEmpty().split(File.pathSeparator))
        .filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
    env["LD_LIBRARY_PATH"] = (libraries.map { it.absolutePath } + env["LD_LIBRARY_PATH"].orEmpty().split(File.pathSeparator))
        .filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
    env["LANG"] = env["LANG"] ?: "C.UTF-8"
}

@Composable
fun DeveloperToolsScreen(
    project: File?,
    logcatEntries: List<LogcatEntry>,
    logcatStatus: String,
    logcatRunning: Boolean,
    onStartLogcat: () -> Unit,
    onStopLogcat: () -> Unit,
    onClearLogcat: () -> Unit,
    onOpenSdkManager: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val git = remember(context) { WorkspaceGitManager(context.filesDir) }
    var tab by remember { mutableStateOf(DeveloperToolTab.GIT) }
    var gitOutput by remember { mutableStateOf("A consultar o repositório…") }
    var gitStatus by remember { mutableStateOf("A aguardar") }
    var gitBusy by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<GitWorkspaceSnapshot?>(null) }
    var filePath by remember { mutableStateOf("") }
    var branchName by remember { mutableStateOf("") }
    var commitMessage by remember { mutableStateOf("") }
    var showCommitDialog by remember { mutableStateOf(false) }
    var showBranchDialog by remember { mutableStateOf(false) }
    var pendingRemote by remember { mutableStateOf<PendingRemoteOperation?>(null) }
    var logcatQuery by remember { mutableStateOf("") }
    var logcatLevel by remember { mutableStateOf("ALL") }
    var debuggerInfo by remember { mutableStateOf("Seleciona Diagnosticar para verificar o LLDB.") }
    var debuggerBusy by remember { mutableStateOf(false) }
    var debugTarget by remember { mutableStateOf("") }
    var debuggerTerminal by remember { mutableStateOf<TerminalShellSession?>(null) }
    val debuggerModifiers = remember(debuggerTerminal?.id) { TerminalModifierState() }
    val debuggerStatusFlow = remember(debuggerTerminal?.id) {
        debuggerTerminal?.status ?: kotlinx.coroutines.flow.MutableStateFlow(TerminalSessionStatus(running = false))
    }
    val debuggerStatus by debuggerStatusFlow.collectAsStateWithLifecycle()
    var showFullDiff by remember { mutableStateOf(false) }
    var gitActionPending by remember { mutableStateOf(false) }
    var toolInventory by remember { mutableStateOf<List<ToolInventoryItem>>(emptyList()) }
    var inventoryBusy by remember { mutableStateOf(false) }

    fun refreshToolInventory() {
        scope.launch {
            inventoryBusy = true
            toolInventory = withContext(Dispatchers.IO) {
                val root = File(context.filesDir, "toolchain")
                val paths = ToolchainPaths(root)
                val tools = listOf(
                    Triple("Clang C/C++", paths.clang, listOf("--version")),
                    Triple("OpenJDK", paths.java, listOf("-version")),
                    Triple("Java Compiler", paths.javac, listOf("-version")),
                    Triple("LLDB", File(paths.cppDir, "usr/bin/lldb"), listOf("--version")),
                    Triple("LLDB Server", File(paths.cppDir, "usr/bin/lldb-server"), listOf("--version")),
                    Triple("Git", File(paths.cppDir, "usr/bin/git"), listOf("--version")),
                    Triple("CMake", File(paths.cppDir, "usr/bin/cmake"), listOf("--version")),
                    Triple("AAPT2", paths.aapt2, listOf("version")),
                )
                val results = tools.map { (name, file, args) ->
                    if (!file.isFile) {
                        ToolInventoryItem(name, file.absolutePath, "Ausente", "Não instalado neste caminho.")
                    } else if (!file.canExecute()) {
                        ToolInventoryItem(name, file.absolutePath, "Encontrado", "Ficheiro existe, mas não está marcado como executável.")
                    } else {
                        val output = File(context.cacheDir, "tool-version-${System.nanoTime()}.txt")
                        try {
                            val processBuilder = ProcessBuilder(listOf(file.absolutePath) + args)
                                .redirectErrorStream(true)
                                .redirectOutput(output)
                            configurePrivateToolEnvironment(processBuilder, context)
                            val process = processBuilder.start()
                            val finished = process.waitFor(4, TimeUnit.SECONDS)
                            if (!finished) {
                                process.destroy()
                                if (!process.waitFor(250, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                                ToolInventoryItem(name, file.absolutePath, "Timeout", "O comando --version excedeu 4 segundos.")
                            } else {
                                val version = output.takeIf { it.isFile }?.readText()?.lineSequence()
                                    ?.firstOrNull { it.isNotBlank() }?.take(220).orEmpty()
                                ToolInventoryItem(
                                    name,
                                    file.absolutePath,
                                    if (process.exitValue() == 0) "Verificado" else "Falhou",
                                    version.ifBlank { "Código de saída ${process.exitValue()}." },
                                )
                            }
                        } catch (error: Exception) {
                            ToolInventoryItem(name, file.absolutePath, "Falhou", error.message ?: error.javaClass.simpleName)
                        } finally {
                            output.delete()
                        }
                    }
                }.toMutableList()
                fun fileItem(name: String, file: File, detail: String = "") {
                    results += ToolInventoryItem(
                        name,
                        file.absolutePath,
                        if (file.isFile && file.length() > 0L) "Instalado" else "Ausente",
                        if (file.isFile) "${file.length()} bytes" + if (detail.isBlank()) "" else " · $detail" else "Ficheiro não encontrado.",
                    )
                }
                fileItem("Kotlin Compiler JAR", paths.kotlinCompilerJar)
                fileItem("Kotlin Preloader JAR", paths.kotlinPreloaderJar)
                fileItem("D8 (DEX)", paths.d8Jar)
                fileItem("APK Signer JAR", paths.apksignerJar)
                fileItem("Android Platform API 36", paths.androidJar)
                results
            }
            inventoryBusy = false
        }
    }

    fun refreshGit() {
        val root = project
        if (root == null) {
            gitOutput = "Abre um projeto para consultar o repositório."
            gitStatus = "Sem projeto aberto"
            snapshot = null
            return
        }
        scope.launch {
            gitBusy = true
            gitStatus = "A consultar…"
            val result = withContext(Dispatchers.IO) { git.inspect(root) }
            result.onSuccess { data ->
                snapshot = data
                gitOutput = data.status
                gitStatus = "Branch: ${data.branch}"
            }.onFailure { error ->
                snapshot = null
                gitOutput = error.message ?: "Não foi possível consultar Git."
                gitStatus = "Git indisponível ou pasta sem repositório"
            }
            gitBusy = false
        }
    }

    fun runGitAction(label: String, action: suspend (File) -> GitCommandResult) {
        val root = project
        if (root == null || gitActionPending) return
        scope.launch {
            gitActionPending = true
            gitStatus = "$label…"
            val result = withContext(Dispatchers.IO) {
                runCatching { action(root) }
            }
            result.onSuccess { command ->
                val refreshed = withContext(Dispatchers.IO) { git.inspect(root) }
                refreshed.onSuccess { snapshot = it }
                gitOutput = command.output.ifBlank {
                    if (command.successful) "Operação concluída." else "Git terminou com código ${command.exitCode}."
                }
                gitStatus = if (command.successful) "$label concluído" else "$label falhou · código ${command.exitCode}"
            }.onFailure { error ->
                gitOutput = error.message ?: "Operação Git falhou."
                gitStatus = "$label falhou"
            }
            gitActionPending = false
        }
    }

    LaunchedEffect(project?.absolutePath) {
        snapshot = null
        gitOutput = if (project == null) "Abre um projeto para consultar o repositório."
            else "Projeto: ${project.name}\nA consultar estado Git…"
        gitStatus = if (project == null) "Sem projeto aberto" else "A consultar…"
        if (project != null) refreshGit()
    }

    fun runDebuggerDiagnostic() {
        scope.launch {
            debuggerBusy = true
            debuggerInfo = "A verificar executáveis LLDB…"
            val result = withContext(Dispatchers.IO) {
                val roots = listOf(
                    File(context.filesDir, "usr/bin"),
                    File(context.filesDir, "toolchain/cpp/usr/bin"),
                )
                val lldb = roots.map { File(it, "lldb") }.firstOrNull { it.isFile && it.canExecute() }
                val server = roots.map { File(it, "lldb-server") }.firstOrNull { it.isFile && it.canExecute() }
                if (lldb == null) {
                    "LLDB não encontrado. Instala uma toolchain que inclua LLDB. Breakpoints e depuração não estão disponíveis."
                } else {
                    try {
                        val outFile = File(context.cacheDir, "lldb-version-${System.nanoTime()}.txt")
                        val processBuilder = ProcessBuilder(lldb.absolutePath, "--version")
                            .redirectErrorStream(true)
                            .redirectOutput(outFile)
                        configurePrivateToolEnvironment(processBuilder, context)
                        val process = processBuilder.start()
                        val finished = process.waitFor(5, TimeUnit.SECONDS)
                        if (!finished) {
                            process.destroy()
                            if (!process.waitFor(250, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                        }
                        val version = outFile.takeIf { it.isFile }?.readText()?.take(4_000).orEmpty()
                        outFile.delete()
                        if (!finished) "LLDB encontrado, mas --version excedeu o limite de 5 segundos."
                        else "LLDB encontrado: ${lldb.absolutePath}\n${version}\n" +
                            (if (server == null) "lldb-server não encontrado." else "Servidor: ${server.absolutePath}") +
                            "\nEsta verificação confirma a execução do binário, não attach a processos Android, breakpoints nem inspeção de variáveis."
                    } catch (error: Exception) {
                        "O executável LLDB existe, mas não arrancou: ${error.message ?: error.javaClass.simpleName}"
                    }
                }
            }
            debuggerInfo = result
            debuggerBusy = false
        }
    }

    DisposableEffect(debuggerTerminal) {
        val session = debuggerTerminal
        onDispose {
            if (session != null) scope.launch(Dispatchers.IO) { session.close() }
        }
    }

    fun startLldbSession() {
        val root = project
        val relative = debugTarget.trim()
        if (root == null || relative.isBlank() || File(relative).isAbsolute) {
            debuggerInfo = "Indica um binário relativo ao projeto aberto."
            return
        }
        scope.launch {
            debuggerBusy = true
            try {
                val target = File(root, relative).canonicalFile
                require(target.path.startsWith(root.canonicalPath + File.separator) || target == root.canonicalFile) {
                    "O alvo sai da pasta do projeto."
                }
                require(target.isFile) { "O binário indicado não existe." }
                val lldb = listOf(
                    File(context.filesDir, "usr/bin/lldb"),
                    File(context.filesDir, "toolchain/cpp/usr/bin/lldb"),
                ).firstOrNull { it.isFile && it.canExecute() }
                    ?: throw IllegalStateException("LLDB não está instalado nesta toolchain. Verifica a aba SDKs.")
                val versionFile = File(context.cacheDir, "lldb-preflight-${System.nanoTime()}.txt")
                val versionBuilder = ProcessBuilder(lldb.absolutePath, "--version")
                    .redirectErrorStream(true)
                    .redirectOutput(versionFile)
                configurePrivateToolEnvironment(versionBuilder, context)
                val versionProcess = versionBuilder.start()
                val versionFinished = versionProcess.waitFor(5, TimeUnit.SECONDS)
                if (!versionFinished) {
                    versionProcess.destroy()
                    if (!versionProcess.waitFor(250, TimeUnit.MILLISECONDS)) versionProcess.destroyForcibly()
                }
                val versionText = versionFile.takeIf { it.isFile }?.readText()?.take(2_000).orEmpty()
                versionFile.delete()
                check(versionFinished && versionProcess.exitValue() == 0) {
                    "O executável LLDB não passou no diagnóstico inicial: ${versionText.ifBlank { "sem saída" }}"
                }
                val session = withContext(IO) { TerminalShellSession.create(context, root) }
                debuggerTerminal = session
                val command = "'" + lldb.absolutePath.replace("'", "'\\''") + "' --file '" + target.absolutePath.replace("'", "'\\''") + "'\n"
                session.sendControlBytes(command.toByteArray(Charsets.UTF_8))
                debuggerInfo = "Sessão LLDB iniciada para ${target.relativeTo(root).path}."
            } catch (error: Exception) {
                debuggerInfo = "Não foi possível iniciar LLDB: ${error.message ?: error.javaClass.simpleName}"
                debuggerTerminal?.close()
                debuggerTerminal = null
            } finally {
                debuggerBusy = false
            }
        }
    }

    val visibleLogcat = remember(logcatEntries, logcatQuery, logcatLevel) {
        logcatEntries.filter { entry ->
            val text = entry.message
            val levelMatch = when (logcatLevel) {
                "ERROR" -> Regex("\\sE\\s").containsMatchIn(text) || text.contains("ERROR", true)
                "WARN" -> Regex("\\sW\\s").containsMatchIn(text) || text.contains("WARN", true)
                "INFO" -> Regex("\\sI\\s").containsMatchIn(text) || text.contains("INFO", true)
                "DEBUG" -> Regex("\\sD\\s").containsMatchIn(text) || text.contains("DEBUG", true)
                else -> true
            }
            levelMatch && (logcatQuery.isBlank() || text.contains(logcatQuery, ignoreCase = true))
        }.takeLast(1_000)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Ferramentas de desenvolvimento", style = MaterialTheme.typography.titleLarge)
                OutlinedButton(onClick = onBack) { Text("Voltar") }
            }
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeveloperToolTab.entries.forEach { item ->
                    FilterChip(
                        selected = tab == item,
                        onClick = { tab = item },
                        label = { Text(when (item) {
                            DeveloperToolTab.GIT -> "Git"
                            DeveloperToolTab.LOGCAT -> "Logcat"
                            DeveloperToolTab.DEBUGGER -> "Debugging"
                            DeveloperToolTab.SDKS -> "SDKs"
                        }) },
                    )
                }
            }
            when (tab) {
                DeveloperToolTab.GIT -> {
                    Text(project?.absolutePath ?: "Nenhum projeto aberto", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::refreshGit, enabled = !gitBusy && !gitActionPending && project != null) {
                            Text(if (gitBusy) "A consultar…" else "Atualizar")
                        }
                        OutlinedButton(onClick = { showBranchDialog = true }, enabled = snapshot != null && !gitActionPending) { Text("Branches") }
                    }
                    Text(gitStatus, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Estado", style = MaterialTheme.typography.titleSmall)
                        Text(gitOutput, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        snapshot?.let { data ->
                            Text("Commits recentes", style = MaterialTheme.typography.titleSmall)
                            Text(data.recentCommits, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            Text("Resumo do diff", style = MaterialTheme.typography.titleSmall)
                            Text(data.diff, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            Text("Remotos", style = MaterialTheme.typography.titleSmall)
                            Text(data.remotes.ifEmpty { listOf("Nenhum remoto configurado.") }.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Staging por caminho relativo", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = filePath,
                            onValueChange = { filePath = it },
                            label = { Text("src/Main.kt") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { val p = filePath.trim(); runGitAction("Stage") { git.stage(it, p) } },
                                enabled = snapshot != null && filePath.isNotBlank() && !gitActionPending,
                            ) { Text("Stage") }
                            OutlinedButton(
                                onClick = { val p = filePath.trim(); runGitAction("Unstage") { git.unstage(it, p) } },
                                enabled = snapshot != null && filePath.isNotBlank() && !gitActionPending,
                            ) { Text("Unstage") }
                        }
                        Text("Diff detalhado", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showFullDiff = false; runGitAction("Diff") { git.diff(it, false) } }, enabled = snapshot != null && !gitActionPending) { Text("Não staged") }
                            OutlinedButton(onClick = { showFullDiff = true; runGitAction("Diff staged") { git.diff(it, true) } }, enabled = snapshot != null && !gitActionPending) { Text("Staged") }
                            OutlinedButton(onClick = {
                                val output = gitOutput
                                val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, output) }
                                context.startActivity(Intent.createChooser(send, "Partilhar saída Git"))
                            }) { Text("Partilhar saída") }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { runGitAction("Stage all") { git.stageAll(it) } }, enabled = snapshot != null && !gitActionPending) { Text("Stage all") }
                        OutlinedButton(onClick = { runGitAction("Unstage all") { git.unstageAll(it) } }, enabled = snapshot != null && !gitActionPending) { Text("Unstage all") }
                        Button(onClick = { showCommitDialog = true }, enabled = snapshot != null && !gitActionPending) { Text("Commit") }
                    }
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pendingRemote = PendingRemoteOperation.PULL }, enabled = snapshot != null && !gitActionPending) { Text("Pull --ff-only") }
                        OutlinedButton(onClick = { pendingRemote = PendingRemoteOperation.PUSH }, enabled = snapshot != null && !gitActionPending) { Text("Push") }
                    }
                    Text("Push/Pull usam somente credenciais já configuradas no Git do aparelho. Não são solicitadas nem guardadas credenciais nesta tela.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeveloperToolTab.LOGCAT -> {
                    Text(logcatStatus, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = if (logcatRunning) onStopLogcat else onStartLogcat) {
                            Text(if (logcatRunning) "Parar" else "Iniciar")
                        }
                        OutlinedButton(onClick = onClearLogcat) { Text("Limpar") }
                        OutlinedButton(onClick = {
                            val text = visibleLogcat.joinToString("\n") { it.message }
                            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                            context.startActivity(Intent.createChooser(send, "Exportar Logcat"))
                        }, enabled = visibleLogcat.isNotEmpty()) { Text("Exportar") }
                    }
                    OutlinedTextField(value = logcatQuery, onValueChange = { logcatQuery = it }, label = { Text("Filtrar por texto/tag") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ALL", "ERROR", "WARN", "INFO", "DEBUG").forEach { level ->
                            FilterChip(selected = logcatLevel == level, onClick = { logcatLevel = level }, label = { Text(level) })
                        }
                    }
                    Text("PID da própria aplicação · ${visibleLogcat.size} entradas visíveis", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (visibleLogcat.isEmpty()) Text("Sem entradas para este filtro.")
                        visibleLogcat.forEach { entry ->
                            Text(entry.message, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                DeveloperToolTab.SDKS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::refreshToolInventory, enabled = !inventoryBusy) {
                            Text(if (inventoryBusy) "A verificar…" else "Verificar ferramentas")
                        }
                        OutlinedButton(onClick = onOpenSdkManager) { Text("Instalar / atualizar") }
                    }
                    Text(
                        "Inventário real das toolchains privadas. A plataforma Android é única nesta versão; ferramentas ausentes não são simuladas.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (toolInventory.isEmpty()) Text("Seleciona Verificar ferramentas para consultar o dispositivo.")
                        toolInventory.forEach { item ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                                        Text(item.state, style = MaterialTheme.typography.labelSmall, color =
                                            if (item.state in setOf("Ausente", "Falhou", "Timeout")) MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.primary)
                                    }
                                    Text(item.detail, style = MaterialTheme.typography.bodySmall)
                                    Text(item.path, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                DeveloperToolTab.DEBUGGER -> {
                    val session = debuggerTerminal
                    if (session != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("LLDB · sessão interativa", style = MaterialTheme.typography.titleSmall)
                                Text(if (debuggerStatus.running) "PTY ativo" else "Sessão terminada · código ${debuggerStatus.exitCode ?: "indisponível"}", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = {
                                debuggerTerminal = null
                                scope.launch(Dispatchers.IO) { session.close() }
                            }) { Text("Fechar sessão") }
                        }
                        Surface(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            color = androidx.compose.ui.graphics.Color(0xFF111318),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Terminal(
                                terminalEmulator = session.emulator,
                                modifier = Modifier.fillMaxSize(),
                                initialFontSize = 10.sp,
                                minFontSize = 6.sp,
                                maxFontSize = 20.sp,
                                backgroundColor = androidx.compose.ui.graphics.Color(0xFF111318),
                                foregroundColor = androidx.compose.ui.graphics.Color(0xFFD7DCE5),
                                keyboardEnabled = true,
                                showSoftKeyboard = true,
                                modifierManager = debuggerModifiers,
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("CTRL+C" to byteArrayOf(3), "ESC" to byteArrayOf(27), "↑" to "\u001B[A".toByteArray(), "↓" to "\u001B[B".toByteArray()).forEach { (label, bytes) ->
                                OutlinedButton(onClick = { session.sendControlBytes(bytes) }, enabled = debuggerStatus.running) { Text(label) }
                            }
                        }
                    } else {
                        Text("Depuração nativa do workspace", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = debugTarget,
                            onValueChange = { debugTarget = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Binário relativo ao projeto") },
                            placeholder = { Text("build/bin/app") },
                            singleLine = true,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = ::runDebuggerDiagnostic, enabled = !debuggerBusy) {
                                Text(if (debuggerBusy) "A verificar…" else "Diagnosticar")
                            }
                            OutlinedButton(onClick = ::startLldbSession, enabled = !debuggerBusy && project != null && debugTarget.isNotBlank()) {
                                Text("Iniciar LLDB")
                            }
                            OutlinedButton(onClick = onOpenSdkManager) { Text("SDKs") }
                        }
                        Text(debuggerInfo, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        Text("Na sessão LLDB podes usar breakpoints (breakpoint set), executar (run), avançar (next/step), consultar variáveis (frame variable) e stack trace (bt). Attach a processos Android depende de debuggable/ptrace e não é garantido.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (showCommitDialog) {
        AlertDialog(
            onDismissRequest = { showCommitDialog = false },
            title = { Text("Criar commit") },
            text = {
                OutlinedTextField(value = commitMessage, onValueChange = { commitMessage = it }, label = { Text("Mensagem") }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = {
                    val message = commitMessage
                    showCommitDialog = false
                    runGitAction("Commit") { git.commit(it, message) }
                }, enabled = commitMessage.isNotBlank() && !gitActionPending) { Text("Criar commit") }
            },
            dismissButton = { TextButton(onClick = { showCommitDialog = false }) { Text("Cancelar") } },
        )
    }

    if (showBranchDialog) {
        AlertDialog(
            onDismissRequest = { showBranchDialog = false },
            title = { Text("Branches locais") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Atual: ${snapshot?.branch ?: "—"}")
                    Text((snapshot?.branches ?: emptyList()).joinToString("\n").ifBlank { "Sem branches locais." }, fontFamily = FontFamily.Monospace)
                    OutlinedTextField(value = branchName, onValueChange = { branchName = it }, label = { Text("Nome da branch") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val name = branchName
                        showBranchDialog = false
                        runGitAction("Criar branch") { git.createBranch(it, name) }
                    }, enabled = branchName.isNotBlank() && !gitActionPending) { Text("Criar") }
                    TextButton(onClick = {
                        val name = branchName
                        showBranchDialog = false
                        runGitAction("Mudar branch") { git.switchBranch(it, name) }
                    }, enabled = branchName.isNotBlank() && !gitActionPending) { Text("Mudar") }
                }
            },
            dismissButton = { TextButton(onClick = { showBranchDialog = false }) { Text("Fechar") } },
        )
    }

    pendingRemote?.let { operation ->
        AlertDialog(
            onDismissRequest = { pendingRemote = null },
            title = { Text(if (operation == PendingRemoteOperation.PUSH) "Confirmar Push" else "Confirmar Pull") },
            text = {
                Text(
                    if (operation == PendingRemoteOperation.PUSH)
                        "Enviar a branch atual para origin usando as credenciais Git já configuradas. Esta ação publica os commits locais."
                    else
                        "Atualizar a branch atual pelo upstream apenas se for possível um fast-forward. A operação é recusada se houver alterações locais.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemote = null
                    runGitAction(if (operation == PendingRemoteOperation.PUSH) "Push" else "Pull") {
                        if (operation == PendingRemoteOperation.PUSH) git.push(it) else git.pullFastForward(it)
                    }
                }, enabled = !gitActionPending) { Text("Confirmar") }
            },
            dismissButton = { TextButton(onClick = { pendingRemote = null }) { Text("Cancelar") } },
        )
    }
}
