package com.amatchstudio.code.ide

import com.amatchstudio.code.core.NativeCore

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Process as AndroidProcess
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amatchstudio.code.projectmodel.Language
import com.amatchstudio.code.projectmodel.ProjectModelLoader
import com.amatchstudio.code.projectmodel.ProjectNames
import com.amatchstudio.code.projectmodel.ProjectTemplates
import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildWorkspace
import com.amatchstudio.code.projectmodel.BuildWorkspaceEditor
import com.amatchstudio.code.projectmodel.BuildWorkspaceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import com.amatchstudio.code.buildengine.ProcessOutputEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A primeira linha diferente, contada a partir de 1. */
internal fun firstChangedLine(before: String, after: String): Int {
    val shared = before.commonPrefixWith(after)
    return shared.count { it == '\n' } + 1
}

/** True only for conventional Android resource source sets inside this project. */
internal fun isAndroidResourceDirectory(projectRoot: File, candidate: File): Boolean = runCatching {
    val root = projectRoot.canonicalFile.toPath()
    val resources = candidate.canonicalFile
    val folder = resources.toPath()
    val sourceSet = resources.parentFile ?: return@runCatching false
    val srcRoot = sourceSet.parentFile ?: return@runCatching false
    resources.isDirectory && resources.name == "res" && folder.startsWith(root) &&
        sourceSet.name != "res" && srcRoot.name == "src"
}.getOrDefault(false)

data class BuildLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val channel: String,
    val message: String,
) {
    val severity: String
        get() = when {
            channel == "ERROR" || channel == "STEP_ERROR" -> "ERROR"
            channel == "EXIT" && !message.endsWith("=0") -> "ERROR"
            // Nestes canais, "failed" ou "exception" pode ser só o nome de um ficheiro.
            channel == "COMMAND" -> "INFO"
            channel == "TASK_STATUS" -> if (message.startsWith("[FAILED]")) "ERROR" else "INFO"
            Regex("(?i)error:|fatal|exception|failed").containsMatchIn(message) -> "ERROR"
            // O compilador do Kotlin escreve também as informações neste canal.
            channel == "STDERR" && message.startsWith("info:") -> "INFO"
            channel == "STDERR" || Regex("(?i)warning:|deprecated").containsMatchIn(message) -> "WARNING"
            else -> "INFO"
        }

    fun displayTime(): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMillis))
}

data class BuildStepEntry(
    val id: Long,
    val name: String,
    val status: String,
    val detail: String = "",
)

data class LogcatEntry(val id: Long, val message: String)

data class ProjectEntry(
    val name: String,
    val dir: File,
    val modified: Long,
    val languages: String,
    /** O ícone que o código do projeto define, já desenhado. */
    val launcherIcon: Bitmap? = null,
)

sealed interface BuildPanelState {
    data object Idle : BuildPanelState
    data class Running(val stage: String, val variant: BuildVariant, val bundle: Boolean = false) : BuildPanelState
    data class Done(val outcome: BuildOutcome, val variant: BuildVariant, val autoInstall: Boolean, val bundle: Boolean = false) : BuildPanelState
}

data class IdeUiState(
    val projects: List<ProjectEntry> = emptyList(),
    val project: File? = null,
    val tree: List<NativeWorkspaceFiles.Entry> = emptyList(),
    val expanded: Set<String> = emptySet(),
    val treeMode: NativeWorkspaceFiles.TreeMode = NativeWorkspaceFiles.TreeMode.PROJECT,
    val treeSort: NativeWorkspaceFiles.TreeSort = NativeWorkspaceFiles.TreeSort.NAME,
    val tabs: List<File> = emptyList(),
    val activeIndex: Int = -1,
    val activeText: String = "",
    /** Muda sempre que o editor precisa ser recarregado (troca de aba, arquivo alterado por fora). */
    val editorRevision: Int = 0,
    val jumpLine: Int? = null,
    val dirty: Set<String> = emptySet(),
    val build: BuildPanelState = BuildPanelState.Idle,
    val lastApk: File? = null,
    /** A app pronta a abrir na prévia. */
    val previewApk: File? = null,
    val imagePreview: File? = null,
    val notice: String? = null,
    val findQuery: String = "",
    val findHits: List<NativeWorkspaceFiles.SearchHit> = emptyList(),
    val fileIndex: List<File> = emptyList(),
    val buildLogEntries: List<BuildLogEntry> = emptyList(),
    val buildLogPath: String? = null,
    val buildSteps: List<BuildStepEntry> = emptyList(),
    /** Pedidos dos agentes do terminal que só o ecrã pode cumprir. */
    val installRequest: File? = null,
    val launchRequest: String? = null,
    val logcatEntries: List<LogcatEntry> = emptyList(),
    val logcatStatus: String = "Stopped",
    val logcatRunning: Boolean = false,
) {
    val activeFile: File? get() = tabs.getOrNull(activeIndex)
}

/** Estado e acoes da IDE: projetos, abas, arquivos, busca e build. */
class IdeViewModel(application: Application) : AndroidViewModel(application) {
    private val projectsRoot = File(application.filesDir, "projects").apply { mkdirs() }
    private val builder = ProjectBuilder(application)
    val settings = IdeSettings(application)
    private val treePreferences = application.getSharedPreferences("ide-project-tree", Application.MODE_PRIVATE)
    private val buildLogFile = File(application.filesDir, "logs/build-last.log").apply {
        parentFile?.mkdirs()
    }
    private val buildLogLock = Any()
    private var logcatJob: Job? = null
    @Volatile private var logcatProcess: Process? = null

    private val _state = MutableStateFlow(
        IdeUiState(
            projects = scanProjects(),
            buildLogEntries = loadPreviousBuildLog(),
            buildLogPath = buildLogFile.absolutePath,
        )
    )
    val state: StateFlow<IdeUiState> = _state.asStateFlow()

    /** Texto de cada arquivo aberto (a versao mais recente conhecida). */
    private val buffers = HashMap<String, String>()
    private var textProvider: ((String) -> String?)? = null
    private var searchJob: Job? = null

    /** Preenchido pelo gerenciador de keystore: chave usada no build Release. */
    var signingProvider: ((File, BuildVariant) -> SigningSpec?)? = null

    private fun loadPreviousBuildLog(): List<BuildLogEntry> = runCatching {
        if (!buildLogFile.isFile) return@runCatching emptyList()
        buildLogFile.readLines().takeLast(20_000).mapIndexed { index, line ->
            val parts = line.split('\t', limit = 3)
            val timestamp = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            val channel = parts.getOrNull(1) ?: "LOG"
            val message = parts.getOrNull(2).orEmpty().replace("\\n", "\n")
            BuildLogEntry(index.toLong(), timestamp, channel, message)
        }
    }.getOrDefault(emptyList())

    private fun appendBuildLog(channel: String, message: String) {
        val timestamp = System.currentTimeMillis()
        val lines = message.replace("\r", "").split('\n').filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        synchronized(buildLogLock) {
            val entries = lines.map { line ->
                BuildLogEntry(System.nanoTime(), timestamp, channel, line)
            }
            runCatching {
                buildLogFile.parentFile?.mkdirs()
                entries.forEach { entry ->
                    val safeMessage = entry.message.replace("\t", " ").replace("\n", "\\n")
                    buildLogFile.appendText("${entry.timestampMillis}\t${entry.channel}\t$safeMessage\n")
                }
            }
            _state.update { current ->
                current.copy(
                    buildLogEntries = (current.buildLogEntries + entries).takeLast(20_000),
                    buildLogPath = buildLogFile.absolutePath,
                )
            }
        }
    }

    private fun onBuildOutput(event: ProcessOutputEvent) {
        // COMMAND/STDOUT/STDERR/EXIT ficam no Log em tempo real.
        // Steps é alimentado pelas etapas reais do BuildPipeline no fim do estágio,
        // evitando contar compiladores internos e resumos duplicados como duas tarefas.
        val task = if (event.channel == "TASK_STATUS") BuildTaskStatus.parse(event.message) else null
        // O compilador já escreveu os erros dele; repeti-los com a etapa duplicava-os no registo.
        val log = if (task?.status == "FAILED" && '\n' in task.detail) "[FAILED] ${task.name} (${task.duration} ms)" else event.message
        appendBuildLog(event.channel, log)
        if (event.channel != "TASK_STATUS" && event.channel != "STEP_OK" && event.channel != "STEP_ERROR") return
        val parsed = if (event.channel == "TASK_STATUS") {
            val timing = listOfNotNull(task?.detail?.ifBlank { null }, task?.duration?.let { "$it ms" }).joinToString(" · ")
            Triple(task?.status ?: "RECOMPILED", task?.name ?: event.message, timing)
        } else {
            val parts = event.message.split(':', limit = 2)
            Triple(if (event.channel == "STEP_OK") "RECOMPILED" else "FAILED",
                parts.first(), parts.getOrNull(1).orEmpty().trim())
        }
        val id = System.nanoTime()
        _state.update { current ->
            current.copy(
                buildSteps = current.buildSteps + BuildStepEntry(
                    id,
                    parsed.second,
                    parsed.first,
                    parsed.third,
                )
            )
        }
    }

    fun clearBuildLogs() {
        synchronized(buildLogLock) {
            runCatching {
                buildLogFile.parentFile?.mkdirs()
                buildLogFile.writeText("")
            }
            _state.update { it.copy(buildLogEntries = emptyList(), buildLogPath = buildLogFile.absolutePath) }
        }
    }

    fun fullBuildLog(): String = runCatching {
        if (buildLogFile.isFile) buildLogFile.readText() else
            _state.value.buildLogEntries.joinToString("\n") { "${it.displayTime()} [${it.channel}] ${it.message}" }
    }.getOrDefault("Não foi possível ler o ficheiro de log.")

    fun startLogcat() {
        if (_state.value.logcatRunning || logcatJob?.isActive == true) return
        _state.update { it.copy(logcatStatus = "A iniciar…") }
        logcatJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val pid = AndroidProcess.myPid()
                val executable = if (File("/system/bin/logcat").canExecute()) "/system/bin/logcat" else "logcat"
                val process = ProcessBuilder(executable, "-v", "threadtime", "--pid=$pid")
                    .redirectErrorStream(true)
                    .start()
                logcatProcess = process
                if (!isActive) {
                    process.destroyForcibly()
                    return@launch
                }
                _state.update {
                    it.copy(logcatRunning = true, logcatStatus = "Mensagens desta app · processo $pid")
                }
                process.inputStream.bufferedReader().use { reader ->
                    while (isActive) {
                        val line = reader.readLine() ?: break
                        val entry = LogcatEntry(System.nanoTime(), line)
                        _state.update { current ->
                            current.copy(logcatEntries = (current.logcatEntries + entry).takeLast(2_000))
                        }
                    }
                }
                val exitCode = process.waitFor()
                if (isActive && exitCode != 0) {
                    _state.update {
                        it.copy(
                            logcatRunning = false,
                            logcatStatus = "O Logcat terminou (código $exitCode). O Android pode ter recusado o acesso.",
                        )
                    }
                } else if (isActive) {
                    _state.update { it.copy(logcatRunning = false, logcatStatus = "Parado") }
                }
            } catch (error: Exception) {
                if (isActive) {
                    val message = error.message ?: error.javaClass.simpleName
                    _state.update {
                        it.copy(logcatRunning = false, logcatStatus = "Logcat indisponível: $message")
                    }
                }
            } finally {
                logcatProcess = null
            }
        }
    }

    fun stopLogcat() {
        logcatProcess?.destroy()
        logcatProcess = null
        logcatJob?.cancel()
        logcatJob = null
        _state.update { it.copy(logcatRunning = false, logcatStatus = "Parado") }
    }

    fun clearLogcat() {
        _state.update { it.copy(logcatEntries = emptyList()) }
    }

    // ---------- projetos ----------

    private fun languageLabel(language: Language): String = when (language) {
        Language.C -> "C"
        Language.CPP -> "C++"
        Language.JAVA -> "Java"
        Language.KOTLIN -> "Kotlin"
    }

    /** Repositórios clonados e projetos Gradle, que não têm o manifesto desta app. */
    private fun isImportedProject(dir: File): Boolean =
        listOf(".git", "settings.gradle.kts", "settings.gradle", "build.gradle.kts", "build.gradle", "CMakeLists.txt").any { File(dir, it).exists() }

    private fun scanProjects(): List<ProjectEntry> =
        (projectsRoot.listFiles() ?: emptyArray())
            .filter { it.isDirectory && (ProjectModelLoader.fileFor(it).isFile || isImportedProject(it)) }
            .map { dir ->
                // Migrate older project folders to a real default launcher icon before listing them.
                val native = ProjectModelLoader.fileFor(dir).isFile
                if (native) runCatching { ProjectTemplates.ensureDefaultLauncherIcons(dir) }
                val model = if (native) runCatching { ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(dir)) }.getOrNull() else null
                val languages = model?.languages?.joinToString(" · ") { languageLabel(it) } ?: if (native) "" else "Projeto clonado"
                ProjectEntry(model?.name?.trim()?.ifEmpty { null } ?: dir.name, dir, dir.lastModified(), languages, ProjectIcon.load(dir, 160))
            }
            .sortedByDescending { it.modified }

    fun refreshProjects() {
        viewModelScope.launch(Dispatchers.IO) {
            val projects = scanProjects()
            _state.update { it.copy(projects = projects) }
        }
    }

    /** Cria o projeto e o abre. Devolve a mensagem de erro, ou null se deu certo. */
    fun createProject(
        templateId: String,
        name: String,
        packageName: String,
        minSdk: Int = 26,
        targetSdk: Int = ProjectTemplates.supportedTargetSdkLevels.last(),
    ): String? = try {
        val dir = ProjectTemplates.create(
            templateId, name.trim(), packageName.trim(), projectsRoot,
            minSdk = minSdk,
            targetSdk = targetSdk,
        )
        refreshProjects()
        openProject(dir)
        null
    } catch (e: IllegalArgumentException) {
        e.message ?: "Dados inválidos."
    } catch (e: Exception) {
        "Falha ao criar o projeto: ${e.message}"
    }

    fun suggestPackage(name: String): String = ProjectNames.suggestPackage(name)

    fun deleteProject(entry: ProjectEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            entry.dir.deleteRecursively()
            _state.update { it.copy(projects = scanProjects()) }
        }
    }

    fun openProject(directory: File) {
        // `filesDir` é um atalho para outro caminho; a árvore usa o real e os caminhos relativos têm de bater certo.
        val dir = runCatching { directory.canonicalFile }.getOrDefault(directory)
        buffers.clear()
        dir.setLastModified(System.currentTimeMillis())
        // Expande as raízes de código mais comuns, incluindo projetos Android com app/src.
        // Mantém o explorador útil tanto para os templates nativos do QT Creator como para projetos importados.
        val treeMode = loadTreeMode(dir)
        val treeSort = loadTreeSort(dir, treeMode)
        val expanded = loadTreeExpansion(dir, treeMode) ?: defaultExpandedTree(dir)
        _state.update {
            it.copy(
                project = dir, expanded = expanded, treeMode = treeMode, treeSort = treeSort, tabs = emptyList(), activeIndex = -1, activeText = "", dirty = emptySet(),
                build = BuildPanelState.Idle, findQuery = "", findHits = emptyList(), fileIndex = emptyList(),
                editorRevision = it.editorRevision + 1,
            )
        }
        refreshTree()
        val first = NativeWorkspaceFiles.allTextFiles(dir).firstOrNull { it.path.contains("/src/") }
        if (first != null) openFile(first)
    }

    fun closeProject() {
        saveAll()
        buffers.clear()
        _state.update {
            it.copy(project = null, tree = emptyList(), tabs = emptyList(), activeIndex = -1, activeText = "", dirty = emptySet(), projects = scanProjects())
        }
    }

    // ---------- editor ----------

    fun attachEditor(provider: ((String) -> String?)?) {
        textProvider = provider
    }

    private fun activePath(): String? = _state.value.activeFile?.absolutePath

    /** Copia o texto do editor ativo para o buffer. */
    private fun syncActive() {
        val path = activePath() ?: return
        val text = textProvider?.invoke(path) ?: return
        buffers[path] = text
    }

    fun markDirty() {
        val path = activePath() ?: return
        if (path !in _state.value.dirty) _state.update { it.copy(dirty = it.dirty + path) }
    }

    private fun select(tabs: List<File>, index: Int, jump: Int? = null) {
        val file = tabs[index]
        val text = buffers.getOrPut(file.absolutePath) { runCatching { file.readText() }.getOrDefault("").also { onDisk[file.absolutePath] = it.hashCode() } }
        _state.update {
            it.copy(tabs = tabs, activeIndex = index, activeText = text, editorRevision = it.editorRevision + 1, jumpLine = jump)
        }
    }

    fun openFile(file: File, line: Int? = null) {
        syncActive()
        if (file.extension.lowercase() in com.amatchstudio.code.preview.PREVIEW_IMAGES) {
            _state.update { it.copy(imagePreview = file) }
            return
        }
        if (!NativeWorkspaceFiles.isEditableText(file)) {
            notify("Este arquivo não pode ser editado (binário ou maior que 2 MB).")
            return
        }
        val path = file.absolutePath
        var tabs = _state.value.tabs
        var index = tabs.indexOfFirst { it.absolutePath == path }
        if (index < 0) {
            val text = try {
                file.readText()
            } catch (e: IOException) {
                notify("Não foi possível abrir o arquivo: ${e.message}")
                return
            }
            buffers[path] = text
            onDisk[path] = text.hashCode()
            tabs = tabs + file
            index = tabs.lastIndex
        }
        select(tabs, index, line)
    }

    fun selectTab(index: Int) {
        syncActive()
        val tabs = _state.value.tabs
        if (index in tabs.indices) select(tabs, index)
    }

    fun consumeJump() {
        _state.update { it.copy(jumpLine = null) }
    }

    fun closeTab(index: Int) {
        syncActive()
        val s = _state.value
        val file = s.tabs.getOrNull(index) ?: return
        val path = file.absolutePath
        if (path in s.dirty) writeBuffer(path)
        buffers.remove(path)
        val tabs = s.tabs.filterIndexed { i, _ -> i != index }
        val dirty = s.dirty - path
        if (tabs.isEmpty()) {
            _state.update { it.copy(tabs = tabs, activeIndex = -1, activeText = "", dirty = dirty, editorRevision = it.editorRevision + 1) }
            return
        }
        val newActive = when {
            index < s.activeIndex -> s.activeIndex - 1
            index == s.activeIndex -> minOf(index, tabs.lastIndex)
            else -> s.activeIndex
        }
        _state.update { it.copy(dirty = dirty) }
        select(tabs, newActive)
    }

    private fun writeBuffer(path: String) {
        val text = buffers[path] ?: return
        try {
            File(path).writeText(text)
            onDisk[path] = text.hashCode()
        } catch (e: IOException) {
            notify("Não foi possível salvar ${File(path).name}: ${e.message}")
        }
    }

    fun save() {
        syncActive()
        val path = activePath() ?: return
        writeBuffer(path)
        _state.update { it.copy(dirty = it.dirty - path) }
    }

    fun saveAll() {
        syncActive()
        val dirty = _state.value.dirty
        if (dirty.isEmpty()) return
        dirty.forEach { writeBuffer(it) }
        _state.update { it.copy(dirty = emptySet()) }
    }

    /** Recarrega do disco um arquivo alterado por fora (ex.: pela IA). */
    fun reloadFromDisk(file: File) {
        val path = file.absolutePath
        val s = _state.value
        val index = s.tabs.indexOfFirst { it.absolutePath == path }
        buffers.remove(path)
        refreshTree()
        if (index < 0) return
        _state.update { it.copy(dirty = it.dirty - path) }
        if (index == s.activeIndex) select(s.tabs, index) else buffers[path] = runCatching { file.readText() }.getOrDefault("")
    }

    /** O texto que cada ficheiro aberto tinha no disco quando foi lido ou guardado. */
    private val onDisk = HashMap<String, Int>()

    /**
     * O agente do chat, um agente do terminal ou um comando mudaram ficheiros. Os que estão abertos mostram
     * logo o que ficou no disco; sem isto, guardar o texto antigo apagava essas mudanças.
     */
    fun filesChanged() {
        syncActive()
        refreshTree()
        val current = _state.value
        val active = current.activeFile
        var activeLine: Int? = null
        current.tabs.forEach { file ->
            val path = file.absolutePath
            val now = if (file.isFile) runCatching { file.readText() }.getOrNull() ?: return@forEach else null
            if (path in current.dirty) {
                if (now != null && onDisk[path] != null && onDisk[path] != now.hashCode()) {
                    onDisk[path] = now.hashCode()
                    notify("${file.name} mudou fora do editor. O teu texto por guardar ficou como está.")
                }
                return@forEach
            }
            val before = buffers[path] ?: return@forEach
            if (now == before) return@forEach
            buffers.remove(path)
            if (file == active && now != null) activeLine = firstChangedLine(before, now)
        }
        val kept = current.tabs.filter { it.isFile || it.absolutePath in current.dirty }
        when {
            kept.isEmpty() && current.tabs.isNotEmpty() -> _state.update { it.copy(tabs = emptyList(), activeIndex = -1, activeText = "", editorRevision = it.editorRevision + 1) }
            kept.size != current.tabs.size || activeLine != null -> select(kept, kept.indexOf(active).coerceAtLeast(0), activeLine)
        }
    }

    /** Vigia os ficheiros abertos e as pastas visíveis. Os agentes do terminal trabalham muito tempo sem acabar o comando. */
    suspend fun watchFiles() {
        var before = emptyMap<String, Long>()
        while (true) {
            kotlinx.coroutines.delay(1_500)
            val current = _state.value
            val root = current.project ?: continue
            val now = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                (current.tabs + root + current.expanded.map(::File)).associate { it.path to it.lastModified() * 31 + it.length() }
            }
            val changed = now.any { (path, stamp) -> before[path].let { it != null && it != stamp } }
            before = now
            if (changed) filesChanged()
        }
    }

    /** Volta a ler os separadores abertos depois de o Git trocar ficheiros; os que deixaram de existir fecham. */
    fun reloadAllFromDisk() {
        val current = _state.value
        val active = current.activeFile
        // O texto ainda por guardar é de quem escreve e fica como está.
        val kept = current.tabs.filter { it.isFile || it.absolutePath in current.dirty }
        buffers.keys.retainAll(current.dirty)
        refreshTree()
        if (kept.isEmpty()) {
            _state.update { it.copy(tabs = emptyList(), activeIndex = -1, activeText = "", editorRevision = it.editorRevision + 1) }
        } else {
            select(kept, kept.indexOf(active).coerceAtLeast(0))
        }
    }

    /** Texto atual de um arquivo (do editor, se estiver aberto; senao do disco). */
    fun currentText(file: File): String {
        syncActive()
        return buffers[file.absolutePath] ?: runCatching { file.readText() }.getOrDefault("")
    }

    // ---------- arvore e arquivos ----------

    private fun treePreferenceKey(root: File, suffix: String): String =
        "${runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)}::$suffix"

    private fun loadTreeMode(root: File): NativeWorkspaceFiles.TreeMode =
        runCatching {
            NativeWorkspaceFiles.TreeMode.valueOf(
                treePreferences.getString(treePreferenceKey(root, "mode"), null) ?: NativeWorkspaceFiles.TreeMode.PROJECT.name
            )
        }.getOrDefault(NativeWorkspaceFiles.TreeMode.PROJECT)

    private fun loadTreeSort(root: File, mode: NativeWorkspaceFiles.TreeMode): NativeWorkspaceFiles.TreeSort =
        runCatching {
            NativeWorkspaceFiles.TreeSort.valueOf(
                treePreferences.getString(treePreferenceKey(root, "sort.${mode.name}"), null) ?: NativeWorkspaceFiles.TreeSort.NAME.name
            )
        }.getOrDefault(NativeWorkspaceFiles.TreeSort.NAME)

    private fun loadTreeExpansion(root: File, mode: NativeWorkspaceFiles.TreeMode): Set<String>? {
        val stored = treePreferences.getStringSet(treePreferenceKey(root, "expanded.${mode.name}"), null)
            ?: return null
        val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return emptySet()
        return stored.mapNotNull { raw ->
            runCatching { File(raw).canonicalFile }
                .getOrNull()
                ?.takeIf { it.toPath().startsWith(canonicalRoot.toPath()) && it.isDirectory }
                ?.absolutePath
        }.toSet()
    }

    private fun saveTreeExpansion(root: File, mode: NativeWorkspaceFiles.TreeMode, expanded: Set<String>) {
        treePreferences.edit()
            .putStringSet(treePreferenceKey(root, "expanded.${mode.name}"), expanded.toSet())
            .apply()
    }

    private fun defaultExpandedTree(root: File): Set<String> {
        val sourceRoots = listOf(File(root, "src"), File(root, "app"), File(root, "app/src"))
        return sourceRoots.filter { it.isDirectory }
            .flatMap { source ->
                source.walkTopDown()
                    .onEnter { it == source || (it.name != "build" && !it.name.startsWith(".")) }
                    .filter { it.isDirectory }
                    .take(200)
                    .map { it.absolutePath }
                    .toList()
            }.toSet()
    }

    fun setTreeMode(mode: NativeWorkspaceFiles.TreeMode) {
        val root = _state.value.project ?: return
        if (_state.value.treeMode == mode) return
        treePreferences.edit().putString(treePreferenceKey(root, "mode"), mode.name).apply()
        val expanded = loadTreeExpansion(root, mode) ?: if (mode == NativeWorkspaceFiles.TreeMode.PROJECT) {
            defaultExpandedTree(root)
        } else {
            emptySet()
        }
        val sort = loadTreeSort(root, mode)
        _state.update { current ->
            if (current.project?.absolutePath == root.absolutePath) current.copy(treeMode = mode, treeSort = sort, expanded = expanded)
            else current
        }
        refreshTree()
    }

    fun setTreeSort(sort: NativeWorkspaceFiles.TreeSort) {
        val current = _state.value
        val root = current.project ?: return
        if (current.treeSort == sort) return
        treePreferences.edit().putString(treePreferenceKey(root, "sort.${current.treeMode.name}"), sort.name).apply()
        _state.update { state ->
            if (state.project?.absolutePath == root.absolutePath && state.treeMode == current.treeMode) state.copy(treeSort = sort)
            else state
        }
        refreshTree()
    }

    fun refreshTree() {
        _state.update { s ->
            val root = s.project ?: return@update s
            s.copy(tree = NativeWorkspaceFiles.visibleTree(root, s.expanded, s.treeMode, s.treeSort))
        }
    }

    fun toggleFolder(dir: File) {
        val current = _state.value
        val root = current.project ?: return
        val path = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        val expanded = if (path in current.expanded) current.expanded - path else current.expanded + path
        _state.update { it.copy(expanded = expanded) }
        saveTreeExpansion(root, current.treeMode, expanded)
        refreshTree()
    }

    /** Abre no explorador o módulo selecionado e todos os seus diretórios ancestrais. */
    fun revealDirectory(directory: File) {
        val current = _state.value
        val root = current.project?.canonicalFile ?: return
        val target = runCatching { directory.canonicalFile }.getOrNull() ?: return
        if (!target.isDirectory || !target.toPath().startsWith(root.toPath())) return

        val expanded = current.expanded.toMutableSet()
        var cursor: File? = target
        while (cursor != null && cursor.toPath().startsWith(root.toPath())) {
            expanded += cursor.absolutePath
            if (cursor == root) break
            cursor = cursor.parentFile
        }
        _state.update { state ->
            if (state.project?.canonicalFile == root) state.copy(expanded = expanded) else state
        }
        saveTreeExpansion(root, current.treeMode, expanded)
        refreshTree()
    }

    /** Expand/collapse every directory in the selected tree view, with a bounded background traversal. */
    fun setAllFoldersExpanded(expand: Boolean) {
        val current = _state.value
        val root = current.project ?: return
        val mode = current.treeMode
        if (!expand) {
            _state.update { it.copy(expanded = emptySet()) }
            saveTreeExpansion(root, mode, emptySet())
            refreshTree()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val expanded = NativeWorkspaceFiles.allDirectories(root, mode)
            saveTreeExpansion(root, mode, expanded)
            _state.update { latest ->
                if (latest.project?.absolutePath == root.absolutePath && latest.treeMode == mode) {
                    latest.copy(expanded = expanded)
                } else latest
            }
            refreshTree()
        }
    }

    private fun expand(dir: File) {
        _state.update { it.copy(expanded = it.expanded + dir.absolutePath) }
    }

    /**
     * Resolve a name relative to a selected tree folder. Both nested paths ("src/native/new") and
     * ordinary names are accepted, but canonical-path checks keep creation inside the active project.
     */
    private fun nestedEntryTarget(parent: File, rawName: String): File? {
        val projectRoot = _state.value.project?.canonicalFile ?: return null
        val base = runCatching { parent.canonicalFile }.getOrNull() ?: return null
        if (!base.isDirectory || !base.toPath().startsWith(projectRoot.toPath())) return null
        val relative = rawName.trim().replace('\\', '/').trim('/')
        if (relative.isEmpty()) return null
        val segments = relative.split('/')
        if (segments.any { !NativeWorkspaceFiles.isValidEntryName(it) }) return null
        val target = runCatching {
            File(base, segments.joinToString(File.separator)).canonicalFile
        }.getOrNull() ?: return null
        return target.takeIf {
            it.toPath().startsWith(base.toPath()) && it.toPath().startsWith(projectRoot.toPath())
        }
    }

    /** Expande no explorador o caminho novo para o elemento recém-criado ficar visível. */
    private fun expandCreatedPath(base: File, leaf: File) {
        val root = runCatching { base.canonicalFile }.getOrNull() ?: return
        var cursor = runCatching { leaf.canonicalFile }.getOrNull() ?: return
        if (!cursor.toPath().startsWith(root.toPath())) return
        while (cursor.toPath().startsWith(root.toPath())) {
            expand(cursor)
            if (cursor == root) break
            cursor = cursor.parentFile ?: break
        }
        val current = _state.value
        current.project?.let { saveTreeExpansion(it, current.treeMode, current.expanded) }
    }

    /**
     * Starter content for common source/resource extensions. Java and Kotlin package names come from
     * the destination path under src/java or src/kotlin, so nested names keep the package in sync.
     */
    private fun scaffoldNewFileContent(projectRoot: File, target: File, templateKind: String? = null): String {
        val extension = target.extension.lowercase()
        val typeName = target.nameWithoutExtension
        val validType = typeName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))
        fun packageUnder(sourceLanguage: String): String? = runCatching {
            val layouts = when (sourceLanguage) {
                "java" -> listOf(
                    "src/java", "src/main/java", "src/test/java", "src/androidTest/java",
                    "app/src/main/java", "app/src/test/java", "app/src/androidTest/java",
                )
                "kotlin" -> listOf(
                    "src/kotlin", "src/main/kotlin", "src/test/kotlin", "src/androidTest/kotlin",
                    "app/src/main/kotlin", "app/src/test/kotlin", "app/src/androidTest/kotlin",
                )
                else -> emptyList()
            }
            val declaredModuleRoots = runCatching {
                BuildWorkspaceLoader.loadFromFile(File(projectRoot, BuildWorkspaceLoader.FILE_NAME))
                    .modules.map { File(projectRoot, it.path) }
            }.getOrDefault(emptyList())
            val moduleRoots = (listOf(projectRoot) + declaredModuleRoots)
                .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            val parent = requireNotNull(target.parentFile).canonicalFile
            val sourceRoot = moduleRoots
                .flatMap { moduleRoot -> layouts.map { File(moduleRoot, it) } }
                .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
                .filter { it.isDirectory && parent.toPath().startsWith(it.toPath()) }
                .maxByOrNull { it.toPath().nameCount }
                ?: return@runCatching null
            sourceRoot.toPath().relativize(parent.toPath()).toString()
                .split(File.separatorChar)
                .filter { it.isNotBlank() }
                .joinToString(".")
        }.getOrNull()

        return when (extension) {
            "java" -> {
                if (!validType) return ""
                val packageName = packageUnder("java").orEmpty()
                val declaration = when (templateKind) {
                    "interface" -> "public interface $typeName {\n}\n"
                    "enum" -> "public enum $typeName {\n}\n"
                    else -> "public class $typeName {\n}\n"
                }
                (if (packageName.isEmpty()) "" else "package $packageName;\n\n") + declaration
            }
            "kt" -> {
                if (!validType) return ""
                val packageName = packageUnder("kotlin").orEmpty()
                val declaration = when (templateKind) {
                    "interface" -> "interface $typeName {\n}\n"
                    "enum" -> "enum class $typeName {\n}\n"
                    "data-class" -> "data class $typeName(val value: String)\n"
                    "object" -> "object $typeName {\n}\n"
                    else -> "class $typeName {\n}\n"
                }
                (if (packageName.isEmpty()) "" else "package $packageName\n\n") + declaration
            }
            "xml" -> when (templateKind) {
                "xml-layout" ->
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                        "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"\n" +
                        "    android:layout_width=\"match_parent\"\n" +
                        "    android:layout_height=\"match_parent\">\n" +
                        "</LinearLayout>\n"
                "xml-values" ->
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n</resources>\n"
                else -> "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<root>\n</root>\n"
            }
            "c" -> {
                val symbol = typeName.replace(Regex("[^A-Za-z0-9_]"), "_").ifBlank { "new_source" }
                "/* C source created by AMATCH STUDIO CODE. */\nint " + symbol + "_init(void) {\n    return 0;\n}\n"
            }
            "cpp", "cc", "cxx" -> {
                val symbol = typeName.replace(Regex("[^A-Za-z0-9_]"), "_").ifBlank { "new_source" }
                "// C++ source created by AMATCH STUDIO CODE.\nint " + symbol + "_init() {\n    return 0;\n}\n"
            }
            "h", "hpp" -> "#pragma once\n\n// Add shared declarations here.\n"
            else -> ""
        }
    }

    fun createFile(parent: File, name: String, templateKind: String? = null): String? {
        val projectRoot = _state.value.project?.canonicalFile
            ?: return "Nenhum projeto está aberto."
        if (!projectRoot.isDirectory) return "A pasta do projeto não está disponível."
        val target = nestedEntryTarget(parent, name)
            ?: return "Caminho inválido. Use nomes válidos e / para separar subpastas."
        when (templateKind) {
            null -> Unit
            "class", "interface", "enum" -> {
                if (target.extension.lowercase() !in setOf("java", "kt")) {
                    return "Esse modelo só pode criar ficheiros Java ou Kotlin."
                }
                if (!target.nameWithoutExtension.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                    return "Usa um nome de tipo válido, sem espaços nem símbolos."
                }
            }
            "data-class", "object" -> {
                if (target.extension.lowercase() != "kt") return "Esse modelo só pode criar ficheiros Kotlin."
                if (!target.nameWithoutExtension.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                    return "Usa um nome de tipo válido, sem espaços nem símbolos."
                }
            }
            "xml-layout", "xml-values" -> {
                val expectedFolder = if (templateKind == "xml-layout") "layout" else "values"
                val resourceRoot = target.parentFile?.parentFile
                if (target.extension.lowercase() != "xml" || target.parentFile?.name != expectedFolder ||
                    resourceRoot == null || !isAndroidResourceDirectory(projectRoot, resourceRoot)
                ) {
                    return "Modelos XML só podem ser criados em res/$expectedFolder de um source set Android."
                }
                if (!target.nameWithoutExtension.matches(Regex("[a-z][a-z0-9_]*"))) {
                    return "Usa um nome de recurso em minúsculas, com letras, números e underscore."
                }
            }
            else -> return "Modelo de ficheiro desconhecido."
        }
        if (target.exists()) return "Já existe um item com esse nome."
        return try {
            val targetParent = target.parentFile ?: return "Pasta de destino inválida."
            val starterContent = scaffoldNewFileContent(
                projectRoot = projectRoot,
                target = target,
                templateKind = templateKind,
            )
            if (!targetParent.exists() && !targetParent.mkdirs()) return "Não foi possível criar as pastas intermédias."
            if (!target.createNewFile()) return "Não foi possível criar o arquivo."
            if (starterContent.isNotEmpty()) {
                try {
                    target.writeText(starterContent)
                } catch (e: Exception) {
                    if (!target.delete() && target.exists()) {
                        throw IOException("Falha ao remover o ficheiro incompleto após erro de escrita.", e)
                    }
                    throw e
                }
            }
            expandCreatedPath(parent, targetParent)
            refreshTree()
            openFile(target)
            null
        } catch (e: Exception) {
            e.message ?: "Falha ao criar o arquivo."
        }
    }

    fun createFolder(parent: File, name: String): String? {
        val target = nestedEntryTarget(parent, name)
            ?: return "Caminho inválido. Use nomes válidos e / para separar subpastas."
        if (target.exists()) return "Já existe um item com esse nome."
        return try {
            if (!target.mkdirs()) return "Não foi possível criar a pasta."
            expandCreatedPath(parent, target)
            refreshTree()
            null
        } catch (e: IOException) {
            e.message ?: "Falha ao criar a pasta."
        }
    }

    private fun remap(path: String, from: String, to: String): String =
        if (path == from || path.startsWith(from + File.separator)) to + path.removePrefix(from) else path

    /**
     * Atualiza caminhos declarados no amatch.build.yaml depois de renomear/mover
     * um módulo ou uma dependência local. Os caminhos do manifesto são relativos
     * à raiz e usam sempre '/' independentemente da plataforma.
     */
    private fun remapBuildWorkspacePaths(from: File, to: File): String? {
        val root = _state.value.project?.canonicalFile ?: return null
        val oldRelative = runCatching { root.toPath().relativize(from.canonicalFile.toPath()).toString() }
            .getOrElse { return "Não foi possível calcular o caminho antigo." }
            .replace(File.separatorChar, '/')
        val newRelative = runCatching { root.toPath().relativize(to.canonicalFile.toPath()).toString() }
            .getOrElse { return "Não foi possível calcular o novo caminho." }
            .replace(File.separatorChar, '/')
        if (oldRelative.isBlank() || oldRelative == "." || newRelative.isBlank() || newRelative == ".") {
            return "A raiz do workspace não pode ser renomeada ou movida."
        }
        val manifest = BuildWorkspaceLoader.fileFor(root)
        if (!manifest.isFile) return null
        return runCatching {
            val workspace = BuildWorkspaceLoader.loadFromFile(manifest)
            fun remapRelative(value: String): String =
                if (value == oldRelative || value.startsWith("$oldRelative/")) {
                    newRelative + value.removePrefix(oldRelative)
                } else value
            val updated = workspace.copy(
                modules = workspace.modules.map { module ->
                    module.copy(
                        path = remapRelative(module.path),
                        dependencies = module.dependencies.map { dependency ->
                            if (dependency.kind == BuildDependencyKind.FILE) {
                                dependency.copy(notation = remapRelative(dependency.notation))
                            } else dependency
                        },
                    )
                },
            )
            BuildWorkspaceEditor.save(root, updated)
        }.fold({ null }, { error ->
            error.message ?: "Não foi possível atualizar os caminhos do workspace."
        })
    }

    /** Impede apagar módulos ou ficheiros ainda referenciados pelo manifesto QBuild. */
    private fun isReferencedByBuildWorkspace(file: File): Boolean {
        val root = _state.value.project?.canonicalFile ?: return false
        val target = runCatching { root.toPath().relativize(file.canonicalFile.toPath()).toString() }
            .getOrNull()?.replace(File.separatorChar, '/') ?: return false
        if (target.isBlank() || target == ".") return false
        val manifest = BuildWorkspaceLoader.fileFor(root)
        if (!manifest.isFile) return false
        return runCatching {
            val workspace = BuildWorkspaceLoader.loadFromFile(manifest)
            val referenced = workspace.modules.flatMap { module ->
                listOf(module.path) + module.dependencies
                    .filter { it.kind == BuildDependencyKind.FILE }
                    .map { it.notation }
            }
            referenced.any { path ->
                path == target || path.startsWith("$target/")
            }
        }.getOrDefault(false)
    }

    fun rename(file: File, newName: String): String? {
        val clean = newName.trim()
        if (!NativeWorkspaceFiles.isValidEntryName(clean)) return "Nome inválido."
        val target = File(file.parentFile, clean)
        if (target.exists()) return "Já existe um item com esse nome."
        syncActive()
        saveAll()
        if (!file.renameTo(target)) return "Não foi possível renomear."
        val manifestError = remapBuildWorkspacePaths(file, target)
        if (manifestError != null) {
            target.renameTo(file)
            return "Renomeação cancelada: $manifestError"
        }
        val from = file.absolutePath
        val to = target.absolutePath
        val s = _state.value
        val activePathBefore = activePath()
        val tabs = s.tabs.map { File(remap(it.absolutePath, from, to)) }
        val moved = buffers.entries.associate { remap(it.key, from, to) to it.value }
        buffers.clear()
        buffers.putAll(moved)
        val expanded = s.expanded.map { remap(it, from, to) }.toSet()
        _state.update { it.copy(tabs = tabs, expanded = expanded, dirty = emptySet()) }
        _state.value.project?.let { saveTreeExpansion(it, _state.value.treeMode, expanded) }
        refreshTree()
        if (activePathBefore != null && s.activeIndex in tabs.indices) select(tabs, s.activeIndex)
        return null
    }

    /**
     * Move an entry to an existing project-relative directory. The canonical-path checks prevent
     * escaping the workspace and prevent moving a directory into itself.
     */
    fun moveEntry(source: File, destinationRelativePath: String): String? {
        val root = _state.value.project?.canonicalFile ?: return "Nenhum projeto está aberto."
        val sourceRelative = runCatching {
            root.toPath().relativize(source.absoluteFile.toPath()).toString().replace(File.separatorChar, '/')
        }.getOrNull() ?: return "Origem inválida."
        val sourceAllowed = runCatching { NativeCore.isSafeWorkspacePath(root, sourceRelative) }.getOrDefault(false)
        if (!sourceAllowed) return "O núcleo C++ rejeitou a origem: caminho fora do projeto ou link simbólico."
        val destinationAllowed = runCatching {
            NativeCore.isSafeWorkspacePath(root, destinationRelativePath)
        }.getOrDefault(false)
        if (!destinationAllowed) return "O núcleo C++ rejeitou a pasta de destino."
        val from = runCatching { source.canonicalFile }.getOrNull() ?: return "Origem inválida."
        if (source.absolutePath != from.absolutePath) return "Operações em links simbólicos não são suportadas."
        val destination = resolveWorkspaceDirectory(root, destinationRelativePath)
            ?: return "A pasta de destino não existe ou está fora do projeto."
        if (from == root || !from.toPath().startsWith(root.toPath())) return "Não é permitido mover a raiz do projeto."
        if (from.isDirectory && destination.toPath().startsWith(from.toPath())) {
            return "Não podes mover uma pasta para dentro dela própria."
        }
        val target = File(destination, from.name)
        if (target.exists()) return "Já existe um item com o nome '${from.name}' no destino."
        syncActive()
        saveAll()
        if (!from.renameTo(target)) return "Não foi possível mover o item para o destino."
        val manifestError = remapBuildWorkspacePaths(from, target)
        if (manifestError != null) {
            target.renameTo(from)
            return "Movimentação cancelada: $manifestError"
        }
        remapWorkspaceReferences(from, target)
        refreshTree()
        return null
    }

    /** Copy a file or directory recursively, without following links outside the project. */
    fun copyEntry(source: File, destinationRelativePath: String): String? {
        val root = _state.value.project?.canonicalFile ?: return "Nenhum projeto está aberto."
        val sourceRelative = runCatching {
            root.toPath().relativize(source.absoluteFile.toPath()).toString().replace(File.separatorChar, '/')
        }.getOrNull() ?: return "Origem inválida."
        val sourceAllowed = runCatching { NativeCore.isSafeWorkspacePath(root, sourceRelative) }.getOrDefault(false)
        if (!sourceAllowed) return "O núcleo C++ rejeitou a origem: caminho fora do projeto ou link simbólico."
        val destinationAllowed = runCatching {
            NativeCore.isSafeWorkspacePath(root, destinationRelativePath)
        }.getOrDefault(false)
        if (!destinationAllowed) return "O núcleo C++ rejeitou a pasta de destino."
        val from = runCatching { source.canonicalFile }.getOrNull() ?: return "Origem inválida."
        val destination = resolveWorkspaceDirectory(root, destinationRelativePath)
            ?: return "A pasta de destino não existe ou está fora do projeto."
        if (from == root || !from.toPath().startsWith(root.toPath())) return "Origem fora do projeto."
        if (from.isDirectory && destination.toPath().startsWith(from.toPath())) {
            return "Não podes copiar uma pasta para dentro dela própria."
        }
        val target = File(destination, from.name)
        if (target.exists()) return "Já existe um item chamado '${target.name}' no destino."
        return try {
            copyWorkspaceEntry(from, target, root, HashSet())
            refreshTree()
            null
        } catch (error: Exception) {
            target.deleteRecursively()
            error.message ?: "Não foi possível copiar o item."
        }
    }

    private fun resolveWorkspaceDirectory(root: File, relativePath: String): File? {
        val clean = relativePath.trim().replace('\\', '/').trim('/')
        val candidate = if (clean.isEmpty() || clean == ".") root else File(root, clean)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.isDirectory && it.toPath().startsWith(root.toPath()) }
    }

    private fun copyWorkspaceEntry(source: File, target: File, root: File, visitedDirectories: MutableSet<String>) {
        val canonical = source.canonicalFile
        check(canonical.toPath().startsWith(root.toPath())) { "A cópia encontrou um caminho fora do projeto." }
        if (canonical.isDirectory) {
            check(visitedDirectories.add(canonical.path)) { "A cópia encontrou um ciclo de diretórios." }
            check(target.mkdirs() || target.isDirectory) { "Não foi possível criar a pasta '${target.name}'." }
            canonical.listFiles()?.forEach { child ->
                copyWorkspaceEntry(child, File(target, child.name), root, visitedDirectories)
            }
        } else {
            canonical.copyTo(target, overwrite = false)
        }
    }

    private fun remapWorkspaceReferences(from: File, to: File) {
        val oldPath = from.absolutePath
        val newPath = to.absolutePath
        val current = _state.value
        val activeBefore = activePath()
        val tabs = current.tabs.map { File(remap(it.absolutePath, oldPath, newPath)) }
        val remappedBuffers = buffers.entries.associate { remap(it.key, oldPath, newPath) to it.value }
        buffers.clear()
        buffers.putAll(remappedBuffers)
        val expanded = current.expanded.map { remap(it, oldPath, newPath) }.toSet()
        _state.update { it.copy(tabs = tabs, expanded = expanded, dirty = emptySet()) }
        _state.value.project?.let { saveTreeExpansion(it, _state.value.treeMode, expanded) }
        if (activeBefore != null && current.activeIndex in tabs.indices) select(tabs, current.activeIndex)
    }

    fun delete(file: File) {
        if (isReferencedByBuildWorkspace(file)) {
            notify("Este item é usado por um módulo ou dependência QBuild. Remove primeiro a referência em Módulos e dependências.")
            return
        }
        syncActive()
        val path = file.absolutePath
        val s = _state.value
        val doomed = s.tabs.filter { it.absolutePath == path || it.absolutePath.startsWith(path + File.separator) }
        doomed.forEach { buffers.remove(it.absolutePath) }
        val tabs = s.tabs - doomed.toSet()
        val activeFile = s.activeFile
        val keepActive = activeFile != null && activeFile !in doomed
        val expanded = s.expanded.filterNot { expandedPath ->
            expandedPath == path || expandedPath.startsWith(path + File.separator)
        }.toSet()
        _state.update { st ->
            st.copy(
                tabs = tabs,
                expanded = expanded,
                dirty = st.dirty.filterNot { d -> doomed.any { it.absolutePath == d } }.toSet(),
                activeIndex = if (keepActive) tabs.indexOf(activeFile) else if (tabs.isEmpty()) -1 else 0,
                editorRevision = st.editorRevision + 1,
            )
        }
        _state.value.project?.let { saveTreeExpansion(it, _state.value.treeMode, expanded) }
        if (tabs.isNotEmpty() && !keepActive) select(tabs, 0) else if (tabs.isEmpty()) _state.update { it.copy(activeText = "") }
        viewModelScope.launch(Dispatchers.IO) {
            file.deleteRecursively()
            refreshTree()
        }
    }

    // ---------- busca ----------

    fun loadFileIndex() {
        val root = _state.value.project ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val files = NativeWorkspaceFiles.allTextFiles(root).sortedBy { it.path.lowercase() }
            _state.update { it.copy(fileIndex = files) }
        }
    }

    fun findInFiles(query: String) {
        searchJob?.cancel()
        _state.update { it.copy(findQuery = query) }
        val root = _state.value.project ?: return
        if (query.length < 2) {
            _state.update { it.copy(findHits = emptyList()) }
            return
        }
        syncActive()
        saveAll()
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            val hits = NativeWorkspaceFiles.search(root, query)
            _state.update { if (it.findQuery == query) it.copy(findHits = hits) else it }
        }
    }

    // ---------- build ----------

    fun build(variant: BuildVariant, installAfter: Boolean, bundle: Boolean = false) {
        val project = startBuild(variant, bundle, "") ?: return
        viewModelScope.launch(Dispatchers.IO) { runBuild(project, variant, bundle, installAfter) }
    }

    /** Fecha a porta a uma segunda compilação antes de a primeira começar. */
    private fun startBuild(variant: BuildVariant, bundle: Boolean, origin: String, target: File? = null): File? {
        val project = target ?: _state.value.project ?: return null
        if (_state.value.build is BuildPanelState.Running) return null
        saveAll()
        // Erros de uma compilação antiga, ou de outro projeto, não se misturam com os desta.
        clearBuildLogs()
        _state.update {
            it.copy(
                build = BuildPanelState.Running("Preparando", variant, bundle),
                buildSteps = emptyList(),
                buildLogPath = buildLogFile.absolutePath,
            )
        }
        appendBuildLog("INFO", "===== ${variant.title}${if (bundle) " AAB" else ""} build$origin: ${ProjectTitle.of(project)} =====")
        return project
    }

    private suspend fun runBuild(project: File, variant: BuildVariant, bundle: Boolean, installAfter: Boolean): BuildOutcome = withContext(Dispatchers.IO) {
        val signing = runCatching { signingProvider?.invoke(project, variant) }
        val outcome = signing.exceptionOrNull()?.let { BuildOutcome(false, it.message ?: "Não foi possível ler a chave de assinatura.", emptyList(), null, 0) } ?: builder.build(
            projectDir = project,
            variant = variant,
            signing = signing.getOrNull(),
            onOutput = ::onBuildOutput,
            onStage = { stage ->
                appendBuildLog("STAGE", stage)
                _state.update { current ->
                    val build = current.build
                    if (build is BuildPanelState.Running) current.copy(build = build.copy(stage = stage)) else current
                }
            },
            bundle = bundle,
        )
        if (outcome.succeeded && variant == BuildVariant.RELEASE) runCatching {
            com.amatchstudio.code.projectmodel.ProjectModelLoader.run { loadFromFile(fileFor(project)) }
                .let { KeystoreStore(getApplication()).released(it.packageName, it.versionCode.toLong()) }
        }
        appendBuildLog(
            if (outcome.succeeded) "SUCCESS" else "ERROR",
            outcome.summary + " (${outcome.durationMs} ms)",
        )
        _state.update {
            it.copy(
                build = BuildPanelState.Done(outcome, variant, installAfter && outcome.succeeded, bundle),
                lastApk = outcome.apk?.takeIf { _ -> it.project == null || it.project == project } ?: it.lastApk,
            )
        }
        outcome
    }

    /**
     * Build chamado pelo agente sem instalação automática. Devolve o resultado real e o log
     * limitado para que o modelo possa diagnosticar falhas e continuar a tarefa.
     */
    suspend fun buildForAgent(variantName: String, target: File? = null): String {
        val name = variantName.trim().lowercase()
        val variant = when (name) {
            "release", "bundle" -> BuildVariant.RELEASE
            "debug", "" -> BuildVariant.DEBUG
            else -> return "Erro: variante inválida. Usa debug, release ou bundle."
        }
        if (target == null && _state.value.project == null) return "Erro: nenhum projeto está aberto."
        val project = startBuild(variant, name == "bundle", " iniciado pelo agente", target) ?: return "Erro: já existe uma compilação em execução."
        val outcome = runBuild(project, variant, name == "bundle", installAfter = false)
        return buildString {
            append(if (outcome.succeeded) "BUILD CONCLUÍDO: " else "BUILD FALHOU: ")
            append(outcome.summary)
            outcome.output?.let { append("\nFicheiro gerado: ").append(it.absolutePath) }
            if (outcome.fullLog.isNotBlank()) {
                append("\n\nLOG DO BUILD:\n")
                append(outcome.fullLog.takeLast(12_000))
            }
        }
    }

    /** A versão está no ficheiro do projeto, que pode estar aberto no editor. */
    fun setVersion(code: Int, name: String): String? {
        val project = _state.value.project ?: return "Nenhum projeto está aberto."
        saveAll()
        return try {
            com.amatchstudio.code.projectmodel.ProjectModelLoader.run { writeVersion(fileFor(project), code, name.trim()) }
            reloadAllFromDisk()
            null
        } catch (failure: Exception) {
            failure.message ?: "Não foi possível guardar a versão."
        }
    }

    /** Abre a app dentro da IDE. Só compila se algo mudou desde a última vez. */
    fun preview() {
        val open = _state.value.project ?: return
        if (_state.value.build is BuildPanelState.Running) return
        saveAll()
        viewModelScope.launch(Dispatchers.IO) {
            val ready = open.resolve("build").listFiles { file -> file.name.endsWith("-debug.apk") }?.maxByOrNull { it.lastModified() }
            if (ready != null && com.amatchstudio.code.preview.previewIsFresh(open, ready)) {
                _state.update { it.copy(previewApk = ready) }
                return@launch
            }
            val project = startBuild(BuildVariant.DEBUG, false, "") ?: return@launch
            val outcome = runBuild(project, BuildVariant.DEBUG, bundle = false, installAfter = false)
            if (outcome.succeeded && outcome.apk != null) _state.update { it.copy(previewApk = outcome.apk) }
        }
    }

    fun consumeInstallRequest() = _state.update { it.copy(installRequest = null) }

    fun consumeLaunchRequest() = _state.update { it.copy(launchRequest = null) }

    init {
        AgentBridge(File(application.filesDir, "agents/bridge"), projectsRoot).start(viewModelScope, ::answerTerminal)
    }

    /** O que o comando `amatch` do terminal faz. Vale para qualquer agente, porque todos sabem correr comandos. */
    private suspend fun answerTerminal(call: BridgeCall): BridgeReply {
        val context = getApplication<Application>()
        val command = call.arguments.firstOrNull().orEmpty()
        val rest = call.arguments.drop(1)
        val project = AgentBridge.projectOf(call.directory, projectsRoot) ?: _state.value.project
        val missing = BridgeReply("Erro: não estás na pasta de um projeto. Entra numa: cd /projects/<Nome>. Vê a lista com `amatch projects`.", 2)
        fun model(root: File) = runCatching { ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(root)) }.getOrNull()
        fun newestApk(root: File) = root.resolve("build").listFiles { file -> file.extension == "apk" }?.maxByOrNull { it.lastModified() }
        return when (command) {
            "help", "-h", "--help" -> BridgeReply("Uso (fala com a app AMATCH Studio Code):\n" + AgentBriefing.COMMANDS)
            "info" -> BridgeReply(buildString {
                appendLine("AMATCH Studio Code ${ApkInstaller.installed(context, context.packageName)?.versionName}")
                appendLine("Aparelho: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.SUPPORTED_ABIS.first()}")
                appendLine("Espaço livre: ${context.filesDir.usableSpace / 1_048_576} MB")
                val tools = com.amatchstudio.code.buildengine.ToolchainPaths(File(context.filesDir, "toolchain"))
                appendLine("Compiladores da app: " + listOf("C/C++" to tools.clang, "Java" to tools.javac, "Kotlin" to tools.kotlinCompilerJar, "APK" to tools.aapt2).joinToString { (name, file) -> name + if (file.isFile) " pronto" else " por instalar" })
                val open = _state.value.project
                appendLine("Aberto no editor: " + (open?.name ?: "nenhum projeto") + (_state.value.activeFile?.let { file -> ", " + (open?.let { file.relativeToOrNull(it)?.path } ?: file.name) } ?: ""))
                if (project == null) appendLine("Pasta atual: fora de um projeto") else {
                    appendLine("Projeto da pasta atual: ${project.name}")
                    val loaded = model(project)
                    if (loaded == null) appendLine("  Sem amatch.project.yaml: `amatch build` não o compila.") else {
                        appendLine("  Pacote ${loaded.packageName}, versão ${loaded.version}, linguagens ${loaded.languages.joinToString { languageLabel(it) }}")
                        appendLine("  APK: " + (newestApk(project)?.let { "build/${it.name} (${it.length() / 1024} KB, ${java.text.DateFormat.getDateTimeInstance().format(it.lastModified())})" } ?: "ainda não compilado"))
                        appendLine("  Instalado neste aparelho: " + (ApkInstaller.installed(context, loaded.packageName)?.versionName ?: "não"))
                    }
                }
                append("Compilação: " + when (val build = _state.value.build) {
                    is BuildPanelState.Running -> "a decorrer (${build.stage})"
                    is BuildPanelState.Done -> (if (build.outcome.succeeded) "a última acabou bem: " else "a última falhou: ") + build.outcome.summary
                    else -> "nenhuma desde que a app abriu"
                })
            })
            "projects" -> BridgeReply(scanProjects().joinToString("\n") { "/projects/${it.dir.name}  ${it.name}  ${it.languages}" }.ifBlank { "Ainda não há projetos. Cria um com `amatch new`." })
            "new" -> {
                val name = rest.getOrNull(1) ?: return BridgeReply("Uso: amatch new <modelo> <Nome> [pacote]\nModelos:\n" + ProjectTemplates.all.joinToString("\n") { "  ${it.id}  ${it.title}" }, 2)
                val created = ProjectTemplates.create(rest[0], name, rest.getOrNull(2) ?: ProjectNames.suggestPackage(name), projectsRoot)
                refreshProjects()
                BridgeReply("Projeto criado em /projects/${created.name}")
            }
            "build" -> {
                if (project == null) return missing
                if (!ProjectModelLoader.fileFor(project).isFile) return BridgeReply("Erro: ${project.name} não tem amatch.project.yaml, por isso a app não o sabe compilar.", 1)
                val result = buildForAgent(rest.firstOrNull() ?: "debug", project).replace(projectsRoot.canonicalPath, "/projects").replace(projectsRoot.absolutePath, "/projects")
                BridgeReply(result, if (result.startsWith("BUILD CONCLUÍDO")) 0 else 1)
            }
            "log" -> BridgeReply(fullBuildLog().ifBlank { "Ainda não houve nenhuma compilação." }.takeLast(60_000))
            "install" -> {
                val apk = rest.firstOrNull()?.let { File(it).takeIf { file -> file.isAbsolute }?.let { file -> AgentBridge(projectsRoot, projectsRoot).hostPath(file.path, "") } ?: File(call.directory, it) } ?: project?.let(::newestApk)
                if (apk == null || !apk.isFile) return BridgeReply("Erro: não há APK. Corre `amatch build` primeiro.", 1)
                // O instalador do Android só consegue ler o que está na pasta dos projetos.
                val root = projectsRoot.canonicalFile
                if (!apk.canonicalFile.startsWith(root)) return BridgeReply("Erro: o APK tem de estar dentro de /projects.", 1)
                ApkInstaller.problem(context, apk)?.let { return BridgeReply("Erro: ${it.message}", 1) }
                _state.update { it.copy(installRequest = apk) }
                BridgeReply("O ecrã de instalação do Android vai abrir com ${apk.name}. Ainda NÃO está instalada: o utilizador tem de confirmar. Se a app AMATCH não estiver à frente, o ecrã abre quando ele voltar a ela. Confirma depois com `amatch installed`.")
            }
            "installed", "run" -> {
                val name = rest.firstOrNull() ?: project?.let(::model)?.packageName ?: return missing
                val found = ApkInstaller.installed(context, name) ?: return BridgeReply("$name não está instalada.", 1)
                val about = "$name está instalada: versão ${found.versionName} (${ApkInstaller.code(found)}), de ${java.text.DateFormat.getDateTimeInstance().format(found.lastUpdateTime)}."
                if (command == "installed") return BridgeReply(about)
                if (context.packageManager.getLaunchIntentForPackage(name) == null) return BridgeReply("$name não tem um ecrã que se possa abrir.", 1)
                _state.update { it.copy(launchRequest = name) }
                BridgeReply("$about\nA abrir a app.")
            }
            "preview" -> {
                if (project == null) return missing
                if (_state.value.project?.canonicalFile != project.canonicalFile) return BridgeReply("Erro: a prévia corre o projeto aberto no editor. Abre este com `amatch open`.", 1)
                preview()
                BridgeReply("A compilar, se for preciso, e a abrir a prévia no ecrã do utilizador. Um erro da app aparece em `amatch logcat`.")
            }
            "logcat" -> {
                val lines = rest.firstOrNull()?.toIntOrNull()?.coerceIn(1, 5_000) ?: 300
                val process = ProcessBuilder("/system/bin/logcat", "-d", "-v", "time", "-t", "$lines").redirectErrorStream(true).start()
                val text = process.inputStream.bufferedReader().use { it.readText() }
                BridgeReply("O Android só deixa ver as mensagens do AMATCH e da prévia, não as de outras apps instaladas.\n" + text.takeLast(100_000))
            }
            "open" -> {
                if (project == null) return missing
                val target = rest.firstOrNull()
                if (_state.value.project?.canonicalFile != project.canonicalFile) withContext(Dispatchers.Main) { saveAll(); openProject(project) }
                if (target == null) return BridgeReply("${project.name} está aberto no editor.")
                val path = target.substringBefore(':')
                val file = File(call.directory, path).takeIf { it.isFile } ?: File(project, path).takeIf { it.isFile } ?: return BridgeReply("Erro: $path não existe.", 1)
                if (!file.canonicalFile.startsWith(project.canonicalFile)) return BridgeReply("Erro: $path está fora do projeto.", 1)
                withContext(Dispatchers.Main) { openFile(file, com.amatchstudio.code.ai.AgentTools.lineIn(target)) }
                BridgeReply("$target está aberto no editor.")
            }
            "browser" -> {
                val action = rest.firstOrNull() ?: return BridgeReply("Uso: amatch browser " + com.amatchstudio.code.ai.AgentBrowser.USAGE, 2)
                if (action == "screenshot") {
                    val file = File(call.directory, rest.getOrNull(1) ?: "navegador.png")
                    if (!file.canonicalFile.startsWith(call.directory.canonicalFile)) return BridgeReply("Erro: guarda a imagem na pasta atual.", 1)
                    return com.amatchstudio.code.ai.AgentBrowser.screenshot(context, file).let { BridgeReply(it.text, if (it.failed) 1 else 0) }
                }
                val enter = "--enter" in rest
                val words = rest.drop(1).filter { it != "--enter" }
                val reply = com.amatchstudio.code.ai.AgentBrowser.run(context, action, words.firstOrNull().orEmpty(), words.drop(1).joinToString(" "), enter, approved = action == "download", folder = File(call.directory, "downloads"))
                if (reply.approval != null) {
                    // No terminal não há como perguntar: a pessoa carrega ela própria, com a página à frente.
                    withContext(Dispatchers.Main) { com.amatchstudio.code.ai.AgentBrowser.show(true) }
                    BridgeReply("Este botão envia dados: só o utilizador o pode carregar. A página foi-lhe mostrada; pede-lhe que o faça e usa `amatch browser read` a seguir.", 1)
                } else BridgeReply(reply.text, if (reply.failed) 1 else 0)
            }
            "notify" -> if (rest.isEmpty()) BridgeReply("Uso: amatch notify <texto>", 2) else {
                notify(rest.joinToString(" ").take(300)); BridgeReply("Aviso mostrado.")
            }
            else -> BridgeReply("Comando desconhecido: $command\n" + AgentBriefing.COMMANDS, 2)
        }
    }

    fun consumePreview() = _state.update { it.copy(previewApk = null) }

    fun closeImage() = _state.update { it.copy(imagePreview = null) }

    fun consumeInstall() {
        _state.update {
            val current = it.build
            if (current is BuildPanelState.Done && current.autoInstall) it.copy(build = current.copy(autoInstall = false)) else it
        }
    }

    // ---------- avisos ----------

    fun notify(message: String) {
        _state.update { it.copy(notice = message) }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }
}
