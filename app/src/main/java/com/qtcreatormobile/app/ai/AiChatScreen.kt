package com.qtcreatormobile.app.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qtcreatormobile.aiclient.ApiFormat
import com.qtcreatormobile.aiclient.ChatMessage
import com.qtcreatormobile.aiclient.MarkdownBlocks
import com.qtcreatormobile.aiclient.MessageBlock
import com.qtcreatormobile.aiclient.ProviderConfig
import com.qtcreatormobile.aiclient.ProviderPresets
import com.qtcreatormobile.app.ide.copyToClipboard
import com.qtcreatormobile.app.ide.IdeIcons
import java.util.UUID
import java.util.Locale
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tela cheia do assistente de IA. Os callbacks ligam as respostas ao editor. */
@Composable
fun AiChatScreen(
    viewModel: AiViewModel,
    fileName: String?,
    fileText: () -> String?,
    projectRoot: File? = null,
    onWorkspaceChanged: () -> Unit = {},
    onBuildProject: suspend (String) -> String = { "Build indisponível." },
    onInsert: (String) -> Unit,
    onReplaceFile: (String) -> Unit,
    onClose: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var voiceConversation by remember { mutableStateOf(false) }
    var voiceResponsePending by remember { mutableStateOf(false) }
    val restartVoiceInput = remember { AtomicReference<(() -> Unit)?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    val speechOutput = remember(context) {
        TextToSpeech(context) { status ->
            Handler(Looper.getMainLooper()).post {
                ttsReady = status == TextToSpeech.SUCCESS
            }
        }
    }
    LaunchedEffect(ttsReady) {
        if (ttsReady) {
            val languageStatus = speechOutput.setLanguage(Locale("pt", "PT"))
            if (languageStatus < TextToSpeech.LANG_AVAILABLE) ttsReady = false
        }
    }
    DisposableEffect(speechOutput) {
        speechOutput.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                Handler(Looper.getMainLooper()).post { speaking = true }
            }
            override fun onDone(utteranceId: String?) {
                Handler(Looper.getMainLooper()).post {
                    speaking = false
                    if (utteranceId?.startsWith("amatch-live-") == true && voiceConversation) {
                        restartVoiceInput.get()?.invoke()
                    }
                }
            }
            override fun onError(utteranceId: String?) {
                Handler(Looper.getMainLooper()).post {
                    speaking = false
                    if (utteranceId?.startsWith("amatch-live-") == true && voiceConversation) {
                        restartVoiceInput.get()?.invoke()
                    }
                }
            }
        })
        onDispose {
            speechOutput.stop()
            speechOutput.shutdown()
        }
    }
    val speakResponse: (String) -> Unit = { raw ->
        if (speechOutput.isSpeaking) {
            speechOutput.stop()
            speaking = false
        } else if (ttsReady) {
            val spoken = AiUiPayloadParser.parse(raw).text
                .replace(Regex("(?s)```.*?```"), " bloco de código omitido ")
                .replace(Regex("[*_#]"), " ")
                .take(4_000)
            if (spoken.isNotBlank()) {
                speechOutput.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "amatch-${UUID.randomUUID()}")
            }
        } else {
            Toast.makeText(context, "A síntese de voz em português ainda não está pronta neste aparelho.", Toast.LENGTH_SHORT).show()
        }
    }
    var showProviders by remember { mutableStateOf(false) }
    var showSkills by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var orchestratorEnabled by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var recorder by remember { mutableStateOf<NativeVoiceRecorder?>(null) }
    var liveSpeech by remember { mutableStateOf<LiveSpeechInput?>(null) }
    var liveSpeechBase by remember { mutableStateOf("") }
    var documentAttachment by remember { mutableStateOf<ExtractedDocument?>(null) }
    var documentLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            documentLoading = true
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val name = context.contentResolver.query(
                            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "documento"
                        DocumentTextExtractor.extract(context, uri, name)
                    }
                }
                documentLoading = false
                result.onSuccess { extracted ->
                    documentAttachment = extracted
                    Toast.makeText(
                        context,
                        "Documento extraído localmente: ${extracted.format} · ${extracted.text.length} caracteres" +
                            if (extracted.truncated) " · texto limitado" else "",
                        Toast.LENGTH_LONG,
                    ).show()
                }.onFailure { error ->
                    Toast.makeText(
                        context,
                        "Não foi possível analisar o documento: ${error.message ?: error.javaClass.simpleName}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }
    val startRecording: () -> Unit = {
        runCatching {
            NativeVoiceRecorder(context).also { native ->
                native.start()
                recorder = native
            }
        }.onFailure {
            Toast.makeText(context, "Não foi possível iniciar o microfone: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }
    val startVoiceInput: () -> Unit = {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            startRecording()
        } else {
            liveSpeechBase = input.trim()
            val session = LiveSpeechInput(
                context = context,
                onPartial = { partial ->
                    input = listOf(liveSpeechBase, partial).filter { it.isNotBlank() }.joinToString(" ")
                },
                onResult = { finalText ->
                    liveSpeech?.close()
                    liveSpeech = null
                    if (voiceConversation) {
                        voiceResponsePending = true
                        viewModel.send(
                            finalText,
                            documentAttachment?.name ?: fileName,
                            documentAttachment?.text ?: fileText(),
                            projectRoot,
                            onBuildProject,
                            orchestratorEnabled = orchestratorEnabled,
                        )
                    } else {
                        input = listOf(liveSpeechBase, finalText).filter { it.isNotBlank() }.joinToString(" ")
                    }
                },
                onError = { message ->
                    liveSpeech?.close()
                    liveSpeech = null
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                },
            )
            liveSpeech = session
            runCatching { session.start("pt-PT") }.onFailure { error ->
                session.close()
                liveSpeech = null
                Toast.makeText(context, "Não foi possível iniciar ditado em tempo real: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    restartVoiceInput.set(startVoiceInput)
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceInput()
        else {
            voiceConversation = false
            Toast.makeText(context, "É necessária permissão para usar o microfone.", Toast.LENGTH_SHORT).show()
        }
    }
    val listState = rememberLazyListState()
    var previousSendState by remember { mutableStateOf(false) }
    LaunchedEffect(state.sending) {
        if (previousSendState && !state.sending) {
            onWorkspaceChanged()
            if (voiceResponsePending && voiceConversation) {
                voiceResponsePending = false
                val response = state.messages.lastOrNull { it.role == ChatMessage.ASSISTANT }?.text.orEmpty()
                val spoken = AiUiPayloadParser.parse(response).text
                    .replace(Regex("(?s)\\x60\\x60\\x60.*?\\x60\\x60\\x60"), " bloco de código omitido ")
                    .replace(Regex("[*_#]"), " ")
                    .take(4_000)
                if (state.error == null && spoken.isNotBlank() && ttsReady) {
                    speechOutput.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "amatch-live-${UUID.randomUUID()}")
                } else {
                    if (state.error != null) {
                        Toast.makeText(context, "A resposta por voz foi interrompida: ${state.error}", Toast.LENGTH_LONG).show()
                    }
                    startVoiceInput()
                }
            }
        }
        previousSendState = state.sending
    }

    DisposableEffect(Unit) {
        onDispose { recorder?.cancel(); liveSpeech?.close() }
    }

    BackHandler(enabled = showHistory) { showHistory = false }

    if (showProviders) {
        BackHandler { showProviders = false }
        AiProvidersScreen(state = state, viewModel = viewModel, onBack = { showProviders = false })
        return
    }
    if (showSkills) {
        BackHandler { showSkills = false }
        AgentSkillsScreen(onBack = { showSkills = false })
        return
    }

    val lastLength = state.messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(state.messages.size, lastLength) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.lastIndex)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFFFFFFF)) {
        Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar ao editor", tint = Color(0xFF202124)) }
                Text("Qt Creator Mobile", modifier = Modifier.weight(1f), color = Color(0xFF171717), style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                FilterChip(
                    selected = voiceConversation,
                    onClick = {
                        if (voiceConversation) {
                            voiceConversation = false
                            voiceResponsePending = false
                            liveSpeech?.close()
                            liveSpeech = null
                            recorder?.cancel()
                            recorder = null
                            speechOutput.stop()
                        } else if (state.providers.isNotEmpty()) {
                            voiceConversation = true
                            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                startVoiceInput()
                            } else {
                                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        } else {
                            showProviders = true
                        }
                    },
                    label = { Text(if (voiceConversation) "Terminar voz" else "Voz ao vivo") },
                )
                FilterChip(
                    selected = orchestratorEnabled,
                    onClick = {
                        if (LocalAgentOrchestrator.isApiAvailable(state.providers)) {
                            orchestratorEnabled = !orchestratorEnabled
                        } else {
                            showProviders = true
                        }
                    },
                    label = { Text("Auto") },
                )
                Box {
                    IconButton(onClick = { moreMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Mais opções", tint = Color(0xFF202124)) }
                    DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        DropdownMenuItem(text = { Text("Provedores de IA") }, onClick = { moreMenu = false; showProviders = true })
                        DropdownMenuItem(text = { Text("Skills do agente") }, onClick = { moreMenu = false; showSkills = true })
                        DropdownMenuItem(text = { Text("Limpar conversa") }, enabled = state.messages.isNotEmpty(), onClick = { moreMenu = false; viewModel.clearChat() })
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (state.providers.isEmpty()) {
                    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Conecte uma IA", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Usa os provedores API já configurados, incluindo OpenAI, Anthropic, OpenRouter, NVIDIA ou gateways compatíveis. Sua chave fica cifrada no aparelho.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { showProviders = true }) { Text("Configurar provedor") }
                    }
                } else if (state.messages.isEmpty()) {
                    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Pergunte sobre seu código", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Com \"Arquivo atual\" ligado, a IA lê o arquivo aberto no editor. Nos blocos de código você pode copiar, inserir no cursor ou substituir o arquivo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(state.messages, key = { _, m -> m.id }) { _, message ->
                            MessageBubble(message, onInsert, onReplaceFile, fileName != null, speakResponse, ttsReady, speaking)
                        }
                    }
                }
            }

            if (state.routingStatus != null) {
                Text(
                    "Rota automática: " + state.routingStatus.orEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            if (state.agentPlan.isNotEmpty() || state.agentStatus != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Plano do agente", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            state.agentStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                        }
                        state.agentPlan.forEachIndexed { index, step ->
                            val stepState = state.agentPlanStates.getOrNull(index) ?: "PENDING"
                            val marker = when (stepState) {
                                "WORKING" -> "…"
                                "DONE" -> "✓"
                                "FAILED" -> "!"
                                "WAITING_APPROVAL" -> "◷"
                                else -> "○"
                            }
                            val markerColor = when (stepState) {
                                "FAILED" -> MaterialTheme.colorScheme.error
                                "DONE" -> MaterialTheme.colorScheme.primary
                                "WORKING", "WAITING_APPROVAL" -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(marker, style = MaterialTheme.typography.bodySmall, color = markerColor)
                                Text("${index + 1}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                Text(step, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            state.error?.let { error ->
                Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(error, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    IconButton(onClick = viewModel::dismissError) { Icon(Icons.Default.Close, contentDescription = "Fechar aviso") }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.includeWorkspace && projectRoot != null,
                    onClick = { viewModel.setIncludeWorkspace(!state.includeWorkspace) },
                    enabled = projectRoot != null,
                    label = { Text(if (projectRoot != null) "Workspace: " + projectRoot.name else "Sem projeto aberto", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                val selectedDocumentName = documentAttachment?.name
                val contextFileName = selectedDocumentName ?: fileName
                FilterChip(
                    selected = state.includeFile && contextFileName != null,
                    onClick = { viewModel.setIncludeFile(!state.includeFile) },
                    enabled = contextFileName != null,
                    label = {
                        Text(
                            when {
                                documentLoading -> "A analisar documento…"
                                selectedDocumentName != null -> "Anexo: $selectedDocumentName"
                                fileName != null -> "Ficheiro: $fileName"
                                else -> "Sem ficheiro/documento"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                if (documentAttachment != null) {
                    TextButton(onClick = { documentAttachment = null }) { Text("Remover anexo") }
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                shape = RoundedCornerShape(30.dp),
                color = Color(0xFFF1F1F1),
            ) {
                Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    IconButton(onClick = { viewModel.clearChat(); input = "" }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Add, contentDescription = "Nova conversa", tint = Color(0xFF333333))
                    }
                    IconButton(
                        onClick = { documentPicker.launch(arrayOf("*/*")) },
                        enabled = !documentLoading && !state.sending,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Anexar documento", tint = Color(0xFF333333))
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 10.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFF171717), fontSize = 16.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF444444)),
                        decorationBox = { inner ->
                            Box {
                                if (input.isEmpty()) Text("Perguntar ao Qt Creator Mobile", color = Color(0xFF777777), fontSize = 15.sp)
                                inner()
                            }
                        },
                    )
                    IconButton(
                        onClick = {
                            val live = liveSpeech
                            val activeRecorder = recorder
                            when {
                                live != null -> live.stop()
                                activeRecorder != null -> {
                                    recorder = null
                                    val audioFile = runCatching { activeRecorder.stop() }.getOrNull()
                                    if (audioFile == null) {
                                        Toast.makeText(context, "A gravação não foi concluída.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        viewModel.transcribeVoiceRecording(audioFile) { transcript ->
                                            if (voiceConversation) {
                                                voiceResponsePending = true
                                                viewModel.send(
                                                    transcript,
                                                    documentAttachment?.name ?: fileName,
                                                    documentAttachment?.text ?: fileText(),
                                                    projectRoot,
                                                    onBuildProject,
                                                    orchestratorEnabled = orchestratorEnabled,
                                                )
                                            } else {
                                                input = listOf(input.trim(), transcript.trim()).filter { it.isNotBlank() }.joinToString(" ")
                                            }
                                        }
                                    }
                                }
                                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startVoiceInput()
                                else -> microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        enabled = !state.transcribing,
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(
                            if (recorder != null || liveSpeech != null) Color(0xFFB42318) else Color.Transparent,
                        ),
                    ) {
                        Icon(
                            if (recorder != null || liveSpeech != null) Icons.Default.Close else IdeIcons.mic,
                            contentDescription = when {
                                liveSpeech != null -> "Terminar ditado"
                                recorder != null -> "Parar gravação"
                                else -> "Ditado por voz"
                            },
                            tint = if (recorder != null || liveSpeech != null) Color.White else Color(0xFF333333),
                        )
                    }
                    if (state.transcribing) {
                        Text("A transcrever…", color = Color(0xFF555555), fontSize = 11.sp)
                    }
                    if (state.sending) {
                        IconButton(onClick = viewModel::stop, modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF333333))) {
                            Icon(Icons.Default.Close, contentDescription = "Parar", tint = Color.White)
                        }
                    } else if (input.isNotBlank()) {
                        IconButton(
                            onClick = {
                                val text = input
                                input = ""
                                viewModel.send(
                                    text, documentAttachment?.name ?: fileName, documentAttachment?.text ?: fileText(), projectRoot, onBuildProject,
                                    orchestratorEnabled = orchestratorEnabled,
                                )
                            },
                            enabled = state.providers.isNotEmpty(),
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF202124)),
                        ) { Icon(Icons.Default.Send, contentDescription = "Enviar", tint = Color.White) }
                    }
                }
            }
        }
        if (showHistory) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)).clickable { showHistory = false })
            Surface(
                modifier = Modifier.align(Alignment.TopStart).fillMaxHeight().width(292.dp).statusBarsPadding().navigationBarsPadding(),
                color = Color(0xFFF7F7F7),
                shadowElevation = 12.dp,
                shape = RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp),
            ) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Qt Creator Mobile", color = Color(0xFF171717), style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Surface(Modifier.fillMaxWidth().clickable { viewModel.clearChat(); showHistory = false }, color = Color(0xFFEAEAEA), shape = RoundedCornerShape(14.dp)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = Color(0xFF333333))
                            Spacer(Modifier.width(10.dp)); Text("Nova conversa", color = Color(0xFF222222))
                        }
                    }
                    Surface(Modifier.fillMaxWidth().clickable { showHistory = false; showProviders = true }, color = Color(0xFFEAEAEA), shape = RoundedCornerShape(14.dp)) {
                        Text("Modelos e provedores", Modifier.padding(14.dp), color = Color(0xFF222222))
                    }
                    Surface(Modifier.fillMaxWidth().clickable { showHistory = false; showSkills = true }, color = Color(0xFFEAEAEA), shape = RoundedCornerShape(14.dp)) {
                        Text("Skills do agente", Modifier.padding(14.dp), color = Color(0xFF222222))
                    }
                    Text("Conversa atual", color = Color(0xFF777777), style = MaterialTheme.typography.labelMedium)
                    Text(if (state.messages.isEmpty()) "Ainda sem mensagens" else "${state.messages.size} mensagens nesta conversa", color = Color(0xFF333333), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        }
    }

    state.pendingWrite?.let { pending ->
        AlertDialog(
            onDismissRequest = viewModel::rejectWorkspaceWrite,
            title = {
                Text(
                    when {
                        pending.kind == "pdf" && pending.replacing -> "Substituir PDF"
                        pending.kind == "pdf" -> "Criar PDF"
                        pending.replacing -> "Confirmar substituição"
                        else -> "Criar ficheiro"
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pending.path, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(
                        when {
                            pending.kind == "pdf" && pending.replacing -> "O agente propôs substituir este PDF. Revê o conteúdo antes de aprovar."
                            pending.kind == "pdf" -> "O agente propôs criar este PDF. Revê o conteúdo antes de aprovar."
                            pending.replacing -> "O agente propôs substituir este ficheiro. Revê o conteúdo antes de aprovar."
                            else -> "O agente propôs criar este ficheiro. Revê o conteúdo antes de aprovar."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            pending.content.take(1800),
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 14,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.approveWorkspaceWrite(onWorkspaceChanged) }) {
                    Text(if (pending.kind == "pdf") "Aprovar e criar PDF" else "Aprovar e gravar")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::rejectWorkspaceWrite) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun MessageBubble(
    message: UiMessage,
    onInsert: (String) -> Unit,
    onReplaceFile: (String) -> Unit,
    hasFile: Boolean,
    onSpeak: (String) -> Unit,
    speechReady: Boolean,
    speaking: Boolean,
) {
    val mine = message.role == ChatMessage.USER
    val context = LocalContext.current
    val parsed = remember(message.id, message.text, mine) {
        if (mine) ParsedAssistantMessage(message.text, emptyList()) else AiUiPayloadParser.parse(message.text)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(if (mine) 22.dp else 0.dp),
            color = if (mine) Color(0xFFF0F0F0) else Color.Transparent,
            modifier = Modifier.fillMaxWidth(if (mine) 0.88f else 1f),
        ) {
            Column(modifier = Modifier.padding(if (mine) 14.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mine) {
                    SelectionContainer { Text(parsed.text, color = Color(0xFF171717), fontSize = 15.sp, lineHeight = 23.sp) }
                } else {
                    val blocks = MarkdownBlocks.split(parsed.text)
                    if (blocks.isEmpty()) Text("…", color = Color(0xFF666666))
                    blocks.forEach { block ->
                        when (block) {
                            is MessageBlock.Text -> SelectionContainer { MarkdownText(block.text) }
                            is MessageBlock.Code -> CodeBlock(block, hasFile, onCopy = { copyToClipboard(context, "código", block.code) }, onInsert = onInsert, onReplace = onReplaceFile)
                        }
                    }
                    if (parsed.components.isNotEmpty()) {
                        AiStructuredContent(
                            components = parsed.components,
                            onInsert = onInsert,
                            onCopy = { value -> copyToClipboard(context, "conteúdo", value) },
                        )
                    }
                }
            }
        }
        if (!mine && message.text.isNotBlank()) {
            var feedback by remember(message.id) { mutableIntStateOf(0) }
            Row(modifier = Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { copyToClipboard(context, "resposta", message.text) }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.copy, contentDescription = "Copiar resposta", tint = Color(0xFF777777), modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = { onSpeak(message.text) }, enabled = speechReady || speaking, modifier = Modifier.size(34.dp)) {
                    Text(if (speaking) "■" else "▶", color = if (speaking) MaterialTheme.colorScheme.primary else Color(0xFF777777), style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = { feedback = if (feedback == 1) 0 else 1 }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.thumbUp, contentDescription = "Marcar como útil", tint = if (feedback == 1) Color(0xFF2563EB) else Color(0xFF777777), modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = { feedback = if (feedback == -1) 0 else -1 }, modifier = Modifier.size(34.dp)) {
                    Icon(IdeIcons.thumbDown, contentDescription = "Marcar como não útil", tint = if (feedback == -1) Color(0xFF2563EB) else Color(0xFF777777), modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message.text) }
                    context.startActivity(Intent.createChooser(send, "Partilhar resposta"))
                }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Share, contentDescription = "Partilhar resposta", tint = Color(0xFF777777), modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(block: MessageBlock.Code, hasFile: Boolean, onCopy: () -> Unit, onInsert: (String) -> Unit, onReplace: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 12.dp)) {
                Text(block.language.ifBlank { "código" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = onCopy) { Text("Copiar") }
                if (hasFile) {
                    TextButton(onClick = { onInsert(block.code) }) { Text("Inserir") }
                    TextButton(onClick = { onReplace(block.code) }) { Text("Substituir arquivo") }
                }
            }
            Text(
                block.code,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                softWrap = false,
            )
        }
    }
}

/** Lista, edita e escolhe os provedores de IA. */
@Composable
fun AiProvidersScreen(state: AiUiState, viewModel: AiViewModel, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<ProviderConfig?>(null) }
    var creating by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar") }
                Text("Provedores de IA", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, contentDescription = "Adicionar provedor") }
            }
            if (state.providers.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Nenhum provedor ainda", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("OpenAI, Anthropic, OpenRouter, NVIDIA ou um gateway próprio (URL base + chave).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { creating = true }) { Text("Adicionar provedor") }
                }
            } else {
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.providers.forEach { provider ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = state.active?.id == provider.id, onClick = { viewModel.setActive(provider.id) })
                                Column(modifier = Modifier.weight(1f).clickable { viewModel.setActive(provider.id) }) {
                                    Text(provider.name, style = MaterialTheme.typography.titleSmall)
                                    Text(provider.model.ifBlank { "sem modelo" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    Text(provider.baseUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { editing = provider }) { Icon(Icons.Default.Edit, contentDescription = "Editar") }
                                IconButton(onClick = { viewModel.deleteProvider(provider.id) }) { Icon(Icons.Default.Delete, contentDescription = "Excluir") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        ProviderEditorDialog(
            initial = editing,
            state = state,
            onFetchModels = viewModel::fetchModels,
            onSave = { viewModel.saveProvider(it); viewModel.clearModels(); creating = false; editing = null },
            onDismiss = { viewModel.clearModels(); creating = false; editing = null },
        )
    }
}

@Composable
private fun ProviderEditorDialog(
    initial: ProviderConfig?,
    state: AiUiState,
    onFetchModels: (ProviderConfig) -> Unit,
    onSave: (ProviderConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val first = ProviderPresets.OPENAI
    var name by remember { mutableStateOf(initial?.name ?: first.name) }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl ?: first.baseUrl) }
    var format by remember { mutableStateOf(initial?.format ?: first.format) }
    var apiKey by remember { mutableStateOf(initial?.apiKey ?: "") }
    var model by remember { mutableStateOf(initial?.model ?: first.defaultModel) }
    var error by remember { mutableStateOf<String?>(null) }

    fun current() = ProviderConfig(initial?.id ?: UUID.randomUUID().toString(), name.trim(), baseUrl.trim(), format, model.trim(), apiKey.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Novo provedor" else "Editar provedor") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Modelo pronto", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProviderPresets.all.forEach { preset ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                name = preset.name
                                baseUrl = preset.baseUrl
                                format = preset.format
                                model = preset.defaultModel
                                error = null
                            },
                            label = { Text(preset.name) },
                        )
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("URL base") },
                    placeholder = { Text("https://.../v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Protocolo", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ApiFormat.entries.forEach { f ->
                        FilterChip(selected = format == f, onClick = { format = f }, label = { Text(if (f == ApiFormat.ANTHROPIC) "Anthropic" else "OpenAI") })
                    }
                }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Chave de API") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { onFetchModels(current()) }, enabled = !state.modelsLoading && baseUrl.isNotBlank()) {
                    Text(if (state.modelsLoading) "Buscando…" else "Buscar modelos / testar")
                }
                state.modelsError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (state.models.isNotEmpty()) {
                    Text("${state.models.size} modelos — toque para escolher", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.height(160.dp).verticalScroll(rememberScrollState())) {
                        state.models.forEach { id ->
                            Text(id, modifier = Modifier.fillMaxWidth().clickable { model = id }.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val config = current()
                error = when {
                    config.name.isEmpty() -> "Informe um nome."
                    !(config.baseUrl.startsWith("https://") || config.baseUrl.startsWith("http://")) -> "A URL base precisa começar com https://"
                    config.model.isEmpty() -> "Informe o modelo (ou use Buscar modelos)."
                    else -> null
                }
                if (error == null) onSave(config)
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}


@Composable
private fun MarkdownText(markdown: String) {
    val lines = markdown.replace("\r\n", "\n").split("\n")
    Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
        var index = 0
        while (index < lines.size) {
            val value = lines[index].trim()
            when {
                value.isBlank() -> { Spacer(Modifier.height(3.dp)); index++ }
                value.matches(Regex("^#{1,6}\\s+.*")) -> {
                    val level = value.takeWhile { it == '#' }.length
                    Text(inlineMarkdown(value.drop(level).trim()), color = Color(0xFF171717),
                        fontSize = when (level) { 1 -> 23.sp; 2 -> 20.sp; 3 -> 18.sp; else -> 16.sp },
                        lineHeight = 27.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp))
                    index++
                }
                value in listOf("---", "***", "___") -> {
                    androidx.compose.material3.HorizontalDivider(color = Color(0xFFE3E3E3)); index++
                }
                value.startsWith(">") -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.width(3.dp).height(28.dp).background(Color(0xFFB8B8B8), RoundedCornerShape(3.dp)))
                        Text(inlineMarkdown(value.removePrefix(">").trim()), color = Color(0xFF555555), fontSize = 14.sp, lineHeight = 22.sp)
                    }; index++
                }
                value.startsWith("- ") || value.startsWith("* ") || value.startsWith("+ ") -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
                        Text("•", color = Color(0xFF555555), fontSize = 17.sp)
                        Text(inlineMarkdown(value.drop(2)), color = Color(0xFF202124), fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.weight(1f))
                    }; index++
                }
                Regex("^\\d+[.)]\\s+.*").matches(value) -> {
                    val match = Regex("^(\\d+[.)])\\s+(.*)$").find(value)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text(match?.groupValues?.get(1).orEmpty(), color = Color(0xFF666666), fontSize = 14.sp)
                        Text(inlineMarkdown(match?.groupValues?.get(2).orEmpty()), color = Color(0xFF202124), fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.weight(1f))
                    }; index++
                }
                value.startsWith("|") -> {
                    val table = mutableListOf<String>()
                    while (index < lines.size && lines[index].trim().startsWith("|")) { table += lines[index].trim(); index++ }
                    val rows = table.map { it.trim('|').split('|').map(String::trim) }
                        .filterNot { row -> row.all { it.matches(Regex("^:?-{3,}:?$")) } }
                    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        rows.forEachIndexed { rowIndex, cells ->
                            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                cells.forEach { cell ->
                                    Surface(color = if (rowIndex == 0) Color(0xFFEDEDED) else Color(0xFFF8F8F8),
                                        shape = RoundedCornerShape(3.dp), modifier = Modifier.width(128.dp)) {
                                        Text(inlineMarkdown(cell), Modifier.padding(8.dp), color = Color(0xFF202124),
                                            fontSize = 12.sp, lineHeight = 17.sp,
                                            fontWeight = if (rowIndex == 0) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val paragraph = buildString {
                        append(value); index++
                        while (index < lines.size) {
                            val next = lines[index].trim()
                            if (next.isBlank() || next.startsWith("#") || next.startsWith(">") ||
                                next.startsWith("- ") || next.startsWith("* ") || next.startsWith("+ ") ||
                                next.startsWith("|") || Regex("^\\d+[.)]\\s+.*").matches(next) || next in listOf("---", "***", "___")) break
                            append("\n").append(next); index++
                        }
                    }
                    Text(inlineMarkdown(paragraph), color = Color(0xFF202124), fontSize = 15.sp, lineHeight = 24.sp)
                }
            }
        }
    }
}

@Composable
private fun inlineMarkdown(source: String): androidx.compose.ui.text.AnnotatedString {
    val builder = androidx.compose.ui.text.AnnotatedString.Builder()
    val token = Regex("(\\*\\*.+?\\*\\*|__.+?__|~~.+?~~|\\*[^*\\n]+\\*|_[^_\\n]+_)")
    var cursor = 0
    token.findAll(source).forEach { match ->
        builder.append(source.substring(cursor, match.range.first))
        val raw = match.value
        val delimiter = if (raw.startsWith("**") || raw.startsWith("__") || raw.startsWith("~~")) 2 else 1
        val style = when {
            raw.startsWith("~~") -> androidx.compose.ui.text.SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)
            raw.startsWith("**") || raw.startsWith("__") -> androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            else -> androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
        }
        builder.pushStyle(style); builder.append(raw.substring(delimiter, raw.length - delimiter)); builder.pop()
        cursor = match.range.last + 1
    }
    builder.append(source.substring(cursor))
    return builder.toAnnotatedString()
}
