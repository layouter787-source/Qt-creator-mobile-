package com.qtcreatormobile.app.ide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qtcreatormobile.app.ai.AiChatScreen
import com.qtcreatormobile.app.ai.AiViewModel
import com.qtcreatormobile.projectmodel.ProjectFiles
import com.qtcreatormobile.projectmodel.BuildWorkspaceLoader
import kotlinx.coroutines.delay
import java.io.File

private enum class Panel { NONE, FILES, SEARCH, BUILD }

private sealed interface TreeDialog {
    data class NewFile(val parent: File) : TreeDialog
    data class NewFolder(val parent: File) : TreeDialog
    data class NewTypedFile(val parent: File, val extension: String, val title: String) : TreeDialog
    data class Rename(val file: File) : TreeDialog
    data class Delete(val file: File) : TreeDialog
    data class Transfer(val file: File, val copy: Boolean) : TreeDialog
}

@Composable
fun IdeWorkspace(viewModel: IdeViewModel, state: IdeUiState, settings: EditorSettings, onSettings: () -> Unit) {
    val project = state.project ?: return
    val handle = remember { EditorHandle() }
    val fileTreeListState = rememberLazyListState()
    var panel by remember { mutableStateOf(Panel.NONE) }
    var menuOpen by remember { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<TreeDialog?>(null) }
    var aiOpen by remember { mutableStateOf(false) }
    val aiViewModel: AiViewModel = viewModel()
    var historyTick by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density
    // Compact push drawer: keep a 56 dp editor strip visible, like CodeAssist's phone layout.
    val drawerWidth = (configuration.screenWidthDp - 56f).coerceAtLeast(0f).coerceAtMost(320f).dp
    val drawerVisible = panel == Panel.FILES || panel == Panel.SEARCH
    val drawerOffset by animateDpAsState(if (drawerVisible) drawerWidth else 0.dp, label = "workspacePushDrawer")
    val maxBuildPanelHeight = (configuration.screenHeightDp * 0.82f).coerceAtLeast(180f)
    var buildPanelHeight by remember { mutableFloatStateOf((configuration.screenHeightDp * 0.48f).coerceIn(180f, maxBuildPanelHeight)) }

    DisposableEffect(handle) {
        viewModel.attachEditor { path -> handle.currentText(path) }
        onDispose { viewModel.attachEditor(null) }
    }

    // Salvamento automatico ~1,5 s depois da primeira edicao.
    LaunchedEffect(state.dirty, settings.autoSave) {
        if (settings.autoSave && state.dirty.isNotEmpty()) {
            delay(1500)
            viewModel.saveAll()
        }
    }

    // Ao iniciar um build, abre o console inferior. A tecla Voltar fecha o painel ativo.
    LaunchedEffect(state.build is BuildPanelState.Running) {
        if (state.build is BuildPanelState.Running) {
            aiOpen = false
            panel = Panel.BUILD
        }
    }
    BackHandler(enabled = panel != Panel.NONE) { panel = Panel.NONE }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().offset(x = drawerOffset).statusBarsPadding().navigationBarsPadding()) {
                // ----- barra superior -----
                Row(modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.closeProject() }, modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.arrowBack, contentDescription = "Fechar projeto", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }
                    IconButton(onClick = { panel = if (drawerVisible) Panel.NONE else Panel.FILES }, modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.panelLeft, contentDescription = "Mostrar ou ocultar painel lateral", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar), tint = if (drawerVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(project.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (state.activeFile != null) {
                        IconButton(onClick = { viewModel.activeFileUndo(handle); historyTick++ }, enabled = handle.canUndo(), modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.undo, contentDescription = "Desfazer", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }
                        IconButton(onClick = { handle.redo(); historyTick++ }, enabled = handle.canRedo(), modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.redo, contentDescription = "Refazer", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }
                    }
                    IconButton(onClick = { viewModel.save() }, enabled = state.dirty.isNotEmpty(), modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.save, contentDescription = "Guardar", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }
                    IconButton(onClick = { viewModel.build(BuildVariant.DEBUG, installAfter = true) }, enabled = state.build !is BuildPanelState.Running, modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) {
                        Icon(IdeIcons.play, contentDescription = "Executar", modifier = Modifier.size(IdeUiMetrics.Icon.standard), tint = IdeColors.Accent)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.more, contentDescription = "Mais", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Compilar APK Debug") }, onClick = { menuOpen = false; viewModel.build(BuildVariant.DEBUG, false) })
                            DropdownMenuItem(text = { Text("Compilar APK Release") }, onClick = { menuOpen = false; viewModel.build(BuildVariant.RELEASE, false) })
                            DropdownMenuItem(text = { Text("Salvar tudo") }, onClick = { menuOpen = false; viewModel.saveAll() })
                            DropdownMenuItem(text = { Text("Buscar no arquivo") }, onClick = { menuOpen = false; findOpen = true })
                            DropdownMenuItem(text = { Text("Painel de Build") }, onClick = { menuOpen = false; aiOpen = false; panel = Panel.BUILD })
                            DropdownMenuItem(text = { Text("Configurações") }, onClick = { menuOpen = false; onSettings() })
                        }
                    }
                }

                // ----- abas -----
                if (state.tabs.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        state.tabs.forEachIndexed { index, file ->
                            val active = index == state.activeIndex
                            val dirty = file.absolutePath in state.dirty
                            Row(
                                modifier = Modifier
                                    .clickable { viewModel.selectTab(index) }
                                    .background(if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ProjectTreeIcon(file = file, isDirectory = false, expanded = false)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    (if (dirty) "● " else "") + file.name,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                IconButton(onClick = { viewModel.closeTab(index) }, modifier = Modifier.width(28.dp).height(28.dp)) {
                                    Icon(IdeIcons.close, contentDescription = "Fechar aba", modifier = Modifier.size(IdeUiMetrics.Icon.inline))
                                }
                            }
                        }
                    }
                    state.activeFile?.let { file ->
                        Text(
                            ProjectFiles.relativePath(project, file).replace("/", "  ›  "),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // ----- busca no arquivo -----
                if (findOpen && state.activeFile != null) {
                    FindBar(handle = handle, onClose = { findOpen = false; handle.stopFind() })
                }

                // ----- editor -----
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val active = state.activeFile
                    if (active == null) {
                        EmptyEditor(onOpenFiles = { panel = Panel.FILES }, onSearch = { viewModel.loadFileIndex(); panel = Panel.SEARCH })
                    } else {
                        CodeEditorView(
                            handle = handle,
                            file = active,
                            text = state.activeText,
                            revision = state.editorRevision,
                            jumpLine = state.jumpLine,
                            settings = settings,
                            onChanged = { viewModel.markDirty(); historyTick++ },
                            onJumped = viewModel::consumeJump,
                        )
                    }
                }

                // ----- barra de simbolos -----
                if (state.activeFile != null && panel != Panel.BUILD) SymbolBar(handle = handle, tabSize = settings.tabSize)

                // O dock inferior é compacto; Ficheiros abre-se pelo botão de sidebar no topo.
                if (panel != Panel.BUILD) {
                    WorkspaceBottomBar(
                        selected = panel,
                        aiOpen = aiOpen,
                        onSearch = { if (panel == Panel.SEARCH) panel = Panel.NONE else { viewModel.loadFileIndex(); panel = Panel.SEARCH } },
                        onAi = { aiOpen = !aiOpen },
                        onBuild = { panel = if (panel == Panel.BUILD) Panel.NONE else Panel.BUILD },
                        onSettings = onSettings,
                    )
                }
            }

            // Sidebar em push: a árvore/pesquisa fica atrás do editor, que se desloca para a direita.
            if (drawerVisible) {
                Surface(
                    modifier = Modifier.fillMaxHeight().width(drawerWidth).statusBarsPadding().navigationBarsPadding(),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 0.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        WorkspaceSidebarHeader(
                            selected = panel,
                            onSelect = { selected ->
                                if (selected == Panel.SEARCH) viewModel.loadFileIndex()
                                panel = selected
                            },
                            onClose = { panel = Panel.NONE },
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (panel == Panel.FILES) {
                                FileTreePanel(
                                    state = state,
                                    project = project,
                                    listState = fileTreeListState,
                                    onToggle = viewModel::toggleFolder,
                                    onOpen = { viewModel.openFile(it); panel = Panel.NONE },
                                    onDialog = { dialog = it },
                                    onRefresh = viewModel::refreshTree,
                                    onModeChange = viewModel::setTreeMode,
                                    onSortChange = viewModel::setTreeSort,
                                    onSetAllExpanded = viewModel::setAllFoldersExpanded,
                                )
                            } else {
                                SearchPanel(viewModel, state, onClose = { panel = Panel.NONE })
                            }
                        }
                    }
                }
            }
            // A faixa de 56 dp que continua visível é o alvo de toque para fechar a sidebar.
            if (drawerVisible) {
                Box(
                    Modifier.fillMaxHeight().width(56.dp).offset(x = drawerOffset).clickable { panel = Panel.NONE }
                )
            }

            // ----- assistente de IA (sobre o editor, que continua montado) -----
            if (aiOpen) {
                BackHandler { aiOpen = false }
                AiChatScreen(
                    viewModel = aiViewModel,
                    fileName = state.activeFile?.name,
                    fileText = { state.activeFile?.let { viewModel.currentText(it) } },
                    projectRoot = project,
                    onWorkspaceChanged = viewModel::refreshTree,
                    onInsert = { handle.insert(it) },
                    onReplaceFile = { code -> handle.editor?.setText(code) },
                    onClose = { aiOpen = false },
                )
            }

            // Build is a bottom sheet over the editor, not another row that squeezes the code viewport.
            if (panel == Panel.BUILD) {
                val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .height(buildPanelHeight.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), sheetShape),
                    shape = sheetShape,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier.fillMaxWidth()
                                .height(26.dp)
                                .clickable {
                                    val half = (maxBuildPanelHeight * 0.58f).coerceAtLeast(180f)
                                    buildPanelHeight = if (buildPanelHeight < half + 24f) maxBuildPanelHeight else half
                                }
                                .pointerInput(maxBuildPanelHeight) {
                                    detectVerticalDragGestures(
                                        onDragEnd = {
                                            val half = (maxBuildPanelHeight * 0.58f).coerceAtLeast(180f)
                                            buildPanelHeight = listOf(180f, half, maxBuildPanelHeight)
                                                .minBy { kotlin.math.abs(it - buildPanelHeight) }
                                        },
                                    ) { change, dragAmount ->
                                        change.consume()
                                        buildPanelHeight = (buildPanelHeight - dragAmount / density)
                                            .coerceIn(180f, maxBuildPanelHeight)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.width(38.dp).height(4.dp)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f), RoundedCornerShape(50)),
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            BuildPanel(viewModel, state, onClose = { panel = Panel.NONE })
                        }
                    }
                }
            }
        }
    }

    dialog?.let { current ->
        when (current) {
            is TreeDialog.NewFile -> NameDialog(
                title = "Novo arquivo",
                initial = "",
                confirmLabel = "Criar",
                location = "Local: ${ProjectFiles.relativePath(project, current.parent).ifBlank { "." }}",
                fieldLabel = "Nome ou caminho relativo",
                helper = "Também podes escrever subpastas, por exemplo: src/native/engine.cpp",
                onConfirm = { name -> viewModel.createFile(current.parent, name) },
                onDismiss = { dialog = null; panel = Panel.NONE },
            )
            is TreeDialog.NewFolder -> NameDialog(
                title = "Nova pasta",
                initial = "",
                confirmLabel = "Criar",
                location = "Local: ${ProjectFiles.relativePath(project, current.parent).ifBlank { "." }}",
                fieldLabel = "Nome ou caminho relativo",
                helper = "Também podes criar vários níveis, por exemplo: src/native/include",
                onConfirm = { name -> viewModel.createFolder(current.parent, name) },
                onDismiss = { dialog = null },
            )
            is TreeDialog.NewTypedFile -> NameDialog(
                title = current.title,
                initial = "",
                confirmLabel = "Criar",
                location = "Local: ${ProjectFiles.relativePath(project, current.parent)}",
                fieldLabel = "Nome",
                helper = "A extensão ${current.extension} será adicionada automaticamente.",
                onConfirm = { rawName ->
                    val clean = rawName.trim()
                    val fileName = if (clean.endsWith(current.extension, ignoreCase = true)) clean else clean + current.extension
                    viewModel.createFile(current.parent, fileName)
                },
                onDismiss = { dialog = null },
            )
            is TreeDialog.Rename -> NameDialog(
                title = "Renomear",
                initial = current.file.name,
                confirmLabel = "Renomear",
                onConfirm = { name -> viewModel.rename(current.file, name) },
                onDismiss = { dialog = null },
            )
            is TreeDialog.Transfer -> DirectoryPickerDialog(
                projectRoot = project,
                source = current.file,
                copy = current.copy,
                onConfirm = { destination ->
                    val relative = ProjectFiles.relativePath(project, destination).ifBlank { "." }
                    if (current.copy) viewModel.copyEntry(current.file, relative)
                    else viewModel.moveEntry(current.file, relative)
                },
                onDismiss = { dialog = null },
            )
            is TreeDialog.Delete -> AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Excluir ${current.file.name}?") },
                text = { Text(if (current.file.isDirectory) "A pasta e tudo dentro dela serão apagados." else "O arquivo será apagado.") },
                confirmButton = { TextButton(onClick = { viewModel.delete(current.file); dialog = null }) { Text("Excluir") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } },
            )
        }
    }
}

private fun IdeViewModel.activeFileUndo(handle: EditorHandle) = handle.undo()



@Composable
private fun EmptyEditor(onOpenFiles: () -> Unit, onSearch: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Nenhum arquivo aberto", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onOpenFiles) { Text("Abrir arquivos") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onSearch) { Text("Ir para arquivo") }
    }
}

@Composable
private fun SymbolBar(handle: EditorHandle, tabSize: Int) {
    val symbols = listOf("(", ")", "{", "}", "[", "]", ";", "\"", "'", "<", ">", "/", "=", "+", "-", "*", "&", "|", "!", ".", ",", ":", "_", "#")
    Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).horizontalScroll(rememberScrollState())) {
        TextButton(onClick = { handle.insert(" ".repeat(tabSize)) }) { Text("⇥", fontSize = 18.sp) }
        symbols.forEach { s ->
            TextButton(onClick = { handle.insert(s) }) { Text(s, fontFamily = FontFamily.Monospace, fontSize = 18.sp) }
        }
    }
}

@Composable
private fun FindBar(handle: EditorHandle, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; handle.find(it) },
                label = { Text("Buscar") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { handle.findPrevious() }) { Text("▲") }
            TextButton(onClick = { handle.findNext() }) { Text("▼") }
            IconButton(onClick = onClose) { Icon(IdeIcons.close, contentDescription = "Fechar busca", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = replacement,
                onValueChange = { replacement = it },
                label = { Text("Substituir por") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { handle.replaceCurrent(replacement) }) { Text("Uma") }
            TextButton(onClick = { handle.replaceAll(replacement) }) { Text("Todas") }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> String?,
    onDismiss: () -> Unit,
    location: String? = null,
    fieldLabel: String = "Nome",
    helper: String? = null,
) {
    var value by remember(title, initial) { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                location?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(value = value, onValueChange = { value = it; error = null }, singleLine = true, label = { Text(fieldLabel) })
                helper?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val result = onConfirm(value)
                if (result == null) onDismiss() else error = result
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}


@Composable
private fun DirectoryPickerDialog(
    projectRoot: File,
    source: File,
    copy: Boolean,
    onConfirm: (File) -> String?,
    onDismiss: () -> Unit,
) {
    val root = remember(projectRoot) { projectRoot.canonicalFile }
    var current by remember(source) {
        mutableStateOf((source.parentFile ?: root).canonicalFile)
    }
    var error by remember { mutableStateOf<String?>(null) }
    val safeCurrent = remember(current, root) {
        runCatching { current.canonicalFile }.getOrNull()
            ?.takeIf { it.toPath().startsWith(root.toPath()) && it.isDirectory } ?: root
    }
    val folders = remember(safeCurrent) {
        safeCurrent.listFiles().orEmpty()
            .filter { it.isDirectory && runCatching { it.canonicalFile.toPath().startsWith(root.toPath()) }.getOrDefault(false) }
            .sortedBy { it.name.lowercase() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (copy) "Copiar para…" else "Mover para…") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ProjectFiles.relativePath(root, safeCurrent).ifBlank { projectRoot.name },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(
                        enabled = safeCurrent != root,
                        onClick = { safeCurrent.parentFile?.let { current = it } },
                    ) { Text("Subir") }
                }
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                ) {
                    items(folders, key = { it.absolutePath }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { current = folder; error = null }
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProjectTreeIcon(file = folder, isDirectory = true, expanded = false)
                            Spacer(Modifier.width(9.dp))
                            Text(
                                folder.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (folders.isEmpty()) {
                    Text(
                        "Esta pasta não contém subpastas.",
                        modifier = Modifier.padding(vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val message = onConfirm(safeCurrent)
                if (message == null) onDismiss() else error = message
            }) { Text(if (copy) "Copiar aqui" else "Mover aqui") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun WorkspaceSidebarHeader(
    selected: Panel,
    onSelect: (Panel) -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WorkspaceSidebarTab(IdeIcons.folder, "Ficheiros", selected == Panel.FILES) { onSelect(Panel.FILES) }
        WorkspaceSidebarTab(IdeIcons.search, "Pesquisar", selected == Panel.SEARCH) { onSelect(Panel.SEARCH) }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
            Icon(IdeIcons.close, contentDescription = "Fechar sidebar", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WorkspaceSidebarTab(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(width = 42.dp, height = 32.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            modifier = Modifier.size(19.dp),
            tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WorkspaceBottomBar(
    selected: Panel,
    aiOpen: Boolean,
    onSearch: () -> Unit,
    onAi: () -> Unit,
    onBuild: () -> Unit,
    onSettings: () -> Unit,
) {
    var moreOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier.pointerInput(onBuild) {
            var dragDistance = 0f
            var triggered = false
            detectVerticalDragGestures(
                onDragStart = { dragDistance = 0f; triggered = false },
                onDragEnd = { dragDistance = 0f; triggered = false },
                onDragCancel = { dragDistance = 0f; triggered = false },
            ) { change, dragAmount ->
                dragDistance += dragAmount
                val threshold = with(density) { 42.dp.toPx() }
                if (!triggered && dragDistance < -threshold) {
                    triggered = true
                    onBuild()
                    change.consume()
                }
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.bottomDock)) {
            Box(Modifier.fillMaxWidth().height(8.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.width(28.dp).height(4.dp).background(
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.42f),
                        RoundedCornerShape(50),
                    ),
                )
            }
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkspaceBottomItem(IdeIcons.search, "Pesquisar", selected == Panel.SEARCH, onSearch, Modifier.weight(1f))
                WorkspaceBottomItem(IdeIcons.code, "IA", aiOpen, onAi, Modifier.weight(1f))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    WorkspaceBottomItem(IdeIcons.more, "Mais", moreOpen, { moreOpen = true }, Modifier.fillMaxWidth())
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        DropdownMenuItem(text = { Text("Painel de Build") }, onClick = {
                            moreOpen = false
                            onBuild()
                        })
                        DropdownMenuItem(text = { Text("Ajustes") }, onClick = {
                            moreOpen = false
                            onSettings()
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceBottomItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.fillMaxHeight().clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(width = 48.dp, height = 34.dp).background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                RoundedCornerShape(12.dp),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = description,
                modifier = Modifier.size(21.dp),
                tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTreePanel(
    state: IdeUiState,
    project: File,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onToggle: (File) -> Unit,
    onOpen: (File) -> Unit,
    onDialog: (TreeDialog) -> Unit,
    onRefresh: () -> Unit,
    onModeChange: (ProjectFiles.TreeMode) -> Unit,
    onSortChange: (ProjectFiles.TreeSort) -> Unit,
    onSetAllExpanded: (Boolean) -> Unit,
) {
    var headerMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }
    var selectedPath by remember(project) { mutableStateOf<String?>(null) }

    val declaredModules = remember(project, state.tree) {
        runCatching {
            BuildWorkspaceLoader.loadFromFile(File(project, BuildWorkspaceLoader.FILE_NAME)).modules
        }.getOrDefault(emptyList())
    }
    val sourceRoots = remember(project, declaredModules, state.tree) {
        val candidates = listOf(
            "src/java", "src/kotlin", "src/native", "src/cpp",
            "src/main/java", "src/main/kotlin", "src/main/cpp",
            "src/test/java", "src/test/kotlin",
            "app/src/main/java", "app/src/main/kotlin", "app/src/main/cpp",
            "app/src/test/java", "app/src/test/kotlin",
        )
        val moduleRoots = (listOf(project) + declaredModules.map { File(project, it.path) })
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        moduleRoots.flatMap { moduleRoot ->
            candidates.mapNotNull { relative ->
                File(moduleRoot, relative).takeIf { it.isDirectory }?.let { dir ->
                    val label = runCatching { dir.relativeTo(project).path.replace(File.separatorChar, '/') }
                        .getOrDefault(relative)
                    label to dir
                }
            }
        }.distinctBy { it.second.absolutePath }.sortedBy { it.first }
    }
    val moduleByCanonicalPath = remember(project, declaredModules) {
        declaredModules.mapNotNull { module ->
            val directory = File(project, module.path)
            runCatching { directory.canonicalPath }.getOrNull()?.let { it to module }
        }.toMap()
    }
    val visibleEntries = state.tree
    val displayEntries = remember(visibleEntries, sourceRoots) {
        compactSourcePackageEntries(visibleEntries, sourceRoots.map { it.second })
    }
    val javaSourceRootPaths = remember(sourceRoots) {
        sourceRoots.asSequence()
            .filter { (_, directory) -> directory.name.equals("java", ignoreCase = true) }
            .mapNotNull { (_, directory) -> runCatching { directory.canonicalFile.toPath() }.getOrNull() }
            .toList()
    }
    val kotlinSourceRootPaths = remember(sourceRoots) {
        sourceRoots.asSequence()
            .filter { (_, directory) -> directory.name.equals("kotlin", ignoreCase = true) }
            .mapNotNull { (_, directory) -> runCatching { directory.canonicalFile.toPath() }.getOrNull() }
            .toList()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Scope chooser and tree actions share one compact tool-window row.
        Row(
            modifier = Modifier.fillMaxWidth().height(38.dp).padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f), RoundedCornerShape(9.dp))
                        .clickable { viewMenu = true }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        if (state.treeMode == ProjectFiles.TreeMode.PROJECT) "Project" else "All files",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(
                        IdeIcons.caretRight,
                        contentDescription = "Alterar visualização",
                        modifier = Modifier.size(13.dp).rotate(90f),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = viewMenu, onDismissRequest = { viewMenu = false }) {
                    DropdownMenuItem(text = { Text("Project") }, onClick = {
                        viewMenu = false; onModeChange(ProjectFiles.TreeMode.PROJECT)
                    })
                    DropdownMenuItem(text = { Text("All files") }, onClick = {
                        viewMenu = false; onModeChange(ProjectFiles.TreeMode.ALL_FILES)
                    })
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                Icon(IdeIcons.refresh, contentDescription = "Atualizar árvore", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { headerMenu = true }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.more, contentDescription = "Mais ações", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                    DropdownMenuItem(text = { Text("Novo arquivo na raiz") }, onClick = {
                        headerMenu = false; onDialog(TreeDialog.NewFile(project))
                    })
                    DropdownMenuItem(text = { Text("Nova pasta na raiz") }, onClick = {
                        headerMenu = false; onDialog(TreeDialog.NewFolder(project))
                    })
                    DropdownMenuItem(text = { Text("Atualizar árvore") }, onClick = {
                        headerMenu = false; onRefresh()
                    })
                    DropdownMenuItem(text = { Text("Expandir todas") }, onClick = {
                        headerMenu = false; onSetAllExpanded(true)
                    })
                    DropdownMenuItem(text = { Text("Recolher todas") }, onClick = {
                        headerMenu = false; onSetAllExpanded(false)
                    })
                    DropdownMenuItem(text = { Text(if (state.treeSort == ProjectFiles.TreeSort.NAME) "✓ Ordenar por nome" else "Ordenar por nome") }, onClick = {
                        headerMenu = false; onSortChange(ProjectFiles.TreeSort.NAME)
                    })
                    DropdownMenuItem(text = { Text(if (state.treeSort == ProjectFiles.TreeSort.TYPE) "✓ Ordenar por tipo" else "Ordenar por tipo") }, onClick = {
                        headerMenu = false; onSortChange(ProjectFiles.TreeSort.TYPE)
                    })
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)))

        if (visibleEntries.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Este projeto ainda não tem ficheiros.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 10.dp),
            ) {
                items(displayEntries, key = { it.file.absolutePath }) { entry ->
                    var menu by remember(entry.file.absolutePath) { mutableStateOf(false) }
                    val expanded = entry.file.absolutePath in state.expanded
                    val active = state.activeFile?.absolutePath == entry.file.absolutePath
                    val focused = selectedPath == entry.file.absolutePath
                    val entryPath = remember(entry.file.absolutePath) {
                        runCatching { entry.file.canonicalFile.toPath() }.getOrNull()
                    }
                    val insideJavaSourceRoot = entryPath != null && javaSourceRootPaths.any { entryPath.startsWith(it) }
                    val insideKotlinSourceRoot = entryPath != null && kotlinSourceRootPaths.any { entryPath.startsWith(it) }
                    val module = entryPath?.toString()?.let(moduleByCanonicalPath::get)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .padding(horizontal = 5.dp, vertical = 0.5.dp)
                            .background(
                                when {
                                    active -> MaterialTheme.colorScheme.secondaryContainer
                                    focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else -> Color.Transparent
                                },
                                RoundedCornerShape(8.dp),
                            )
                            .combinedClickable(
                                onClick = {
                                    selectedPath = entry.file.absolutePath
                                    if (entry.isDirectory) onToggle(entry.file) else onOpen(entry.file)
                                },
                                onLongClick = {
                                    selectedPath = entry.file.absolutePath
                                    menu = true
                                },
                            )
                            .padding(start = (5 + entry.depth * 12).dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.isDirectory) {
                            Icon(
                                IdeIcons.caretRight,
                                contentDescription = if (expanded) "Recolher pasta" else "Expandir pasta",
                                modifier = Modifier.size(14.dp).then(if (expanded) Modifier.rotate(90f) else Modifier),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        } else {
                            Spacer(Modifier.width(14.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        when {
                            module != null -> Icon(
                                IdeIcons.app,
                                contentDescription = null,
                                modifier = Modifier.size(IdeUiMetrics.Icon.standard),
                                tint = if (module.type.isAndroid) IdeColors.Android else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            entry.isDirectory && entry.displayName != entry.file.name -> Icon(
                                IdeIcons.packageBox,
                                contentDescription = null,
                                modifier = Modifier.size(IdeUiMetrics.Icon.standard),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> ProjectTreeIcon(file = entry.file, isDirectory = entry.isDirectory, expanded = expanded)
                        }
                        Text(
                            entry.displayName,
                            modifier = Modifier.weight(1f).padding(start = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                        )
                        // The menu is opened by long-press, not a permanent three-dot button on every row.
                        Box(Modifier.size(1.dp)) {
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (entry.isDirectory) {
                                    DropdownMenuItem(text = { Text("Novo arquivo") }, onClick = {
                                        menu = false; onDialog(TreeDialog.NewFile(entry.file))
                                    })
                                    DropdownMenuItem(text = { Text("Nova pasta") }, onClick = {
                                        menu = false; onDialog(TreeDialog.NewFolder(entry.file))
                                    })
                                    if (insideJavaSourceRoot) {
                                        DropdownMenuItem(text = { Text("Nova classe Java") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".java", "Nova classe Java"))
                                        })
                                    }
                                    if (insideKotlinSourceRoot) {
                                        DropdownMenuItem(text = { Text("Novo ficheiro Kotlin") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".kt", "Novo ficheiro Kotlin"))
                                        })
                                    }
                                    if (entry.file.name.equals("res", ignoreCase = true)) {
                                        DropdownMenuItem(text = { Text("Novo recurso XML") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".xml", "Novo recurso XML"))
                                        })
                                    }
                                } else {
                                    DropdownMenuItem(text = { Text("Abrir") }, onClick = {
                                        menu = false; onOpen(entry.file)
                                    })
                                }
                                DropdownMenuItem(text = { Text("Renomear") }, onClick = {
                                    menu = false; onDialog(TreeDialog.Rename(entry.file))
                                })
                                DropdownMenuItem(text = { Text("Mover para…") }, onClick = {
                                    menu = false; onDialog(TreeDialog.Transfer(entry.file, copy = false))
                                })
                                DropdownMenuItem(text = { Text("Copiar para…") }, onClick = {
                                    menu = false; onDialog(TreeDialog.Transfer(entry.file, copy = true))
                                })
                                DropdownMenuItem(text = { Text("Excluir") }, onClick = {
                                    menu = false; onDialog(TreeDialog.Delete(entry.file))
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class CompactProjectTreeEntry(
    val file: File,
    val depth: Int,
    val isDirectory: Boolean,
    val displayName: String,
)

/**
 * Compacta cadeias de diretórios de package Java/Kotlin (com/exemplo/app) numa linha
 * "com.exemplo.app", sem alterar o caminho físico nem a expansão real do workspace.
 * Só colapsa segmentos quando cada pasta intermédia tem exatamente um filho e esse
 * filho também é um diretório-package; pastas com ficheiros ou vários filhos mantêm-se.
 */
private fun compactSourcePackageEntries(
    entries: List<ProjectFiles.Entry>,
    sourceRoots: List<File>,
): List<CompactProjectTreeEntry> {
    if (entries.isEmpty() || sourceRoots.isEmpty()) {
        return entries.map { CompactProjectTreeEntry(it.file, it.depth, it.isDirectory, it.file.name) }
    }
    val roots = sourceRoots.mapNotNull { root ->
        runCatching { root.canonicalFile.toPath() }.getOrNull()
    }
    fun isPackageDirectory(file: File): Boolean {
        if (!file.isDirectory) return false
        val path = runCatching { file.canonicalFile.toPath() }.getOrNull() ?: return false
        if (roots.none { path.startsWith(it) && path != it }) return false
        return file.name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))
    }
    val collapsedPaths = HashSet<String>()
    val labels = HashMap<String, String>()
    var index = 0
    while (index < entries.size) {
        val start = entries[index]
        if (!isPackageDirectory(start.file)) {
            index++
            continue
        }
        val chain = mutableListOf(index)
        var currentIndex = index
        while (true) {
            val current = entries[currentIndex]
            var scan = currentIndex + 1
            val directChildren = mutableListOf<Int>()
            while (scan < entries.size && entries[scan].depth > current.depth) {
                val candidate = entries[scan]
                if (candidate.depth == current.depth + 1 &&
                    candidate.file.parentFile?.absolutePath == current.file.absolutePath
                ) {
                    directChildren += scan
                }
                scan++
            }
            if (directChildren.size != 1) break
            val childIndex = directChildren.single()
            val child = entries[childIndex]
            if (!isPackageDirectory(child.file)) break
            chain += childIndex
            currentIndex = childIndex
        }
        if (chain.size > 1) {
            val segments = chain.map { entries[it].file.name }
            val deepest = entries[chain.last()]
            val deepestPath = deepest.file.absolutePath
            labels[deepestPath] = segments.joinToString(".")
            chain.dropLast(1).forEach { collapsedPaths += entries[it].file.absolutePath }
        }
        index++
    }
    if (collapsedPaths.isEmpty()) {
        return entries.map { CompactProjectTreeEntry(it.file, it.depth, it.isDirectory, it.file.name) }
    }
    return entries.mapNotNull { entry ->
        val path = entry.file.absolutePath
        if (path in collapsedPaths) return@mapNotNull null
        var depthOffset = 0
        var parent = entry.file.parentFile
        while (parent != null) {
            if (parent.absolutePath in collapsedPaths) depthOffset++
            parent = parent.parentFile
        }
        CompactProjectTreeEntry(
            file = entry.file,
            depth = (entry.depth - depthOffset).coerceAtLeast(0),
            isDirectory = entry.isDirectory,
            displayName = labels[path] ?: entry.file.name,
        )
    }
}

private data class ProjectTreeBadge(val label: String, val color: Color)

private fun projectTreeBadge(fileName: String): ProjectTreeBadge? {
    val name = fileName.lowercase()
    return when {
        name == "androidmanifest.xml" -> ProjectTreeBadge("A", IdeColors.Android)
        name == "cmakelists.txt" || name.endsWith(".cmake") || name == "cmakepresets.json" -> ProjectTreeBadge("CM", IdeColors.Cpp)
        name.endsWith(".java") -> ProjectTreeBadge("J", IdeColors.Java)
        name.endsWith(".kt") || name.endsWith(".kts") -> ProjectTreeBadge("K", IdeColors.Kotlin)
        name.endsWith(".cpp") || name.endsWith(".cxx") || name.endsWith(".cc") ||
            name.endsWith(".hpp") || name.endsWith(".hxx") || name.endsWith(".hh") ->
            ProjectTreeBadge("C++", IdeColors.Cpp)
        name.endsWith(".c") -> ProjectTreeBadge("C", IdeColors.C)
        name.endsWith(".h") -> ProjectTreeBadge("H", IdeColors.C)
        name.endsWith(".aidl") -> ProjectTreeBadge("AI", IdeColors.Android)
        name.endsWith(".pro") -> ProjectTreeBadge("R8", IdeColors.Proguard)
        name.endsWith(".xml") -> ProjectTreeBadge("<>", IdeColors.Xml)
        name.endsWith(".json") -> ProjectTreeBadge("{}", IdeColors.Json)
        name.endsWith(".toml") -> ProjectTreeBadge("T", Color(0xFFB0703A))
        name.endsWith(".yaml") || name.endsWith(".yml") -> ProjectTreeBadge("Y", Color(0xFFCB4B34))
        name.endsWith(".properties") -> ProjectTreeBadge("=", Color(0xFF8B8D96))
        name.endsWith(".gradle") -> ProjectTreeBadge("G", IdeColors.Gradle)
        name.endsWith(".md") || name.endsWith(".markdown") -> ProjectTreeBadge("M", Color(0xFF6C9BD1))
        name == ".gitignore" || name == ".gitattributes" || name == ".gitmodules" || name == ".gitkeep" ->
            ProjectTreeBadge("git", IdeColors.Git)
        name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") ||
            name.endsWith(".gif") || name.endsWith(".webp") || name.endsWith(".svg") ->
            ProjectTreeBadge("▧", IdeColors.Xml)
        else -> null
    }
}

private fun projectDirectoryTint(name: String, fallback: Color): Color = when (name.lowercase()) {
    "app", "androidapp", "android-app", "res", "drawable", "mipmap", "mipmap-anydpi-v26", "values" -> IdeColors.Android
    "kotlin" -> IdeColors.Kotlin
    "java" -> IdeColors.Xml
    "test", "androidtest", "jvmtest", "commontest" -> IdeColors.Success
    "assets" -> IdeColors.Gold
    "jni", "jnilibs", "cpp", "native", "c", "c++", "include" -> IdeColors.C
    "cmake", "cmakefiles", "cmake-build-debug", "cmake-build-release" -> IdeColors.Cpp
    "gradle", ".gradle" -> IdeColors.Gradle
    "build", "outputs", "build outputs" -> IdeColors.Gold
    ".git" -> IdeColors.Git
    else -> fallback
}

/** File and folder marks follow CodeAssist's compact, language-coloured tree vocabulary. */
@Composable
private fun ProjectTreeIcon(file: File, isDirectory: Boolean, expanded: Boolean) {
    if (isDirectory) {
        val name = file.name
        val tint = projectDirectoryTint(name, MaterialTheme.colorScheme.onSurfaceVariant)
        val isAndroidModule = name.equals("app", ignoreCase = true) ||
            name.equals("androidApp", ignoreCase = true) || name.equals("android-app", ignoreCase = true)
        Box(Modifier.size(IdeUiMetrics.Icon.standard), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (expanded) IdeIcons.folderOpen else IdeIcons.folder,
                contentDescription = null,
                modifier = Modifier.size(IdeUiMetrics.Icon.standard),
                tint = tint,
            )
            if (isAndroidModule) {
                Box(
                    Modifier.align(Alignment.BottomEnd)
                        .size(7.dp)
                        .background(IdeColors.Android, RoundedCornerShape(2.dp))
                )
            }
        }
    } else {
        val badge = projectTreeBadge(file.name)
        if (badge == null) {
            Icon(
                imageVector = IdeIcons.file,
                contentDescription = null,
                modifier = Modifier.size(IdeUiMetrics.Icon.standard),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Surface(
                color = badge.color.copy(alpha = 0.18f),
                shape = RoundedCornerShape(5.dp),
            ) {
                Box(
                    Modifier.size(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        badge.label,
                        color = badge.color,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = if (badge.label.length > 1) 7.sp else 10.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchPanel(viewModel: IdeViewModel, state: IdeUiState, onClose: () -> Unit) {
    val project = state.project ?: return
    var mode by remember { mutableIntStateOf(0) }
    var fileQuery by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("Ir para arquivo") })
            Spacer(Modifier.width(8.dp))
            FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("Buscar no projeto") })
        }
        if (mode == 0) {
            OutlinedTextField(value = fileQuery, onValueChange = { fileQuery = it }, label = { Text("Nome do arquivo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val matches = state.fileIndex.filter { fileQuery.isBlank() || it.name.contains(fileQuery, ignoreCase = true) }.take(100)
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(matches, key = { it.absolutePath }) { file ->
                    Column(modifier = Modifier.fillMaxWidth().clickable { viewModel.openFile(file); onClose() }.padding(vertical = 6.dp, horizontal = 8.dp)) {
                        Text(file.name, style = MaterialTheme.typography.bodyMedium)
                        Text(ProjectFiles.relativePath(project, file), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            OutlinedTextField(value = state.findQuery, onValueChange = viewModel::findInFiles, label = { Text("Texto (mínimo 2 letras)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(state.findHits) { hit ->
                    Column(modifier = Modifier.fillMaxWidth().clickable { viewModel.openFile(hit.file, hit.line); onClose() }.padding(vertical = 6.dp, horizontal = 8.dp)) {
                        Text("${ProjectFiles.relativePath(project, hit.file)}:${hit.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(hit.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildPanel(viewModel: IdeViewModel, state: IdeUiState, onClose: () -> Unit) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(1) }
    var logQuery by remember { mutableStateOf("") }
    var logFilter by remember { mutableIntStateOf(0) }
    var logcatQuery by remember { mutableStateOf("") }
    val buildLogListState = rememberLazyListState()
    val logcatListState = rememberLazyListState()

    LaunchedEffect(selectedTab) {
        if (selectedTab == 3) viewModel.startLogcat() else viewModel.stopLogcat()
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.stopLogcat() }
    }

    val buildRunning = state.build is BuildPanelState.Running
    val buildSucceeded = (state.build as? BuildPanelState.Done)?.outcome?.succeeded == true
    val buildFailed = state.build is BuildPanelState.Done && !buildSucceeded
    val statusText = when {
        buildRunning -> "Running"
        buildSucceeded -> "Succeeded"
        buildFailed -> "Failed"
        else -> "Ready"
    }
    val statusColor = when {
        buildRunning -> IdeColors.Accent
        buildSucceeded -> IdeColors.Success
        buildFailed -> IdeColors.Error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val tabs = listOf("Problems", "Log", "Steps", "Logcat")

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(IdeIcons.terminal, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                Text("Build", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                state.project?.name.orEmpty(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(statusText, color = statusColor, style = MaterialTheme.typography.labelLarge)
            if (buildRunning) {
                Spacer(Modifier.width(6.dp))
                CircularProgressIndicator(
                    modifier = Modifier.width(17.dp).height(17.dp),
                    strokeWidth = 2.dp,
                )
            }
            IconButton(
                onClick = { copyToClipboard(context, "build log", viewModel.fullBuildLog()) },
                enabled = state.buildLogEntries.isNotEmpty(),
                modifier = Modifier.size(34.dp),
            ) {
                Icon(IdeIcons.copy, contentDescription = "Copiar log", modifier = Modifier.size(16.dp))
            }
            if (state.build is BuildPanelState.Done) {
                TextButton(onClick = { viewModel.build(state.build.variant, false) }) { Text("↻") }
            }
            IconButton(onClick = onClose) {
                Icon(IdeIcons.close, contentDescription = "Fechar painel", modifier = Modifier.size(IdeUiMetrics.Icon.toolbar))
            }
        }

        (state.build as? BuildPanelState.Running)?.let { running ->
            Text(
                "Working…  ${running.stage}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, title ->
                val label = when (index) {
                    0 -> "$title ${state.buildSteps.count { it.status == "FAILED" }}"
                    2 -> "$title ${state.buildSteps.count { it.status == "SUCCESS" }}/${state.buildSteps.size}"
                    else -> title
                }
                Text(
                    label,
                    modifier = Modifier
                        .background(
                            if (selectedTab == index) IdeColors.Accent.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { selectedTab = index }
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    color = if (selectedTab == index) IdeColors.Accent
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }

        when (selectedTab) {
            0 -> {
                val problems = state.buildSteps.filter { it.status == "FAILED" } +
                    state.buildLogEntries.filter { it.severity == "ERROR" }
                        .map { BuildStepEntry(it.id, it.message, "FAILED", it.channel) }
                if (problems.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No problems.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(problems, key = { it.id }) { problem ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                Text("✕  ${problem.name}", color = IdeColors.Error)
                                if (problem.detail.isNotBlank()) {
                                    Text(problem.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                OutlinedTextField(
                    value = logQuery,
                    onValueChange = { logQuery = it },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    placeholder = { Text("Filter log…", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(IdeIcons.search, contentDescription = null, modifier = Modifier.size(15.dp), tint = IdeColors.Accent) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("All", "Warnings", "Errors").forEachIndexed { index, label ->
                        Text(
                            label,
                            modifier = Modifier
                                .background(
                                    if (logFilter == index) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                                    RoundedCornerShape(50),
                                )
                                .clickable { logFilter = index }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            color = if (logFilter == index) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.weight(1f, fill = false))
                    IconButton(
                        onClick = { copyToClipboard(context, "build log", viewModel.fullBuildLog()) },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(IdeIcons.copy, contentDescription = "Copiar log", modifier = Modifier.size(15.dp))
                    }
                    IconButton(onClick = viewModel::clearBuildLogs, modifier = Modifier.size(30.dp)) {
                        Icon(IdeIcons.delete, contentDescription = "Limpar log", modifier = Modifier.size(15.dp))
                    }
                }
                val visibleLogs = state.buildLogEntries.filter { entry ->
                    val bySeverity = when (logFilter) {
                        1 -> entry.severity == "WARNING"
                        2 -> entry.severity == "ERROR"
                        else -> true
                    }
                    bySeverity && (logQuery.isBlank() ||
                        entry.message.contains(logQuery, ignoreCase = true) ||
                        entry.channel.contains(logQuery, ignoreCase = true))
                }
                LaunchedEffect(visibleLogs.size, selectedTab) {
                    if (selectedTab == 1 && visibleLogs.isNotEmpty()) {
                        buildLogListState.animateScrollToItem(visibleLogs.lastIndex)
                    }
                }
                if (visibleLogs.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No build output yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        state = buildLogListState,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .background(Color(0xFF17191D), shape = MaterialTheme.shapes.medium)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        items(visibleLogs, key = { it.id }) { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    entry.displayTime(),
                                    color = Color(0xFF858B99),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "[${entry.channel}]",
                                    color = Color(0xFF858B99),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    entry.message,
                                    color = when (entry.severity) {
                                        "ERROR" -> Color(0xFFFF7777)
                                        "WARNING" -> Color(0xFFFFC36B)
                                        else -> Color(0xFFB8C6CB)
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                if (state.buildSteps.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No steps recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(state.buildSteps, key = { it.id }) { step ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    when (step.status) {
                                        "SUCCESS" -> "✓"
                                        "FAILED" -> "✕"
                                        else -> "◷"
                                    },
                                    color = when (step.status) {
                                        "SUCCESS" -> IdeColors.Success
                                        "FAILED" -> IdeColors.Error
                                        else -> IdeColors.Accent
                                    },
                                    modifier = Modifier.width(24.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        step.name,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                    )
                                    if (step.detail.isNotBlank()) {
                                        Text(
                                            step.detail,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 10.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Text(
                                    step.status,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.logcatStatus,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = {
                        if (state.logcatRunning) viewModel.stopLogcat() else viewModel.startLogcat()
                    }) { Text(if (state.logcatRunning) "Stop" else "Start") }
                    TextButton(onClick = {
                        copyToClipboard(context, "logcat", state.logcatEntries.joinToString("\n") { it.message })
                    }) { Text("Copy") }
                    TextButton(onClick = viewModel::clearLogcat) { Text("Clear") }
                }
                OutlinedTextField(
                    value = logcatQuery,
                    onValueChange = { logcatQuery = it },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    placeholder = { Text("Filter Logcat…", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(IdeIcons.search, contentDescription = null, modifier = Modifier.size(15.dp), tint = IdeColors.Accent) },
                )
                Text(
                    "Showing this IDE process only. Android restricts access to other apps' and system logs.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                )
                val visibleLogs = state.logcatEntries.filter {
                    logcatQuery.isBlank() || it.message.contains(logcatQuery, ignoreCase = true)
                }
                LaunchedEffect(visibleLogs.size, selectedTab) {
                    if (selectedTab == 3 && visibleLogs.isNotEmpty()) {
                        logcatListState.animateScrollToItem(visibleLogs.lastIndex)
                    }
                }
                if (visibleLogs.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No Logcat entries.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        state = logcatListState,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .background(Color(0xFF17191D), shape = MaterialTheme.shapes.medium)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        items(visibleLogs, key = { it.id }) { entry ->
                            Text(
                                entry.message,
                                color = Color(0xFFB8C6CB),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                lineHeight = 13.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
