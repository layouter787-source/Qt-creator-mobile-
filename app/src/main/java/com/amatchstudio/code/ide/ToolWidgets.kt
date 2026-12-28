package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import com.amatchstudio.code.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.amatchstudio.code.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Os botões do Material com os cantos e a altura da app; em pílula destoavam dos outros controlos. */
@Composable
fun IdeButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(), contentPadding: PaddingValues = ButtonPadding, content: @Composable RowScope.() -> Unit,
) = Button(onClick, modifier.heightIn(min = IdeUiMetrics.Layout.buttonHeight), enabled, RoundedCornerShape(IdeUiMetrics.Radius.control), colors, contentPadding = contentPadding, content = content)

@Composable
fun IdeOutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding: PaddingValues = ButtonPadding, content: @Composable RowScope.() -> Unit,
) = OutlinedButton(onClick, modifier.heightIn(min = IdeUiMetrics.Layout.buttonHeight), enabled, RoundedCornerShape(IdeUiMetrics.Radius.control), colors, contentPadding = contentPadding, content = content)

@Composable
fun IdeTextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(), contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding, content: @Composable RowScope.() -> Unit,
) = TextButton(onClick, modifier, enabled, RoundedCornerShape(IdeUiMetrics.Radius.control), colors, contentPadding = contentPadding, content = content)

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/** Botão dos painéis de ferramentas: todos têm a mesma altura e, lado a lado, a mesma largura. */
@Composable
internal fun ToolButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(IdeUiMetrics.Radius.control)
    val content = if (primary) colors.onPrimary else colors.onSurface
    Row(
        modifier.height(IdeUiMetrics.Layout.touchTarget).alpha(if (enabled) 1f else 0.42f).clip(shape)
            .background(if (primary) colors.primary else colors.surfaceVariant)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(IdeUiMetrics.Icon.small), tint = content)
        Text(text, color = content, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Botão com o ícone por cima do texto, para três ou quatro caberem lado a lado sem cortar palavras. */
@Composable
internal fun ToolAction(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, active: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.height(58.dp).alpha(if (enabled) 1f else 0.42f).clip(RoundedCornerShape(IdeUiMetrics.Radius.control))
            .background(if (active) colors.primary else colors.surfaceVariant)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, Modifier.size(IdeUiMetrics.Icon.toolbar), tint = if (active) colors.onPrimary else colors.primary)
        Text(text, color = if (active) colors.onPrimary else colors.onSurface, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Botões lado a lado, com larguras iguais dadas por `Modifier.weight(1f)`. */
@Composable
internal fun ToolButtonRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** Separadores de largura igual a toda a largura do ecrã. */
@Composable
internal fun <T> ToolTabs(items: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String, icon: ((T) -> ImageVector)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(if (icon == null) 44.dp else 56.dp).panel()) {
        items.forEach { item ->
            val active = item == selected
            Column(
                Modifier.weight(1f).fillMaxHeight().selectable(active, role = Role.Tab) { onSelect(item) }
                    .background(if (active) colors.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                    .selectionCursor(active),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                val tint = if (active) colors.primary else colors.onSurfaceVariant
                if (icon != null) Icon(icon(item), null, Modifier.size(IdeUiMetrics.Icon.standard), tint = tint)
                Text(label(item), color = if (active) colors.onSurface else colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Painel com margens iguais em toda a volta. */
@Composable
internal fun ToolPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().panel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** Título de uma lista, com uma ação opcional alinhada à direita. */
@Composable
internal fun ToolHeading(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (action != null) {
            Box(
                Modifier.fillMaxHeight().clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable(role = Role.Button, onClick = onAction).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Text(action, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** Convite para o próximo passo quando ainda não há nada para mostrar. */
@Composable
internal fun ToolEmpty(icon: ImageVector, title: String, text: String, content: @Composable ColumnScope.() -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().panel().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(IdeUiMetrics.Icon.illustration), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        content()
    }
}

/** Linha tocável com ícone, título, detalhe e um remate à direita. */
@Composable
internal fun ToolRow(
    title: String,
    detail: String,
    onClick: (() -> Unit)?,
    /** O título e o detalhe são nomes de outra pessoa, não textos da app. */
    verbatim: Boolean = false,
    leading: @Composable () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.height(56.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(IdeUiMetrics.Icon.navigation), contentAlignment = Alignment.Center) { leading() }
        Column(Modifier.weight(1f)) {
            RawText(if (verbatim) title else tr(title), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) RawText(if (verbatim) detail else tr(detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** Etiqueta curta de estado. */
@Composable
internal fun StateLabel(text: String, color: Color) {
    val shape = RoundedCornerShape(IdeUiMetrics.Radius.small)
    Text(text, Modifier.border(1.dp, color.copy(alpha = 0.5f), shape).padding(horizontal = 7.dp, vertical = 2.dp), color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
}

internal fun stateColor(state: String): Color = when (state) {
    "aberto", "passou", "Pronto" -> IdeColors.Success
    "integrado", "rascunho" -> IdeColors.Violet
    "falhou", "Falhou", "Em falta" -> IdeColors.Error
    "a correr", "em espera" -> IdeColors.Warning
    else -> IdeColors.TextDim
}
