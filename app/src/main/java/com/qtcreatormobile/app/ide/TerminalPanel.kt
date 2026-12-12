package com.qtcreatormobile.app.ide

import androidx.compose.foundation.background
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.TimeUnit
import com.qtcreatormobile.buildengine.HttpDownloader
import com.qtcreatormobile.buildengine.TermuxToolchainInstaller
import java.io.File

/**
 * Project command console. Each command runs in a fresh /system/bin/sh process.
 * It is not a PTY: interactive full-screen programs are not supported in this first version.
 */
@Composable
fun TerminalPanel(projectDir: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val toolchain = remember(context) { File(context.filesDir, "toolchain") }
    val cppBin = remember(toolchain) { File(toolchain, "cpp/usr/bin") }
    val javaBin = remember(toolchain) { File(toolchain, "java/bin") }
    val kotlinBin = remember(toolchain) { File(toolchain, "kotlin/bin") }
    val packagingBin = remember(toolchain) { File(toolchain, "packaging/bin") }
    var currentDir by remember(projectDir) { mutableStateOf(projectDir.canonicalFile) }
    var command by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var installingShell by remember { mutableStateOf(false) }
    var shellReady by remember { mutableStateOf(File(cppBin, "bash").isFile) }
    val output = remember(projectDir) { mutableStateListOf<String>().apply {
        add("Qt Creator Mobile — Terminal")
        add("Projeto: ${projectDir.absolutePath}")
        add("Digite 'help' para ver os comandos internos.")
    } }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(output.size) { scroll.animateScrollTo(scroll.maxValue) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Terminal", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                currentDir.absolutePath.substringAfterLast('/').ifBlank { "/" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            TextButton(
                enabled = !installingShell,
                onClick = {
                    if (!shellReady) {
                        scope.launch {
                            installingShell = true
                            output.add("A preparar Bash e utilitários Termux no prefixo privado da IDE…")
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val cppRoot = File(toolchain, "cpp")
                                    val alias = "/data/data/${context.packageName}/files/usr"
                                    TermuxToolchainInstaller(
                                        rootPackage = "bash",
                                        downloader = HttpDownloader(),
                                        prefixAlias = alias,
                                        additionalRootPackages = listOf(
                                            "coreutils", "findutils", "grep", "sed", "tar", "gzip", "less", "nano", "procps", "termux-tools",
                                        ),
                                    ).install(cppRoot)
                                }
                            }
                            shellReady = File(cppBin, "bash").isFile
                            result.onSuccess {
                                output.add("Ambiente Termux preparado: Bash + utilitários instalados.")
                            }.onFailure {
                                output.add("Falha ao preparar Termux: ${it.message ?: it.javaClass.simpleName}")
                            }
                            installingShell = false
                        }
                    }
                },
            ) {
                Text(
                    when {
                        installingShell -> "A instalar…"
                        shellReady -> "Bash pronto"
                        else -> "Preparar Termux"
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = onClose) { AppIcon(AppSymbol.Close, contentDescription = "Fechar terminal") }
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f))
                .verticalScroll(scroll).padding(7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            output.forEach { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            if (running) Text("A executar…", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("›", fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("comando…", style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                enabled = !running && !installingShell,
            )
            TextButton(
                enabled = command.isNotBlank() && !running && !installingShell,
                onClick = {
                    val entered = command.trim()
                    command = ""
                    output.add("$ ${entered}")
                    scope.launch {
                        running = true
                        val result = withContext(Dispatchers.IO) {
                            runShellCommand(
                                entered, currentDir, projectDir, context.filesDir, context.cacheDir,
                                cppBin, javaBin, kotlinBin, packagingBin, context.packageName,
                            )
                        }
                        currentDir = result.directory
                        result.lines.forEach(output::add)
                        if (output.size > 500) repeat(output.size - 500) { output.removeAt(0) }
                        running = false
                    }
                },
            ) { Text("Run") }
        }
    }
}

private const val MAX_TERMINAL_OUTPUT_LINES = 500
private const val MAX_TERMINAL_LINE_CHARS = 4_000

private data class ShellResult(val directory: File, val lines: List<String>)

private fun runShellCommand(
    command: String,
    currentDir: File,
    projectDir: File,
    filesDir: File,
    cacheDir: File,
    cppBin: File,
    javaBin: File,
    kotlinBin: File,
    packagingBin: File,
    packageName: String,
): ShellResult {
    if (command == "clear") return ShellResult(currentDir, emptyList())
    if (command == "pwd") return ShellResult(currentDir, listOf(currentDir.absolutePath))
    if (command == "help") return ShellResult(currentDir, listOf(
        "Internos: cd [pasta], pwd, clear, help",
        "PATH inclui as ferramentas C/C++, Java e Kotlin da IDE quando instaladas.",
        "Shell de comandos por linha; aplicações interativas que exigem PTY ainda não são suportadas.",
    ))
    if (command == "cd" || command.startsWith("cd ")) {
        val destination = command.removePrefix("cd").trim().removeSurrounding("\"").removeSurrounding("'")
        val next = if (destination.isBlank() || destination == "~") projectDir else File(currentDir, destination)
        val canonical = runCatching { next.canonicalFile }.getOrElse { currentDir }
        return if (canonical.isDirectory) ShellResult(canonical, listOf(canonical.absolutePath))
        else ShellResult(currentDir, listOf("cd: diretório não encontrado: $destination"))
    }
    return try {
        val bash = File(cppBin, "bash")
        val shellCommand = if (bash.isFile) {
            listOf(bash.absolutePath, "-c", command)
        } else {
            listOf("/system/bin/sh", "-c", command)
        }
        val home = File(filesDir, "home").apply { mkdirs() }
        val temp = File(filesDir, "tmp").apply { mkdirs() }
        val prefixAlias = "/data/data/$packageName/files/usr"
        val process = ProcessBuilder(shellCommand)
            .directory(currentDir)
            .redirectErrorStream(true)
            .apply {
                val env = environment()
                env["PATH"] = listOf(
                    cppBin.absolutePath, javaBin.absolutePath, kotlinBin.absolutePath,
                    packagingBin.absolutePath, "/system/bin", env["PATH"].orEmpty(),
                ).filter { it.isNotBlank() }.joinToString(File.pathSeparator)
                env["HOME"] = home.absolutePath
                env["TMPDIR"] = temp.absolutePath
                env["PREFIX"] = prefixAlias
                env["TERMUX_PREFIX"] = prefixAlias
                env["TERM"] = "dumb"
                env["MEMTAG_OPTIONS"] = "off"
                env["JAVA_HOME"] = javaBin.parentFile?.absolutePath.orEmpty()
                val cppRoot = cppBin.parentFile?.parentFile ?: cppBin.parentFile
                val cppLib = File(cppBin.parentFile, "lib")
                val sysLib = File(cppRoot, "sysroot/usr/lib/aarch64-linux-android")
                env["LD_LIBRARY_PATH"] = listOf(cppLib.absolutePath, sysLib.absolutePath, env["LD_LIBRARY_PATH"].orEmpty())
                    .filter { it.isNotBlank() }.joinToString(File.pathSeparator)
            }
            .start()
        process.outputStream.close()
        val capturedOutput = Collections.synchronizedList(mutableListOf<String>())
        val readerThread = Thread({
            runCatching {
                process.inputStream.bufferedReader().useLines { sequence ->
                    sequence.forEach { line ->
                        synchronized(capturedOutput) {
                            if (capturedOutput.size >= MAX_TERMINAL_OUTPUT_LINES) capturedOutput.removeAt(0)
                            capturedOutput += line.take(MAX_TERMINAL_LINE_CHARS)
                        }
                    }
                }
            }
        }, "qtcm-terminal-output").apply {
            isDaemon = true
            start()
        }

        val completed = process.waitFor(5, TimeUnit.MINUTES)
        if (!completed) {
            process.destroyForcibly()
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        }
        readerThread.join(2_000)
        val lines = synchronized(capturedOutput) { capturedOutput.toList() }
        val exit = if (completed) process.exitValue() else 124
        val resultLines = lines.ifEmpty { listOf(if (exit == 0) "(concluído)" else "(sem saída)") }
            .let { if (exit == 0) it else it + if (exit == 124) "Comando encerrado após 5 minutos." else "exit code: $exit" }
        ShellResult(currentDir, resultLines)
    } catch (error: Throwable) {
        ShellResult(currentDir, listOf("Erro ao executar comando: ${error.message ?: error.javaClass.simpleName}"))
    }
}
