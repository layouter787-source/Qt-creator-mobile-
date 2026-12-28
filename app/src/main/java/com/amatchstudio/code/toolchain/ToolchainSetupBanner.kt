package com.amatchstudio.code.toolchain

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.ide.DialogDismissButton
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeUiMetrics

/**
 * Instalação das ferramentas de compilação, sem bloquear a IDE: o editor, o terminal e os agentes
 * não precisam delas. Não desenha nada quando está tudo instalado.
 */
@Composable
fun ToolchainSetupBanner(
    state: ToolchainUiState,
    onStart: () -> Unit,
    onPauseToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state is ToolchainUiState.Installed) return
    val failed = state is ToolchainUiState.Failed
    val detail = when (state) {
        ToolchainUiState.NotInstalled -> "Necessárias só para compilar APKs. Centenas de MB: melhor em Wi-Fi."
        is ToolchainUiState.Downloading -> "A descarregar, ${(state.fraction * 100).toInt().coerceIn(0, 100)}%. Já podes usar o editor e o terminal."
        is ToolchainUiState.Paused -> state.reason
        ToolchainUiState.Extracting -> "A validar e extrair os pacotes"
        ToolchainUiState.Integrating -> "A integrar no sistema"
        is ToolchainUiState.Failed -> state.message
        ToolchainUiState.Installed -> ""
    }
    Column(
        modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(IdeUiMetrics.Radius.large))
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                if (failed) IdeIcons.warning else IdeIcons.download, null, Modifier.size(IdeUiMetrics.Icon.toolbar),
                tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text("Ferramentas de compilação", style = MaterialTheme.typography.titleSmall)
                Text(
                    detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (failed) 4 else 2, overflow = TextOverflow.Ellipsis,
                )
            }
            when (state) {
                is ToolchainUiState.Downloading -> DialogDismissButton(onClick = onPauseToggle) { Text("Pausar") }
                is ToolchainUiState.Paused -> if (state.reason == ToolchainViewModel.PAUSED_BY_USER) DialogDismissButton(onClick = onPauseToggle) { Text("Continuar") }
                is ToolchainUiState.Failed -> DialogDismissButton(onClick = onStart) { Text("Repetir") }
                ToolchainUiState.NotInstalled -> DialogDismissButton(onClick = onStart) { Text("Instalar") }
                else -> Unit
            }
        }
        val fraction = when (state) {
            is ToolchainUiState.Downloading -> state.fraction
            is ToolchainUiState.Paused -> state.fraction
            else -> null
        }
        val bar = Modifier.fillMaxWidth().padding(end = 8.dp)
        if (fraction != null) LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = bar)
        else if (state is ToolchainUiState.Extracting || state is ToolchainUiState.Integrating) LinearProgressIndicator(bar)
    }
}
