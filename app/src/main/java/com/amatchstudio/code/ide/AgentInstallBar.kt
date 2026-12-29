package com.amatchstudio.code.ide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Comandos de uma instalação de agente. Enquanto o `agent-setup` está a correr basta a tecla dele;
 * depois de falhar volta-se a escrever o comando.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentInstallBar(install: AgentInstall, send: (String) -> Unit) {
    val failed = install.state == AgentInstall.State.FAILED
    val (title, detail) = when (install.state) {
        AgentInstall.State.PAUSED -> "Instalação em pausa" to "O que já foi descarregado fica guardado."
        AgentInstall.State.OFFLINE -> "Sem Internet" to "Continua sozinho quando a ligação voltar."
        AgentInstall.State.FAILED -> "A instalação falhou" to "Se recomeçar não resolver, apaga e instala de novo."
        else -> "A instalar" to "Se a Internet cair, espera e continua sozinho."
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val padding = PaddingValues(horizontal = 14.dp)
                when (install.state) {
                    AgentInstall.State.PAUSED -> IdeButton(onClick = { send("p") }, contentPadding = padding) { Text("Continuar") }
                    AgentInstall.State.RUNNING -> IdeButton(onClick = { send("p") }, contentPadding = padding) { Text("Pausar") }
                    else -> Unit
                }
                if (install.state != AgentInstall.State.PAUSED) IdeOutlinedButton(
                    onClick = { send(if (failed) install.retryCommand + "\r" else "r") },
                    contentPadding = padding,
                ) { Text(if (install.state == AgentInstall.State.OFFLINE) "Tentar já" else "Recomeçar") }
                IdeOutlinedButton(
                    onClick = { send(if (failed) install.reinstallCommand + "\r" else "x") },
                    contentPadding = padding,
                ) { Text("Apagar e reinstalar") }
            }
        }
    }
}
