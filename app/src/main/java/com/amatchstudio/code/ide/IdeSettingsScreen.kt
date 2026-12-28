package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.AppLanguage
import com.amatchstudio.code.i18n.Languages
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.CrashLog

/** Menu principal das definições. */
@Composable
fun SettingsHub(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    ScreenScaffold("Definições", onBack) {
        SectionTitle("Aparência e editor")
        SettingsGroup {
            SettingsRow(IdeIcons.palette, "Aparência", "Cor de destaque e fundo") { onNavigate("appearance") }
            SettingsRow(IdeIcons.languages, "Idioma", if (AppLanguage.choice == null) "Automático" else Languages.nameOf(AppLanguage.current)) { onNavigate("language") }
            SettingsRow(IdeIcons.code, "Editor", "Letra, quebra de linha, tabulação e realce") { onNavigate("editor") }
        }
        SectionTitle("Compilação")
        SettingsGroup {
            SettingsRow(IdeIcons.lock, "Chaves de assinatura", "Criar, importar e escolher a chave de assinatura") { onNavigate("keystore") }
        }
        SectionTitle("Ferramentas")
        SettingsGroup {
            SettingsRow(IdeIcons.build, "SDK e compiladores", "Clang, NDK, OpenJDK, Kotlin, AAPT2 e D8") { onNavigate("toolchains") }
            SettingsRow(IdeIcons.gitBranch, "GitHub", "Conta, repositórios, pull requests e acesso dos agentes") { onNavigate("github") }
            SettingsRow(IdeIcons.terminal, "Ferramentas de desenvolvimento", "Git, Logcat, depurador e estado do SDK") { onNavigate("devtools") }
        }
        SectionTitle("Extensões")
        SettingsGroup {
            SettingsRow(IdeIcons.aiAssistant, "IA", "OpenAI, Anthropic, OpenRouter, NVIDIA e gateways") { onNavigate("ai") }
        }
        SectionTitle("Sistema")
        SettingsGroup {
            SettingsRow(IdeIcons.list, "Registos", "Falhas, eventos e compilações, para partilhar se algo correr mal") { onNavigate("logs") }
            SettingsRow(IdeIcons.info, "Sobre", "Versão, componentes e licenças") { onNavigate("about") }
        }
    }
}

@Composable
fun AppearanceScreen(
    settings: AppearanceSettings,
    onChange: ((AppearanceSettings) -> AppearanceSettings) -> Unit,
    onBack: () -> Unit,
    syntaxThemeId: String,
    onSyntaxTheme: (String) -> Unit,
) {
    var hue by remember { mutableFloatStateOf(0f) }
    var hex by remember { mutableStateOf("") }
    ScreenScaffold("Aparência", onBack) {
        SectionTitle("Tema")
        SettingsGroup {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IdeThemePresets.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { preset ->
                            IdeChip(
                                selected = settings.themeId == preset.id,
                                onClick = { onChange { it.copy(themeId = preset.id, accent = preset.accent) } },
                                label = { Text(preset.name) },
                            )
                        }
                    }
                }
                Text("Cada tema altera superfícies e cores de estado. A cor de destaque pode ser ajustada abaixo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionTitle("Cor de destaque")
        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AccentPresets.chunked(4).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { preset ->
                            val selected = preset.argb == settings.accent
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onChange { it.copy(accent = preset.argb) } }) {
                                Box(
                                    modifier = Modifier.size(52.dp).background(Color(preset.argb), RoundedCornerShape(IdeUiMetrics.Radius.card))
                                        .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.onBackground, RoundedCornerShape(IdeUiMetrics.Radius.card)),
                                    contentAlignment = Alignment.Center,
                                ) { if (selected) Text("✓", color = Color.Black, fontSize = 22.sp) }
                                Text(preset.name, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
                Text("Cor personalizada", style = MaterialTheme.typography.titleSmall)
                Slider(
                    value = hue,
                    onValueChange = { hue = it; onChange { s -> s.copy(accent = Color.hsv(it, 0.62f, 0.96f).toArgb()) } },
                    valueRange = 0f..360f,
                )
                IdeTextField(
                    value = hex,
                    onValueChange = { text ->
                        hex = text
                        val clean = text.trim().removePrefix("#")
                        if (clean.length == 6 && clean.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                            onChange { s -> s.copy(accent = (0xFF000000L or clean.toLong(16)).toInt()) }
                        }
                    },
                    label = { Text("Código hexadecimal") },
                    placeholder = { Text("#RRGGBB") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                IdeOutlinedButton(onClick = { onChange { it.copy(accent = DefaultAccentArgb) } }) { Text("Restaurar cor padrão") }
            }
        }
        SectionTitle("Fundo")
        SettingsGroup {
            Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Preto puro (AMOLED)", style = MaterialTheme.typography.titleMedium)
                    Text("Poupa bateria em ecrãs OLED", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IdeSwitch(checked = settings.amoled, onCheckedChange = { v -> onChange { it.copy(amoled = v) } })
            }
        }
        SectionTitle("Código")
        SettingsGroup {
            val follows = syntaxThemeId == SYNTAX_FOLLOWS_APP
            Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("O código acompanha estas cores", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (follows) "O editor usa o fundo e a cor de destaque da app" else "O editor mantém o tema ${syntaxTheme(syntaxThemeId).name}, escolhido em Editor",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IdeSwitch(checked = follows, onCheckedChange = { onSyntaxTheme(if (it) SYNTAX_FOLLOWS_APP else SyntaxThemePresets.first().id) })
            }
            CodePreview(if (follows) appSyntaxThemeId(settings) else syntaxThemeId)
        }
        SectionTitle("Pré-visualização")
        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                IdeButton(onClick = {}) { Text("Botão principal") }
                IdeOutlinedButton(onClick = {}) { Text("Botão secundário") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IdeChip(selected = true, onClick = {}, label = { Text("Selecionado") })
                    IdeChip(selected = false, onClick = {}, label = { Text("Normal") })
                }
            }
        }
    }
}

@Composable
fun EditorSettingsScreen(settings: EditorSettings, appearance: AppearanceSettings, onChange: ((EditorSettings) -> EditorSettings) -> Unit, onBack: () -> Unit) {
    ScreenScaffold("Editor", onBack) {
        SectionTitle("Tema de sintaxe")
        SettingsGroup {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IdeChip(
                        selected = settings.syntaxThemeId == SYNTAX_FOLLOWS_APP,
                        onClick = { onChange { it.copy(syntaxThemeId = SYNTAX_FOLLOWS_APP) } },
                        label = { Text("Cor da app") },
                    )
                    SyntaxThemePresets.forEach { preset ->
                        IdeChip(
                            selected = settings.syntaxThemeId == preset.id,
                            onClick = { onChange { it.copy(syntaxThemeId = preset.id) } },
                            label = { Text(preset.name) },
                        )
                    }
                }
                Text("A paleta muda imediatamente no editor.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionTitle("Pré-visualização do código")
        SettingsGroup { CodePreview(settings.resolved(appearance).syntaxThemeId) }
        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column {
                    Text("Tamanho da letra: ${settings.fontSizeSp.toInt()} sp")
                    Slider(
                        value = settings.fontSizeSp,
                        onValueChange = { v -> onChange { it.copy(fontSizeSp = v.toInt().toFloat()) } },
                        valueRange = 10f..24f,
                    )
                }
                Column {
                    Text("Tamanho da tabulação: ${settings.tabSize}")
                    Slider(
                        value = settings.tabSize.toFloat(),
                        onValueChange = { v -> onChange { it.copy(tabSize = v.toInt().coerceIn(2, 8)) } },
                        valueRange = 2f..8f,
                        steps = 5,
                    )
                }
                ToggleRow("Quebra de linha automática", null, settings.wordWrap) { v -> onChange { it.copy(wordWrap = v) } }
                ToggleRow("Números de linha", null, settings.lineNumbers) { v -> onChange { it.copy(lineNumbers = v) } }
                ToggleRow("Salvar automaticamente", null, settings.autoSave) { v -> onChange { it.copy(autoSave = v) } }
                ToggleRow("Realce de sintaxe", "Desligue se o editor travar ou fechar sozinho (modo seguro).", settings.syntaxHighlight) { v -> onChange { it.copy(syntaxHighlight = v) } }
                IdeOutlinedButton(onClick = { onChange { EditorSettings() } }) { Text("Restaurar padrões") }
            }
        }
    }
}

/** Um pouco de código com o tema indicado. */
@Composable
private fun CodePreview(themeId: String) {
    val source = "// Saudação\nfun greet(name: String): String {\n    val count = 3\n    return \"Olá, \$name!\".repeat(count)\n}"
    val code = remember(themeId) { highlightedCode("kotlin", source, themeId) }
    val theme = syntaxTheme(themeId)
    Surface(modifier = Modifier.fillMaxWidth().padding(12.dp), color = Color(theme.background), shape = RoundedCornerShape(IdeUiMetrics.Radius.control)) {
        Text(
            code, Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), color = Color(theme.foreground),
            fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 19.sp, softWrap = false,
        )
    }
}

@Composable
private fun ToggleRow(label: String, hint: String?, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IdeSwitch(checked = checked, onCheckedChange = onChecked)
    }
}

private fun shareText(context: Context, title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun LogsScreen(buildLog: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    val crash = remember { CrashLog.previous(context) ?: "Nenhuma falha registrada." }
    val events = remember { CrashLog.events(context) }
    val exits = remember { CrashLog.exitReasons(context) }
    val titles = listOf("Falhas", "Eventos", "Saídas", "Build")
    val text = when (tab) {
        0 -> crash
        1 -> events
        2 -> exits
        else -> buildLog?.ifBlank { null } ?: "Nenhum build nesta sessão."
    }
    ScreenScaffold("Logs", onBack) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            titles.forEachIndexed { index, title -> IdeChip(selected = tab == index, onClick = { tab = index }, label = { Text(title) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IdeOutlinedButton(onClick = { copyToClipboard(context, "log", text) }) { Text("Copiar") }
            IdeButton(onClick = { shareText(context, "Compartilhar log", text) }) { Text("Compartilhar") }
        }
        Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.card), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            SelectionContainer {
                Text(
                    text,
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    ScreenScaffold("Sobre", onBack) {
        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("AMATCH STUDIO CODE", style = MaterialTheme.typography.titleLarge)
                Text("Versão $version", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text("Ambiente completo para criar apps Android em Kotlin, Java e C++ no próprio aparelho.")
            }
        }
        SectionTitle("Editor e componentes")
        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("• Editor próprio: documento, histórico, realce e sugestões em C++20.")
                Text("• Terminal próprio: emulador e ligação aos processos em C++20.")
                Text("• Kotlin e Jetpack Compose vêm na app. Clang, OpenJDK e Git são instalados à parte.")
                Text("• D8, apksigner e android.jar para compilar e empacotar projetos Android.")
                Text("Os avisos de licença das bibliotecas acompanham a distribuição.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionTitle("Privacidade")
        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Os teus projetos ficam no aparelho até os enviares. O chat de IA envia a conversa, e os ficheiros que o agente ler, ao fornecedor que configuraste. As chaves de API e o token do GitHub ficam cifrados no aparelho; com a partilha ligada, os agentes do terminal também recebem o acesso ao GitHub.")
            }
        }
    }
}
