package com.amatchstudio.code.ide

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal

private data class TerminalQuickKey(
    val id: String,
    val label: String,
    val bytes: ByteArray,
)

private val terminalQuickKeys = listOf(
    TerminalQuickKey("esc", "ESC", byteArrayOf(27)),
    TerminalQuickKey("tab", "TAB", byteArrayOf(9)),
    TerminalQuickKey("ctrl_c", "CTRL+C", byteArrayOf(3)),
    TerminalQuickKey("ctrl_d", "CTRL+D", byteArrayOf(4)),
    TerminalQuickKey("ctrl_z", "CTRL+Z", byteArrayOf(26)),
    TerminalQuickKey("ctrl_l", "CTRL+L", byteArrayOf(12)),
    TerminalQuickKey("ctrl_r", "CTRL+R", byteArrayOf(18)),
    TerminalQuickKey("up", "↑", "\u001B[A".toByteArray()),
    TerminalQuickKey("down", "↓", "\u001B[B".toByteArray()),
    TerminalQuickKey("left", "←", "\u001B[D".toByteArray()),
    TerminalQuickKey("right", "→", "\u001B[C".toByteArray()),
    TerminalQuickKey("home", "HOME", "\u001B[H".toByteArray()),
    TerminalQuickKey("end", "END", "\u001B[F".toByteArray()),
    TerminalQuickKey("pgup", "PGUP", "\u001B[5~".toByteArray()),
    TerminalQuickKey("pgdn", "PGDN", "\u001B[6~".toByteArray()),
    TerminalQuickKey("delete", "DEL", "\u001B[3~".toByteArray()),
)

@Composable
internal fun TerminalPanel(
    projectRoot: File,
    onClose: () -> Unit,
    onOpenProject: ((File) -> Unit)? = null,
    onCommandFinished: () -> Unit = {},
) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val workspaceKey = remember(projectRoot.absolutePath) {
        runCatching { projectRoot.canonicalPath }.getOrDefault(projectRoot.absolutePath)
    }
    val sessionsFlow = remember(workspaceKey) {
        TerminalSessionRegistry.observe(File(workspaceKey))
    }
    val sessions by sessionsFlow.collectAsStateWithLifecycle()
    val latestWorkspaceChanged by rememberUpdatedState(onCommandFinished)
    val installer = remember(appContext) { UbuntuAndroidInstaller(appContext) }

    var activeSessionId by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var splitSessionId by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var startupError by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var creatingSession by remember { mutableStateOf(false) }
    var newSessionMenu by remember { mutableStateOf(false) }
    var actionsMenu by remember { mutableStateOf(false) }
    var ubuntuInstalled by remember { mutableStateOf(false) }
    var ubuntuDialog by remember { mutableStateOf(false) }
    var ubuntuInstalling by remember { mutableStateOf(false) }
    var ubuntuProgress by remember { mutableStateOf("") }
    var ubuntuError by remember { mutableStateOf<String?>(null) }
    var renameSessionId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var closeSessionId by remember { mutableStateOf<String?>(null) }
    var agentManagerOpen by remember { mutableStateOf(false) }
    var pendingAgentInstall by remember { mutableStateOf<AgentCliDefinition?>(null) }
    var pendingRuntimeAction by remember { mutableStateOf<TerminalRuntimeAction?>(null) }
    var terminalImeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(workspaceKey) {
        startupError = null
        ubuntuInstalled = withContext(Dispatchers.IO) { installer.isInstalled() }
        if (ubuntuInstalled) {
            runCatching {
                withContext(Dispatchers.IO) {
                    TerminalSessionRegistry.ensureDefault(
                        appContext,
                        File(workspaceKey),
                        onCommandSubmitted = { latestWorkspaceChanged() },
                        profile = TerminalProfileKind.UBUNTU_USERLAND,
                    )
                }
            }.onFailure { error ->
                startupError = error.message ?: error.javaClass.simpleName
            }
        }
    }

    LaunchedEffect(sessions, activeSessionId, splitSessionId) {
        if (sessions.isNotEmpty() &&
            (activeSessionId == null || sessions.none { it.id == activeSessionId })
        ) {
            activeSessionId = sessions.firstOrNull {
                it.profile == TerminalProfileKind.UBUNTU_USERLAND
            }?.id ?: sessions.first().id
        }
        if (sessions.none { it.id == splitSessionId }) splitSessionId = null
        if (splitSessionId != null && splitSessionId == activeSessionId) {
            splitSessionId = sessions.firstOrNull { it.id != activeSessionId }?.id
        }
    }

    val activeSession = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()
    val splitSession = sessions.firstOrNull { it.id == splitSessionId && it.id != activeSession?.id }
    val statusFlow = remember(activeSession?.id) {
        activeSession?.status
            ?: kotlinx.coroutines.flow.MutableStateFlow(TerminalSessionStatus(running = false))
    }
    val activeStatus by statusFlow.collectAsStateWithLifecycle()
    val activeModifiers = remember(activeSession?.id) { TerminalModifierState() }
    val splitModifiers = remember(splitSession?.id) { TerminalModifierState() }
    val activeFocusRequester = remember(activeSession?.id) { FocusRequester() }
    val splitFocusRequester = remember(splitSession?.id) { FocusRequester() }
    val projectManifestExists = remember(workspaceKey) {
        com.amatchstudio.code.projectmodel.ProjectModelLoader.fileFor(File(workspaceKey)).isFile
    }
    val visibleDirectory = activeStatus.workingDirectory?.takeIf { it.isNotBlank() } ?: workspaceKey
    val ubuntuSessionReady = activeSession?.let {
        it.profile == TerminalProfileKind.UBUNTU_USERLAND && activeStatus.running
    } == true

    LaunchedEffect(activeSession?.id) {
        if (activeSession != null) {
            delay(250)
            runCatching { activeFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    fun createSession(profile: TerminalProfileKind, useAsSplit: Boolean = false) {
        if (creatingSession || sessions.size >= TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE) return
        if (profile == TerminalProfileKind.UBUNTU_USERLAND && !ubuntuInstalled) {
            ubuntuDialog = true
            return
        }
        creatingSession = true
        startupError = null
        scope.launch {
            try {
                val session = withContext(Dispatchers.IO) {
                    TerminalSessionRegistry.createSession(
                        context = appContext,
                        workspace = File(workspaceKey),
                        onCommandSubmitted = { latestWorkspaceChanged() },
                        profile = profile,
                    )
                }
                if (session == null) {
                    startupError = "Limite de sessões atingido."
                } else if (useAsSplit) {
                    // Keep the currently focused pane and attach the new session as the second pane.
                    splitSessionId = session.id
                } else {
                    activeSessionId = session.id
                }
            } catch (error: Exception) {
                startupError = error.message ?: error.javaClass.simpleName
            } finally {
                creatingSession = false
            }
        }
    }

    fun closeSession(sessionId: String) {
        scope.launch {
            runCatching {
                TerminalSessionRegistry.closeSession(File(workspaceKey), sessionId)
            }.onFailure { error ->
                startupError = error.message ?: error.javaClass.simpleName
            }
        }
        if (splitSessionId == sessionId) splitSessionId = null
    }

    fun toggleSplit() {
        val active = activeSession ?: return
        if (splitSession != null) {
            splitSessionId = null
            return
        }
        val other = sessions.firstOrNull { it.id != active.id }
        if (other != null) {
            splitSessionId = other.id
        } else {
            createSession(active.profile, useAsSplit = true)
        }
    }

    fun installUbuntu() {
        if (ubuntuInstalling) return
        ubuntuInstalling = true
        ubuntuError = null
        ubuntuProgress = "A preparar o ambiente Ubuntu ARM64…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    installer.refreshNetworkConfiguration()
                    installer.install { progress ->
                        mainHandler.post { ubuntuProgress = progress }
                    }
                }
                ubuntuInstalled = true
                ubuntuProgress = "Ubuntu " + result.ubuntuVersion + " preparado."
                ubuntuDialog = false
                createSession(TerminalProfileKind.UBUNTU_USERLAND)
            } catch (error: Exception) {
                ubuntuError = error.message ?: error.javaClass.simpleName
                ubuntuProgress = ""
            } finally {
                ubuntuInstalling = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                IdeIcons.terminal,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "TERMINAL",
                    style = MaterialTheme.typography.labelMedium.copy(
                        letterSpacing = 0.9.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Text(
                    activeSession?.profile?.label ?: "A iniciar shell",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            TerminalToolbarButton(
                icon = IdeIcons.keyboard,
                description = if (terminalImeVisible) "Teclado" else "Mostrar teclado",
                enabled = activeSession != null,
                onClick = {
                    if (terminalImeVisible) {
                        keyboardController?.hide()
                    } else {
                        runCatching { activeFocusRequester.requestFocus() }
                        keyboardController?.show()
                    }
                },
            )
            TerminalToolbarButton(
                icon = IdeIcons.stop,
                description = "Interromper processo",
                enabled = activeStatus.running && activeSession != null,
                onClick = { activeSession?.interrupt() },
            )
            TerminalToolbarButton(
                icon = IdeIcons.delete,
                description = "Limpar ecrã",
                enabled = activeSession != null,
                onClick = { activeSession?.emulator?.clearScreen() },
            )
            Box {
                TerminalToolbarButton(
                    icon = IdeIcons.add,
                    description = "Novo terminal",
                    onClick = { newSessionMenu = true },
                    enabled = !creatingSession &&
                        sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE,
                )
                DropdownMenu(
                    expanded = newSessionMenu,
                    onDismissRequest = { newSessionMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Android Shell · sh") },
                        onClick = {
                            newSessionMenu = false
                            createSession(TerminalProfileKind.ANDROID_SHELL)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Ubuntu 24.04 · Bash") },
                        enabled = ubuntuInstalled,
                        onClick = {
                            newSessionMenu = false
                            createSession(TerminalProfileKind.UBUNTU_USERLAND)
                        },
                    )
                    if (!ubuntuInstalled) {
                        DropdownMenuItem(
                            text = { Text("Preparar Ubuntu 24.04…") },
                            onClick = {
                                newSessionMenu = false
                                ubuntuDialog = true
                            },
                        )
                    }
                }
            }
            Box {
                TerminalToolbarButton(
                    icon = IdeIcons.more,
                    description = "Mais ações",
                    onClick = { actionsMenu = true },
                )
                DropdownMenu(
                    expanded = actionsMenu,
                    onDismissRequest = { actionsMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Renomear sessão") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeSession?.let {
                                renameSessionId = it.id
                                renameValue = it.title
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (ubuntuInstalled) "Reparar Ubuntu" else "Instalar Ubuntu 24.04") },
                        enabled = !ubuntuInstalling,
                        onClick = {
                            actionsMenu = false
                            ubuntuDialog = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Pesquisar histórico · Ctrl+R") },
                        enabled = activeStatus.running && activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeSession?.sendControlBytes(byteArrayOf(18))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Gestor de agentes CLI") },
                        onClick = {
                            actionsMenu = false
                            agentManagerOpen = true
                        },
                    )
                    if (onOpenProject != null) {
                        DropdownMenuItem(
                            text = { Text("Abrir pasta como projeto") },
                            enabled = projectManifestExists,
                            onClick = {
                                actionsMenu = false
                                if (projectManifestExists) onOpenProject.invoke(File(workspaceKey))
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (splitSession == null) "Dividir terminal" else "Fechar divisão") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            toggleSplit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Fechar sessão") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeSession?.let {
                                if (it.status.value.running) closeSessionId = it.id else closeSession(it.id)
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Fechar painel") },
                        onClick = {
                            actionsMenu = false
                            onClose()
                        },
                    )
                }
            }
            if (creatingSession || ubuntuInstalling) {
                CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sessions.forEach { session ->
                val selected = session.id == activeSession?.id || session.id == splitSession?.id
                Surface(
                    modifier = Modifier.height(32.dp).clickable { activeSessionId = session.id },
                    color = if (session.id == activeSession?.id) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 9.dp, end = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier.size(6.dp).background(
                                if (session.status.value.running) Color(0xFF64B887)
                                else MaterialTheme.colorScheme.outline,
                                CircleShape,
                            ),
                        )
                        Text(
                            session.title,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (session.id == activeSession?.id) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Text(
                            if (session.profile == TerminalProfileKind.UBUNTU_USERLAND) "UBU" else "SH",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Box(
                            modifier = Modifier.size(18.dp).clip(CircleShape).clickable {
                                if (session.status.value.running) closeSessionId = session.id
                                else closeSession(session.id)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                IdeIcons.close,
                                contentDescription = "Fechar " + session.title,
                                modifier = Modifier.size(11.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (sessions.isEmpty() || sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE) {
                TextButton(
                    onClick = { newSessionMenu = true },
                    enabled = !creatingSession,
                ) { Text("+", style = MaterialTheme.typography.titleMedium) }
            }
        }

        if (ubuntuProgress.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ubuntuInstalling) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(
                        ubuntuProgress,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!ubuntuInstalling) {
                        TextButton(onClick = { ubuntuProgress = "" }) { Text("Ocultar") }
                    }
                }
            }
        }

        val visibleError = activeStatus.error ?: startupError
        if (visibleError != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    visibleError,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (splitSession != null && activeSession != null) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                TerminalViewport(
                    session = splitSession,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    focusRequester = splitFocusRequester,
                    modifierManager = splitModifiers,
                    onFocused = { activeSessionId = splitSession.id },
                )
                Box(
                    Modifier.fillMaxWidth().height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                TerminalViewport(
                    session = activeSession,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    focusRequester = activeFocusRequester,
                    modifierManager = activeModifiers,
                    onFocused = { activeSessionId = activeSession.id },
                    onImeVisibilityChanged = { terminalImeVisible = it },
                )
            }
        } else if (activeSession != null) {
            TerminalViewport(
                session = activeSession,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                focusRequester = activeFocusRequester,
                modifierManager = activeModifiers,
                onFocused = { activeSessionId = activeSession.id },
                onImeVisibilityChanged = { terminalImeVisible = it },
            )
        } else {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        IdeIcons.terminal,
                        contentDescription = null,
                        modifier = Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        if (ubuntuInstalled) "Ubuntu está pronto para iniciar"
                        else "O ambiente Ubuntu ainda não foi preparado",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "O terminal principal usa Ubuntu 24.04 ARM64 com Bash, apt e uma raiz Ubuntu privada dentro da aplicação. O Android continua a fornecer o kernel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            if (ubuntuInstalled) createSession(TerminalProfileKind.UBUNTU_USERLAND)
                            else ubuntuDialog = true
                        },
                        enabled = !creatingSession && !ubuntuInstalling,
                    ) {
                        Text(if (ubuntuInstalled) "Iniciar Ubuntu" else "Instalar Ubuntu 24.04")
                    }
                    TextButton(
                        onClick = { createSession(TerminalProfileKind.ANDROID_SHELL) },
                        enabled = !creatingSession &&
                            sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE,
                    ) {
                        Text("Usar Android Shell em alternativa")
                    }
                    if (startupError != null) {
                        Text(
                            startupError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        if (activeSession != null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TerminalCompactChip("CTRL", activeModifiers.ctrlActive, activeModifiers::toggleCtrl, monospace = true)
                TerminalCompactChip("ALT", activeModifiers.altActive, activeModifiers::toggleAlt, monospace = true)
                TerminalCompactChip("SHIFT", activeModifiers.shiftActive, activeModifiers::toggleShift, monospace = true)
                terminalQuickKeys.forEach { key ->
                    TerminalCompactChip(
                        label = key.label,
                        selected = false,
                        onClick = { activeSession.sendControlBytes(key.bytes) },
                        enabled = activeStatus.running,
                        monospace = true,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TerminalSessionBadge(
                    label = if (activeStatus.running) "RUNNING" else "EXIT " + (activeStatus.exitCode ?: "—"),
                    color = when {
                        activeStatus.error != null -> MaterialTheme.colorScheme.error
                        activeStatus.running -> Color(0xFF64B887)
                        activeStatus.exitCode == 0 -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    if (activeStatus.shellIntegrationActive) "SHELL INTEGRATION" else "PTY",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (activeStatus.commandRunning) {
                    Text("COMANDO EM EXECUÇÃO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                } else if (activeStatus.lastCommandExitCode != null) {
                    Text(
                        "último: " + activeStatus.lastCommandExitCode,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (activeStatus.lastCommandExitCode == 0) Color(0xFF64B887) else MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    visibleDirectory,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
        }
    }

    renameSessionId?.let { sessionId ->
        val session = sessions.firstOrNull { it.id == sessionId }
        AlertDialog(
            onDismissRequest = { renameSessionId = null },
            title = { Text("Renomear terminal") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it.take(60) },
                    singleLine = true,
                    label = { Text("Nome da sessão") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        session?.rename(renameValue)
                        renameSessionId = null
                    },
                    enabled = renameValue.isNotBlank(),
                ) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { renameSessionId = null }) { Text("Cancelar") }
            },
        )
    }

    closeSessionId?.let { sessionId ->
        AlertDialog(
            onDismissRequest = { closeSessionId = null },
            title = { Text("Fechar sessão em execução?") },
            text = { Text("A shell e os processos associados a esta sessão serão terminados.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        closeSessionId = null
                        closeSession(sessionId)
                    },
                ) { Text("Fechar sessão") }
            },
            dismissButton = {
                TextButton(onClick = { closeSessionId = null }) { Text("Continuar") }
            },
        )
    }

    if (agentManagerOpen) {
        AgentCliManagerDialog(
            ubuntuSessionActive = ubuntuSessionReady,
            onDismiss = { agentManagerOpen = false },
            onPrepareBaseTools = { pendingRuntimeAction = it },
            onPrepareNode = { pendingRuntimeAction = it },
            onVerifyAgents = {
                activeSession?.takeIf {
                    it.profile == TerminalProfileKind.UBUNTU_USERLAND && it.status.value.running
                }?.let { session ->
                    session.sendControlBytes("agent-setup verify\n".toByteArray(Charsets.UTF_8))
                    agentManagerOpen = false
                }
            },
            onInstallAgent = { pendingAgentInstall = it },
        )
    }

    pendingAgentInstall?.let { agent ->
        AlertDialog(
            onDismissRequest = { pendingAgentInstall = null },
            title = { Text("Instalar ou atualizar ${agent.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "O comando será executado dentro da sessão Ubuntu ativa. A aplicação não instala o agente fora desse ambiente.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        agent.installCommand,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    )
                    Text(
                        "No fim será executado: ${agent.verifyCommand}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val session = activeSession
                        if (session?.profile == TerminalProfileKind.UBUNTU_USERLAND && session.status.value.running) {
                            val command = "set -o pipefail; ${agent.installCommand} && { hash -r; ${agent.verifyCommand}; }\n"
                            session.sendControlBytes(command.toByteArray(Charsets.UTF_8))
                            pendingAgentInstall = null
                            agentManagerOpen = false
                        } else {
                            startupError = "Seleciona primeiro uma sessão Ubuntu."
                            pendingAgentInstall = null
                        }
                    },
                    enabled = ubuntuSessionReady,
                ) { Text("Executar no Ubuntu") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAgentInstall = null }) { Text("Cancelar") }
            },
        )
    }

    pendingRuntimeAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingRuntimeAction = null },
            title = { Text(action.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.description, style = MaterialTheme.typography.bodySmall)
                    Text(
                        action.command,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    )
                    Text(
                        "Verificação posterior: ${action.verifyCommand}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val session = activeSession
                        if (session?.profile == TerminalProfileKind.UBUNTU_USERLAND && session.status.value.running) {
                            val command = "set -o pipefail; ${action.command} && { hash -r; ${action.verifyCommand}; }\n"
                            session.sendControlBytes(command.toByteArray(Charsets.UTF_8))
                            pendingRuntimeAction = null
                            agentManagerOpen = false
                        } else {
                            startupError = "Seleciona primeiro uma sessão Ubuntu."
                            pendingRuntimeAction = null
                        }
                    },
                    enabled = activeSession?.profile == TerminalProfileKind.UBUNTU_USERLAND,
                ) { Text("Executar no Ubuntu") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRuntimeAction = null }) { Text("Cancelar") }
            },
        )
    }

    if (ubuntuDialog) {
        AlertDialog(
            onDismissRequest = { if (!ubuntuInstalling) ubuntuDialog = false },
            title = { Text(if (ubuntuInstalled) "Reparar Ubuntu 24.04" else "Preparar Ubuntu 24.04") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Instala uma raiz Ubuntu ARM64 privada, executada através de PRoot. Inclui Bash e apt; não substitui o kernel Android, não fornece root real nem systemd.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "O primeiro arranque precisa de ligação à Internet e espaço livre para descarregar e extrair o sistema base.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    ubuntuError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { installUbuntu() },
                    enabled = !ubuntuInstalling,
                ) { Text(if (ubuntuInstalled) "Reparar" else "Instalar") }
            },
            dismissButton = {
                TextButton(
                    onClick = { ubuntuDialog = false },
                    enabled = !ubuntuInstalling,
                ) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun TerminalViewport(
    session: TerminalShellSession,
    modifier: Modifier,
    focusRequester: FocusRequester,
    modifierManager: TerminalModifierState,
    onFocused: () -> Unit,
    onImeVisibilityChanged: (Boolean) -> Unit = {},
) {
    Surface(
        modifier = modifier,
        color = Color(0xFF0B0D10),
        shape = RoundedCornerShape(9.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF282E38)),
    ) {
        Terminal(
            terminalEmulator = session.emulator,
            modifier = Modifier.fillMaxSize().onFocusChanged {
                if (it.hasFocus) onFocused()
            },
            initialFontSize = 12.sp,
            minFontSize = 7.sp,
            maxFontSize = 22.sp,
            backgroundColor = Color(0xFF0B0D10),
            foregroundColor = Color(0xFFE1E7EF),
            keyboardEnabled = true,
            showSoftKeyboard = true,
            focusRequester = focusRequester,
            onImeVisibilityChanged = onImeVisibilityChanged,
            modifierManager = modifierManager,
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
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (monospace) FontFamily.Monospace
                    else MaterialTheme.typography.labelSmall.fontFamily,
                ),
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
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
            .background(
                if (enabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                else Color.Transparent,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            modifier = Modifier.size(17.dp),
            tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
        )
    }
}

@Composable
private fun TerminalSessionBadge(label: String, color: Color) {
    Surface(color = color.copy(alpha = 0.12f), shape = CircleShape) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
            Text(label, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}
