package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File

private enum class DeveloperTool(val label: String, val icon: ImageVector) {
    GIT("Git", IdeIcons.gitBranch),
    LOGCAT("Logcat", IdeIcons.list),
    DEBUGGER("Depurador", IdeIcons.play),
    TOOLS("SDK", IdeIcons.layers),
}

/** Git, registos do Android, depurador nativo e estado das ferramentas, com a mesma organização em todos. */
@Composable
internal fun DeveloperToolsScreen(
    project: File?,
    logcatEntries: List<LogcatEntry>,
    logcatStatus: String,
    logcatRunning: Boolean,
    onStartLogcat: () -> Unit,
    onStopLogcat: () -> Unit,
    onClearLogcat: () -> Unit,
    onOpenSdkManager: () -> Unit,
    onOpenGitHub: () -> Unit,
    onFilesChanged: () -> Unit,
    onBack: () -> Unit,
) {
    var tool by rememberSaveable { mutableStateOf(DeveloperTool.GIT) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar).padding(horizontal = IdeUiMetrics.Spacing.x2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(IdeUiMetrics.Layout.settingsBackButton).clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) { Icon(IdeIcons.arrowBack, "Voltar", Modifier.size(IdeUiMetrics.Icon.standard)) }
                Text("Ferramentas", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (project != null) {
                    RawText(ProjectTitle.of(project), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.padding(horizontal = 12.dp)) { ToolTabs(DeveloperTool.entries, tool, { tool = it }, { it.label }, { it.icon }) }
            val body = Modifier.weight(1f)
            when (tool) {
                DeveloperTool.GIT -> GitPanel(project, onOpenGitHub, onFilesChanged, body)
                DeveloperTool.LOGCAT -> LogcatPanel(logcatEntries, logcatStatus, logcatRunning, onStartLogcat, onStopLogcat, onClearLogcat, body)
                DeveloperTool.DEBUGGER -> DebuggerPanel(project, body)
                DeveloperTool.TOOLS -> ToolInventoryPanel(onOpenSdkManager, body)
            }
        }
    }
}
