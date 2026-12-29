package com.amatchstudio.code.ai

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

/**
 * As cores da Intelligent UI. Não vêm do tema da app: cada cor distingue ou significa alguma coisa, e é a
 * mesma com qualquer tema. A ordem de [SERIES] foi verificada para pessoas daltónicas; não a baralhar.
 */
internal object UiInk {
    private class Ink(val light: Long, val dark: Long)

    private val inks = mapOf(
        "blue" to Ink(0xFF257DE0, 0xFF338CED),
        "orange" to Ink(0xFFF47230, 0xFFE76624),
        "teal" to Ink(0xFF00B894, 0xFF00A888),
        "yellow" to Ink(0xFFF2A600, 0xFFD28E05),
        "pink" to Ink(0xFFEE7FAC, 0xFFE24D8B),
        "green" to Ink(0xFF008A17, 0xFF0AAC23),
        "purple" to Ink(0xFF6A4CE2, 0xFF9887EF),
        "red" to Ink(0xFFEC4647, 0xFFEB6263),
        "gray" to Ink(0xFF6B7280, 0xFF8B95A5),
    )
    val SERIES = listOf("blue", "orange", "teal", "yellow", "pink", "green", "purple", "red")

    fun named(name: String, dark: Boolean): Color? = inks[name]?.let { Color(if (dark) it.dark else it.light) }

    /** A cor de um estado: diz sempre o mesmo. */
    fun tone(tone: String, dark: Boolean): Color =
        named(when (tone) { "success" -> "green"; "warning" -> "yellow"; "error" -> "red"; "neutral" -> "gray"; else -> "blue" }, dark)!!

    /**
     * Uma cor por item quando os itens são coisas diferentes (linguagens, países). Datas e números são uma
     * sequência da mesma coisa e ficam com uma só cor, tal como listas maiores do que as cores que há.
     */
    fun series(labels: List<String>): List<String>? = if (labels.size !in 2..SERIES.size || labels.all(::isStep)) null else SERIES.take(labels.size)

    private val calendar = setOf(
        "jan", "fev", "feb", "mar", "abr", "apr", "mai", "may", "jun", "jul", "ago", "aug", "set", "sep", "out", "oct", "nov", "dez", "dec",
        "seg", "ter", "qua", "qui", "sex", "sáb", "sab", "dom", "mon", "tue", "wed", "thu", "fri", "sat", "sun",
    )

    private fun isStep(label: String) = label.trim().lowercase().let { it.firstOrNull()?.isDigit() == true || it.take(3) in calendar }
}

/** A cor escolhida para o elemento que contém este, ou nenhuma. */
internal val LocalUiInk = compositionLocalOf<Color?> { null }

@Composable
internal fun isDarkSurface() = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/** A cor dos dados e destaques daqui: a escolhida, ou azul. */
@Composable
internal fun uiInk(): Color = LocalUiInk.current ?: UiInk.tone("info", isDarkSurface())

private fun ColorScheme.inked(ink: Color): ColorScheme {
    val onInk = if (ink.luminance() > 0.3f) Color(0xFF101418) else Color.White
    val soft = ink.copy(alpha = 0.22f).compositeOver(surface)
    return copy(
        primary = ink, onPrimary = onInk, primaryContainer = soft, onPrimaryContainer = onSurface, inversePrimary = ink,
        secondary = ink, onSecondary = onInk, secondaryContainer = soft, onSecondaryContainer = onSurface,
        tertiary = ink, onTertiary = onInk, tertiaryContainer = soft, onTertiaryContainer = onSurface, surfaceTint = ink,
    )
}

/** Uma resposta não herda a cor de destaque da app: ligações, botões e controlos sem cor escolhida são azuis em qualquer tema. */
@Composable
internal fun AnswerInks(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.inked(UiInk.tone("info", isDarkSurface())), content = content)

/** Um elemento com cor própria passa-a aos botões, controlos e gráficos que tem dentro. */
@Composable
internal fun Inked(name: String, content: @Composable () -> Unit) {
    val ink = UiInk.named(name, isDarkSurface()) ?: return content()
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.inked(ink)) {
        CompositionLocalProvider(LocalUiInk provides ink, content = content)
    }
}
