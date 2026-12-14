package com.qtcreatormobile.app.ide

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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

private enum class DeveloperToolTab { GIT, LOGCAT, DEBUGGER }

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
    var tab by remember { mutableStateOf(DeveloperToolTab.GIT) }
    var gitOutput by remember { mutableStateOf("Seleciona Atualizar para consultar o repositório.") }
    var gitStatus by remember { mutableStateOf("A aguardar") }
    var gitBusy by remember { mutableStateOf(false) }
    var debuggerInfo by remember { mutableStateOf("") }

    fun refreshGit() {
        val root = project
        if (root == null) {
            gitOutput = "Abre um projeto para consultar o Git."
            gitStatus = "Sem projeto aberto"
            return
        }
        scope.launch {
            gitBusy = true
            gitStatus = "A consultar…"
            val result = withContext(Dispatchers.IO) {
                val candidates = listOf(
                    File(context.filesDir, "usr/bin/git"),
                    File(context.filesDir, "toolchain/cpp/usr/bin/git"),
                    File("/system/bin/git"),
                )
                val git = candidates.firstOrNull { it.isFile && it.canExecute() }
                if (git == null) {
                    "Git CLI não encontrado nas toolchains instaladas. A interface não simula operações Git; instala o executável Git e volta a atualizar."
                } else {
                    try {
                        val process = ProcessBuilder(
                            git.absolutePath, "status", "--short", "--branch",
                        ).directory(root).redirectErrorStream(true).start()
                        val output = process.inputStream.bufferedReader().use { it.readText().take(48_000) }
                        if (!process.waitFor(8, TimeUnit.SECONDS)) {
                            process.destroyForcibly()
                            "O comando Git excedeu o limite de 8 segundos."
                        } else if (process.exitValue() == 0) {
                            output.ifBlank { "Repositório limpo; sem alterações para apresentar." }
                        } else {
                            "Git terminou com código ${process.exitValue()}\n$output"
                        }
                    } catch (error: Exception) {
                        "Falha ao executar Git: ${error.message ?: error.javaClass.simpleName}"
                    }
                }
            }
            gitOutput = result
            gitStatus = if (result.startsWith("Git CLI não encontrado")) "Git não instalado"
                else if (result.startsWith("Falha") || result.startsWith("Git terminou")) "Erro"
                else "Consulta concluída"
            gitBusy = false
        }
    }

    LaunchedEffect(project?.absolutePath) {
        gitOutput = if (project == null) "Abre um projeto para consultar o Git."
            else "Projeto: ${project.name}\nSeleciona Atualizar para consultar o estado do repositório."
        gitStatus = if (project == null) "Sem projeto aberto" else "Pronto"
    }

    LaunchedEffect(tab) {
        if (tab == DeveloperToolTab.DEBUGGER) {
            val roots = listOf(
                File(context.filesDir, "usr/bin"),
                File(context.filesDir, "toolchain/cpp/usr/bin"),
            )
            val lldb = roots.flatMap { root ->
                listOf(File(root, "lldb"), File(root, "lldb-server"))
            }.filter { it.isFile && it.canExecute() }
            debuggerInfo = if (lldb.isEmpty()) {
                "LLDB não foi encontrado nas toolchains instaladas. O depurador ainda não está disponível neste ambiente. A existência de LLDB, por si só, também não confirma uma sessão de debugging funcional."
            } else {
                "Executáveis encontrados: " + lldb.joinToString { it.name } +
                    ". Falta validar attach, breakpoints, símbolos e depuração nativa no dispositivo."
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Ferramentas de desenvolvimento", style = MaterialTheme.typography.titleLarge)
                OutlinedButton(onClick = onBack) { Text("Voltar") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeveloperToolTab.entries.forEach { item ->
                    FilterChip(
                        selected = tab == item,
                        onClick = { tab = item },
                        label = { Text(when (item) {
                            DeveloperToolTab.GIT -> "Git"
                            DeveloperToolTab.LOGCAT -> "Logcat"
                            DeveloperToolTab.DEBUGGER -> "Debugging"
                        }) },
                    )
                }
            }
            when (tab) {
                DeveloperToolTab.GIT -> {
                    Text(project?.absolutePath ?: "Nenhum projeto aberto", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::refreshGit, enabled = !gitBusy && project != null) {
                            Text(if (gitBusy) "A consultar…" else "Atualizar estado")
                        }
                        OutlinedButton(onClick = onOpenSdkManager) { Text("SDKs e ferramentas") }
                    }
                    Text(gitStatus, style = MaterialTheme.typography.labelMedium)
                    Text(
                        gitOutput,
                        modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("Por segurança, esta primeira integração consulta o estado e não executa commits, resets ou alterações automáticas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeveloperToolTab.LOGCAT -> {
                    Text(logcatStatus, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = if (logcatRunning) onStopLogcat else onStartLogcat) {
                            Text(if (logcatRunning) "Parar" else "Iniciar")
                        }
                        OutlinedButton(onClick = onClearLogcat) { Text("Limpar") }
                    }
                    Text("Filtro atual: processo do próprio AMATCH Studio Code (PID da aplicação). O Android pode restringir a leitura de logs de outras aplicações.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (logcatEntries.isEmpty()) Text("Sem entradas de Logcat.")
                        logcatEntries.takeLast(500).forEach { entry ->
                            Text(entry.message, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                DeveloperToolTab.DEBUGGER -> {
                    Text("Diagnóstico do depurador", style = MaterialTheme.typography.titleMedium)
                    Text(debuggerInfo, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = onOpenSdkManager) { Text("Abrir gestão de SDKs") }
                    Text("Estado: diagnóstico de disponibilidade. Breakpoints, inspeção de variáveis, stepping e attach a processos ainda precisam de implementação e teste real.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
