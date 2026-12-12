package com.qtcreatormobile.app.ai

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream


import com.qtcreatormobile.app.ide.AppIcon
import com.qtcreatormobile.app.ide.AppSymbol

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import java.util.UUID

/** Tela cheia do assistente de IA. Os callbacks ligam as respostas ao editor. */
@Composable
fun AiChatScreen(
    viewModel: AiViewModel,
    fileName: String?,
    fileText: () -> String?,
    projectContext: suspend () -> String,
    onInsert: (String) -> Unit,
    onReplaceFile: (String) -> Unit,
    onClose: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showProviders by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    var attachments by remember { mutableStateOf(emptyList<UiAttachment>()) }
    var shareWorkspace by remember { mutableStateOf(true) }
    var attachmentNotice by remember { mutableStateOf<String?>(null) }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) input = listOf(input.trim(), spoken.trim()).filter { it.isNotBlank() }.joinToString(" ")
        }
    }
    val startSpeech: () -> Unit = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-PT")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Dita o comando para a IDE")
        }
        runCatching { speechLauncher.launch(intent) }.onFailure {
            Toast.makeText(context, "Reconhecimento de voz indisponível.", Toast.LENGTH_LONG).show()
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startSpeech()
        else Toast.makeText(context, "Permissão do microfone recusada.", Toast.LENGTH_SHORT).show()
    }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val loaded = uris.mapNotNull { readTextAttachment(context, it) }
        attachments = (attachments + loaded).distinctBy { it.name to it.text }.take(8)
        attachmentNotice = if (loaded.isEmpty() && uris.isNotEmpty()) "Nenhum ficheiro de texto legível foi selecionado." else null
    }

    if (showProviders) {
        BackHandler { showProviders = false }
        AiProvidersScreen(state = state, viewModel = viewModel, onBack = { showProviders = false })
        return
    }

    val lastLength = state.messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(state.messages.size, lastLength) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.lastIndex)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { AppIcon(AppSymbol.ArrowBack, contentDescription = "Voltar") }
                Column(modifier = Modifier.weight(1f).clickable { showProviders = true }) {
                    Text("Assistente IA", style = MaterialTheme.typography.titleMedium)
                    Text(
                        state.active?.let { "${it.name} · ${it.model.ifBlank { "sem modelo" }}" } ?: "Nenhum provedor — toque para configurar",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = { showProviders = true }) { Text("Provedores") }
                TextButton(onClick = viewModel::clearChat, enabled = state.messages.isNotEmpty()) { Text("Limpar") }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (state.providers.isEmpty()) {
                    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Conecte uma IA", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Use OpenAI, Anthropic, OpenRouter, NVIDIA ou qualquer gateway compatível com chat completions. Sua chave fica cifrada no aparelho.",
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
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(state.messages, key = { _, m -> m.id }) { _, message ->
                            MessageBubble(message, onInsert, onReplaceFile, fileName != null)
                        }
                    }
                }
            }

            state.error?.let { error ->
                Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(error, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    IconButton(onClick = viewModel::dismissError) { AppIcon(AppSymbol.Close, contentDescription = "Fechar aviso") }
                }
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = shareWorkspace,
                    onClick = { shareWorkspace = !shareWorkspace },
                    label = { Text(if (shareWorkspace) "Projeto ligado" else "Projeto desligado") },
                )
                if (fileName != null) {
                    FilterChip(
                        selected = state.includeFile,
                        onClick = { viewModel.setIncludeFile(!state.includeFile) },
                        label = { Text("Ficheiro atual") },
                    )
                }
            }
            attachmentNotice?.let { Text(it, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            if (attachments.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    attachments.forEach { item ->
                        FilterChip(selected = true, onClick = { attachments = attachments.filterNot { it == item } }, label = { Text("× " + item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    IconButton(onClick = { attachmentPicker.launch(arrayOf("*/*")) }, enabled = !state.sending, modifier = Modifier.size(40.dp)) {
                        AppIcon(AppSymbol.Add, contentDescription = "Anexar ficheiros", modifier = Modifier.size(20.dp))
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Mensagem ou comando…") },
                        maxLines = 5,
                        shape = RoundedCornerShape(18.dp),
                    )
                    IconButton(
                        onClick = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startSpeech()
                            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        enabled = !state.sending,
                        modifier = Modifier.size(40.dp),
                    ) {
                        AppIcon(AppSymbol.Mic, contentDescription = "Comando por voz", modifier = Modifier.size(20.dp))
                    }
                    if (state.sending) {
                        IconButton(onClick = viewModel::stop, modifier = Modifier.size(40.dp)) {
                            AppIcon(AppSymbol.Close, contentDescription = "Parar", modifier = Modifier.size(19.dp))
                        }
                    } else {
                        IconButton(
                            onClick = {
                                val text = input.trim()
                                if (text.isNotEmpty() || attachments.isNotEmpty()) {
                                    viewModel.send(
                                        text = text,
                                        fileName = fileName,
                                        fileText = fileText(),
                                        attachments = attachments,
                                        projectContext = if (shareWorkspace) projectContext else null,
                                    )
                                    input = ""
                                    attachments = emptyList()
                                    attachmentNotice = null
                                }
                            },
                            enabled = (input.isNotBlank() || attachments.isNotEmpty()) && state.providers.isNotEmpty(),
                            modifier = Modifier.size(40.dp),
                        ) {
                            AppIcon(AppSymbol.Send, contentDescription = "Enviar", modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

private fun readTextAttachment(context: Context, uri: Uri): UiAttachment? {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ficheiro"
    val mime = context.contentResolver.getType(uri)
    val extension = name.substringAfterLast('.', "").lowercase()
    val supported = setOf("txt", "md", "kt", "kts", "java", "c", "h", "cc", "cpp", "hpp", "xml", "json", "yaml", "yml", "toml", "gradle", "groovy", "sh", "py", "js", "ts", "html", "css", "sql", "log", "csv", "ini", "rs", "go")
    val isText = mime?.startsWith("text/") == true || extension in supported ||
        mime in setOf("application/json", "application/xml", "application/javascript", "application/x-yaml")
    if (!isText) return UiAttachment(name, "[Ficheiro binário: conteúdo não incorporado.]", mime)
    return runCatching {
        val output = ByteArrayOutputStream()
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(8192)
            var total = 0
            while (total < 262144) {
                val count = stream.read(buffer, 0, minOf(buffer.size, 262144 - total))
                if (count < 0) break
                output.write(buffer, 0, count)
                total += count
            }
        } ?: return null
        val text = output.toString("UTF-8")
        UiAttachment(name, text + if (text.length >= 262144) "\n[Conteúdo limitado a 256 KB.]" else "", mime)
    }.getOrNull()
}

@Composable
private fun MessageBubble(message: UiMessage, onInsert: (String) -> Unit, onReplaceFile: (String) -> Unit, hasFile: Boolean) {
    val mine = message.role == ChatMessage.USER
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(if (mine) "Tu" else "Agente", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (mine) {
            Surface(
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth(0.90f),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    MarkdownContent(message.text)
                    message.attachments.forEach { item ->
                        Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), shape = RoundedCornerShape(9.dp)) {
                            Text("📎 " + item.name, modifier = Modifier.fillMaxWidth().padding(8.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val blocks = MarkdownBlocks.split(message.text)
                if (blocks.isEmpty()) Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                blocks.forEach { block ->
                    when (block) {
                        is MessageBlock.Text -> MarkdownContent(block.text)
                        is MessageBlock.Code -> CodeBlock(
                            block, hasFile,
                            onCopy = { copyToClipboard(context, "código", block.code) },
                            onInsert = onInsert,
                            onReplace = onReplaceFile,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownContent(source: String) {
    val lines = source.lines()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()
            when {
                trimmed.isBlank() -> { Spacer(Modifier.height(2.dp)); index++ }
                trimmed.startsWith("|") && index + 1 < lines.size && lines[index + 1].contains("---") -> {
                    val rows = mutableListOf<List<String>>()
                    rows += cells(trimmed)
                    index += 2
                    while (index < lines.size && lines[index].trim().startsWith("|")) {
                        rows += cells(lines[index].trim())
                        index++
                    }
                    MarkdownTable(rows)
                }
                trimmed == "$$" -> {
                    index++
                    val formula = StringBuilder()
                    while (index < lines.size && lines[index].trim() != "$$") {
                        formula.appendLine(lines[index])
                        index++
                    }
                    if (index < lines.size) index++
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(9.dp)) {
                        Text(formula.toString().trim(), modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp), fontFamily = FontFamily.Monospace)
                    }
                }
                trimmed.matches(Regex("""^#{1,6}\s+.*""")) -> {
                    val level = trimmed.takeWhile { it == '#' }.length
                    val heading = trimmed.drop(level).trim()
                    val headingStyle = when (level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        3 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    MarkdownInline(heading, headingStyle)
                    index++
                }
                trimmed.startsWith(">") -> {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(3.dp).height(25.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
                        MarkdownInline(trimmed.removePrefix(">").trim())
                    }
                    index++
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text("•", color = MaterialTheme.colorScheme.primary)
                        MarkdownInline(trimmed.drop(2))
                    }
                    index++
                }
                Regex("""^\d+[.)]\s+.*""").matches(trimmed) -> {
                    val number = trimmed.takeWhile { it.isDigit() || it == '.' || it == ')' }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text(number, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        MarkdownInline(trimmed.drop(number.length).trim())
                    }
                    index++
                }
                else -> { MarkdownInline(line); index++ }
            }
        }
    }
}

private fun cells(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

@Composable
private fun MarkdownTable(rows: List<List<String>>) {
    if (rows.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        rows.forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                row.forEach { value ->
                    Surface(
                        color = if (rowIndex == 0) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(3.dp),
                    ) {
                        Text(
                            value,
                            modifier = Modifier.widthIn(min = 90.dp, max = 220.dp).padding(horizontal = 8.dp, vertical = 7.dp),
                            style = if (rowIndex == 0) MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold) else MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownInline(source: String, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val formulaColor = MaterialTheme.colorScheme.tertiary
    val tokens = Regex("""(\*\*[^*]+\*\*|\x60[^\x60]+\x60|\*[^*]+\*|\$[^$]+\$)""")
    val annotated = buildAnnotatedString {
        var cursor = 0
        tokens.findAll(source).forEach { match ->
            append(source.substring(cursor, match.range.first))
            val token = match.value
            when {
                token.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(token.removePrefix("**").removeSuffix("**"))
                }
                token.startsWith(36.toChar()) -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = formulaColor)) {
                    append(token.trim(36.toChar()))
                }
                token.startsWith(96.toChar()) -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                    append(token.trim(96.toChar()))
                }
                token.startsWith("*") -> withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) {
                    append(token.removeSurrounding("*"))
                }
            }
            cursor = match.range.last + 1
        }
        append(source.substring(cursor))
    }
    SelectionContainer { Text(annotated, style = style, color = MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun CodeBlock(block: MessageBlock.Code, hasFile: Boolean, onCopy: () -> Unit, onInsert: (String) -> Unit, onReplace: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp)) {
                Text(block.language.ifBlank { "código" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = onCopy) { Text("Copiar") }
                if (hasFile) {
                    TextButton(onClick = { onInsert(block.code) }) { Text("Inserir") }
                    TextButton(onClick = { onReplace(block.code) }) { Text("Substituir") }
                }
            }
            SelectionContainer {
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
}

/** Lista, edita e escolhe os provedores de IA. */
@Composable
fun AiProvidersScreen(state: AiUiState, viewModel: AiViewModel, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<ProviderConfig?>(null) }
    var creating by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { AppIcon(AppSymbol.ArrowBack, contentDescription = "Voltar") }
                Text("Provedores de IA", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { creating = true }) { AppIcon(AppSymbol.Add, contentDescription = "Adicionar provedor") }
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
                                IconButton(onClick = { editing = provider }) { AppIcon(AppSymbol.EditNote, contentDescription = "Editar") }
                                IconButton(onClick = { viewModel.deleteProvider(provider.id) }) { AppIcon(AppSymbol.Delete, contentDescription = "Excluir") }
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
