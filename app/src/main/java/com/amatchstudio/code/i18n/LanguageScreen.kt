package com.amatchstudio.code.i18n

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.ide.CursorEdge
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeTextField
import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.ide.ScreenScaffold
import com.amatchstudio.code.ide.SectionTitle
import com.amatchstudio.code.ide.ToolButton
import com.amatchstudio.code.ide.ToolPanel
import com.amatchstudio.code.ide.panel
import com.amatchstudio.code.ide.selectionCursor
import java.util.Locale

@Composable
fun LanguageScreen(onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val detected = AppLanguage.detected
    ScreenScaffold("Idioma da app", onBack) {
        Progress()
        Column(Modifier.fillMaxWidth().panel()) {
            Choice(
                tr("Automático"),
                if (detected == null) tr("O idioma do telemóvel não está disponível, por isso a app usa inglês.") else tr("Detetado no telemóvel: ${Languages.nameOf(detected)}"),
                AppLanguage.choice == null,
            ) { AppLanguage.choose(null) }
        }
        SectionTitle("Direção da interface")
        Column(Modifier.fillMaxWidth().panel()) {
            InterfaceDirection.entries.forEachIndexed { index, direction ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Choice(tr(direction.title), "", AppLanguage.direction == direction) { AppLanguage.chooseDirection(direction) }
            }
        }
        Text("O código e o terminal ficam sempre da esquerda para a direita.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionTitle("Idiomas")
        IdeTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Procurar idioma") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val interfaceLocale = Locale.forLanguageTag(AppLanguage.current)
        val shown = Languages.all.map { Triple(it, Languages.nameOf(it), Locale.forLanguageTag(it).getDisplayLanguage(interfaceLocale)) }
            .filter { (_, own, local) -> query.isBlank() || own.plain().contains(query.trim().plain()) || local.plain().contains(query.trim().plain()) }
        Column(Modifier.fillMaxWidth().panel()) {
            shown.forEachIndexed { index, (tag, own, local) ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Choice(own, local.takeIf { !it.equals(own, true) }.orEmpty(), AppLanguage.choice == tag) { AppLanguage.choose(tag); query = "" }
            }
        }
        Text("O agente de IA responde no idioma em que lhe escreveres.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "A tradução da interface usa o ML Kit da Google: os textos são traduzidos no aparelho, mas o ML Kit pode enviar à Google estatísticas de utilização.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Progress() {
    val status = AppLanguage.status
    if (status == TranslationStatus.Ready) {
        if (Languages.isMachineTranslated(AppLanguage.current)) {
            Text("Tradução automática feita no aparelho. Podem aparecer termos pouco naturais.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    ToolPanel {
        when (status) {
            TranslationStatus.Downloading -> { Text("A descarregar o idioma…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            is TranslationStatus.Translating -> { Text("A traduzir a interface, ${status.percent}%"); LinearProgressIndicator({ status.percent / 100f }, Modifier.fillMaxWidth()) }
            TranslationStatus.WaitingForWifi -> {
                Text("À espera de Wi-Fi para descarregar o idioma (cerca de 35 MB).")
                ToolButton("Descarregar agora", AppLanguage::downloadNow, Modifier.fillMaxWidth(), IdeIcons.download, primary = true)
            }
            is TranslationStatus.Failed -> {
                Text("A tradução não foi concluída: ${status.message}", color = MaterialTheme.colorScheme.error)
                ToolButton("Tentar novamente", AppLanguage::downloadNow, Modifier.fillMaxWidth(), IdeIcons.refresh, primary = true)
            }
            TranslationStatus.Ready -> Unit
        }
    }
}

@Composable
private fun Choice(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).selectionCursor(selected, CursorEdge.START).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            RawText(name, style = MaterialTheme.typography.labelLarge, color = if (selected) colors.primary else colors.onSurface)
            if (detail.isNotBlank()) RawText(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (selected) Icon(IdeIcons.check, "Selecionado", Modifier.size(IdeUiMetrics.Icon.toolbar), tint = colors.primary)
    }
}

/** Sem acentos nem maiúsculas: quem escreve "arabe" ou "frances" também encontra. */
private fun String.plain() = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
