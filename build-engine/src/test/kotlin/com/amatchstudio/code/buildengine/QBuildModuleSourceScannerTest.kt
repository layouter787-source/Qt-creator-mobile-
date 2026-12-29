package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class QBuildModuleSourceScannerTest {
    @Test
    fun `finds kotlin and java in either folder`() {
        val root = Files.createTempDirectory("qbuild-scan").toFile()
        try {
            listOf("src/main/java/A.kt", "src/main/java/B.java", "src/main/kotlin/C.kt", "src/main/kotlin/D.java").forEach {
                File(root, "app/$it").apply { parentFile.mkdirs(); writeText("") }
            }
            val sources = QBuildModuleSourceScanner.scan(
                root, BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
            )
            assertEquals(setOf("A.kt", "C.kt"), sources.kotlin.map { it.name }.toSet())
            assertEquals(setOf("B.java", "D.java"), sources.java.map { it.name }.toSet())
        } finally {
            root.deleteRecursively()
        }
    }
}
