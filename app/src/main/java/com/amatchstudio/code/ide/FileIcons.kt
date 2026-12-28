package com.amatchstudio.code.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp

/** What marks a file: letters on a tinted tile, or an icon. A null colour means the theme's muted one. */
internal class FileMark(val badge: String?, val icon: ImageVector?, val color: Color?)

private fun badge(text: String, color: Color) = FileMark(text, null, color)
private fun glyph(icon: ImageVector, color: Color? = null) = FileMark(null, icon, color)

internal fun fileMark(fileName: String): FileMark {
    val name = fileName.lowercase()
    when (name) {
        "androidmanifest.xml" -> return glyph(IdeIcons.file, IdeColors.Android)
        ".gitignore", ".gitattributes", ".gitmodules", ".gitkeep" -> return glyph(IdeIcons.gitBranch, IdeColors.Git)
        "cmakelists.txt" -> return badge("CM", IdeColors.Cpp)
        ".editorconfig" -> return badge("EC", IdeColors.Config)
        "dockerfile" -> return badge("D", IdeColors.Xml)
        "makefile" -> return badge("MK", IdeColors.Gold)
    }
    return when (name.substringAfterLast('.', "")) {
        "java" -> badge("J", IdeColors.Java)
        "kt", "kts" -> badge("K", IdeColors.Kotlin)
        "cpp", "cxx", "cc" -> badge("C+", IdeColors.Cpp)
        "hpp", "hxx", "hh" -> badge("H+", IdeColors.Cpp)
        "c" -> badge("C", IdeColors.C)
        "h" -> badge("H", IdeColors.C)
        "xml" -> badge("‹›", IdeColors.Xml)
        "html", "htm" -> badge("‹›", IdeColors.Git)
        "aidl" -> badge("AI", IdeColors.Android)
        "gradle" -> badge("G", IdeColors.Gradle)
        "pro" -> badge("R8", IdeColors.Proguard)
        "toml" -> badge("T", IdeColors.Toml)
        "yaml", "yml" -> badge("Y", IdeColors.Yaml)
        "properties" -> badge("=", IdeColors.Config)
        "md", "markdown" -> badge("M", IdeColors.Markdown)
        "js", "mjs", "cjs", "jsx" -> badge("JS", IdeColors.Gold)
        "ts", "tsx" -> badge("TS", IdeColors.Xml)
        "css", "scss" -> badge("#", IdeColors.Xml)
        "py" -> badge("PY", IdeColors.Json)
        "rs" -> badge("RS", IdeColors.Java)
        "go" -> badge("GO", IdeColors.Proguard)
        "sql" -> badge("SQ", IdeColors.Markdown)
        "json", "qdl" -> glyph(IdeIcons.braces, IdeColors.Json)
        "sh", "bash" -> glyph(IdeIcons.terminal, IdeColors.Success)
        "txt", "log" -> glyph(IdeIcons.fileText)
        "png", "jpg", "jpeg", "gif", "webp", "svg" -> glyph(IdeIcons.image, IdeColors.Xml)
        "jks", "keystore" -> glyph(IdeIcons.key, IdeColors.Gold)
        "apk", "aar", "jar", "zip" -> glyph(IdeIcons.packageBox, IdeColors.Android)
        else -> glyph(IdeIcons.file)
    }
}

/** The coloured mark of a file, the same in the tree, the tabs and the lists. */
@Composable
internal fun FileTypeIcon(fileName: String, size: Dp = IdeUiMetrics.Icon.toolbar) {
    val mark = fileMark(fileName)
    val color = mark.color ?: MaterialTheme.colorScheme.onSurfaceVariant
    if (mark.icon != null) {
        Icon(mark.icon, contentDescription = null, modifier = Modifier.size(size), tint = color)
        return
    }
    val text = mark.badge.orEmpty()
    // Tied to the tile and not to the reader's font size: larger letters would not fit in it.
    val textSize = with(LocalDensity.current) { (size * if (text.length > 1) 0.45f else 0.6f).toSp() }
    Box(
        Modifier.size(size).background(color.copy(alpha = 0.16f), RoundedCornerShape(size * 0.28f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = color, maxLines = 1, softWrap = false,
            style = TextStyle(fontSize = textSize, lineHeight = textSize, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace),
        )
    }
}
