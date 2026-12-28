package com.amatchstudio.code.ide

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp

/** O símbolo de um ficheiro. [Color.Unspecified] mantém as cores do próprio desenho; null usa a cor discreta do tema. */
internal class FileMark(val icon: ImageVector, val color: Color?)

private fun mark(icon: ImageVector) = FileMark(icon, Color.Unspecified)
private fun glyph(icon: ImageVector, color: Color? = null) = FileMark(icon, color)

internal fun fileMark(fileName: String): FileMark {
    val name = fileName.lowercase()
    when (name) {
        "androidmanifest.xml" -> return glyph(IdeIcons.file, IdeColors.Android)
        ".gitignore", ".gitattributes", ".gitmodules", ".gitkeep" -> return glyph(IdeIcons.gitBranch, IdeColors.Git)
        "cmakelists.txt" -> return mark(LanguageIcons.cmake)
        ".editorconfig" -> return mark(LanguageIcons.config)
        "dockerfile" -> return mark(LanguageIcons.docker)
        "makefile" -> return mark(LanguageIcons.make)
        "build.gradle.kts", "settings.gradle.kts" -> return mark(LanguageIcons.gradle)
    }
    return when (name.substringAfterLast('.', "")) {
        "java" -> mark(LanguageIcons.java)
        "kt", "kts" -> mark(LanguageIcons.kotlin)
        "cpp", "cxx", "cc" -> mark(LanguageIcons.cpp)
        "hpp", "hxx", "hh" -> mark(LanguageIcons.cppHeader)
        "c" -> mark(LanguageIcons.c)
        "h" -> mark(LanguageIcons.cHeader)
        "cmake" -> mark(LanguageIcons.cmake)
        "xml" -> mark(LanguageIcons.xml)
        "html", "htm" -> mark(LanguageIcons.html)
        "aidl" -> mark(LanguageIcons.aidl)
        "gradle" -> mark(LanguageIcons.gradle)
        "pro" -> mark(LanguageIcons.shield)
        "toml" -> mark(LanguageIcons.toml)
        "yaml", "yml" -> mark(LanguageIcons.yaml)
        "properties" -> mark(LanguageIcons.config)
        "md", "markdown" -> mark(LanguageIcons.markdown)
        "js", "mjs", "cjs", "jsx" -> mark(LanguageIcons.javascript)
        "ts", "tsx" -> mark(LanguageIcons.typescript)
        "css", "scss" -> mark(LanguageIcons.css)
        "py" -> mark(LanguageIcons.python)
        "rs" -> mark(LanguageIcons.rust)
        "go" -> mark(LanguageIcons.go)
        "sql" -> mark(LanguageIcons.sql)
        "json", "qdl" -> glyph(IdeIcons.braces, IdeColors.Json)
        "sh", "bash" -> glyph(IdeIcons.terminal, IdeColors.Success)
        "txt", "log" -> glyph(IdeIcons.fileText)
        "png", "jpg", "jpeg", "gif", "webp", "svg" -> glyph(IdeIcons.image, IdeColors.Xml)
        "jks", "keystore" -> glyph(IdeIcons.key, IdeColors.Gold)
        "apk", "aar", "jar", "zip" -> glyph(IdeIcons.packageBox, IdeColors.Android)
        else -> glyph(IdeIcons.file)
    }
}

/** O símbolo de um ficheiro, igual na árvore, nas abas e nas listas. */
@Composable
internal fun FileTypeIcon(fileName: String, size: Dp = IdeUiMetrics.Icon.toolbar) {
    val mark = fileMark(fileName)
    Icon(mark.icon, contentDescription = null, modifier = Modifier.size(size), tint = mark.color ?: MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun languageIcon(language: String): ImageVector? = when (language.lowercase()) {
    "kotlin" -> LanguageIcons.kotlin
    "java" -> LanguageIcons.java
    "c++" -> LanguageIcons.cpp
    "c" -> LanguageIcons.c
    else -> null
}
