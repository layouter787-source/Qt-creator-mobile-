package com.amatchstudio.code.ide

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.R

/** Cores fixas (estado) que nao dependem da cor de destaque. */
object IdeColors {
    // Identidade AMATCH: brasa sobre tinta azul.
    val Accent = Color(0xFFFF8A4C)
    val AccentStrong = Color(0xFFE86A2B)
    val Violet = Color(0xFF9D8CFF)
    val Gold = Color(0xFFFFD27A)
    val Info = Color(0xFF7CC4FF)
    /** Fundo do terminal e das saídas de texto. */
    val Terminal = Color(0xFF080D18)
    val TextDim = Color(0xFF9AA8C2)
    val Text = Color(0xFFEDF2FB)
    val Success = Color(0xFF3FD6A2)
    val Error = Color(0xFFFF6F85)
    val Warning = Color(0xFFFFCB57)
    val Android = Color(0xFF3DDC84)
    val Kotlin = Color(0xFFCD7EE0)
    val Java = Color(0xFFD9A066)
    val Xml = Color(0xFF61AFEF)
    val C = Color(0xFF659AD2)
    val Cpp = Color(0xFF7FB7E8)
    val Gradle = Color(0xFF6BA84F)
    val Git = Color(0xFFDE6E43)
    val Proguard = Color(0xFF56B6C2)
    val Json = Color(0xFFC9A227)
    val Toml = Color(0xFFB0703A)
    val Yaml = Color(0xFFCB4B34)
    val Config = Color(0xFF8B8D96)
    val Markdown = Color(0xFF6C9BD1)
}

@OptIn(ExperimentalTextApi::class)
private fun family(resource: Int) = FontFamily(
    listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(resource, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    },
)

private val Display = family(R.font.red_hat_display)
private val Body = family(R.font.red_hat_text)

private fun type(family: FontFamily, weight: FontWeight, size: Double, line: Int, spacing: Double = 0.0) =
    TextStyle(fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

/** Títulos em Red Hat Display, texto em Red Hat Text. Em sp, para respeitar o tamanho de letra do sistema. */
private val IdeTypography = Typography(
    displayLarge = type(Display, FontWeight.Bold, 48.0, 54, -0.8),
    displayMedium = type(Display, FontWeight.Bold, 40.0, 46, -0.6),
    displaySmall = type(Display, FontWeight.Bold, 32.0, 38, -0.4),
    headlineLarge = type(Display, FontWeight.Bold, 28.0, 34, -0.3),
    headlineMedium = type(Display, FontWeight.Bold, 24.0, 30, -0.2),
    headlineSmall = type(Display, FontWeight.Bold, 21.0, 27, -0.1),
    titleLarge = type(Display, FontWeight.Bold, 21.0, 27, -0.1),
    titleMedium = type(Display, FontWeight.SemiBold, 16.0, 21),
    titleSmall = type(Display, FontWeight.SemiBold, 15.0, 20),
    bodyLarge = type(Body, FontWeight.Normal, 15.0, 22),
    bodyMedium = type(Body, FontWeight.Normal, 14.0, 20),
    bodySmall = type(Body, FontWeight.Normal, 12.5, 17),
    labelLarge = type(Body, FontWeight.SemiBold, 14.0, 19),
    labelMedium = type(Body, FontWeight.Medium, 12.5, 17),
    labelSmall = type(Body, FontWeight.Medium, 11.5, 15, 0.1),
)

/** Cantos curtos em tudo o que é Material: menus, botões e folhas. */
private val IdeShapes = Shapes(
    extraSmall = RoundedCornerShape(IdeUiMetrics.Radius.control),
    small = RoundedCornerShape(IdeUiMetrics.Radius.control),
    medium = RoundedCornerShape(IdeUiMetrics.Radius.medium),
    large = RoundedCornerShape(IdeUiMetrics.Radius.large),
    extraLarge = RoundedCornerShape(IdeUiMetrics.Radius.large),
)

val DefaultAccentArgb: Int = 0xFFFF8A4C.toInt()

data class AppearanceSettings(
    val accent: Int = DefaultAccentArgb,
    val amoled: Boolean = false,
    val themeId: String = "qt",
)

data class IdeThemePreset(
    val id: String,
    val name: String,
    val accent: Int,
    val background: Int,
    val surface: Int,
    val surfaceVariant: Int,
    val secondary: Int,
    val tertiary: Int,
)

val IdeThemePresets: List<IdeThemePreset> = listOf(
    IdeThemePreset("qt", "AMATCH", 0xFFFF8A4C.toInt(), 0xFF0C1220.toInt(), 0xFF131B2C.toInt(), 0xFF1C263B.toInt(), 0xFF58B8FF.toInt(), 0xFFFFD27A.toInt()),
    IdeThemePreset("vscode", "VS Code", 0xFF3794FF.toInt(), 0xFF1E1E1E.toInt(), 0xFF252526.toInt(), 0xFF333333.toInt(), 0xFF4FC1FF.toInt(), 0xFFDCDCAA.toInt()),
    IdeThemePreset("nord", "Nord", 0xFF88C0D0.toInt(), 0xFF2E3440.toInt(), 0xFF3B4252.toInt(), 0xFF434C5E.toInt(), 0xFF81A1C1.toInt(), 0xFFEBCB8B.toInt()),
    IdeThemePreset("dracula", "Dracula", 0xFFBD93F9.toInt(), 0xFF282A36.toInt(), 0xFF343746.toInt(), 0xFF44475A.toInt(), 0xFFFF79C6.toInt(), 0xFFF1FA8C.toInt()),
    IdeThemePreset("solarized", "Solarized", 0xFF268BD2.toInt(), 0xFF002B36.toInt(), 0xFF073642.toInt(), 0xFF0B3C46.toInt(), 0xFF2AA198.toInt(), 0xFFB58900.toInt()),
)

data class AccentPreset(val name: String, val argb: Int)

val AccentPresets: List<AccentPreset> = listOf(
    AccentPreset("Brasa", 0xFFFF8A4C.toInt()),
    AccentPreset("Azul", 0xFF6CB4FF.toInt()),
    AccentPreset("Roxo", 0xFFB794F6.toInt()),
    AccentPreset("Rosa", 0xFFFF8FB8.toInt()),
    AccentPreset("Âmbar", 0xFFFFC04D.toInt()),
    AccentPreset("Verde", 0xFF5EEA8F.toInt()),
    AccentPreset("Turquesa", 0xFF4FD8D0.toInt()),
    AccentPreset("Vermelho", 0xFFFF7A7A.toInt()),
)

/** Esquema escuro; fundo e superficies ganham um leve tom da cor de destaque. */
fun ideColorScheme(accentArgb: Int, amoled: Boolean, themeId: String = "qt"): ColorScheme {
    val preset = IdeThemePresets.firstOrNull { it.id == themeId } ?: IdeThemePresets.first()
    val accent = Color(accentArgb)
    val isBrand = accentArgb == DefaultAccentArgb
    val onAccent = if (isBrand) Color(0xFF2B1003)
        else if (accent.luminance() > 0.45f) Color(0xFF10151F) else Color.White
    val background = if (amoled) Color.Black else Color(preset.background)
    val surface = if (amoled) Color(0xFF090A0B) else Color(preset.surface)
    val surfaceHigh = if (amoled) Color(0xFF151719) else Color(preset.surfaceVariant)
    return darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = lerp(surface, accent, 0.20f),
        onPrimaryContainer = lerp(accent, Color.White, 0.35f),
        secondary = Color(preset.secondary),
        onSecondary = Color(0xFF2A1A6B),
        secondaryContainer = lerp(surfaceHigh, accent, 0.14f),
        onSecondaryContainer = IdeColors.Text,
        tertiary = Color(preset.tertiary),
        onTertiary = Color(0xFF3E2E00),
        tertiaryContainer = Color(0xFF594400),
        onTertiaryContainer = Color(0xFFFFE08F),
        background = background,
        onBackground = IdeColors.Text,
        surface = surface,
        onSurface = IdeColors.Text,
        surfaceVariant = surfaceHigh,
        // Sem isto o Material mistura a cor de destaque nas superfícies elevadas.
        surfaceTint = surface,
        surfaceContainerLowest = background,
        surfaceContainerLow = lerp(background, surface, 0.6f),
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = lerp(surfaceHigh, Color.White, 0.06f),
        onSurfaceVariant = IdeColors.TextDim,
        outline = Color(0xFF6F7E9C),
        outlineVariant = lerp(surfaceHigh, Color.White, 0.09f),
        error = IdeColors.Error,
        onError = Color(0xFF38000B),
        errorContainer = Color(0xFF43202C),
        onErrorContainer = Color(0xFFFFC9D0),
    )
}

@Composable
fun IdeTheme(accentArgb: Int = DefaultAccentArgb, amoled: Boolean = false, themeId: String = "qt", content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ideColorScheme(accentArgb, amoled, themeId),
        typography = IdeTypography,
        shapes = IdeShapes,
        content = content,
    )
}
