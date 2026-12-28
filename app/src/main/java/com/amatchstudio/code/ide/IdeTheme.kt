package com.amatchstudio.code.ide

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Cores fixas (estado) que nao dependem da cor de destaque. */
object IdeColors {
    // AMATCH STUDIO CODE keeps its own dark teal identity and language/status colors.
    val Accent = Color(0xFFCDF14A)
    val AccentStrong = Color(0xFFB4D93A)
    val Violet = Color(0xFFB487F7)
    val Gold = Color(0xFFF2CF7A)
    val TextDim = Color(0xFFA0A1AA)
    val Text = Color(0xFFE9E9EC)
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
    val Toml = Color(0xFFB0703A)
    val Yaml = Color(0xFFCB4B34)
    val Config = Color(0xFF8B8D96)
    val Markdown = Color(0xFF6C9BD1)
}

/**
 * UI type scale measured in CodeAssist's ExpressiveType.kt and adapted to the system sans font.
 * Sizes remain in sp so Android accessibility font scaling is respected.
 */
private val IdeTypography = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.Light, fontSize = 57.sp, lineHeight = 64.sp, letterSpacing = (-1.5).sp),
    displayMedium = TextStyle(fontWeight = FontWeight.Light, fontSize = 45.sp, lineHeight = 52.sp, letterSpacing = (-1.2).sp),
    displaySmall = TextStyle(fontWeight = FontWeight.Light, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-1).sp),
    headlineLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.7).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.6).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 24.sp, lineHeight = 29.sp, letterSpacing = (-0.6).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.2).sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.5.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.1.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.1.sp),
)

val DefaultAccentArgb: Int = 0xFFCDF14A.toInt()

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
    IdeThemePreset("qt", "AMATCH", 0xFFCDF14A.toInt(), 0xFF161719.toInt(), 0xFF232428.toInt(), 0xFF2B2C31.toInt(), 0xFFB487F7.toInt(), 0xFFF2CF7A.toInt()),
    IdeThemePreset("vscode", "VS Code", 0xFF3794FF.toInt(), 0xFF1E1E1E.toInt(), 0xFF252526.toInt(), 0xFF333333.toInt(), 0xFF4FC1FF.toInt(), 0xFFDCDCAA.toInt()),
    IdeThemePreset("nord", "Nord", 0xFF88C0D0.toInt(), 0xFF2E3440.toInt(), 0xFF3B4252.toInt(), 0xFF434C5E.toInt(), 0xFF81A1C1.toInt(), 0xFFEBCB8B.toInt()),
    IdeThemePreset("dracula", "Dracula", 0xFFBD93F9.toInt(), 0xFF282A36.toInt(), 0xFF343746.toInt(), 0xFF44475A.toInt(), 0xFFFF79C6.toInt(), 0xFFF1FA8C.toInt()),
    IdeThemePreset("solarized", "Solarized", 0xFF268BD2.toInt(), 0xFF002B36.toInt(), 0xFF073642.toInt(), 0xFF0B3C46.toInt(), 0xFF2AA198.toInt(), 0xFFB58900.toInt()),
)

data class AccentPreset(val name: String, val argb: Int)

val AccentPresets: List<AccentPreset> = listOf(
    AccentPreset("Lima", 0xFFCDF14A.toInt()),
    AccentPreset("Azul", 0xFF6CB4FF.toInt()),
    AccentPreset("Roxo", 0xFFB794F6.toInt()),
    AccentPreset("Rosa", 0xFFFF8FB8.toInt()),
    AccentPreset("Laranja", 0xFFFFB454.toInt()),
    AccentPreset("Verde", 0xFF5EEA8F.toInt()),
    AccentPreset("Turquesa", 0xFF4FD8D0.toInt()),
    AccentPreset("Vermelho", 0xFFFF7A7A.toInt()),
)

/** Esquema escuro; fundo e superficies ganham um leve tom da cor de destaque. */
fun ideColorScheme(accentArgb: Int, amoled: Boolean, themeId: String = "qt"): ColorScheme {
    val preset = IdeThemePresets.firstOrNull { it.id == themeId } ?: IdeThemePresets.first()
    val accent = Color(accentArgb)
    val isDefaultLime = accentArgb == DefaultAccentArgb
    val onAccent = if (isDefaultLime) Color(0xFF252D08)
        else if (accent.luminance() > 0.45f) Color(0xFF151A05) else Color.White
    val background = if (amoled) Color.Black else Color(preset.background)
    val surface = if (amoled) Color(0xFF090A0B) else Color(preset.surface)
    val surfaceHigh = if (amoled) Color(0xFF151719) else Color(preset.surfaceVariant)
    return darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = if (isDefaultLime) Color(0xFF394A0C) else accent.copy(alpha = 0.22f),
        onPrimaryContainer = if (isDefaultLime) Color(0xFFE6F5A6) else accent,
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
        outline = Color(0xFF8990A4),
        outlineVariant = Color(0xFF3F4759),
        error = IdeColors.Error,
    )
}

@Composable
fun IdeTheme(accentArgb: Int = DefaultAccentArgb, amoled: Boolean = false, themeId: String = "qt", content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ideColorScheme(accentArgb, amoled, themeId),
        typography = IdeTypography,
        content = content,
    )
}
