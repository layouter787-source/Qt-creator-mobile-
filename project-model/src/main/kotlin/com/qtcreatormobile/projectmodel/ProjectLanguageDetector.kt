package com.qtcreatormobile.projectmodel

/** Detects the compiler language from an actual source file extension. */
object ProjectLanguageDetector {
    fun languageForPath(path: String): Language? = when (path.substringAfterLast('.', "").lowercase()) {
        "c" -> Language.C
        "cc", "cpp", "cxx", "c++" -> Language.CPP
        "java" -> Language.JAVA
        "kt" -> Language.KOTLIN
        else -> null
    }

    fun detect(paths: Iterable<String>): Set<Language> =
        paths.mapNotNull(::languageForPath).toSet()
}
