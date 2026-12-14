package com.qtcreatormobile.app.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qtcreatormobile.app.ai.AgentTuiScreen
import java.io.File

/**
 * Terminal principal da aplicação. Funciona sem projeto aberto e partilha a raiz Projects
 * com o índice da IDE, permitindo que o agente crie projetos que aparecem na biblioteca.
 */
@Composable
internal fun GlobalTerminalScreen(
    projectsRoot: File,
    onProjects: () -> Unit,
    onSettings: () -> Unit,
    onWorkspaceChanged: () -> Unit,
    onOpenProject: (File) -> Unit,
) {

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .imePadding(),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                WorkspaceTerminalPanel(
                    projectRoot = projectsRoot,
                    onClose = onProjects,
                    onOpenProject = onOpenProject,
                    onWorkspaceChanged = onWorkspaceChanged,
                )
            }

            HomePrimaryNavigation(
                selected = "terminal",
                onProjects = onProjects,
                onTerminal = onWorkspaceChanged,
                onSettings = onSettings,
            )
        }
    }
}


/** Alterna entre o shell e os agentes externos no mesmo workspace. */
@Composable
internal fun WorkspaceTerminalPanel(
    projectRoot: File,
    onClose: () -> Unit,
    onOpenProject: ((File) -> Unit)? = null,
    onWorkspaceChanged: () -> Unit = {},
) {
    var agentMode by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = !agentMode,
                onClick = { agentMode = false },
                label = { Text("Terminal") },
            )
            FilterChip(
                selected = agentMode,
                onClick = { agentMode = true },
                label = { Text("Agentes") },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (agentMode) {
                AgentTuiScreen(workspace = projectRoot, onWorkspaceChanged = onWorkspaceChanged)
            } else {
                TerminalPanel(
                    projectRoot = projectRoot,
                    onClose = onClose,
                    onOpenProject = onOpenProject,
                    onCommandFinished = onWorkspaceChanged,
                )
            }
        }
    }
}
