package com.amatchstudio.code.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    var agentCommandsDialogOpen by remember { mutableStateOf(false) }
    var closeConfirmationSessionId by remember { mutableStateOf<String?>(null) }
    var ubuntuInstallDialogOpen by remember { mutableStateOf(false) }
    var ubuntuInstallInProgress by remember { mutableStateOf(false) }
    var ubuntuInstalled by remember { mutableStateOf(false) }
    var ubuntuSessionIds by remember(workspaceKey) { mutableStateOf<Set<String>>(emptySet()) }
    var ubuntuInstallStatus by remember { mutableStateOf("") }
    var ubuntuInstallError by remember { mutableStateOf<String?>(null) }
    val ubuntuInstaller = remember(appContext) { UbuntuAndroidInstaller(appContext) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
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
        ubuntuInstalled = ubuntuInstaller.isInstalled()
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
    val hasOpenUbuntuSession = ubuntuSessionIds.any { id -> sessions.any { it.id == id } }
    val terminalFocusRequester = remember(activeSession?.id) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var terminalImeVisible by remember(activeSession?.id) { mutableStateOf(false) }
    val activeStatusFlow = remember(activeSession?.id) {
        activeSession?.status ?: kotlinx.coroutines.flow.MutableStateFlow(TerminalSessionStatus(running = false))
    }
    val activeStatus by activeStatusFlow.collectAsStateWithLifecycle()
    val modifierState = remember(activeSession?.id) { TerminalModifierState() }
    val projectManifestExists = remember(workspaceKey) { com.amatchstudio.code.projectmodel.ProjectModelLoader.fileFor(File(workspaceKey)).isFile }
    val visibleDirectory = activeStatus.workingDirectory?.takeIf { it.isNotBlank() } ?: workspaceKey

    LaunchedEffect(activeSession?.id) {
        if (activeSession != null) {
            delay(250)
            runCatching { terminalFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    fun closeSession(sessionId: String) {
        ubuntuSessionIds = ubuntuSessionIds - sessionId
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
                if (session != null) {
                    activeSessionId = session.id
                } else startupError = "Limite de sessões atingido."
            }.onFailure { error -> startupError = error.message ?: error.javaClass.simpleName }
            creatingSession = false
        }
    }

    fun openUbuntu() {
        sessions.firstOrNull { it.id in ubuntuSessionIds && it.status.value.running }?.let { existing ->
            activeSessionId = existing.id
            return
        }
        if (creatingSession || sessions.size >= TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE) {
            startupError = "Fecha uma sessão para abrir o Ubuntu numa nova aba."
            return
        }
        creatingSession = true
        startupError = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    ubuntuInstaller.refreshNetworkConfiguration()
                    TerminalSessionRegistry.createSession(appContext, File(workspaceKey)) {
                        latestWorkspaceChanged()
                    }
                }
            }.onSuccess { session ->
                if (session == null) {
                    startupError = "Limite de sessões atingido."
                } else {
                    activeSessionId = session.id
                    ubuntuSessionIds = ubuntuSessionIds + session.id
                    val command = File(appContext.filesDir, "agents/bin/ubuntu").absolutePath
                    val quoted = "'" + command.replace("'", "'\\''") + "'"
                    session.sendControlBytes((quoted + "\n").toByteArray(Charsets.UTF_8))
                }
            }.onFailure { failure -> startupError = failure.message ?: failure.javaClass.simpleName }
            creatingSession = false
        }
    }

    fun installUbuntu() {
        if (ubuntuInstallInProgress) return
        if (hasOpenUbuntuSession) {
            startupError = "Fecha a sessão Ubuntu antes de reparar o ambiente."
            return
        }
        ubuntuInstallInProgress = true
        ubuntuInstallError = null
        ubuntuInstallStatus = "A preparar Ubuntu 24.04…"
        scope.launch {
            runCatching {
                ubuntuInstaller.install { progress ->
                    mainHandler.post { ubuntuInstallStatus = progress }
                }
            }.onSuccess { result ->
                ubuntuInstalled = true
                ubuntuInstallStatus = "Ubuntu ${result.ubuntuVersion} preparado. Os agentes ficam para instalares."
                openUbuntu()
            }.onFailure { failure ->
                ubuntuInstallError = failure.message ?: failure.javaClass.simpleName
                ubuntuInstallStatus = ""
            }
            ubuntuInstallInProgress = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(13.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 11.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            ) {
                Icon(IdeIcons.terminal, contentDescription = null, modifier = Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("TERMINAL", style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
                        Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            if (activeSession?.id?.let(ubuntuSessionIds::contains) == true) "bash" else "sh",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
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
                        creatingSession -> "A ABRIR"
                        activeStatus.running -> "ONLINE"
                        activeStatus.exitCode != null -> "EXIT ${activeStatus.exitCode}"
                        activeStatus.error != null -> "ERRO"
                        activeSession == null -> "A PREPARAR"
                        else -> "PARADA"
                    },
                    color = when {
                        activeStatus.error != null -> MaterialTheme.colorScheme.error
                        activeStatus.running -> Color(0xFF69C28B)
                        activeStatus.exitCode == 0 -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (creatingSession || ubuntuInstallInProgress) {
                    Spacer(Modifier.width(6.dp))
                    CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                }
                TerminalToolbarButton(
                    icon = IdeIcons.keyboard,
                    description = if (terminalImeVisible) "Ocultar teclado" else "Mostrar teclado",
                    enabled = activeSession != null,
                    onClick = {
                        if (terminalImeVisible) {
                            keyboardController?.hide()
                        } else {
                            runCatching { terminalFocusRequester.requestFocus() }
                            keyboardController?.show()
                        }
                    },
                )
                TerminalToolbarButton(
                    icon = IdeIcons.delete,
                    description = "Limpar terminal",
                    enabled = activeSession != null,
                    onClick = { activeSession?.emulator?.clearScreen() },
                )
                TerminalToolbarButton(
                    icon = IdeIcons.stop,
                    description = "Interromper processo (Ctrl+C)",
                    enabled = activeSession != null && activeStatus.running,
                    onClick = { activeSession?.interrupt() },
                )
                Box {
                    TerminalToolbarButton(
                        icon = IdeIcons.more,
                        description = "Mais ações do terminal",
                        onClick = { actionsExpanded = true },
                    )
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
                        text = { Text(if (ubuntuInstalled) "Reparar ambiente Ubuntu" else "Preparar Ubuntu 24.04") },
                        onClick = {
                            actionsExpanded = false
                            ubuntuInstallDialogOpen = true
                        },
                        enabled = !ubuntuInstallInProgress,
                    )
                    DropdownMenuItem(
                        text = { Text("Comandos para agentes CLI") },
                        onClick = { actionsExpanded = false; agentCommandsDialogOpen = true },
                    )
                    if (ubuntuInstalled) {
                        DropdownMenuItem(
                            text = { Text("Abrir Ubuntu numa nova aba") },
                            onClick = { actionsExpanded = false; openUbuntu() },
                            enabled = !creatingSession && sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE,
                        )
                    }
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
        }

        if (ubuntuInstallStatus.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ubuntuInstallInProgress) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(ubuntuInstallStatus, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        ubuntuInstallError?.let { error ->
            Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(9.dp)) {
                Text(error, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(9.dp))
            }
        }

        val activeSessionIsUbuntu = activeSession?.id?.let(ubuntuSessionIds::contains) == true
        if (activeSession != null && !activeSessionIsUbuntu) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Shell Android (sh): apt só funciona no Ubuntu preparado pelo menu.",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    TextButton(
                        onClick = { if (ubuntuInstalled) openUbuntu() else ubuntuInstallDialogOpen = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(if (ubuntuInstalled) "Abrir Ubuntu" else "Preparar")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sessions.forEachIndexed { index, session ->
                TerminalCompactChip(
                    label = (if (session.id in ubuntuSessionIds) "Ubuntu" else "sh") + " ${index + 1}",
                    selected = session.id == activeSession?.id,
                    onClick = { activeSessionId = session.id },
                    monospace = true,
                )
            }
            TerminalToolbarButton(
                icon = IdeIcons.add,
                description = "Nova sessão",
                onClick = { createNewSession() },
                enabled = !creatingSession && sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE,
            )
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
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF252A32)),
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
                    focusRequester = terminalFocusRequester,
                    onImeVisibilityChanged = { terminalImeVisible = it },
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
                TerminalCompactChip("CTRL", modifierState.ctrlActive, modifierState::toggleCtrl)
                TerminalCompactChip("ALT", modifierState.altActive, modifierState::toggleAlt)
                TerminalCompactChip("SHIFT", modifierState.shiftActive, modifierState::toggleShift)
                selectedShortcutIds.mapNotNull { id -> terminalQuickKeys.firstOrNull { it.id == id } }.forEach { key ->
                    TerminalCompactChip(
                        label = key.label,
                        selected = false,
                        onClick = { activeSession.sendControlBytes(key.bytes) },
                        enabled = activeStatus.running,
                        monospace = true,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TerminalSessionBadge(label = "PTY", color = if (activeStatus.running) Color(0xFF69C28B) else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(7.dp))
            Text("UTF-8", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text("xterm-256color", style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!activeStatus.running && activeStatus.exitCode != null) {
                Spacer(Modifier.width(8.dp))
                Text("EXIT ${activeStatus.exitCode}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

    if (ubuntuInstallDialogOpen) {
        AlertDialog(
            onDismissRequest = { if (!ubuntuInstallInProgress) ubuntuInstallDialogOpen = false },
            title = { Text(if (ubuntuInstalled) "Reparar Ubuntu" else "Preparar Ubuntu 24.04") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (ubuntuInstalled) {
                            if (hasOpenUbuntuSession) {
                                "Fecha primeiro a sessão Ubuntu aberta. A reparação atualiza os ficheiros do runtime."
                            } else {
                                "Repara o acesso ao Ubuntu privado. A raiz e os pacotes que instalaste ficam preservados."
                            }
                        } else {
                            "Prepara Ubuntu 24.04 LTS ARM64 sem root no terminal desta app. Os agentes CLI não são instalados automaticamente; escolhes os comandos e instalas os que quiseres."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "A raiz Ubuntu oficial tem cerca de 29 MB comprimidos. Usa agent-setup dentro do Ubuntu para ver a lista completa de comandos.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { ubuntuInstallDialogOpen = false; installUbuntu() },
                    enabled = !ubuntuInstallInProgress && !hasOpenUbuntuSession,
                ) { Text(if (ubuntuInstalled) "Reparar" else "Preparar") }
            },
            dismissButton = {
                TextButton(onClick = { ubuntuInstallDialogOpen = false }, enabled = !ubuntuInstallInProgress) {
                    Text("Cancelar")
                }
            },
        )
    }

    if (agentCommandsDialogOpen) {
        AgentCliCommandsDialog(onDismiss = { agentCommandsDialogOpen = false })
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
internal fun TerminalCompactChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    monospace: Boolean = false,
) {
    Surface(
        modifier = Modifier.height(29.dp).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
        },
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Box(Modifier.padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = if (monospace) FontFamily.Monospace else MaterialTheme.typography.labelSmall.fontFamily),
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TerminalToolbarButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier.size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .background(if (enabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f) else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            modifier = Modifier.size(17.dp),
            tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
        )
    }
}

private data class AgentCliInstallCommand(val name: String, val command: String)

private val agentCliInstallCommands = listOf(
    AgentCliInstallCommand("Pacotes base", "apt update && apt install -y ca-certificates curl git python3 python3-pip"),
    AgentCliInstallCommand("Node.js 22 (para CLIs npm)", "curl -fsSL https://deb.nodesource.com/setup_22.x | bash -\napt install -y nodejs"),
    AgentCliInstallCommand("OpenCode", "curl -fsSL https://opencode.ai/v2/install | bash\nopencode --version"),
    AgentCliInstallCommand("Meta Muse Code", "curl -fsSL https://dev.meta.ai/install.sh | bash\nmuse --version"),
    AgentCliInstallCommand("OpenAI Codex CLI", "npm install -g @openai/codex@latest\ncodex --version"),
    AgentCliInstallCommand("Claude Code", "curl -fsSL https://claude.ai/install.sh | bash\nclaude --version"),
    AgentCliInstallCommand("Qwen Code", "curl -fsSL https://qwen-code-assets.oss-cn-hangzhou.aliyuncs.com/installation/install-qwen-standalone.sh | bash\nqwen --version"),
    AgentCliInstallCommand("Google Antigravity CLI", "curl -fsSL https://antigravity.google/cli/install.sh | bash\nagy --version"),
    AgentCliInstallCommand("Kiro CLI", "curl -fsSL https://cli.kiro.dev/install | bash\nkiro-cli --version"),
    AgentCliInstallCommand("Goose CLI", "curl -fsSL https://github.com/aaif-goose/goose/releases/download/stable/download_cli.sh | bash\ngoose --version"),
    AgentCliInstallCommand("Aider", "curl -LsSf https://aider.chat/install.sh | sh\naider --version"),
    AgentCliInstallCommand("Gemini CLI (API key/Enterprise)", "npm install -g @google/gemini-cli\ngemini --version"),
)

@Composable
private fun AgentCliCommandsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    var copiedCommand by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Comandos para agentes CLI") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 490.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text("Prepara o Ubuntu primeiro. Instala Node.js 22 antes dos comandos npm. Abre a aba Ubuntu e executa apenas os agentes que quiseres. O Gemini CLI exige API key ou acesso Enterprise; para contas individuais, usa Antigravity CLI. Também podes escrever agent-setup no terminal Ubuntu.", style = MaterialTheme.typography.bodySmall)
                agentCliInstallCommands.forEach { item ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(9.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.name, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = {
                                        clipboard?.setPrimaryClip(ClipData.newPlainText(item.name, item.command))
                                        copiedCommand = item.name
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) { Text(if (copiedCommand == item.name) "Copiado" else "Copiar") }
                            }
                            Text(item.command, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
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
