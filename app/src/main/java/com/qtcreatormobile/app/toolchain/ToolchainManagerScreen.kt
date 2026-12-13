package com.qtcreatormobile.app.toolchain

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qtcreatormobile.app.ide.IdeIcons
import com.qtcreatormobile.app.ide.IdeUiMetrics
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

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(IdeIcons.arrowBack, contentDescription = "Voltar", modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("SDK e Toolchains", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Compiladores, runtime e plataforma Android", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                actionEnabled = nativeState !is ToolchainUiState.Installed && nativeState !is ToolchainUiState.Extracting && nativeState !is ToolchainUiState.Integrating,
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
                actionEnabled = kotlinState !is ToolchainUiState.Installed && kotlinState !is ToolchainUiState.Extracting && kotlinState !is ToolchainUiState.Integrating,
                onAction = {
                    when (kotlinState) {
                        is ToolchainUiState.Downloading, is ToolchainUiState.Paused -> viewModel.toggleManualPause()
                        ToolchainUiState.Extracting, ToolchainUiState.Integrating -> Unit
                        else -> viewModel.startKotlinSetup()
                    }
                },
            )

            Card(
                shape = RoundedCornerShape(IdeUiMetrics.Layout.cardRadius),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (state) {
                    ToolchainUiState.Installed -> Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    is ToolchainUiState.Failed -> Text("!", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    else -> Icon(IdeIcons.code, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            details.forEach { detail ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
                    Text(detail, style = MaterialTheme.typography.bodySmall)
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
                    Text(
                        when (state) {
                            is ToolchainUiState.Downloading -> "Ⅱ"
                            is ToolchainUiState.Paused -> "▶"
                            else -> "↓"
                        },
                        fontWeight = FontWeight.Bold,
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
