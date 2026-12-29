package com.amatchstudio.code.ide

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.i18n.RawText
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.projectmodel.ProjectModelLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Tudo o que se decide antes de publicar: a versão e a chave. */
@Composable
fun ReleaseDialog(project: File, bundle: Boolean, viewModel: IdeViewModel, onOpenKeys: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { KeystoreStore(context) }
    val keys = remember { store.list() }
    val installedState = androidx.compose.runtime.produceState<AppSigning.Installed>(AppSigning.Installed.None) {
        value = withContext(Dispatchers.IO) { AppSigning.packageOf(project)?.let { AppSigning.installed(context, it, keys) } ?: AppSigning.Installed.None }
    }
    val model = remember { runCatching { ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(project)) } }
    var name by remember { mutableStateOf(model.getOrNull()?.version ?: "1.0") }
    var code by remember { mutableStateOf((model.getOrNull()?.let { AppSigning.nextCode(it.versionCode, store.releasedCode(it.packageName)) } ?: 1).toString()) }
    var keyId by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) { store.entryFor(project)?.id }
        if (keyId == null) keyId = found
    }
    var error by remember { mutableStateOf(model.exceptionOrNull()?.message) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    IdeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (bundle) "AAB assinado" else "APK assinado") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (bundle) "O formato que a Google Play pede. Não se instala diretamente no telemóvel." else "Para instalar no telemóvel ou distribuir fora da Google Play.",
                    style = MaterialTheme.typography.bodySmall, color = muted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IdeTextField(name, { name = it }, label = { Text("Versão") }, singleLine = true, modifier = Modifier.weight(1f))
                    IdeTextField(code, { code = it.filter(Char::isDigit).take(10) }, label = { Text("Número") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("O número tem de subir em cada versão que publicares.", style = MaterialTheme.typography.bodySmall, color = muted)
                Text("Chave de assinatura", style = MaterialTheme.typography.labelLarge)
                if (keys.isEmpty()) Text("Ainda não tens nenhuma chave.", style = MaterialTheme.typography.bodySmall, color = muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEach { key -> IdeChip(keyId == key.id, { keyId = key.id }, { RawText(key.name) }) }
                    IdeTextButton(onClick = onOpenKeys) { Text(if (keys.isEmpty()) "Criar ou importar" else "Gerir chaves") }
                }
                AppSigning.warning(installedState.value, keyId)?.let { Text(it, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            DialogConfirmButton(enabled = keyId != null && model.isSuccess, onClick = {
                val number = code.toIntOrNull()
                error = if (number == null) "O número da versão não é válido." else viewModel.setVersion(number, name)
                val key = keyId
                if (error == null && key != null) {
                    store.useFor(project, key)
                    viewModel.build(BuildVariant.RELEASE, installAfter = false, bundle = bundle)
                    onDismiss()
                }
            }) { Text("Compilar") }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** O que fazer com o ficheiro que a compilação deixou. */
@Composable
fun BuildOutputActions(output: File) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            val message = withContext(Dispatchers.IO) {
                try {
                    val copied = (context.contentResolver.openOutputStream(uri, "wt") ?: error("o destino não abriu")).use { out -> output.inputStream().use { it.copyTo(out) } }
                    check(copied == output.length()) { "a cópia ficou incompleta" }
                    "Ficheiro guardado."
                } catch (failure: Exception) {
                    "Falha ao guardar: ${failure.message ?: failure.javaClass.simpleName}"
                }
            }
            Toast.makeText(context, tr(message), Toast.LENGTH_LONG).show()
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (output.extension == "apk") IdeTextButton(onClick = { installApk(context, output) }) { Text("Instalar") }
        IdeTextButton(onClick = { saver.launch(output.name) }) { Text("Guardar em…") }
        IdeTextButton(onClick = { shareBuild(context, output) }) { Text("Partilhar") }
        val size = remember(output, output.lastModified()) { "%.1f MB".format(output.length() / 1_048_576.0) }
        RawText("${output.name} · $size", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
