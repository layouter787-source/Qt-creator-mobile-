package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun KeystoreScreen(viewModel: KeystoreViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var toDelete by remember { mutableStateOf<KeystoreEntry?>(null) }
    var toUnlock by remember { mutableStateOf<KeystoreEntry?>(null) }
    var exporting by remember { mutableStateOf<Pair<KeystoreEntry, Boolean>?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val request = exporting
        exporting = null
        if (uri != null && request != null) viewModel.export(request.first, uri, request.second) { message ->
            android.widget.Toast.makeText(context, com.amatchstudio.code.i18n.tr(message), android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importUri = uri }

    ScreenScaffold("Chaves de assinatura", onBack) {
        Text(
            "Uma app publicada só se atualiza com a mesma chave. Exporta uma cópia e guarda-a, com a senha, fora deste aparelho: se desinstalares a IDE, as chaves daqui desaparecem.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IdeButton(onClick = { creating = true }, enabled = !state.busy) { Text("Criar keystore") }
            IdeOutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !state.busy) { Text("Importar") }
        }
        if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (state.items.isEmpty()) {
            Text("Nenhum keystore ainda. Crie um ou importe o seu (.jks, .keystore ou .p12).")
        }
        state.items.forEach { entry ->
            Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.large), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = state.selectedId == entry.id, onClick = { viewModel.select(entry.id) })
                        Column(modifier = Modifier.weight(1f)) {
                            RawText(entry.name, style = MaterialTheme.typography.titleMedium)
                            Text("alias: ${entry.alias}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (entry.password.isEmpty()) {
                        Text("O aparelho já não consegue ler a senha guardada. A chave está inteira: basta escrever a senha outra vez.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        IdeTextButton(onClick = { toUnlock = entry }) { Text("Escrever a senha") }
                    }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IdeTextButton(onClick = { exporting = entry to false; saver.launch(exportName(entry, "keystore")) }) { Text("Exportar") }
                        IdeTextButton(onClick = { exporting = entry to true; saver.launch(exportName(entry, "pem")) }) { Text("Certificado") }
                        IdeTextButton(onClick = { viewModel.describe(entry) }) { Text("Detalhes") }
                        IdeTextButton(onClick = { toDelete = entry }) { Text("Excluir") }
                    }
                }
            }
        }
    }

    if (creating) {
        CreateKeystoreDialog(viewModel, onDismiss = { creating = false })
    }
    importUri?.let { uri ->
        ImportKeystoreDialog(viewModel, uri, onDismiss = { importUri = null })
    }
    toUnlock?.let { entry ->
        var password by remember(entry.id) { mutableStateOf("") }
        var error by remember(entry.id) { mutableStateOf<String?>(null) }
        IdeAlertDialog(
            onDismissRequest = { toUnlock = null },
            title = { RawText(entry.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IdeTextField(password, { password = it }, label = { Text("Senha do keystore") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { DialogConfirmButton(enabled = password.isNotEmpty(), onClick = { viewModel.restorePassword(entry, password) { result -> if (result == null) toUnlock = null else error = result } }) { Text("Guardar") } },
            dismissButton = { DialogDismissButton(onClick = { toUnlock = null }) { Text("Cancelar") } },
        )
    }
    toDelete?.let { entry ->
        IdeAlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Excluir \"${entry.name}\"?") },
            text = { Text("O arquivo do keystore será apagado do aparelho. Sem uma cópia, não dá para recuperá-lo.") },
            confirmButton = { DialogConfirmButton(destructive = true, onClick = { viewModel.delete(entry.id); toDelete = null }) { Text("Excluir") } },
            dismissButton = { DialogDismissButton(onClick = { toDelete = null }) { Text("Cancelar") } },
        )
    }
    state.details?.let { details ->
        IdeAlertDialog(
            onDismissRequest = viewModel::dismissDetails,
            title = { Text("Detalhes da chave") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    details.warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    SelectionContainer { RawText(details.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            },
            dismissButton = { DialogDismissButton(onClick = { copyToClipboard(context, "certificado", details.text) }) { Text("Copiar") } },
            confirmButton = { DialogConfirmButton(onClick = viewModel::dismissDetails) { Text("Fechar") } },
        )
    }
}

private fun exportName(entry: KeystoreEntry, extension: String) =
    entry.name.map { if (it.isLetterOrDigit() || it in "._-") it else '-' }.joinToString("").trim('-', '.').ifBlank { "chave" } + ".$extension"

@Composable
private fun CreateKeystoreDialog(viewModel: KeystoreViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("Minha chave") }
    var alias by remember { mutableStateOf("key0") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var keySize by remember { mutableStateOf(2048) }
    var commonName by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("") }
    var country by remember { mutableStateOf("") }
    var years by remember { mutableStateOf("25") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    IdeAlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Criar keystore") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IdeTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(alias, { alias = it }, label = { Text("Alias da chave") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(password, { password = it }, label = { Text("Senha (mín. 6)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                IdeTextField(confirmation, { confirmation = it }, label = { Text("Repete a senha") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Text("Tamanho da chave RSA", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2048, 3072, 4096).forEach { size -> IdeChip(keySize == size, { keySize = size }, { RawText("$size") }) }
                }
                IdeTextField(commonName, { commonName = it }, label = { Text("Nome do titular (CN)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(org, { org = it }, label = { Text("Organização (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(country, { country = it }, label = { Text("País, 2 letras (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(years, { years = it.filter { c -> c.isDigit() }.take(3) }, label = { Text("Validade (anos)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (working) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            DialogConfirmButton(enabled = !working, onClick = {
                working = true
                error = null
                viewModel.create(name, alias.trim(), password, commonName, org, country, years.toIntOrNull() ?: 0, keySize, confirmation) { result ->
                    working = false
                    if (result == null) onDismiss() else error = result
                }
            }) { Text("Criar") }
        },
        dismissButton = { DialogDismissButton(enabled = !working, onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ImportKeystoreDialog(viewModel: KeystoreViewModel, uri: Uri, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("Keystore importado") }
    var alias by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var keyPassword by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    IdeAlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Importar keystore") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IdeTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(alias, { alias = it }, label = { Text("Alias (opcional: primeira chave)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(password, { password = it }, label = { Text("Senha do keystore") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                IdeTextField(keyPassword, { keyPassword = it }, label = { Text("Senha da chave (opcional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Text("Deixe a senha da chave vazia quando for igual à senha do keystore. A importação converte o ficheiro para PKCS12 compatível com o assinador do Android.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (working) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            DialogConfirmButton(enabled = !working, onClick = {
                working = true
                error = null
                viewModel.import(uri, name, alias.trim(), password, keyPassword.ifBlank { password }) { result ->
                    working = false
                    if (result == null) onDismiss() else error = result
                }
            }) { Text("Importar") }
        },
        dismissButton = { DialogDismissButton(enabled = !working, onClick = onDismiss) { Text("Cancelar") } },
    )
}
