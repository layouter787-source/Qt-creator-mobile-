package com.amatchstudio.code.ai

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amatchstudio.code.i18n.AppLanguage
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.i18n.tr
import com.amatchstudio.code.ide.DialogConfirmButton
import com.amatchstudio.code.ide.DialogDismissButton
import com.amatchstudio.code.ide.IdeAlertDialog
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.voice.Dictation
import com.amatchstudio.code.voice.Transcript
import com.amatchstudio.code.voice.VoiceModels

/** A caixa de mensagem: escrever, ditar, enviar, parar e escolher quanto o agente pode fazer sozinho. */
@Composable
fun ChatComposer(
    /** Lido só aqui dentro, para escrever não redesenhar a conversa inteira. */
    readInput: () -> String,
    onInput: (String) -> Unit,
    working: Boolean,
    enabled: Boolean,
    mode: AgentMode,
    onMode: (AgentMode) -> Unit,
    placeholder: String,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    plusMenu: @Composable (dismiss: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val input = readInput()
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val dictation by Dictation.state.collectAsStateWithLifecycle()
    val dictating = dictation.phase != Dictation.Phase.IDLE
    var askDownload by remember { mutableStateOf(false) }
    val latestInput by rememberUpdatedState(input)
    val latestOnInput by rememberUpdatedState(onInput)

    val startDictation = {
        val language = AppLanguage.speechTag()
        if (VoiceModels.isInstalled(context, VoiceModels.forLanguage(language))) Dictation.start(context, language) else askDownload = true
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startDictation() else Toast.makeText(context, tr("Para ditar, permite o microfone nas definições do Android."), Toast.LENGTH_LONG).show()
    }
    LaunchedEffect(dictation.error) {
        val error = dictation.error ?: return@LaunchedEffect
        // O que já foi dito não se perde por o microfone falhar a meio.
        if (dictation.transcript.full.isNotBlank()) latestOnInput(Transcript.join(latestInput, dictation.transcript.full))
        Dictation.cancel()
        Toast.makeText(context, tr(error), Toast.LENGTH_LONG).show()
    }
    DisposableEffect(Unit) { onDispose { Dictation.cancel() } }
    if (dictating) {
        val view = LocalView.current
        DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
        androidx.activity.compose.BackHandler { Dictation.cancel() }
    }

    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(IdeUiMetrics.Chat.composerRadius), color = colors.surfaceContainerHigh, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column {
            if (dictating) DictationText(input, dictation) else BasicTextField(
                value = input,
                onValueChange = onInput,
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 6.dp).onPreviewKeyEvent { event ->
                    if (event.key == Key.Enter && !event.isShiftPressed) { if (event.type == KeyEventType.KeyUp) onSend(input); true } else false
                },
                textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp, lineHeight = 23.sp),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                keyboardActions = KeyboardActions(onSend = { onSend(input) }),
                maxLines = 7,
                decorationBox = { inner ->
                    Box { if (input.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, fontSize = 16.sp); inner() }
                },
            )
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (dictating) {
                    RoundButton(IdeIcons.close, "Cancelar ditado", colors.surfaceContainerHighest, colors.onSurface) { Dictation.cancel() }
                    Waveform(dictation.levels, Modifier.weight(1f).height(36.dp).padding(horizontal = 10.dp))
                    val listening = dictation.phase == Dictation.Phase.LISTENING
                    RoundButton(IdeIcons.stop, "Parar e rever", colors.surfaceContainerHighest, colors.onSurface, enabled = listening) {
                        Dictation.finish { spoken -> latestOnInput(Transcript.join(latestInput, spoken)) }
                    }
                    RoundButton(IdeIcons.arrowUp, "Enviar mensagem", colors.primary, colors.onPrimary, enabled = listening) {
                        Dictation.finish { spoken -> onSend(Transcript.join(latestInput, spoken)) }
                    }
                } else {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        RoundButton(IdeIcons.add, "Adicionar", Color.Transparent, colors.onSurfaceVariant) { menu = true }
                        DropdownMenu(menu, { menu = false }) { plusMenu { menu = false } }
                    }
                    ModeChip(mode, onMode)
                    Spacer(Modifier.weight(1f))
                    RoundButton(IdeIcons.mic, "Ditar", Color.Transparent, colors.onSurfaceVariant, enabled = enabled) {
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startDictation() else permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    if (working && input.isBlank()) RoundButton(IdeIcons.stop, "Parar geração", colors.surfaceContainerHighest, colors.onSurface, onClick = onStop)
                    else RoundButton(IdeIcons.arrowUp, "Enviar mensagem", colors.primary, colors.onPrimary, enabled = enabled && input.isNotBlank()) { onSend(input) }
                }
            }
        }
    }
    if (askDownload) VoiceDownloadDialog(onDismiss = { askDownload = false }, onReady = { askDownload = false; startDictation() })
}

/** O texto certo na cor normal e a frase a meio mais apagada, porque ainda pode mudar. */
@Composable
private fun DictationText(before: String, state: Dictation.State) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val confirmed = Transcript.join(before, state.transcript.confirmed)
    val tentative = state.transcript.tentative
    LaunchedEffect(confirmed.length, tentative.length, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Box(Modifier.fillMaxWidth().heightIn(min = 72.dp, max = 190.dp).verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 6.dp)) {
        if (confirmed.isEmpty() && tentative.isEmpty()) {
            Text(
                when (state.phase) {
                    Dictation.Phase.LOADING -> "Podes falar. A preparar a transcrição…"
                    Dictation.Phase.FINISHING -> "A acabar a transcrição…"
                    else -> "A ouvir…"
                }, color = colors.onSurfaceVariant, fontSize = 16.sp,
            )
        } else androidx.compose.material3.Text(
            buildAnnotatedString {
                append(confirmed)
                val gap = Transcript.join(confirmed, tentative).length - confirmed.length - tentative.length
                if (gap > 0) append(" ")
                withStyle(SpanStyle(color = colors.onSurfaceVariant.copy(alpha = 0.75f))) { append(tentative) }
            }, color = colors.onSurface, fontSize = 16.sp, lineHeight = 23.sp,
        )
    }
}

@Composable
private fun Waveform(levels: List<Float>, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) {
        val step = size.width / Dictation.LEVELS
        val bar = step * 0.5f
        for (index in 0 until Dictation.LEVELS) {
            val level = levels.getOrElse(index - (Dictation.LEVELS - levels.size)) { 0f }
            val height = maxOf(bar, size.height * level)
            drawRoundRect(
                color.copy(alpha = if (level > 0.06f) 1f else 0.45f), Offset(index * step + (step - bar) / 2, (size.height - height) / 2), Size(bar, height), CornerRadius(bar / 2),
            )
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, background: Color, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(CircleShape).background(if (enabled) background else background.copy(alpha = background.alpha * 0.4f)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(20.dp), tint = if (enabled) tint else tint.copy(alpha = 0.45f)) }
}

@Composable
private fun ModeChip(mode: AgentMode, onMode: (AgentMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(if (mode == AgentMode.ASK) Color.Transparent else colors.primary.copy(alpha = 0.16f)).clickable { open = true }.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(mode.label, style = MaterialTheme.typography.labelLarge, color = if (mode == AgentMode.ASK) colors.onSurfaceVariant else colors.primary, maxLines = 1)
            Icon(IdeIcons.caretDown, null, Modifier.size(12.dp), tint = colors.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            AgentMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(option.label, style = MaterialTheme.typography.titleSmall, color = if (option == mode) colors.primary else colors.onSurface)
                            Text(option.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    },
                    onClick = { open = false; onMode(option) },
                )
            }
        }
    }
}

@Composable
private fun VoiceDownloadDialog(onDismiss: () -> Unit, onReady: () -> Unit) {
    val context = LocalContext.current
    val model = remember { VoiceModels.forLanguage(AppLanguage.speechTag()) }
    val progress by VoiceModels.progress.collectAsStateWithLifecycle()
    var started by remember { mutableStateOf(progress != null) }
    LaunchedEffect(progress) {
        if (started && progress == null) if (VoiceModels.isInstalled(context, model)) onReady() else started = false
    }
    val running = progress?.takeIf { it.error == null }
    IdeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Transcrição de voz") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("O microfone transcreve em tempo real dentro do teu telemóvel, com pontuação e sem internet. A tua voz nunca sai daqui.")
                Text(tr("É preciso descarregar o modelo uma vez:") + " ${model.archiveBytes / 1_000_000} MB.")
                if (!VoiceModels.hasEnoughMemory(context)) Text("Este telemóvel tem pouca memória para este modelo. Pode ficar lento ou fechar outras aplicações.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                running?.let {
                    LinearProgressIndicator({ it.fraction }, Modifier.fillMaxWidth())
                    Text(tr(if (it.extracting) "A instalar…" else "A descarregar…") + " ${(it.fraction * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
                progress?.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (running == null) DialogConfirmButton(onClick = { started = true; VoiceModels.download(context, model) }) { Text(if (progress?.error != null) "Tentar outra vez" else "Descarregar") }
            else DialogConfirmButton(onClick = onDismiss) { Text("Continuar em segundo plano") }
        },
        dismissButton = {
            DialogDismissButton(onClick = { VoiceModels.cancelDownload(); onDismiss() }) { Text("Cancelar") }
        },
    )
}
