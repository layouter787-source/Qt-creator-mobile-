package com.amatchstudio.code.toolchain

import com.amatchstudio.code.ide.IdeUiMetrics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.amatchstudio.code.ide.IdeButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.ScreenScaffold
import com.amatchstudio.code.projectmodel.AndroidSdkLevels
import com.amatchstudio.code.projectmodel.KotlinVersions
import com.amatchstudio.code.projectmodel.Language

/**
 * Shows the toolchains actually provisioned by this on-device build engine.
 *
 * This is intentionally not presented as a multi-version Android SDK downloader: the current
 * packaging pipeline bundles one android.jar, while Clang/runtime libraries, OpenJDK and
 * packaging tools are provisioned as one resumable environment. The official NDK sysroot is
 * imported separately.
 */
@Composable
fun ToolchainManagerScreen(viewModel: ToolchainViewModel, onBack: () -> Unit, onImportNdk: () -> Unit = {}) {
    val nativeState by viewModel.state(Language.CPP).collectAsState()
    val kotlinState by viewModel.state(Language.KOTLIN).collectAsState()

    ScreenScaffold("SDK e compiladores", onBack) {
        ToolchainCard(
            title = "Ambiente nativo e Java",
            subtitle = "Obrigatório para compilar e empacotar aplicações",
            state = nativeState,
            details = listOf(
                "Clang para C e C++, com cabeçalhos do NDK e OpenGL ES",
                "Runtime do Clang (libunwind e libatomic)",
                "OpenJDK 25, javac e keytool",
                "AAPT2, D8 e APK Signer",
            ),
            actionLabel = when (nativeState) {
                ToolchainUiState.Installed -> "Instalado"
                is ToolchainUiState.Downloading, ToolchainUiState.Extracting, ToolchainUiState.Integrating -> "Pausar downloads"
                is ToolchainUiState.Paused -> "Retomar downloads"
                else -> "Instalar / tentar novamente"
            },
            actionEnabled = nativeState !is ToolchainUiState.Installed &&
                nativeState !is ToolchainUiState.Extracting && nativeState !is ToolchainUiState.Integrating,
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
            subtitle = "Incluído na app, sem instalação",
            state = kotlinState,
            details = listOf(
                "Compilador Kotlin ${KotlinVersions.KOTLIN}, com Compose, serialization e parcelize",
                "Jetpack Compose ${KotlinVersions.COMPOSE} e Material 3 ${KotlinVersions.MATERIAL3}",
                "Activity, Lifecycle, Navigation e Core KTX",
                "Coroutines e serialization",
            ),
            status = when (val state = kotlinState) {
                ToolchainUiState.Installed -> "Pronto a usar, também sem internet"
                is ToolchainUiState.Failed -> "Falha: ${state.message}"
                else -> "A preparar pela primeira vez…"
            },
            actionLabel = if (kotlinState is ToolchainUiState.Failed) "Tentar de novo" else null,
            actionEnabled = true,
            onAction = viewModel::prepareKotlin,
        )

        Card(
            shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Plataforma Android do projeto", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text("Compile SDK: API ${AndroidSdkLevels.COMPILE_SDK}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Para C/C++ já vêm os cabeçalhos do NDK, incluindo OpenGL ES. Só precisas de importar o NDK oficial se quiseres outra versão.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Na criação do projeto podes escolher minSdk e targetSdk, ambos limitados à plataforma disponível.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                com.amatchstudio.code.ide.DialogDismissButton(onClick = onImportNdk) { Text("Importar NDK oficial") }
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
    actionLabel: String?,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    status: String = toolchainStatus(state),
) {
    val isInstalled = state is ToolchainUiState.Installed
    Card(
        shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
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

            if (actionLabel != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IdeButton(onClick = onAction, enabled = actionEnabled) {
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

private fun toolchainStatus(state: ToolchainUiState): String = when (state) {
    ToolchainUiState.NotInstalled -> "Não instalado"
    is ToolchainUiState.Downloading -> "A descarregar ${(state.fraction * 100).toInt().coerceIn(0, 100)}%"
    is ToolchainUiState.Paused -> "Pausado: ${state.reason}"
    ToolchainUiState.Extracting -> "A validar e extrair arquivos"
    ToolchainUiState.Integrating -> "A integrar e validar"
    ToolchainUiState.Installed -> "Instalação verificada"
    is ToolchainUiState.Failed -> "Falha: ${state.message}"
}
