package com.qtcreatormobile.app.toolchain

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qtcreatormobile.projectmodel.AndroidSdkLevels
import com.qtcreatormobile.projectmodel.Language

/**
 * Shows the toolchains actually provisioned by this on-device build engine.
 *
 * This is intentionally not presented as a multi-version Android SDK downloader: the current
 * packaging pipeline bundles one android.jar (API 34), while Clang/NDK, OpenJDK and packaging
 * tools are provisioned as one resumable environment.
 */
@Composable
fun ToolchainManagerScreen(viewModel: ToolchainViewModel, onBack: () -> Unit) {
    val nativeState by viewModel.state(Language.CPP).collectAsState()
    val kotlinState by viewModel.state(Language.KOTLIN).collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Voltar")
            }
            Column(Modifier.weight(1f)) {
                Text("SDK e Toolchains", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Compiladores, runtime e plataforma Android", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ToolchainCard(
                title = "Ambiente nativo e Java",
                subtitle = "Obrigatório para compilar e empacotar aplicações",
                state = nativeState,
                details = listOf(
                    "Clang para C e C++",
                    "NDK sysroot e bibliotecas nativas",
                    "OpenJDK 25, javac e keytool",
                    "AAPT2, D8 e APK Signer",
                ),
                actionLabel = when (nativeState) {
                    ToolchainUiState.Installed -> "Instalado"
                    is ToolchainUiState.Downloading, ToolchainUiState.Extracting, ToolchainUiState.Integrating -> "Pausar downloads"
                    is ToolchainUiState.Paused -> "Retomar downloads"
                    else -> "Instalar / tentar novamente"
                },
                actionEnabled = nativeState !is ToolchainUiState.Installed,
                onAction = {
                    when (nativeState) {
                        is ToolchainUiState.Downloading, is ToolchainUiState.Paused -> viewModel.toggleManualPause()
                        ToolchainUiState.Extracting, ToolchainUiState.Integrating -> Unit
                        else -> viewModel.startCppSetup()
                    }
                },
            )

            ToolchainCard(
                title = "Kotlin e Jetpack Compose",
                subtitle = "Suporte opcional para projetos Kotlin",
                state = kotlinState,
                details = listOf(
                    "Compilador Kotlin CLI",
                    "Kotlin Standard Library",
                    "Compose Compiler Plugin",
                    "Bibliotecas Compose e Material 3",
                ),
                actionLabel = when (kotlinState) {
                    ToolchainUiState.Installed -> "Instalado"
                    is ToolchainUiState.Downloading, ToolchainUiState.Extracting, ToolchainUiState.Integrating -> "Pausar downloads"
                    is ToolchainUiState.Paused -> "Retomar downloads"
                    else -> "Instalar Kotlin"
                },
                actionEnabled = kotlinState !is ToolchainUiState.Installed,
                onAction = {
                    when (kotlinState) {
                        is ToolchainUiState.Downloading, is ToolchainUiState.Paused -> viewModel.toggleManualPause()
                        ToolchainUiState.Extracting, ToolchainUiState.Integrating -> Unit
                        else -> viewModel.startKotlinSetup()
                    }
                },
            )

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Plataforma Android do projeto", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Compile SDK: API ${AndroidSdkLevels.COMPILE_SDK}", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "O android.jar incluído no pipeline atual corresponde a uma única plataforma. O gestor ainda não instala várias versões de Android SDK lado a lado nem Android Sources / platform-tools como o CodeAssist.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Na criação do projeto podes escolher minSdk e targetSdk, ambos limitados à plataforma disponível.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolchainCard(
    title: String,
    subtitle: String,
    state: ToolchainUiState,
    details: List<String>,
    actionLabel: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
) {
    val isInstalled = state is ToolchainUiState.Installed
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    imageVector = when (state) {
                        ToolchainUiState.Installed -> Icons.Default.CheckCircle
                        is ToolchainUiState.Failed -> Icons.Default.Error
                        else -> Icons.Default.CloudDownload
                    },
                    contentDescription = null,
                    tint = when (state) {
                        ToolchainUiState.Installed -> MaterialTheme.colorScheme.primary
                        is ToolchainUiState.Failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            details.forEach { detail ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
                    Text(detail, style = MaterialTheme.typography.bodyMedium)
                }
            }

            val status = when (state) {
                ToolchainUiState.NotInstalled -> "Não instalado"
                is ToolchainUiState.Downloading -> "A descarregar ${(state.fraction * 100).toInt().coerceIn(0, 100)}%"
                is ToolchainUiState.Paused -> "Pausado: ${state.reason}"
                ToolchainUiState.Extracting -> "A extrair arquivos"
                ToolchainUiState.Integrating -> "A integrar e validar"
                ToolchainUiState.Installed -> "Instalação verificada"
                is ToolchainUiState.Failed -> "Falha: ${state.message}"
            }
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (state is ToolchainUiState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when (state) {
                is ToolchainUiState.Downloading -> LinearProgressIndicator(progress = state.fraction.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                is ToolchainUiState.Paused -> LinearProgressIndicator(progress = state.fraction.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                ToolchainUiState.Extracting, ToolchainUiState.Integrating -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else -> Unit
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onAction, enabled = actionEnabled) {
                    Icon(
                        imageVector = when (state) {
                            is ToolchainUiState.Downloading -> Icons.Default.Pause
                            is ToolchainUiState.Paused -> Icons.Default.PlayArrow
                            else -> Icons.Default.CloudDownload
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(7.dp))
                    Text(actionLabel)
                }
                if (isInstalled) {
                    Text("Pronto para compilar", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
