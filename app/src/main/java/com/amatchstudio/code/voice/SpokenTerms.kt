package com.amatchstudio.code.voice

/** Palavras que se dizem a programar e que um reconhecimento geral confunde com outras. */
internal object SpokenTerms {
    val ALL = listOf(
        "Jetpack Compose", "Kotlin", "Java", "JavaScript", "TypeScript", "Python", "C++", "Android Studio", "Android", "Gradle", "Material Design",
        "Claude Code", "Claude", "Codex", "NVIDIA", "GitHub", "Git", "commit", "push", "pull request", "branch", "merge", "APK", "AAB", "SDK", "NDK",
        "API", "JSON", "XML", "HTML", "CSS", "SQL", "Room", "SQLite", "Firebase", "Supabase", "Activity", "Fragment", "ViewModel", "Composable",
        "Scaffold", "LazyColumn", "coroutines", "Retrofit", "debug", "bug", "layout", "widget", "string", "array", "loop", "null", "token", "terminal",
    )
    private val patterns = ALL.map { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE) }

    /** Os serviços de voz só conhecem o português de Portugal e o do Brasil; com "pt-AO" usavam outro idioma ou falhavam. */
    fun serviceLanguage(tag: String): String = when {
        tag.substringBefore('-').lowercase() != "pt" -> tag
        tag.split('-').any { it.equals("BR", ignoreCase = true) } -> "pt-BR"
        else -> "pt-PT"
    }

    /** O telemóvel dá várias hipóteses da mesma frase, da mais provável para a menos: ganha a que tem mais destes termos. */
    fun best(options: List<String>): String? {
        val phrases = options.map(String::trim).filter(String::isNotEmpty)
        return phrases.maxByOrNull { phrase -> patterns.count { it.containsMatchIn(phrase) } }
    }
}
