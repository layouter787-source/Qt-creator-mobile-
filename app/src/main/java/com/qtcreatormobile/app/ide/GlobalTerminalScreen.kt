package com.qtcreatormobile.app.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.qtcreatormobile.app.ai.AiChatScreen
import com.qtcreatormobile.app.ai.AiViewModel
import java.io.File

/**
 * Terminal principal da aplicação. Funciona sem projeto aberto e partilha a raiz Projects
 * com o índice da IDE, permitindo que o agente crie projetos que aparecem na biblioteca.
 */
@Composable
internal fun GlobalTerminalScreen(
    projectsRoot: File,
    aiViewModel: AiViewModel,
    onProjects: () -> Unit,
    onSettings: () -> Unit,
    onWorkspaceChanged: () -> Unit,
    onOpenProject: (File) -> Unit,
) {
    var agentMode by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .imePadding(),
        ) {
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
                    label = { Text("Agente") },
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (agentMode) {
                    AiChatScreen(
                        viewModel = aiViewModel,
                        fileName = null,
                        fileText = { null },
                        projectRoot = projectsRoot,
                        onWorkspaceChanged = onWorkspaceChanged,
                        onBuildProject = {
                            "Para compilar, abre primeiro o projeto criado na aba Projects. O agente poderá continuar a tarefa no workspace aberto."
                        },
                        onInsert = { copyToClipboard(context, "Agente", it) },
                        onReplaceFile = { copyToClipboard(context, "Proposta do agente", it) },
                        onClose = { agentMode = false },
                    )
                } else {
                    TerminalPanel(
                        projectRoot = projectsRoot,
                        onClose = onProjects,
                        onOpenProject = onOpenProject,
                        onCommandFinished = onWorkspaceChanged,
                    )
                }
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
