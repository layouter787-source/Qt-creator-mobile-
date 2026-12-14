package com.qtcreatormobile.app.ide

import com.qtcreatormobile.app.CrashLog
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal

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
    val sessionsFlow = remember(workspaceKey) {
        TerminalSessionRegistry.observe(File(workspaceKey))
    }
    val sessions by sessionsFlow.collectAsStateWithLifecycle()
    val latestWorkspaceChanged by rememberUpdatedState(onCommandFinished)
    var activeSessionId by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var startupError by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var creatingSession by remember { mutableStateOf(false) }

    LaunchedEffect(workspaceKey) {
        startupError = null
        CrashLog.event(appContext, "terminal: screen opened")
        runCatching {
            CrashLog.event(appContext, "terminal: requesting default session")
            withContext(Dispatchers.IO) {
                TerminalSessionRegistry.ensureDefault(
                    appContext,
                    File(workspaceKey),
                ) {
                    latestWorkspaceChanged()
                }
            }
            CrashLog.event(appContext, "terminal: default session available")
        }.onFailure { error ->
            CrashLog.event(appContext, "terminal: screen startup failed: ${error.javaClass.simpleName}: ${error.message}")
            startupError = error.message ?: error.javaClass.simpleName
        }
    }

    LaunchedEffect(sessions, activeSessionId) {
        if (sessions.isNotEmpty() && sessions.none { it.id == activeSessionId }) {
            activeSessionId = sessions.first().id
        }
    }

    val activeSession = sessions.firstOrNull { it.id == activeSessionId }
        ?: sessions.firstOrNull()
    val activeStatusFlow = remember(activeSession?.id) {
        activeSession?.status ?: kotlinx.coroutines.flow.MutableStateFlow(TerminalSessionStatus(running = false))
    }
    val activeStatus by activeStatusFlow.collectAsStateWithLifecycle()
    val modifierState = remember(activeSession?.id) { TerminalModifierState() }
    val projectManifestExists = remember(workspaceKey) {
        File(workspaceKey, "qtcm.project.yaml").isFile
    }

    fun createNewSession() {
        if (creatingSession || sessions.size >= TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE) return
        creatingSession = true
        startupError = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    TerminalSessionRegistry.createSession(
                        appContext,
                        File(workspaceKey),
                    ) {
                        latestWorkspaceChanged()
                    }
                }
            }.onSuccess { session ->
                if (session != null) activeSessionId = session.id
                else startupError = "Limite de sessões atingido."
            }.onFailure { error ->
                startupError = error.message ?: error.javaClass.simpleName
            }
            creatingSession = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(IdeIcons.terminal, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text("Terminal", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    creatingSession -> "A abrir sessão"
                    activeStatus.running -> "Shell ativa"
                    activeStatus.error != null -> "Erro"
                    activeStatus.exitCode != null -> "Exit " + activeStatus.exitCode
                    activeSession == null -> "A preparar"
                    else -> "Pronta"
                },
                color = when {
                    activeStatus.running -> MaterialTheme.colorScheme.primary
                    activeStatus.error != null -> MaterialTheme.colorScheme.error
                    activeStatus.exitCode == 0 -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.labelSmall,
            )
            if (creatingSession || (activeSession == null && startupError == null)) {
                Spacer(Modifier.width(7.dp))
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
            if (onOpenProject != null) {
                IconButton(
                    onClick = { onOpenProject.invoke(File(workspaceKey)) },
                    enabled = projectManifestExists,
                ) {
                    Icon(IdeIcons.folder, contentDescription = "Abrir este projeto")
                }
            }
            IconButton(
                onClick = { activeSession?.emulator?.clearScreen() },
                enabled = activeSession != null,
            ) {
                Icon(IdeIcons.delete, contentDescription = "Limpar ecrã do terminal")
            }
            IconButton(
                onClick = { activeSession?.interrupt() },
                enabled = activeSession != null && activeStatus.running,
            ) {
                Icon(IdeIcons.stop, contentDescription = "Enviar Ctrl+C")
            }
            IconButton(onClick = onClose) {
                Icon(IdeIcons.close, contentDescription = "Fechar terminal")
            }
        }

        Text(
            workspaceKey,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sessions.forEachIndexed { index, session ->
                FilterChip(
                    selected = session.id == activeSession?.id,
                    onClick = { activeSessionId = session.id },
                    label = {
                        Text(
                            "Shell " + (index + 1),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
            }
            TextButton(
                onClick = { createNewSession() },
                enabled = !creatingSession && sessions.size < TerminalSessionRegistry.MAX_SESSIONS_PER_WORKSPACE,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text("+ Sessão")
            }
            if (activeSession != null) {
                TextButton(
                    onClick = {
                        val closingId = activeSession.id
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                TerminalSessionRegistry.closeSession(File(workspaceKey), closingId)
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("Fechar sessão")
                }
            }
        }

        if (activeStatus.error != null) {
            Text(
                activeStatus.error.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        startupError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            color = Color(0xFF111318),
            shape = MaterialTheme.shapes.medium,
        ) {
            when {
                activeSession != null -> Terminal(
                    terminalEmulator = activeSession.emulator,
                    modifier = Modifier.fillMaxSize(),
                    initialFontSize = 11.sp,
                    minFontSize = 7.sp,
                    maxFontSize = 22.sp,
                    backgroundColor = Color(0xFF111318),
                    foregroundColor = Color(0xFFD7DCE5),
                    keyboardEnabled = true,
                    showSoftKeyboard = true,
                    modifierManager = modifierState,
                )
                startupError != null -> Box(
                    modifier = Modifier.fillMaxSize().padding(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "Não foi possível iniciar o terminal.",
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            startupError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = {
                            scope.launch {
                                startupError = null
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        TerminalSessionRegistry.ensureDefault(
                                            appContext,
                                            File(workspaceKey),
                                        ) { latestWorkspaceChanged() }
                                    }
                                }.onFailure { startupError = it.message ?: it.javaClass.simpleName }
                            }
                        }) { Text("Tentar novamente") }
                    }
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("A preparar sessão PTY…", color = Color(0xFF9AA4B2))
                }
            }
        }

        if (activeSession != null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = modifierState.ctrlActive,
                    onClick = modifierState::toggleCtrl,
                    label = { Text("CTRL") },
                )
                FilterChip(
                    selected = modifierState.altActive,
                    onClick = modifierState::toggleAlt,
                    label = { Text("ALT") },
                )
                FilterChip(
                    selected = modifierState.shiftActive,
                    onClick = modifierState::toggleShift,
                    label = { Text("SHIFT") },
                )
                TextButton(onClick = modifierState::clear) { Text("Limpar") }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val quickKeys = listOf(
                    "ESC" to byteArrayOf(27),
                    "TAB" to byteArrayOf(9),
                    "CTRL+C" to byteArrayOf(3),
                    "CTRL+D" to byteArrayOf(4),
                    "CTRL+L" to byteArrayOf(12),
                    "↑" to "\u001B[A".toByteArray(),
                    "↓" to "\u001B[B".toByteArray(),
                    "←" to "\u001B[D".toByteArray(),
                    "→" to "\u001B[C".toByteArray(),
                    "HOME" to "\u001B[H".toByteArray(),
                    "END" to "\u001B[F".toByteArray(),
                    "PGUP" to "\u001B[5~".toByteArray(),
                    "PGDN" to "\u001B[6~".toByteArray(),
                    "INS" to "\u001B[2~".toByteArray(),
                    "DEL" to "\u001B[3~".toByteArray(),
                    "F1" to "\u001BOP".toByteArray(),
                    "F2" to "\u001BOQ".toByteArray(),
                    "F3" to "\u001BOR".toByteArray(),
                    "F4" to "\u001BOS".toByteArray(),
                    "F5" to "\u001B[15~".toByteArray(),
                    "F6" to "\u001B[17~".toByteArray(),
                )
                quickKeys.forEach { (label, bytes) ->
                    OutlinedButton(
                        onClick = { activeSession.sendControlBytes(bytes) },
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                        enabled = activeStatus.running,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }

        Text(
            when {
                activeStatus.running -> "PTY · shell interativa · TERM=xterm-256color"
                activeStatus.exitCode != null -> "Processo terminou com código " + activeStatus.exitCode + ". Cria outra sessão para continuar."
                activeSession == null -> "Sem sessão ativa"
                else -> "Sessão terminada"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
