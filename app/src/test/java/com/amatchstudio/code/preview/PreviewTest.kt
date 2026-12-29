package com.amatchstudio.code.preview

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewTest {
    @Test
    fun colorsAreFoundInCodeAndResources() {
        assertEquals(listOf(FoundColor("Verde", 0xFF2E7D32.toInt(), 2)), colorsIn("// x\nval Verde = Color(0xFF2E7D32)"))
        assertEquals(listOf(FoundColor("fundo", 0xFF112233.toInt(), 1)), colorsIn("""<color name="fundo">#123</color>"""))
        assertEquals(listOf(FoundColor("", 0x80FFFFFF.toInt(), 1)), colorsIn("""android:fillColor="#80FFFFFF""""))
        assertTrue(colorsIn("val id = \"#issue\" // #42").isEmpty())
    }

    @Test
    fun theScreenTurnsAndKeepsItsDensity() {
        val screen = PreviewScreen(PreviewDevice("x", 360, 800, 480))
        assertEquals(360 to 800, screen.widthDp to screen.heightDp)
        assertEquals(800 to 360, screen.copy(landscape = true).let { it.widthDp to it.heightDp })
    }

    @Test
    fun theBuiltAppIsUsedUntilSomethingChanges() {
        val project = createTempDirectory("previa").toFile()
        try {
            val source = File(project, "src/A.kt").apply { parentFile!!.mkdirs(); writeText("a") }
            val apk = File(project, "build/app-debug.apk").apply { parentFile!!.mkdirs(); writeText("b") }
            assertFalse(previewIsFresh(project, File(project, "build/nada.apk")))
            project.walk().forEach { it.setLastModified(1_000_000) }
            apk.setLastModified(2_000_000)
            assertTrue(previewIsFresh(project, apk))
            source.setLastModified(3_000_000)
            assertFalse(previewIsFresh(project, apk))
        } finally {
            project.deleteRecursively()
        }
    }
}
