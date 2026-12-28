package com.amatchstudio.code.projectmodel

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProjectModelLoaderTest {

    private val validYaml = """
        name: MeuApp
        package: com.exemplo.meuapp
        version: "1.0.0"
        languages:
          - cpp
          - kotlin
        targets:
          - id: app
            type: android-app
            minSdk: 26
            sources:
              cpp:
                - src/native/foo.cpp
              kotlin:
                - src/kotlin/Main.kt
            entryPoint: kotlin-wrapper
    """.trimIndent()

    @Test
    fun `parses a valid project file`() {
        val model = ProjectModelLoader.loadFromStream(validYaml.byteInputStream())
        assertEquals("MeuApp", model.name)
        assertEquals("com.exemplo.meuapp", model.packageName)
        assertEquals(listOf(Language.CPP, Language.KOTLIN), model.languages)
        assertEquals(1, model.targets.size)
        assertEquals(EntryPoint.KOTLIN_WRAPPER, model.targets[0].entryPoint)
    }

    @Test
    fun `loads an existing project using the previous manifest filename`() {
        val root = Files.createTempDirectory("amatch-project").toFile()
        try {
            File(root, ProjectModelLoader.LEGACY_FILE_NAME).writeText(validYaml)
            val model = ProjectModelLoader.loadFromFile(File(root, ProjectModelLoader.FILE_NAME))
            assertEquals("MeuApp", model.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects native-activity target with kotlin sources`() {
        val invalidYaml = """
            name: MeuApp
            package: com.exemplo.meuapp
            version: "1.0.0"
            languages:
              - cpp
              - kotlin
            targets:
              - id: app
                type: android-app
                minSdk: 26
                sources:
                  cpp:
                    - src/native/foo.cpp
                  kotlin:
                    - src/kotlin/Main.kt
                entryPoint: native-activity
        """.trimIndent()

        assertFailsWith<ProjectModelException> {
            ProjectModelLoader.loadFromStream(invalidYaml.byteInputStream())
        }
    }

    @Test
    fun `rejects target with no sources at all`() {
        val invalidYaml = """
            name: MeuApp
            package: com.exemplo.meuapp
            version: "1.0.0"
            languages:
              - cpp
            targets:
              - id: app
                type: android-app
                minSdk: 26
                sources: {}
                entryPoint: native-activity
        """.trimIndent()

        assertFailsWith<ProjectModelException> {
            ProjectModelLoader.loadFromStream(invalidYaml.byteInputStream())
        }
    }

    @Test
    fun `the version is written without touching the rest of the file`() {
        val file = java.io.File.createTempFile("amatch", ".yaml")
        try {
            val rest = "# nota\nlanguages:\n  - kotlin\ntargets:\n  - id: app\n    type: android-app\n    minSdk: 26\n    sources:\n      kotlin:\n        - a.kt\n    entryPoint: kotlin-wrapper\n"
            file.writeText("name: X\npackage: a.b\nversion: \"1.0.0\"\n$rest")
            assertEquals(1, ProjectModelLoader.loadFromFile(file).versionCode)
            repeat(2) { ProjectModelLoader.writeVersion(file, 7, "2.1") }
            assertEquals("name: X\npackage: a.b\nversionCode: 7\nversion: \"2.1\"\n$rest", file.readText())
            assertEquals(7, ProjectModelLoader.loadFromFile(file).versionCode)
            assertEquals("2.1", ProjectModelLoader.loadFromFile(file).version)
            assertTrue(runCatching { ProjectModelLoader.writeVersion(file, 0, "2.1") }.isFailure)
            assertTrue(runCatching { ProjectModelLoader.writeVersion(file, 8, "2\nname: Y") }.isFailure)
        } finally {
            file.delete()
        }
    }
}
