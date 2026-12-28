package com.amatchstudio.code.i18n

import java.util.Locale

/** Os idiomas da interface e a escolha entre eles. */
object Languages {
    const val ORIGINAL = "pt"
    const val ENGLISH = "en"

    /** Português e inglês vêm na app; os outros são os do tradutor do aparelho. */
    val all: List<String> = (
        "pt en es fr de it nl ca gl ro pl cs sk sl hr sq bg mk ru uk be lt lv et fi sv no da is ga cy mt el tr hu ka " +
            "ar he fa ur hi bn gu mr ta te kn th vi id ms tl zh ja ko sw af ht eo"
        ).split(' ')

    /** O Android ainda usa alguns códigos antigos ou mais específicos do que os do tradutor. */
    private val aliases = mapOf("iw" to "he", "in" to "id", "nb" to "no", "nn" to "no", "fil" to "tl")

    /** O primeiro idioma da pessoa que a app sabe mostrar, ou null se não há nenhum. */
    fun detect(preferred: List<Locale>): String? =
        preferred.map { aliases[it.language] ?: it.language }.firstOrNull { it in all }

    /** O nome do idioma, escrito nesse idioma. */
    fun nameOf(tag: String): String = Locale.forLanguageTag(tag).let { locale -> locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) } }

    fun isRightToLeft(tag: String): Boolean = tag in setOf("ar", "he", "fa", "ur")
    fun isMachineTranslated(tag: String): Boolean = tag != ORIGINAL && tag != ENGLISH
}
