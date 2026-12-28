package com.amatchstudio.code.i18n

import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanguageTest {
    private fun locales(vararg tags: String) = tags.map(Locale::forLanguageTag)

    @Test
    fun thePhoneLanguageIsDetected() {
        assertEquals("pt", Languages.detect(locales("pt-AO")))
        assertEquals("zh", Languages.detect(locales("zh-Hans-CN")))
        assertEquals("no", Languages.detect(locales("nb-NO")))
        assertEquals("id", Languages.detect(locales("id-ID")))
        assertEquals("he", Languages.detect(locales("he-IL")))
        // A app não fala quimbundo, mas fala a segunda escolha da pessoa.
        assertEquals("fr", Languages.detect(locales("kmb", "fr-CD")))
        assertNull(Languages.detect(locales("kmb")))
        assertEquals(59, Languages.all.toSet().size)
    }

    private val book = TranslationBook(
        mapOf(
            "Abrir" to "Open", "Enviar" to "Push", "{}: não foi possível" to "{}: it did not work", "há {} horas" to "{} hours ago",
            "Só neste aparelho" to "Only on this device", "O projeto está atualizado." to "The project is up to date.", "Mover {} para {}" to "Move {} to {}",
        ),
    )

    @Test
    fun textsWithVariablePartsAreTranslated() {
        assertEquals("Open", book.find("Abrir"))
        assertEquals("  Open ", book.find("  Abrir "))
        assertEquals("Push: it did not work", book.find("Enviar: não foi possível"))
        assertEquals("Move a.kt to b/c", book.find("Mover a.kt para b/c"))
        assertEquals("Kotlin · 3 hours ago", book.find("Kotlin · há 3 horas"))
        assertEquals("The project is up to date. Only on this device", book.find("O projeto está atualizado. Só neste aparelho"))
        assertNull(book.find("MainActivity.kt"))
        assertNull(book.find("12"))
    }

    @Test
    fun entriesSurviveSaving() {
        val entries = mapOf("a\tb\nc\\n" to "x\\ty\nz", "{}%" to "{} %")
        assertEquals(entries, TranslationBook.parse(TranslationBook.format(entries)))
    }

    @Test
    fun aTranslationThatLosesAVariablePartIsRejected() {
        assertEquals("{} de {}", MachineTranslator.restoreHoles("[1] de [ 2 ]", 2))
        assertNull(MachineTranslator.restoreHoles("[2] de [1]", 2))
        assertNull(MachineTranslator.restoreHoles("1 de [2]", 2))
        assertEquals("Olá", MachineTranslator.restoreHoles("Olá", 0))
    }

    @Test
    fun theEnglishCatalogueIsConsistent() {
        val entries = TranslationBook.parse(File("src/main/assets/i18n/en.tsv").readText())
        assertTrue(entries.size > 1_000)
        entries.forEach { (source, target) ->
            assertTrue(target.isNotBlank(), source)
            assertEquals(source.split("{}").size, target.split("{}").size, source)
        }
    }

    @Test
    fun theReviewedTableMatchesTheCatalogue() {
        val english = TranslationBook.parse(File("src/main/assets/i18n/en.tsv").readText()).values.toSet()
        val table = File("src/main/assets/i18n/core.tsv").readText()
        val languages = table.lineSequence().first().split('\t')
        assertTrue(Languages.all.containsAll(languages))
        languages.drop(1).forEach { language ->
            TranslationBook.reviewed(table, language).forEach { (source, target) ->
                assertTrue(source in english, source)
                assertTrue(target.isNotBlank(), "$language: $source")
                assertEquals(source.split("{}").size, target.split("{}").size, "$language: $source")
            }
        }
        assertEquals("Rechercher un projet", TranslationBook.reviewed(table, "fr")["Search project"])
        assertTrue(TranslationBook.reviewed(table, "sw").isEmpty())
    }

    @Test
    fun thePersonDecidesTheDirection() {
        assertTrue(InterfaceDirection.BY_LANGUAGE.isRightToLeft("ar"))
        assertEquals(false, InterfaceDirection.BY_LANGUAGE.isRightToLeft("pt"))
        assertTrue(InterfaceDirection.RIGHT_TO_LEFT.isRightToLeft("pt"))
        assertEquals(false, InterfaceDirection.LEFT_TO_RIGHT.isRightToLeft("ar"))
        // O texto lê-se como a sua língua manda, seja qual for a direção da interface.
        assertTrue(readsRightToLeft("Kotlin · قبل ساعتين"))
        assertEquals(false, readsRightToLeft("O depurador não está instalado."))
        assertEquals(false, readsRightToLeft("A palavra سلام quer dizer paz em português."))
        assertTrue(readsRightToLeft("تم تثبيت Kotlin Compiler بنجاح"))
    }
}
