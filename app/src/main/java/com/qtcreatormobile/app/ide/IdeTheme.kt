package com.qtcreatormobile.app.ide

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** Cores fixas (estado) que nao dependem da cor de destaque. */
object IdeColors {
    // CodeAssist Aurora dark palette, matched to the supplied reference screenshots.
    val Accent = Color(0xFF6FE0C8)
    val AccentStrong = Color(0xFF4FCDB2)
    val Violet = Color(0xFFB9A6FF)
    val Gold = Color(0xFFF2CF7A)
    val TextDim = Color(0xFFBFC6DA)
    val Text = Color(0xFFDFE3F0)
    val Success = Color(0xFF34D058)
    val Error = Color(0xFFFFB4AB)
    val Warning = Color(0xFFFFB340)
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
}

val DefaultAccentArgb: Int = 0xFF6FE0C8.toInt()

data class AppearanceSettings(
    val accent: Int = DefaultAccentArgb,
    val amoled: Boolean = false,
)

data class AccentPreset(val name: String, val argb: Int)

val AccentPresets: List<AccentPreset> = listOf(
    AccentPreset("Lima", 0xFFCDF04E.toInt()),
    AccentPreset("Azul", 0xFF6CB4FF.toInt()),
    AccentPreset("Roxo", 0xFFB794F6.toInt()),
    AccentPreset("Rosa", 0xFFFF8FB8.toInt()),
    AccentPreset("Laranja", 0xFFFFB454.toInt()),
    AccentPreset("Verde", 0xFF5EEA8F.toInt()),
    AccentPreset("Turquesa", 0xFF4FD8D0.toInt()),
    AccentPreset("Vermelho", 0xFFFF7A7A.toInt()),
)

/** Esquema escuro; fundo e superficies ganham um leve tom da cor de destaque. */
fun ideColorScheme(accentArgb: Int, amoled: Boolean): ColorScheme {
    val accent = Color(accentArgb)
    val isAurora = accentArgb == DefaultAccentArgb
    val onAccent = if (isAurora) Color(0xFF00382F)
        else if (accent.luminance() > 0.45f) Color(0xFF151A05) else Color.White
    val background = if (amoled) Color.Black else Color(0xFF0E1424)
    val surface = if (amoled) Color(0xFF090E1B) else Color(0xFF151B2C)
    val surfaceHigh = if (amoled) Color(0xFF151B2C) else Color(0xFF232A3C)
    return darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = if (isAurora) Color(0xFF005045) else accent.copy(alpha = 0.22f),
        onPrimaryContainer = if (isAurora) Color(0xFF8FF7DF) else accent,
        secondary = IdeColors.Violet,
        onSecondary = Color(0xFF2A1A6B),
        secondaryContainer = Color(0xFF413284),
        onSecondaryContainer = Color(0xFFE5DEFF),
        tertiary = IdeColors.Gold,
        onTertiary = Color(0xFF3E2E00),
        tertiaryContainer = Color(0xFF594400),
        onTertiaryContainer = Color(0xFFFFE08F),
        background = background,
        onBackground = IdeColors.Text,
        surface = surface,
        onSurface = IdeColors.Text,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = IdeColors.TextDim,
        outline = Color(0xFF8990A4),
        outlineVariant = Color(0xFF3F4759),
        error = IdeColors.Error,
    )
}

@Composable
fun IdeTheme(accentArgb: Int = DefaultAccentArgb, amoled: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ideColorScheme(accentArgb, amoled), content = content)
}
