package com.qtcreatormobile.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qtcreatormobile.app.ide.IdeApp
import com.qtcreatormobile.app.ide.IdeTheme
import com.qtcreatormobile.app.ide.IdeViewModel
import com.qtcreatormobile.app.ide.copyToClipboard
import com.qtcreatormobile.app.home.SoraTextMate

class MainActivity : ComponentActivity() {

    private val ideViewModel: IdeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Se a execucao anterior terminou em falha, nao reabre o ultimo projeto sozinho
        // e mostra o relatorio para que o utilizador possa recuperar o trabalho.
        val crashAtLaunch = CrashLog.pending(this)
        CrashLog.event(this, "abriu o app")
        // Preparar tema e gramáticas TextMate durante o arranque, antes de o utilizador abrir código.
        SoraTextMate.warmUp(applicationContext)
        setContent {
            val appearance by ideViewModel.settings.appearance.collectAsStateWithLifecycle()
            var crash by remember { mutableStateOf(crashAtLaunch) }

            IdeTheme(appearance.accent, appearance.amoled) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // A IDE abre sem instalar Clang/NDK globalmente. Cada build prepara
                    // apenas as ferramentas requeridas pelas linguagens do projecto.
                    IdeApp(ideViewModel, restoreLast = crashAtLaunch == null)

                    crash?.let { report ->
                        AlertDialog(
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
                                TextButton(onClick = {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, report)
                                    }
                                    startActivity(Intent.createChooser(send, "Enviar relatório"))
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

@androidx.compose.runtime.Composable
private fun Row2(onCopy: () -> Unit, onSafeMode: () -> Unit, onClose: () -> Unit) {
    androidx.compose.foundation.layout.Column {
        TextButton(onClick = onCopy) { Text("Copiar") }
        TextButton(onClick = onSafeMode) { Text("Modo seguro (sem realce)") }
        TextButton(onClick = onClose) { Text("Fechar") }
    }
}
