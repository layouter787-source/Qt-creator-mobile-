package com.amatchstudio.code.ide

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

enum class CursorEdge { TOP, BOTTOM, START }

/** Marca a seleção com o cursor da AMATCH: um traço curto na cor de destaque, encostado a uma das margens. */
@Composable
fun Modifier.selectionCursor(selected: Boolean, edge: CursorEdge = CursorEdge.BOTTOM): Modifier {
    val progress by animateFloatAsState(if (selected) 1f else 0f, label = "selectionCursor")
    val color = MaterialTheme.colorScheme.primary
    return drawWithContent {
        drawContent()
        if (progress <= 0f) return@drawWithContent
        val thick = IdeUiMetrics.Cursor.thickness.toPx()
        val available = if (edge == CursorEdge.START) size.height else size.width
        val long = minOf(IdeUiMetrics.Cursor.length.toPx(), available) * progress
        val topLeft = when (edge) {
            CursorEdge.TOP -> Offset((size.width - long) / 2, 0f)
            CursorEdge.BOTTOM -> Offset((size.width - long) / 2, size.height - thick)
            CursorEdge.START -> Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - thick else 0f, (size.height - long) / 2)
        }
        drawRoundRect(color, topLeft, if (edge == CursorEdge.START) Size(thick, long) else Size(long, thick), CornerRadius(thick / 2))
    }
}

/** Painel plano com contorno fino: a superfície de cartões, grupos e listas. */
@Composable
fun Modifier.panel(radius: Dp = IdeUiMetrics.Radius.card): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/** Tela cheia com barra de titulo e conteudo rolavel. */
@Composable
fun ScreenScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar).padding(horizontal = IdeUiMetrics.Spacing.x2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(IdeUiMetrics.Layout.settingsBackButton).clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(IdeIcons.arrowBack, contentDescription = "Voltar", modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                }
                Text(title, style = MaterialTheme.typography.titleLarge)
            }
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 2.dp, top = 10.dp))
}

/** Cartao arredondado que agrupa linhas de configuracao. */
@Composable
fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().panel().padding(vertical = 4.dp), content = content)
}

/** Ícone num quadrado discreto. */
@Composable
fun IconTile(icon: ImageVector, size: Dp = IdeUiMetrics.Layout.settingsIconTile) {
    Box(
        modifier = Modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(IdeUiMetrics.Radius.medium)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
    }
}

@Composable
fun SettingsRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconTile(icon)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(IdeIcons.caretRight, contentDescription = "Abrir $title", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar))
    }
}
