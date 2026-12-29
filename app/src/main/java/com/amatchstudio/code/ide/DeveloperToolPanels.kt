package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import com.amatchstudio.code.i18n.tr
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amatchstudio.code.buildengine.ToolchainPaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

private enum class LogLevel(val label: String, val letters: String) {
    ALL("Tudo", ""), ERROR("Erros", "EF"), WARNING("Avisos", "W"), INFO("Info", "I"), DEBUG("Debug", "DV");

    fun accepts(letter: Char?) = this == ALL || letter != null && letter in letters
}

/** Data, hora, PID, TID e nível: "12-28 16:19:41.600  9001  9001 W RenderThread: …". */
private val LOG_LINE = Regex("^\\S+\\s+\\S+\\s+\\d+\\s+\\d+\\s+([VDIWEF])\\s")

private fun levelOf(message: String): Char? = LOG_LINE.find(message)?.groupValues?.get(1)?.single()

@Composable
internal fun LogcatPanel(
    entries: List<LogcatEntry>,
    status: String,
    running: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var level by rememberSaveable { mutableStateOf(LogLevel.ALL) }
    val shown = remember(entries, query, level) {
        entries.filter { level.accepts(levelOf(it.message)) && (query.isBlank() || it.message.contains(query.trim(), ignoreCase = true)) }.takeLast(1_000)
    }
    val list = rememberLazyListState()
    LaunchedEffect(shown.size) {
        // Só acompanha as linhas novas quem já está no fim.
        val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (shown.isNotEmpty() && last >= shown.size - 12) list.scrollToItem(shown.lastIndex)
    }
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolButtonRow {
            ToolAction(if (running) "Parar" else "Iniciar", if (running) IdeIcons.stop else IdeIcons.play, if (running) onStop else onStart, Modifier.weight(1f), active = !running)
            ToolAction("Limpar", IdeIcons.delete, onClear, Modifier.weight(1f), enabled = entries.isNotEmpty())
            ToolAction("Partilhar", IdeIcons.share, {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shown.joinToString("\n") { it.message })
                context.startActivity(Intent.createChooser(send, tr("Partilhar Logcat")))
            }, Modifier.weight(1f), enabled = shown.isNotEmpty())
        }
        ToolTabs(LogLevel.entries, level, { level = it }, { it.label })
        IdeTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Procurar texto ou etiqueta") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("$status · ${shown.size} linhas", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.card)).background(IdeColors.Terminal)) {
            if (shown.isEmpty()) Text(if (running) "À espera de mensagens…" else "Toca em Iniciar para ver as mensagens.", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp), list) {
                items(shown) { entry ->
                    val color = when (levelOf(entry.message)) {
                        'E', 'F' -> IdeColors.Error
                        'W' -> IdeColors.Warning
                        'I' -> IdeColors.Text
                        else -> IdeColors.TextDim
                    }
                    RawText(entry.message, Modifier.padding(vertical = 2.dp), color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                }
            }
        }
    }
}

private data class ToolStatus(val name: String, val state: String, val detail: String)

/** Corre `ferramenta --version` com o ambiente das ferramentas da app; devolve o código de saída e a primeira linha. */
private fun probe(context: Context, file: File, arguments: List<String>, seconds: Long): Pair<Int?, String> {
    val output = File(context.cacheDir, "tool-version-${System.nanoTime()}.txt")
    return try {
        val process = ProcessBuilder(listOf(file.absolutePath) + arguments).redirectErrorStream(true).redirectOutput(output)
            .also { configureToolEnvironment(it, context, file) }.start()
        if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            null to "Não respondeu em $seconds segundos."
        } else {
            process.exitValue() to output.useLines { lines -> lines.firstOrNull(String::isNotBlank) }.orEmpty().trim().take(200)
        }
    } catch (error: Exception) {
        null to (error.message ?: error.javaClass.simpleName)
    } finally {
        output.delete()
    }
}

/** As bibliotecas do próprio programa vêm primeiro: as de outra ferramenta podem ser de outra versão. */
private fun configureToolEnvironment(builder: ProcessBuilder, context: Context, program: File) {
    val toolchain = File(context.filesDir, "toolchain")
    val cpp = File(toolchain, "cpp/usr")
    val git = File(toolchain, "git/usr")
    val lldb = File(toolchain, "lldb/usr")
    val java = File(toolchain, "java/usr/lib/jvm/java-25-openjdk")
    val environment = builder.environment()
    fun paths(folders: List<File>, inherited: String?) =
        (folders.filter(File::isDirectory).map(File::getAbsolutePath) + inherited.orEmpty().split(File.pathSeparator)).filter(String::isNotBlank).distinct().joinToString(File.pathSeparator)
    environment["PATH"] = paths(listOf(File(cpp, "bin"), File(git, "bin"), File(lldb, "bin"), File(java, "bin"), File("/system/bin")), environment["PATH"])
    environment["LD_LIBRARY_PATH"] = paths(listOf(File(program.parentFile?.parentFile, "lib"), File(cpp, "lib"), File(git, "lib"), File(lldb, "lib"), File(java, "lib"), File(java, "lib/server")), environment["LD_LIBRARY_PATH"])
    environment["HOME"] = File(context.filesDir, "home").apply { mkdirs() }.absolutePath
    environment["TMPDIR"] = context.cacheDir.absolutePath
}

private fun inspectTools(context: Context): List<ToolStatus> {
    val paths = ToolchainPaths(File(context.filesDir, "toolchain"))
    val programs = listOf(
        Triple("Clang (C e C++)", paths.clang, "--version"),
        Triple("OpenJDK", paths.java, "-version"),
        Triple("Git", File(context.filesDir, WorkspaceGitManager.INSTALL_DIRECTORY + "/usr/bin/git"), "--version"),
        Triple("AAPT2 (recursos)", paths.aapt2, "version"),
        Triple("LLDB (depurador)", DebuggerInstaller.executable(context), "--version"),
    ).map { (name, file, argument) ->
        if (!file.isFile) ToolStatus(name, "Em falta", "Ainda não foi instalado")
        else probe(context, file, listOf(argument), 15).let { (code, text) ->
            ToolStatus(name, if (code == 0) "Pronto" else "Falhou", text.ifBlank { "Terminou com o código $code" })
        }
    }
    val files = listOf(
        "Kotlin" to paths.kotlinCompilerJar,
        "D8 (DEX)" to paths.d8Jar,
        "Assinatura de APK" to paths.apksignerJar,
        "Plataforma Android" to paths.androidJar,
    ).map { (name, file) ->
        if (file.isFile) ToolStatus(name, "Pronto", "%.1f MB".format(file.length() / 1_048_576.0)) else ToolStatus(name, "Em falta", "Ainda não foi instalado")
    }
    return programs + files
}

@Composable
internal fun ToolInventoryPanel(onOpenSdkManager: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var tools by remember { mutableStateOf<List<ToolStatus>?>(null) }
    var round by remember { mutableStateOf(0) }
    LaunchedEffect(round) {
        tools = null
        tools = withContext(Dispatchers.IO) { inspectTools(context) }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolButtonRow {
            ToolButton("Instalar ou atualizar", onOpenSdkManager, Modifier.weight(1f), IdeIcons.download, primary = true)
            ToolButton("Verificar", { round++ }, Modifier.weight(1f), IdeIcons.refresh, enabled = tools != null)
        }
        val found = tools
        if (found == null) Text("A verificar as ferramentas…", Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Column(Modifier.fillMaxWidth().panel()) {
            found.forEachIndexed { index, tool ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val color = stateColor(tool.state)
                ToolRow(tool.name, tool.detail, onClick = null, leading = {
                    Icon(if (tool.state == "Pronto") IdeIcons.check else IdeIcons.warning, null, Modifier.size(IdeUiMetrics.Icon.toolbar), tint = color)
                }) { StateLabel(tool.state, color) }
            }
        }
    }
}

@Composable
internal fun DebuggerPanel(project: File?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lldb = remember { DebuggerInstaller.executable(context) }
    val installing by DebuggerInstaller.progress.collectAsStateWithLifecycle()
    var installed by remember { mutableStateOf(DebuggerInstaller.isInstalled(context)) }
    var target by rememberSaveable(project?.path) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<TerminalShellSession?>(null) }
    DisposableEffect(session) {
        val current = session
        // O âmbito do ecrã já terminou quando isto corre.
        onDispose { if (current != null) CoroutineScope(Dispatchers.IO).launch { current.close() } }
    }

    fun start() {
        val root = project ?: return
        busy = true
        problem = null
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val candidate = File(root, target.trim()).canonicalFile
                    require(candidate.path.startsWith(root.canonicalPath + File.separator)) { "O programa tem de estar dentro do projeto." }
                    require(candidate.isFile) { "Esse ficheiro não existe no projeto." }
                    val (code, text) = probe(context, lldb, listOf("--version"), 60)
                    check(code == 0) { "O LLDB não arrancou: $text" }
                    candidate
                }
                fun quoted(path: String) = "'" + path.replace("'", "'\\''") + "'"
                val created = withContext(Dispatchers.IO) { TerminalShellSession.create(context, root) }
                session = created
                // Pára em main, para que "Passo" e "Variáveis" sirvam logo depois de "Correr".
                created.sendControlBytes("LD_LIBRARY_PATH=${quoted(File(lldb.parentFile?.parentFile, "lib").absolutePath)}:\"\$LD_LIBRARY_PATH\" ${quoted(lldb.absolutePath)} --file ${quoted(file.absolutePath)} --one-line 'breakpoint set --name main'\n".toByteArray())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                problem = error.message ?: error.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    val active = session
    if (active != null) {
        val status by active.status.collectAsStateWithLifecycle()
        val controller = remember(active.id) { TerminalController() }
        val modifiers = remember(active.id) { TerminalModifierState() }
        Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.card)).background(IdeColors.Terminal)) {
                TerminalSurface(active, controller, modifiers, Modifier.fillMaxSize())
            }
            fun command(text: String): () -> Unit = { active.sendControlBytes((text + "\n").toByteArray()) }
            ToolButtonRow {
                ToolButton("Correr", command("run"), Modifier.weight(1f), enabled = status.running)
                ToolButton("Passo", command("next"), Modifier.weight(1f), enabled = status.running)
                ToolButton("Entrar", command("step"), Modifier.weight(1f), enabled = status.running)
                ToolButton("Seguir", command("continue"), Modifier.weight(1f), enabled = status.running)
            }
            ToolButtonRow {
                ToolButton("Variáveis", command("frame variable"), Modifier.weight(1f), enabled = status.running)
                ToolButton("Pilha", command("bt"), Modifier.weight(1f), enabled = status.running)
                ToolButton("Pausar", { active.sendControlBytes(byteArrayOf(3)) }, Modifier.weight(1f), enabled = status.running)
                ToolButton("Fechar", { session = null }, Modifier.weight(1f))
            }
        }
        return
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            installing != null -> ToolEmpty(IdeIcons.download, "A instalar o depurador", "Só acontece uma vez.") {
                LinearProgressIndicator(progress = { installing ?: 0f }, modifier = Modifier.fillMaxWidth())
            }
            !installed -> ToolEmpty(IdeIcons.build, "O depurador não está instalado", "O LLDB corre programas C e C++ passo a passo.") {
                ToolButton("Instalar o depurador", {
                    problem = null
                    scope.launch {
                        try {
                            DebuggerInstaller.ensure(context)
                        } catch (error: kotlinx.coroutines.CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            problem = "O depurador não foi instalado: ${error.message ?: error.javaClass.simpleName}"
                        }
                        installed = DebuggerInstaller.isInstalled(context)
                    }
                }, Modifier.fillMaxWidth(), IdeIcons.download, primary = true)
            }
            project == null -> ToolEmpty(IdeIcons.play, "Nenhum projeto aberto", "Abre um projeto com código C ou C++ para o depurar.")
            else -> ToolPanel {
                Text("Depurar um programa C ou C++", style = MaterialTheme.typography.titleSmall)
                IdeTextField(value = target, onValueChange = { target = it }, label = { Text("Programa, a partir da pasta do projeto") }, placeholder = { Text("build/bin/app") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ToolButton(if (busy) "A iniciar…" else "Iniciar depurador", ::start, Modifier.fillMaxWidth(), IdeIcons.play, primary = true, enabled = !busy && target.isNotBlank())
            }
        }
        problem?.let { ToolPanel { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) } }
    }
}
