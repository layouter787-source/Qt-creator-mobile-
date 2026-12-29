package com.amatchstudio.code.ide

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectTitleTest {
    @Test
    fun readsTheNameTheUserWrote() {
        val dir = kotlin.io.path.createTempDirectory("AMATCH-AI").toFile()
        try {
            assertEquals(dir.name, ProjectTitle.of(dir))
            File(dir, "amatch.project.yaml").writeText("name: \"AMATCH AI\"\npackage: com.a.b\n")
            assertEquals("AMATCH AI", ProjectTitle.of(dir))
        } finally {
            dir.deleteRecursively()
        }
        assertEquals("Olá", ProjectTitle.nameIn("name: Olá # a minha app"))
        assertEquals(null, ProjectTitle.nameIn("  name: outro"))
    }
}
