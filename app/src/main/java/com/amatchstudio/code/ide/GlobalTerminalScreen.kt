package com.amatchstudio.code.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
                .statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                TerminalPanel(
                    projectRoot = projectsRoot,
                    onClose = onProjects,
                    onOpenProject = onOpenProject,
                    onCommandFinished = onWorkspaceChanged,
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

