package com.amatchstudio.code.ide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class AppSigningTest {
    private val keys = listOf("a", "b")

    @Test
    fun `the project keeps the key it started with`() {
        assertEquals("b", AppSigning.choose("b", "a", "a", "a", keys))
    }

    @Test
    fun `a moved project is recognised by its package`() {
        assertEquals("b", AppSigning.choose(null, null, "b", "a", keys))
    }

    @Test
    fun `without history the key of the installed app comes before the general one`() {
        assertEquals("b", AppSigning.choose(null, "b", null, "a", keys))
        assertEquals("a", AppSigning.choose(null, null, null, "a", keys))
        assertEquals("a", AppSigning.choose(null, null, null, "gone", keys))
    }

    @Test
    fun `a lost key is never replaced silently`() {
        assertNull(AppSigning.choose("gone", null, null, "a", keys))
        assertNull(AppSigning.choose(null, null, "gone", "a", keys))
        // Importada de novo, é a que assinou a app instalada.
        assertEquals("b", AppSigning.choose("gone", "b", null, "a", keys))
    }

    @Test
    fun `the version number rises only after a signed release`() {
        assertEquals(1, AppSigning.nextCode(1, 0))
        assertEquals(2, AppSigning.nextCode(1, 1))
        assertEquals(8, AppSigning.nextCode(3, 7))
        assertEquals(9, AppSigning.nextCode(9, 7))
    }

    @Test
    fun `it warns before a build the installed app would refuse`() {
        val key = KeystoreEntry("a", "Minha", File("x"), "key0", "secret")
        assertNull(AppSigning.warning(AppSigning.Installed.None, "a"))
        assertNull(AppSigning.warning(AppSigning.Installed.Known(key), "a"))
        assertNotNull(AppSigning.warning(AppSigning.Installed.Known(key), "b"))
        assertNotNull(AppSigning.warning(AppSigning.Installed.TestBuild, "a"))
        assertNotNull(AppSigning.warning(AppSigning.Installed.Foreign, "a"))
    }
}
