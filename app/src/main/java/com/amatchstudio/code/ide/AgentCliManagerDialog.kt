package com.amatchstudio.code.ide

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun AgentCliManagerDialog(
    ubuntuSessionActive: Boolean,
    onDismiss: () -> Unit,
    onPrepareBaseTools: (TerminalRuntimeAction) -> Unit,
    onPrepareNode: (TerminalRuntimeAction) -> Unit,
    onVerifyAgents: () -> Unit,
    onInstallAgent: (AgentCliDefinition) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Agentes CLI")
                Text(
                    "Instaladores oficiais para Ubuntu ARM64",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Ambiente Ubuntu",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Instala primeiro as dependências comuns. Node.js 22 é recomendado para as CLIs baseadas em npm. Os comandos só são enviados ao terminal depois de selecionares a ação.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { onPrepareBaseTools(AgentCliCatalog.baseTools) },
                                enabled = ubuntuSessionActive,
                            ) {
                                Text("Ferramentas base")
                            }
                            OutlinedButton(
                                onClick = { onPrepareNode(AgentCliCatalog.node22) },
                                enabled = ubuntuSessionActive,
                            ) {
                                Text("Node.js 22")
                            }
                        }
                        TextButton(
                            onClick = onVerifyAgents,
                            enabled = ubuntuSessionActive,
                        ) {
                            Text("Verificar todos os agentes instalados")
                        }
                    }
                }

                if (!ubuntuSessionActive) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Seleciona uma sessão Ubuntu no terminal antes de instalar. As ferramentas não serão instaladas na Android Shell.",
                            modifier = Modifier.padding(10.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                AgentCliCatalog.agents.forEach { agent ->
                    Surface(
                        modifier = Modifier.fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                                RoundedCornerShape(10.dp),
                            ),
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        agent.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        agent.commandName,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onInstallAgent(agent) },
                                    enabled = ubuntuSessionActive,
                                ) {
                                    Text("Instalar / atualizar")
                                }
                            }
                            Text(
                                agent.description,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                agent.runtimeRequirement,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                agent.architectureNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    runCatching { uriHandler.openUri(agent.documentationUrl) }
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                            ) {
                                Text("Documentação oficial")
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    "O catálogo é extensível, não é uma lista de todos os agentes existentes. Podes instalar outras ferramentas Linux com apt, npm, pipx, uv ou os respetivos instaladores dentro do Ubuntu. Um comando instalado não garante que o fornecedor aceite ARM64, o kernel Android ou a autenticação da tua região.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Nota: “Google Cloud Code” é uma extensão para IDEs, não um agente CLI equivalente ao Antigravity. O Antigravity CLI usa o comando agy.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fechar") }
        },
    )
}
