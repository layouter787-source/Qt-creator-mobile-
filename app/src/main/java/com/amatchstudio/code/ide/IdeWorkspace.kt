package com.amatchstudio.code.ide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.amatchstudio.code.ai.AiChatScreen
import com.amatchstudio.code.ai.AiViewModel
import com.amatchstudio.code.projectmodel.BuildWorkspaceLoader
import kotlinx.coroutines.delay
import java.io.File

private enum class Panel { NONE, FILES, SEARCH, STRUCTURE, BUILD, TERMINAL }

private sealed interface TreeDialog {
    data class NewFile(val parent: File) : TreeDialog
    data class NewFolder(val parent: File) : TreeDialog
    data class NewTypedFile(
        val parent: File,
        val extension: String,
        val title: String,
        val templateKind: String = "",
        val relativeDirectory: String = "",
    ) : TreeDialog
    data class Rename(val file: File) : TreeDialog
    data class Delete(val file: File) : TreeDialog
    data class Transfer(val file: File, val copy: Boolean) : TreeDialog
    data object GoToLine : TreeDialog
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
    var moduleManagerOpen by remember { mutableStateOf(false) }
    var aiOpen by remember { mutableStateOf(false) }
    var localSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var showLocalCompletion by remember { mutableStateOf(false) }
    val aiViewModel: AiViewModel = viewModel()
    var historyTick by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val densityState = LocalDensity.current
    val density = densityState.density
    // CodeAssist's compact layout keeps a 56 dp strip of the editor visible when the
    // left project drawer is open; the drawer itself never exceeds 320 dp.
    val drawerWidth = (configuration.screenWidthDp - IdeUiMetrics.Layout.workspaceEditorReveal.value)
        .coerceAtLeast(0f).coerceAtMost(IdeUiMetrics.Layout.workspaceDrawerMaxWidth.value).dp
    val drawerVisible = panel == Panel.FILES || panel == Panel.SEARCH || panel == Panel.STRUCTURE
    val drawerEdgeSwipePx = with(densityState) { 24.dp.toPx() }
    val drawerWidthPx = with(densityState) { drawerWidth.toPx() }
    val drawerOffset by animateDpAsState(if (drawerVisible) drawerWidth else 0.dp, label = "workspacePushDrawer")
    // O chat ocupa o ecrã inteiro, com o editor e o terminal acessíveis pelas ferramentas.
    val aiPanelWidth = configuration.screenWidthDp.dp
    val aiPanelOffset by animateDpAsState(if (aiOpen) 0.dp else aiPanelWidth, label = "workspaceFullscreenChat")
    val aiPanelWidthPx = with(densityState) { aiPanelWidth.toPx() }
    val aiEdgeSwipePx = with(densityState) { 24.dp.toPx() }
    // BuildDock detents: collapsed bar (60 dp), half (~60% of the view), and full.
    val maxBuildPanelHeight = (configuration.screenHeightDp * 0.90f).coerceAtLeast(240f)
    val buildHalfHeight = (maxBuildPanelHeight * 0.60f).coerceAtLeast(180f)
    var buildPanelHeight by remember { mutableFloatStateOf(buildHalfHeight) }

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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(drawerWidth, aiPanelWidth) {
                    // Edge gestures mirror the two CodeAssist mobile tool windows. Only a
                    // 24 dp edge strip can open either drawer; ordinary editor pans stay owned
                    // by the editor. A horizontal swipe inside an open panel closes it.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val leftOpen = panel == Panel.FILES || panel == Panel.SEARCH || panel == Panel.STRUCTURE
                        val canOpenLeft = !leftOpen && panel != Panel.BUILD && !aiOpen && down.position.x <= drawerEdgeSwipePx
                        val canCloseLeft = leftOpen && down.position.x <= drawerWidthPx
                        val canOpenRight = !aiOpen && !leftOpen && panel != Panel.BUILD &&
                            down.position.x >= size.width - aiEdgeSwipePx
                        val canCloseRight = aiOpen && down.position.x >= size.width - aiPanelWidthPx
                        if (!canOpenLeft && !canCloseLeft && !canOpenRight && !canCloseRight) return@awaitEachGesture

                        var totalX = 0f
                        var totalY = 0f
                        var claimed = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val delta = change.position - change.previousPosition
                            totalX += delta.x
                            totalY += delta.y
                            if (!claimed && kotlin.math.abs(totalX) > viewConfiguration.touchSlop &&
                                kotlin.math.abs(totalX) > kotlin.math.abs(totalY)
                            ) {
                                when {
                                    canOpenLeft && totalX > 0f -> { panel = Panel.FILES; claimed = true }
                                    canCloseLeft && totalX < 0f -> { panel = Panel.NONE; claimed = true }
                                    canOpenRight && totalX < 0f -> { aiOpen = true; claimed = true }
                                    canCloseRight && totalX > 0f -> { aiOpen = false; claimed = true }
                                }
                            }
                            if (claimed) change.consume()
                            if (!change.pressed) break
                        }
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth()
                    .offset(x = drawerOffset)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // ----- barra superior -----
                Row(
                    modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WorkspaceToolbarButton(IdeIcons.arrowBack, "Fechar projeto", onClick = viewModel::closeProject, boxSize = IdeUiMetrics.Layout.workspaceToolbarButton, iconSize = IdeUiMetrics.Icon.standard)
                    WorkspaceToolbarButton(
                        IdeIcons.panelLeft,
                        "Mostrar ou ocultar navegador",
                        selected = drawerVisible,
                        onClick = { panel = if (drawerVisible) Panel.NONE else Panel.FILES },
                        boxSize = IdeUiMetrics.Layout.workspaceToolbarButton,
                        iconSize = IdeUiMetrics.Icon.standard,
                    )
                    Text(
                        project.name,
                        modifier = Modifier.weight(1f).padding(start = 2.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    WorkspaceToolbarButton(
                        IdeIcons.save,
                        "Guardar",
                        enabled = state.dirty.isNotEmpty(),
                        selected = state.dirty.isNotEmpty(),
                        onClick = viewModel::save,
                        boxSize = IdeUiMetrics.Layout.workspaceToolbarButton,
                        iconSize = IdeUiMetrics.Icon.standard,
                    )
                    if (state.activeFile != null) {
                        WorkspaceToolbarButton(
                            IdeIcons.undo,
                            "Desfazer",
                            enabled = handle.canUndo(),
                            onClick = { viewModel.activeFileUndo(handle); historyTick++ },
                            boxSize = IdeUiMetrics.Layout.workspaceToolbarButton,
                            iconSize = IdeUiMetrics.Icon.standard,
                        )
                        WorkspaceToolbarButton(
                            IdeIcons.redo,
                            "Refazer",
                            enabled = handle.canRedo(),
                            onClick = { handle.redo(); historyTick++ },
                            boxSize = IdeUiMetrics.Layout.workspaceToolbarButton,
                            iconSize = IdeUiMetrics.Icon.standard,
                        )
                    }
                    WorkspaceToolbarButton(
                        IdeIcons.play,
                        "Executar",
                        enabled = state.build !is BuildPanelState.Running,
                        onClick = { viewModel.build(BuildVariant.DEBUG, installAfter = true) },
                        boxSize = IdeUiMetrics.Layout.workspaceToolbarButton,
                        iconSize = IdeUiMetrics.Icon.standard,
                        tint = IdeColors.Success,
                    )
                    Box {
                        WorkspaceToolbarButton(IdeIcons.more, "Mais ações", onClick = { menuOpen = true }, boxSize = IdeUiMetrics.Layout.workspaceToolbarButton, iconSize = IdeUiMetrics.Icon.standard)
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (state.activeFile != null) {
                                DropdownMenuItem(text = { Text("Localizar e substituir") }, leadingIcon = { Icon(IdeIcons.search, contentDescription = null) }, onClick = { menuOpen = false; findOpen = true })
                                DropdownMenuItem(
                                    text = { Text("Sugestões locais") },
                                    leadingIcon = { Icon(IdeIcons.code, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        localSuggestions = handle.editor?.completionSuggestions().orEmpty()
                                        showLocalCompletion = true
                                    },
                                )
                                DropdownMenuItem(text = { Text("Ir para linha…") }, leadingIcon = { Icon(IdeIcons.code, contentDescription = null) }, onClick = { menuOpen = false; dialog = TreeDialog.GoToLine })
                                DropdownMenuItem(text = { Text("Selecionar tudo") }, onClick = { menuOpen = false; handle.selectAll() })
                                DropdownMenuItem(text = { Text("Selecionar linha") }, onClick = { menuOpen = false; handle.selectLine() })
                                DropdownMenuItem(text = { Text("Selecionar palavra") }, onClick = { menuOpen = false; handle.selectWord() })
                                DropdownMenuItem(text = { Text("Indentar seleção") }, onClick = { menuOpen = false; handle.indentSelection(false) })
                                DropdownMenuItem(text = { Text("Desindentar seleção") }, onClick = { menuOpen = false; handle.indentSelection(true) })
                                DropdownMenuItem(text = { Text("Comentar linha") }, onClick = { menuOpen = false; handle.toggleLineComment() })
                                DropdownMenuItem(text = { Text("Comentar bloco") }, onClick = { menuOpen = false; handle.toggleBlockComment() })
                                DropdownMenuItem(text = { Text("Duplicar linha") }, onClick = { menuOpen = false; handle.duplicateLine() })
                                DropdownMenuItem(text = { Text("Eliminar linha") }, onClick = { menuOpen = false; handle.deleteLine() })
                                DropdownMenuItem(text = { Text("Mover linha para cima") }, onClick = { menuOpen = false; handle.moveLine(-1) })
                                DropdownMenuItem(text = { Text("Mover linha para baixo") }, onClick = { menuOpen = false; handle.moveLine(1) })
                                DropdownMenuItem(text = { Text("Juntar à linha seguinte") }, onClick = { menuOpen = false; handle.joinLine() })
                            }
                            DropdownMenuItem(text = { Text("Terminal") }, leadingIcon = { Icon(IdeIcons.terminal, contentDescription = null) }, onClick = { menuOpen = false; aiOpen = false; panel = Panel.TERMINAL })
                            DropdownMenuItem(text = { Text("Console de compilação") }, leadingIcon = { Icon(IdeIcons.terminal, contentDescription = null) }, onClick = { menuOpen = false; aiOpen = false; panel = Panel.BUILD })
                            DropdownMenuItem(text = { Text("Compilar APK Debug") }, onClick = { menuOpen = false; viewModel.build(BuildVariant.DEBUG, false) })
                            DropdownMenuItem(text = { Text("Compilar APK Release") }, onClick = { menuOpen = false; viewModel.build(BuildVariant.RELEASE, false) })
                            DropdownMenuItem(text = { Text("Guardar tudo") }, onClick = { menuOpen = false; viewModel.saveAll() })
                            DropdownMenuItem(text = { Text("Configurações") }, leadingIcon = { Icon(IdeIcons.settings, contentDescription = null) }, onClick = { menuOpen = false; onSettings() })
                        }
                    }
                }

                // ----- abas -----
                if (state.tabs.isNotEmpty()) {
                    val tabsScrollState = rememberScrollState()
                    var tabsMenuOpen by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.editorTabStrip)
                            .background(MaterialTheme.colorScheme.surface),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).fillMaxHeight()
                                .horizontalScroll(tabsScrollState)
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.tabs.forEachIndexed { index, file ->
                                val active = index == state.activeIndex
                                val dirty = file.absolutePath in state.dirty
                                Row(
                                    modifier = Modifier.height(IdeUiMetrics.Layout.editorTab)
                                        .background(
                                            if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                            RoundedCornerShape(10.dp),
                                        )
                                        .clickable { viewModel.selectTab(index) }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ProjectTreeIcon(file = file, isDirectory = false, expanded = false)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        file.name,
                                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                    if (dirty) {
                                        Box(
                                            Modifier.padding(start = 10.dp).size(6.dp)
                                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                                        )
                                    }
                                    Box(
                                        Modifier.padding(start = 8.dp).size(16.dp)
                                            .clickable { viewModel.closeTab(index) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            IdeIcons.close,
                                            contentDescription = "Fechar aba",
                                            modifier = Modifier.size(12.dp),
                                            tint = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            }
                        }
                        if (tabsScrollState.maxValue > 0) {
                            Box {
                                WorkspaceToolbarButton(
                                    IdeIcons.more,
                                    "Ficheiros abertos",
                                    onClick = { tabsMenuOpen = true },
                                    boxSize = 28.dp,
                                    iconSize = 18.dp,
                                )
                                DropdownMenu(expanded = tabsMenuOpen, onDismissRequest = { tabsMenuOpen = false }) {
                                    state.tabs.forEachIndexed { index, file ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    file.name,
                                                    color = if (index == state.activeIndex) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = if (index == state.activeIndex) FontWeight.SemiBold
                                                        else FontWeight.Normal,
                                                )
                                            },
                                            onClick = { tabsMenuOpen = false; viewModel.selectTab(index) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(1.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                    state.activeFile?.let { file ->
                        Text(
                            NativeWorkspaceFiles.relativePath(project, file).replace("/", "  ›  "),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).padding(horizontal = 12.dp, vertical = 2.dp),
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
                            onChanged = {
                                viewModel.markDirty()
                                historyTick++
                                localSuggestions = handle.editor?.completionSuggestions(8).orEmpty()
                                showLocalCompletion = localSuggestions.isNotEmpty()
                            },
                            onJumped = viewModel::consumeJump,
                            onSave = viewModel::save,
                            onFind = { findOpen = true },
                        )
                    }
                    if (showLocalCompletion && localSuggestions.isNotEmpty()) {
                        Surface(
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation = 8.dp,
                        ) {
                            LazyColumn(
                                modifier = Modifier.width(230.dp).heightIn(max = 168.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                items(localSuggestions.take(8)) { suggestion ->
                                    Text(
                                        suggestion,
                                        modifier = Modifier.fillMaxWidth()
                                            .clickable {
                                                handle.editor?.applyCompletion(suggestion)
                                                showLocalCompletion = false
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // ----- barra de simbolos -----
                if (state.activeFile != null && panel != Panel.BUILD && panel != Panel.TERMINAL) SymbolBar(handle = handle, tabSize = settings.tabSize)

                // O dock inferior é compacto; Ficheiros abre-se pelo botão de sidebar no topo.
                if (panel != Panel.BUILD && panel != Panel.TERMINAL) {
                    WorkspaceBottomBar(
                        selected = panel,
                        aiOpen = aiOpen,
                        onSearch = {
                            aiOpen = false
                            if (panel == Panel.SEARCH) panel = Panel.NONE
                            else { viewModel.loadFileIndex(); panel = Panel.SEARCH }
                        },
                        onAi = { panel = Panel.NONE; aiOpen = !aiOpen },
                        onBuild = { aiOpen = false; panel = if (panel == Panel.BUILD) Panel.NONE else Panel.BUILD },
                        onTerminal = { aiOpen = false; panel = Panel.TERMINAL },
                        onSettings = onSettings,
                        buildRunning = state.build is BuildPanelState.Running,
                        buildSucceeded = (state.build as? BuildPanelState.Done)?.outcome?.succeeded == true,
                        buildFailed = state.build is BuildPanelState.Done &&
                            (state.build as? BuildPanelState.Done)?.outcome?.succeeded == false,
                    )
                }
            }

            // Sidebar em push: a árvore/pesquisa fica atrás do editor, que se desloca para a direita.
            if (drawerVisible || drawerOffset > 0.5.dp) {
                Surface(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(drawerWidth)
                        .offset(x = drawerOffset - drawerWidth)
                        .statusBarsPadding()
                        .navigationBarsPadding(),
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
                            when (panel) {
                                Panel.FILES -> FileTreePanel(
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
                                    onManageModules = { moduleManagerOpen = true },
                                    onRevealModule = viewModel::revealDirectory,
                                )
                                Panel.SEARCH -> SearchPanel(viewModel, state, onClose = { panel = Panel.NONE })
                                Panel.STRUCTURE -> StructurePanel(
                                    handle = handle,
                                    state = state,
                                    editRevision = historyTick,
                                    onNavigate = { panel = Panel.NONE },
                                )
                                else -> Unit
                            }
                        }
                    }
                }
            }
            // A faixa de 56 dp que continua visível é o alvo de toque para fechar a sidebar.
            if (drawerVisible || drawerOffset > 0.5.dp) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(56.dp)
                        .clickable { panel = Panel.NONE }
                )
            }

            // Right tool-window overlay (AI): its panel slides from the right like CodeAssist.
            if (aiOpen || aiPanelOffset < aiPanelWidth - 0.5.dp) {
                if (aiOpen) BackHandler { aiOpen = false }
                // O painel é fullscreen em qualquer largura, como a conversa do screenshot.
                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxSize()
                        .offset(x = aiPanelOffset),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 0.dp,
                    shape = RoundedCornerShape(0.dp),
                ) {
                    AiChatScreen(
                        viewModel = aiViewModel,
                        fileName = state.activeFile?.name,
                        fileText = { state.activeFile?.let { viewModel.currentText(it) } },
                        projectRoot = project,
                        onWorkspaceChanged = viewModel::refreshTree,
                        onBuildProject = { variant -> viewModel.buildForAgent(variant) },
                        onOpenFile = { file -> viewModel.openFile(file) },
                        onInsert = { handle.insert(it) },
                        onReplaceFile = { code -> handle.editor?.setText(code) },
                        onClose = { aiOpen = false },
                    )
                }
            }


            // Terminal is a real project command panel. It shares the responsive dock height
            // with Build but owns an independent process session and output history.
            if (panel == Panel.TERMINAL) {
                val terminalShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .height(buildPanelHeight.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), terminalShape),
                    shape = terminalShape,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier.fillMaxWidth()
                                .height(26.dp)
                                .clickable {
                                    buildPanelHeight = if (buildPanelHeight < buildHalfHeight + 24f) maxBuildPanelHeight else buildHalfHeight
                                }
                                .pointerInput(maxBuildPanelHeight) {
                                    detectVerticalDragGestures(
                                        onDragEnd = {
                                            val settled = listOf(60f, buildHalfHeight, maxBuildPanelHeight)
                                                .minBy { kotlin.math.abs(it - buildPanelHeight) }
                                            if (settled <= 60.5f) panel = Panel.NONE else buildPanelHeight = settled
                                        },
                                    ) { change, dragAmount ->
                                        change.consume()
                                        buildPanelHeight = (buildPanelHeight - dragAmount / density)
                                            .coerceIn(60f, maxBuildPanelHeight)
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
                            WorkspaceTerminalPanel(
                                projectRoot = project,
                                onClose = { panel = Panel.NONE },
                                onWorkspaceChanged = viewModel::refreshTree,
                            )
                        }
                    }
                }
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
                                    buildPanelHeight = if (buildPanelHeight < buildHalfHeight + 24f) maxBuildPanelHeight else buildHalfHeight
                                }
                                .pointerInput(maxBuildPanelHeight) {
                                    detectVerticalDragGestures(
                                        onDragEnd = {
                                            val settled = listOf(60f, buildHalfHeight, maxBuildPanelHeight)
                                                .minBy { kotlin.math.abs(it - buildPanelHeight) }
                                            if (settled <= 60.5f) panel = Panel.NONE else buildPanelHeight = settled
                                        },
                                    ) { change, dragAmount ->
                                        change.consume()
                                        buildPanelHeight = (buildPanelHeight - dragAmount / density)
                                            .coerceIn(60f, maxBuildPanelHeight)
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
                location = "Local: ${NativeWorkspaceFiles.relativePath(project, current.parent).ifBlank { "." }}",
                fieldLabel = "Nome ou caminho relativo",
                helper = "Também podes escrever subpastas, por exemplo: src/native/engine.cpp",
                onConfirm = { name -> viewModel.createFile(current.parent, name) },
                onDismiss = { dialog = null; panel = Panel.NONE },
            )
            is TreeDialog.NewFolder -> NameDialog(
                title = "Nova pasta",
                initial = "",
                confirmLabel = "Criar",
                location = "Local: ${NativeWorkspaceFiles.relativePath(project, current.parent).ifBlank { "." }}",
                fieldLabel = "Nome ou caminho relativo",
                helper = "Também podes criar vários níveis, por exemplo: src/native/include",
                onConfirm = { name -> viewModel.createFolder(current.parent, name) },
                onDismiss = { dialog = null },
            )
            is TreeDialog.NewTypedFile -> NameDialog(
                title = current.title,
                initial = "",
                confirmLabel = "Criar",
                location = "Local: ${NativeWorkspaceFiles.relativePath(project, current.parent)}",
                fieldLabel = if (current.relativeDirectory.isBlank()) "Nome" else "Nome do recurso",
                helper = "A extensão ${current.extension} será adicionada automaticamente. " +
                    if (current.relativeDirectory.isBlank()) "" else "Será criado dentro de res/${current.relativeDirectory.removeSuffix("/")}/.",
                onConfirm = { rawName ->
                    val clean = rawName.trim()
                    if (clean.isBlank()) {
                        "Introduz um nome para o arquivo."
                    } else {
                        val relativeName = current.relativeDirectory + clean
                        val fileName = if (relativeName.endsWith(current.extension, ignoreCase = true)) relativeName else relativeName + current.extension
                        viewModel.createFile(current.parent, fileName, current.templateKind)
                    }
                },
                onDismiss = { dialog = null },
            )
            is TreeDialog.Rename -> NameDialog(
                title = "Renomear",
                initial = current.file.name,
                confirmLabel = "Renomear",
                location = "Local: ${NativeWorkspaceFiles.relativePath(project, current.file.parentFile ?: project).ifBlank { "." }}",
                selectFileStem = !current.file.isDirectory,
                onConfirm = { name -> viewModel.rename(current.file, name) },
                onDismiss = { dialog = null },
            )
            is TreeDialog.Transfer -> DirectoryPickerDialog(
                projectRoot = project,
                source = current.file,
                copy = current.copy,
                onConfirm = { destination ->
                    val relative = NativeWorkspaceFiles.relativePath(project, destination).ifBlank { "." }
                    if (current.copy) viewModel.copyEntry(current.file, relative)
                    else viewModel.moveEntry(current.file, relative)
                },
                onDismiss = { dialog = null },
            )
            TreeDialog.GoToLine -> NameDialog(
                title = "Ir para linha",
                initial = "",
                confirmLabel = "Ir",
                fieldLabel = "Número da linha",
                helper = "Introduz um número de linha maior que zero.",
                onConfirm = { raw ->
                    val line = raw.trim().toIntOrNull()
                    if (line == null || line < 1) "Número de linha inválido."
                    else { handle.goToLine(line); null }
                },
                onDismiss = { dialog = null },
            )
            is TreeDialog.Delete -> WorkspaceDialogCard(
                title = "Excluir ${current.file.name}?",
                onDismiss = { dialog = null },
            ) {
                Text(
                    if (current.file.isDirectory) "A pasta e tudo dentro dela serão apagados."
                    else "O arquivo será apagado.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                DialogActionRow(
                    onDismiss = { dialog = null },
                    confirmLabel = "Excluir",
                    destructive = true,
                    onConfirm = { viewModel.delete(current.file); dialog = null },
                )
            }
        }
    }

    if (moduleManagerOpen) {
        BuildModulesDialog(
            project = project,
            onDismiss = { moduleManagerOpen = false },
            onSaved = {
                viewModel.refreshTree()
                viewModel.notify("Configuração de módulos guardada.")
            },
        )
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
    val symbols = listOf(
        "{", "}", "(", ")", ";", "=", ".", ",", "\"", "'", ":", "<", ">", "/", "*",
        "[", "]", "+", "-", "&", "|", "!", "?", "@", "#", "_", "%", "\\",
    )
    var moreOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(46.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SymbolKey("⇥", onClick = { handle.insert(" ".repeat(tabSize)) }, accent = true)
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            symbols.forEach { symbol ->
                SymbolKey(symbol, onClick = { handle.insert(symbol) })
            }
        }
        Box {
            SymbolKey("⋯", onClick = { moreOpen = true })
            DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Comentar linha") },
                    onClick = { moreOpen = false; handle.toggleLineComment() },
                )
                DropdownMenuItem(
                    text = { Text("Comentar bloco") },
                    onClick = { moreOpen = false; handle.toggleBlockComment() },
                )
                DropdownMenuItem(
                    text = { Text("Mover linha para cima") },
                    onClick = { moreOpen = false; handle.moveLine(-1) },
                )
                DropdownMenuItem(
                    text = { Text("Mover linha para baixo") },
                    onClick = { moreOpen = false; handle.moveLine(1) },
                )
                DropdownMenuItem(
                    text = { Text("Duplicar linha") },
                    onClick = { moreOpen = false; handle.duplicateLine() },
                )
            }
        }
    }
}

@Composable
private fun SymbolKey(label: String, onClick: () -> Unit, accent: Boolean = false) {
    Box(
        modifier = Modifier.size(width = 38.dp, height = 36.dp)
            .background(
                MaterialTheme.colorScheme.surfaceContainerHighest,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontFamily = FontFamily.Monospace,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun FindBar(handle: EditorHandle, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var wholeWord by remember { mutableStateOf(false) }
    var regex by remember { mutableStateOf(false) }
    fun refreshSearch() = handle.find(query, ignoreCase = !caseSensitive, regex = regex, wholeWord = wholeWord)

    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; refreshSearch() },
                placeholder = { Text("Localizar", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = true,
                modifier = Modifier.weight(1f).height(42.dp),
            )
            WorkspaceToolbarButton(IdeIcons.caretRight, "Correspondência anterior", onClick = { handle.findPrevious() }, boxSize = 30.dp, iconSize = 16.dp)
            WorkspaceToolbarButton(IdeIcons.caretRight, "Correspondência seguinte", onClick = { handle.findNext() }, boxSize = 30.dp, iconSize = 16.dp)
            WorkspaceToolbarButton(IdeIcons.close, "Fechar pesquisa", onClick = onClose, boxSize = 30.dp, iconSize = 16.dp)
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = caseSensitive, onClick = { caseSensitive = !caseSensitive; refreshSearch() }, label = { Text("Aa") })
            FilterChip(selected = wholeWord, onClick = { wholeWord = !wholeWord; refreshSearch() }, label = { Text("Palavra inteira") })
            FilterChip(selected = regex, onClick = { regex = !regex; refreshSearch() }, label = { Text(".*") })
            Text("${handle.findMatchCount()} resultados", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = replacement,
                onValueChange = { replacement = it },
                placeholder = { Text("Substituir", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = true,
                modifier = Modifier.weight(1f).height(42.dp),
            )
            TextButton(onClick = { handle.replaceCurrent(replacement) }, enabled = query.isNotEmpty()) { Text("Uma") }
            TextButton(onClick = { handle.replaceAll(replacement) }, enabled = query.isNotEmpty()) { Text("Todas") }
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
    selectFileStem: Boolean = false,
) {
    var field by remember(title, initial, selectFileStem) {
        val extensionStart = if (selectFileStem) initial.lastIndexOf('.').takeIf { it > 0 } else null
        val selection = if (extensionStart != null) TextRange(0, extensionStart) else TextRange(initial.length)
        mutableStateOf(TextFieldValue(initial, selection))
    }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(title, initial) { runCatching { focus.requestFocus() } }
    val value = field.text
    val submit = {
        if (value.isNotBlank()) {
            val result = onConfirm(value)
            if (result == null) onDismiss() else error = result
        }
    }

    WorkspaceDialogCard(title = title, onDismiss = onDismiss) {
        location?.let {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(IdeUiMetrics.Radius.small))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(IdeIcons.folder, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.small), tint = MaterialTheme.colorScheme.primary)
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(fieldLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = field,
            onValueChange = { field = it; error = null },
            singleLine = true,
            placeholder = { Text(if (selectFileStem) "Nome do arquivo" else fieldLabel) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        helper?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        DialogActionRow(
            onDismiss = onDismiss,
            confirmLabel = confirmLabel,
            enabled = value.isNotBlank(),
            onConfirm = submit,
        )
    }
}

@Composable
private fun WorkspaceDialogCard(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(IdeUiMetrics.Radius.sheet)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).widthIn(max = IdeUiMetrics.Layout.dialogMaxWidth)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f), shape),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                Modifier.padding(IdeUiMetrics.Layout.dialogPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                content()
            }
        }
    }
}

@Composable
private fun DialogActionRow(
    onDismiss: () -> Unit,
    confirmLabel: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onDismiss) { Text("Cancelar") }
        Button(
            onClick = onConfirm,
            enabled = enabled,
            shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
            colors = if (destructive) ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ) else ButtonDefaults.buttonColors(),
        ) { Text(confirmLabel) }
    }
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
    val breadcrumbs = remember(safeCurrent, root) {
        val result = ArrayList<File>()
        var cursor: File? = safeCurrent
        while (cursor != null) {
            result += cursor
            if (cursor == root) break
            cursor = cursor.parentFile
        }
        result.asReversed()
    }
    val destination = NativeWorkspaceFiles.relativePath(root, safeCurrent).ifBlank { projectRoot.name }

    WorkspaceDialogCard(title = if (copy) "Copiar para…" else "Mover para…", onDismiss = onDismiss) {
        Text(
            "Destino para ${source.name}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            breadcrumbs.forEachIndexed { index, folder ->
                val selected = folder == safeCurrent
                Box(
                    Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.control))
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .clickable { current = folder; error = null }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        if (index == 0) projectRoot.name else folder.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (index < breadcrumbs.lastIndex) Text("›", color = MaterialTheme.colorScheme.outline)
            }
        }
        Text(destination, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
        ) {
            items(folders, key = { it.absolutePath }) { folder ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = IdeUiMetrics.Layout.fileRowMinimum)
                        .clip(RoundedCornerShape(IdeUiMetrics.Radius.extraSmall))
                        .clickable { current = folder; error = null }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProjectTreeIcon(file = folder, isDirectory = true, expanded = false)
                    Spacer(Modifier.width(10.dp))
                    Text(folder.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(IdeIcons.caretRight, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.inline), tint = MaterialTheme.colorScheme.outline)
                }
            }
        }
        if (folders.isEmpty()) {
            Text("Esta pasta não contém subpastas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        DialogActionRow(
            onDismiss = onDismiss,
            confirmLabel = if (copy) "Copiar aqui" else "Mover para aqui",
            onConfirm = {
                val message = onConfirm(safeCurrent)
                if (message == null) onDismiss() else error = message
            },
        )
    }
}

@Composable
private fun WorkspaceToolbarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    boxSize: androidx.compose.ui.unit.Dp = IdeUiMetrics.Layout.workspaceToolbarButton,
    iconSize: androidx.compose.ui.unit.Dp = IdeUiMetrics.Icon.toolbar,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(boxSize)
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                RoundedCornerShape(10.dp),
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            modifier = Modifier.size(iconSize),
            tint = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                selected -> MaterialTheme.colorScheme.onSecondaryContainer
                else -> tint
            },
        )
    }
}

@Composable
private fun WorkspaceSidebarHeader(
    selected: Panel,
    onSelect: (Panel) -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.toolWindowHeader).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WorkspaceSidebarTab(IdeIcons.folder, "Ficheiros", selected == Panel.FILES) { onSelect(Panel.FILES) }
        WorkspaceSidebarTab(IdeIcons.search, "Pesquisar", selected == Panel.SEARCH) { onSelect(Panel.SEARCH) }
        WorkspaceSidebarTab(IdeIcons.code, "Estrutura", selected == Panel.STRUCTURE) { onSelect(Panel.STRUCTURE) }
        Spacer(Modifier.weight(1f))
        WorkspaceToolbarButton(
            IdeIcons.close,
            "Fechar sidebar",
            onClick = onClose,
            boxSize = IdeUiMetrics.Layout.compactActionButton,
            iconSize = IdeUiMetrics.Icon.small,
        )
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
            modifier = Modifier.size(IdeUiMetrics.Icon.standard),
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
    onTerminal: () -> Unit,
    onSettings: () -> Unit,
    buildRunning: Boolean,
    buildSucceeded: Boolean,
    buildFailed: Boolean,
) {
    var moreOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val buildStatus = when {
        buildRunning -> IdeColors.Accent
        buildSucceeded -> IdeColors.Success
        buildFailed -> IdeColors.Error
        else -> Color.Transparent
    }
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
            Box(Modifier.fillMaxWidth().height(2.dp).background(buildStatus))
            Box(Modifier.fillMaxWidth().height(6.dp), contentAlignment = Alignment.Center) {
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
                WorkspaceBottomItem(IdeIcons.aiAssistant, "IA", aiOpen, onAi, Modifier.weight(1f))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    WorkspaceBottomItem(IdeIcons.more, "Mais", moreOpen, { moreOpen = true }, Modifier.fillMaxWidth(), statusColor = buildStatus.takeIf { it != Color.Transparent })
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Terminal") },
                            leadingIcon = { Icon(IdeIcons.terminal, contentDescription = null) },
                            onClick = { moreOpen = false; onTerminal() },
                        )
                        DropdownMenuItem(
                            text = { Text("Console de compilação") },
                            leadingIcon = { Icon(IdeIcons.terminal, contentDescription = null) },
                            onClick = { moreOpen = false; onBuild() },
                        )
                        DropdownMenuItem(
                            text = { Text("Configurações") },
                            leadingIcon = { Icon(IdeIcons.settings, contentDescription = null) },
                            onClick = { moreOpen = false; onSettings() },
                        )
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
    busy: Boolean = false,
    statusColor: Color? = null,
) {
    val pillWidth by animateDpAsState(
        targetValue = if (selected) IdeUiMetrics.Layout.workspaceNavPillSelected else IdeUiMetrics.Layout.workspaceNavPillIdle,
        label = "workspaceBottomNavPill",
    )
    Column(
        modifier = modifier.fillMaxHeight().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Box(
            Modifier.width(pillWidth).height(IdeUiMetrics.Layout.workspaceNavPillHeight).background(
                if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                CircleShape,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = description,
                modifier = Modifier.size(IdeUiMetrics.Icon.navigation),
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                busy -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(8.dp),
                    strokeWidth = 1.5.dp,
                    color = IdeColors.Accent,
                )
                statusColor != null -> Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(6.dp)
                        .background(statusColor, RoundedCornerShape(50)),
                )
            }
        }
        Text(
            description,
            fontSize = 10.5.sp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            maxLines = 1,
            softWrap = false,
        )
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
    onModeChange: (NativeWorkspaceFiles.TreeMode) -> Unit,
    onSortChange: (NativeWorkspaceFiles.TreeSort) -> Unit,
    onSetAllExpanded: (Boolean) -> Unit,
    onManageModules: () -> Unit,
    onRevealModule: (File) -> Unit,
) {
    var headerMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }
    var selectedPath by remember(project) { mutableStateOf<String?>(null) }

    val declaredModules = remember(project, state.tree) {
        runCatching {
            BuildWorkspaceLoader.loadFromFile(BuildWorkspaceLoader.fileFor(project)).modules
        }.getOrDefault(emptyList())
    }
    val sourceRoots = remember(project, declaredModules, state.tree) {
        val candidates = listOf(
            "src/java", "src/kotlin", "src/native", "src/cpp", "src/c",
            "src/main/java", "src/main/kotlin", "src/main/cpp", "src/main/c", "src/main/native",
            "src/test/java", "src/test/kotlin", "src/test/cpp", "src/test/c",
            "src/androidTest/java", "src/androidTest/kotlin",
            "app/src/main/java", "app/src/main/kotlin", "app/src/main/cpp", "app/src/main/c",
            "app/src/test/java", "app/src/test/kotlin", "app/src/test/cpp",
            "app/src/androidTest/java", "app/src/androidTest/kotlin",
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
            modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.treeToolbar).padding(start = 10.dp, end = 6.dp),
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
                        if (state.treeMode == NativeWorkspaceFiles.TreeMode.PROJECT) "Project" else "All files",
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
                        viewMenu = false; onModeChange(NativeWorkspaceFiles.TreeMode.PROJECT)
                    })
                    DropdownMenuItem(text = { Text("All files") }, onClick = {
                        viewMenu = false; onModeChange(NativeWorkspaceFiles.TreeMode.ALL_FILES)
                    })
                }
            }
            Spacer(Modifier.weight(1f))
            WorkspaceToolbarButton(IdeIcons.refresh, "Atualizar árvore", onClick = onRefresh, boxSize = IdeUiMetrics.Layout.compactActionButton, iconSize = IdeUiMetrics.Icon.small)
            Box {
                WorkspaceToolbarButton(IdeIcons.more, "Mais ações", onClick = { headerMenu = true }, boxSize = IdeUiMetrics.Layout.compactActionButton, iconSize = IdeUiMetrics.Icon.small)
                DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                    DropdownMenuItem(text = { Text("Novo arquivo na raiz") }, leadingIcon = { Icon(IdeIcons.filePlus, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                        headerMenu = false; onDialog(TreeDialog.NewFile(project))
                    })
                    DropdownMenuItem(text = { Text("Nova pasta na raiz") }, leadingIcon = { Icon(IdeIcons.folderPlus, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                        headerMenu = false; onDialog(TreeDialog.NewFolder(project))
                    })
                    DropdownMenuItem(text = { Text("Módulos e dependências") }, leadingIcon = { Icon(IdeIcons.packageBox, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                        headerMenu = false; onManageModules()
                    })
                    DropdownMenuItem(text = { Text("Atualizar árvore") }, leadingIcon = { Icon(IdeIcons.refresh, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                        headerMenu = false; onRefresh()
                    })
                    DropdownMenuItem(text = { Text("Expandir todas") }, onClick = {
                        headerMenu = false; onSetAllExpanded(true)
                    })
                    DropdownMenuItem(text = { Text("Recolher todas") }, onClick = {
                        headerMenu = false; onSetAllExpanded(false)
                    })
                    DropdownMenuItem(text = { Text(if (state.treeSort == NativeWorkspaceFiles.TreeSort.NAME) "✓ Ordenar por nome" else "Ordenar por nome") }, onClick = {
                        headerMenu = false; onSortChange(NativeWorkspaceFiles.TreeSort.NAME)
                    })
                    DropdownMenuItem(text = { Text(if (state.treeSort == NativeWorkspaceFiles.TreeSort.TYPE) "✓ Ordenar por tipo" else "Ordenar por tipo") }, onClick = {
                        headerMenu = false; onSortChange(NativeWorkspaceFiles.TreeSort.TYPE)
                    })
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)))

        if (declaredModules.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "MÓDULOS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        declaredModules.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    declaredModules.forEach { module ->
                        val moduleDirectory = File(project, module.path)
                        val isSelected = selectedPath == moduleDirectory.absolutePath
                        Surface(
                            modifier = Modifier.clickable {
                                selectedPath = moduleDirectory.absolutePath
                                onRevealModule(moduleDirectory)
                            },
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                            shape = RoundedCornerShape(9.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Text(
                                    module.id,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                                        else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    module.type.yamlValue,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (sourceRoots.isNotEmpty()) {
                    Text(
                        "SOURCE ROOTS",
                        modifier = Modifier.padding(top = 5.dp, bottom = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        sourceRoots.forEach { (relative, _) ->
                            val label = when {
                                relative.endsWith("/java") -> "Java"
                                relative.endsWith("/kotlin") -> "Kotlin"
                                relative.endsWith("/cpp") -> "C++"
                                relative.endsWith("/native") -> "Native"
                                relative.endsWith("/c") -> "C"
                                else -> relative.substringAfterLast('/')
                            }
                            Text(
                                label,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f), RoundedCornerShape(7.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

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
                    val treeGuideColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                    val entryPath = remember(entry.file.absolutePath) {
                        runCatching { entry.file.canonicalFile.toPath() }.getOrNull()
                    }
                    val insideJavaSourceRoot = entryPath != null && javaSourceRootPaths.any { entryPath.startsWith(it) }
                    val insideKotlinSourceRoot = entryPath != null && kotlinSourceRootPaths.any { entryPath.startsWith(it) }
                    val module = entryPath?.toString()?.let(moduleByCanonicalPath::get)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IdeUiMetrics.Layout.fileRowMinimum)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                            .drawBehind {
                                // CodeAssist tree guides: one 1 dp guide per ancestor, aligned with the
                                // 18 dp disclosure slot instead of relying on blank indentation alone.
                                for (level in 0 until entry.depth) {
                                    val x = (13 + level * IdeUiMetrics.Layout.treeIndent.value).dp.toPx()
                                    drawLine(
                                        color = treeGuideColor,
                                        start = Offset(x, 0f),
                                        end = Offset(x, size.height),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                when {
                                    active -> MaterialTheme.colorScheme.secondaryContainer
                                    focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else -> Color.Transparent
                                },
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
                            .padding(start = (6 + entry.depth * IdeUiMetrics.Layout.treeIndent.value).dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.isDirectory) {
                            Box(
                                modifier = Modifier.size(width = IdeUiMetrics.Layout.treeDisclosureSlot, height = 14.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Icon(
                                    IdeIcons.caretRight,
                                    contentDescription = if (expanded) "Recolher pasta" else "Expandir pasta",
                                    modifier = Modifier.size(14.dp).then(if (expanded) Modifier.rotate(90f) else Modifier),
                                    tint = MaterialTheme.colorScheme.outline,
                                )
                            }
                        } else {
                            Spacer(Modifier.width(IdeUiMetrics.Layout.treeDisclosureSlot))
                        }
                        Spacer(Modifier.width(8.dp))
                        when {
                            module != null -> Icon(
                                IdeIcons.app,
                                contentDescription = null,
                                modifier = Modifier.size(IdeUiMetrics.Icon.toolbar),
                                tint = if (module.type.isAndroid) IdeColors.Android else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            entry.isDirectory && entry.displayName != entry.file.name -> Icon(
                                IdeIcons.packageBox,
                                contentDescription = null,
                                modifier = Modifier.size(IdeUiMetrics.Icon.toolbar),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> ProjectTreeIcon(file = entry.file, isDirectory = entry.isDirectory, expanded = expanded)
                        }
                        Text(
                            entry.displayName,
                            modifier = Modifier.weight(1f),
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
                                    DropdownMenuItem(text = { Text("Novo arquivo") }, leadingIcon = { Icon(IdeIcons.filePlus, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                                        menu = false; onDialog(TreeDialog.NewFile(entry.file))
                                    })
                                    DropdownMenuItem(text = { Text("Nova pasta") }, leadingIcon = { Icon(IdeIcons.folderPlus, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                                        menu = false; onDialog(TreeDialog.NewFolder(entry.file))
                                    })
                                    if (insideJavaSourceRoot) {
                                        DropdownMenuItem(text = { Text("Nova classe Java") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".java", "Nova classe Java", "class"))
                                        })
                                        DropdownMenuItem(text = { Text("Nova interface Java") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".java", "Nova interface Java", "interface"))
                                        })
                                        DropdownMenuItem(text = { Text("Novo enum Java") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".java", "Novo enum Java", "enum"))
                                        })
                                    }
                                    if (insideKotlinSourceRoot) {
                                        DropdownMenuItem(text = { Text("Nova classe Kotlin") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".kt", "Nova classe Kotlin", "class"))
                                        })
                                        DropdownMenuItem(text = { Text("Nova data class Kotlin") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".kt", "Nova data class Kotlin", "data-class"))
                                        })
                                        DropdownMenuItem(text = { Text("Novo object Kotlin") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".kt", "Novo object Kotlin", "object"))
                                        })
                                        DropdownMenuItem(text = { Text("Nova interface Kotlin") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".kt", "Nova interface Kotlin", "interface"))
                                        })
                                        DropdownMenuItem(text = { Text("Novo enum Kotlin") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".kt", "Novo enum Kotlin", "enum"))
                                        })
                                    }
                                    if (isAndroidResourceDirectory(project, entry.file)) {
                                        DropdownMenuItem(text = { Text("Novo layout XML") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".xml", "Novo layout XML", "xml-layout", "layout/"))
                                        })
                                        DropdownMenuItem(text = { Text("Novo XML de valores") }, onClick = {
                                            menu = false; onDialog(TreeDialog.NewTypedFile(entry.file, ".xml", "Novo XML de valores", "xml-values", "values/"))
                                        })
                                    }
                                } else {
                                    DropdownMenuItem(text = { Text("Abrir") }, leadingIcon = { Icon(IdeIcons.file, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                                        menu = false; onOpen(entry.file)
                                    })
                                }
                                DropdownMenuItem(text = { Text("Renomear") }, leadingIcon = { Icon(IdeIcons.rename, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                                    menu = false; onDialog(TreeDialog.Rename(entry.file))
                                })
                                DropdownMenuItem(text = { Text("Mover para…") }, leadingIcon = { Icon(IdeIcons.arrowBack, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                                    menu = false; onDialog(TreeDialog.Transfer(entry.file, copy = false))
                                })
                                DropdownMenuItem(text = { Text("Copiar para…") }, leadingIcon = { Icon(IdeIcons.copy, null, Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = {
                                    menu = false; onDialog(TreeDialog.Transfer(entry.file, copy = true))
                                })
                                DropdownMenuItem(text = { Text("Excluir") }, leadingIcon = { Icon(IdeIcons.delete, null, Modifier.size(IdeUiMetrics.Icon.toolbar), tint = MaterialTheme.colorScheme.error) }, onClick = {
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
    entries: List<NativeWorkspaceFiles.Entry>,
    sourceRoots: List<File>,
): List<CompactProjectTreeEntry> {
    if (entries.isEmpty() || sourceRoots.isEmpty()) {
        return entries.map { CompactProjectTreeEntry(it.file, it.depth, it.isDirectory, it.file.name) }
    }
    // Java/Kotlin folders are package roots. C/C++ roots are labelled but never compacted as packages.
    val packageRoots = sourceRoots.filter {
        it.name.equals("java", ignoreCase = true) || it.name.equals("kotlin", ignoreCase = true)
    }
    val roots = packageRoots.mapNotNull { root ->
        runCatching { root.canonicalFile.toPath() }.getOrNull()
    }
    val sourceRootLabels = sourceRoots.mapNotNull { root ->
        val path = runCatching { root.canonicalFile.path }.getOrNull() ?: return@mapNotNull null
        val label = when (root.name.lowercase()) {
            "java" -> "Java Sources"
            "kotlin" -> "Kotlin Sources"
            "cpp" -> "C++ Sources"
            "native" -> "Native Sources"
            "c" -> "C Sources"
            else -> return@mapNotNull null
        }
        path to label
    }.toMap()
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
        return entries.map { entry ->
            val path = runCatching { entry.file.canonicalFile.path }.getOrDefault(entry.file.absolutePath)
            CompactProjectTreeEntry(
                entry.file,
                entry.depth,
                entry.isDirectory,
                sourceRootLabels[path] ?: entry.file.name,
            )
        }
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
            displayName = labels[path] ?: sourceRootLabels[runCatching { entry.file.canonicalFile.path }.getOrDefault(path)] ?: entry.file.name,
        )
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
        Box(Modifier.size(IdeUiMetrics.Icon.toolbar), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (expanded) IdeIcons.folderOpen else IdeIcons.folder,
                contentDescription = null,
                modifier = Modifier.size(IdeUiMetrics.Icon.toolbar),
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
        val name = file.name.lowercase()
        val tint = when {
            name == "androidmanifest.xml" -> IdeColors.Android
            name.endsWith(".java") -> IdeColors.Java
            name.endsWith(".kt") || name.endsWith(".kts") -> IdeColors.Kotlin
            name.endsWith(".cpp") || name.endsWith(".cxx") || name.endsWith(".cc") ||
                name.endsWith(".hpp") || name.endsWith(".hxx") || name.endsWith(".hh") -> IdeColors.Cpp
            name.endsWith(".c") || name.endsWith(".h") -> IdeColors.C
            name.endsWith(".xml") || name.endsWith(".aidl") -> IdeColors.Xml
            name.endsWith(".json") -> IdeColors.Json
            name.endsWith(".gradle") -> IdeColors.Gradle
            name == ".gitignore" || name == ".gitattributes" || name == ".gitmodules" -> IdeColors.Git
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        val badge = when {
            name.endsWith(".java") -> "J"
            name.endsWith(".kt") || name.endsWith(".kts") -> "K"
            name.endsWith(".cpp") || name.endsWith(".cxx") || name.endsWith(".cc") -> "C+"
            name.endsWith(".hpp") || name.endsWith(".hxx") || name.endsWith(".hh") -> "H+"
            name.endsWith(".c") || name.endsWith(".h") -> "C"
            name.endsWith(".xml") || name.endsWith(".aidl") -> "X"
            name.endsWith(".json") -> "{}"
            name.endsWith(".gradle") -> "G"
            else -> null
        }
        if (badge == null) {
            Icon(
                imageVector = IdeIcons.file,
                contentDescription = null,
                modifier = Modifier.size(IdeUiMetrics.Icon.toolbar),
                tint = tint,
            )
        } else {
            Box(
                Modifier.size(IdeUiMetrics.Icon.toolbar)
                    .background(tint.copy(alpha = 0.16f), RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    badge,
                    color = tint,
                    fontSize = if (badge.length > 1) 8.sp else 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    softWrap = false,
                )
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
            OutlinedTextField(
                value = fileQuery,
                onValueChange = { fileQuery = it },
                placeholder = { Text("Nome do arquivo", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().height(44.dp),
            )
            val matches = state.fileIndex.filter { fileQuery.isBlank() || it.name.contains(fileQuery, ignoreCase = true) }.take(100)
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(matches, key = { it.absolutePath }) { file ->
                    Column(modifier = Modifier.fillMaxWidth().clickable { viewModel.openFile(file); onClose() }.padding(vertical = 6.dp, horizontal = 8.dp)) {
                        Text(file.name, style = MaterialTheme.typography.bodyMedium)
                        Text(NativeWorkspaceFiles.relativePath(project, file), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            OutlinedTextField(
                value = state.findQuery,
                onValueChange = viewModel::findInFiles,
                placeholder = { Text("Texto (mínimo 2 letras)", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().height(44.dp),
            )
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(state.findHits) { hit ->
                    Column(modifier = Modifier.fillMaxWidth().clickable { viewModel.openFile(hit.file, hit.line); onClose() }.padding(vertical = 6.dp, horizontal = 8.dp)) {
                        Text("${NativeWorkspaceFiles.relativePath(project, hit.file)}:${hit.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(hit.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private enum class OutlineKind { TYPE, FUNCTION }

private data class OutlineEntry(
    val name: String,
    val kind: OutlineKind,
    val line: Int,
)

private fun parseLocalOutline(source: String): List<OutlineEntry> {
    val typePattern = Regex(
        """^\s*(?:(?:public|private|protected|internal|open|abstract|final|sealed|data|annotation|static|export|default|partial)\s+)*(?:enum\s+class|annotation\s+class|fun\s+interface|class|interface|object|enum|struct|record|union|namespace|typealias)\s+([A-Za-z_$][\w$]*)"""
    )
    val kotlinPattern = Regex(
        """^\s*(?:(?:public|private|protected|internal|open|override|suspend|inline|operator|infix|tailrec|external)\s+)*fun\s+(?:<[^>]+>\s*)?(?:[A-Za-z_$][\w$<>?.]*\.)?([A-Za-z_$][\w$]*)"""
    )
    val scriptPattern = Regex(
        """^\s*(?:(?:export|default|async)\s+)*(?:function\*?|def|fn|func)\s+([A-Za-z_$][\w$]*)"""
    )
    val methodPattern = Regex(
        """^\s*(?:(?:public|private|protected|internal|static|final|abstract|virtual|inline|extern|constexpr|synchronized|native|default|override|async)\s+)*(?:[A-Za-z_$][\w$:<>,.?*\[\]&]*\s+)+([A-Za-z_$][\w$]*)\s*\("""
    )
    val controlWords = setOf("if", "for", "while", "switch", "catch", "when", "return", "throw", "new", "synchronized")
    val result = mutableListOf<OutlineEntry>()
    source.lineSequence().take(10_000).forEachIndexed { index, raw ->
        val line = raw.substringBefore("//").trimEnd()
        val matchType = typePattern.find(line)
        when {
            matchType != null -> result += OutlineEntry(matchType.groupValues[1], OutlineKind.TYPE, index + 1)
            kotlinPattern.find(line) != null -> {
                val name = kotlinPattern.find(line)!!.groupValues[1]
                result += OutlineEntry(name, OutlineKind.FUNCTION, index + 1)
            }
            scriptPattern.find(line) != null -> {
                val name = scriptPattern.find(line)!!.groupValues[1]
                result += OutlineEntry(name, OutlineKind.FUNCTION, index + 1)
            }
            methodPattern.find(line) != null -> {
                val name = methodPattern.find(line)!!.groupValues[1]
                if (name !in controlWords) result += OutlineEntry(name, OutlineKind.FUNCTION, index + 1)
            }
        }
    }
    return result
}

@Composable
private fun StructurePanel(
    handle: EditorHandle,
    state: IdeUiState,
    editRevision: Int,
    onNavigate: () -> Unit,
) {
    val file = state.activeFile
    val source = file?.let { handle.currentText(it.absolutePath) } ?: state.activeText
    val entries = remember(file?.absolutePath, source, editRevision) { parseLocalOutline(source) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.toolWindowHeader).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("ESTRUTURA", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(entries.size.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        when {
            file == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Abra um ficheiro para ver a estrutura.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            entries.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Nenhuma declaração reconhecida neste ficheiro.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(entries, key = { "${it.line}:${it.name}:${it.kind}" }) { entry ->
                    Row(
                        Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.toolWindowHeader)
                            .clickable { handle.goToLine(entry.line); onNavigate() }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (entry.kind == OutlineKind.TYPE) IdeIcons.packageBox else IdeIcons.code,
                            contentDescription = null,
                            modifier = Modifier.size(IdeUiMetrics.Icon.toolbar),
                            tint = if (entry.kind == OutlineKind.TYPE) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            entry.name,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(entry.line.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

private fun findBuildProblemLocation(project: File?, text: String): Pair<File, Int>? {
    project ?: return null
    val root = runCatching { project.canonicalFile.toPath() }.getOrNull() ?: return null
    val pattern = Regex(
        """(?:file://)?((?:[A-Za-z]:)?[/\\A-Za-z0-9_.-]+\.(?:kt|java|kts|cpp|c|h|hpp|xml)):(\d+)(?::\d+)?"""
    )
    for (match in pattern.findAll(text)) {
        val rawPath = match.groupValues[1]
        val line = match.groupValues[2].toIntOrNull() ?: continue
        if (line < 1) continue
        val candidate = runCatching {
            val parsed = File(rawPath)
            (if (parsed.isAbsolute) parsed else File(project, rawPath)).canonicalFile
        }.getOrNull() ?: continue
        val canonical = runCatching { candidate.toPath() }.getOrNull() ?: continue
        if (!canonical.startsWith(root) || !candidate.isFile) continue
        return candidate to line
    }
    return null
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
            WorkspaceToolbarButton(
                IdeIcons.copy,
                "Copiar log",
                enabled = state.buildLogEntries.isNotEmpty(),
                onClick = { copyToClipboard(context, "build log", viewModel.fullBuildLog()) },
                boxSize = IdeUiMetrics.Layout.compactActionButton,
                iconSize = 16.dp,
            )
            if (state.build is BuildPanelState.Done) {
                WorkspaceToolbarButton(
                    IdeIcons.refresh,
                    "Compilar novamente",
                    onClick = { viewModel.build(state.build.variant, false) },
                    boxSize = IdeUiMetrics.Layout.compactActionButton,
                    iconSize = 16.dp,
                )
            }
            WorkspaceToolbarButton(IdeIcons.close, "Fechar painel", onClick = onClose, boxSize = IdeUiMetrics.Layout.compactActionButton, iconSize = IdeUiMetrics.Icon.small)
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
                    2 -> "$title ${state.buildSteps.count { it.status in setOf("UP-TO-DATE", "FROM-CACHE") }} reused · ${state.buildSteps.count { it.status == "INVALIDATED" }} invalidated · ${state.buildSteps.count { it.status == "RECOMPILED" }} compiled"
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
                            val location = remember(state.project, problem.name, problem.detail) {
                                findBuildProblemLocation(
                                    state.project,
                                    listOf(problem.name, problem.detail).joinToString(" "),
                                )
                            }
                            Column(
                                Modifier.fillMaxWidth()
                                    .then(
                                        if (location != null) Modifier.clickable {
                                            viewModel.openFile(location.first, location.second)
                                            onClose()
                                        } else Modifier
                                    )
                                    .padding(vertical = 7.dp, horizontal = 4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("✕", color = IdeColors.Error)
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        problem.name,
                                        modifier = Modifier.weight(1f),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (location != null) {
                                        Text(
                                            "Ln ${location.second}",
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                                if (problem.detail.isNotBlank()) {
                                    Text(
                                        problem.detail,
                                        modifier = Modifier.padding(start = 19.dp, top = 2.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (location != null) {
                                    Text(
                                        "Abrir ficheiro",
                                        modifier = Modifier.padding(start = 19.dp, top = 3.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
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
                    modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.toolWindowHeader),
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
                    WorkspaceToolbarButton(
                        IdeIcons.copy,
                        "Copiar log",
                        onClick = { copyToClipboard(context, "build log", viewModel.fullBuildLog()) },
                        boxSize = 30.dp,
                        iconSize = 15.dp,
                    )
                    WorkspaceToolbarButton(
                        IdeIcons.delete,
                        "Limpar log",
                        onClick = viewModel::clearBuildLogs,
                        boxSize = 30.dp,
                        iconSize = 15.dp,
                    )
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
                                        "SUCCESS", "UP-TO-DATE" -> "✓"
                                        "FROM-CACHE" -> "↻"
                                        "RECOMPILED" -> "●"
                                        "INVALIDATED" -> "↯"
                                        "FAILED" -> "✕"
                                        else -> "◷"
                                    },
                                    color = when (step.status) {
                                        "SUCCESS", "UP-TO-DATE", "FROM-CACHE" -> IdeColors.Success
                                        "RECOMPILED" -> IdeColors.Accent
                                        "INVALIDATED" -> IdeColors.Warning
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
                    WorkspaceToolbarButton(
                        if (state.logcatRunning) IdeIcons.stop else IdeIcons.play,
                        if (state.logcatRunning) "Parar Logcat" else "Iniciar Logcat",
                        onClick = { if (state.logcatRunning) viewModel.stopLogcat() else viewModel.startLogcat() },
                        boxSize = IdeUiMetrics.Layout.compactActionButton,
                        iconSize = 16.dp,
                    )
                    WorkspaceToolbarButton(
                        IdeIcons.copy,
                        "Copiar Logcat",
                        enabled = state.logcatEntries.isNotEmpty(),
                        onClick = { copyToClipboard(context, "logcat", state.logcatEntries.joinToString("\n") { it.message }) },
                        boxSize = IdeUiMetrics.Layout.compactActionButton,
                        iconSize = 16.dp,
                    )
                    WorkspaceToolbarButton(
                        IdeIcons.delete,
                        "Limpar Logcat",
                        onClick = viewModel::clearLogcat,
                        boxSize = IdeUiMetrics.Layout.compactActionButton,
                        iconSize = 16.dp,
                    )
                }
                OutlinedTextField(
                    value = logcatQuery,
                    onValueChange = { logcatQuery = it },
                    modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.toolWindowHeader),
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
