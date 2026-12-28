package com.amatchstudio.code.i18n

/**
 * Traduções a partir do texto original em português. `{}` representa uma parte que muda: nomes, números, códigos.
 */
class TranslationBook(val entries: Map<String, String>) {
    private class Pattern(val regex: Regex, val target: String)

    private val patterns: List<Pattern> = entries
        .filterKeys { HOLE in it && it.replace(HOLE, "").count(Char::isLetter) >= 4 }
        // O texto fixo mais longo primeiro: é o mais específico.
        .toList().sortedByDescending { it.first.length }
        .map { (source, target) -> Pattern(Regex(source.split(HOLE).joinToString("(.+?)", transform = Regex::escape), RegexOption.DOT_MATCHES_ALL), target) }

    /** A tradução, ou null se nada em [text] é conhecido. */
    fun find(text: String): String? {
        if (text.length > MAX_LENGTH || text.none(Char::isLetter)) return null
        val clean = text.trim()
        val found = whole(clean) ?: parts(clean) ?: return null
        return text.replaceRange(text.indexOf(clean), text.indexOf(clean) + clean.length, found)
    }

    private fun whole(text: String): String? = entries[text] ?: patterns.firstNotNullOfOrNull { pattern ->
        pattern.regex.matchEntire(text)?.let { match ->
            // As partes que mudam também podem ser palavras da app ("Enviar: não foi possível").
            val values = match.groupValues.drop(1).map { entries[it] ?: it }.iterator()
            pattern.target.split(HOLE).reduce { left, right -> left + values.next() + right }
        }
    }

    /** Textos compostos por várias frases ou por partes separadas por " · ". */
    private fun parts(text: String): String? {
        val cuts = SEPARATOR.findAll(text).toList()
        if (cuts.isEmpty()) return null
        var known = false
        var start = 0
        val result = StringBuilder()
        fun piece(end: Int) {
            val part = text.substring(start, end)
            result.append(whole(part)?.also { known = true } ?: part)
        }
        for (cut in cuts) {
            piece(cut.range.first)
            result.append(cut.value)
            start = cut.range.last + 1
        }
        piece(text.length)
        return if (known) result.toString() else null
    }

    companion object {
        const val HOLE = "{}"
        private const val MAX_LENGTH = 2_500
        private val SEPARATOR = Regex("(?<=[.!?:…])\\s+|\\n+|\\s+·\\s+")

        fun parse(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else unescape(line.substring(0, tab)) to unescape(line.substring(tab + 1))
        }.toMap()

        /** As traduções revistas para [language] numa tabela com um idioma por coluna, a partir do inglês. */
        fun reviewed(table: String, language: String): Map<String, String> {
            val rows = table.lineSequence().filter(String::isNotBlank).map { it.split('\t') }.toList()
            val column = rows.first().indexOf(language)
            return if (column < 0) emptyMap() else rows.drop(1).associate { it[0] to it[column] }
        }

        fun format(entries: Map<String, String>): String =
            entries.entries.joinToString("") { (source, target) -> escape(source) + "\t" + escape(target) + "\n" }

        private fun escape(text: String) = text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
        private fun unescape(text: String) = Regex("\\\\(.)").replace(text) { match ->
            when (val c = match.groupValues[1]) { "n" -> "\n"; "t" -> "\t"; else -> c }
        }
    }
}
