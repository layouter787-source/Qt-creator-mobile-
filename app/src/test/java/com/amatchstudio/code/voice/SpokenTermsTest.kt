package com.amatchstudio.code.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenTermsTest {
    @Test
    fun `the option with programming terms wins and a tie keeps the likeliest`() {
        assertEquals("o que é Jetpack Compose", SpokenTerms.best(listOf("o que é jato composto", "o que é Jetpack Compose")))
        assertEquals("como é que vai", SpokenTerms.best(listOf(" como é que vai ", "como é que vais")))
        // "javali" não é Java.
        assertEquals("vi um rato", SpokenTerms.best(listOf("vi um rato", "vi um javali")))
        assertNull(SpokenTerms.best(listOf(" ")))
    }

    @Test
    fun `portuguese is asked for in a variant the services know`() {
        assertEquals("pt-PT", SpokenTerms.serviceLanguage("pt-AO"))
        assertEquals("pt-PT", SpokenTerms.serviceLanguage("pt"))
        assertEquals("pt-BR", SpokenTerms.serviceLanguage("pt-BR"))
        assertEquals("en-GB", SpokenTerms.serviceLanguage("en-GB"))
    }
}
