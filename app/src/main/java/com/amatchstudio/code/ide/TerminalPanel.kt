package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.tr
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.widget.Toast
import android.content.pm.PackageManager
import android.Manifest
import com.amatchstudio.code.i18n.LeftToRight
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A sessão que estava à vista em cada pasta, para voltar a ela ao regressar ao terminal. */
private val lastActiveSession = mutableMapOf<String, String>()

private val PHONE_FILES = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)

@Composable
internal fun TerminalPanel(
    projectRoot: File,
    onClose: () -> Unit,
    onOpenProject: ((File) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onCommandFinished: () -> Unit = {},
) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val workspaceKey = remember(projectRoot.absolutePath) {
        runCatching { projectRoot.canonicalPath }.getOrDefault(projectRoot.absolutePath)
    }
    val sessionsFlow = remember(workspaceKey) {
        TerminalSessionRegistry.observe(File(workspaceKey))
    }
    val sessions by sessionsFlow.collectAsStateWithLifecycle()
    val latestWorkspaceChanged by rememberUpdatedState(onCommandFinished)
    val installer = remember(appContext) { UbuntuAndroidInstaller(appContext) }

    var activeSessionId by remember(workspaceKey) { mutableStateOf(lastActiveSession[workspaceKey]) }
    var splitSessionId by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var startupError by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var creatingSession by remember { mutableStateOf(false) }
    var newSessionMenu by remember { mutableStateOf(false) }
    var actionsMenu by remember { mutableStateOf(false) }
    var ubuntuInstalled by remember { mutableStateOf(false) }
    var starting by remember(workspaceKey) { mutableStateOf(true) }
    var ubuntuDialog by remember { mutableStateOf(false) }
    var phoneFiles by remember { mutableStateOf(PHONE_FILES.all { ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED }) }
    val askPhoneFiles = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answer ->
        phoneFiles = answer.values.all { it }
        val message = if (phoneFiles) "Abre um terminal novo: os ficheiros do telemóvel estão em /sdcard." else "Sem permissão. Podes dá-la nas definições do Android."
        Toast.makeText(appContext, tr(message), Toast.LENGTH_LONG).show()
    }
    val ubuntuInstalling = UbuntuSetup.running
    val ubuntuProgress = UbuntuSetup.progress
    val ubuntuError = UbuntuSetup.error
    var renameSessionId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var closeSessionId by remember { mutableStateOf<String?>(null) }
    var agentManagerOpen by remember { mutableStateOf(false) }
    var installedAgents by remember { mutableStateOf<Set<String>>(emptySet()) }
    val terminalImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(workspaceKey) {
        startupError = null
        ubuntuInstalled = withContext(Dispatchers.IO) {
            installer.isInstalled().also { installed ->
                runCatching { installer.prepareForLaunch() }
                    .onFailure { startupError = it.message ?: it.javaClass.simpleName }
            }
        }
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
        starting = false
    }

    LaunchedEffect(activeSessionId) { activeSessionId?.let { lastActiveSession[workspaceKey] = it } }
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
    val activeController = remember(activeSession?.id) { TerminalController() }
    val splitController = remember(splitSession?.id) { TerminalController() }
    val projectManifestExists = remember(workspaceKey) {
        com.amatchstudio.code.projectmodel.ProjectModelLoader.fileFor(File(workspaceKey)).isFile
    }
    LaunchedEffect(agentManagerOpen) {
        if (agentManagerOpen) installedAgents = withContext(Dispatchers.IO) {
            val custom = CustomAgents.decode(
                appContext.getSharedPreferences("agent_cli", android.content.Context.MODE_PRIVATE).getString("custom", "").orEmpty(),
            )
            installer.installedCommands(AgentCliCatalog.agents.map { it.commandName } + custom.map { it.command })
        }
    }

    LaunchedEffect(activeSession?.id) {
        if (activeSession != null) {
            delay(250)
            activeController.showKeyboard()
        }
    }

    fun createSession(
        profile: TerminalProfileKind,
        useAsSplit: Boolean = false,
        title: String? = null,
        command: String? = null,
    ) {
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
                        title = title,
                    )
                }
                command?.let { session?.sendControlBytes("$it\r".toByteArray(Charsets.UTF_8)) }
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

    /** Cada agente abre no seu separador; com o limite atingido usa-se o terminal atual. */
    fun runInUbuntu(title: String, command: String) {
        val current = activeSession?.takeIf { it.profile == TerminalProfileKind.UBUNTU_USERLAND && it.status.value.running }
        val idle = current != null && current.status.value.shellIntegrationActive && !current.status.value.commandRunning
        if (current != null && (idle || sessions.size >= TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE)) {
            current.sendControlBytes("$command\r".toByteArray(Charsets.UTF_8))
            current.rename(title)
        } else {
            createSession(TerminalProfileKind.UBUNTU_USERLAND, title = title, command = command)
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

    LaunchedEffect(UbuntuSetup.finished) {
        if (UbuntuSetup.takeFinished()) {
            ubuntuInstalled = true
            createSession(TerminalProfileKind.UBUNTU_USERLAND)
        }
    }
    // Uma falha volta a abrir o diálogo, com o motivo e o botão para repetir.
    LaunchedEffect(ubuntuError) { if (ubuntuError != null) ubuntuDialog = true }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            onBack?.let { back ->
                IconButton(onClick = back, modifier = Modifier.size(38.dp)) {
                    Icon(IdeIcons.arrowBack, contentDescription = "Voltar", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                }
            }
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                sessions.forEach { session ->
                    val selected = session.id == activeSession?.id || session.id == splitSession?.id
                    val running = session.status.collectAsState().value.running
                    Surface(
                        modifier = Modifier.height(32.dp).clickable { activeSessionId = session.id },
                        color = if (session.id == activeSession?.id) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 9.dp, end = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier.size(6.dp).background(
                                    if (running) IdeColors.Success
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
            }
            TerminalToolbarButton(
                icon = IdeIcons.aiAssistant,
                description = "Agentes de IA",
                onClick = { if (ubuntuInstalled) agentManagerOpen = true else ubuntuDialog = true },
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
                        text = { Text("Selecionar tudo") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeController.selectAll()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Copiar tudo") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeController.copyAll()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Colar") },
                        enabled = activeStatus.running && activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeController.paste()
                        },
                    )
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
                    if (ubuntuInstalled && !phoneFiles) {
                        DropdownMenuItem(
                            text = { Text("Dar acesso aos ficheiros do telemóvel") },
                            onClick = {
                                actionsMenu = false
                                askPhoneFiles.launch(PHONE_FILES)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Pesquisar histórico · Ctrl+R") },
                        enabled = activeStatus.running && activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeSession?.sendControlBytes(byteArrayOf(18))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (terminalImeVisible) "Esconder teclado" else "Mostrar teclado") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            if (terminalImeVisible) activeController.hideKeyboard() else activeController.showKeyboard()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Interromper · Ctrl+C") },
                        enabled = activeStatus.running && activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeSession?.interrupt()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Limpar ecrã") },
                        enabled = activeSession != null,
                        onClick = {
                            actionsMenu = false
                            activeSession?.engine?.clearHistory()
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

        if (ubuntuProgress.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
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
                        IdeTextButton(onClick = { UbuntuSetup.progress = "" }) { Text("Ocultar") }
                    }
                }
            }
        }

        val visibleError = activeStatus.error ?: startupError
        if (visibleError != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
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
                    controller = splitController,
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
                    controller = activeController,
                    modifierManager = activeModifiers,
                    onFocused = { activeSessionId = activeSession.id },
                )
            }
        } else if (activeSession != null) {
            TerminalViewport(
                session = activeSession,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                controller = activeController,
                modifierManager = activeModifiers,
                onFocused = { activeSessionId = activeSession.id },
            )
        } else if (starting) {
            // Só depois de ver o disco se sabe se o Ubuntu falta; até lá não se convida a instalá-lo.
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
            }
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
                    DialogConfirmButton(
                        onClick = {
                            if (ubuntuInstalled) createSession(TerminalProfileKind.UBUNTU_USERLAND)
                            else ubuntuDialog = true
                        },
                        enabled = !creatingSession && !ubuntuInstalling,
                    ) {
                        Text(if (ubuntuInstalled) "Iniciar Ubuntu" else "Instalar Ubuntu 24.04")
                    }
                    if (ubuntuInstalled) IdeTextButton(onClick = { agentManagerOpen = true }) { Text("Abrir um agente de IA") }
                    IdeTextButton(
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
            activeStatus.agentInstall?.takeIf { activeStatus.running }?.let { install ->
                AgentInstallBar(install) { bytes -> activeSession.sendControlBytes(bytes.toByteArray(Charsets.UTF_8)) }
            }
            LeftToRight {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    @Composable
                    fun Keys(keys: List<TerminalQuickKey>) = keys.forEach { key ->
                        TerminalCompactChip(
                            label = key.label,
                            selected = false,
                            onClick = { key.send(activeController) },
                            enabled = activeStatus.running,
                            monospace = true,
                        )
                    }
                    Keys(terminalArrowKeys)
                    TerminalCompactChip("CTRL", activeModifiers.ctrlActive, activeModifiers::toggleCtrl, monospace = true)
                    TerminalCompactChip("ALT", activeModifiers.altActive, activeModifiers::toggleAlt, monospace = true)
                    TerminalCompactChip("SHIFT", activeModifiers.shiftActive, activeModifiers::toggleShift, monospace = true)
                    Keys(terminalQuickKeys)
                }
            }
            if (!activeStatus.running) Text(
                "O processo terminou" + (activeStatus.exitCode?.let { " com o código $it" } ?: "") + ".",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    renameSessionId?.let { sessionId ->
        val session = sessions.firstOrNull { it.id == sessionId }
        IdeAlertDialog(
            onDismissRequest = { renameSessionId = null },
            title = { Text("Renomear terminal") },
            text = {
                IdeTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it.take(60) },
                    singleLine = true,
                    label = { Text("Nome da sessão") },
                )
            },
            confirmButton = {
                DialogConfirmButton(
                    onClick = {
                        session?.rename(renameValue)
                        renameSessionId = null
                    },
                    enabled = renameValue.isNotBlank(),
                ) { Text("Guardar") }
            },
            dismissButton = {
                DialogDismissButton(onClick = { renameSessionId = null }) { Text("Cancelar") }
            },
        )
    }

    closeSessionId?.let { sessionId ->
        IdeAlertDialog(
            onDismissRequest = { closeSessionId = null },
            title = { Text("Fechar sessão em execução?") },
            text = { Text("A shell e os processos associados a esta sessão serão terminados.") },
            confirmButton = {
                DialogConfirmButton(
                    onClick = {
                        closeSessionId = null
                        closeSession(sessionId)
                    },
                ) { Text("Fechar sessão") }
            },
            dismissButton = {
                DialogDismissButton(onClick = { closeSessionId = null }) { Text("Continuar") }
            },
        )
    }

    if (agentManagerOpen) {
        AgentCliManagerDialog(
            installed = installedAgents,
            onRun = { title, command ->
                agentManagerOpen = false
                runInUbuntu(title, command)
            },
            onDismiss = { agentManagerOpen = false },
        )
    }

    if (ubuntuDialog) {
        IdeAlertDialog(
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
                DialogConfirmButton(
                    onClick = { ubuntuDialog = false; UbuntuSetup.start(appContext) },
                    enabled = !ubuntuInstalling,
                ) { Text(if (ubuntuInstalled) "Reparar" else "Instalar") }
            },
            dismissButton = {
                DialogDismissButton(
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
    controller: TerminalController,
    modifierManager: TerminalModifierState,
    onFocused: () -> Unit,
) {
    Surface(
        modifier = modifier,
        color = Color(TerminalEngine.DEFAULT_PALETTE[1]),
        shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        TerminalSurface(session, controller, modifierManager, Modifier.fillMaxSize(), onFocused)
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
        shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
        color = when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            selected -> MaterialTheme.colorScheme.primaryContainer
            else -> Color.Transparent
        },
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant,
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
            .clip(RoundedCornerShape(IdeUiMetrics.Radius.control))
            .clickable(enabled = enabled, onClick = onClick),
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
