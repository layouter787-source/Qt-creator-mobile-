package com.amatchstudio.code

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.ide.IdeAlertDialog
import com.amatchstudio.code.ide.DialogConfirmButton
import com.amatchstudio.code.ide.DialogDismissButton
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amatchstudio.code.ide.IdeApp
import com.amatchstudio.code.ide.IdeTheme
import com.amatchstudio.code.ide.IdeViewModel
import com.amatchstudio.code.ide.copyToClipboard
import com.amatchstudio.code.ndk.NdkImportViewModel
import com.amatchstudio.code.toolchain.ToolchainUiState
import com.amatchstudio.code.toolchain.ToolchainViewModel
import com.amatchstudio.code.projectmodel.Language

class MainActivity : ComponentActivity() {

    private val toolchainViewModel: ToolchainViewModel by viewModels()
    private val ideViewModel: IdeViewModel by viewModels()
    private val ndkImportViewModel: NdkImportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        // Se a execucao anterior terminou em falha, nao reabre o ultimo projeto sozinho (evita
        // um ciclo de falhas) e mostra o relatorio do erro.
        val crashAtLaunch = CrashLog.pending(this)
        CrashLog.event(this, "abriu o app")
        setContent {
            val cppState by toolchainViewModel.state(Language.CPP).collectAsStateWithLifecycle()
            val appearance by ideViewModel.settings.appearance.collectAsStateWithLifecycle()
            var crash by remember { mutableStateOf(crashAtLaunch) }

            // As ferramentas instalam-se em segundo plano; a IDE abre logo.
            LaunchedEffect(Unit) {
                if (cppState is ToolchainUiState.NotInstalled) {
                    toolchainViewModel.startCppSetupIfFree()
                }
            }

            val direction = if (com.amatchstudio.code.i18n.AppLanguage.isRightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
            IdeTheme(appearance.accent, appearance.amoled, appearance.themeId) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    IdeApp(
                        ideViewModel, toolchainViewModel, ndkImportViewModel,
                        restoreLast = crashAtLaunch == null,
                    )

                    com.amatchstudio.code.ai.BrowserPanel()

                    crash?.let { report ->
                        IdeAlertDialog(
                            onDismissRequest = {},
                            title = { Text("O app fechou na última vez") },
                            text = {
                                SelectionContainer {
                                    Text(
                                        report.take(3500),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        modifier = Modifier.verticalScroll(rememberScrollState()),
                                    )
                                }
                            },
                            confirmButton = {
                                DialogConfirmButton(onClick = {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, report)
                                    }
                                    startActivity(Intent.createChooser(send, tr("Enviar relatório")))
                                }) { Text("Compartilhar") }
                            },
                            dismissButton = {
                                Row2(
                                    onCopy = { copyToClipboard(this@MainActivity, "falha", report) },
                                    onSafeMode = {
                                        ideViewModel.settings.update { it.copy(syntaxHighlight = false) }
                                        CrashLog.dismiss(this@MainActivity)
                                        crash = null
                                    },
                                    onClose = {
                                        CrashLog.dismiss(this@MainActivity)
                                        crash = null
                                    },
                                )
                            },
                        )
                    }
                }
            }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun Row2(onCopy: () -> Unit, onSafeMode: () -> Unit, onClose: () -> Unit) {
    androidx.compose.foundation.layout.Column {
        DialogDismissButton(onClick = onCopy) { Text("Copiar") }
        DialogDismissButton(onClick = onSafeMode) { Text("Modo seguro (sem realce)") }
        DialogDismissButton(onClick = onClose) { Text("Fechar") }
    }
}
