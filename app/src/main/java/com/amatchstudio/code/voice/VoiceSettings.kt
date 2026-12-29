package com.amatchstudio.code.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amatchstudio.code.i18n.AppLanguage
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.ide.DialogConfirmButton
import com.amatchstudio.code.ide.DialogDismissButton
import com.amatchstudio.code.ide.IdeAlertDialog
import com.amatchstudio.code.ide.IdeTextButton

/** Escolher quem transcreve. Mostra o que falta a cada opção, e só deixa ditar com uma que esteja pronta. */
@Composable
fun VoiceSourceDialog(onDismiss: () -> Unit, onDictate: () -> Unit) {
    val context = LocalContext.current
    val language = remember { AppLanguage.speechTag() }
    val progress by VoiceModels.progress.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(VoiceSource.chosen(context) ?: VoiceSource.ready(context, language) ?: VoiceSource.ANDROID) }
    val missing = remember(selected, progress) { selected.missing(context, language) }
    val model = remember(progress) { VoiceModels.forLanguage(context, language) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    IdeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Microfone") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VoiceSource.entries.forEach { source ->
                    Row(Modifier.fillMaxWidth().selectable(selected == source, role = Role.RadioButton) {
                        selected = source
                        // Uma opção por preparar não substitui a que está a funcionar.
                        if (source.missing(context, language) == null) VoiceSource.choose(context, source)
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected == source, null, Modifier.padding(end = 12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(source.label, style = MaterialTheme.typography.titleSmall)
                            Text(source.detail, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                }
                missing?.takeIf { selected != VoiceSource.OFFLINE || progress == null }?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (selected == VoiceSource.OFFLINE && model != null) {
                    if (missing != null && !VoiceModels.hasEnoughMemory(context)) Text("Este telemóvel tem pouca memória para este modelo. Pode ficar lento ou fechar outras aplicações.", style = MaterialTheme.typography.bodySmall, color = muted)
                    progress?.takeIf { it.error == null }?.let {
                        LinearProgressIndicator({ it.fraction }, Modifier.fillMaxWidth())
                        Text(tr(if (it.extracting) "A instalar…" else "A descarregar…") + " ${(it.fraction * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    }
                    progress?.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (missing == null) IdeTextButton(onClick = { VoiceModels.remove(context, model); selected = VoiceSource.ANDROID; VoiceSource.choose(context, selected) }) { Text("Apagar o modelo") }
                }
            }
        },
        confirmButton = {
            val downloading = progress != null && progress?.error == null
            if (selected == VoiceSource.OFFLINE && model != null && missing != null) DialogConfirmButton(enabled = !downloading, onClick = { VoiceSource.choose(context, selected); VoiceModels.download(context, model) }) {
                Text(tr("Descarregar") + " ${VoiceModels.downloadBytes(context, model) / 1_000_000} MB")
            } else DialogConfirmButton(enabled = missing == null, onClick = { VoiceSource.choose(context, selected); onDictate() }) { Text("Ditar") }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text("Fechar") } },
    )
}
