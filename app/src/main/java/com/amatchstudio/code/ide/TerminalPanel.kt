package com.amatchstudio.code.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal

private data class TerminalQuickKey(val id: String, val label: String, val bytes: ByteArray)

private val terminalQuickKeys = listOf(
    TerminalQuickKey("esc", "ESC", byteArrayOf(27)),
    TerminalQuickKey("tab", "TAB", byteArrayOf(9)),
    TerminalQuickKey("up", "↑", "\u001B[A".toByteArray()),
    TerminalQuickKey("down", "↓", "\u001B[B".toByteArray()),
    TerminalQuickKey("left", "←", "\u001B[D".toByteArray()),
    TerminalQuickKey("right", "→", "\u001B[C".toByteArray()),
    TerminalQuickKey("home", "HOME", "\u001B[H".toByteArray()),
    TerminalQuickKey("end", "END", "\u001B[F".toByteArray()),
    TerminalQuickKey("pgup", "PGUP", "\u001B[5~".toByteArray()),
    TerminalQuickKey("pgdn", "PGDN", "\u001B[6~".toByteArray()),
    TerminalQuickKey("delete", "DEL", "\u001B[3~".toByteArray()),
    TerminalQuickKey("ctrl_d", "CTRL+D", byteArrayOf(4)),
    TerminalQuickKey("ctrl_z", "CTRL+Z", byteArrayOf(26)),
    TerminalQuickKey("ctrl_l", "CTRL+L", byteArrayOf(12)),
    TerminalQuickKey("f1", "F1", "\u001BOP".toByteArray()),
    TerminalQuickKey("f2", "F2", "\u001BOQ".toByteArray()),
    TerminalQuickKey("f3", "F3", "\u001BOR".toByteArray()),
    TerminalQuickKey("f4", "F4", "\u001BOS".toByteArray()),
)

private val defaultTerminalQuickKeyIds = listOf("esc", "tab", "up", "down", "left", "right")
private const val TERMINAL_SHORTCUTS_PREFS = "terminal_shortcuts"
private const val TERMINAL_SHORTCUTS_KEY = "favorites"
private const val MAX_TERMINAL_QUICK_KEYS = 8

@Composable
internal fun TerminalPanel(
    projectRoot: File,
    onClose: () -> Unit,
    onOpenProject: ((File) -> Unit)? = null,
    onCommandFinished: () -> Unit = {},
) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val workspaceKey = remember(projectRoot.absolutePath) {
        runCatching { projectRoot.canonicalPath }.getOrDefault(projectRoot.absolutePath)
    }
    val sessionsFlow = remember(workspaceKey) { TerminalSessionRegistry.observe(File(workspaceKey)) }
    val sessions by sessionsFlow.collectAsStateWithLifecycle()
    val latestWorkspaceChanged by rememberUpdatedState(onCommandFinished)
    var activeSessionId by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var startupError by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var creatingSession by remember { mutableStateOf(false) }
    var actionsExpanded by remember { mutableStateOf(false) }
    var shortcutDialogOpen by remember { mutableStateOf(false) }
    var closeConfirmationSessionId by remember { mutableStateOf<String?>(null) }
    val shortcutPreferences = remember(appContext) {
        appContext.getSharedPreferences(TERMINAL_SHORTCUTS_PREFS, android.content.Context.MODE_PRIVATE)
    }
    var selectedShortcutIds by remember(appContext) {
        val validIds = terminalQuickKeys.map { it.id }.toSet()
        val saved = shortcutPreferences.getString(TERMINAL_SHORTCUTS_KEY, null)
            ?.split(',')
            ?.filter { it in validIds }
            ?.distinct()
            ?.take(MAX_TERMINAL_QUICK_KEYS)
        mutableStateOf(saved?.takeIf { it.isNotEmpty() } ?: defaultTerminalQuickKeyIds)
    }
    var pendingShortcutIds by remember { mutableStateOf(selectedShortcutIds) }

    LaunchedEffect(workspaceKey) {
        startupError = null
        runCatching {
            withContext(Dispatchers.IO) {
                TerminalSessionRegistry.ensureDefault(appContext, File(workspaceKey)) {
                    latestWorkspaceChanged()
                }
            }
        }.onFailure { error -> startupError = error.message ?: error.javaClass.simpleName }
    }

    LaunchedEffect(sessions, activeSessionId) {
        if (sessions.isNotEmpty() && sessions.none { it.id == activeSessionId }) {
            activeSessionId = sessions.first().id
        }
    }

    val activeSession = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()
    val activeStatusFlow = remember(activeSession?.id) {
        activeSession?.status ?: kotlinx.coroutines.flow.MutableStateFlow(TerminalSessionStatus(running = false))
    }
    val activeStatus by activeStatusFlow.collectAsStateWithLifecycle()
    val modifierState = remember(activeSession?.id) { TerminalModifierState() }
    val projectManifestExists = remember(workspaceKey) { com.amatchstudio.code.projectmodel.ProjectModelLoader.fileFor(File(workspaceKey)).isFile }
    val visibleDirectory = activeStatus.workingDirectory?.takeIf { it.isNotBlank() } ?: workspaceKey

    fun closeSession(sessionId: String) {
        scope.launch { TerminalSessionRegistry.closeSession(File(workspaceKey), sessionId) }
    }

    fun createNewSession() {
        if (creatingSession || sessions.size >= TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE) return
        creatingSession = true
        startupError = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    TerminalSessionRegistry.createSession(appContext, File(workspaceKey)) {
                        latestWorkspaceChanged()
                    }
                }
            }.onSuccess { session ->
                if (session != null) activeSessionId = session.id else startupError = "Limite de sessões atingido."
            }.onFailure { error -> startupError = error.message ?: error.javaClass.simpleName }
            creatingSession = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(IdeIcons.terminal, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text("Terminal", style = MaterialTheme.typography.titleSmall)
                Text(
                    visibleDirectory,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            TerminalSessionBadge(
                label = when {
                    creatingSession -> "A abrir"
                    activeStatus.running -> "Pronta"
                    activeStatus.exitCode != null -> "Exit ${activeStatus.exitCode}"
                    activeStatus.error != null -> "Erro"
                    activeSession == null -> "A preparar"
                    else -> "Terminada"
                },
                color = when {
                    activeStatus.error != null -> MaterialTheme.colorScheme.error
                    activeStatus.running -> MaterialTheme.colorScheme.primary
                    activeStatus.exitCode == 0 -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (creatingSession) {
                Spacer(Modifier.width(7.dp))
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
            IconButton(
                onClick = { activeSession?.emulator?.clearScreen() },
                enabled = activeSession != null,
                modifier = Modifier.size(42.dp),
            ) {
                Icon(IdeIcons.delete, contentDescription = "Limpar terminal")
            }
            IconButton(onClick = { activeSession?.interrupt() }, enabled = activeSession != null && activeStatus.running, modifier = Modifier.size(42.dp)) {
                Icon(IdeIcons.stop, contentDescription = "Interromper processo (Ctrl+C)")
            }
            Box {
                IconButton(onClick = { actionsExpanded = true }, modifier = Modifier.size(42.dp)) {
                    Icon(IdeIcons.more, contentDescription = "Mais ações do terminal")
                }
                DropdownMenu(expanded = actionsExpanded, onDismissRequest = { actionsExpanded = false }) {
                    if (onOpenProject != null) {
                        DropdownMenuItem(
                            text = { Text("Abrir projeto") },
                            onClick = {
                                actionsExpanded = false
                                if (projectManifestExists) onOpenProject.invoke(File(workspaceKey))
                            },
                            enabled = projectManifestExists,
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Configurar teclas rápidas") },
                        onClick = {
                            actionsExpanded = false
                            pendingShortcutIds = selectedShortcutIds
                            shortcutDialogOpen = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Fechar sessão") },
                        onClick = {
                            actionsExpanded = false
                            val closingId = activeSession?.id ?: return@DropdownMenuItem
                            if (activeStatus.running) closeConfirmationSessionId = closingId
                            else closeSession(closingId)
                        },
                        enabled = activeSession != null,
                    )
                    DropdownMenuItem(
                        text = { Text("Fechar painel") },
                        onClick = { actionsExpanded = false; onClose() },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sessions.forEachIndexed { index, session ->
                FilterChip(
                    selected = session.id == activeSession?.id,
                    onClick = { activeSessionId = session.id },
                    label = { Text("Shell ${index + 1}", style = MaterialTheme.typography.labelSmall) },
                )
            }
            IconButton(
                onClick = { createNewSession() },
                enabled = !creatingSession && sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(IdeIcons.add, contentDescription = "Nova sessão")
            }
        }

        val visibleError = activeStatus.error ?: startupError
        if (visibleError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    visibleError,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }

        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            color = Color(0xFF0B0D10),
            shape = MaterialTheme.shapes.medium,
        ) {
            when {
                activeSession != null -> Terminal(
                    terminalEmulator = activeSession.emulator,
                    modifier = Modifier.fillMaxSize(),
                    initialFontSize = 12.sp,
                    minFontSize = 7.sp,
                    maxFontSize = 22.sp,
                    backgroundColor = Color(0xFF0B0D10),
                    foregroundColor = Color(0xFFE1E7EF),
                    keyboardEnabled = true,
                    showSoftKeyboard = true,
                    modifierManager = modifierState,
                )
                startupError != null -> Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Não foi possível iniciar o terminal.", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        Text(startupError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = {
                            scope.launch {
                                startupError = null
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        TerminalSessionRegistry.ensureDefault(appContext, File(workspaceKey)) { latestWorkspaceChanged() }
                                    }
                                }.onFailure { startupError = it.message ?: it.javaClass.simpleName }
                            }
                        }) { Text("Tentar novamente") }
                    }
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        if (activeSession != null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(selected = modifierState.ctrlActive, onClick = modifierState::toggleCtrl, label = { Text("CTRL") })
                FilterChip(selected = modifierState.altActive, onClick = modifierState::toggleAlt, label = { Text("ALT") })
                FilterChip(selected = modifierState.shiftActive, onClick = modifierState::toggleShift, label = { Text("SHIFT") })
                selectedShortcutIds.mapNotNull { id -> terminalQuickKeys.firstOrNull { it.id == id } }.forEach { key ->
                    OutlinedButton(
                        onClick = { activeSession.sendControlBytes(key.bytes) },
                        enabled = activeStatus.running,
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(key.label, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (activeStatus.running) "Shell pronta para comandos  ·  xterm-256color" else "PTY  ·  xterm-256color",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            if (!activeStatus.running && activeStatus.exitCode != null) {
                Text("Exit ${activeStatus.exitCode}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    closeConfirmationSessionId?.let { closingId ->
        AlertDialog(
            onDismissRequest = { closeConfirmationSessionId = null },
            title = { Text("Fechar sessão em execução?") },
            text = { Text("A shell e os processos dessa sessão serão encerrados.") },
            confirmButton = {
                TextButton(onClick = {
                    closeConfirmationSessionId = null
                    closeSession(closingId)
                }) { Text("Fechar sessão") }
            },
            dismissButton = { TextButton(onClick = { closeConfirmationSessionId = null }) { Text("Continuar") } },
        )
    }

    if (shortcutDialogOpen) {
        AlertDialog(
            onDismissRequest = { shortcutDialogOpen = false },
            title = { Text("Teclas rápidas") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("Escolha até $MAX_TERMINAL_QUICK_KEYS atalhos para a barra. CTRL+C continua no botão de interrupção.", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    terminalQuickKeys.forEach { key ->
                        val checked = key.id in pendingShortcutIds
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Checkbox(
                                checked = checked,
                                enabled = checked || pendingShortcutIds.size < MAX_TERMINAL_QUICK_KEYS,
                                onCheckedChange = { selected ->
                                    pendingShortcutIds = if (selected) pendingShortcutIds + key.id
                                    else pendingShortcutIds - key.id
                                },
                            )
                            Text(key.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (pendingShortcutIds.isNotEmpty()) {
                            selectedShortcutIds = pendingShortcutIds.distinct().take(MAX_TERMINAL_QUICK_KEYS)
                            shortcutPreferences.edit().putString(TERMINAL_SHORTCUTS_KEY, selectedShortcutIds.joinToString(",")).apply()
                        }
                        shortcutDialogOpen = false
                    },
                ) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { shortcutDialogOpen = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun TerminalSessionBadge(label: String, color: Color) {
    Surface(color = color.copy(alpha = 0.12f), shape = CircleShape) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
            Text(label, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}
